package tribixbite.cleverkeys

import android.content.Context
import android.content.SharedPreferences
import android.util.AttributeSet
import android.view.ContextThemeWrapper
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.BaseAdapter
import android.widget.GridView
import androidx.appcompat.widget.AppCompatTextView
import androidx.emoji2.text.EmojiCompat

class EmojiGridView(context: Context, attrs: AttributeSet?) :
    GridView(context, attrs), AdapterView.OnItemClickListener, AdapterView.OnItemLongClickListener {

    private var emojiArray: List<Emoji> = emptyList()
    private val lastUsed: MutableMap<Emoji, Int> = mutableMapOf()
    // Use the actual cell's themed paint, including system font fallback. Its typeface is the key
    // glyph answers are memoised under (see EmojiGlyphAnswers), so a theme change gets answers for
    // its own font rather than inheriting another's.
    private val glyphPaint: android.graphics.Paint by lazy {
        EmojiView(ContextThemeWrapper(context, R.style.emojiGridButton)).paint
    }
    private val glyphSupport = mutableMapOf<Emoji, Boolean>()
    private val textEmoticons by lazy {
        // The final resource group contains text faces, including two-character
        // ASCII faces and kaomoji that a punctuation-count heuristic misclassifies.
        Emoji.getEmojisByGroup(Emoji.getNumGroups() - 1).toHashSet()
    }
    private var saveScheduled = false  // Debounce flag for saveLastUsed

    /**
     * The write queued by [scheduleSaveLastUsed], 500 ms after the last selection.
     *
     * Deliberately holds **no reference to this view**: the payload is snapshotted into
     * [pendingSaveSet] / [pendingSavePrefs] on every selection (see [scheduleSaveLastUsed]). That is
     * what makes it safe to leave queued across a detach — a `Runnable` closing over `this` would keep the whole
     * detached view (and its adapter and bitmaps) alive for half a second, which is the leak the
     * old View-scoped `postDelayed` avoided only by losing the write instead.
     */
    private val saveLastUsedRunnable = Runnable {
        saveScheduled = false
        val prefs = pendingSavePrefs ?: return@Runnable
        val set = pendingSaveSet ?: return@Runnable
        pendingSavePrefs = null
        pendingSaveSet = null
        try {
            prefs.edit().putStringSet(LAST_USE_PREF, set).apply()
        } catch (_: Exception) {
            // A failed write must not take the IME down; the next selection re-arms the debounce.
        }
    }

    private var pendingSavePrefs: SharedPreferences? = null
    private var pendingSaveSet: Set<String>? = null

    // #41 v8: Reference to search manager for bypassing search routing on emoji selection
    private var searchManager: EmojiSearchManager? = null
    // #41 v10: Reference to service for suggestion bar messages (Toast suppressed on Android 13+ IME)
    private var service: CleverKeysService? = null

    // v1.2.6: Tooltip manager for displaying emoji names on long-press
    // Uses PopupWindow for reliable display within IME context
    /**
     * Long-press name bubble, created on the first long-press and never before.
     *
     * Deliberately not `by lazy`: the only other thing that touches it is [dismissTooltip], which
     * must be able to run when there is nothing to dismiss. A `lazy` accessor there built the
     * PopupWindow, its container and two TextViews on the first detach of a pane the user may only
     * ever have tapped in — once per pane visit, on the main thread, to dismiss a bubble that was
     * never created.
     */
    private var tooltipManager: EmojiTooltipManager? = null
    private val tooltipDismissHandler = android.os.Handler(android.os.Looper.getMainLooper())

    /**
     * Set the search manager reference.
     * #41 v8: Needed to temporarily disable search routing when emoji is selected.
     */
    fun setSearchManager(manager: EmojiSearchManager) {
        this.searchManager = manager
    }

    /**
     * Set the service reference.
     * #41 v10: Needed for showing emoji name in suggestion bar on long-press.
     */
    fun setService(service: CleverKeysService) {
        this.service = service
    }

    init {
        Emoji.init(context.resources)
        onItemClickListener = this
        onItemLongClickListener = this  // Long-press shows emoji name in tooltip
        loadLastUsed()
        showBrowseEntry()
        setupScrollListener()  // v1.2.6: Dismiss tooltip on scroll
    }

    // What the grid shows now, so it can be re-filtered once EmojiCompat finishes loading.
    private var shownGroup = GROUP_LAST_USE
    private var shownQuery: String? = null
    private var configuredColumns = EmojiGridDensity.DEFAULT_COLUMNS
    private var currentCellMetrics: EmojiGridDensity.CellMetrics? = null
    private val defaultEmojiTextSizePx: Float by lazy {
        context.resources.getDimension(R.dimen.emoji_text_size)
    }

    init {
        applyGridDensity(
            runCatching { Config.globalConfig().emoji_grid_columns }
                .getOrDefault(EmojiGridDensity.DEFAULT_COLUMNS)
        )
    }

    /**
     * Apply the user's preferred emojis-per-row setting (5–9) and scale cell dimensions so
     * larger rows grow crisply and narrower screens avoid clipping.
     */
    fun applyGridDensity(columns: Int) {
        val clamped = EmojiGridDensity.clampColumns(columns)
        val metrics = EmojiGridDensity.cellMetrics(
            gridWidthPx = width,
            horizontalSpacingPx = horizontalSpacing,
            density = resources.displayMetrics.density,
            defaultTextSizePx = defaultEmojiTextSizePx,
            columns = clamped
        )
        val changed = configuredColumns != clamped || currentCellMetrics != metrics
        configuredColumns = clamped
        currentCellMetrics = metrics
        if (numColumns != clamped) {
            numColumns = clamped
        }
        if (changed) {
            (adapter as? EmojiViewAdapter)?.updateCellMetrics(metrics)
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w > 0 && w != oldw) {
            val metrics = EmojiGridDensity.cellMetrics(
                gridWidthPx = w,
                horizontalSpacingPx = horizontalSpacing,
                density = resources.displayMetrics.density,
                defaultTextSizePx = defaultEmojiTextSizePx,
                columns = configuredColumns
            )
            if (currentCellMetrics != metrics) {
                currentCellMetrics = metrics
                (adapter as? EmojiViewAdapter)?.updateCellMetrics(metrics)
            }
        }
    }

    /** Whether anything has been used yet — recents is only a real group once it is. */
    /**
     * Fired from [populate] — the one place the grid's contents change — with the query the landing
     * belongs to (null for a category) and how many cells it left.
     *
     * The pane's "No emoji found" message used to be decided once, by `EmojiSearchManager` from the
     * count a keystroke got back. The grid then re-filters itself when EmojiCompat's font settles
     * ([refilter]), so a query whose matches were not drawable *yet* showed the message and then
     * populated behind it — a "no results" that outlives the results. Reporting every landing is
     * what lets the rule in [EmojiEmptyStatePolicy] be re-answered at each one.
     */
    var onResultsChanged: ((query: String?, count: Int) -> Unit)? = null

    fun hasRecentEmojis(): Boolean = lastUsed.isNotEmpty()

    /**
     * Browse entry (pane open, cleared query, cleared search): recents when there is history, else
     * the first group. The pane used to force recents from [EmojiSearchManager], so a user with no
     * history — a fresh install, or after clearing app data — opened onto an empty grid with no
     * explanation (the "No emoji found" view is only armed by a search). The rule is
     * [EmojiBrowseEntryPolicy]'s, and it is applied here so every entry shares it.
     */
    fun showBrowseEntry() {
        setEmojiGroup(GROUP_LAST_USE)
    }

    /**
     * The group actually on screen.
     *
     * Not the same as the last one requested: the pane opens on [GROUP_LAST_USE] only when there
     * is history, otherwise it opens on group 0. The category bar keys its selected state off
     * this, so the highlighted button is the group being shown rather than the one that was asked
     * for. (2026-11-21, `gif`/look pass.)
     */
    fun currentGroup(): Int = shownGroup

    /**
     * #181: EmojiCompat (androidx.emoji2, initialised by androidx.startup when a font provider
     * exists) loads its font asynchronously. Until it settles, renderability answers are not
     * cached; when it finishes, the current grid is filtered again so emoji it can draw appear.
     */
    private val emojiCompatLoaded = object : EmojiCompat.InitCallback() {
        override fun onInitialized() = refilter()
        override fun onFailed(throwable: Throwable?) = refilter()
    }

    private fun refilter() {
        post {
            glyphSupport.clear()
            // The user is looking at THIS view and has scrolled it themselves; the font settling is
            // not their input, so re-apply without resetting the scroll (FILTER_SETTLED).
            shownQuery?.let { applySearch(it, EmojiGridUpdate.FILTER_SETTLED) }
                ?: applyGroup(shownGroup, EmojiGridUpdate.FILTER_SETTLED)
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (EmojiCompatGlyphs.isLoading()) EmojiCompat.get().registerInitCallback(emojiCompatLoaded)
    }

    override fun onDetachedFromWindow() {
        // EmojiCompat is a process singleton: never let it hold this view.
        if (EmojiCompat.isConfigured()) EmojiCompat.get().unregisterInitCallback(emojiCompatLoaded)
        // The tooltip and its auto-dismiss are pure decoration: dropping them on detach is
        // correct, and clearing the handler here also releases its reference to this view.
        dismissTooltip()
        // saveLastUsedRunnable is deliberately NOT cancelled: it holds no reference to this view
        // (see saveLastUsedRunnable) and carries the user's last selection to disk. Cancelling it
        // here is what lost that write.
        super.onDetachedFromWindow()
    }

    fun setEmojiGroup(group: Int) {
        applyGroup(group, EmojiGridUpdate.GROUP)
    }

    private fun applyGroup(group: Int, update: EmojiGridUpdate) {
        // The recents chip exists from the first launch, when recents has nothing in it: painting
        // it was a blank grid with no explanation (the "No emoji found" view is only armed by a
        // search). Resolve it here, at the one funnel every browse entry and chip tap goes
        // through, so no path can show an empty recents grid — see [EmojiBrowseEntryPolicy].
        shownGroup = if (group == GROUP_LAST_USE && !hasRecentEmojis()) {
            EmojiBrowseEntryPolicy.entryGroup(false, GROUP_LAST_USE, 0)
        } else {
            group
        }
        shownQuery = null
        // Keyed off the RESOLVED group: asking for recents with no history must paint the first
        // group, not `getLastEmojis()` (which is empty — the blank pane this fixes).
        val list = if (shownGroup == GROUP_LAST_USE) {
            getLastEmojis()
        } else if (shownGroup == GROUP_SEARCH) {
            emptyList() // Will be populated by search
        } else {
            Emoji.getEmojisByGroup(shownGroup)
        }
        populate(list.filter(::isRenderable), update)
    }

    /**
     * #41: Search emojis by name and display results.
     * @param query The search query
     * @return Number of results found
     */
    fun searchEmojis(query: String): Int = applySearch(query, EmojiGridUpdate.SEARCH)

    private fun applySearch(query: String, update: EmojiGridUpdate): Int {
        shownQuery = query
        val list = if (query.isBlank()) {
            getLastEmojis() // Show last used when empty
        } else {
            Emoji.searchByName(query)
        }
        val filtered = list.filter(::isRenderable)
        populate(filtered, update)
        return filtered.size
    }

    /**
     * The one place the grid's contents change.
     *
     * The adapter is created once and its list swapped afterwards: replacing it on every update
     * (`adapter = EmojiViewAdapter(…)`) reset the scroll position each time, which is what turned
     * the EmojiCompat re-filter into a jump back to the top. `notifyDataSetChanged` keeps the
     * position; [update]'s `resetScroll` is the only thing that overrides it.
     */
    private fun populate(list: List<Emoji>, update: EmojiGridUpdate) {
        // Every content swap — a group tap, a keystroke in the search box, the EmojiCompat
        // re-filter — rebinds the cells under any open tooltip. Its text names the emoji that
        // used to be at that position, so it must not outlive the swap (it could otherwise read
        // "grinning" over a completely different emoji for the rest of its 2 s).
        dismissTooltip()
        emojiArray = list
        // Report every landing, including the EmojiCompat re-filter and the first population (which
        // returns below after creating the adapter). `shownQuery` is set by the caller before it
        // gets here, and is null for a category.
        onResultsChanged?.invoke(shownQuery, emojiArray.size)
        val existing = adapter as? EmojiViewAdapter
        if (existing == null) {
            adapter = EmojiViewAdapter(context, emojiArray, currentCellMetrics)
            return
        }
        existing.update(emojiArray)
        if (update.resetScroll) setSelection(0)
    }

    /**
     * #181: hide an emoji only when nothing can draw it. The emoji cells are AppCompatTextViews,
     * which render through EmojiCompat when it is loaded (its downloadable font can be newer
     * than the system font), so a sequence it supports counts as drawable even when the system
     * font lacks it. Without EmojiCompat (e.g. no font provider), the system font decides.
     */
    private fun isRenderable(emoji: Emoji): Boolean {
        glyphSupport[emoji]?.let { return it }
        val text = emoji.kv().getString()
        // Glyph answers are a property of the font and of EmojiCompat's state, not of this view: a
        // grid is rebuilt on every pane open, so answering from this view alone re-probed the whole
        // shown group (and every search hit) on the main thread each time. `EmojiGlyphAnswers` is
        // keyed by the typeface and voided whenever EmojiCompat's state changes, so a stale answer
        // — a hidden emoji it can now draw, or a blank tile it cannot — cannot survive the font.
        val answerState = EmojiCompatGlyphs.loadState()
        val typeface = glyphPaint.typeface
        EmojiGlyphAnswers.get(typeface, text, answerState)?.let {
            glyphSupport[emoji] = it
            return it
        }
        val renderable = EmojiGlyphSupport.hasDisplayGlyph(
            text, emoji in textEmoticons
        ) { glyphPaint.hasGlyph(it) || EmojiCompatGlyphs.supports(it) }
        if (!EmojiCompatGlyphs.isLoading()) {
            glyphSupport[emoji] = renderable
            EmojiGlyphAnswers.put(typeface, text, answerState, renderable)
        }
        return renderable
    }

    override fun onItemClick(parent: AdapterView<*>?, v: View, pos: Int, id: Long) {
        // `pos` is the position the AdapterView resolved for the gesture, and the list can shrink
        // between the DOWN that started it and the UP that clicks: the EmojiCompat re-filter posts
        // a `refilter()` that replaces the whole group, and a search landing replaces the group with
        // a handful of hits. Indexing a stale position threw IndexOutOfBoundsException out of the
        // click handler — on the IME's main thread, where nothing catches it and the keyboard
        // process dies. The long-press handler next to this one has always refused the same stale
        // positions; this is the same guard, first, before anything else runs.
        if (pos < 0 || pos >= emojiArray.size) return

        val config = Config.globalConfig()
        val emoji = emojiArray[pos]
        // The stored number is a RECENCY RANK, not a use count: one above everything already in the
        // history, so this selection sorts first in the recents group no matter how often the other
        // entries have been used. A count here made "recents" a most-used list — the emoji just
        // picked landed below every emoji that had been tapped more often.
        lastUsed[emoji] = EmojiRecentsPolicy.nextRank(lastUsed.values)
        // Keep the history bounded before the debounced write snapshots it: the snapshot below
        // serialises the whole map, so an unbounded map made every tap's write grow too.
        pruneRecents()

        // #41 v8: Temporarily disable search routing so emoji goes to app, not search bar
        searchManager?.onEmojiSelected()

        config.handler?.key_up(emoji.kv(), Pointers.Modifiers.EMPTY)

        // #41 v8: Re-enable search routing for continued searching
        searchManager?.onEmojiInserted()

        scheduleSaveLastUsed()
    }

    /**
     * Debounced save - batches rapid emoji selections into single write
     */
    private fun scheduleSaveLastUsed() {
        // Snapshot the payload on EVERY selection, before the debounce guard below.
        //
        // The queued runnable holds no reference to this view (see [saveLastUsedRunnable]), so the
        // payload captured here is the only thing it can write. Taking that snapshot only when the
        // window was *armed* meant the write carried the state at arm time: tap 😀 then 😂 within
        // 500 ms, stop, and the write at the deadline persisted `{😀}` while `lastUsed` held both —
        // 😂 was in recents for the rest of the session and gone after the IME was restarted. The
        // guard stays (one queued write per burst, still 500 ms after the first selection); what it
        // must not do is freeze what that write contains.
        //
        // NOT `postDelayed` on the View: a detached View's queue is discarded, and this pane is
        // detached on every switch back to the keyboard — so tapping the grid's close button
        // within the 500 ms window cancelled the write entirely. A process-wide handler keeps the
        // deadline alive past detach.
        pendingSavePrefs = try {
            emojiSharedPreferences()
        } catch (_: Exception) {
            null
        }
        pendingSaveSet = lastUsed.map { (emoji, count) -> "$count-${emoji.kv().getString()}" }.toSet()

        if (saveScheduled) return
        saveScheduled = true
        if (pendingSavePrefs == null) {
            saveScheduled = false
            return
        }
        MAIN_HANDLER.postDelayed(saveLastUsedRunnable, 500)
    }

    /**
     * v1.2.6: Long-press handler to show emoji name in tooltip popup.
     * Uses PopupWindow for reliable display within IME context (Toast has issues).
     */
    override fun onItemLongClick(parent: AdapterView<*>?, view: View?, pos: Int, id: Long): Boolean {
        if (pos < 0 || pos >= emojiArray.size || view == null) return false

        val emoji = emojiArray[pos]
        val emojiStr = emoji.kv().getString()
        val name = Emoji.getEmojiName(emojiStr) ?: "unknown"

        // Show tooltip anchored to the pressed emoji cell
        val tooltip = tooltipManager ?: EmojiTooltipManager(context).also { tooltipManager = it }
        tooltip.show(view, emojiStr, name)

        // Auto-dismiss after 2 seconds. The queued lambda captures the manager, not this view: a
        // `Handler` message outliving the press must not keep the grid (and its adapter) alive.
        tooltipDismissHandler.removeCallbacksAndMessages(null)
        tooltipDismissHandler.postDelayed({ tooltip.dismiss() }, TOOLTIP_AUTO_DISMISS_MS)

        return true  // Consume the event
    }

    /**
     * Hide the long-press tooltip and cancel its auto-dismiss, if either exists.
     *
     * The one place the bubble is taken down: a scroll, a content swap ([populate]) and a detach all
     * go through here, so none of them can leave a popup anchored to a cell whose contents have
     * changed, and none of them builds a manager just to dismiss nothing.
     */
    private fun dismissTooltip() {
        tooltipDismissHandler.removeCallbacksAndMessages(null)
        tooltipManager?.dismiss()
    }

    /**
     * Set up scroll listener to dismiss tooltip when scrolling.
     */
    private fun setupScrollListener() {
        setOnScrollListener(object : OnScrollListener {
            override fun onScrollStateChanged(view: android.widget.AbsListView?, scrollState: Int) {
                if (scrollState != OnScrollListener.SCROLL_STATE_IDLE) dismissTooltip()
            }

            override fun onScroll(
                view: android.widget.AbsListView?,
                firstVisibleItem: Int,
                visibleItemCount: Int,
                totalItemCount: Int
            ) {
                // Not needed
            }
        })
    }

    /** Recently used, most recent first: descending recency rank (see [EmojiRecentsPolicy.nextRank]). */
    private fun getLastEmojis(): List<Emoji> {
        val list = lastUsed.keys.toMutableList()
        list.sortByDescending { lastUsed[it] ?: 0 }
        return list
    }

    private fun loadLastUsed() {
        lastUsed.clear()
        val prefs = try {
            emojiSharedPreferences()
        } catch (_: Exception) {
            return
        }

        val lastUseSet = prefs.getStringSet(LAST_USE_PREF, null) ?: return

        // Format "rank-emoji". On an install that stored use counts here, the numbers are read as
        // ranks: the relative order is the one that build displayed, and every new selection takes a
        // rank above all of them (EmojiRecentsPolicy.nextRank).
        for (emojiData in lastUseSet) {
            val data = emojiData.split("-", limit = 2)
            if (data.size != 2) continue

            val emoji = Emoji.getEmojiByString(data[1]) ?: continue
            lastUsed[emoji] = data[0].toIntOrNull() ?: continue
        }
        // An install that has been in use since before the cap existed can hand over years of
        // taps; bound it here so the first pane open does not have to page through all of them.
        pruneRecents()
    }

    /**
     * Forget the least-used recents entries once the history passes
     * [EmojiRecentsPolicy.MAX_RECENTS].
     *
     * Called from the only two places the history can grow: [loadLastUsed] (a legacy blob) and
     * [onItemClick] (this session's selections, before the debounced write snapshots the map). Nothing
     * else removes entries, deliberately — filtering the *view* must never touch persistent
     * history (`Issue118EmojiOverflowTest` pins that).
     */
    private fun pruneRecents() {
        if (lastUsed.size <= EmojiRecentsPolicy.MAX_RECENTS) return
        // Keyed by emoji string: `Emoji` has no `equals`, and the string is the identity the
        // persisted "rank-emoji" format and `getEmojiByString` both use.
        val ranks = lastUsed.entries.associate { (emoji, rank) -> emoji.kv().getString() to rank }
        val evicted = EmojiRecentsPolicy.evicted(ranks)
        if (evicted.isEmpty()) return
        lastUsed.keys.removeAll { it.kv().getString() in evicted }
    }

    private fun emojiSharedPreferences(): SharedPreferences {
        return context.getSharedPreferences("emoji_last_use", Context.MODE_PRIVATE)
    }

    class EmojiView(context: Context) : AppCompatTextView(context) {
        private var defaultTextSize: Float = 0f
        private val density = context.resources.displayMetrics.density
        private var activeMetrics: EmojiGridDensity.CellMetrics? = null

        init {
            // Store the default text size from theme for regular emojis
            defaultTextSize = textSize
            // Ensure single line for emoticons
            maxLines = 1
            isSingleLine = true
            // Add vertical padding to prevent overlap between rows
            val verticalPadding = (4 * density).toInt()
            val horizontalPadding = (2 * density).toInt()
            setPadding(horizontalPadding, verticalPadding, horizontalPadding, verticalPadding)
            // Ensure minimum height for consistent row spacing
            minHeight = (36 * density).toInt()
            // #118: ellipsize is set per-cell in setEmoji() — only emoticons
            // truncate; real emojis must clip so wider-than-cell glyphs on
            // high-DPI / custom-font devices don't collapse to "…".
        }

        fun applyMetrics(metrics: EmojiGridDensity.CellMetrics?) {
            activeMetrics = metrics
            if (metrics != null) {
                setPadding(
                    metrics.horizontalPaddingPx,
                    metrics.verticalPaddingPx,
                    metrics.horizontalPaddingPx,
                    metrics.verticalPaddingPx
                )
                minHeight = metrics.minHeightPx
            } else {
                val verticalPadding = (4 * density).toInt()
                val horizontalPadding = (2 * density).toInt()
                setPadding(horizontalPadding, verticalPadding, horizontalPadding, verticalPadding)
                minHeight = (36 * density).toInt()
            }
        }

        fun setEmoji(emoji: Emoji) {
            val emojiStr = emoji.kv().getString()
            text = emojiStr

            // Detect text emoticons (multi-character, ASCII-based like kaomoji)
            // Regular emojis: short strings mostly made of surrogate pairs or high codepoints
            // Emoticons: longer strings with ASCII characters like :) or ¯\_(ツ)_/¯
            val isTextEmoticon = isEmoticon(emojiStr)

            if (isTextEmoticon) {
                // Scale text size based on emoticon length and configured column density
                val len = emojiStr.length
                val baseSize = when {
                    len <= 3 -> 14f   // Short: :) :D
                    len <= 6 -> 11f   // Medium: ;-) :-P
                    len <= 10 -> 8f   // Long: (╯°□°)
                    else -> 6f        // Very long: ¯\_(ツ)_/¯
                }
                val scaledSize = baseSize * (activeMetrics?.emoticonScale ?: 1f)
                setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, scaledSize)
                ellipsize = android.text.TextUtils.TruncateAt.END
            } else {
                // Regular emoji - scale from density metrics when configured, else theme default
                val sizePx = activeMetrics?.textSizePx ?: defaultTextSize
                setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, sizePx)
                // #118: clip wider-than-cell emoji glyphs instead of collapsing
                // them to "…" on high-DPI / custom-font devices.
                ellipsize = null
            }
        }

        /**
         * Detect if a string is a text emoticon vs a Unicode emoji.
         * Text emoticons contain ASCII punctuation/letters, while emojis are mostly
         * high Unicode codepoints (surrogate pairs) or emoji symbols (U+1F000+).
         */
        private fun isEmoticon(str: String): Boolean {
            if (str.length <= 2) return false  // Single emoji can be 1-2 chars (with variation selector)

            // Count ASCII printable chars (common in emoticons)
            var asciiCount = 0
            var emojiCount = 0
            for (char in str) {
                when {
                    char.code in 0x20..0x7E -> asciiCount++  // ASCII printable
                    Character.isHighSurrogate(char) || Character.isLowSurrogate(char) -> emojiCount++
                    char.code >= 0x2600 -> emojiCount++  // Unicode symbols/emoji
                }
            }

            // If more ASCII than emoji codepoints, it's likely an emoticon
            return asciiCount > emojiCount
        }
    }

    class EmojiViewAdapter(
        context: Context,
        emojiArray: List<Emoji>?,
        private var cellMetrics: EmojiGridDensity.CellMetrics? = null
    ) : BaseAdapter() {

        private val buttonContext = ContextThemeWrapper(context, R.style.emojiGridButton)

        private var emojiArray: List<Emoji>? = emojiArray

        /** Swap the contents in place — one adapter per grid, so `notifyDataSetChanged` keeps the scroll. */
        fun update(list: List<Emoji>?) {
            emojiArray = list
            notifyDataSetChanged()
        }

        fun updateCellMetrics(metrics: EmojiGridDensity.CellMetrics?) {
            if (cellMetrics == metrics) return
            cellMetrics = metrics
            notifyDataSetChanged()
        }

        override fun getCount(): Int {
            return emojiArray?.size ?: 0
        }

        override fun getItem(pos: Int): Any? {
            return emojiArray?.get(pos)
        }

        override fun getItemId(pos: Int): Long = pos.toLong()

        override fun getView(pos: Int, convertView: View?, parent: ViewGroup): View {
            val view = (convertView as? EmojiView) ?: EmojiView(buttonContext)
            view.applyMetrics(cellMetrics)
            emojiArray?.get(pos)?.let { view.setEmoji(it) }
            return view
        }
    }

    companion object {
        const val GROUP_LAST_USE = -1
        const val GROUP_SEARCH = -2  // #41: Search mode
        private const val LAST_USE_PREF = "emoji_last_use"

        /** How long the long-press name bubble stays up (v1.2.6). */
        private const val TOOLTIP_AUTO_DISMISS_MS = 2000L

        /**
         * Main-looper handler for the recents write. Process-lifetime, not per-view: a detached
         * View's own queue is discarded, which is what used to swallow the last selection.
         */
        private val MAIN_HANDLER = android.os.Handler(android.os.Looper.getMainLooper())
    }
}

/** EmojiCompat's view of a sequence, when it is configured and loaded (#181). */
internal object EmojiCompatGlyphs {

    /** No EmojiCompat instance at all: a state of its own, never one of the platform's values. */
    private const val NOT_CONFIGURED = -1

    fun isLoading(): Boolean =
        EmojiCompat.isConfigured() && EmojiCompat.get().loadState == EmojiCompat.LOAD_STATE_LOADING

    /**
     * The state answers are stamped with (see [GlyphAnswerCache]).
     *
     * A transition — downloadable font arrived, or failed — changes which emoji are drawable, and
     * every memoised answer computed under the previous state must be dropped. Keying on this value
     * does that without any caller having to remember to clear anything.
     */
    fun loadState(): Int =
        if (EmojiCompat.isConfigured()) EmojiCompat.get().loadState else NOT_CONFIGURED

    fun supports(text: String): Boolean {
        if (!EmojiCompat.isConfigured()) return false
        val compat = EmojiCompat.get()
        if (compat.loadState != EmojiCompat.LOAD_STATE_SUCCEEDED) return false
        // Int.MAX_VALUE: any emoji version EmojiCompat's metadata knows is acceptable.
        return compat.getEmojiMatch(text, Int.MAX_VALUE) == EmojiCompat.EMOJI_SUPPORTED
    }
}

/**
 * Process-wide glyph answers, shared by every grid the pane builds.
 *
 * Each grid still keeps its own [EmojiGridView.glyphSupport] map (a per-view hit is a plain map
 * lookup), but a miss now falls back to this memo instead of re-probing the font: the answers depend
 * on the typeface the cells render with and on EmojiCompat's state, both of which
 * [GlyphAnswerCache] keys on, so surviving the view that produced them is safe.
 */
internal object EmojiGlyphAnswers {

    private val cache = GlyphAnswerCache<android.graphics.Typeface>()

    /** Null typeface (the paint's default font) is not a stable key: answer from the probe instead. */
    fun get(typeface: android.graphics.Typeface?, text: String, state: Int): Boolean? =
        typeface?.let { cache.get(it, text, state) }

    fun put(typeface: android.graphics.Typeface?, text: String, state: Int, answer: Boolean) {
        if (typeface == null) return
        cache.put(typeface, text, state, answer)
    }
}

/** Android-free glyph policy shared by category, recent and search presentation. */
internal object EmojiGlyphSupport {
    /** Check emoji ligatures as a unit, but text faces as separate visible glyphs. */
    fun hasDisplayGlyph(
        text: String,
        isTextEmoticon: Boolean,
        hasGlyph: (String) -> Boolean
    ): Boolean {
        if (text.isEmpty()) return false
        if (!isTextEmoticon) return hasGlyph(text)
        var offset = 0
        while (offset < text.length) {
            val codePoint = text.codePointAt(offset)
            val end = offset + Character.charCount(codePoint)
            // These affect shaping or spacing and need no standalone glyph.
            val type = Character.getType(codePoint)
            if (!Character.isWhitespace(codePoint) &&
                type != Character.FORMAT.toInt() &&
                type != Character.CONTROL.toInt() &&
                codePoint !in 0xFE00..0xFE0F && codePoint !in 0xE0100..0xE01EF &&
                !hasGlyph(text.substring(offset, end))) return false
            offset = end
        }
        return true
    }
}
