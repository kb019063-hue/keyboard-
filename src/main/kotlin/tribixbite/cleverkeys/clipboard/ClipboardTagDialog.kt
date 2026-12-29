package tribixbite.cleverkeys

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.text.TextUtils
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tribixbite.cleverkeys.clipboard.TagIdentity

/**
 * Inline tag management panel for clipboard entries.
 *
 * Builds a programmatic layout into a provided [LinearLayout] container within
 * [clipboard_pane.xml]. This replaces the entry list while active, keeping the
 * keyboard visible below. Key events are routed via the standard IME key routing
 * chain (see `ime-key-routing.md` skill).
 *
 * Layout:
 * - Header row: truncated entry preview + Close button
 * - Current tags as removable chips
 * - Existing tags from other entries as suggestion chips (tap to add)
 * - EditText for creating new tags + Add button
 *
 * @see ClipboardManager.showTagPanel for activation
 * @see ClipboardManager.hideTagPanel for deactivation
 */
object ClipboardTagPanel {

    /**
     * Scope for the one tag scan per panel open. `Main.immediate`, so the render that follows
     * `withContext(Dispatchers.IO)` runs directly on the UI thread; [tagLoadJob] is cancelled when
     * the panel is populated for another entry, so a stale scan can never paint into a later panel.
     */
    private val loadScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var tagLoadJob: Job? = null

    /**
     * Tail of the ordered tag-WRITE queue. Writes are chained on their predecessor because only
     * tap order may win: two quick chip taps must land as the last list the user saw, not as
     * whichever SQLite update happened to finish second. Never cancelled — a write the user
     * already saw optimistically must still reach the table when the panel closes.
     */
    private var tagWriteJob: Job? = null

    /** Cancel any in-flight tag scan when the tag panel closes or the pane tears down. */
    fun cancelPendingLoad() {
        tagLoadJob?.cancel()
        tagLoadJob = null
    }

    /**
     * Populate the inline tag panel with chips and input for an entry.
     *
     * @param container The LinearLayout to populate (clipboard_tag_panel_content)
     * @param context Application/IME context
     * @param service ClipboardHistoryService for tag operations
     * @param tab Current tab (determines which table to update)
     * @param entry The entry being tagged
     * @param onTagsChanged Callback invoked after any tag change (triggers data reload)
     * @param onClose Callback to close the tag panel
     * @return The EditText for key routing registration, or null if tab doesn't support tags
     */
    fun populate(
        container: LinearLayout,
        context: Context,
        service: ClipboardHistoryService?,
        tab: ClipboardTab,
        entry: ClipboardEntry,
        onTagsChanged: () -> Unit,
        onClose: () -> Unit
    ): EditText? {
        if (service == null) return null
        // Only pinned and todos tabs support tags
        if (tab != ClipboardTab.PINNED && tab != ClipboardTab.TODOS) return null

        container.removeAllViews()

        val dp = { value: Int ->
            TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, value.toFloat(),
                context.resources.displayMetrics
            ).toInt()
        }

        // Resolve theme colors for consistent styling
        val labelColor = resolveThemeColor(context, R.attr.colorLabel, Color.WHITE)
        val subLabelColor = resolveThemeColor(context, R.attr.colorSubLabel, 0x99FFFFFF.toInt())
        val keyBg = resolveThemeColor(context, R.attr.colorKey, 0xFF3A3A3A.toInt())

        // ── Header row: entry preview + Close button ──
        val headerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }

        // "Tags for:" label + truncated entry content
        val headerText = TextView(context).apply {
            val preview = entry.content.take(40).replace('\n', ' ')
            val suffix = if (entry.content.length > 40) "…" else ""
            text = context.getString(R.string.clipboard_tags_header, "$preview$suffix")
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(labelColor)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
            )
        }
        headerRow.addView(headerText)

        // Close button (X)
        val closeButton = ImageButton(context).apply {
            setImageResource(android.R.drawable.ic_menu_close_clear_cancel)
            setColorFilter(labelColor)
            setBackgroundResource(android.R.drawable.list_selector_background)
            layoutParams = LinearLayout.LayoutParams(dp(32), dp(32))
            contentDescription = context.getString(R.string.clipboard_close_tag_panel)
            setOnClickListener { onClose() }
        }
        headerRow.addView(closeButton)
        container.addView(headerRow)

        // ── Current tags section ──
        val currentTags = entry.tags.toMutableList()

        val currentLabel = TextView(context).apply {
            text = context.getString(R.string.clipboard_current_tags)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(subLabelColor)
            setPadding(0, 0, 0, dp(4))
        }
        container.addView(currentLabel)

        // Flow layout for current tag chips (removable)
        val currentChipsContainer = FlowLayout(context, dp(4), dp(4))
        container.addView(currentChipsContainer)

        // Divider
        val divider1 = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(1)
            ).apply { topMargin = dp(8); bottomMargin = dp(8) }
            setBackgroundColor(0x33FFFFFF)
        }
        container.addView(divider1)

        // ── Suggestion section (existing tags not on this entry) ──
        val suggestionLabel = TextView(context).apply {
            text = context.getString(R.string.clipboard_add_from_existing)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(subLabelColor)
            setPadding(0, 0, 0, dp(4))
        }
        container.addView(suggestionLabel)

        val suggestionChipsContainer = FlowLayout(context, dp(4), dp(4))
        container.addView(suggestionChipsContainer)

        // Divider
        val divider2 = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(1)
            ).apply { topMargin = dp(8); bottomMargin = dp(8) }
            setBackgroundColor(0x33FFFFFF)
        }
        container.addView(divider2)

        // ── New tag input row ──
        val inputRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val newTagInput = EditText(context).apply {
            hint = context.getString(R.string.clipboard_new_tag_hint)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTextColor(labelColor)
            setHintTextColor(subLabelColor)
            setSingleLine(true)
            // inputType=none prevents Android soft keyboard — we ARE the keyboard
            inputType = InputType.TYPE_NULL
            layoutParams = LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
            )
        }
        inputRow.addView(newTagInput)

        // Add button
        val addButton = TextView(context).apply {
            text = context.getString(R.string.clipboard_tag_add)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(labelColor)
            setPadding(dp(12), dp(6), dp(12), dp(6))
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                cornerRadius = dp(8).toFloat()
                setColor(keyBg)
            }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = dp(8) }
        }
        inputRow.addView(addButton)
        container.addView(inputRow)

        // D-7: inline error line for the Add button — Toasts are invisible in IME context
        // (they render behind the keyboard window, see ime-visual-feedback.md), so the two
        // validation failures surface here instead. Hidden until the first failure; cleared
        // on the next successful add.
        val errorLabel = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(0xFFEF5350.toInt())
            setPadding(0, dp(4), 0, 0)
            visibility = View.GONE
        }
        container.addView(errorLabel)

        // ── Suggestion source + chip rendering ──
        // The pinned/todo tag scans read every row of the table and parse each row's JSON tag
        // array. That scan used to run inside the render helper, i.e. on the UI
        // thread, once when the panel opened and again after *every* chip tap — on an IME window,
        // where a blocked main thread is a blocked keyboard. It now runs once per open on IO
        // (launched just below) and the result is maintained in memory, so the render path is pure
        // view work.
        var knownTags: Set<String> = emptySet()
        var tagsLoaded = false

        fun renderChips() {
            // Current tag chips (with remove "x" action)
            currentChipsContainer.removeAllViews()
            if (currentTags.isEmpty()) {
                currentLabel.text = context.getString(R.string.clipboard_no_tags)
            } else {
                currentLabel.text = context.getString(R.string.clipboard_current_tags)
                for (tag in currentTags) {
                    currentChipsContainer.addView(
                        createChip(context, dp, tag, labelColor, subLabelColor, keyBg,
                            isRemovable = true) {
                            currentTags.remove(tag)
                            saveTags(service, tab, entry, currentTags, onTagsChanged)
                            renderChips()
                        }
                    )
                }
            }

            // Suggestion chips (tap to add). Before the scan lands there is nothing to suggest, so
            // the section stays hidden rather than claiming the tag list is empty.
            suggestionChipsContainer.removeAllViews()
            // Case-insensitive identity: an imported "Work" must not be offered again for an
            // entry that already carries "work" (see TagIdentity).
            val unusedTags = if (tagsLoaded) TagIdentity.suggestions(knownTags, currentTags) else emptySet()
            if (!tagsLoaded || unusedTags.isEmpty()) {
                suggestionLabel.visibility = View.GONE
                suggestionChipsContainer.visibility = View.GONE
                divider2.visibility =
                    if (!tagsLoaded || currentTags.isEmpty()) View.GONE else View.VISIBLE
            } else {
                suggestionLabel.visibility = View.VISIBLE
                suggestionChipsContainer.visibility = View.VISIBLE
                divider2.visibility = View.VISIBLE
                for (tag in unusedTags.sorted()) {
                    suggestionChipsContainer.addView(
                        createChip(context, dp, tag, labelColor, subLabelColor, keyBg,
                            isRemovable = false) {
                            currentTags.add(tag)
                            // Keep the in-memory set honest without re-running the scan.
                            knownTags = knownTags + tag
                            saveTags(service, tab, entry, currentTags, onTagsChanged)
                            renderChips()
                        }
                    )
                }
            }
        }

        renderChips()

        // One background scan per panel open; the previous one is cancelled so a late result from
        // an earlier entry can never paint into this panel.
        tagLoadJob?.cancel()
        tagLoadJob = loadScope.launch {
            val known = withContext(Dispatchers.IO) {
                when (tab) {
                    ClipboardTab.PINNED -> service.getAllPinnedTags()
                    ClipboardTab.TODOS -> service.getAllTodoTags()
                    // populate() rejects every other tab, so this is unreachable in practice.
                    else -> emptySet()
                }
            }
            knownTags = known
            tagsLoaded = true
            renderChips()
        }

        // Add button click handler
        addButton.setOnClickListener {
            val newTag = TagIdentity.normalize(newTagInput.text.toString())
            if (newTag.isEmpty()) {
                errorLabel.text = context.getString(R.string.clipboard_tag_error_empty)
                errorLabel.visibility = View.VISIBLE
                return@setOnClickListener
            }
            if (TagIdentity.contains(currentTags, newTag)) {
                errorLabel.text = context.getString(R.string.clipboard_tag_error_duplicate)
                errorLabel.visibility = View.VISIBLE
                return@setOnClickListener
            }
            errorLabel.visibility = View.GONE
            currentTags.add(newTag)
            knownTags = knownTags + newTag
            newTagInput.text.clear()
            saveTags(service, tab, entry, currentTags, onTagsChanged)
            renderChips()
        }

        // Enter on the keyboard adds the tag, like the button (ClipboardManager.submitTag).
        newTagInput.setOnEditorActionListener { _, _, _ -> addButton.performClick() }

        return newTagInput
    }

    /** Resolve a theme attribute color, falling back to [fallback] if unavailable */
    private fun resolveThemeColor(context: Context, attr: Int, fallback: Int): Int {
        val tv = TypedValue()
        return if (context.theme.resolveAttribute(attr, tv, true)) {
            tv.data
        } else {
            fallback
        }
    }

    /**
     * Persist tag changes to the correct table via service, then report [onSaved] on the main
     * thread.
     *
     * The scan that feeds the suggestions was moved off the IME thread because a blocked main
     * thread is a blocked keyboard; the WRITE behind every chip tap and Add has the same cost — a
     * `writableDatabase.update` plus the service's change notification — so it runs on IO too.
     * [tags] is snapshotted here, and this write joins its predecessor ([tagWriteJob]), so a burst
     * of taps persists in tap order instead of in whichever order SQLite finishes.
     */
    private fun saveTags(
        service: ClipboardHistoryService,
        tab: ClipboardTab,
        entry: ClipboardEntry,
        tags: List<String>,
        onSaved: () -> Unit
    ) {
        val snapshot = tags.toList()
        val previous = tagWriteJob
        tagWriteJob = loadScope.launch {
            previous?.join()  // suspends here, never blocks the UI thread
            try {
                withContext(Dispatchers.IO) {
                    when (tab) {
                        ClipboardTab.PINNED -> service.setPinnedTags(entry.content, snapshot, entry.mediaPath)
                        ClipboardTab.TODOS -> service.setTodoTags(entry.content, snapshot, entry.mediaPath)
                        else -> {} // History doesn't have tags
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e  // the scope went away; not a failed write
            } catch (e: Exception) {
                // The chips already show the change; the reload below then shows the DB truth.
                Log.w("ClipboardTagPanel", "Tag write failed for $tab: ${e.message}")
            }
            onSaved()
        }
    }

    /** Create a styled tag chip TextView */
    private fun createChip(
        context: Context,
        dp: (Int) -> Int,
        text: String,
        labelColor: Int,
        subLabelColor: Int,
        keyBg: Int,
        isRemovable: Boolean,
        onClick: () -> Unit
    ): TextView {
        return TextView(context).apply {
            val displayText = if (isRemovable) "$text  \u00D7" else "+ $text"
            this.text = displayText
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(if (isRemovable) labelColor else subLabelColor)
            setPadding(dp(8), dp(4), dp(8), dp(4))
            // Rounded background
            background = GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                if (isRemovable) {
                    setColor(keyBg)
                } else {
                    // Slightly darker for suggestion chips
                    setColor(adjustAlpha(keyBg, 0.7f))
                }
            }
            setOnClickListener { onClick() }

            // Margins via layout params
            layoutParams = ViewGroup.MarginLayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
    }

    /** Darken a color by multiplying RGB channels */
    private fun adjustAlpha(color: Int, factor: Float): Int {
        val a = Color.alpha(color)
        val r = (Color.red(color) * factor).toInt().coerceIn(0, 255)
        val g = (Color.green(color) * factor).toInt().coerceIn(0, 255)
        val b = (Color.blue(color) * factor).toInt().coerceIn(0, 255)
        return Color.argb(a, r, g, b)
    }

    /**
     * Simple flow layout that wraps children horizontally.
     * Used for tag chips that may overflow a single line.
     */
    // Instantiated programmatically only (see currentChipsContainer/suggestionChipsContainer),
    // never inflated from XML — its required hSpacing/vSpacing args intentionally preclude the
    // (Context, AttributeSet) constructors the tools/layout editor look for. Adding those would
    // create a mis-configured, zero-spacing view inflatable from XML, which we don't want.
    @SuppressLint("ViewConstructor")
    class FlowLayout(
        context: Context,
        private val hSpacing: Int,
        private val vSpacing: Int
    ) : ViewGroup(context) {

        init {
            layoutParams = LinearLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT
            )
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val maxWidth = MeasureSpec.getSize(widthMeasureSpec)
            var currentLineWidth = 0
            var currentLineHeight = 0
            var totalHeight = 0
            var totalWidth = 0

            for (i in 0 until childCount) {
                val child = getChildAt(i)
                measureChild(child, widthMeasureSpec, heightMeasureSpec)
                val childWidth = child.measuredWidth + hSpacing
                val childHeight = child.measuredHeight

                if (currentLineWidth + childWidth > maxWidth) {
                    // Wrap to next line
                    totalHeight += currentLineHeight + vSpacing
                    totalWidth = maxOf(totalWidth, currentLineWidth)
                    currentLineWidth = childWidth
                    currentLineHeight = childHeight
                } else {
                    currentLineWidth += childWidth
                    currentLineHeight = maxOf(currentLineHeight, childHeight)
                }
            }
            // Account for last line
            totalHeight += currentLineHeight
            totalWidth = maxOf(totalWidth, currentLineWidth)

            setMeasuredDimension(
                resolveSize(totalWidth, widthMeasureSpec),
                resolveSize(totalHeight, heightMeasureSpec)
            )
        }

        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
            val maxWidth = r - l
            var x = 0
            var y = 0
            var lineHeight = 0

            for (i in 0 until childCount) {
                val child = getChildAt(i)
                val childWidth = child.measuredWidth
                val childHeight = child.measuredHeight

                if (x + childWidth > maxWidth) {
                    // Wrap to next line
                    x = 0
                    y += lineHeight + vSpacing
                    lineHeight = 0
                }

                child.layout(x, y, x + childWidth, y + childHeight)
                x += childWidth + hSpacing
                lineHeight = maxOf(lineHeight, childHeight)
            }
        }
    }
}
