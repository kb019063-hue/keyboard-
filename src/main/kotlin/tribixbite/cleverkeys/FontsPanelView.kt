package tribixbite.cleverkeys

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.ContextCompat

/**
 * In-keyboard Unicode font picker opened from the Tools panel.
 *
 * Follows the exact contract established by [MoreToolsPanelView]:
 * - hosted inside `contentPaneContainer`, replacing the keyboard area while open;
 * - styled strictly from the active [Theme], exposing [isBuiltFor] so a theme change builds a
 *   fresh view instead of reusing stale colours;
 * - interactive controls are outer wrappers whose child icon/text views are explicitly not
 *   clickable (avoids the ACTION_UP swallow bug documented in `AGENTS.md`).
 *
 * Interaction model (owner decision 2026-12-24):
 * - **Tap** a font card to select it immediately and jump straight back to typing.
 * - **Long-press** any card to preview a full sample sentence in the top preview strip without
 *   leaving the picker, so you can compare styles clearly before choosing.
 */
class FontsPanelView(context: Context, private val theme: Theme?) : LinearLayout(context) {

    private var activeStyle: TextFontStyle.Style = TextFontStyle.Style.NORMAL
    private var previewStyle: TextFontStyle.Style = TextFontStyle.Style.NORMAL
    private var onSelect: ((TextFontStyle.Style) -> Unit)? = null
    private var onBack: (() -> Unit)? = null
    private var onClose: (() -> Unit)? = null

    private val header = LinearLayout(context)
    private val previewBox = LinearLayout(context)
    private val previewSample = TextView(context)
    private val previewHint = TextView(context)
    private val grid = LinearLayout(context)
    private val scroll = ScrollView(context)

    init {
        orientation = VERTICAL
        setBackgroundColor(fieldColor())
        buildHeader()
        buildPreviewBar()

        grid.orientation = VERTICAL
        grid.setPadding(dp(GRID_SIDE_DP), dp(GRID_TOP_DP), dp(GRID_SIDE_DP), dp(GRID_BOTTOM_DP))

        scroll.isVerticalScrollBarEnabled = false
        scroll.addView(
            grid,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT
            )
        )

        addView(header, LayoutParams(LayoutParams.MATCH_PARENT, dp(HEADER_HEIGHT_DP)))
        addView(
            previewBox,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                leftMargin = dp(GRID_SIDE_DP)
                rightMargin = dp(GRID_SIDE_DP)
                bottomMargin = dp(PREVIEW_BOTTOM_GAP_DP)
            }
        )
        addView(scroll, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
    }

    /** Identity check: each inflated keyboard view owns its own [Theme] object. */
    fun isBuiltFor(candidate: Theme?): Boolean = theme === candidate

    /** Bind the currently active font and selection callback, then render the preview + grid. */
    fun bind(current: TextFontStyle.Style, onSelectStyle: (TextFontStyle.Style) -> Unit) {
        activeStyle = current
        previewStyle = current
        onSelect = onSelectStyle
        updatePreview(current, isTemporaryPreview = false)
        rebuildGrid()
    }

    /** Back arrow returns to the Tools panel. */
    fun setOnBack(action: () -> Unit) {
        onBack = action
    }

    /** Close X dismisses straight back to the keyboard. */
    fun setOnClose(action: () -> Unit) {
        onClose = action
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
            addView(backGlyph, FrameLayout.LayoutParams(dp(ICON_DP), dp(ICON_DP), Gravity.CENTER))
            setOnClickListener { onBack?.invoke() }
        }
        header.addView(backWrapper, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT))

        val title = TextView(context).apply {
            text = context.getString(R.string.fonts_panel_title)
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
        val wrapper = FrameLayout(context).apply {
            isClickable = true
            isFocusable = true
            minimumWidth = dp(TOUCH_MIN_DP)
            minimumHeight = dp(TOUCH_MIN_DP)
            contentDescription = context.getString(R.string.common_close)
            rippleBackground()
            addView(closeGlyph, FrameLayout.LayoutParams(dp(ICON_DP), dp(ICON_DP), Gravity.CENTER))
            setOnClickListener { onClose?.invoke() }
        }
        header.addView(wrapper, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT))
    }

    private fun buildPreviewBar() {
        previewBox.orientation = VERTICAL
        previewBox.background = roundedFill(themeColor({ colorKey }, 0x33FFFFFF), dp(CARD_RADIUS_DP))
        previewBox.setPadding(dp(PREVIEW_PAD_H_DP), dp(PREVIEW_PAD_V_DP), dp(PREVIEW_PAD_H_DP), dp(PREVIEW_PAD_V_DP))

        previewSample.setTextSize(TypedValue.COMPLEX_UNIT_SP, PREVIEW_SAMPLE_SP)
        previewSample.setTextColor(labelColor())
        previewSample.isSingleLine = true
        previewSample.ellipsize = TextUtils.TruncateAt.END
        previewSample.gravity = Gravity.CENTER_HORIZONTAL

        previewHint.setTextSize(TypedValue.COMPLEX_UNIT_SP, PREVIEW_HINT_SP)
        previewHint.setTextColor(subLabelColor())
        previewHint.isSingleLine = true
        previewHint.ellipsize = TextUtils.TruncateAt.END
        previewHint.gravity = Gravity.CENTER_HORIZONTAL

        previewBox.addView(previewSample, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        previewBox.addView(
            previewHint,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(2)
            }
        )
    }

    private fun updatePreview(style: TextFontStyle.Style, isTemporaryPreview: Boolean) {
        previewStyle = style
        previewSample.text = style.previewSentence()
        previewHint.text = if (isTemporaryPreview) {
            context.getString(R.string.fonts_previewing_label, style.displayName)
        } else {
            context.getString(R.string.fonts_preview_hint, style.displayName)
        }
    }

    private fun rebuildGrid() {
        grid.removeAllViews()
        val styles = TextFontStyle.Style.entries
        var index = 0
        while (index < styles.size) {
            val row = LinearLayout(context).apply {
                orientation = HORIZONTAL
            }
            for (col in 0 until COLUMNS) {
                val style = styles.getOrNull(index + col)
                val lp = LayoutParams(0, dp(CARD_HEIGHT_DP), 1f).apply {
                    if (col > 0) leftMargin = dp(CARD_GAP_DP)
                }
                if (style == null) {
                    row.addView(View(context), lp)
                } else {
                    row.addView(createCard(style), lp)
                }
            }
            grid.addView(
                row,
                LayoutParams(LayoutParams.MATCH_PARENT, dp(CARD_HEIGHT_DP)).apply {
                    if (index > 0) topMargin = dp(CARD_GAP_DP)
                }
            )
            index += COLUMNS
        }
    }

    private fun createCard(style: TextFontStyle.Style): View {
        val selected = style == activeStyle
        val stateSuffix = if (selected) {
            " — " + context.getString(R.string.fonts_state_active)
        } else {
            ""
        }

        val card = FrameLayout(context).apply {
            background = cardBackground(selected)
            isClickable = true
            isFocusable = true
            isLongClickable = true
            contentDescription = style.displayName + stateSuffix
            setPadding(dp(CARD_PAD_H_DP), dp(CARD_PAD_V_DP), dp(CARD_PAD_H_DP), dp(CARD_PAD_V_DP))
            setOnClickListener { onSelect?.invoke(style) }
            setOnLongClickListener {
                updatePreview(style, isTemporaryPreview = style != activeStyle)
                true
            }
        }

        val content = LinearLayout(context).apply {
            orientation = VERTICAL
            gravity = Gravity.CENTER
            isClickable = false
            isFocusable = false
        }
        val sample = TextView(context).apply {
            text = style.preview
            setTextSize(TypedValue.COMPLEX_UNIT_SP, CARD_SAMPLE_SP)
            setTextColor(labelColor())
            gravity = Gravity.CENTER
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.END
            isClickable = false
            isFocusable = false
        }
        val caption = TextView(context).apply {
            text = style.displayName
            setTextSize(TypedValue.COMPLEX_UNIT_SP, CARD_CAPTION_SP)
            setTextColor(if (selected) labelColor() else subLabelColor())
            gravity = Gravity.CENTER
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.END
            isClickable = false
            isFocusable = false
        }

        content.addView(sample, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        content.addView(
            caption,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(2)
            }
        )
        card.addView(
            content,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
        )
        return card
    }

    private fun cardBackground(selected: Boolean): android.graphics.drawable.Drawable {
        val fillColor = if (selected) {
            themeColor({ colorKeyActivated }, labelColor())
        } else {
            themeColor({ colorKey }, 0x26FFFFFF)
        }
        val radius = theme?.keyBorderRadius?.takeIf { it > 0f }?.toInt() ?: dp(CARD_RADIUS_DP)
        val fill = roundedFill(fillColor, radius)
        val outValue = TypedValue()
        if (!context.theme.resolveAttribute(android.R.attr.selectableItemBackground, outValue, true)) {
            return fill
        }
        val ripple = ContextCompat.getDrawable(context, outValue.resourceId) ?: return fill
        return LayerDrawable(arrayOf(fill, ripple))
    }

    private fun roundedFill(color: Int, radiusPx: Int): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = radiusPx.toFloat()
        }

    private fun themeColor(pick: Theme.() -> Int, fallback: Int): Int {
        val t = theme ?: return fallback
        val value = pick(t)
        return if (value != 0) value else fallback
    }

    private fun fieldColor(): Int = themeColor({ colorKeyboardBackground }, 0xCC141619.toInt())
    private fun labelColor(): Int = themeColor({ labelColor }, 0xFFFFFFFF.toInt())
    private fun subLabelColor(): Int = themeColor({ subLabelColor }, 0x99FFFFFF.toInt())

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
        private const val COLUMNS = 2
        private const val HEADER_HEIGHT_DP = 44
        private const val HEADER_PADDING_H_DP = 8
        private const val TITLE_GAP_DP = 8
        private const val ICON_DP = 22
        private const val TOUCH_MIN_DP = 48

        private const val PREVIEW_PAD_H_DP = 12
        private const val PREVIEW_PAD_V_DP = 8
        private const val PREVIEW_BOTTOM_GAP_DP = 6

        private const val GRID_SIDE_DP = 10
        private const val GRID_TOP_DP = 2
        private const val GRID_BOTTOM_DP = 10
        private const val CARD_HEIGHT_DP = 56
        private const val CARD_GAP_DP = 8
        private const val CARD_PAD_H_DP = 10
        private const val CARD_PAD_V_DP = 6
        private const val CARD_RADIUS_DP = 12

        private const val TITLE_TEXT_SP = 15f
        private const val PREVIEW_SAMPLE_SP = 15f
        private const val PREVIEW_HINT_SP = 11f
        private const val CARD_SAMPLE_SP = 16f
        private const val CARD_CAPTION_SP = 11f
    }
}
