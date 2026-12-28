package tribixbite.cleverkeys

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.util.AttributeSet
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RelativeLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round

/**
 * View component that displays word suggestions above the keyboard
 */
class SuggestionBar : LinearLayout {
    // View pool for recycled suggestion TextViews. R3 (audit finding #5): instead
    // of removeAllViews() + new TextView per suggestion per keystroke, we keep this
    // pool sized to the current suggestion count, rebind text/typeface/color/click,
    // and add/remove only the delta. Children are laid out as
    // [sug0, divider, sug1, divider, sug2, …] — the 1dp vertical rules Gboard shows
    // between words (owner's screenshots, 2026-11-25). Phase 4 part 6 had removed
    // them; the owner's Gboard has them, so they are back.
    private val suggestionViews: MutableList<TextView> = mutableListOf()
    private val dividerViews: MutableList<View> = mutableListOf()
    private var listener: OnSuggestionSelectedListener? = null
    private var inspectListener: OnSuggestionInspectedListener? = null

    // One-row ends (2026-11-28): the toolbar's first/last buttons, shown in the same row
    // as the words while typing, as on Gboard. Null until wired by the service; without
    // them the strip is words-only (the old two-row look).
    private var startEndButton: View? = null
    private var endEndButton: View? = null
    private var endButtonDispatcher: ((String) -> Unit)? = null
    private val currentSuggestions: MutableList<String> = mutableListOf()
    private val currentScores: MutableList<Int> = mutableListOf()

    // Task B (pipeline transparency): per-suggestion provenance parallel to
    // currentSuggestions. Empty when the caller provided no metas.
    private val currentMetas: MutableList<SuggestionMeta> = mutableListOf()

    /**
     * Index of the entry drawn in the high-confidence colour, or null for none (2026-10-11).
     * Defaults to 0 (the historical "first entry" highlight) for every caller; the tap-typing
     * path passes [tribixbite.cleverkeys.autocorrect.BarHighlightPlanner]'s index so the
     * highlighted entry is exactly what space commits, and null when space keeps a typed word
     * the bar does not list.
     */
    private var currentHighlightIndex: Int? = 0
    private var showOriginMarkers = false
    private var provenancePopup: android.widget.PopupWindow? = null

    // M6 (review 2026-08-06): monotonic content generation, bumped on every
    // APPLIED bar-content change (setSuggestionsWithScores past the identical-
    // content skip, and showTemporaryMessage). Async producers snapshot it at
    // submit time and abort their post when the bar has moved on — prevents a
    // stale queued next-word post from overwriting newer bar state. Main-thread
    // only (all bar writes are), @Volatile so executor threads can snapshot.
    @Volatile
    private var contentGeneration = 0
    private var selectedIndex = -1
    private val theme: Theme?
    private var showDebugScores = false
    private var opacity = 90 // default opacity
    private var alwaysVisible = true // Keep bar visible even when empty (default enabled)

    // Password mode properties
    private var isPasswordMode = false
    private var isPasswordVisible = false
    private var allowSwipeInPasswordMode = false  // #39: Allow swipe predictions in password fields
    private var currentPasswordText = StringBuilder()
    private var passwordContainer: RelativeLayout? = null
    private var passwordTextView: TextView? = null
    private var eyeToggleView: ImageView? = null
    private var inputConnectionProvider: InputConnectionProvider? = null

    // Temporary message properties (for language toggle feedback, etc.)
    private val mainHandler = Handler(Looper.getMainLooper())
    private var savedSuggestions: List<String> = emptyList()
    private var savedScores: List<Int> = emptyList()
    private var savedMetas: List<SuggestionMeta> = emptyList()
    private var savedHighlightIndex: Int? = 0
    private var isShowingTemporaryMessage = false

    /**
     * The tappable confirmation currently on screen ([showUndoableMessage]), or null. Any other
     * way the message leaves — timeout, [dismissUndoableMessage], a newer message — finishes it,
     * so its undo can only run from the two taps.
     */
    private var activeUndoable: UndoableBarMessage? = null

    private val restoreRunnable = Runnable {
        activeUndoable?.finish()
        activeUndoable = null
        isShowingTemporaryMessage = false
        setSuggestionsWithScores(savedSuggestions, savedScores, savedMetas, savedHighlightIndex)
    }

    // #41: Emoji search mode properties
    private var isInEmojiSearchMode = false

    // Gboard-style clipboard quick-paste chip (with `×` dismiss) shown in the idle strip.
    private var clipboardChipView: View? = null
    private var activeClipboardChipId: Long? = null

    /**
     * Check if currently showing a temporary message.
     * v1.2.6: Used to prevent cursor sync from overwriting feedback messages.
     */
    fun isShowingMessage(): Boolean = isShowingTemporaryMessage

    /**
     * Phase 4 part 2: the service collapses the strip's band while it has nothing to show. The
     * bar is the only thing that knows what it is showing, so it reports occupancy changes and
     * the service, which owns the topPane the band belongs to, resizes it.
     */
    var onOccupancyChanged: ((Boolean) -> Unit)? = null

    fun isOccupied(): Boolean = SuggestionStripPolicy.occupied(
        currentSuggestions.isNotEmpty(),
        isShowingTemporaryMessage,
        inlineAutofillView != null,
        clipboardChipView != null
    ) || isPasswordMode || isInEmojiSearchMode

    /**
     * Whether the strip should take the 40 dp band above the keys at all.
     *
     * One-row layout (2026-11-25, owner's request): the toolbar and the strip are the same
     * band. The strip takes it while it has content — suggestions, a message, the password
     * toggle, the echoed word being typed — and hands it back to the toolbar when the field
     * has nothing to say, so the keyboard never shows two stacked rows.
     *
     * The echoed word counts: it means typing is in progress, and letting the band flap
     * between toolbar and strip on every keystroke that has no suggestion yet would read as
     * flicker. Not part of [isOccupied] on purpose — the placeholder rebinds only while the
     * bar is NOT occupied (see [onCaretMoved]), so making it self-referential would
     * freeze the echoed word at its first letter.
     */
    fun ownsRow(): Boolean = isOccupied() || placeholderIsWord

    private fun notifyOccupancy() {
        rebindPlaceholder()
        // After the placeholder has decided whether this band is the strip's: a keystroke that
        // turns the row into "the word being typed" has to bring the strip back with it.
        applyRowVisibility()
        // ownsRow(), not isOccupied(): the listener lays out the single band above the keys,
        // and that band belongs to the strip while a word is being typed even before any
        // suggestion exists (see [ownsRow]).
        onOccupancyChanged?.invoke(ownsRow())
    }

    /**
     * Draw the strip while it owns the band — suggestions, a message, the password toggle or the
     * word being typed — and hide it only when the toolbar has taken the band instead.
     *
     * With the always-visible preference on (the default) the strip is simply always drawn.
     */
    private fun applyRowVisibility() {
        visibility = if (alwaysVisible || ownsRow()) VISIBLE else GONE
    }

    /**
     * The field's text before the caret, as last reported by the app (2026-11-13).
     *
     * The row of suggestions keeps its height all the time now (see
     * [SuggestionStripBandPolicy]); with no words to show it fills that height with the word
     * before the caret instead of leaving a blank band. Read from reports the keyboard already
     * receives (`onUpdateSelection`), never by asking the app for its text on the typing path.
     */
    private var textBeforeCaret: CharSequence? = null

    /** The placeholder child drawn while there is nothing else to show, or null. */
    private var placeholderView: TextView? = null

    /** The word the placeholder is currently showing, to skip needless re-binds. */
    private var placeholderWord: String? = null

    /**
     * Whether the placeholder is the word before the caret (as opposed to the "Swipe to type"
     * hint). A word means typing is in progress, so the strip keeps the row even before any
     * suggestion arrives; the hint means the field is empty, and the toolbar takes the row.
     * See [ownsRow] and `KeyboardToolbar.setHiddenForStrip`.
     */
    private var placeholderIsWord = false

    /** Whether the placeholder is currently framed by the row's two ends (see [showPlaceholder]). */
    private var placeholderFramed = false

    /**
     * Whether swiping currently types a word, pushed in by the service from the live config (set
     * like [setPasswordMode]). The empty-strip hint quotes it, so it must not be *read* here: the
     * view has no business reaching into the static config (ARC-072), and the setting is applied to
     * the strip every time the service applies config.
     */
    private var swipeTypingEnabled = true

    /** Update the swipe-typing state the empty-strip hint quotes. */
    fun setSwipeTypingEnabled(enabled: Boolean) {
        if (swipeTypingEnabled == enabled) return
        swipeTypingEnabled = enabled
        // Text-only change while the hint is up; no re-layout of the band is needed.
        if (!isOccupied()) rebindPlaceholder()
    }

    /** What the row should show when it has no suggestions, message or chip. */
    private fun placeholder(): SuggestionStripBandPolicy.Placeholder {
        pendingCaretRead?.let { read ->
            pendingCaretRead = null
            textBeforeCaret = read()
        }
        return SuggestionStripBandPolicy.placeholder(
            isPasswordMode,
            textBeforeCaret,
            swipeTypingEnabled = swipeTypingEnabled
        )
    }

    /**
     * The caret moved, and [read] fetches the text before it. That is a blocking call into the
     * app on the UI thread, and it used to be made for every letter typed even though the row
     * was full of suggestions and the answer was thrown away. So it is made only when the row
     * has nothing else to show: now, or in [placeholder] when what it is showing goes away.
     */
    fun onCaretMoved(read: () -> CharSequence?) {
        pendingCaretRead = read
        if (isOccupied()) return
        rebindPlaceholder()
    }

    /** The read [onCaretMoved] put off because the row was occupied; null when nothing is owed. */
    private var pendingCaretRead: (() -> CharSequence?)? = null

    /**
     * The user left this field: forget what the bar knows about its text. Without this the next
     * field opened with the previous one's last word in the row, and going from one password
     * field straight to another kept the first password — shown in clear if the eye was open —
     * because [setPasswordMode] does nothing when the mode has not changed.
     */
    fun onFieldLeft() {
        pendingCaretRead = null
        textBeforeCaret = null
        clearClipboardQuickPasteChip(notify = false)
        if (isPasswordMode) {
            isPasswordVisible = false
            currentPasswordText.clear()
            updatePasswordDisplay()
            updateEyeToggle()
        } else if (!isOccupied()) {
            rebindPlaceholder()
        }
    }

    /**
     * Keep the placeholder in step with the field and with what the bar is showing: shown when
     * the bar has nothing else, gone when it has. Called after every content change.
     *
     * Only the placeholder's TEXT changes while it is up (a temporary message, a suggestion and
     * the placeholder are mutually exclusive), so the row's height never changes because of
     * this: that is the whole point of the placeholder existing.
     */
    private fun rebindPlaceholder() {
        val wasWord = placeholderIsWord
        if (isShowingTemporaryMessage || isPasswordMode) {
            clearPlaceholderRow()
            notifyPlaceholderRowChange(wasWord)
            return
        }
        if (currentSuggestions.isNotEmpty() || clipboardChipView != null || isInlineAutofillMode) {
            // Words, the clipboard quick-paste chip, or inline autofill own the row; only the
            // placeholder goes. Otherwise rebindPlaceholder() replaces the chip or strips its
            // framing ends on the very frame notifyOccupancy() runs.
            detachPlaceholder()
            notifyPlaceholderRowChange(wasWord)
            return
        }
        when (val p = placeholder()) {
            is SuggestionStripBandPolicy.Placeholder.None -> clearPlaceholderRow()
            is SuggestionStripBandPolicy.Placeholder.LastWord -> {
                placeholderIsWord = true
                showPlaceholder(p.word, clickable = true)
            }
            is SuggestionStripBandPolicy.Placeholder.Hint -> {
                placeholderIsWord = false
                // "Swipe to type" only while swiping types; otherwise the true instruction.
                val hint = if (p.swipeTypingEnabled) {
                    R.string.suggestion_strip_hint_swipe
                } else {
                    R.string.suggestion_strip_hint_type
                }
                showPlaceholder(context.getString(hint), clickable = false)
            }
        }
        notifyPlaceholderRowChange(wasWord)
    }

    /**
     * The placeholder changing between "a word is being typed" and "the field is empty" swaps
     * which view owns the 40 dp band (strip vs toolbar), so the service has to re-lay out.
     * Text-only changes do not: the row keeps its height either way.
     */
    private fun notifyPlaceholderRowChange(wasWord: Boolean) {
        if (wasWord != placeholderIsWord) notifyOccupancy()
    }

    /**
     * Take the placeholder down and leave the ends alone. Used when the row is being taken over
     * by something that carries its own ends (the words) — those are placed by their own layout.
     */
    private fun detachPlaceholder() {
        placeholderView?.let { if (it.parent === this) removeView(it) }
        placeholderView = null
        placeholderWord = null
        placeholderIsWord = false
        placeholderFramed = false
    }

    /**
     * Take the placeholder's whole row down: the placeholder itself AND the ends that framed it,
     * for when nothing is left to show. Left attached with nothing between them they would be
     * two orphan icons floating in an otherwise empty band.
     */
    private fun clearPlaceholderRow() {
        detachPlaceholder()
        startEndButton?.let { if (it.parent === this) removeView(it) }
        endEndButton?.let { if (it.parent === this) removeView(it) }
    }

    private fun showPlaceholder(text: String, clickable: Boolean) {
        // Keep the tools and microphone ends anchored on every placeholder — both the echoed word
        // being typed AND the empty-field hint ("Swipe to type" / "Type to see suggestions").
        // Previously `framed` required `clickable`, so when Always Show Suggestion Strip was on
        // (or the toolbar could not own the row), an empty field hid both Tools and Mic until the
        // user typed a word. Gboard keeps Tools (left) and Mic (right) visible in that row always.
        val framed = startEndButton != null || endEndButton != null
        if (placeholderWord == text && placeholderView?.parent === this && placeholderFramed == framed) return
        placeholderWord = text
        placeholderFramed = framed
        val view = placeholderView ?: TextView(context).apply {
            // The echoed word / "Swipe to type" hint sits where a suggestion would be.
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(dpToPx(context, 16), 0, dpToPx(context, 16), 0)
            // A dimmed word, not a button: it is what the field already says, echoed back so
            // the row is never a blank band. TalkBack reads it without announcing an action
            // when it is not tappable.
        }.also { placeholderView = it }
        view.layoutParams = if (framed) {
            LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
        } else {
            LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        // The secondary (dimmed) ink, so it cannot be mistaken for a suggestion to tap — except
        // that a word IS tappable, to put the caret back at the end of it (see below).
        view.setTextColor(theme?.suggestionSecondaryTextColor?.takeIf { it != 0 } ?: Color.LTGRAY)
        view.text = text
        view.isClickable = clickable
        view.setOnClickListener(
            if (clickable) {
                View.OnClickListener {
                    // Put the caret back at the end of the word the row is echoing. Never
                    // writes text, so it cannot disturb what is being typed.
                    onRestoreCaretListener?.invoke()
                }
            } else null
        )
        val desired = ArrayList<View>(3)
        if (framed) startEndButton?.let { desired.add(it) }
        desired.add(view)
        if (framed) endEndButton?.let { desired.add(it) }
        reconcileChildren(desired)
    }

    /**
     * Asked when the dimmed word in the placeholder is tapped: put the caret back at the end of
     * that word. Wired by the service, which owns the connection to the app.
     */
    var onRestoreCaretListener: (() -> Unit)? = null

    /** Test and diagnostics: the placeholder on screen, or null. */
    internal fun placeholderText(): String? =
        (placeholderView?.takeIf { it.parent === this })?.text?.toString()

    /**
     * Interface for providing InputConnection to read actual field content.
     */
    fun interface InputConnectionProvider {
        fun getInputConnection(): InputConnection?
    }

    fun interface OnSuggestionSelectedListener {
        fun onSuggestionSelected(word: String)
    }

    /**
     * Task B: long-press provenance inspection. Fired when the user long-presses
     * a suggestion; the handler composes and displays the provenance sheet.
     */
    fun interface OnSuggestionInspectedListener {
        fun onSuggestionInspected(index: Int, word: String, meta: SuggestionMeta?)
    }

    constructor(context: Context) : this(context, null as AttributeSet?)

    constructor(context: Context, theme: Theme) : super(context) {
        this.theme = theme
        initialize(context)
    }

    constructor(context: Context, attrs: AttributeSet?) : super(context, attrs) {
        // Initialize theme to get colors
        theme = Theme(context, attrs)
        initialize(context)
    }

    /**
     * A press ripple for one suggestion chip, or null when the theme has no ripple colour (XML
     * themes: no chip ripple). One per chip: a drawable draws for a single view, so when every
     * chip shared one, the ripple showed only on whichever chip had been given it last.
     */
    private fun newChipRipple(): Drawable? =
        theme?.rippleColor?.takeIf { it != 0 }?.let { ripple ->
            android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(ripple), null, null
            )
        }

    private fun initialize(context: Context) {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL

        updateBackgroundOpacity()

        val padding = dpToPx(context, 8)
        setPadding(padding, padding, padding, padding)

        // Ensure minimum width to prevent UI collapse when empty
        // Without this, the bar appears as just a few pixels when there are no suggestions
        minimumWidth = dpToPx(context, 200)

        // Don't create fixed TextViews - they'll be created dynamically in setSuggestionsWithScores()
    }

    private fun createSuggestionView(context: Context, index: Int): TextView {
        return TextView(context).apply {
            layoutParams = defaultSuggestionLayoutParams()
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)

            // Audit H-4: use the theme's dedicated suggestion-text colour (falls back
            // to white if the theme is not initialized / carries no colour).
            setTextColor(theme?.suggestionTextColor?.takeIf { it != 0 } ?: Color.WHITE)

            // Audit H-4: themed press feedback — the Theme-Creator's Ripple colour.
            // 0 = unset (XML themes): keep the default (no chip ripple), as before.
            background = newChipRipple()

            setPadding(dpToPx(context, 12), 0, dpToPx(context, 12), 0)
            maxLines = 2
            isClickable = true
            isFocusable = true
            minWidth = dpToPx(context, 80) // Minimum width for better touch targets

            // Set click listener
            setOnClickListener {
                if (index < currentSuggestions.size) {
                    // Record selection statistics for swipe predictions
                    SwipePerformanceStats.getInstance(context).recordSelection(index)

                    listener?.onSuggestionSelected(currentSuggestions[index])
                }
            }

            // Task B: long-press opens the provenance sheet for this suggestion.
            setOnLongClickListener {
                val inspector = inspectListener
                if (inspector != null && index < currentSuggestions.size) {
                    inspector.onSuggestionInspected(index, currentSuggestions[index], metaAt(index))
                    true
                } else {
                    false
                }
            }
        }
    }

    /**
     * Layout for a normal suggestion chip. Gboard spreads its three words across the whole
     * strip; the old WRAP_CONTENT chips clustered at the left and left most of the band empty.
     * Up to three words therefore get equal-weight cells. Longer/debug sets keep the old
     * scrollable WRAP_CONTENT layout so no word is ever squeezed out of reach.
     *
     * Recreated on every bind so a view previously used as the centered "Add to dictionary?"
     * prompt (MATCH_PARENT) returns to the normal layout.
     */
    private fun defaultSuggestionLayoutParams(): LayoutParams {
        val count = currentSuggestions.size
        // No right margin: the 1 dp divider between words is the spacing, as on Gboard.
        return if (count in 1..MAX_EVENLY_SPACED_SUGGESTIONS) {
            LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
        } else {
            LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
    }

    /**
     * R3: Reconcile the child views to the current [currentSuggestions] by
     * recycling pooled TextViews rather than reallocating them.
     *
     * Layout order is `[sug0, divider, sug1, divider, sug2, …]`. Pool slot `i` is dedicated
     * to suggestion `i` and its click listener (bound once in [createSuggestionView])
     * references `currentSuggestions[i]`, so reuse never changes click semantics.
     *
     * Only the child-count delta touches the ViewGroup: already-attached pooled
     * views stay put (the keystroke→keystroke hot path), views are re-attached
     * only if a prior imperative mode (temporary message / password / autofill)
     * detached them via removeAllViews(), and surplus children are detached.
     */
    private fun rebindSuggestionViews() {
        val count = currentSuggestions.size

        // Grow pools on demand (index-stable click closure captured at creation).
        while (suggestionViews.size < count) {
            suggestionViews.add(createSuggestionView(context, suggestionViews.size))
        }
        // Dividers between words, as on Gboard (owner's screenshots). A single centered
        // prompt ("Add to dictionary?") has no neighbours, so no dividers.
        val needsDividers = count > 1
        val dividerCount = if (needsDividers) count - 1 else 0
        while (dividerViews.size < dividerCount) {
            dividerViews.add(createDividerView())
        }

        // Build the desired ordered child sequence from the pools: the row's two ends
        // (tools left, microphone right) at the edges, words and dividers in the middle.
        // A single centered prompt has no ends — it owns the row, as before.
        val hasCenteredPrompt = count == 1 &&
            Suggestion.parse(currentSuggestions[0]) is Suggestion.AddToDictionary
        // Ends frame the words: no words, no ends (an empty strip hands the row back to the
        // toolbar, which carries these same commands itself).
        val showEnds = count > 0 && !hasCenteredPrompt &&
            (startEndButton != null || endEndButton != null)
        val desired = ArrayList<View>(count + dividerCount + 2)
        if (showEnds) startEndButton?.let { desired.add(it) }
        for (i in 0 until count) {
            val suggestion = Suggestion.parse(currentSuggestions[i])
            val isCenteredPrompt = suggestion is Suggestion.AddToDictionary && count == 1
            bindSuggestionView(suggestionViews[i], i, suggestion, isCenteredPrompt)
            desired.add(suggestionViews[i])
            if (needsDividers && i < count - 1) {
                desired.add(dividerViews[i])
            }
        }
        if (showEnds) endEndButton?.let { desired.add(it) }

        reconcileChildren(desired)
    }

    /**
     * One of Gboard's thin vertical rules between words: 1 dp wide, short and centred,
     * in the strip's secondary ink. Pooled like the suggestion chips so a keystroke
     * never allocates.
     */
    private fun createDividerView(): View {
        return View(context).apply {
            layoutParams = LayoutParams(
                dpToPx(context, 1),
                dpToPx(context, DIVIDER_HEIGHT_DP)
            ).apply {
                gravity = Gravity.CENTER_VERTICAL
            }
            val ink = theme?.suggestionSecondaryTextColor?.takeIf { it != 0 } ?: Color.GRAY
            setBackgroundColor(ink)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
    }

    /**
     * Rebind text, layout, typeface and color for a recycled suggestion view.
     * All per-frame display transforms flow through the typed [Suggestion] here —
     * no `startsWith`/`removePrefix` parsing remains in the render path.
     */
    private fun bindSuggestionView(
        view: TextView,
        index: Int,
        suggestion: Suggestion,
        isCenteredPrompt: Boolean
    ) {
        resetChip(view)

        // Display text derived from the typed suggestion.
        val baseText: CharSequence = when (suggestion) {
            is Suggestion.AddToDictionary ->
                context.getString(R.string.suggestion_add_to_dictionary, suggestion.word)
            is Suggestion.ExactAdd -> suggestion.label
            is Suggestion.PreferSwipeWord ->
                context.getString(R.string.suggestion_prefer_when_swiping, suggestion.word)
            is Suggestion.DeclineSwipePreference ->
                context.getString(R.string.suggestion_prefer_when_swiping_decline)
            is Suggestion.Word ->
                if (showDebugScores && index < currentScores.size && currentScores.isNotEmpty()) {
                    "${suggestion.text}\n${currentScores[index]}"
                } else {
                    suggestion.text
                }
        }

        // Task B Tier 2 (opt-in `suggestion_provenance_markers`): small colored
        // dot per suggestion showing which pipeline stage produced it.
        val meta = metaAt(index)
        val markerOrigin = meta?.origin?.takeIf { showOriginMarkers && suggestion is Suggestion.Word }
        // The marker is colour-only and its glyph reads as "black circle", so a marked entry
        // is announced as its text plus the origin's localized label, glyph excluded. Every
        // other entry gets null (views are pooled, so a stale description must be cleared)
        // and is read from its visible text as before.
        view.contentDescription = SuggestionOriginA11y.contentDescription(
            spokenText = baseText,
            originLabel = markerOrigin?.let { context.getString(it.labelRes()) }
        )
        view.text = if (markerOrigin != null) {
            android.text.SpannableStringBuilder(baseText).apply {
                val start = length
                append(" ●")
                setSpan(
                    android.text.style.ForegroundColorSpan(originMarkerColor(markerOrigin)),
                    start + 1, length,
                    android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
                setSpan(
                    android.text.style.RelativeSizeSpan(0.6f),
                    start + 1, length,
                    android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
            }
        } else {
            baseText
        }

        when {
            // Centered "Add to dictionary?" prompt when it is the only suggestion.
            isCenteredPrompt -> {
                view.layoutParams = LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
                view.gravity = Gravity.CENTER
                view.typeface = Typeface.DEFAULT_BOLD
                // Audit H-4: highlight prompt with the high-confidence colour.
                view.setTextColor(theme?.suggestionHighConfidenceColor?.takeIf { it != 0 } ?: Color.CYAN)
            }
            // Swipe-correction offer (audit 2026-09-26): styled like the add-to-dictionary prompt,
            // the accept chip highlighted and its "Don't ask" partner in the sublabel colour.
            suggestion is Suggestion.PreferSwipeWord -> {
                view.layoutParams = defaultSuggestionLayoutParams()
                view.gravity = Gravity.CENTER
                view.setTypeface(Typeface.DEFAULT_BOLD, Typeface.BOLD)
                view.setTextColor(theme?.suggestionHighConfidenceColor?.takeIf { it != 0 } ?: Color.CYAN)
            }
            suggestion is Suggestion.DeclineSwipePreference -> {
                view.layoutParams = defaultSuggestionLayoutParams()
                view.gravity = Gravity.CENTER
                view.setTypeface(Typeface.DEFAULT, Typeface.NORMAL)
                view.setTextColor(theme?.suggestionSecondaryTextColor?.takeIf { it != 0 } ?: Color.LTGRAY)
            }
            // #42: Exact typed word (italic, sublabel color for "tap to add").
            suggestion is Suggestion.ExactAdd -> {
                view.layoutParams = defaultSuggestionLayoutParams()
                view.gravity = Gravity.CENTER
                view.setTypeface(Typeface.DEFAULT_BOLD, Typeface.BOLD_ITALIC)
                view.setTextColor(theme?.suggestionSecondaryTextColor?.takeIf { it != 0 } ?: Color.LTGRAY)
            }
            // Gboard's strip (owner's screenshots, 2026-11-25): all three words are plain,
            // same weight and same ink, with thin dividers between them — no pill, no bold.
            // The commit index (first by default, or the tap-typing planner's choice) is
            // still tracked for space-commit and accessibility, but it is not painted
            // differently. The old blue pill (SuggestionPillPolicy, 2026-11-04) read as
            // "doesn't look like Gboard" against the owner's phone, whose Gboard shows
            // three identical words.
            index == currentHighlightIndex -> {
                view.layoutParams = defaultSuggestionLayoutParams()
                view.gravity = Gravity.CENTER
                view.setTypeface(Typeface.DEFAULT, Typeface.NORMAL)
                view.setTextColor(theme?.suggestionTextColor?.takeIf { it != 0 } ?: Color.WHITE)
            }
            else -> {
                view.layoutParams = defaultSuggestionLayoutParams()
                view.gravity = Gravity.CENTER
                view.setTypeface(Typeface.DEFAULT, Typeface.NORMAL)
                // Audit H-4: the Theme-Creator's "Suggestion Text" colour.
                view.setTextColor(theme?.suggestionTextColor?.takeIf { it != 0 } ?: Color.WHITE)
            }
        }
        view.visibility = VISIBLE
    }

    /**
     * Reset a pooled chip to its resting look before a bind decides how to paint it: the chip
     * ripple back, the standard 12 dp horizontal padding, no pill, default text size. Without
     * this a view that was the highlighted suggestion kept its accent pill after the highlight
     * moved (views are pooled in `[createSuggestionView]` and reused).
     */
    private fun resetChip(view: TextView) {
        if (view.background !is android.graphics.drawable.RippleDrawable) view.background = newChipRipple()
        view.setPadding(
            dpToPx(context, 12), 0, dpToPx(context, 12), 0
        )
        view.setTypeface(Typeface.DEFAULT, Typeface.NORMAL)
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
    }

    /**
     * Reconcile the actual children of this LinearLayout to [desired] in order,
     * touching only the delta: detach any leftover child, and (re)attach/reorder
     * only where the current child differs from the desired one. Pooled views not
     * in [desired] (surplus suggestions) are detached but retained in the
     * pool for future reuse.
     */
    private fun reconcileChildren(desired: List<View>) {
        // Fast path: already correct (common for the dedup-skipped hot loop and
        // for repeated same-size updates where pooled views stayed attached).
        var i = 0
        while (i < desired.size) {
            val want = desired[i]
            val have = if (i < childCount) getChildAt(i) else null
            if (have !== want) {
                // Detach `want` from any stale position/parent, then insert at i.
                (want.parent as? ViewGroup)?.let { p -> if (p !== this) p.removeView(want) }
                if (indexOfChild(want) != -1) removeView(want)
                addView(want, i)
            }
            i++
        }
        // Remove surplus trailing children (larger previous suggestion set, or
        // leftover views from a prior imperative mode). Detach only — pooled
        // views remain in suggestionViews for reuse.
        while (childCount > desired.size) {
            removeViewAt(childCount - 1)
        }
    }

    /**
     * Set whether to show debug scores
     */
    fun setShowDebugScores(show: Boolean) {
        showDebugScores = show
    }

    /** Task B Tier 2: toggle per-suggestion origin markers (opt-in pref). */
    fun setShowOriginMarkers(show: Boolean) {
        showOriginMarkers = show
    }

    /** Provenance meta for suggestion slot [index], or null when none was supplied. */
    fun metaAt(index: Int): SuggestionMeta? = currentMetas.getOrNull(index)

    /**
     * Provenance meta for a displayed suggestion word (first match). Used by the
     * commit path to route taps by origin (e.g. a NEXT_WORD candidate appended
     * after swipe alternates must APPEND, not replace the auto-inserted word).
     */
    fun getMetaForSuggestion(word: String): SuggestionMeta? {
        val index = currentSuggestions.indexOf(word)
        return if (index >= 0) metaAt(index) else null
    }

    /**
     * Fixed marker palette per origin (readable on light and dark key themes). The palette
     * lives in the pure [OriginMarkerPalette] so its one-hue-per-origin coverage is unit-tested.
     * The colour is never the only signal: [bindSuggestionView] gives a marked entry a content
     * description naming the origin ([SuggestionOriginA11y]).
     */
    private fun originMarkerColor(origin: SuggestionOrigin): Int = OriginMarkerPalette.argb(origin)

    /** Task B: register the long-press provenance inspection listener. */
    fun setOnSuggestionInspectedListener(listener: OnSuggestionInspectedListener?) {
        inspectListener = listener
    }

    /**
     * Task B Tier 1: display the provenance sheet as a popup anchored above the
     * bar (an IME cannot casually launch dialogs; a PopupWindow inside the IME
     * window is the same mechanism key previews use). Tapping the sheet or
     * outside it dismisses it.
     */
    fun showProvenancePopup(text: String) {
        dismissProvenancePopup()

        val content = TextView(context).apply {
            this.text = text
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            // Audit H-4: the provenance sheet is an ELEVATED surface — it renders the
            // Theme-Creator's "Keyboard Surface" colour and suggestion text colour
            // (XML themes default both to the old key/label colours).
            setTextColor(theme?.suggestionTextColor?.takeIf { it != 0 } ?: Color.WHITE)
            val pad = dpToPx(context, 14)
            setPadding(pad, pad, pad, pad)
            background = GradientDrawable().apply {
                cornerRadius = dpToPx(context, 10).toFloat()
                val bg = theme?.colorKeyboardSurface?.takeIf { it != 0 } ?: Color.DKGRAY
                setColor(
                    Color.argb(242, Color.red(bg), Color.green(bg), Color.blue(bg))
                )
                setStroke(dpToPx(context, 1), theme?.subLabelColor?.takeIf { it != 0 } ?: Color.GRAY)
            }
        }
        val scroller = android.widget.ScrollView(context).apply { addView(content) }

        val popupWidth = (width * 0.92f).toInt().coerceAtLeast(dpToPx(context, 220))
        val popup = android.widget.PopupWindow(scroller, popupWidth, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            isOutsideTouchable = true
            isFocusable = false // never steal focus from the edited field
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
        }
        content.setOnClickListener { popup.dismiss() }
        popup.setOnDismissListener { if (provenancePopup === popup) provenancePopup = null }

        // Measure so the sheet opens fully ABOVE the bar.
        scroller.measure(
            View.MeasureSpec.makeMeasureSpec(popupWidth, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        provenancePopup = popup
        try {
            popup.showAsDropDown(this, (width - popupWidth) / 2, -height - scroller.measuredHeight)
        } catch (e: Exception) {
            // Window token gone mid-teardown — drop silently
            provenancePopup = null
        }
    }

    /** Dismiss any open provenance sheet (bar content changed / view detached). */
    fun dismissProvenancePopup() {
        provenancePopup?.dismiss()
        provenancePopup = null
    }

    /**
     * Current bar-content generation (M6). Snapshot before submitting async
     * work that will post bar content; compare on the main thread before
     * applying — a mismatch means the bar changed in between and the queued
     * post is stale.
     */
    fun contentGeneration(): Int = contentGeneration

    override fun onDetachedFromWindow() {
        dismissProvenancePopup()
        super.onDetachedFromWindow()
    }

    // ARC-084 (2026-08-29): setAlwaysVisible was here. Its ONLY caller was
    // KeyboardDimensionsHelper.checkCGRPredictions, deleted with the rest of the dead CGR
    // chain, and it only ever passed `true` — which [alwaysVisible] already defaults to.
    // Removing the setter is therefore behaviour-identical; the field stays because both
    // visibility branches below read it.

    /**
     * Set the opacity of the suggestion bar
     * @param opacity Opacity value from 0 to 100
     */
    fun setOpacity(opacity: Int) {
        this.opacity = max(0, min(100, opacity))
        updateBackgroundOpacity()
    }

    /**
     * Update the background color with the current opacity
     */
    private fun updateBackgroundOpacity() {
        // Gboard's strip is the keyboard surface, not a band laid over the app: when the theme
        // asks for that (`suggestionBarMatchesKeyboard`), paint the keyboard's own field colour
        // and ignore the bar-opacity multiply — the field is already exactly what the keys sit
        // on, so any second alpha makes the strip a visibly different shade.
        val themeNow = theme
        if (themeNow != null && themeNow.suggestionBarMatchesKeyboard) {
            val field = themeNow.colorKeyboardBackground
            if (field != 0) {
                setBackgroundColor(field)
                return
            }
        }

        // Calculate alpha value from opacity percentage (0-100 -> 0-255)
        val alpha = (opacity * 255) / 100

        // Use theme colors with user-defined opacity (audit H-4: the Theme-Creator's
        // "Suggestion Background"; XML themes default it to the old key colour).
        //
        // The opacity MULTIPLIES the colour's own alpha (KeyFillAlpha) instead of replacing it:
        // argb(alpha, …) flattened a translucent theme colour to a fully opaque strip, which is
        // why the Gboard-glass themes could not have a see-through bar. Opaque themes are
        // unaffected — 255 × opacity / 255 is the percentage they always got.
        if (theme?.suggestionBackgroundColor != 0) {
            val bgColor = theme?.suggestionBackgroundColor ?: Color.DKGRAY
            setBackgroundColor(
                Color.argb(
                    KeyFillAlpha.of(bgColor, alpha),
                    Color.red(bgColor),
                    Color.green(bgColor),
                    Color.blue(bgColor)
                )
            )
        } else {
            // Fallback colors if theme is not properly initialized
            setBackgroundColor(Color.argb(alpha, 50, 50, 50)) // Dark grey background
        }
    }

    /**
     * Update the displayed suggestions
     */
    fun setSuggestions(suggestions: List<String>?) {
        setSuggestionsWithScores(suggestions, null)
    }

    /**
     * Update the displayed suggestions with scores (and optional provenance
     * metas parallel to the suggestion list — Task B transparency).
     *
     * @param highlightIndex the entry drawn as the highlighted "commit" item, or null for none.
     *   Defaults to 0 (first entry). An index outside the list highlights nothing.
     */
    @JvmOverloads
    fun setSuggestionsWithScores(
        suggestions: List<String>?,
        scores: List<Int>?,
        metas: List<SuggestionMeta>? = null,
        highlightIndex: Int? = 0
    ) {
        // Skip suggestion updates in password mode, unless swipe on password is enabled (#39)
        if (isPasswordMode && !allowSwipeInPasswordMode) {
            return
        }

        // v1.2.6: Don't overwrite temporary messages (e.g., "Added to dictionary")
        if (isShowingTemporaryMessage) {
            if (BuildConfig.ENABLE_VERBOSE_LOGGING) Log.d(TAG, "setSuggestionsWithScores: skipped - temporary message is showing")
            return
        }

        // Skip re-render if content is identical — prevents visual flicker when
        // SuggestionHandler and InputCoordinator both post the same predictions.
        // Metas participate so a provenance change (e.g. swipe alternates gaining
        // appended next-word candidates) still re-renders.
        if (suggestions != null && suggestions == currentSuggestions.toList() &&
            (metas ?: emptyList()) == currentMetas.toList() &&
            highlightIndex == currentHighlightIndex
        ) {
            return
        }

        // Any content change invalidates an open provenance sheet.
        dismissProvenancePopup()

        // M6 (review 2026-08-06): every applied content change bumps the bar
        // generation so queued async posts (next-word prediction) can detect
        // that the bar moved on and abort instead of clobbering newer state.
        contentGeneration++

        // Real word suggestions always replace an idle clipboard quick-paste chip; an empty
        // clear must leave an active idle chip intact until the user types, pastes, or dismisses.
        if (clipboardChipView != null) {
            if (suggestions.isNullOrEmpty()) return
            clearClipboardQuickPasteChip(notify = false)
        }

        currentSuggestions.clear()
        currentScores.clear()
        currentMetas.clear()
        currentHighlightIndex = highlightIndex

        if (suggestions != null) {
            currentSuggestions.addAll(suggestions)
            if (scores != null && scores.size == suggestions.size) {
                currentScores.addAll(scores)
            }
            if (metas != null && metas.size == suggestions.size) {
                currentMetas.addAll(metas)
            }
        }

        // R3 (audit finding #5): Recycle TextViews instead of removeAllViews() +
        // allocating a fresh TextView per suggestion per keystroke.
        // The view pool ([suggestionViews]) is grown on demand and
        // rebound in place; only the child-count delta is added/removed. Click
        // listeners are bound once at pool-creation with an index-stable closure
        // (pool slot i always renders suggestion i), preserving click semantics.
        val rebindStart = System.nanoTime()
        try {
            rebindSuggestionViews()
        } catch (e: Exception) {
            Log.e("SuggestionBar", "Error updating suggestion views: ${e.message}")
        }
        LatencyMeter.stripUpdated(System.nanoTime() - rebindStart)

        // Visibility follows the ROW, not just the words (2026-11-28): "always visible, else
        // GONE when there are no suggestions" hollowed out the one-row layout for anyone who
        // switched the preference off — the band still belonged to the strip while a word was
        // being typed, but the strip itself was GONE, leaving an empty 40 dp band with no tools
        // on the left, no microphone on the right and nothing between. notifyOccupancy() applies
        // the rule, once the placeholder has had its say.
        // NOTE: the parent HorizontalScrollView follows this view's visibility.
        notifyOccupancy()
    }

    /**
     * Clear all suggestions (the bar stays visible while [alwaysVisible] is set).
     */
    fun clearSuggestions() {
        // L1 (review 2026-08-06): the provenance sheet must never outlive its
        // content — dismiss BEFORE the guards below (password mode and the
        // temporary-message skip both early-return, and the identical-content
        // skip inside setSuggestionsWithScores bypasses its dismiss when the
        // bar is already empty).
        dismissProvenancePopup()

        // Don't clear password mode views
        if (isPasswordMode) {
            return
        }

        // v1.2.6: Don't clear if showing temporary message (e.g., "Added to dictionary")
        if (isShowingTemporaryMessage) {
            if (BuildConfig.ENABLE_VERBOSE_LOGGING) Log.d(TAG, "clearSuggestions: skipped - temporary message is showing")
            return
        }

        // Clear any inline autofill view
        clearInlineAutofillView()

        // ALWAYS show empty suggestions instead of hiding - prevents UI disappearing
        setSuggestions(emptyList())
        if (BuildConfig.ENABLE_VERBOSE_LOGGING) Log.d(TAG, "clearSuggestions called - showing empty list instead of hiding")
    }

    /**
     * Show a temporary message in the suggestion bar, then restore previous suggestions.
     * Used for feedback that can't use Toast (Android 13+ IME toast restrictions).
     *
     * @param message The message to display
     * @param durationMs How long to show the message (default 1500ms)
     * @param clearAfter If true, clear the bar after message instead of restoring (default false)
     * @since v1.2.0
     */
    fun showTemporaryMessage(message: String, durationMs: Long = 1500L, clearAfter: Boolean = false) {
        showMessage(message, durationMs, clearAfter, undoable = null)
    }

    /**
     * Show a confirmation the user can take back (2026-09-26 — "Added “git” to dictionary"):
     * the message is tappable; the first tap re-labels it [confirmMessage] and restarts the
     * timeout, the second tap removes the message and runs [onUndo]. It disappears on its own
     * after [UndoableBarMessage.MESSAGE_DURATION_MS] (bar cleared, like `clearAfter = true`),
     * and [dismissUndoableMessage] — called by the handler on any typing — drops it without
     * undoing anything. See [UndoableBarMessage] for why two taps.
     */
    fun showUndoableMessage(message: String, confirmMessage: String, onUndo: () -> Unit) {
        showMessage(
            message, UndoableBarMessage.MESSAGE_DURATION_MS, clearAfter = true,
            undoable = UndoableBarMessage(message, confirmMessage, onUndo)
        )
    }

    /**
     * Drop a live [showUndoableMessage] confirmation without undoing (the user typed, swiped or
     * picked a suggestion — the bar belongs to that now). No-op for any other bar state,
     * including a plain [showTemporaryMessage].
     *
     * @return true when a confirmation was dismissed
     */
    fun dismissUndoableMessage(): Boolean {
        if (activeUndoable == null) return false
        mainHandler.removeCallbacks(restoreRunnable)
        restoreRunnable.run()
        return true
    }

    /** A tap on the undoable message's view: arm, or undo. */
    private fun onUndoableMessageTapped(view: TextView) {
        val undoable = activeUndoable ?: return
        when (val result = undoable.onTap()) {
            is UndoableBarMessage.TapResult.Confirm -> {
                view.text = result.text
                mainHandler.removeCallbacks(restoreRunnable)
                mainHandler.postDelayed(restoreRunnable, result.durationMs)
            }
            UndoableBarMessage.TapResult.Undo -> {
                // Tear the message down FIRST: the undo typically shows its own feedback message,
                // which must not be mistaken for (or swallowed by) this one.
                mainHandler.removeCallbacks(restoreRunnable)
                activeUndoable = null
                isShowingTemporaryMessage = false
                setSuggestionsWithScores(emptyList(), emptyList())
                undoable.undo()
            }
            UndoableBarMessage.TapResult.Ignored -> Unit
        }
    }

    private fun showMessage(
        message: String,
        durationMs: Long,
        clearAfter: Boolean,
        undoable: UndoableBarMessage?,
    ) {
        if (isPasswordMode) return  // Don't interrupt password mode

        // A newer message replaces a live undoable confirmation — its undo is no longer offered.
        activeUndoable?.finish()
        activeUndoable = undoable
        clearClipboardQuickPasteChip(notify = false)

        // L1: temporary messages replace the bar content the sheet described.
        dismissProvenancePopup()

        // M6: this is an applied content change — stale async posts must abort.
        contentGeneration++

        // Cancel any pending restore
        mainHandler.removeCallbacks(restoreRunnable)

        // Save current suggestions if not already showing a temp message (and not clearing after)
        if (!isShowingTemporaryMessage && !clearAfter) {
            savedSuggestions = currentSuggestions.toList()
            savedScores = currentScores.toList()
            savedMetas = currentMetas.toList()
            savedHighlightIndex = currentHighlightIndex
        } else if (clearAfter) {
            // Clear saved suggestions so nothing gets restored
            savedSuggestions = emptyList()
            savedScores = emptyList()
            savedMetas = emptyList()
        }
        isShowingTemporaryMessage = true

        // Clear and show single message
        removeAllViews()
        suggestionViews.clear()
        dividerViews.clear()
        currentSuggestions.clear()
        currentScores.clear()
        currentMetas.clear()

        val messageView = TextView(context).apply {
            layoutParams = LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            // The bar's accent role, checked against the bar background (SuggestionBarPalette);
            // the raw activated label colour was unreadable on several XML themes' bars.
            setTextColor(theme?.suggestionHighConfidenceColor?.takeIf { it != 0 } ?: Color.CYAN)
            typeface = Typeface.DEFAULT_BOLD
            text = message
        }
        if (undoable != null) {
            messageView.isClickable = true
            messageView.setOnClickListener { onUndoableMessageTapped(messageView) }
        }
        addView(messageView)

        // Gated: the message is often the user's own word ("Added “…” to dictionary").
        // SuggestionHandler, which builds it, takes care not to log that word; this line used
        // to print it anyway.
        if (BuildConfig.ENABLE_VERBOSE_LOGGING) Log.d(TAG, "showTemporaryMessage: '$message' for ${durationMs}ms, clearAfter=$clearAfter, undoable=${undoable != null}")

        // Schedule restore
        mainHandler.postDelayed(restoreRunnable, durationMs)
        notifyOccupancy()
    }

    // ==================== Emoji Search Mode (#41) ====================

    /**
     * #41: Show emoji search status in the suggestion bar.
     * This is a dedicated mode that takes over the suggestion bar display.
     *
     * @param message The message to display (e.g., "Type to search emoji..." or "Search: \"banana\"")
     */
    fun showEmojiSearchStatus(message: String) {
        if (isPasswordMode) return

        // Cancel any pending temporary message restore
        mainHandler.removeCallbacks(restoreRunnable)
        isShowingTemporaryMessage = false
        activeUndoable?.finish()
        activeUndoable = null

        // Enter emoji search display mode
        isInEmojiSearchMode = true

        // Clear and show single status message
        removeAllViews()
        suggestionViews.clear()
        dividerViews.clear()
        currentSuggestions.clear()
        currentScores.clear()
        currentMetas.clear()

        val statusView = TextView(context).apply {
            layoutParams = LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            setTextColor(theme?.suggestionSecondaryTextColor?.takeIf { it != 0 } ?: Color.LTGRAY)
            typeface = Typeface.DEFAULT_BOLD
            text = message
        }
        addView(statusView)
        notifyOccupancy()

        if (BuildConfig.ENABLE_VERBOSE_LOGGING) Log.d(TAG, "showEmojiSearchStatus: '$message'")
    }

    /**
     * #41: Exit emoji search mode and clear the display.
     * Restores normal suggestion bar behavior.
     */
    fun clearEmojiSearchStatus() {
        if (!isInEmojiSearchMode) return

        isInEmojiSearchMode = false

        // Clear the display
        removeAllViews()
        suggestionViews.clear()
        dividerViews.clear()
        currentSuggestions.clear()
        currentScores.clear()
        currentMetas.clear()

        notifyOccupancy()

        Log.d(TAG, "clearEmojiSearchStatus: exited emoji search mode")
    }

    /**
     * #41: Check if currently in emoji search mode.
     */
    fun isInEmojiSearchMode(): Boolean = isInEmojiSearchMode

    // ==================== Inline Autofill Support ====================
    // Track the inline autofill view to properly manage its lifecycle

    private var inlineAutofillView: View? = null
    private var isInlineAutofillMode = false

    /**
     * Set an inline autofill view to display password manager suggestions.
     * This replaces the normal suggestions with the autofill content.
     *
     * @param view The inline autofill view from InlineAutofillUtils
     */
    fun setInlineAutofillView(view: View?) {
        if (view == null) {
            clearInlineAutofillView()
            return
        }

        // #48: Allow autofill in password mode — password managers NEED to show
        // inline suggestions on password fields. Previous code blocked this silently,
        // causing Safe, Bitwarden, etc. to fail on login forms.
        // isPasswordMode only hides typed characters; autofill chips are separate.

        // Clear existing suggestions and views
        clearClipboardQuickPasteChip(notify = false)
        removeAllViews()
        suggestionViews.clear()
        dividerViews.clear()
        currentSuggestions.clear()
        currentScores.clear()
        currentMetas.clear()

        // #109: Remove padding so autofill chips get the full bar height.
        // Normal text suggestions use 8dp padding for spacing, but autofill chips
        // are rendered by the password manager at the spec height (40dp) and need
        // the full container height to avoid being clipped/cut off.
        setPadding(0, 0, 0, 0)

        // Add the inline autofill view
        inlineAutofillView = view
        isInlineAutofillMode = true

        addView(view, LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        ))

        // #109: Ensure bar is visible — password mode or empty suggestions could have
        // set visibility to GONE before autofill arrived
        visibility = VISIBLE

        Log.d(TAG, "setInlineAutofillView: Displaying inline autofill suggestions (padding removed for full height)")
        notifyOccupancy()
    }

    /**
     * Clear the inline autofill view and return to normal suggestion mode.
     */
    private fun clearInlineAutofillView() {
        if (isInlineAutofillMode && inlineAutofillView != null) {
            removeView(inlineAutofillView)
            inlineAutofillView = null
            isInlineAutofillMode = false

            // #109: Restore normal padding after autofill is cleared
            val padding = dpToPx(context, 8)
            setPadding(padding, padding, padding, padding)

            Log.d(TAG, "clearInlineAutofillView: Cleared inline autofill view, padding restored")
        }
        notifyOccupancy()
    }

    /**
     * Set the listener for suggestion selection
     */
    fun setOnSuggestionSelectedListener(listener: OnSuggestionSelectedListener?) {
        this.listener = listener
    }

    /**
     * Wire the one-row ends: the commands Gboard puts at the edges of its suggestion row,
     * shown in the same 40 dp band as the words. [dispatcher] receives the command name,
     * exactly as the toolbar's own dispatcher does, so a tap here and a tap on the toolbar
     * can never disagree about what a command does.
     *
     * Either end may be null (the tools panel is not offered while the toolbar is switched
     * off, and a command the registry does not know is never drawn). The ends are placed
     * around whatever the row is showing right now — words, or the dimmed word being typed.
     */
    fun setRowEnds(start: RowEnd?, end: RowEnd?, dispatcher: (String) -> Unit) {
        endButtonDispatcher = dispatcher
        startEndButton = start?.let { createEndButton(it) }
        endEndButton = end?.let { createEndButton(it) }
        when {
            currentSuggestions.isNotEmpty() -> rebindSuggestionViews()
            // Re-place the placeholder around the new ends, including on cold start before a
            // placeholder view has been created, so Tools and Mic appear without waiting for a
            // typed word or caret event.
            !isOccupied() -> rebindPlaceholder()
        }
    }

    /**
     * One command drawn at an edge of the row: the toolbar's own drawable for it, or — for a
     * command that has no drawable — its text symbol, which is what the toolbar draws too.
     *
     * There is deliberately no circle drawn around the microphone here: `ic_tool_mic` is
     * already Gboard's button, the mic knocked out of a filled disc. An earlier pass wrapped
     * it in a second disc and produced a donut (2026-11-28).
     */
    private fun createEndButton(end: RowEnd): View {
        val ink = theme?.suggestionTextColor?.takeIf { it != 0 } ?: Color.WHITE
        val wrapper = FrameLayout(context).apply {
            tag = end.name
            isClickable = true
            isFocusable = true
            minimumWidth = dpToPx(context, 40)
            contentDescription = end.label
            setOnClickListener { endButtonDispatcher?.invoke(end.name) }
            val outValue = TypedValue()
            if (context.theme.resolveAttribute(android.R.attr.selectableItemBackground, outValue, true)) {
                setBackgroundResource(outValue.resourceId)
            }
            if (end.iconRes != 0) {
                val icon = ImageView(context).apply {
                    setImageResource(end.iconRes)
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    imageTintList = android.content.res.ColorStateList.valueOf(ink)
                    // The wrapper is the interactive view: a clickable child would swallow the
                    // tap and expose a second, label-less node to TalkBack.
                    isClickable = false
                    isFocusable = false
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    contentDescription = null
                }
                val iconSize = dpToPx(context, END_ICON_DP)
                addView(icon, FrameLayout.LayoutParams(iconSize, iconSize, Gravity.CENTER))
            } else {
                val glyph = TextView(context).apply {
                    text = end.glyph
                    gravity = Gravity.CENTER
                    setTextColor(ink)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                    typeface = if (end.useKeyFont) Theme.getKeyFont(context) else Typeface.DEFAULT
                    isClickable = false
                    isFocusable = false
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }
                addView(glyph, FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.CENTER
                ))
            }
        }
        wrapper.layoutParams = LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        )
        return wrapper
    }

    /** One command the row can draw at an edge; see [setRowEnds]. */
    data class RowEnd(
        val name: String,
        /** The toolbar's drawable for this command, or 0 when it has none. */
        val iconRes: Int,
        /** The localized command name, for TalkBack. */
        val label: String,
        /** Text symbol drawn when [iconRes] is 0, exactly as the toolbar draws it. */
        val glyph: String,
        val useKeyFont: Boolean
    )

    /**
     * Get the currently displayed suggestions
     */
    fun getCurrentSuggestions(): List<String> {
        return currentSuggestions.toList()
    }

    /**
     * Check if there are any suggestions currently displayed
     */
    fun hasSuggestions(): Boolean {
        return currentSuggestions.isNotEmpty()
    }

    /**
     * Get the top (highest scoring) suggestion for auto-insertion
     */
    fun getTopSuggestion(): String? {
        return currentSuggestions.firstOrNull()
    }

    /**
     * Get the middle suggestion (index 2 for 5 suggestions, or first if fewer)
     * Used for auto-insertion on consecutive swipes
     */
    fun getMiddleSuggestion(): String? {
        if (currentSuggestions.isEmpty()) {
            return null
        }

        // Return middle suggestion (index 2 for 5 suggestions)
        // Or first suggestion if we have fewer than 3
        val middleIndex = min(2, currentSuggestions.size / 2)
        return currentSuggestions[middleIndex]
    }

    /**
     * Convert dp to pixels
     */
    private fun dpToPx(context: Context, dp: Int): Int {
        val density = context.resources.displayMetrics.density
        return round(dp * density).toInt()
    }

    // ==================== Password Mode Methods ====================

    companion object {
        private const val TAG = "SuggestionBar"

        /** Height of the vertical rule between words, dp. Short and centred, as on Gboard. */
        private const val DIVIDER_HEIGHT_DP = 24

        /**
         * Glyph size of the row's end buttons, dp. The same 22 dp the toolbar uses, so the
         * microphone's disc is the same size in both rows.
         */
        private const val END_ICON_DP = 22

        /** Up to this many words share the strip width equally, as on Gboard. */
        private const val MAX_EVENLY_SPACED_SUGGESTIONS = 3

        /**
         * Check if the given EditorInfo indicates a password or PIN field.
         * Detects all standard Android password input types.
         */
        @JvmStatic
        fun isPasswordField(info: EditorInfo?): Boolean =
            info != null && LearningGate.isPasswordInputType(info.inputType)
    }

    /**
     * Set the InputConnection provider for reading actual field content.
     * This allows accurate password display even when cursor is moved.
     */
    fun setInputConnectionProvider(provider: InputConnectionProvider?) {
        inputConnectionProvider = provider
    }

    /**
     * Enable or disable password mode.
     * In password mode, predictions are hidden and an eye toggle is shown.
     */
    fun setPasswordMode(enabled: Boolean) {
        if (isPasswordMode == enabled) return

        isPasswordMode = enabled
        isPasswordVisible = false
        currentPasswordText.clear()

        if (enabled) {
            clearClipboardQuickPasteChip(notify = false)
            setupPasswordModeViews()
        } else {
            clearPasswordModeViews()
        }

        // The placeholder must follow the field: a password field may never show the word
        // being typed, so the row goes without one there (SuggestionStripBandPolicy).
        rebindPlaceholder()
        // One-row: the password row owns the 40 dp band, so the toolbar must hide.
        notifyOccupancy()

        Log.d(TAG, "Password mode ${if (enabled) "enabled" else "disabled"}")
    }

    /**
     * Show a compact Gboard-style clipboard quick-paste pill with an explicit `×` dismiss button
     * in the idle suggestion strip, framed by the row's tools and mic ends.
     */
    fun setClipboardQuickPasteChip(
        clip: ClipboardQuickPastePolicy.Clip,
        onPaste: (ClipboardQuickPastePolicy.Clip) -> Unit,
        onDismiss: (ClipboardQuickPastePolicy.Clip) -> Unit
    ) {
        if (isPasswordMode || isShowingTemporaryMessage || isInlineAutofillMode ||
            currentSuggestions.isNotEmpty() || isInEmojiSearchMode
        ) {
            return
        }
        if (activeClipboardChipId == clip.id && clipboardChipView != null) {
            return
        }

        detachPlaceholder()
        contentGeneration++

        val ink = theme?.suggestionTextColor?.takeIf { it != 0 } ?: Color.WHITE
        val secondaryInk = theme?.suggestionSecondaryTextColor?.takeIf { it != 0 } ?: Color.LTGRAY
        val preview = ClipboardQuickPastePolicy.formatPreview(clip.text)

        val pillFill = (ink and 0x00FFFFFF) or 0x1A000000
        val pillStroke = (secondaryInk and 0x00FFFFFF) or 0x4D000000
        val pillBg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dpToPx(context, 12).toFloat()
            setColor(pillFill)
            setStroke(max(1, dpToPx(context, 1)), pillStroke)
        }

        val pill = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = pillBg
            setPadding(dpToPx(context, 8), 0, dpToPx(context, 2), 0)
            layoutParams = LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            ).apply {
                gravity = Gravity.CENTER_VERTICAL
            }
            contentDescription = context.getString(R.string.clipboard_quick_paste_desc, preview)
            isClickable = true
            isFocusable = true
            setOnClickListener {
                clearClipboardQuickPasteChip(notify = true)
                onPaste(clip)
            }
        }

        val iconView = ImageView(context).apply {
            setImageResource(R.drawable.ic_tool_clipboard)
            imageTintList = android.content.res.ColorStateList.valueOf(ink)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            layoutParams = LayoutParams(dpToPx(context, 14), dpToPx(context, 14)).apply {
                marginEnd = dpToPx(context, 6)
            }
        }

        val textView = TextView(context).apply {
            text = preview
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(ink)
            typeface = Typeface.DEFAULT_BOLD
            isSingleLine = true
            ellipsize = android.text.TextUtils.TruncateAt.END
            gravity = Gravity.CENTER_VERTICAL
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            // Weight 1f with WRAP_CONTENT lets short clips stay snug while long clips shrink
            // and ellipsize on narrow screens/large fonts without pushing `×` off the right edge.
            layoutParams = LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                1f
            )
        }

        val dismissButton = ImageView(context).apply {
            setImageResource(R.drawable.ic_tool_close)
            imageTintList = android.content.res.ColorStateList.valueOf(secondaryInk)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            val pad = dpToPx(context, 6)
            setPadding(pad, 0, pad, 0)
            contentDescription = context.getString(R.string.clipboard_quick_paste_dismiss)
            isClickable = true
            isFocusable = true
            layoutParams = LayoutParams(
                dpToPx(context, 28),
                ViewGroup.LayoutParams.MATCH_PARENT
            ).apply {
                marginStart = dpToPx(context, 2)
            }
            setOnClickListener {
                clearClipboardQuickPasteChip(notify = true)
                onDismiss(clip)
            }
        }

        pill.addView(iconView)
        pill.addView(textView)
        pill.addView(dismissButton)

        val centerWrap = FrameLayout(context).apply {
            layoutParams = LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
            val verticalMargin = dpToPx(context, 4)
            addView(
                pill,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    Gravity.CENTER
                ).apply {
                    topMargin = verticalMargin
                    bottomMargin = verticalMargin
                }
            )
        }

        clipboardChipView = centerWrap
        activeClipboardChipId = clip.id

        val desired = ArrayList<View>(3)
        startEndButton?.let { desired.add(it) }
        desired.add(centerWrap)
        endEndButton?.let { desired.add(it) }
        reconcileChildren(desired)
        notifyOccupancy()
    }

    /** Remove the clipboard quick-paste chip if showing. */
    fun clearClipboardQuickPasteChip(notify: Boolean = true) {
        val hadChip = clipboardChipView != null
        clipboardChipView?.let { if (it.parent === this) removeView(it) }
        clipboardChipView = null
        activeClipboardChipId = null
        if (hadChip && notify) {
            notifyOccupancy()
        }
    }

    /**
     * Check if currently in password mode.
     */
    fun isInPasswordMode(): Boolean = isPasswordMode

    /** Check if inline autofill suggestions are currently occupying the strip. */
    fun isShowingInlineAutofill(): Boolean = isInlineAutofillMode

    /**
     * #39: Enable/disable swipe predictions in password mode.
     * When true, swipe typing results will be shown even in password fields.
     */
    fun setAllowSwipeInPasswordMode(allow: Boolean) {
        allowSwipeInPasswordMode = allow
        // Called for every text field that takes focus, whatever the value.
        if (BuildConfig.ENABLE_VERBOSE_LOGGING) Log.d(TAG, "Swipe in password mode: ${if (allow) "enabled" else "disabled"}")
    }

    /**
     * Update the password text being typed.
     * Now syncs with InputConnection for accuracy.
     */
    fun updatePasswordText(text: String) {
        if (!isPasswordMode) return
        syncPasswordWithField()
    }

    /**
     * Append a character to the password text.
     * Now syncs with InputConnection for accuracy.
     */
    fun appendPasswordChar(char: Char) {
        if (!isPasswordMode) return
        syncPasswordWithField()
    }

    /**
     * Delete the last character from password text.
     * Now syncs with InputConnection for accuracy.
     */
    fun deletePasswordChar() {
        if (!isPasswordMode) return
        syncPasswordWithField()
    }

    /**
     * Clear the password text (e.g., when field is cleared or focus changes).
     */
    fun clearPasswordText() {
        currentPasswordText.clear()
        updatePasswordDisplay()
    }

    /**
     * Setup the password mode views using RelativeLayout for true fixed positioning.
     * Key insight: Use START_OF constraint to make scroll view end where icon begins.
     * This prevents the scroll view content from pushing the icon off screen.
     */
    // ClickableViewAccessibility: the scrollView touch listener below only
    // coordinates scroll interception (requestDisallowInterceptTouchEvent) and
    // returns false so the ScrollView handles scrolling itself. It never consumes
    // a tap as a click, so performClick() has no meaning here.
    @SuppressLint("ClickableViewAccessibility")
    private fun setupPasswordModeViews() {
        // Clear any existing suggestion views
        removeAllViews()
        suggestionViews.clear()
        dividerViews.clear()

        // #109: Remove padding so password eye icon (36dp) and autofill chips
        // get the full 40dp bar height. Password views manage their own spacing.
        setPadding(0, 0, 0, 0)

        val iconSize = dpToPx(context, 36)
        val iconMargin = dpToPx(context, 8)

        // Create RelativeLayout container - this is key for proper constraint-based positioning
        passwordContainer = RelativeLayout(context).apply {
            layoutParams = LayoutParams(
                LayoutParams.MATCH_PARENT,
                LayoutParams.MATCH_PARENT
            )
        }

        // Create eye toggle FIRST and assign ID (needed for START_OF constraint)
        // Anchored to ALIGN_PARENT_END so it NEVER moves
        eyeToggleView = ImageView(context).apply {
            id = View.generateViewId()  // ID required for RelativeLayout rules

            val params = RelativeLayout.LayoutParams(iconSize, iconSize).apply {
                addRule(RelativeLayout.ALIGN_PARENT_END)  // Fixed to right edge
                addRule(RelativeLayout.CENTER_VERTICAL)   // Centered vertically
                marginEnd = iconMargin
                marginStart = iconMargin
            }
            layoutParams = params

            scaleType = ImageView.ScaleType.FIT_CENTER
            isClickable = true
            isFocusable = true
            contentDescription = context.getString(R.string.suggestion_bar_toggle_password_visibility)

            // Set initial icon (visibility off = hidden)
            setImageDrawable(getVisibilityDrawable(false))
            // Same role and colour as after a toggle (togglePasswordVisibility)
            setColorFilter(theme?.suggestionSecondaryTextColor?.takeIf { it != 0 } ?: Color.GRAY)

            setOnClickListener {
                togglePasswordVisibility()
            }

            // Add ripple effect — themed when the Theme-Creator's Ripple colour is set
            // (audit H-4), otherwise the platform's borderless default as before.
            val themedRipple = theme?.rippleColor?.takeIf { it != 0 }
            if (themedRipple != null) {
                background = android.graphics.drawable.RippleDrawable(
                    android.content.res.ColorStateList.valueOf(themedRipple), null, null
                )
            } else {
                val outValue = TypedValue()
                context.theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, outValue, true)
                setBackgroundResource(outValue.resourceId)
            }
        }

        // Create HorizontalScrollView constrained to START_OF the icon
        // This creates a fixed boundary - content scrolls within, icon stays put
        val scrollView = HorizontalScrollView(context).apply {
            id = View.generateViewId()

            val params = RelativeLayout.LayoutParams(
                RelativeLayout.LayoutParams.MATCH_PARENT,
                RelativeLayout.LayoutParams.MATCH_PARENT
            ).apply {
                addRule(RelativeLayout.ALIGN_PARENT_START)  // Start at left edge
                addRule(RelativeLayout.START_OF, eyeToggleView!!.id)  // End where icon begins
                addRule(RelativeLayout.CENTER_VERTICAL)
            }
            layoutParams = params

            isHorizontalScrollBarEnabled = false // Hide scrollbar (cleaner UI)
            isClickable = true // Ensure touch events are caught
            isFocusable = true

            // fillViewport = true: stretches child to fill width when content is short (enables centering)
            // When content is long, child exceeds width and becomes scrollable
            isFillViewport = true
            setBackgroundColor(Color.TRANSPARENT)
        }

        // Wrapper for centering
        val contentWrapper = LinearLayout(context).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }

        // Revert to TextView but with touch interception fix on parent ScrollView
        passwordTextView = TextView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            
            setPadding(dpToPx(context, 16), 0, dpToPx(context, 16), 0)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            setTextColor(theme?.suggestionTextColor?.takeIf { it != 0 } ?: Color.WHITE)
            typeface = Typeface.MONOSPACE
            text = ""
            letterSpacing = 0.15f
            
            // Single line settings
            maxLines = 1
            setHorizontallyScrolling(true)
            movementMethod = null
        }

        contentWrapper.addView(passwordTextView)
        scrollView.addView(contentWrapper)

        // CRITICAL FIX: Prevent parent keyboards/gesture detectors from stealing scroll events
        scrollView.setOnTouchListener { v, event ->
            when (event.action) {
                android.view.MotionEvent.ACTION_DOWN,
                android.view.MotionEvent.ACTION_MOVE -> {
                    v.parent?.requestDisallowInterceptTouchEvent(true)
                }
                android.view.MotionEvent.ACTION_UP,
                android.view.MotionEvent.ACTION_CANCEL -> {
                    v.parent?.requestDisallowInterceptTouchEvent(false)
                }
            }
            false // Let ScrollView handle the actual scrolling
        }
        passwordContainer?.addView(eyeToggleView)   // Add icon first
        passwordContainer?.addView(scrollView)       // Add scroll view second

        addView(passwordContainer)
        updatePasswordDisplay()
    }

    /**
     * Get the appropriate visibility drawable based on state.
     */
    private fun getVisibilityDrawable(visible: Boolean): Drawable? {
        val resId = if (visible) R.drawable.ic_visibility else R.drawable.ic_visibility_off
        return ContextCompat.getDrawable(context, resId)
    }

    /**
     * Toggle password visibility and update the display.
     * Always reads actual text from InputConnection for accuracy.
     */
    private fun togglePasswordVisibility() {
        isPasswordVisible = !isPasswordVisible

        // Always sync with actual field content when toggling
        refreshPasswordFromField()

        updatePasswordDisplay()

        updateEyeToggle()

        if (BuildConfig.ENABLE_VERBOSE_LOGGING) Log.d(TAG, "Password visibility toggled: ${if (isPasswordVisible) "visible" else "hidden"}")
    }

    /** Draw the eye open or closed to match [isPasswordVisible]. */
    private fun updateEyeToggle() {
        eyeToggleView?.apply {
            setImageDrawable(getVisibilityDrawable(isPasswordVisible))
            val color = if (isPasswordVisible) {
                theme?.suggestionHighConfidenceColor?.takeIf { it != 0 } ?: Color.CYAN
            } else {
                theme?.suggestionSecondaryTextColor?.takeIf { it != 0 } ?: Color.GRAY
            }
            setColorFilter(color)
        }
    }

    /**
     * Read the actual password text from the input field via InputConnection.
     * This ensures accuracy for select-all+delete, cursor movement, etc.
     */
    private fun refreshPasswordFromField() {
        val ic = inputConnectionProvider?.getInputConnection() ?: return

        try {
            // Get text before and after cursor, combine for full content
            val beforeCursor = ic.getTextBeforeCursor(1000, 0)?.toString() ?: ""
            val afterCursor = ic.getTextAfterCursor(1000, 0)?.toString() ?: ""
            val fullText = beforeCursor + afterCursor

            currentPasswordText.clear()
            currentPasswordText.append(fullText)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to read password from field", e)
        }
    }

    /**
     * Sync password display with actual field content.
     * Called after any input operation to handle select-all+delete, etc.
     */
    fun syncPasswordWithField() {
        if (!isPasswordMode) return
        refreshPasswordFromField()
        updatePasswordDisplay()
    }

    /**
     * Update the password display based on visibility state.
     * Shows dots (●) when hidden, actual text when visible.
     */
    private fun updatePasswordDisplay() {
        passwordTextView?.apply {
            if (currentPasswordText.isEmpty()) {
                text = ""
                visibility = View.VISIBLE  // Keep visible for layout stability
            } else if (isPasswordVisible) {
                // Show actual password text
                text = currentPasswordText.toString()
                visibility = View.VISIBLE
            } else {
                // Show dots for hidden password
                text = "●".repeat(currentPasswordText.length)
                visibility = View.VISIBLE
            }
        }
    }

    /**
     * Clear password mode views and restore normal suggestion bar behavior.
     */
    private fun clearPasswordModeViews() {
        passwordContainer = null
        passwordTextView = null
        eyeToggleView = null
        currentPasswordText.clear()
        isPasswordVisible = false

        // Clear all views - suggestions will be recreated as needed
        removeAllViews()
        suggestionViews.clear()
        dividerViews.clear()

        // #109: Restore normal padding after leaving password/autofill mode
        val padding = dpToPx(context, 8)
        setPadding(padding, padding, padding, padding)
    }
}
