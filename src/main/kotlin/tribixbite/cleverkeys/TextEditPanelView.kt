package tribixbite.cleverkeys

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Dedicated Gboard-style Text Editing D-pad pane opened from the Tools panel.
 *
 * Follows the exact contract established by [MoreToolsPanelView] and [FontsPanelView]:
 * - hosted inside `contentPaneContainer`, replacing the keyboard area while open;
 * - styled strictly from the active [Theme], exposing [isBuiltFor] so a theme change builds a
 *   fresh view instead of reusing stale colours;
 * - interactive controls are outer wrappers whose child icon/text views are explicitly not
 *   clickable (avoids the ACTION_UP swallow bug documented in `AGENTS.md`).
 *
 * Layout:
 * - Header: Back arrow (returns to Tools), "Text editing" title, Close X (returns to typing).
 * - 3×3 D-pad: Undo / ▲ / Select All, ◄ / Select toggle / ►, Home / ▼ / End.
 * - Bottom strip: Cut / Copy / Paste / Backspace.
 *
 * Holding ▲, ▼, ◄, ► or Backspace repeats cleanly and stops on release, cancel or detach.
 * Turning **Select** on highlights the center key and sends Shift with every movement action.
 */
class TextEditPanelView(context: Context, private val theme: Theme?) : LinearLayout(context) {

    private var selecting: Boolean = false
    private var onAction: ((TextEditPanel.Action, Boolean) -> Unit)? = null
    private var onBack: (() -> Unit)? = null
    private var onClose: (() -> Unit)? = null

    private val header = LinearLayout(context)
    private val gridContainer = LinearLayout(context)
    private val bottomBar = LinearLayout(context)
    private var selectTile: FrameLayout? = null
    private var selectLabel: TextView? = null

    private val repeatHandler = Handler(Looper.getMainLooper())
    private var activeRepeat: Runnable? = null

    init {
        orientation = VERTICAL
        setBackgroundColor(fieldColor())
        buildHeader()
        buildGrid()
        buildBottomBar()

        addView(header, LayoutParams(LayoutParams.MATCH_PARENT, dp(HEADER_HEIGHT_DP)))
        addView(gridContainer, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        addView(
            View(context).apply { setBackgroundColor(dividerColor()) },
            LayoutParams(LayoutParams.MATCH_PARENT, dp(1)).apply {
                leftMargin = dp(SIDE_PADDING_DP)
                rightMargin = dp(SIDE_PADDING_DP)
            }
        )
        addView(bottomBar, LayoutParams(LayoutParams.MATCH_PARENT, dp(BOTTOM_BAR_HEIGHT_DP)))
    }

    /** Identity check: each inflated keyboard view owns its own [Theme] object. */
    fun isBuiltFor(candidate: Theme?): Boolean = theme === candidate

    /** Bind the action callback and reset transient selection mode on every open. */
    fun bind(dispatch: (TextEditPanel.Action, Boolean) -> Unit) {
        onAction = dispatch
        setSelecting(false)
    }

    /** Back arrow returns to the Tools panel. */
    fun setOnBack(action: () -> Unit) {
        onBack = action
    }

    /** Close X dismisses straight back to the keyboard. */
    fun setOnClose(action: () -> Unit) {
        onClose = action
    }

    override fun onDetachedFromWindow() {
        stopRepeat()
        super.onDetachedFromWindow()
    }

    private fun setSelecting(enabled: Boolean) {
        selecting = enabled
        selectTile?.let { tile ->
            tile.isSelected = enabled
            tile.background = keyBackground(selected = enabled)
        }
        selectLabel?.setTextColor(if (enabled) selectedTextColor() else labelColor())
    }

    private fun buildHeader() {
        header.orientation = HORIZONTAL
        header.gravity = Gravity.CENTER_VERTICAL
        header.setPadding(dp(HEADER_PADDING_H_DP), 0, dp(HEADER_PADDING_H_DP), 0)

        val backGlyph = ImageView(context).apply {
            setImageResource(R.drawable.ic_clipboard_back)
            imageTintList = ColorStateList.valueOf(labelColor())
            scaleType = ImageView.ScaleType.FIT_CENTER
            isClickable = false
            isFocusable = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        val backWrapper = FrameLayout(context).apply {
            isClickable = true
            isFocusable = true
            minimumWidth = dp(TOUCH_MIN_DP)
            minimumHeight = dp(TOUCH_MIN_DP)
            contentDescription = context.getString(R.string.common_back)
            rippleBackground()
            addView(backGlyph, FrameLayout.LayoutParams(dp(HEADER_ICON_DP), dp(HEADER_ICON_DP), Gravity.CENTER))
            setOnClickListener {
                stopRepeat()
                onBack?.invoke()
            }
        }
        header.addView(backWrapper, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT))

        val title = TextView(context).apply {
            text = context.getString(R.string.text_edit_panel_title)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, TITLE_TEXT_SP)
            setTextColor(labelColor())
            typeface = Typeface.DEFAULT_BOLD
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(TITLE_GAP_DP), 0, dp(TITLE_GAP_DP), 0)
        }
        header.addView(
            title,
            LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { gravity = Gravity.CENTER_VERTICAL }
        )

        val closeGlyph = ImageView(context).apply {
            setImageResource(R.drawable.ic_tool_close)
            imageTintList = ColorStateList.valueOf(subLabelColor())
            scaleType = ImageView.ScaleType.FIT_CENTER
            isClickable = false
            isFocusable = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        val closeWrapper = FrameLayout(context).apply {
            isClickable = true
            isFocusable = true
            minimumWidth = dp(TOUCH_MIN_DP)
            minimumHeight = dp(TOUCH_MIN_DP)
            contentDescription = context.getString(R.string.common_close)
            rippleBackground()
            addView(closeGlyph, FrameLayout.LayoutParams(dp(HEADER_ICON_DP), dp(HEADER_ICON_DP), Gravity.CENTER))
            setOnClickListener {
                stopRepeat()
                onClose?.invoke()
            }
        }
        header.addView(closeWrapper, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT))
    }

    private fun buildGrid() {
        gridContainer.orientation = VERTICAL
        gridContainer.setPadding(
            dp(SIDE_PADDING_DP),
            dp(GRID_TOP_DP),
            dp(SIDE_PADDING_DP),
            dp(GRID_BOTTOM_DP)
        )

        for (rowCells in TextEditPanel.GRID_ROWS) {
            val row = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            for ((colIndex, cell) in rowCells.withIndex()) {
                val tile = when (cell) {
                    is TextEditPanel.Cell.SelectToggle -> buildSelectToggle()
                    is TextEditPanel.Cell.Command -> buildGridCommand(cell.action)
                }
                row.addView(
                    tile,
                    LayoutParams(0, LayoutParams.MATCH_PARENT, 1f).apply {
                        if (colIndex > 0) leftMargin = dp(CELL_GAP_DP)
                    }
                )
            }
            gridContainer.addView(
                row,
                LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f).apply {
                    topMargin = dp(CELL_GAP_DP)
                }
            )
        }
    }

    private fun buildSelectToggle(): FrameLayout {
        val label = TextView(context).apply {
            text = context.getString(R.string.text_edit_select)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, SELECT_TEXT_SP)
            setTextColor(labelColor())
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.END
            isClickable = false
            isFocusable = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        val wrapper = FrameLayout(context).apply {
            isClickable = true
            isFocusable = true
            minimumWidth = dp(TOUCH_MIN_DP)
            minimumHeight = dp(TOUCH_MIN_DP)
            contentDescription = context.getString(R.string.text_edit_select)
            background = keyBackground(selected = false)
            addView(
                label,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    Gravity.CENTER
                ).apply {
                    leftMargin = dp(6)
                    rightMargin = dp(6)
                }
            )
            setOnClickListener {
                performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                setSelecting(!selecting)
            }
        }
        selectTile = wrapper
        selectLabel = label
        return wrapper
    }

    private fun buildGridCommand(action: TextEditPanel.Action): FrameLayout {
        val glyphText: String? = when (action) {
            TextEditPanel.Action.UP -> "\u25B2"
            TextEditPanel.Action.DOWN -> "\u25BC"
            TextEditPanel.Action.LEFT -> "\u25C0"
            TextEditPanel.Action.RIGHT -> "\u25B6"
            TextEditPanel.Action.LINE_START -> "\u21E4"
            TextEditPanel.Action.LINE_END -> "\u21E5"
            TextEditPanel.Action.UNDO -> "\u21B6"
            else -> null
        }
        val labelResId: Int = when (action) {
            TextEditPanel.Action.UP -> R.string.cmd_cursor_up
            TextEditPanel.Action.DOWN -> R.string.cmd_cursor_down
            TextEditPanel.Action.LEFT -> R.string.cmd_cursor_left
            TextEditPanel.Action.RIGHT -> R.string.cmd_cursor_right
            TextEditPanel.Action.LINE_START -> R.string.cmd_home
            TextEditPanel.Action.LINE_END -> R.string.cmd_end
            TextEditPanel.Action.UNDO -> R.string.cmd_undo
            TextEditPanel.Action.SELECT_ALL -> R.string.cmd_select_all
            else -> R.string.text_edit_panel_title
        }
        val isArrow: Boolean = when (action) {
            TextEditPanel.Action.UP,
            TextEditPanel.Action.DOWN,
            TextEditPanel.Action.LEFT,
            TextEditPanel.Action.RIGHT -> true
            else -> false
        }

        val content = LinearLayout(context).apply {
            orientation = VERTICAL
            gravity = Gravity.CENTER
            isClickable = false
            isFocusable = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }

        if (glyphText != null) {
            content.addView(
                TextView(context).apply {
                    text = glyphText
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, if (isArrow) ARROW_TEXT_SP else SYMBOL_TEXT_SP)
                    setTextColor(labelColor())
                    gravity = Gravity.CENTER
                    isClickable = false
                    isFocusable = false
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                },
                LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT)
            )
        }

        if (!isArrow) {
            content.addView(
                TextView(context).apply {
                    text = context.getString(labelResId)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, if (glyphText == null) SELECT_TEXT_SP else CAPTION_TEXT_SP)
                    setTextColor(if (glyphText == null) labelColor() else subLabelColor())
                    if (glyphText == null) typeface = Typeface.DEFAULT_BOLD
                    gravity = Gravity.CENTER
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                    isClickable = false
                    isFocusable = false
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                },
                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                    leftMargin = dp(4)
                    rightMargin = dp(4)
                }
            )
        }

        return wrapActionTile(
            action = action,
            content = content,
            description = context.getString(labelResId),
            background = keyBackground(selected = false)
        )
    }

    private fun buildBottomBar() {
        bottomBar.orientation = HORIZONTAL
        bottomBar.gravity = Gravity.CENTER_VERTICAL
        bottomBar.setPadding(
            dp(SIDE_PADDING_DP),
            dp(BOTTOM_PAD_V_DP),
            dp(SIDE_PADDING_DP),
            dp(BOTTOM_PAD_V_DP)
        )

        for ((index, action) in TextEditPanel.BOTTOM_ACTIONS.withIndex()) {
            val labelResId: Int = when (action) {
                TextEditPanel.Action.CUT -> R.string.cmd_cut
                TextEditPanel.Action.COPY -> R.string.cmd_copy
                TextEditPanel.Action.PASTE -> R.string.cmd_paste
                TextEditPanel.Action.BACKSPACE -> R.string.cmd_backspace
                else -> R.string.text_edit_panel_title
            }
            val glyph: String? = when (action) {
                TextEditPanel.Action.CUT -> "\u2702"
                TextEditPanel.Action.BACKSPACE -> "\u232B"
                else -> null
            }

            val iconRes: Int = when (action) {
                TextEditPanel.Action.COPY -> R.drawable.ic_content_copy
                TextEditPanel.Action.PASTE -> R.drawable.ic_clipboard_paste
                else -> 0
            }

            val content = LinearLayout(context).apply {
                orientation = VERTICAL
                gravity = Gravity.CENTER
                isClickable = false
                isFocusable = false
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }

            if (iconRes != 0) {
                content.addView(
                    ImageView(context).apply {
                        setImageResource(iconRes)
                        imageTintList = ColorStateList.valueOf(labelColor())
                        scaleType = ImageView.ScaleType.FIT_CENTER
                        isClickable = false
                        isFocusable = false
                        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    },
                    LayoutParams(dp(BOTTOM_ICON_DP), dp(BOTTOM_ICON_DP))
                )
            } else if (glyph != null) {
                content.addView(
                    TextView(context).apply {
                        text = glyph
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, BOTTOM_GLYPH_SP)
                        setTextColor(labelColor())
                        gravity = Gravity.CENTER
                        isClickable = false
                        isFocusable = false
                        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    },
                    LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT)
                )
            }

            if (action != TextEditPanel.Action.BACKSPACE) {
                content.addView(
                    TextView(context).apply {
                        text = context.getString(labelResId)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, CAPTION_TEXT_SP)
                        setTextColor(subLabelColor())
                        gravity = Gravity.CENTER
                        isSingleLine = true
                        ellipsize = TextUtils.TruncateAt.END
                        isClickable = false
                        isFocusable = false
                        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    },
                    LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
                )
            }

            val tile = wrapActionTile(
                action = action,
                content = content,
                description = context.getString(labelResId),
                background = keyBackground(selected = false)
            )
            bottomBar.addView(
                tile,
                LayoutParams(0, LayoutParams.MATCH_PARENT, 1f).apply {
                    if (index > 0) leftMargin = dp(CELL_GAP_DP)
                }
            )
        }
    }

    private fun wrapActionTile(
        action: TextEditPanel.Action,
        content: View,
        description: String,
        background: Drawable
    ): FrameLayout = FrameLayout(context).apply {
        isClickable = true
        isFocusable = true
        minimumWidth = dp(TOUCH_MIN_DP)
        minimumHeight = dp(TOUCH_MIN_DP)
        contentDescription = description
        this.background = background
        addView(
            content,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
        )
        if (TextEditPanel.repeatsOnHold(action)) {
            var dispatchedByTouch = false
            setOnTouchListener { view, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        dispatchedByTouch = true
                        view.isPressed = true
                        view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        dispatch(action)
                        startRepeat(action)
                        true
                    }
                    MotionEvent.ACTION_UP -> {
                        view.isPressed = false
                        stopRepeat()
                        view.performClick()
                        true
                    }
                    MotionEvent.ACTION_CANCEL -> {
                        dispatchedByTouch = false
                        view.isPressed = false
                        stopRepeat()
                        true
                    }
                    else -> false
                }
            }
            // Accessibility click hook (TalkBack / Switch Access) fires once when no ACTION_DOWN
            // already handled the press.
            setOnClickListener {
                if (dispatchedByTouch) {
                    dispatchedByTouch = false
                } else {
                    dispatch(action)
                }
            }
        } else {
            setOnClickListener {
                performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                dispatch(action)
            }
        }
    }

    private fun dispatch(action: TextEditPanel.Action) {
        onAction?.invoke(action, selecting)
    }

    private fun startRepeat(action: TextEditPanel.Action) {
        stopRepeat()
        val runnable = object : Runnable {
            override fun run() {
                dispatch(action)
                repeatHandler.postDelayed(this, TextEditPanel.REPEAT_INTERVAL_MS)
            }
        }
        activeRepeat = runnable
        repeatHandler.postDelayed(runnable, TextEditPanel.REPEAT_DELAY_MS)
    }

    private fun stopRepeat() {
        activeRepeat?.let { repeatHandler.removeCallbacks(it) }
        activeRepeat = null
    }

    private fun keyBackground(selected: Boolean): Drawable {
        val fillColor = if (selected) {
            themeColor({ colorKeyActivated }, labelColor())
        } else {
            themeColor({ colorKey }, 0x26FFFFFF)
        }
        val radius = theme?.keyBorderRadius?.takeIf { it > 0f }?.toInt() ?: dp(CELL_RADIUS_DP)
        val fill = GradientDrawable().apply {
            setColor(fillColor)
            cornerRadius = radius.toFloat()
        }
        val mask = GradientDrawable().apply {
            setColor(0xFFFFFFFF.toInt())
            cornerRadius = radius.toFloat()
        }
        val rippleTint = (0x26 shl 24) or (labelColor() and 0x00FFFFFF)
        return android.graphics.drawable.RippleDrawable(
            ColorStateList.valueOf(rippleTint),
            fill,
            mask
        )
    }

    private fun themeColor(pick: Theme.() -> Int, fallback: Int): Int {
        val t = theme ?: return fallback
        val value = pick(t)
        return if (value != 0) value else fallback
    }

    private fun fieldColor(): Int = themeColor({ colorKeyboardBackground }, 0xCC141619.toInt())
    private fun labelColor(): Int = themeColor({ labelColor }, 0xFFFFFFFF.toInt())
    private fun subLabelColor(): Int = themeColor({ subLabelColor }, 0x99FFFFFF.toInt())
    private fun selectedTextColor(): Int {
        val activeFill = themeColor({ colorKeyActivated }, labelColor())
        return MoreToolsPanelStyle.contrastOn(activeFill)
    }
    private fun dividerColor(): Int = themeColor({ colorKey }, 0x22FFFFFF)

    private fun View.rippleBackground() {
        val outValue = TypedValue()
        if (context.theme.resolveAttribute(android.R.attr.selectableItemBackground, outValue, true)) {
            setBackgroundResource(outValue.resourceId)
        }
    }

    private fun dp(value: Int): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP,
        value.toFloat(),
        resources.displayMetrics
    ).toInt()

    companion object {
        private const val HEADER_HEIGHT_DP = 44
        private const val HEADER_PADDING_H_DP = 8
        private const val HEADER_ICON_DP = 22
        private const val TITLE_GAP_DP = 8
        private const val TOUCH_MIN_DP = 48

        private const val SIDE_PADDING_DP = 10
        private const val GRID_TOP_DP = 2
        private const val GRID_BOTTOM_DP = 8
        private const val CELL_GAP_DP = 8
        private const val CELL_RADIUS_DP = 12

        private const val BOTTOM_BAR_HEIGHT_DP = 56
        private const val BOTTOM_PAD_V_DP = 6
        private const val BOTTOM_ICON_DP = 20

        private const val TITLE_TEXT_SP = 15f
        private const val ARROW_TEXT_SP = 22f
        private const val SYMBOL_TEXT_SP = 18f
        private const val SELECT_TEXT_SP = 13f
        private const val CAPTION_TEXT_SP = 10f
        private const val BOTTOM_GLYPH_SP = 18f
    }
}
