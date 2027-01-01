package tribixbite.cleverkeys

import android.app.AlertDialog
import android.content.ClipData
// NOTE: android.content.ClipboardManager is imported with alias to avoid shadowing by
// tribixbite.cleverkeys.ClipboardManager (same-package takes priority in Kotlin resolution).
import android.content.ClipboardManager as SystemClipboardManager
import android.content.Context
import android.view.ContextThemeWrapper
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Looper
import android.util.AttributeSet
import android.util.LruCache
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.withContext
import tribixbite.cleverkeys.clipboard.ClipboardBulkPlans
import tribixbite.cleverkeys.clipboard.ClipboardCleanResult
import tribixbite.cleverkeys.clipboard.ClipboardCopyResult
import tribixbite.cleverkeys.clipboard.ClipboardEntryAction
import tribixbite.cleverkeys.clipboard.ClipboardEntryMenu
import tribixbite.cleverkeys.clipboard.ClipboardPendingDeletion
import tribixbite.cleverkeys.clipboard.ClipboardSections
import tribixbite.cleverkeys.clipboard.ClipboardSwipePolicy
import tribixbite.cleverkeys.clipboard.ClipboardSwipeTracker
import tribixbite.cleverkeys.clipboard.ClipboardProvenance
import tribixbite.cleverkeys.clipboard.ClipboardSelection
import tribixbite.cleverkeys.clipboard.ClipboardSelectionHolder
import tribixbite.cleverkeys.clipboard.TagIdentity

/**
 * Clipboard tab types for the unified clipboard view.
 */
enum class ClipboardTab {
    HISTORY,  // Recent clipboard history (default)
    PINNED,   // Pinned items
    TODOS     // To-do items
}

/**
 * The clipboard's clip surface. Since 2026-11-25 it is a two-column [NonScrollGridView]:
 * that is the Gboard arrangement the owner called out ("2 texts on a row"), and it keeps one
 * adapter position per clip so edit/swipe/selection/pagination still use the same indices.
 */
class ClipboardHistoryView(ctx: Context, attrs: AttributeSet?) : NonScrollGridView(ctx, attrs),
    ClipboardHistoryService.OnClipboardHistoryChange {

    private var history: List<ClipboardEntry> = emptyList()
    private var filteredHistory: List<ClipboardEntry> = emptyList()
    private var paginatedHistory: List<ClipboardEntry> = emptyList()
    private var searchFilter = ""
    private var regexMode = false
    private var searchRegexError = false
    private val service: ClipboardHistoryService?
    private val clipboardAdapter: ClipboardEntriesAdapter

    // Current tab mode
    private var currentTab = ClipboardTab.HISTORY

    // Callback for visual feedback when an item is added to another tab (pulse animation).
    // Second param: pulse count (1 = success, 3 = duplicate/already exists)
    var onItemAddedToTab: ((ClipboardTab, Int) -> Unit)? = null

    // #130: runtime theme colors (custom_/decorative_ themes), pushed by ClipboardManager
    // when it paints the pane chrome. Entry rows are adapter-inflated under the base XML
    // style, whose ?attr/color* values are wrong for runtime themes — getView overrides
    // row colors from here. Null for XML-style themes (the rows' own ?attr resolution is
    // already correct) and nulls again when the pane is re-inflated after a theme change.
    var runtimeColors: ClipboardPaneThemePolicy.RuntimeColors? = null

    // Track expanded state: entry row key -> isExpanded (survives reorder/delete)
    // Keyed by [entryKey] (row id) instead of full content string to avoid duplicating
    // large clipboard entries in memory just for expand/collapse tracking.
    private val expandedStates = mutableMapOf<Long, Boolean>()

    // LRU cache for decoded media thumbnails. Keyed by [entryKey] (row id).
    // 80×80 ARGB_8888 = ~25KB per bitmap. 30 entries ≈ 750KB — well within limits.
    // Avoids re-decoding BitmapFactory.decodeByteArray on every getView() scroll.
    private val thumbnailCache = object : LruCache<Long, Bitmap>(30) {
        override fun sizeOf(key: Long, value: Bitmap): Int = 1  // count-based, not byte-based
    }

    // D-6: memo for the play badge's animation check, keyed by [entryKey]. The real
    // detector (ClipboardMediaManager.isAnimated) reads ~30 header bytes per file — cheap,
    // but getView runs per scroll frame, so resolve once per row. Cleared with the
    // thumbnail cache on tab switch.
    private val animatedCache = mutableMapOf<Long, Boolean>()

    // Rows with a thumbnail fetch in flight (lazy thumbnails): prevents one DB read per
    // getView() pass while a scroll keeps rebinding the same unloaded row. Keyed by
    // (tab, entryKey) so row ids from different tables never block each other.
    private val thumbnailLoading = mutableSetOf<Pair<ClipboardTab, Long>>()

    /**
     * Cache key for a row across [expandedStates], [thumbnailCache] and [animatedCache]:
     * the DB row id — unique within a tab, unlike the timestamp, which collides for two
     * entries captured (or imported with preserved timestamps) in the same millisecond
     * and used to cross-show expand state and WRONG thumbnails between colliding rows.
     * The caches live no longer than one tab (setTab clears them), so row ids from
     * different tables never share a cache. Timestamp is the fallback for the synthetic
     * rowId == 0 case, which no current data source produces.
     */
    private fun entryKey(entry: ClipboardEntry): Long =
        if (entry.rowId != 0L) entry.rowId else entry.timestamp

    /**
     * Lazy thumbnails: fetch and decode a row's blob off the main thread, then rebind so
     * the loaded image replaces the fallback icon. [thumbnailLoading] keeps a scrolling
     * rebind loop from queueing one DB read per frame for the same row.
     */
    private fun requestThumbnailLoad(entry: ClipboardEntry, key: Long) {
        if (entry.rowId <= 0L) return  // no DB identity to load by (no current source produces these)
        val tab = currentTab
        val requestKey = tab to key
        if (!thumbnailLoading.add(requestKey)) return  // already in flight
        val scope = viewScope
        if (scope == null) {
            thumbnailLoading.remove(requestKey)
            return
        }
        scope.launch {
            try {
                val bitmap = try {
                    withContext(Dispatchers.IO) {
                        ClipboardDatabase.getInstance(context).getThumbnailBlob(tab, entry.rowId)
                            ?.let { blob -> BitmapFactory.decodeByteArray(blob, 0, blob.size) }
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    null
                }
                // A tab switch evicts the cache and rebinds from another table, whose row ids
                // may collide with this one's — publish only when the row is still on screen.
                if (bitmap != null && currentTab == tab) {
                    thumbnailCache.put(key, bitmap)
                    clipboardAdapter.notifyDataSetChanged()
                }
            } finally {
                // Always release even on CancellationException (detach/rotation/pane close), or
                // this row stays permanently stuck on the generic MIME fallback icon.
                thumbnailLoading.remove(requestKey)
            }
        }
    }

    // #156 / ARC-011: memo for PackageManager label lookups behind the provenance line.
    // getView() runs per scroll frame, and getApplicationInfo() is a binder round-trip; the
    // distinct source-package set is tiny (apps the user privately copies from), so an
    // unbounded map is bounded in practice. A null VALUE is a cached "not installed" — hence
    // containsKey rather than getOrPut, which would re-query on every frame for that case.
    private val appLabelCache = mutableMapOf<String, String?>()

    /**
     * Resolve a package name to its user-visible app label, or `null` when the app is not
     * installed (the caller then shows the raw package name so attribution survives uninstall).
     *
     * API 30+ package-visibility filtering makes `NameNotFoundException` also mean "installed but
     * not visible to us". We deliberately do NOT widen the manifest `<queries>` (let alone request
     * QUERY_ALL_PACKAGES) to close that: a keyboard enumerating installed apps to prettify a label
     * is a worse trade than the raw-package fallback, and the two packages that actually reach
     * this path are ones the platform already makes visible — the app that launched our
     * PROCESS_TEXT activity (entry point B) and the app whose editor the IME is bound to
     * (entry point A). Either way the entry stays attributable, which is what design §6.3 needs.
     */
    private fun resolveAppLabel(pkg: String): String? {
        if (appLabelCache.containsKey(pkg)) return appLabelCache[pkg]
        val label = try {
            val pm = context.packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
        } catch (e: PackageManager.NameNotFoundException) {
            null
        }
        appLabelCache[pkg] = label
        return label
    }

    /**
     * The provenance text for [entry], or `null` when the row has no provenance to show
     * (pre-V5 rows and ordinary OS-clipboard captures carry a null `source_package`).
     */
    private fun provenanceText(entry: ClipboardEntry): String? {
        val label = ClipboardProvenance.label(
            sourcePackage = entry.sourcePackage,
            directLaunchLabel = context.getString(R.string.clipboard_provenance_direct_launch),
            resolveAppLabel = ::resolveAppLabel,
        ) ?: return null
        return context.getString(R.string.clipboard_provenance_via, label)
    }

    // Date filter state
    private var dateFilterEnabled = false
    private var dateFilterBefore = false // true = before date, false = after date
    private var dateFilterTimestamp = 0L

    // Tag filter — entry must have at least one (OR) or all (AND) selected tags. Empty = show all.
    private var tagFilterSelected: Set<String> = emptySet()
    private var tagFilterMatchAll = false  // false=OR (any tag), true=AND (all tags)

    // Todo status filter — entry status must be in enabled set. Defaults: active only.
    private var statusFilterActive = true
    private var statusFilterPlanned = false
    private var statusFilterCompleted = false

    // #156 Private-only filter — when true, only entries with isPrivate (🔒) are shown.
    // Available on all three tabs (COPY semantics propagate is_private to pinned/todo entries).
    // Like the date filter, it persists across tab switches (private entries can live on any tab);
    // it is only reset via clearAllFilters().
    private var privateOnlyFilter = false

    private var sizeMinimum = 0L
    private var sizeMaximum: Long? = null
    private var dataReady = false
    private var filterPending = false
    var onResultsChanged: (() -> Unit)? = null

    /** Current inclusive payload-size bounds; kept across tabs, reset by Clear filters. */
    fun getSizeFilter(): Pair<Long, Long?> = sizeMinimum to sizeMaximum

    fun setSizeFilter(minimum: Long, maximum: Long?) {
        require(minimum >= 0 && (maximum == null || maximum >= minimum))
        sizeMinimum = minimum
        sizeMaximum = maximum
        applyFilter()
    }

    fun isResultsReady(): Boolean = dataReady && !filterPending && !bulkRunning
    fun resultSummary(): Pair<Int, Long> = filteredHistory.size to filteredHistory.sumOf { it.sizeBytes }

    // ─── Persistent selection (2026-10-07) ───
    // The selection lives in a ClipboardSelectionHolder owned by the service-scoped
    // ClipboardManager, which attaches it to every newly inflated view: it survives search,
    // filter and page changes, view/pane recreation (theme change, rotation, keyboard hide,
    // field and app switches) and ends ONLY on Deselect all/Exit selection or a completed bulk
    // action. Scoped to one tab (row ids are per table). Holds row ids and versions only.
    // Nullable + lazily created so Objenesis-built test views and a standalone view still work.
    private var holder: ClipboardSelectionHolder? = null
    private val selectionHolder: ClipboardSelectionHolder
        get() = holder ?: ClipboardSelectionHolder().also { holder = it }
    private val selection: ClipboardSelection? get() = holder?.selection
    private val holderObserver: () -> Unit = {
        selectionChanged()
        loadDataAsync()
    }

    /** A confirmed bulk action (delete, copy, merge, clean) is executing on the holder. */
    private val bulkRunning: Boolean get() = holder?.running == true

    /**
     * Share the service-scoped selection [newHolder]. Called by ClipboardManager right after
     * inflating the pane, so a recreated view comes back in selection mode with the same rows.
     */
    fun attachSelectionHolder(newHolder: ClipboardSelectionHolder) {
        if (holder === newHolder) return
        holder?.let { if (it.observer === holderObserver) it.observer = null }
        holder = newHolder
        if (viewScope != null) newHolder.observer = holderObserver  // attached to a window
        selectionChanged()
    }

    /** Tab the active selection belongs to, or null when not selecting. */
    fun selectionTab(): ClipboardTab? = selection?.tab

    /** Whether selection mode is active. */
    fun isSelecting(): Boolean = selection != null

    /** Number of selected rows in the current tab (0 outside selection mode). */
    fun selectedCount(): Int = selection?.size ?: 0

    /** Whether [entry] is selected in its current version. */
    fun isEntrySelected(entry: ClipboardEntry): Boolean = selection?.isSelected(entry) == true

    /**
     * Enter selection mode for the current tab. Refused while an entry is being edited or a
     * bulk action runs. Expanded rows collapse: selection rows show a checkbox, not actions.
     */
    fun startSelection(): Boolean {
        if (isEditing() || bulkRunning) return false
        commitPendingDeletion(ClipboardPendingDeletion.CommitReason.SELECTION)
        if (selection?.tab != currentTab) {
            selectionHolder.start(currentTab)
            expandedStates.clear()
            selectionChanged()
        }
        return true
    }

    /** Leave selection mode, forgetting every selected row. No-op when not selecting. */
    fun endSelection() {
        if (selection == null) return
        selectionHolder.end()
        selectionChanged()
    }

    /** Toggle one row by identity (never by list position, which reloads can shift). */
    fun toggleSelection(entry: ClipboardEntry) {
        val current = selection ?: return
        if (bulkRunning) return
        current.toggle(entry)
        selectionChanged()
    }

    /**
     * Add every row matching the current search and filters, on ALL pages. Returns the number
     * newly selected; 0 while results are still loading or a bulk action runs, because the
     * matching list would not yet describe what the user sees.
     */
    fun selectAllMatching(): Int {
        val current = selection ?: return 0
        if (!dataReady || filterPending || bulkRunning) return 0
        val added = current.selectAll(filteredHistory)
        selectionChanged()
        return added
    }

    /** Remove every row matching the current search and filters (all pages) from the selection. */
    fun deselectAllMatching(): Int {
        val current = selection ?: return 0
        if (!dataReady || filterPending || bulkRunning) return 0
        val removed = current.deselectAll(filteredHistory)
        selectionChanged()
        return removed
    }

    /** Deselect everything, including rows the current search or filters hide. */
    fun clearSelection() {
        val current = selection ?: return
        if (bulkRunning) return
        current.clear()
        selectionChanged()
    }

    /** How much of the current matching list (all pages) is selected. */
    fun matchingCoverage(): ClipboardSelection.Coverage =
        selection?.coverage(filteredHistory) ?: ClipboardSelection.Coverage.NONE

    /**
     * The confirmation scope for every bulk action: the selected rows of the tab's complete
     * loaded data that are unchanged since selection, regardless of the current search, filters
     * or page. Null while loading, editing, running or when nothing selected still exists.
     */
    fun selectionSnapshot(): ClipboardDeleteSnapshot? {
        val current = selection ?: return null
        if (!dataReady || filterPending || bulkRunning || isEditing() || current.tab != currentTab) return null
        return current.resolve(history).takeIf { it.entries.isNotEmpty() }
    }

    private fun selectionChanged() {
        clipboardAdapter.notifyDataSetChanged()
        onResultsChanged?.invoke()
    }

    /**
     * Run a confirmed bulk action on the holder: the work starts on IO at once and is not tied
     * to this view, so a keyboard hide or pane teardown right after confirming can neither
     * cancel it nor lose its result. Success ends selection mode; a failure keeps it.
     */
    private fun <T> runBulk(work: () -> Result<T>, completed: (Result<T>) -> Unit) {
        if (bulkRunning || isEditing()) return
        commitPendingDeletion(ClipboardPendingDeletion.CommitReason.BULK_ACTION)
        if (selectionHolder.runConfirmed(work, completed)) onResultsChanged?.invoke()
    }

    private fun unavailable(): Result<Nothing> = Result.failure(IllegalStateException("Clipboard unavailable"))

    /** Delete the frozen [snapshot] by row identity in one transaction. */
    fun deleteSnapshot(snapshot: ClipboardDeleteSnapshot, completed: (Result<Int>) -> Unit) {
        val svc = service
        runBulk({ svc?.deleteSnapshot(snapshot) ?: unavailable() }, completed)
    }

    /** Add to Pinned / Add to Todos: copy the frozen [snapshot] rows into [target]. */
    fun copySelectionTo(target: ClipboardTab, snapshot: ClipboardDeleteSnapshot, completed: (Result<ClipboardCopyResult>) -> Unit) {
        val svc = service
        runBulk({ svc?.copyEntriesTo(target, snapshot.entries) ?: unavailable() }, completed)
    }

    /** Merge: store the confirmed [plan] as one new History clipping. */
    fun mergeSelection(plan: ClipboardBulkPlans.MergePlan, completed: (Result<Unit>) -> Unit) {
        val svc = service
        runBulk({ svc?.addMergedClip(plan) ?: unavailable() }, completed)
    }

    /** Clean: apply the confirmed [plan]'s edits in place to [tab]'s rows. */
    fun cleanSelection(tab: ClipboardTab, plan: ClipboardBulkPlans.CleanPlan, completed: (Result<ClipboardCleanResult>) -> Unit) {
        val svc = service
        runBulk({ svc?.applyClean(tab, plan) ?: unavailable() }, completed)
    }

    // ─── Swipe to delete (GH #175 part 2, 2026-10-21) ───
    // A swiped row is hidden at once and deleted when the undo window ends or something changes
    // what the user is looking at. The pending row lives in the service-scoped ClipboardManager
    // (ClipboardPendingDeletion), which attaches it here like the selection holder; this view
    // only hides the row, commits it on its own triggers (tab switch, search/filter change,
    // selection, edit, bulk action) and renders the gesture. Nullable: Objenesis-built test
    // views and a standalone view have none, and then rows are deleted at once (no undo).
    private var pendingDeletion: ClipboardPendingDeletion? = null

    /** Share the manager's pending deletion. Called right after the pane is inflated. */
    fun attachPendingDeletion(newPending: ClipboardPendingDeletion) {
        pendingDeletion = newPending
    }

    /** Whether [entry] of the current tab is hidden by a pending deletion. */
    private fun isPendingDeletion(entry: ClipboardEntry): Boolean =
        pendingDeletion?.hides(currentTab, entry.content, entry.mediaPath) == true

    /** Delete the pending row now because of [reason]; a no-op when nothing is pending. */
    private fun commitPendingDeletion(reason: ClipboardPendingDeletion.CommitReason) {
        pendingDeletion?.commitNow(reason)
    }

    /**
     * Swipe-to-delete and the accessibility "Delete" action: hide [entry] from the current tab
     * and offer Undo, deleting it for real later (ClipboardPendingDeletion). Refused in
     * selection mode, during an edit and while a bulk action runs. Without an attached pending
     * deletion the row is deleted at once through the same path. Returns whether it was taken.
     */
    fun deferDelete(entry: ClipboardEntry): Boolean {
        if (!ClipboardSwipePolicy.deleteActionAllowed(
                selecting = selection != null,
                editing = isEditing(),
                // The tag panel replaces this list (content scroll GONE), so no row is reachable.
                tagMode = false,
                bulkRunning = bulkRunning,
            )
        ) return false
        val pending = pendingDeletion
        if (pending == null) {
            service?.removeFromTab(currentTab, entry.content, entry.mediaPath)
            expandedStates.remove(entryKey(entry))
            loadDataAsync()
        } else {
            expandedStates.remove(entryKey(entry))
            pending.begin(currentTab, entry.content, entry.mediaPath)
        }
        return true
    }

    /**
     * The manager forwards every pending-deletion change here. Hidden or restored rows only
     * need a refilter (page and expand state kept). A committed row is also dropped from the
     * loaded rows at once, so it does not flash back before the reload the delete triggers.
     */
    fun onPendingDeletionChanged(change: ClipboardPendingDeletion.Change, pending: ClipboardPendingDeletion.Pending) {
        if (change == ClipboardPendingDeletion.Change.COMMITTED && pending.tab == currentTab) {
            history = history.filterNot { pending.isRow(it.content, it.mediaPath) }
        }
        applyFilter(resetView = false)
    }

    // Pagination state
    private var currentPage = 0
    private var onPaginationChangeListener: ((needsPagination: Boolean, currentPage: Int, totalPages: Int) -> Unit)? = null

    // ─── Inline edit state ───
    // Original content before editing — used as identity key to find entry across list rebuilds.
    // Non-null means edit mode is active. Replaces position-based tracking (Bug #2).
    private var editingOriginalContent: String? = null
    // In-progress text that the user is typing — preserved across view recreation (Bug #3).
    // Initialized to DB content on edit_entry(), updated by TextWatcher.
    private var editingInProgressText: String? = null
    // #156: whether the entry currently being edited is private (is_private). Set in edit_entry(),
    // cleared in cancelEdit(). Gates cutFromEditText() so cutting a private entry's selection can't
    // silently leak its plaintext to the OS clipboard — it routes through the same
    // confirm-before-expose dialog copyEntryToSystemClipboard uses.
    private var editingIsPrivate: Boolean = false
    // D-7: string resource of the current save_edit failure, rendered inline in the edit row
    // (Toasts are invisible in IME context — ime-visual-feedback.md). Non-null only while an
    // edit session is showing an error; cleared on text change, cancel, and successful save.
    private var editingErrorRes: Int? = null
    // Cursor position preserved across view recycling — updated after every text op
    private var editingCursorPosition: Int? = null
    // Reference to the active EditText widget for key routing (insertEditText/backspaceEditText)
    private var editingEditText: EditText? = null
    // TextWatcher reference — tracked to prevent accumulation on view recycling.
    // Removed from old EditText before adding to new one in getView().
    private var editingTextWatcher: android.text.TextWatcher? = null
    // Undo/redo for the edit session (Ctrl+Z / Ctrl+Y / the undo & redo keys). Our own history
    // because every routed edit is a setText(), which wipes the platform's (InlineEditHistory).
    // Exists only while a session is active (created in edit_entry, dropped in cancelEdit), so a
    // private entry's text never outlives its edit and no memory is held between sessions.
    private var editingHistory: InlineEditHistory? = null
    // Identifies the edit session for swipe ownership (InlineSwipeSession): a word swiped in
    // one session is never rewritten in a later one that happens to hold the same text.
    private var editingSession = 0L

    // Dynamic lookup for the editing EditText — resilient to stale references from
    // ListView scrap view measurement passes. When Enter inserts a newline, the EditText
    // height changes → ListView.measureHeightOfChildren() calls getView() with a SCRAP
    // view → if that scrap steals editingEditText, all subsequent key routing goes to an
    // invisible detached view. This property detects stale references via windowToken
    // (null = detached) and falls back to scanning live children for the visible EditText.
    private val activeEditingEditText: EditText?
        get() {
            // Not in edit mode — no searching needed, avoid unnecessary child iteration
            if (!isEditing()) return null

            // Fast path: current reference is still attached, visible, and valid.
            // CRITICAL: Must check visibility == VISIBLE, not just windowToken.
            // When loadDataAsync() completes during edit mode, notifyDataSetChanged()
            // redistributes scrap views. The cached editField may get recycled to a
            // different list position (visibility=GONE) while a NEW editField becomes
            // the visible edit widget. Without the visibility check, setText() goes to
            // the invisible recycled view — user sees nothing.
            editingEditText?.let { et ->
                if (et.visibility == VISIBLE && et.windowToken != null) return et
            }
            // Slow path: reference is stale, recycled, or detached. Search live children.
            for (i in 0 until childCount) {
                val child = getChildAt(i) ?: continue
                val et = child.findViewById<EditText>(R.id.clipboard_entry_edit_field)
                if (et != null && et.visibility == VISIBLE && et.windowToken != null) {
                    editingEditText = et
                    return et
                }
            }
            // No attached editing view found — return cached reference (callers null-check)
            return editingEditText
        }

    // Callbacks for edit mode transitions — used by ClipboardManager to lock/unlock UI controls
    var onEditModeEntered: (() -> Unit)? = null
    var onEditModeExited: (() -> Unit)? = null

    // ─── Tag panel callback ───
    // Invoked when user taps tags button — ClipboardManager shows inline tag panel
    var onTagPanelRequested: ((entry: ClipboardEntry, tab: ClipboardTab) -> Unit)? = null

    // Coroutine scope tied to window attach/detach lifecycle (IME has no ViewLifecycleOwner)
    private var viewScope: CoroutineScope? = null

    /**
     * Test seam for [isOnViewThread]: true/false places the caller on the view thread or a
     * background one without a Looper, null (production) asks the [Looper].
     */
    @androidx.annotation.VisibleForTesting
    internal var viewThreadOverride: Boolean? = null

    /**
     * Whether a background-thread history change already has its reload queued on this view (see
     * [postBackgroundReload]). Cleared when the runnable runs and on attach/detach, so a queued
     * reload that never ran can never wedge the flag and silence later notifications.
     */
    private var backgroundReloadPosted = false    // Current async load job — cancelled on new load to prevent stale data
    private var loadJob: Job? = null
    private var filterJob: Job? = null

    companion object {
        const val ITEMS_PER_PAGE = 100

        /** Characters of a clipping named in its selection checkbox's accessible label. */
        private const val SELECTION_LABEL_CHARS = 80

        /** Alpha of the label-colour tint behind a selected row (0x33 ≈ 20%). */
        private const val SELECTED_ROW_ALPHA = 0x33

        /** VelocityTracker units: pixels per second. */
        private const val VELOCITY_UNITS_PER_SECOND = 1000

        /** Duration of the spring-back of a swipe that did not commit. */
        private const val SPRING_BACK_MS = 150L

        /** #130: every clipboardEntryButton in clipboard_history_entry.xml (tinted via colorLabel). */
        private val ENTRY_BUTTON_IDS = intArrayOf(
            R.id.clipboard_entry_expand, R.id.clipboard_entry_edit, R.id.clipboard_entry_paste,
            R.id.clipboard_entry_addpin, R.id.clipboard_entry_unpin, R.id.clipboard_entry_addtodo,
            R.id.clipboard_entry_done, R.id.clipboard_entry_status, R.id.clipboard_entry_tags,
            R.id.clipboard_entry_save, R.id.clipboard_entry_cancel, R.id.clipboard_entry_delete,
        )

        /** Map MIME type to a fallback drawable icon when no thumbnail BLOB is available */
        fun getMimeTypeIcon(mimeType: String): Int = when {
            mimeType.startsWith("image/") -> R.drawable.ic_media_image
            mimeType.startsWith("video/") -> R.drawable.ic_media_video
            mimeType == "application/pdf" -> R.drawable.ic_media_pdf
            else -> R.drawable.ic_media_file
        }

    }

    init {
        // Two equal cards per row, including when a test constructs this view with no
        // AttributeSet. XML can still override these on the real pane.
        numColumns = 2
        stretchMode = STRETCH_COLUMN_WIDTH
        service = ClipboardHistoryService.get_service(ctx)
        clipboardAdapter = ClipboardEntriesAdapter()
        // Start with empty data — actual load deferred to onAttachedToWindow (async, off UI thread)
        history = emptyList()
        filteredHistory = emptyList()
        adapter = clipboardAdapter
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        // A reload queued before the detach may have been dropped with the old window: the load
        // below covers it, so the next background change must be able to post again.
        backgroundReloadPosted = false
        viewScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        // Register listener here (not init) to prevent singleton→view memory leak
        service?.setOnClipboardHistoryChange(this)
        // This view is now the one a finishing bulk action refreshes.
        holder?.observer = holderObserver
        loadDataAsync()
    }

    // Active long-press menu or private-copy confirmation dialog; dismissed on detach so hiding
    // or rotating the keyboard never leaks an IME-attached window.
    private var activeEntryDialog: AlertDialog? = null

    override fun onDetachedFromWindow() {
        // A gesture cannot survive the window; the pending row itself lives in the manager.
        abandonRowSwipe(springBack = false)
        activeEntryDialog?.dismiss()
        activeEntryDialog = null
        // Unregister to break singleton→view reference and stop receiving callbacks
        service?.setOnClipboardHistoryChange(null)
        holder?.let { if (it.observer === holderObserver) it.observer = null }
        loadJob?.cancel()
        loadJob = null
        filterJob?.cancel()
        filterJob = null
        filterPending = false
        viewScope?.cancel()
        viewScope = null
        backgroundReloadPosted = false
        thumbnailLoading.clear()
        super.onDetachedFromWindow()
    }

    /**
     * Switch to a different tab and update the displayed content.
     */
    fun setTab(tab: ClipboardTab) {
        // A row swiped on the tab being left is deleted now: its undo offer belongs to that tab.
        commitPendingDeletion(ClipboardPendingDeletion.CommitReason.TAB_SWITCH)
        // Cancel any in-progress edit before switching tabs (safety — tab clicks
        // are guarded in ClipboardManager, but direct callers like resetSearchOnShow need this)
        cancelEdit()
        // A selection names one table's rows: switching to ANOTHER tab ends it; re-targeting the
        // selection's own tab (pane reopen) keeps it.
        val tabChanged = currentTab != tab
        if (selection != null && selection?.tab != tab) endSelection()
        currentTab = tab
        if (tabChanged) {
            // Reset pagination and drop the previous tab's rows immediately so a tab switch
            // never lands on the old tab's page index (e.g. page 2 of Pinned) or renders/acts
            // on the previous tab's rows while loadDataAsync() is still running.
            currentPage = 0
            history = emptyList()
            filteredHistory = emptyList()
            paginatedHistory = emptyList()
            onPaginationChangeListener?.invoke(false, 1, 1)
            clipboardAdapter.notifyDataSetChanged()
        }
        expandedStates.clear()
        thumbnailCache.evictAll()
        thumbnailLoading.clear()
        animatedCache.clear()  // D-6: same lifecycle as the thumbnail cache
        // Reset tag/status filters on tab switch — tags are tab-specific
        // NOTE: searchFilter, regexMode, dateFilter* are NOT reset — they persist across tabs
        tagFilterSelected = emptySet()
        tagFilterMatchAll = false
        statusFilterActive = true
        statusFilterPlanned = false
        statusFilterCompleted = false
        loadDataAsync()
    }

    /**
     * Get the current tab.
     */
    fun getCurrentTab(): ClipboardTab = currentTab

    /** Filter clipboard history by search text */
    fun setSearchFilter(filter: String?) {
        searchFilter = filter ?: ""
        applyFilter()
    }

    /** Toggle regex search mode — when enabled, search filter is interpreted as regex */
    fun setRegexMode(enabled: Boolean) {
        regexMode = enabled
        applyFilter()
    }

    /** Whether regex search mode is currently active */
    fun isRegexMode(): Boolean = regexMode

    /** Whether the current regex pattern has a syntax error */
    fun hasRegexError(): Boolean = searchRegexError

    private fun applyFilter(resetView: Boolean = true) {
        if (resetView) commitPendingDeletion(ClipboardPendingDeletion.CommitReason.FILTER_CHANGE)
        filterJob?.cancel()
        val pending = pendingDeletion?.pending?.takeIf { it.tab == currentTab }
        val source = history
        val query = searchFilter
        val regex = regexMode
        val tab = currentTab
        val min = sizeMinimum
        val max = sizeMaximum
        val dateEnabled = dateFilterEnabled
        val dateBefore = dateFilterBefore
        val date = dateFilterTimestamp
        val privateOnly = privateOnlyFilter
        val tags = tagFilterSelected.toSet()
        val matchAll = tagFilterMatchAll
        val active = statusFilterActive
        val planned = statusFilterPlanned
        val completed = statusFilterCompleted
        val hasStatusFilter = tab == ClipboardTab.TODOS && !(active && planned && completed)
        val noFilters = pending == null && query.isEmpty() && !dateEnabled && tags.isEmpty() &&
            !hasStatusFilter && !privateOnly && min == 0L && max == null
        if (resetView) currentPage = 0

        fun publish(result: List<ClipboardEntry>, error: Boolean) {
            filterPending = false
            searchRegexError = error
            filteredHistory = result
            applyPagination(clearExpandedStates = resetView)
        }
        // A true fast path: do not traverse or allocate a second list for an unfiltered tab.
        if (noFilters) {
            publish(source, false)
            return
        }

        // All values above are snapshots. Only the latest job may publish; a new filter or load
        // cancels its predecessor. Detached JVM fixtures have no scope and use the same logic
        // synchronously; attached views never scan clipboard contents on the main thread.
        fun filter(checkCancelled: () -> Unit): Pair<List<ClipboardEntry>, Boolean> {
            val pattern = if (regex && query.isNotEmpty()) ClipboardSearchUtils.compileRegex(query) else null
            if (regex && query.isNotEmpty() && pattern == null) return emptyList<ClipboardEntry>() to true
            val result = ArrayList<ClipboardEntry>()
            for (entry in source) {
                checkCancelled()
                if (pending != null && pending.isRow(entry.content, entry.mediaPath)) continue
                if (!ClipboardSizePolicy.matches(entry.sizeBytes, min, max)) continue
                if (query.isNotEmpty()) {
                    if (regex) {
                        if (!pattern!!.matcher(entry.content).find()) continue
                    } else if (!entry.content.contains(query, ignoreCase = true)) continue
                }
                if (dateEnabled && (if (dateBefore) entry.timestamp >= date else entry.timestamp < date)) continue
                if (privateOnly && !entry.isPrivate) continue
                // Case-insensitive (TagIdentity): a v3 backup writes tags verbatim, so an entry
                // tagged "Work" was hidden by a "work" filter chip — and the dialog offered both
                // spellings as separate checkboxes. An empty selection is no filter.
                if (!TagIdentity.matches(entry.tags, tags, matchAll)) continue
                if (tab == ClipboardTab.TODOS) {
                    val passes = when (entry.todoStatus ?: TodoEntry.STATUS_ACTIVE) {
                        TodoEntry.STATUS_ACTIVE -> active
                        TodoEntry.STATUS_PLANNED -> planned
                        TodoEntry.STATUS_COMPLETED -> completed
                        else -> active
                    }
                    if (!passes) continue
                }
                result.add(entry)
            }
            return result to false
        }
        // Only a text query reads clipboard contents. Every other filter compares a few fields
        // per row (hiding a swiped row is a string equality, which gives up at the first
        // difference), and that costs less than the list update it feeds. So it is answered
        // at once: a reload, a swiped row or a status filter (the To-do tab always has one)
        // must not send the list through an empty state. Emptying it clamps the page to the
        // first and forgets which rows were expanded, whatever `resetView` says.
        val scope = viewScope
        if (scope == null || query.isEmpty()) {
            val (result, error) = filter { }
            publish(result, error)
            return
        }
        filterPending = true
        searchRegexError = false
        // The rows on screen stay until the result replaces them. They are real rows, so a tap
        // on one still does what it says; what a half-run query must not feed is "select all
        // matching" and the bulk actions, and `filterPending` closes those. A swiped row is
        // the one thing that cannot wait for the scan: take it off the screen now.
        val shown = filteredHistory
        if (pending != null && shown.any { pending.isRow(it.content, it.mediaPath) }) {
            filteredHistory = shown.filterNot { pending.isRow(it.content, it.mediaPath) }
            applyPagination()
        } else {
            onResultsChanged?.invoke()
        }
        filterJob = scope.launch {
            if (resetView) delay(100)
            val (result, error) = withContext(Dispatchers.Default) {
                val job = coroutineContext[Job]
                filter { job?.ensureActive() }
            }
            publish(result, error)
        }
    }

    private fun applyPagination(clearExpandedStates: Boolean = false) {
        val totalItems = filteredHistory.size
        val totalPages = getTotalPages()

        // Ensure current page is valid
        if (currentPage >= totalPages) {
            currentPage = maxOf(0, totalPages - 1)
        }

        // Apply pagination only if more than ITEMS_PER_PAGE
        paginatedHistory = if (totalItems > ITEMS_PER_PAGE) {
            val startIndex = currentPage * ITEMS_PER_PAGE
            val endIndex = minOf(startIndex + ITEMS_PER_PAGE, totalItems)
            filteredHistory.subList(startIndex, endIndex)
        } else {
            filteredHistory
        }

        // Only clear expanded states on tab/page/filter change — not on action reloads
        // (pin, todo, delete). This prevents entries from collapsing after an action.
        if (clearExpandedStates) {
            expandedStates.clear()
        }
        // Prune expanded states for entries no longer visible on this page
        val visibleKeys = paginatedHistory.map { entryKey(it) }.toSet()
        expandedStates.keys.retainAll(visibleKeys)
        // Drop the decoded thumbnails and animation probes of rows that are GONE (deleted,
        // expired, or edited into another row) — not of the rows still in the list. This used
        // to be an evictAll(), so every reload (each prefix keystroke, each pin/todo/edit/
        // delete action, every window-visibility pass) threw away the bitmaps of the rows still
        // on screen and the next getView() re-read the blob from the database and re-decoded it.
        // The cache is a 30-entry LRU, so keeping live rows costs nothing extra.
        val liveKeys = history.mapTo(HashSet()) { entryKey(it) }
        for (key in thumbnailCache.snapshot().keys) {
            if (key !in liveKeys) thumbnailCache.remove(key)
        }
        animatedCache.keys.retainAll(liveKeys)  // D-6: drop rows that no longer exist

        // Notify listener about pagination state
        onPaginationChangeListener?.invoke(
            totalItems > ITEMS_PER_PAGE,
            currentPage + 1,  // 1-indexed for display
            totalPages
        )

        clipboardAdapter.notifyDataSetChanged()
        onResultsChanged?.invoke()
        invalidate()
    }

    /** Set listener for pagination state changes */
    fun setOnPaginationChangeListener(listener: (needsPagination: Boolean, currentPage: Int, totalPages: Int) -> Unit) {
        onPaginationChangeListener = listener
    }

    /** Get total number of pages */
    fun getTotalPages(): Int {
        val total = filteredHistory.size
        return if (total <= ITEMS_PER_PAGE) 1 else (total + ITEMS_PER_PAGE - 1) / ITEMS_PER_PAGE
    }

    /** Go to previous page */
    fun previousPage() {
        if (currentPage > 0) {
            currentPage--
            applyPagination(clearExpandedStates = true)
        }
    }

    /** Go to next page */
    fun nextPage() {
        if (currentPage < getTotalPages() - 1) {
            currentPage++
            applyPagination(clearExpandedStates = true)
        }
    }

    /** Check if there's a previous page */
    fun hasPreviousPage(): Boolean = currentPage > 0

    /** Check if there's a next page */
    fun hasNextPage(): Boolean = currentPage < getTotalPages() - 1

    /**
     * Pin or unpin the entry at index [pos] (position in current page).
     * Carries media fields (mimeType, thumbnailBlob, mediaPath) through COPY semantics.
     */
    fun pin_entry(pos: Int) {
        // D-10: an async reload can shrink the paginated list between a row's render and
        // its click dispatch — a stale position must be a no-op, not an IME crash.
        val entry = paginatedHistory.getOrNull(pos) ?: return

        when (currentTab) {
            ClipboardTab.HISTORY -> {
                // Pin from history (COPY — history entry stays)
                val svc = service ?: return
                val added = svc.pinEntry(entry.content, entry.timestamp,
                    entry.mimeType, entry.thumbnailBlob, entry.mediaPath)
                onItemAddedToTab?.invoke(ClipboardTab.PINNED, if (added) 1 else 3)
            }
            ClipboardTab.PINNED -> {
                // Unpin from pinned tab
                service?.unpinEntry(entry.content, entry.mediaPath)
            }
            ClipboardTab.TODOS -> {
                // Pin todo item (can be both pinned and todo)
                val svc = service ?: return
                val added = svc.pinEntry(entry.content, entry.timestamp,
                    entry.mimeType, entry.thumbnailBlob, entry.mediaPath)
                onItemAddedToTab?.invoke(ClipboardTab.PINNED, if (added) 1 else 3)
            }
        }
        loadDataAsync()
    }

    /**
     * Add or remove entry from todos at index [pos] (position in current page).
     * Carries media fields through COPY semantics.
     */
    fun todo_entry(pos: Int) {
        // D-10: bounds-guard stale click positions (see pin_entry).
        val entry = paginatedHistory.getOrNull(pos) ?: return

        when (currentTab) {
            ClipboardTab.HISTORY, ClipboardTab.PINNED -> {
                // Add to todos (COPY — original entry stays)
                val svc = service ?: return
                val added = svc.addToTodo(entry.content, entry.timestamp,
                    entry.mimeType, entry.thumbnailBlob, entry.mediaPath)
                // Single pulse = added, triple pulse = already exists
                onItemAddedToTab?.invoke(ClipboardTab.TODOS, if (added) 1 else 3)
            }
            ClipboardTab.TODOS -> {
                // Remove from todos
                service?.removeFromTodo(entry.content, entry.mediaPath)
            }
        }
        loadDataAsync()
    }

    /** Delete the specified entry from the current tab's backing store (position in current page). */
    fun delete_entry(pos: Int) {
        // D-10: bounds-guard stale click positions (see pin_entry).
        val entry = paginatedHistory.getOrNull(pos) ?: return
        // Always exit edit mode when deleting — the entry being edited is removed,
        // and list positions shift. Without this, isEditing() stays true and blocks all UI.
        if (isEditing()) {
            cancelEdit()
        }
        // Same per-tab service path as the swipe's deferred delete (media files cleaned up there).
        service?.removeFromTab(currentTab, entry.content, entry.mediaPath)
        expandedStates.remove(entryKey(entry))
        loadDataAsync()
    }

    // ─── Inline edit mode ───

    /** Whether an entry is currently being edited inline */
    fun isEditing(): Boolean = editingOriginalContent != null

    /** Enter inline edit mode for the entry at [pos] (position in current page) */
    fun edit_entry(pos: Int) {
        if (pos < 0 || pos >= paginatedHistory.size) return
        val entry = paginatedHistory[pos]
        // Media entries cannot be edited inline
        if (entry.isMedia) return
        // Edit mode locks the pane; a swiped row is deleted before it starts.
        commitPendingDeletion(ClipboardPendingDeletion.CommitReason.EDIT)

        // Bug #1 fix: clear search mode before entering edit (mutual exclusion)
        onEditModeEntered?.invoke()

        editingOriginalContent = entry.content
        editingInProgressText = entry.content
        editingCursorPosition = entry.content.length
        editingHistory = InlineEditHistory()
        editingSession++
        // #156: remember the entry's privacy so cutFromEditText() can gate the OS-clipboard write.
        editingIsPrivate = entry.isPrivate
        // Re-render to show EditText + save/cancel buttons for this entry
        clipboardAdapter.notifyDataSetChanged()
        followEditCaret()
    }

    /**
     * Scroll the pane so the caret's line is on screen, once the pending layout has run. The keys
     * share the pane's space while a clip is edited, so the row (or the caret, in a long clip) can
     * sit below the visible part; Android scrolls to the caret by itself only in a focused field,
     * and this one never takes focus.
     */
    private fun followEditCaret() {
        post {
            val et = activeEditingEditText ?: return@post
            val layout = et.layout ?: return@post
            val line = layout.getLineForOffset(et.selectionEnd.coerceIn(0, et.length()))
            val top = et.totalPaddingTop
            et.requestRectangleOnScreen(
                android.graphics.Rect(0, top + layout.getLineTop(line), et.width, top + layout.getLineBottom(line))
            )
        }
    }

    /** Commit the edited content to the database and exit edit mode */
    fun save_edit() {
        val oldContent = editingOriginalContent ?: return
        // editingInProgressText is guaranteed non-null during active edit (set in edit_entry,
        // updated by TextWatcher + direct sync in text manipulation methods).
        val newContent = editingInProgressText ?: return

        when (service?.editEntryContent(oldContent, newContent, currentTab)) {
            is EditEntryResult.Success -> {
                // Timestamp key doesn't change when content is edited — no migration needed
                cancelEdit()
            }
            // D-7: every failure keeps the edit session ALIVE. The old path Toasted (invisible
            // inside the IME window — ime-visual-feedback.md) and then unconditionally
            // cancelEdit()ed, silently discarding the user's in-progress edit. Instead the
            // error renders inline in the edit row and the user can fix or deliberately cancel.
            is EditEntryResult.DuplicateConflict -> showEditError(R.string.clipboard_edit_duplicate)
            is EditEntryResult.InvalidContent -> showEditError(R.string.clipboard_edit_invalid)
            is EditEntryResult.Error, null -> showEditError(R.string.clipboard_edit_error)
        }
    }

    /** D-7: surface a save_edit failure inline (clipboard_entry_edit_error) without leaving edit mode. */
    private fun showEditError(messageRes: Int) {
        editingErrorRes = messageRes
        clipboardAdapter.notifyDataSetChanged()
    }

    /** Discard edits and exit edit mode */
    fun cancelEdit() {
        if (editingOriginalContent == null) return
        editingOriginalContent = null
        editingInProgressText = null
        editingHistory = null
        editingCursorPosition = null
        editingIsPrivate = false
        editingErrorRes = null
        // Remove TextWatcher via tag-based cleanup (matches getView tag management).
        // Also try field-based removal as belt-and-suspenders.
        editingEditText?.let { et ->
            @Suppress("UNCHECKED_CAST")
            (et.getTag(R.id.clipboard_entry_edit_field) as? android.text.TextWatcher)?.let {
                et.removeTextChangedListener(it)
                et.setTag(R.id.clipboard_entry_edit_field, null)
            }
            editingTextWatcher?.let { et.removeTextChangedListener(it) }
        }
        editingTextWatcher = null
        editingEditText = null
        // Notify ClipboardManager to re-enable search/tabs/pagination UI
        onEditModeExited?.invoke()
        // Reload data to pick up any changes that were suppressed during edit
        loadDataAsync()
    }

    // ── IME-owned EditText manipulation ──────────────────────────────────
    // Android IMEs cannot use editable.replace()/editable.delete()/dispatchKeyEvent()
    // on their own EditText views — those APIs are unreliable when the IME owns the view.
    // All methods use setText() + setSelection() pattern (same as tag/search modes).

    /** Insert text at cursor/selection in the active edit field (called by key routing).
     *  Trusts et.selectionStart/End first (reliable with textMultiLine inputType),
     *  falls back to editingCursorPosition only for view-recycling recovery. */
    fun insertEditText(text: String) = replaceEditSelection(text, InlineEditHistory.EditKind.TYPING)

    /** Replace the selection (or insert at the caret) with [text], recorded as a [kind] edit. */
    private fun replaceEditSelection(text: String, kind: InlineEditHistory.EditKind) {
        activeEditingEditText?.let { et ->
            val before = editSnapshotOf(et)
            val oldText = et.text.toString()
            // Trust EditText selection first (reliable regardless of inputType), tracked cursor as fallback
            val selStart = et.selectionStart
            val selEnd = et.selectionEnd
            val hasValidSelection = selStart >= 0 && selEnd >= 0
            val lo = if (hasValidSelection) minOf(selStart, selEnd) else
                (editingCursorPosition ?: oldText.length)
            val hi = if (hasValidSelection) maxOf(selStart, selEnd) else lo
            val safeLo = lo.coerceIn(0, oldText.length)
            val safeHi = hi.coerceIn(0, oldText.length)

            // Replace selection range (or insert at cursor when lo==hi)
            val newText = oldText.substring(0, safeLo) + text + oldText.substring(safeHi)
            val newCursorPos = (safeLo + text.length).coerceIn(0, newText.length)

            et.setText(newText)
            et.setSelection(newCursorPos)
            editingCursorPosition = newCursorPos
            // Direct sync — resilient to missing TextWatcher (e.g., recycled view without guard entry)
            editingInProgressText = newText
            editingHistory?.record(before, InlineEditHistory.Snapshot(newText, newCursorPos, newCursorPos), kind)
            followEditCaret()
        }
    }

    /**
     * The edit field's text and selection for swipe typing (InlineSwipeSession), or null when
     * no entry is being edited or no field is attached.
     */
    fun editFieldState(): InlineFieldState? {
        val et = activeEditingEditText ?: return null
        val snapshot = editSnapshotOf(et)
        return InlineFieldState(
            snapshot.text, snapshot.selectionStart, snapshot.selectionEnd, editingSession
        )
    }

    /**
     * Replace [start, end) of the edit field with [text] and put the caret after it — a swiped
     * word, its bar replacement or its backspace undo. Recorded as its own step in the editor's
     * undo history (a swiped word is one deliberate edit, unlike merged per-letter typing).
     * False when no field is attached or the range is outside the text.
     */
    fun replaceEditRange(start: Int, end: Int, text: String): Boolean {
        val et = activeEditingEditText ?: return false
        val before = editSnapshotOf(et)
        if (start < 0 || start > end || end > before.text.length) return false
        val newText = before.text.substring(0, start) + text + before.text.substring(end)
        val caret = start + text.length
        et.setText(newText)
        et.setSelection(caret)
        editingCursorPosition = caret
        // Direct sync — resilient to missing TextWatcher (see replaceEditSelection)
        editingInProgressText = newText
        editingHistory?.record(before, InlineEditHistory.Snapshot(newText, caret, caret), InlineEditHistory.EditKind.OTHER)
        followEditCaret()
        return true
    }

    /** Handle backspace in the active edit field (called by key routing).
     *  If selection exists, deletes selected range. Otherwise deletes char before cursor. */
    fun backspaceEditText() {
        activeEditingEditText?.let { et ->
            val oldText = et.text.toString()
            if (oldText.isEmpty()) return
            val before = editSnapshotOf(et)

            // Trust EditText selection first, tracked cursor as fallback
            val selStart = et.selectionStart
            val selEnd = et.selectionEnd
            val hasSelection = selStart >= 0 && selEnd >= 0 && selStart != selEnd

            val newText: String
            val newCursorPos: Int

            if (hasSelection) {
                // Delete selected range (e.g., after selectAll)
                val lo = minOf(selStart, selEnd).coerceIn(0, oldText.length)
                val hi = maxOf(selStart, selEnd).coerceIn(0, oldText.length)
                newText = oldText.removeRange(lo, hi)
                newCursorPos = lo.coerceIn(0, newText.length)
            } else {
                // No selection — delete character before cursor
                val cursor = (if (selStart >= 0) selStart else
                    (editingCursorPosition ?: oldText.length)).coerceIn(0, oldText.length)
                if (cursor <= 0) return
                // One code point: an emoji is two Chars and must go whole.
                newCursorPos = InlineFieldState.characterBefore(oldText, cursor)
                newText = oldText.removeRange(newCursorPos, cursor)
            }

            val caret = newCursorPos.coerceIn(0, newText.length)
            et.setText(newText)
            et.setSelection(caret)
            editingCursorPosition = caret
            editingInProgressText = newText
            // Deleting a selection is its own step; consecutive single-char backspaces merge.
            val kind = if (hasSelection) InlineEditHistory.EditKind.OTHER else InlineEditHistory.EditKind.DELETION
            editingHistory?.record(before, InlineEditHistory.Snapshot(newText, caret, caret), kind)
            followEditCaret()
        }
    }

    /** Paste system clipboard content into the active edit field */
    fun pasteToEditText() {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? SystemClipboardManager
        val pasteText = clipboard?.primaryClip?.getItemAt(0)?.text?.toString() ?: return
        replaceEditSelection(pasteText, InlineEditHistory.EditKind.OTHER)
    }

    /** Cut selected text from the edit field to system clipboard.
     *  Requires active selection (e.g., from selectAll) — no-op if no selection.
     *
     *  #156 privacy gate: when editing a PRIVATE (is_private) entry, the cut selection must NOT be
     *  written to the OS clipboard silently — that would leak plaintext to the foreground app and
     *  other clipboard managers, defeating private copy. Instead the OS-clipboard write is routed
     *  through the SAME confirm-before-expose dialog copyEntryToSystemClipboard() uses. The text
     *  removal from the edit field always happens (cut semantics are preserved regardless of the
     *  clipboard decision); only the OS write is deferred behind the user's confirmation. Non-private
     *  entries keep the immediate, unchanged copy-to-OS-clipboard behavior. */
    fun cutFromEditText() {
        activeEditingEditText?.let { et ->
            val before = editSnapshotOf(et)
            val lo = minOf(before.selectionStart, before.selectionEnd)
            val hi = maxOf(before.selectionStart, before.selectionEnd)
            if (lo == hi) return

            exposeEditSelection(before.text.substring(lo, hi))

            // Text removal is unconditional — cut still removes the selection from the field
            // whether or not the private-entry OS-clipboard write is confirmed.
            val newText = before.text.removeRange(lo, hi)
            et.setText(newText)
            et.setSelection(lo)
            editingCursorPosition = lo
            editingInProgressText = newText
            editingHistory?.record(before, InlineEditHistory.Snapshot(newText, lo, lo), InlineEditHistory.EditKind.OTHER)
        }
    }

    /**
     * Copy the edit field's selection to the system clipboard (Ctrl+C / the copy key). No-op
     * without a selection, like any text field. It is an ordinary copy: the clipboard listener
     * records it as a new history entry exactly as it does a copy made in any app (and as the
     * editor's cut already did). Same #156 privacy gate as [cutFromEditText].
     */
    fun copyFromEditText() {
        activeEditingEditText?.let { et ->
            val snapshot = editSnapshotOf(et)
            val lo = minOf(snapshot.selectionStart, snapshot.selectionEnd)
            val hi = maxOf(snapshot.selectionStart, snapshot.selectionEnd)
            if (lo != hi) exposeEditSelection(snapshot.text.substring(lo, hi))
        }
    }

    /** Undo the last edit in the active edit field (Ctrl+Z / the undo key). */
    fun undoEditText() = restoreEditStep { editingHistory?.undo(it) }

    /** Redo the last undone edit in the active edit field (Ctrl+Shift+Z / Ctrl+Y / the redo key). */
    fun redoEditText() = restoreEditStep { editingHistory?.redo(it) }

    /** Apply the snapshot [step] returns for the field's current state; no-op when it has none. */
    private inline fun restoreEditStep(step: (InlineEditHistory.Snapshot) -> InlineEditHistory.Snapshot?) {
        activeEditingEditText?.let { et ->
            val target = step(editSnapshotOf(et)) ?: return
            val start = target.selectionStart.coerceIn(0, target.text.length)
            val end = target.selectionEnd.coerceIn(0, target.text.length)
            et.setText(target.text)
            et.setSelection(start, end)
            editingCursorPosition = end
            editingInProgressText = target.text
        }
    }

    /**
     * The field's text and selection, clamped to the text. A detached/recycled EditText can
     * report -1; the tracked cursor is the fallback, as in the edit methods above.
     */
    private fun editSnapshotOf(et: EditText): InlineEditHistory.Snapshot {
        val text = et.text.toString()
        val fallback = (editingCursorPosition ?: text.length).coerceIn(0, text.length)
        val start = et.selectionStart.let { if (it >= 0) it.coerceIn(0, text.length) else fallback }
        val end = et.selectionEnd.let { if (it >= 0) it.coerceIn(0, text.length) else start }
        return InlineEditHistory.Snapshot(text, start, end)
    }

    /**
     * Put [selected] (cut or copied from the edit field) on the OS clipboard. #156 privacy gate:
     * when editing a PRIVATE (is_private) entry the write must NOT happen silently — that would
     * leak plaintext to the foreground app and other clipboard managers, defeating private copy —
     * so it goes through the same confirm-before-expose dialog as [copyEntryToSystemClipboard].
     * Non-private entries are written immediately.
     */
    private fun exposeEditSelection(selected: String) {
        if (editingIsPrivate) {
            confirmPrivateExposure(selected)
        } else {
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? SystemClipboardManager
            clipboard?.setPrimaryClip(ClipData.newPlainText("CleverKeys", selected))
        }
    }

    /**
     * Word moves, word selection and select word / line in the active edit field — the same
     * [tribixbite.cleverkeys.EditorTextNavigation] rules the app-facing commands use, over the
     * whole text (the IME owns it). A selection change is not a text edit: nothing is recorded
     * in the undo history. False when there is no field or no word to select.
     */
    fun navigateEditText(command: tribixbite.cleverkeys.EditorTextNavigation.Command): Boolean {
        val et = activeEditingEditText ?: return false
        val snapshot = editSnapshotOf(et)
        val window = tribixbite.cleverkeys.EditorTextWindow.ofWholeText(snapshot.text, snapshot.selectionStart, snapshot.selectionEnd)
        val plan = tribixbite.cleverkeys.EditorTextNavigation.plan(command, window)
            as? tribixbite.cleverkeys.EditorTextNavigation.Plan.Select ?: return false
        et.setSelection(plan.start, plan.end)
        editingCursorPosition = plan.end
        return true
    }

    /** Select all text in the active edit field */
    fun selectAllEditText() {
        activeEditingEditText?.let { et ->
            et.selectAll()
            // Track end-of-text so view recycling has a safe fallback position
            editingCursorPosition = et.text.length
        }
    }

    /** Handle arrow keys, Enter, Home, End in the active edit field.
     *  Manual cursor manipulation — dispatchKeyEvent() is a no-op on IME-owned EditText. */
    fun dispatchKeyToEditText(keyCode: Int) {
        activeEditingEditText?.let { et ->
            val text = et.text.toString()
            // Trust EditText selection first (reliable with textMultiLine), tracked cursor as fallback
            val selStart = et.selectionStart
            val selEnd = et.selectionEnd
            val hasSelection = selStart >= 0 && selEnd >= 0 && selStart != selEnd
            val cursorPos = if (selStart >= 0) selStart.coerceIn(0, text.length) else
                (editingCursorPosition ?: text.length).coerceIn(0, text.length)
            val start = if (hasSelection) selStart.coerceIn(0, text.length) else cursorPos
            val end = if (hasSelection) selEnd.coerceIn(0, text.length) else cursorPos

            when (keyCode) {
                android.view.KeyEvent.KEYCODE_DPAD_LEFT -> {
                    // Collapse selection to start, or move left by 1
                    val newPos = if (hasSelection) minOf(start, end) else InlineFieldState.characterBefore(text, start)
                    et.setSelection(newPos)
                    editingCursorPosition = newPos
                }
                android.view.KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    // Collapse selection to end, or move right by 1
                    val newPos = if (hasSelection) maxOf(start, end) else InlineFieldState.characterAfter(text, end)
                    et.setSelection(newPos)
                    editingCursorPosition = newPos
                }
                android.view.KeyEvent.KEYCODE_DPAD_UP -> {
                    // Use cursor position (collapse selection if any)
                    val pos = if (hasSelection) minOf(start, end) else start
                    val lineStart = text.lastIndexOf('\n', pos - 1) + 1
                    if (lineStart > 0) {
                        val prevLineEnd = lineStart - 1
                        val prevLineStart = text.lastIndexOf('\n', prevLineEnd - 1) + 1
                        val offset = pos - lineStart
                        val newPos = (prevLineStart + offset).coerceAtMost(prevLineEnd)
                        et.setSelection(newPos)
                        editingCursorPosition = newPos
                    } else {
                        et.setSelection(0)
                        editingCursorPosition = 0
                    }
                }
                android.view.KeyEvent.KEYCODE_DPAD_DOWN -> {
                    // Use cursor position (collapse selection if any)
                    val pos = if (hasSelection) maxOf(start, end) else start
                    var lineEnd = text.indexOf('\n', pos)
                    if (lineEnd != -1) {
                        val lineStart = text.lastIndexOf('\n', pos - 1) + 1
                        val offset = pos - lineStart
                        val nextLineStart = lineEnd + 1
                        var nextLineEnd = text.indexOf('\n', nextLineStart)
                        if (nextLineEnd == -1) nextLineEnd = text.length
                        val newPos = (nextLineStart + offset).coerceAtMost(nextLineEnd)
                        et.setSelection(newPos)
                        editingCursorPosition = newPos
                    } else {
                        et.setSelection(text.length)
                        editingCursorPosition = text.length
                    }
                }
                android.view.KeyEvent.KEYCODE_ENTER -> {
                    insertEditText("\n")
                }
                android.view.KeyEvent.KEYCODE_MOVE_HOME -> {
                    val pos = if (hasSelection) minOf(start, end) else start
                    val lineStart = text.lastIndexOf('\n', pos - 1) + 1
                    et.setSelection(lineStart)
                    editingCursorPosition = lineStart
                }
                android.view.KeyEvent.KEYCODE_MOVE_END -> {
                    val pos = if (hasSelection) maxOf(start, end) else start
                    var lineEnd = text.indexOf('\n', pos)
                    if (lineEnd == -1) lineEnd = text.length
                    et.setSelection(lineEnd)
                    editingCursorPosition = lineEnd
                }
            }
        }
    }

    /**
     * Send the specified entry to the editor (position in current page), then put the pane away
     * (2026-11-13).
     *
     * The owner asked for Gboard's behaviour: *"tap on a clip to paste it"*. The pane is as tall
     * as the keyboard now and the keys are not drawn under it, so pasting without closing it
     * would leave the user looking at a list with no keyboard. Closing it puts the caret in the
     * field with the clip pasted, ready for the next thing typed.
     */
    fun paste_entry(pos: Int) {
        // D-10: bounds-guard stale click positions (see pin_entry).
        val entry = paginatedHistory.getOrNull(pos) ?: return
        if (entry.isMedia && entry.mediaPath != null) {
            // Media entry — use commitContent to send to target app. The private marker
            // rides along so the handler can refuse the system-clipboard fallback (ARC-001).
            val success = ClipboardHistoryService.pasteMedia(
                entry.mimeType, entry.mediaPath, entry.isPrivate
            )
            if (!success) {
                val msg = if (entry.isPrivate) {
                    R.string.clipboard_paste_media_private_refused
                } else {
                    R.string.clipboard_paste_media_unsupported
                }
                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
            }
        } else {
            // Text entry — use standard commitText path
            ClipboardHistoryService.paste(entry.content)
        }
    }

    /**
     * Called after a clip has been sent to the editor, so the host can close the pane. Wired by
     * `ClipboardManager` to the same close route the back arrow uses.
     */
    var onPasteDone: (() -> Unit)? = null

    /**
     * The actions a held clip offers (2026-11-13).
     *
     * The owner asked for a discoverable way to delete: *"there's no easy way or even a way to
     * delete or discard the saved clipboards I don't need."* Deleting used to need an edit mode
     * per row (the delete button only existed inside it), and clearing several needed selection
     * mode first. Gboard's clipboard answers a hold with exactly this kind of short list.
     *
     * The sheet is also where Browse went: a tap pastes now, so "show all" of a long clip and
     * the system-clipboard copy live here.
     */
    /**
     * Re-resolve [entry]'s current position in `paginatedHistory` for [tab] right before a
     * held-clip dialog action executes. While the dialog sits open, a background copy, expiry,
     * or filter change can shift indices; using the frozen `pos` captured at long-press time
     * silently pastes, edits, pins, or deletes the wrong clip. Returns -1 when gone or tab changed.
     */
    @androidx.annotation.VisibleForTesting
    internal fun resolveEntryPosition(entry: ClipboardEntry, tab: ClipboardTab): Int {
        if (currentTab != tab) return -1
        val key = entryKey(entry)
        return paginatedHistory.indexOfFirst { entryKey(it) == key }
    }

    private fun showTrackedDialog(dialog: AlertDialog) {
        activeEntryDialog?.dismiss()
        activeEntryDialog = dialog
        dialog.setOnDismissListener { if (activeEntryDialog === dialog) activeEntryDialog = null }
        Utils.show_dialog_on_ime(dialog, windowToken)
    }

    private fun showEntryActions(entry: ClipboardEntry, @Suppress("UNUSED_PARAMETER") pos: Int, expand: () -> Unit) {
        val actionTab = currentTab
        val labels = ArrayList<String>(12)
        val actions = ArrayList<() -> Unit>(12)
        fun offerLabel(label: String, action: () -> Unit) {
            labels.add(label)
            actions.add(action)
        }
        fun offer(labelRes: Int, action: () -> Unit) = offerLabel(context.getString(labelRes), action)
        fun withCurrentPos(run: (Int) -> Unit) {
            val idx = resolveEntryPosition(entry, actionTab)
            if (idx >= 0) run(idx)
        }

        // Which actions this tab offers is [ClipboardEntryMenu]'s decision (2026-12-17 audit): the
        // sheet used to offer Pin with the Pinned tab disabled — storing a copy the user could not
        // see — and omitted the row's Add to Todos.
        val cfg = Config.globalConfig()
        for (action in ClipboardEntryMenu.actionsFor(
            actionTab, entry.isMedia, cfg.clipboard_pinned_enabled, cfg.clipboard_todo_enabled
        )) {
            when (action) {
                ClipboardEntryAction.PASTE -> {
                    offer(R.string.clipboard_action_paste) {
                        withCurrentPos { idx ->
                            paste_entry(idx)
                            onPasteDone?.invoke()
                        }
                    }
                    // Gboard's "paste only part of it" (2026-12-17): a copied signature, delivery
                    // note or mail header usually carries one value the user actually wants — an
                    // address, a phone number, an OTP. The detector is [ClipboardSections]; the
                    // label carries the fragment itself because that is the only honest way to say
                    // what will land in the field. Inserted right after Paste, before the rest.
                    if (!entry.isMedia) {
                        for (section in ClipboardSections.sectionsOf(entry.content)) {
                            offerLabel(
                                context.getString(
                                    R.string.clipboard_action_paste_part,
                                    ClipboardSections.labelSnippet(section)
                                )
                            ) {
                                ClipboardHistoryService.paste(section.text)
                                onPasteDone?.invoke()
                            }
                        }
                    }
                }
                ClipboardEntryAction.SHOW_ALL -> offer(R.string.clipboard_action_expand) {
                    if (currentTab == actionTab) expand()
                }
                ClipboardEntryAction.EDIT -> offer(R.string.clipboard_action_edit) {
                    withCurrentPos { idx -> if (!isEditing()) edit_entry(idx) }
                }
                ClipboardEntryAction.PIN -> offer(R.string.clipboard_action_pin) {
                    withCurrentPos { idx -> pin_entry(idx) }
                }
                ClipboardEntryAction.UNPIN -> offer(R.string.clipboard_action_unpin) {
                    withCurrentPos { idx -> pin_entry(idx) }
                }
                ClipboardEntryAction.ADD_TO_TODOS -> offer(R.string.clipboard_action_add_to_todos) {
                    withCurrentPos { idx -> todo_entry(idx) }
                }
                // The pre-2026-11-13 long-press action, now one entry in the sheet.
                ClipboardEntryAction.COPY -> offer(R.string.clipboard_action_copy) {
                    copyEntryToSystemClipboard(entry)
                }
                ClipboardEntryAction.DELETE -> offer(R.string.clipboard_action_delete) {
                    withCurrentPos { idx -> delete_entry(idx) }
                }
            }
        }

        val themed = ContextThemeWrapper(context, Config.globalConfig().theme)
        val dialog = AlertDialog.Builder(themed)
            .setTitle(entry.getFormattedText(context))
            .setItems(labels.toTypedArray()) { _, which -> actions.getOrNull(which)?.invoke() }
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        showTrackedDialog(dialog)
    }

    /**
     * #156 read-path gating (design §5.5): move a stored entry's text onto the OS clipboard.
     * For a NON-private entry this copies immediately. For a PRIVATE entry it asks first — copying
     * a privately-copied clip to the system clipboard exposes it to the foreground app and other
     * clipboard managers, which is exactly what private copy exists to prevent. The confirm dialog
     * doubles as the discoverability moment for what "private" means. Single owner of the
     * confirm-if-private branch so any future "copy entry" affordance inherits the rule.
     */
    fun copyEntryToSystemClipboard(entry: ClipboardEntry) {
        if (entry.isPrivate) {
            confirmPrivateExposure(entry.content)
        } else {
            writeToSystemClipboard(entry.content)
        }
    }

    /** Ask before putting private [text] on the OS clipboard; writes it only on confirmation. */
    private fun confirmPrivateExposure(text: String) {
        val themed = ContextThemeWrapper(context, Config.globalConfig().theme)
        val dialog = AlertDialog.Builder(themed)
            .setTitle(R.string.private_copy_expose_dialog_title)
            .setMessage(R.string.private_copy_expose_dialog_message)
            .setPositiveButton(R.string.private_copy_expose_dialog_confirm) { _, _ ->
                writeToSystemClipboard(text)
            }
            .setNegativeButton(R.string.private_copy_expose_dialog_cancel, null)
            .create()
        showTrackedDialog(dialog)
    }

    /** Actually place [text] on the OS clipboard + confirm to the user. Only reached after the
     *  private-entry confirmation (or directly for non-private entries). */
    private fun writeToSystemClipboard(text: String) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as SystemClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("CleverKeys", text))
        Toast.makeText(context, R.string.common_copied_to_clipboard, Toast.LENGTH_SHORT).show()
    }

    override fun on_clipboard_history_change() {
        // Suppress reload during inline edit to prevent view recreation that would
        // overwrite the user's in-progress text. Deferred reload fires on cancelEdit/save_edit.
        if (isEditing()) return
        // Skip if not attached — onAttachedToWindow will load fresh data
        if (viewScope == null) return
        if (isOnViewThread()) {
            loadDataAsync()
        } else {
            // The service notifies from whatever thread performed the change: a content-URI
            // capture (processClipUri) and every caller documented "call on IO" notify from a
            // background thread. loadDataAsync() flips dataReady, cancels the filter job and
            // invokes onResultsChanged — which repaints the manager's result summary — so it is
            // view work and must be posted; before this it ran on the caller's IO thread and
            // could throw CalledFromWrongThreadException out of the clipboard listener.
            postBackgroundReload()
        }
    }

    /**
     * Queue ONE reload for a burst of background-thread history changes. A multi-row operation
     * (bulk delete/pin/clean, an import, a capture that also prunes media) notifies once per row
     * from IO, and each posted reload cancels the previous load job and re-queries the whole tab —
     * so the pane would re-read the database once per row and repaint the result summary each
     * time, all while the user is still tapping. The first notification posts; the rest ride it.
     */
    private fun postBackgroundReload() {
        if (backgroundReloadPosted) return
        backgroundReloadPosted = true
        post {
            backgroundReloadPosted = false
            if (!isEditing() && viewScope != null) loadDataAsync()
        }
    }

    /**
     * Whether the caller is the thread that owns this view hierarchy. JVM unit tests build the
     * view without a Looper, where the android.jar stub throws; treating that as "the view
     * thread" keeps their direct, synchronous calls to [loadDataAsync] working.
     * [viewThreadOverride] lets a test place the caller on either side without a Looper.
     */
    private fun isOnViewThread(): Boolean = viewThreadOverride ?: try {
        Looper.myLooper() == Looper.getMainLooper()
    } catch (t: Throwable) {
        true
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        if (visibility == VISIBLE) {
            // Suppress reload during edit — same guard as on_clipboard_history_change().
            // Window visibility changes during keyboard redraw would otherwise trigger
            // view recreation that resets the EditText cursor and accumulates TextWatchers.
            if (!isEditing()) {
                loadDataAsync()
            }
        }
    }

    /**
     * Loads clipboard data asynchronously off the UI thread.
     * Cancels any in-flight load to prevent stale data from a previous request
     * overwriting fresher results (e.g., rapid tab switching).
     *
     * #71: This was previously synchronous in update_data(), causing 2-3s UI freezes
     * with large clipboard histories.
     */
    private fun loadDataAsync() {
        // Also the guard that makes listener callbacks from a running action's IO thread inert.
        if (bulkRunning) return
        dataReady = false
        filterJob?.cancel()
        filterPending = false
        onResultsChanged?.invoke()
        loadJob?.cancel()
        val loadingTab = currentTab
        loadJob = viewScope?.launch {
            var entries = withContext(Dispatchers.IO) {
                val database = ClipboardDatabase.getInstance(context)
                when (loadingTab) {
                    ClipboardTab.HISTORY -> service?.clearExpiredAndGetHistory() ?: emptyList()
                    ClipboardTab.PINNED -> database.getPinnedEntries()
                    ClipboardTab.TODOS -> database.getTodoEntries()
                }.map { service?.measureEntry(it) ?: it }
            }
            // Filter out media entries when text-only mode is active
            if (Config.globalConfig().clipboard_text_only) {
                entries = entries.filter { !it.isMedia }
            }
            acceptLoadedHistory(entries, loadingTab)
        }
    }

    /**
     * Main-thread completion of a load: atomically replace the tab's rows, drop selected rows
     * that vanished or changed, and refilter without resetting page or expand state. Rows of
     * [loadedTab] only reconcile a selection of that same tab, and a load for a tab the view
     * has already left is discarded.
     */
    @androidx.annotation.VisibleForTesting
    internal fun acceptLoadedHistory(entries: List<ClipboardEntry>, loadedTab: ClipboardTab = currentTab) {
        if (loadedTab != currentTab) return
        history = entries
        dataReady = true
        selection?.takeIf { it.tab == loadedTab }?.reconcile(entries)
        // resetView=false: preserve page position and expand states on data reload
        applyFilter(resetView = false)
    }

    /**
     * Reload data without updating the UI — used by tag panel to keep backing data fresh
     * so the entry list is current when the panel closes.
     */
    fun reloadInBackground() {
        loadDataAsync()
    }

    /**
     * Force a full data reload and UI update — used by ClipboardManager when tag panel closes.
     * Public wrapper for loadDataAsync().
     */
    fun loadDataForce() {
        loadDataAsync()
    }

    /** Date filter methods */
    fun isDateFilterEnabled(): Boolean = dateFilterEnabled

    fun isDateFilterBefore(): Boolean = dateFilterBefore

    fun getDateFilterTimestamp(): Long = dateFilterTimestamp

    fun setDateFilter(timestamp: Long, isBefore: Boolean) {
        dateFilterEnabled = true
        dateFilterTimestamp = timestamp
        dateFilterBefore = isBefore
        applyFilter()
    }

    fun clearDateFilter() {
        dateFilterEnabled = false
        dateFilterTimestamp = 0
        dateFilterBefore = false
        applyFilter()
    }

    // ─── Private-only filter methods (#156 — all tabs) ───

    /** Enable/disable the private-only filter (show only 🔒 entries). */
    fun setPrivateOnlyFilter(enabled: Boolean) {
        privateOnlyFilter = enabled
        applyFilter()
    }

    /** Whether the private-only filter is currently active. */
    fun isPrivateOnlyFilter(): Boolean = privateOnlyFilter

    // ─── Tag filter methods ───

    /** Set which tags to filter by and whether to match all (AND) or any (OR) */
    fun setTagFilter(selected: Set<String>, matchAll: Boolean) {
        tagFilterSelected = selected
        tagFilterMatchAll = matchAll
        applyFilter()
    }

    /** Currently selected tag filter set */
    fun getTagFilter(): Set<String> = tagFilterSelected

    /**
     * Tags carried by the current tab's LOADED rows, folded by identity — the set the filter
     * dialog offers as checkboxes. Empty while the tab has not loaded ([rowsReady] is false), and
     * the dialog says nothing rather than claiming there are no tags.
     *
     * The dialog used to ask the service instead (`getAllPinnedTags()` / `getAllTodoTags()`),
     * which is a second full-table read plus a `JSONArray` parse per row, **on the IME thread**,
     * every time the funnel was tapped — the very scan #203 moved off that thread for the tag
     * panel. The rows this view already holds were read by exactly that query on the load thread,
     * tags included (`getPinnedEntries`/`getTodoEntries` parse each row's tags), so the set costs
     * nothing here and cannot disagree with the rows the filter is about to act on.
     */
    fun knownTags(): Set<String> = TagIdentity.distinct(history.flatMap { it.tags })

    /** Whether the current tab's rows have finished their (off-thread) load. */
    fun rowsReady(): Boolean = dataReady

    /** Whether tag filter uses AND (true) or OR (false) semantics */
    fun isTagFilterMatchAll(): Boolean = tagFilterMatchAll

    // ─── Status filter methods (TODOS tab) ───

    /** Set which todo statuses are visible */
    fun setStatusFilter(active: Boolean, planned: Boolean, completed: Boolean) {
        statusFilterActive = active
        statusFilterPlanned = planned
        statusFilterCompleted = completed
        applyFilter()
    }

    /** Current status filter state: (active, planned, completed) */
    fun getStatusFilter(): Triple<Boolean, Boolean, Boolean> =
        Triple(statusFilterActive, statusFilterPlanned, statusFilterCompleted)

    // ─── Combined filter operations ───

    /** Clear all filters (date + private-only + tags + status) and reset to defaults */
    fun clearAllFilters() {
        dateFilterEnabled = false
        dateFilterTimestamp = 0
        dateFilterBefore = false
        sizeMinimum = 0L
        sizeMaximum = null
        privateOnlyFilter = false
        tagFilterSelected = emptySet()
        tagFilterMatchAll = false
        statusFilterActive = true
        statusFilterPlanned = false
        statusFilterCompleted = false
        applyFilter()
    }

    /** Whether any filter is active (non-default state) — used for filter icon tinting */
    fun hasActiveFilters(): Boolean {
        if (sizeMinimum > 0 || sizeMaximum != null) return true
        if (dateFilterEnabled) return true
        if (privateOnlyFilter) return true
        if (tagFilterSelected.isNotEmpty()) return true
        // D-3: the status filter is "active" whenever any status is hidden — INCLUDING the
        // default active-only state. applyFilter's hasStatusFilter uses the same predicate
        // ("the default state IS a filter": it drops planned/completed rows), and the icon
        // tint must agree or a status-cycled todo vanishes with no indicator.
        if (currentTab == ClipboardTab.TODOS) {
            if (!(statusFilterActive && statusFilterPlanned && statusFilterCompleted)) return true
        }
        return false
    }

    /**
     * Cycle todo status: active → planned → completed → active.
     * Updates via service (which notifies DB + triggers UI refresh).
     */
    private fun cycleTodoStatus(entry: ClipboardEntry) {
        val next = when (entry.todoStatus) {
            TodoEntry.STATUS_ACTIVE -> TodoEntry.STATUS_PLANNED
            TodoEntry.STATUS_PLANNED -> TodoEntry.STATUS_COMPLETED
            TodoEntry.STATUS_COMPLETED -> TodoEntry.STATUS_ACTIVE
            else -> TodoEntry.STATUS_ACTIVE
        }
        service?.setTodoStatus(entry.content, next, entry.mediaPath)
        loadDataAsync()
    }

    // ─── Swipe-to-delete gesture (GH #175 part 2) ───
    // Observed in dispatchTouchEvent, so it sees every event whether a row's text/button or the
    // list itself took the DOWN. Nothing changes until ClipboardSwipePolicy classifies the drag
    // as horizontal past the touch slop: taps, long-presses and vertical scrolling are exactly
    // as before. Once horizontal, the children get a CANCEL (no click or long-press fires), the
    // parent ScrollView is told not to intercept, and the row follows the finger.
    private var swipeTracker: ClipboardSwipeTracker? = null
    private var swipeVelocity: VelocityTracker? = null
    private var swipeRow: View? = null
    private var swipeEntry: ClipboardEntry? = null
    private var swipeClaimed = false

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> beginRowSwipe(ev)
            MotionEvent.ACTION_POINTER_DOWN ->
                // A second finger is a pinch or a mistake: a claimed swipe springs back.
                if (swipeTracker?.active == true) {
                    val claimed = swipeClaimed
                    abandonRowSwipe(springBack = true)
                    if (claimed) return true
                }
            MotionEvent.ACTION_MOVE -> if (moveRowSwipe(ev)) return true
            MotionEvent.ACTION_UP -> if (swipeClaimed) {
                finishRowSwipe(ev)
                return true
            }
            MotionEvent.ACTION_CANCEL -> if (swipeClaimed) {
                abandonRowSwipe(springBack = true)
                return true
            }
        }
        val handled = super.dispatchTouchEvent(ev)
        val action = ev.actionMasked
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            abandonRowSwipe(springBack = false)
        }
        return handled
    }

    /** Start tracking a possible swipe on the row under the finger, if a swipe may start now. */
    private fun beginRowSwipe(ev: MotionEvent) {
        abandonRowSwipe(springBack = false)
        val allowed = ClipboardSwipePolicy.swipeAllowed(
            settingEnabled = Config.globalConfig().clipboard_swipe_delete_enabled,
            selecting = selection != null,
            editing = isEditing(),
            tagMode = false,  // the tag panel replaces this list; no row is reachable
            bulkRunning = bulkRunning,
        )
        if (!allowed) return
        val pos = pointToPosition(ev.x.toInt(), ev.y.toInt())
        if (pos == INVALID_POSITION) return
        val entry = paginatedHistory.getOrNull(pos) ?: return
        val row = getChildAt(pos - firstVisiblePosition) ?: return
        val tracker = swipeTracker ?: ClipboardSwipeTracker(
            touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat(),
            flingVelocity = ClipboardSwipePolicy.flingVelocityPx(resources.displayMetrics.density),
        ).also { swipeTracker = it }
        tracker.down(ev.rawX, ev.rawY)
        swipeRow = row
        swipeEntry = entry
        swipeVelocity = (swipeVelocity ?: VelocityTracker.obtain()).also {
            it.clear()
            it.addMovement(ev)
        }
    }

    /** Feed a move; returns true when the move belongs to a claimed swipe (consumed here). */
    private fun moveRowSwipe(ev: MotionEvent): Boolean {
        val tracker = swipeTracker?.takeIf { it.active } ?: return false
        val row = swipeRow ?: return false
        swipeVelocity?.addMovement(ev)
        if (tracker.move(ev.rawX, ev.rawY)) {
            swipeClaimed = true
            // From now on neither the ScrollView nor any ancestor may steal the gesture.
            parent?.requestDisallowInterceptTouchEvent(true)
            // Cancel the children's pending click / long-press / pressed state.
            val cancel = MotionEvent.obtain(ev).apply { action = MotionEvent.ACTION_CANCEL }
            super.dispatchTouchEvent(cancel)
            cancel.recycle()
        }
        if (swipeClaimed) {
            row.translationX = tracker.dx
            row.alpha = ClipboardSwipePolicy.alpha(tracker.dx, row.width.toFloat())
            return true
        }
        // Classified vertical: stop watching so the scroll proceeds untouched.
        if (tracker.axis == ClipboardSwipePolicy.Axis.VERTICAL) abandonRowSwipe(springBack = false)
        return false
    }

    /** Release of a claimed swipe: commit past the threshold or on a fling, else spring back. */
    private fun finishRowSwipe(ev: MotionEvent) {
        val tracker = swipeTracker
        val row = swipeRow
        val entry = swipeEntry
        val velocity = swipeVelocity
        var velocityX = 0f
        if (velocity != null) {
            velocity.addMovement(ev)
            velocity.computeCurrentVelocity(VELOCITY_UNITS_PER_SECOND)
            velocityX = velocity.xVelocity
        }
        val commit = tracker != null && row != null &&
            tracker.release(velocityX, row.width.toFloat())
        // The row is hidden by the refilter; getView resets the recycled row's offset.
        if (commit && entry != null && deferDelete(entry)) {
            resetRowSwipeState()
        } else {
            abandonRowSwipe(springBack = true)
        }
    }

    /** Drop the gesture; a claimed row animates back into place when [springBack]. */
    private fun abandonRowSwipe(springBack: Boolean) {
        val row = swipeRow
        if (springBack && swipeClaimed && row != null) {
            row.animate().translationX(0f).alpha(1f).setDuration(SPRING_BACK_MS).start()
        }
        swipeTracker?.cancel()
        resetRowSwipeState()
    }

    private fun resetRowSwipeState() {
        swipeRow = null
        swipeEntry = null
        swipeClaimed = false
        swipeVelocity?.recycle()
        swipeVelocity = null
    }

    /**
     * TalkBack equivalent of the swipe: a "Delete" custom action on the row's text, which is the
     * row's focus stop, through the same deferred path (Undo appears in the result row). Not
     * gated by the swipe setting: that setting prevents accidental swipes, and a custom action
     * is always deliberate. One delegate per list, shared by every row; the row's entry rides in
     * the text view's tag, rebound on every getView, so a recycled row never acts on another
     * entry. [entry] null removes the action (edit and selection rows have their own deletes).
     */
    private fun bindDeleteAccessibilityAction(textView: TextView, entry: ClipboardEntry?) {
        textView.setTag(R.id.clipboard_entry_delete, entry)
        textView.accessibilityDelegate = if (entry == null) null
            else deleteActionDelegate ?: DeleteActionDelegate().also { deleteActionDelegate = it }
    }

    // Created on first bind (Objenesis-built test views inject their own).
    private var deleteActionDelegate: View.AccessibilityDelegate? = null

    /** Adds the "Delete" custom action and runs [deferDelete] for the host row's entry. */
    private inner class DeleteActionDelegate : View.AccessibilityDelegate() {
        override fun onInitializeAccessibilityNodeInfo(host: View, info: android.view.accessibility.AccessibilityNodeInfo) {
            super.onInitializeAccessibilityNodeInfo(host, info)
            info.addAction(android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction(
                R.id.clipboard_entry_delete, context.getString(R.string.common_delete)))
        }

        override fun performAccessibilityAction(host: View, action: Int, args: android.os.Bundle?): Boolean {
            val entry = host.getTag(R.id.clipboard_entry_delete) as? ClipboardEntry
            return if (action == R.id.clipboard_entry_delete && entry != null) deferDelete(entry)
            else super.performAccessibilityAction(host, action, args)
        }
    }

    /**
     * #130: paints one entry row with the active runtime theme's colors. Rows inflate
     * under the base XML style (wrong ?attr values for runtime themes), so the label
     * color is applied to the entry text and every action button's background tint
     * (the buttons are plain Views styled with `?attr/colorLabel` backgroundTint), and
     * the sub-label color to the provenance line. No-op when no runtime theme is active.
     */
    private fun applyRuntimeRowColors(row: View, textView: TextView, provenanceView: TextView) {
        val rc = runtimeColors ?: return
        // The rounded card is `?attr/colorKey` in XML, which resolves to the base style for
        // runtime (custom/decorative) themes. Retint the row's own drawable — never a shared
        // constant — so custom themes get the same card colour the pane chrome uses.
        if (rc.key != 0) {
            row.background?.mutate()?.setTint(rc.key)
        }
        if (rc.label != 0) {
            textView.setTextColor(rc.label)
            row.findViewById<EditText?>(R.id.clipboard_entry_edit_field)?.setTextColor(rc.label)
            val tint = android.content.res.ColorStateList.valueOf(rc.label)
            for (id in ENTRY_BUTTON_IDS) {
                row.findViewById<View?>(id)?.backgroundTintList = tint
            }
        }
        if (rc.subLabel != 0) {
            provenanceView.setTextColor(rc.subLabel)
            row.findViewById<EditText?>(R.id.clipboard_entry_edit_field)?.setHintTextColor(rc.subLabel)
        }
    }

    /**
     * Render one row in selection mode. Every tap target on the row toggles the same identity
     * (the entry object captured here, never a list position). The checkbox carries the
     * accessible name and checked state, so the text is hidden from TalkBack to avoid a
     * second, action-less focus stop for the same clipping.
     */
    private fun bindSelectionRow(
        row: View,
        entry: ClipboardEntry,
        textView: TextView,
        selectBox: CheckBox,
        thumbnailContainer: View,
    ) {
        val checked = isEntrySelected(entry)
        selectBox.visibility = VISIBLE
        selectBox.isChecked = checked
        selectBox.contentDescription =
            context.getString(R.string.clipboard_select_entry_descr, entry.content.take(SELECTION_LABEL_CHARS))
        runtimeColors?.label?.takeIf { it != 0 }?.let {
            selectBox.buttonTintList = android.content.res.ColorStateList.valueOf(it)
        }
        val toggle = View.OnClickListener { toggleSelection(entry) }
        val longToggle = View.OnLongClickListener { toggleSelection(entry); true }
        row.setOnClickListener(toggle)
        row.setOnLongClickListener(longToggle)
        // Hide the card wrapper itself from TalkBack (children remain reachable), so each
        // card exposes a single focus stop: the checkbox here, the clip text in normal mode.
        row.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        selectBox.setOnClickListener(toggle)
        textView.setOnClickListener(toggle)
        thumbnailContainer.setOnClickListener(toggle)
        // Long-press copies in normal mode; in selection mode it must not leak a clip to the
        // OS clipboard by accident, so it toggles like a tap.
        textView.setOnLongClickListener(longToggle)
        textView.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        textView.maxLines = if (entry.isMedia) 2 else 3
        textView.ellipsize = android.text.TextUtils.TruncateAt.END
        // Selected rows are tinted as well as checked, so the state is not colour-only
        // or checkbox-only. A foreground tint keeps the rounded card (and its runtime-theme
        // colour) intact; setBackgroundColor would replace the card drawable with a rectangle.
        row.foreground = if (checked) {
            android.graphics.drawable.ColorDrawable(selectedRowColor())
        } else null
    }

    /** Return a (possibly recycled) row to its non-selection state. */
    private fun resetSelectionRow(row: View, textView: TextView, selectBox: CheckBox) {
        selectBox.visibility = GONE
        selectBox.setOnClickListener(null)
        textView.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
        row.foreground = null
    }

    /** Translucent label colour (runtime theme aware) behind selected rows. */
    private fun selectedRowColor(): Int {
        val typed = android.util.TypedValue()
        val xml = if (context.theme.resolveAttribute(R.attr.colorLabel, typed, true)) typed.data else null
        val label = ClipboardPaneThemePolicy.effectiveColor(
            isRuntimeTheme = runtimeColors != null,
            runtimeColor = runtimeColors?.label ?: 0,
            xmlResolved = xml,
            fallback = android.graphics.Color.WHITE
        )
        return androidx.core.graphics.ColorUtils.setAlphaComponent(label, SELECTED_ROW_ALPHA)
    }

    inner class ClipboardEntriesAdapter : BaseAdapter() {
        override fun getCount(): Int = paginatedHistory.size

        override fun getItem(pos: Int): Any = paginatedHistory[pos]

        override fun getItemId(pos: Int): Long = paginatedHistory[pos].hashCode().toLong()

        override fun getView(pos: Int, v: View?, parent: ViewGroup): View {
            // Inflate with the adapter's parent so the card's XML layout params (its 8dp
            // gutters) survive. Inflating with a null root silently dropped them and left
            // GridView to generate bare MATCH_PARENT params — cards touched edge to edge.
            val view = v ?: android.view.LayoutInflater.from(context)
                .inflate(R.layout.clipboard_history_entry, parent, false)
            // A recycled row may carry a swipe offset or a running spring-back: rebind upright,
            // except the row the finger is dragging right now (its next move re-applies it).
            if (view !== swipeRow || !swipeClaimed) {
                view.animate().cancel()
                view.translationX = 0f
                view.alpha = 1f
            }

            val entry = paginatedHistory[pos]
            val text = entry.content
            val textView = view.findViewById<TextView>(R.id.clipboard_entry_text)
            val editField = view.findViewById<EditText>(R.id.clipboard_entry_edit_field)
            // D-7: inline save_edit failure line (Toasts are invisible in IME context)
            val editErrorView = view.findViewById<TextView>(R.id.clipboard_entry_edit_error)
            val expandButton = view.findViewById<View>(R.id.clipboard_entry_expand)
            val editButton = view.findViewById<View>(R.id.clipboard_entry_edit)
            val primaryButtons = view.findViewById<LinearLayout>(R.id.clipboard_entry_primary_buttons)
            val editButtons = view.findViewById<LinearLayout>(R.id.clipboard_entry_edit_buttons)
            val deleteRow = view.findViewById<LinearLayout>(R.id.clipboard_entry_delete_row)
            val secondaryButtons = view.findViewById<LinearLayout>(R.id.clipboard_entry_secondary_buttons)
            val thumbnailContainer = view.findViewById<FrameLayout>(R.id.clipboard_entry_thumbnail_container)
            val thumbnailView = view.findViewById<ImageView>(R.id.clipboard_entry_thumbnail)
            val playBadge = view.findViewById<ImageView>(R.id.clipboard_entry_play_badge)
            // #156: 🔒 badge — VISIBLE only for entries copied privately (never on the OS clipboard).
            val privateBadge = view.findViewById<TextView>(R.id.clipboard_entry_private_badge)
            // #156 / ARC-011: "Private copy · via <app>" — expanded rows only (design §8).
            val provenanceView = view.findViewById<TextView>(R.id.clipboard_entry_provenance)

            // Secondary row buttons (shown on tap-expand, tab-specific)
            val pinButton = view.findViewById<View>(R.id.clipboard_entry_addpin)
            val unpinButton = view.findViewById<View>(R.id.clipboard_entry_unpin)
            val todoButton = view.findViewById<View>(R.id.clipboard_entry_addtodo)
            val doneButton = view.findViewById<View>(R.id.clipboard_entry_done)
            val statusButton = view.findViewById<View>(R.id.clipboard_entry_status)
            val tagsButton = view.findViewById<View>(R.id.clipboard_entry_tags)
            // Delete is in the edit_buttons row (only visible during edit mode)
            val deleteButton = view.findViewById<View>(R.id.clipboard_entry_delete)
            // Selection-mode checkbox (GONE outside selection mode)
            val selectBox = view.findViewById<CheckBox>(R.id.clipboard_entry_select)

            // #130: under a runtime theme, override the row's base-style ?attr colors
            // (entry text + button tints) with the active theme's — same colors the pane
            // chrome and the keyboard itself use. Runs on every getView so recycled rows
            // are correct too. No-op for XML-style themes (runtimeColors == null).
            applyRuntimeRowColors(view, textView, provenanceView)

            // Bug #2 fix: match by content identity, not list position — survives list shifts
            val isEditingThis = editingOriginalContent != null && entry.content == editingOriginalContent

            // ── Edit mode: show EditText + save/cancel, hide normal UI ──
            if (isEditingThis) {
                textView.visibility = GONE
                editField.visibility = VISIBLE
                primaryButtons.visibility = GONE
                editButtons.visibility = VISIBLE
                deleteRow.visibility = VISIBLE
                secondaryButtons.visibility = GONE
                thumbnailContainer.visibility = GONE
                playBadge.visibility = GONE
                privateBadge.visibility = GONE  // #156: hidden during edit
                provenanceView.visibility = GONE  // ARC-011: hidden during edit
                // Edit and selection are mutually exclusive; reset recycled selection rows.
                resetSelectionRow(view, textView, selectBox)
                bindDeleteAccessibilityAction(textView, null)  // edit mode has its own delete

                // D-7: render any pending save failure inline; cleared when the user types.
                val errRes = editingErrorRes
                if (errRes != null) {
                    editErrorView.setText(errRes)
                    editErrorView.visibility = VISIBLE
                } else {
                    editErrorView.visibility = GONE
                }

                // Bug #3 fix: use in-progress text (not DB content) to survive view recreation.
                // Always set text+visibility — needed for correct height during measurement.
                val displayText = editingInProgressText ?: text
                editField.setText(displayText)

                // Restore cursor after setText (which resets to 0). Must run on EVERY
                // getView call, not just first render — ListView re-getViews after height
                // changes and the cursor would jump to 0 without this.
                val cursorPos = editingCursorPosition ?: displayText.length
                editField.setSelection(cursorPos.coerceIn(0, displayText.length))

                // Save button state — reflects current content on every render
                val saveButton = view.findViewById<View>(R.id.clipboard_entry_save)
                saveButton.isEnabled = displayText.isNotBlank()
                saveButton.alpha = if (displayText.isNotBlank()) 1.0f else 0.3f

                // Click listeners: setOnClickListener replaces previous, no accumulation.
                // Must be set on every getView because ListView may provide a recycled view
                // with different button widget instances than the initial render.
                saveButton.setOnClickListener { save_edit() }
                view.findViewById<View>(R.id.clipboard_entry_cancel).setOnClickListener { cancelEdit() }
                deleteButton.setOnClickListener { delete_entry(pos) }

                // TextWatcher: tag-based management prevents accumulation on view recycling.
                // Remove any existing watcher from THIS editField (via tag), then add fresh one.
                @Suppress("UNCHECKED_CAST")
                (editField.getTag(R.id.clipboard_entry_edit_field) as? android.text.TextWatcher)?.let {
                    editField.removeTextChangedListener(it)
                }
                val watcher = object : android.text.TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                    override fun afterTextChanged(s: android.text.Editable?) {
                        editingInProgressText = s?.toString()
                        // D-7: the user is addressing the failed save — retire the error line.
                        if (editingErrorRes != null) {
                            editingErrorRes = null
                            editErrorView.visibility = GONE
                        }
                        // NOTE: Do NOT update editingCursorPosition here.
                        // setText() resets cursor to 0 before our setSelection() corrects it.
                        // The TextWatcher fires between those two calls, capturing the wrong
                        // position (0). Cursor is tracked explicitly in insertEditText/backspace/etc.
                        val canSave = !s.isNullOrBlank()
                        saveButton.isEnabled = canSave
                        saveButton.alpha = if (canSave) 1.0f else 0.3f
                    }
                }
                editField.addTextChangedListener(watcher)
                editField.setTag(R.id.clipboard_entry_edit_field, watcher)
                editingTextWatcher = watcher

                // CRITICAL: Only cache editingEditText on first real render.
                // ListView.measureHeightOfChildren() calls getView() with SCRAP views for
                // height calculation after a newline changes the EditText height.
                // activeEditingEditText property recovers from stale scrap references,
                // but preventing the theft in the first place is the primary defense.
                if (editingEditText == null) {
                    editingEditText = editField
                }
                view.setOnClickListener(null)
                view.setOnLongClickListener(null)
                view.isClickable = false
                view.isLongClickable = false
                textView.setOnClickListener(null)
                textView.setOnLongClickListener(null)

                return view
            }

            // ── Normal mode: standard rendering ──
            textView.visibility = VISIBLE
            editField.visibility = GONE
            editErrorView.visibility = GONE  // D-7: recycled edit rows must not leak the error line
            editButtons.visibility = GONE
            deleteRow.visibility = GONE
            // #156: 🔒 badge on entries copied privately (marker travels through pin/todo copies).
            privateBadge.visibility = if (entry.isPrivate) VISIBLE else GONE

            // Clean up TextWatcher from recycled edit views. If this view was previously
            // used for editing (scrap or real), the watcher's lambda captures saveButton
            // and adapter context — remove it to prevent minor memory retention.
            @Suppress("UNCHECKED_CAST")
            (editField.getTag(R.id.clipboard_entry_edit_field) as? android.text.TextWatcher)?.let {
                editField.removeTextChangedListener(it)
                editField.setTag(R.id.clipboard_entry_edit_field, null)
            }

            // ── Media thumbnail rendering ──
            if (entry.isMedia) {
                thumbnailContainer.visibility = VISIBLE
                val thumbKey = entryKey(entry)
                val cachedThumb = if (entry.hasThumbnail) thumbnailCache.get(thumbKey) else null
                val inlineBlob = if (cachedThumb == null && entry.hasThumbnail) entry.thumbnailBlob else null
                when {
                    cachedThumb != null -> {
                        thumbnailView.setImageBitmap(cachedThumb)
                        thumbnailView.scaleType = ImageView.ScaleType.CENTER_CROP
                    }
                    inlineBlob != null -> {
                        // Bytes came with the entry (media captured this session): decode once,
                        // LRU-cache the bitmap so scrolling doesn't re-decode every frame.
                        val bitmap = BitmapFactory.decodeByteArray(inlineBlob, 0, inlineBlob.size)
                        if (bitmap != null) {
                            thumbnailCache.put(thumbKey, bitmap)
                            thumbnailView.setImageBitmap(bitmap)
                            thumbnailView.scaleType = ImageView.ScaleType.CENTER_CROP
                        } else {
                            thumbnailView.setImageResource(getMimeTypeIcon(entry.mimeType))
                            thumbnailView.scaleType = ImageView.ScaleType.CENTER_INSIDE
                        }
                    }
                    entry.thumbnailPending -> {
                        // Lazy thumbnails: list queries carry only an IS-NOT-NULL flag. Show the
                        // fallback icon now and pull the blob from the DB off the main thread;
                        // the completion rebinds and lands the bitmap in the cache.
                        thumbnailView.setImageResource(getMimeTypeIcon(entry.mimeType))
                        thumbnailView.scaleType = ImageView.ScaleType.CENTER_INSIDE
                        requestThumbnailLoad(entry, thumbKey)
                    }
                    else -> {
                        // No thumbnail — show MIME-type fallback icon
                        thumbnailView.setImageResource(getMimeTypeIcon(entry.mimeType))
                        thumbnailView.scaleType = ImageView.ScaleType.CENTER_INSIDE
                    }
                }
                // D-6: play badge for media that is ACTUALLY animated, per the header-parsing
                // detector (memoized per row). The old heuristic — `gif || (webp && mediaPath
                // != null)` — badged every WebP, because mediaPath is set for all saved media.
                val mime = entry.mimeType
                val isAnimated = if (mime == "image/gif" || mime == "image/webp") {
                    entry.mediaPath?.let { path ->
                        animatedCache.getOrPut(thumbKey) {
                            service?.isMediaAnimated(path, mime) ?: false
                        }
                    } ?: false
                } else {
                    false
                }
                playBadge.visibility = if (isAnimated) VISIBLE else GONE

                // For media entries, show MIME label + filename instead of content body
                textView.text = entry.getFormattedText(context)
            } else {
                thumbnailContainer.visibility = GONE
                playBadge.visibility = GONE

                // ── Todo status visual indicator (prefix + strikethrough) ──
                if (currentTab == ClipboardTab.TODOS && entry.todoStatus != null) {
                    val prefix = TodoEntry.statusPrefix(entry.todoStatus, context.resources)
                    // Non-breaking spaces so time suffix never wraps mid-unit
                    val timeStr = entry.metadataText(context)
                    val spannable = android.text.SpannableStringBuilder(prefix + entry.content).append(timeStr)

                    // Strikethrough the content portion (not prefix or timestamp) for completed
                    if (entry.todoStatus == TodoEntry.STATUS_COMPLETED) {
                        spannable.setSpan(
                            android.text.style.StrikethroughSpan(),
                            prefix.length,
                            prefix.length + entry.content.length,
                            android.text.Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
                        )
                    }
                    // #130: Dim timestamp suffix using the effective sub-label color: the
                    // runtime theme's value when one is active (the ?attr below resolves
                    // to the base style for runtime themes), else the theme attr, else a
                    // system fallback.
                    val typed = android.util.TypedValue()
                    context.theme.resolveAttribute(R.attr.colorSubLabel, typed, true)
                    val subLabelColor = ClipboardPaneThemePolicy.effectiveColor(
                        isRuntimeTheme = runtimeColors != null,
                        runtimeColor = runtimeColors?.subLabel ?: 0,
                        xmlResolved = typed.data.takeIf { it != 0 },
                        fallback = androidx.core.content.ContextCompat.getColor(
                            context, android.R.color.secondary_text_dark
                        )
                    )
                    spannable.setSpan(
                        android.text.style.ForegroundColorSpan(subLabelColor),
                        prefix.length + entry.content.length,
                        spannable.length,
                        android.text.Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
                    )
                    textView.text = spannable
                } else {
                    textView.text = entry.getFormattedText(context)
                }
            }

            // ── Selection mode: checkbox + whole-row toggle, no per-entry actions ──
            if (selection != null) {
                bindSelectionRow(view, entry, textView, selectBox, thumbnailContainer)
                bindDeleteAccessibilityAction(textView, null)  // bulk delete only in selection mode
                primaryButtons.visibility = GONE
                secondaryButtons.visibility = GONE
                deleteRow.visibility = GONE
                provenanceView.visibility = GONE
                return view
            }
            resetSelectionRow(view, textView, selectBox)
            // ── Swipe-to-delete's accessibility equivalent (GH #175 part 2) ──
            bindDeleteAccessibilityAction(textView, entry)

            // ── Expand state: Gboard-style readable cards by default, full text when expanded ──
            val isMultiLine = text.contains("\n")
            val isExpanded = expandedStates[entryKey(entry)] == true

            // Keep collapsed text cards button-free so the clip uses 100% of the card width
            // (matches Gboard: tap anywhere on the card to paste, hold for all actions & full text).
            // Media rows and expanded text rows still show the action buttons.
            primaryButtons.visibility = if (entry.isMedia || isExpanded) VISIBLE else GONE

            // Set maxLines based on expanded state (applies to all entries)
            if (isExpanded) {
                textView.maxLines = Int.MAX_VALUE
                textView.ellipsize = null
            } else {
                textView.maxLines = if (entry.isMedia) 2 else 4
                textView.ellipsize = android.text.TextUtils.TruncateAt.END
            }

            // Expand chevron shown for multi-line text, media rows, or any expanded card (so
            // long single-line clips expanded via "Show all" always have a collapse button).
            if (isMultiLine || entry.isMedia || isExpanded) {
                expandButton.visibility = VISIBLE
                expandButton.rotation = if (isExpanded) 180f else 0f
            } else {
                expandButton.visibility = GONE
            }

            // Show edit button for text entries only (media entries cannot be edited inline)
            editButton.visibility = if (!entry.isMedia) VISIBLE else GONE
            editButton.setOnClickListener {
                if (!isEditing()) edit_entry(pos)
            }

            // ── Secondary buttons: VISIBLE when expanded, GONE otherwise ──
            secondaryButtons.visibility = if (isExpanded && !isEditingThis) VISIBLE else GONE

            // ── Media delete affordance (maintainer report 2026-09, no GH issue) ──
            // Media rows cannot enter edit mode (edit_entry returns early for isMedia) —
            // and edit mode was the ONLY surface exposing the delete row, leaving media
            // entries undeletable from the UI. Deletion needs no edit precondition, so an
            // expanded media row shows the delete row directly. delete_entry routes per-tab
            // (history remove / unpin / un-todo) and the service deletes the on-disk media
            // file iff no other tab's COPY still references it. Text rows keep the existing
            // idiom: delete stays behind edit mode's deliberate friction.
            if (entry.isMedia) {
                deleteRow.visibility = if (isExpanded) VISIBLE else GONE
                deleteButton.setOnClickListener {
                    if (!isEditing()) delete_entry(pos)
                }
            }

            // ── #156 / ARC-011: provenance line, expanded rows only ──
            // The private-copy threat review (§6.2/§6.3/§6.6) accepted the content-injection
            // risk of the exported PROCESS_TEXT activity BECAUSE the entry detail names the
            // app that produced the row. Rendering it here is what makes that acceptance true.
            // Null source_package (pre-V5 rows, ordinary OS-clipboard captures) → no line at all.
            val provenance = if (isExpanded) provenanceText(entry) else null
            if (provenance != null) {
                provenanceView.text = provenance
                provenanceView.visibility = VISIBLE
            } else {
                provenanceView.visibility = GONE
            }

            // ── Tab-aware button visibility in secondary row ──
            // Delete is NOT here — it's gated behind edit mode in the edit_buttons row
            val cfg = Config.globalConfig()
            when (currentTab) {
                ClipboardTab.HISTORY -> {
                    // History: pin (if enabled), todo (if enabled)
                    pinButton.visibility = if (cfg.clipboard_pinned_enabled) VISIBLE else GONE
                    unpinButton.visibility = GONE
                    todoButton.visibility = if (cfg.clipboard_todo_enabled) VISIBLE else GONE
                    doneButton.visibility = GONE
                    statusButton.visibility = GONE
                    tagsButton.visibility = GONE
                }
                ClipboardTab.PINNED -> {
                    // Pinned: unpin, todo (if enabled), tags
                    pinButton.visibility = GONE
                    unpinButton.visibility = VISIBLE
                    todoButton.visibility = if (cfg.clipboard_todo_enabled) VISIBLE else GONE
                    doneButton.visibility = GONE
                    statusButton.visibility = GONE
                    tagsButton.visibility = VISIBLE
                }
                ClipboardTab.TODOS -> {
                    // Todos: done (mark completed), status cycle, tags
                    pinButton.visibility = GONE
                    unpinButton.visibility = GONE
                    todoButton.visibility = GONE
                    doneButton.visibility = VISIBLE
                    statusButton.visibility = VISIBLE
                    tagsButton.visibility = VISIBLE
                    // Status button alpha reflects current state
                    statusButton.alpha = when (entry.todoStatus) {
                        TodoEntry.STATUS_ACTIVE -> 1.0f
                        TodoEntry.STATUS_PLANNED -> 0.7f
                        TodoEntry.STATUS_COMPLETED -> 0.4f
                        else -> 1.0f
                    }
                }
            }

            // ── Click handlers ──
            // Tap ANYWHERE on a card (text or card padding) to paste immediately and close the
            // pane, matching Gboard. The card wrapper is hidden from TalkBack so screen-reader
            // users still get one clean focus stop per clip (textView, which carries the Delete
            // custom action).
            val pasteTap = View.OnClickListener {
                if (!isEditing()) {
                    paste_entry(pos)
                    onPasteDone?.invoke()
                }
            }
            view.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            view.setOnClickListener(pasteTap)
            textView.setOnClickListener(pasteTap)

            // Expand chevron also toggles
            expandButton.setOnClickListener {
                expandedStates[entryKey(entry)] = !isExpanded
                notifyDataSetChanged()
            }

            // The thumbnail is a media row's natural tap target — same toggle as the text.
            // Harmless for text rows (the container is GONE and receives no taps).
            thumbnailContainer.setOnClickListener {
                expandedStates[entryKey(entry)] = !isExpanded
                notifyDataSetChanged()
            }

            // Long-press ANYWHERE on the card opens the full actions sheet (Paste, partial paste,
            // Show all, Edit, Pin/Unpin, Add to Todos, Copy, Delete).
            val longPressActions = View.OnLongClickListener {
                if (isEditing()) return@OnLongClickListener true  // Block during edit
                showEntryActions(entry, pos) {
                    expandedStates[entryKey(entry)] = true
                    notifyDataSetChanged()
                }
                true
            }
            view.setOnLongClickListener(longPressActions)
            textView.setOnLongClickListener(longPressActions)

            // Primary row: paste (also closes the pane, matching direct card tap)
            view.findViewById<View>(R.id.clipboard_entry_paste).setOnClickListener {
                if (!isEditing()) {
                    paste_entry(pos)
                    onPasteDone?.invoke()
                }
            }

            // Secondary row: all guarded against edit mode
            pinButton.setOnClickListener {
                if (!isEditing()) pin_entry(pos)
            }
            unpinButton.setOnClickListener {
                // On PINNED tab, pin_entry() already unpins
                if (!isEditing()) pin_entry(pos)
            }
            todoButton.setOnClickListener {
                if (!isEditing()) todo_entry(pos)
            }
            doneButton.setOnClickListener {
                if (!isEditing()) {
                    // Toggle between active and completed
                    val newStatus = if (entry.todoStatus == TodoEntry.STATUS_COMPLETED)
                        TodoEntry.STATUS_ACTIVE else TodoEntry.STATUS_COMPLETED
                    service?.setTodoStatus(entry.content, newStatus, entry.mediaPath)
                    loadDataAsync()
                }
            }
            statusButton.setOnClickListener {
                if (!isEditing()) cycleTodoStatus(entry)
            }
            tagsButton.setOnClickListener {
                if (!isEditing()) {
                    onTagPanelRequested?.invoke(entry, currentTab)
                }
            }

            return view
        }
    }
}
