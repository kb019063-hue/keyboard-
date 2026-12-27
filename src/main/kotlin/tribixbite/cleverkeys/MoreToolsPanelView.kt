package tribixbite.cleverkeys

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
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
 * The tools panel that the toolbar's grid key opens — a customizable keyboard surface, not a
 * dialog box.
 *
 * Styled from the active [Theme] plus the user's [MoreToolsPanelStyle] (chosen in the live
 * Tools UI Style Designer reachable from the header palette button or Settings -> Toolbar):
 * - **Shapes:** rounded Cards, Gboard-style Circles, horizontal Pill rows, or Minimal borderless;
 * - **Surfaces:** Filled, Outlined (hairline border), or Flat;
 * - **Accents:** explicit high-contrast color (default Gboard Blue) or active theme color, with
 *   luminance-aware foreground ink via [MoreToolsPanelStyle.contrastOn];
 * - **Layout:** 2-5 columns, compact/standard/spacious sizing, optional labels, active ON dot
 *   badge, and optional Toggles / Shortcuts section headers.
 *
 * Everything lives inside `contentPaneContainer`, replacing the keyboard area while open, and
 * keeps every tile comfortably clickable on its outer wrapper (child icon/text views are
 * non-clickable to avoid the ACTION_UP swallow bug).
 */
class MoreToolsPanelView(context: Context, private val theme: Theme?) : LinearLayout(context) {

    /** Re-invoked after every tap so a switch's lit state and caption track the real value. */
    private var onToolTap: ((MoreToolsPanel.Key) -> Unit)? = null

    /** Grid rebuilt from this on every [bind] or style change; null until supplied. */
    private var state: MoreToolsPanel.State? = null

    /** Active visual style chosen in the Tools UI Style Designer. */
    private var style: MoreToolsPanelStyle = MoreToolsPanelStyle.DEFAULT

    /** The X in the header. Set by [setOnClose] before the panel is shown. */
    private var onClose: (() -> Unit)? = null

    /** The palette/customize button in the header. Set by [setOnCustomize] before shown. */
    private var onCustomize: (() -> Unit)? = null

    private val header = LinearLayout(context)
    private val title = TextView(context)
    private val grid = LinearLayout(context)
    private val scroll = ScrollView(context)

    init {
        orientation = VERTICAL
        setBackgroundColor(fieldColor())
        buildHeader()
        scroll.isVerticalScrollBarEnabled = false
        scroll.addView(
            grid,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT
            )
        )
        addView(header, LayoutParams(LayoutParams.MATCH_PARENT, dp(HEADER_HEIGHT_DP)))
        addView(scroll, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        grid.orientation = VERTICAL
    }

    /**
     * Whether this panel was built with [candidate] (the same object, not an equal one). Every
     * colour here is read from that Theme, so a panel built for another theme cannot be
     * re-bound into the new one: the host builds a fresh panel instead.
     */
    fun isBuiltFor(candidate: Theme?): Boolean = theme === candidate

    /** Apply a new [MoreToolsPanelStyle] and repaint immediately if already bound. */
    fun applyStyle(newStyle: MoreToolsPanelStyle) {
        if (style == newStyle) return
        style = newStyle
        if (state != null) rebuildGrid()
    }

    /**
     * Show [state] and route taps to [onTap]. Safe to call repeatedly: the grid is rebuilt from
     * scratch, so a toggle that flipped the value of one switch cannot leave a stale tile behind.
     */
    fun bind(state: MoreToolsPanel.State, onTap: (MoreToolsPanel.Key) -> Unit) {
        this.state = state
        this.onToolTap = onTap
        rebuildGrid()
    }

    /** The panel's own dismiss affordance. */
    fun setOnClose(action: () -> Unit) {
        onClose = action
    }

    /** Opens the interactive Tools UI Style Designer in Settings. */
    fun setOnCustomize(action: () -> Unit) {
        onCustomize = action
    }

    private fun buildHeader() {
        header.orientation = HORIZONTAL
        header.gravity = Gravity.CENTER_VERTICAL
        header.setPadding(dp(HEADER_PADDING_H_DP), 0, dp(HEADER_PADDING_H_DP), 0)

        title.text = context.getString(R.string.more_tools_sheet_title)
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, TITLE_TEXT_SP)
        title.setTextColor(labelColor())
        title.typeface = Typeface.DEFAULT_BOLD
        title.isSingleLine = true
        title.ellipsize = TextUtils.TruncateAt.END
        title.setPadding(dp(TITLE_PADDING_START_DP), 0, 0, 0)
        header.addView(
            title,
            LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { gravity = Gravity.CENTER_VERTICAL }
        )

        val customizeGlyph = ImageView(context).apply {
            setImageResource(R.drawable.ic_tool_theme)
            imageTintList = ColorStateList.valueOf(subLabelColor())
            scaleType = ImageView.ScaleType.FIT_CENTER
            isClickable = false
            isFocusable = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        val customizeWrapper = FrameLayout(context).apply {
            isClickable = true
            isFocusable = true
            minimumWidth = dp(TOUCH_MIN_DP)
            minimumHeight = dp(TOUCH_MIN_DP)
            contentDescription = context.getString(R.string.common_edit)
            background = borderlessRippleBackground()
            addView(customizeGlyph, FrameLayout.LayoutParams(dp(HEADER_CUSTOMIZE_ICON_DP), dp(HEADER_CUSTOMIZE_ICON_DP), Gravity.CENTER))
            setOnClickListener { onCustomize?.invoke() }
        }
        header.addView(customizeWrapper, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT))

        // A separate view for the glyph so the 48 dp hit target is the wrapper, not the icon —
        // the same rule KeyboardToolbar learned the hard way (a clickable child eats ACTION_UP).
        val glyph = ImageView(context).apply {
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
            // Named, for the same reason every tile is: this wrapper is the clickable+focusable
            // node, so TalkBack lands on it and reads its contentDescription.
            contentDescription = context.getString(R.string.common_close)
            background = borderlessRippleBackground()
            addView(glyph, FrameLayout.LayoutParams(dp(HEADER_ICON_DP), dp(HEADER_ICON_DP), Gravity.CENTER))
            setOnClickListener { onClose?.invoke() }
        }
        header.addView(wrapper, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT))
    }

    private fun rebuildGrid() {
        val current = state ?: return
        grid.removeAllViews()
        grid.setPadding(dp(GRID_SIDE_DP), dp(GRID_TOP_DP), dp(GRID_SIDE_DP), dp(GRID_BOTTOM_DP))

        val tileHeightPx = dp(style.tileHeightDp())
        val gapPx = dp(cellGapDp())
        val sections = style.buildSections(current)

        for ((sectionIndex, section) in sections.withIndex()) {
            val sectionKind = section.kind
            if (sectionKind != null) {
                if (sectionIndex > 0) {
                    grid.addView(
                        View(context).apply { setBackgroundColor(dividerColor()) },
                        LayoutParams(LayoutParams.MATCH_PARENT, dp(1)).apply {
                            topMargin = dp(SECTION_GAP_DP)
                            leftMargin = dp(4)
                            rightMargin = dp(4)
                        }
                    )
                }
                val headerLabel = TextView(context).apply {
                    text = context.getString(
                        when (sectionKind) {
                            MoreToolsPanelStyle.SectionKind.TOGGLES -> R.string.more_tools_section_toggles
                            MoreToolsPanelStyle.SectionKind.SHORTCUTS -> R.string.more_tools_section_shortcuts
                        }
                    ).uppercase()
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, SECTION_LABEL_SP)
                    setTextColor(subLabelColor())
                    typeface = Typeface.DEFAULT_BOLD
                    letterSpacing = 0.08f
                    setPadding(dp(4), dp(if (sectionIndex == 0) 2 else 8), dp(4), dp(4))
                }
                grid.addView(headerLabel, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
            }

            for ((rowIndex, row) in section.rows.withIndex()) {
                val rowView = LinearLayout(context).apply {
                    orientation = HORIZONTAL
                    gravity = Gravity.TOP
                }
                for ((colIndex, cell) in row.withIndex()) {
                    val lp = LayoutParams(0, tileHeightPx, 1f).apply {
                        if (colIndex > 0) leftMargin = gapPx
                    }
                    if (cell == null) {
                        rowView.addView(View(context), lp)
                    } else {
                        rowView.addView(createTile(cell), lp)
                    }
                }
                grid.addView(
                    rowView,
                    LayoutParams(LayoutParams.MATCH_PARENT, tileHeightPx).apply {
                        if (rowIndex > 0) topMargin = gapPx
                    }
                )
            }
        }
    }

    private fun createTile(cell: MoreToolsPanel.Cell): View = when (style.shape) {
        MoreToolsPanelStyle.Shape.CIRCLES -> createCircleTile(cell)
        MoreToolsPanelStyle.Shape.PILLS -> createPillTile(cell)
        MoreToolsPanelStyle.Shape.MINIMAL -> createMinimalTile(cell)
        MoreToolsPanelStyle.Shape.CARDS -> createCardTile(cell)
    }

    private fun createCardTile(cell: MoreToolsPanel.Cell): View {
        val isSwitch = MoreToolsPanel.isSwitch(cell.key)
        val lit = isSwitch && cell.checked
        val accent = activeAccentColor()
        val litInk = MoreToolsPanelStyle.contrastOn(accent)
        val radiusPx = tileRadiusPx()

        val tile = FrameLayout(context).apply {
            background = roundedTileRipple(lit = lit, accent = accent, radiusPx = radiusPx)
            isClickable = true
            isFocusable = true
            contentDescription = accessibilityText(cell, isSwitch)
            setOnClickListener { onToolTap?.invoke(cell.key) }
            setPadding(dp(TILE_PADDING_DP), dp(TILE_PADDING_V_DP), dp(TILE_PADDING_DP), dp(TILE_PADDING_V_DP))
        }

        val column = LinearLayout(context).apply {
            orientation = VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            isClickable = false
            isFocusable = false
        }
        val glyph = ImageView(context).apply {
            setImageResource(iconRes(cell.key))
            imageTintList = ColorStateList.valueOf(if (lit) litInk else labelColor())
            scaleType = ImageView.ScaleType.FIT_CENTER
            isClickable = false
            isFocusable = false
        }
        column.addView(glyph, LayoutParams(dp(style.density.iconDp), dp(style.density.iconDp)))
        if (style.showLabels) {
            column.addView(
                buildCaption(cell.key, if (lit) litInk else subLabelColor(), bold = lit),
                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(CAPTION_GAP_DP)
                }
            )
        }
        tile.addView(
            column,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
        )

        if (lit && style.showActiveDot) {
            tile.addView(
                activeDotView(litInk),
                FrameLayout.LayoutParams(dp(DOT_DP), dp(DOT_DP), Gravity.TOP or Gravity.END).apply {
                    topMargin = dp(2)
                    rightMargin = dp(2)
                }
            )
        }
        return tile
    }

    private fun createCircleTile(cell: MoreToolsPanel.Cell): View {
        val isSwitch = MoreToolsPanel.isSwitch(cell.key)
        val lit = isSwitch && cell.checked
        val accent = activeAccentColor()
        val litInk = MoreToolsPanelStyle.contrastOn(accent)
        val badgePx = dp(style.density.circleBadgeDp)

        val tile = FrameLayout(context).apply {
            background = borderlessRippleBackground()
            isClickable = true
            isFocusable = true
            contentDescription = accessibilityText(cell, isSwitch)
            setOnClickListener { onToolTap?.invoke(cell.key) }
        }

        val column = LinearLayout(context).apply {
            orientation = VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            isClickable = false
            isFocusable = false
        }

        val badge = FrameLayout(context).apply {
            isClickable = false
            isFocusable = false
            background = badgeDrawable(lit = lit, accent = accent, radiusPx = badgePx / 2f)
            val iconPx = dp(style.density.iconDp)
            addView(
                ImageView(context).apply {
                    setImageResource(iconRes(cell.key))
                    imageTintList = ColorStateList.valueOf(if (lit) litInk else labelColor())
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    isClickable = false
                    isFocusable = false
                },
                FrameLayout.LayoutParams(iconPx, iconPx, Gravity.CENTER)
            )
            if (lit && style.showActiveDot) {
                addView(
                    activeDotView(litInk),
                    FrameLayout.LayoutParams(dp(DOT_DP), dp(DOT_DP), Gravity.TOP or Gravity.END).apply {
                        topMargin = dp(6)
                        rightMargin = dp(6)
                    }
                )
            }
        }

        column.addView(badge, LayoutParams(badgePx, badgePx))
        if (style.showLabels) {
            column.addView(
                buildCaption(cell.key, if (lit) accent else subLabelColor(), bold = lit),
                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(4)
                }
            )
        }
        tile.addView(
            column,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
        )
        return tile
    }

    private fun createPillTile(cell: MoreToolsPanel.Cell): View {
        val isSwitch = MoreToolsPanel.isSwitch(cell.key)
        val lit = isSwitch && cell.checked
        val accent = activeAccentColor()
        val litInk = MoreToolsPanelStyle.contrastOn(accent)
        val radiusPx = dp(style.tileHeightDp()) / 2f

        val tile = FrameLayout(context).apply {
            background = roundedTileRipple(lit = lit, accent = accent, radiusPx = radiusPx)
            isClickable = true
            isFocusable = true
            contentDescription = accessibilityText(cell, isSwitch)
            setOnClickListener { onToolTap?.invoke(cell.key) }
            setPadding(dp(12), dp(6), dp(12), dp(6))
        }

        val row = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = false
            isFocusable = false
        }
        val iconPx = dp(style.density.iconDp - 2)
        row.addView(
            ImageView(context).apply {
                setImageResource(iconRes(cell.key))
                imageTintList = ColorStateList.valueOf(if (lit) litInk else labelColor())
                scaleType = ImageView.ScaleType.FIT_CENTER
                isClickable = false
                isFocusable = false
            },
            LayoutParams(iconPx, iconPx)
        )
        if (style.showLabels) {
            row.addView(
                TextView(context).apply {
                    text = context.getString(labelRes(cell.key))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, PILL_TEXT_SP)
                    setTextColor(if (lit) litInk else labelColor())
                    if (lit) typeface = Typeface.DEFAULT_BOLD
                    isSingleLine = true
                    ellipsize = TextUtils.TruncateAt.END
                    isClickable = false
                    isFocusable = false
                },
                LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply {
                    leftMargin = dp(10)
                }
            )
        } else {
            row.addView(View(context), LayoutParams(0, 1, 1f))
        }
        if (lit && style.showActiveDot) {
            row.addView(
                activeDotView(litInk),
                LayoutParams(dp(DOT_DP + 2), dp(DOT_DP + 2)).apply {
                    leftMargin = dp(6)
                }
            )
        }
        tile.addView(
            row,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER_VERTICAL
            )
        )
        return tile
    }

    private fun createMinimalTile(cell: MoreToolsPanel.Cell): View {
        val isSwitch = MoreToolsPanel.isSwitch(cell.key)
        val lit = isSwitch && cell.checked
        val accent = activeAccentColor()
        val radiusPx = tileRadiusPx()

        val tile = FrameLayout(context).apply {
            val mask = GradientDrawable().apply {
                setColor(0xFFFFFFFF.toInt())
                cornerRadius = radiusPx
            }
            background = RippleDrawable(ColorStateList.valueOf(rippleColor()), null, mask)
            isClickable = true
            isFocusable = true
            contentDescription = accessibilityText(cell, isSwitch)
            setOnClickListener { onToolTap?.invoke(cell.key) }
            setPadding(dp(4), dp(4), dp(4), dp(4))
        }

        val column = LinearLayout(context).apply {
            orientation = VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            isClickable = false
            isFocusable = false
        }
        column.addView(
            ImageView(context).apply {
                setImageResource(iconRes(cell.key))
                imageTintList = ColorStateList.valueOf(if (lit) accent else labelColor())
                scaleType = ImageView.ScaleType.FIT_CENTER
                isClickable = false
                isFocusable = false
            },
            LayoutParams(dp(style.density.iconDp), dp(style.density.iconDp))
        )
        if (style.showLabels) {
            column.addView(
                buildCaption(cell.key, if (lit) accent else subLabelColor(), bold = lit),
                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(CAPTION_GAP_DP)
                }
            )
        }
        if (lit && style.showActiveDot) {
            column.addView(
                View(context).apply {
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(accent)
                    }
                    isClickable = false
                    isFocusable = false
                },
                LayoutParams(dp(DOT_DP), dp(DOT_DP)).apply {
                    topMargin = dp(3)
                }
            )
        }
        tile.addView(
            column,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
        )
        return tile
    }

    private fun buildCaption(key: MoreToolsPanel.Key, color: Int, bold: Boolean): TextView =
        TextView(context).apply {
            text = context.getString(labelRes(key))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, captionTextSp())
            setTextColor(color)
            if (bold) typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            maxLines = 2
            setLineSpacing(0f, 0.92f)
            ellipsize = TextUtils.TruncateAt.END
            isClickable = false
            isFocusable = false
        }

    private fun activeDotView(color: Int): View = View(context).apply {
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(color)
        }
        isClickable = false
        isFocusable = false
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    private fun accessibilityText(cell: MoreToolsPanel.Cell, isSwitch: Boolean): String {
        val base = context.getString(labelRes(cell.key))
        if (!isSwitch) return base
        val stateWord = context.getString(
            if (cell.checked) R.string.keyboard_tools_state_on else R.string.keyboard_tools_state_off
        )
        return "$base — $stateWord"
    }

    private fun badgeDrawable(lit: Boolean, accent: Int, radiusPx: Float): GradientDrawable =
        GradientDrawable().apply {
            cornerRadius = radiusPx
            when {
                lit -> setColor(accent)
                style.surface == MoreToolsPanelStyle.Surface.FLAT -> setColor(0x00000000)
                style.surface == MoreToolsPanelStyle.Surface.OUTLINED -> {
                    setColor(idleCardFill())
                    setStroke(dp(1), outlineStrokeColor())
                }
                else -> setColor(idleCardFill())
            }
        }

    private fun roundedTileRipple(lit: Boolean, accent: Int, radiusPx: Float): Drawable {
        val content = badgeDrawable(lit = lit, accent = accent, radiusPx = radiusPx)
        val mask = GradientDrawable().apply {
            setColor(0xFFFFFFFF.toInt())
            cornerRadius = radiusPx
        }
        return RippleDrawable(ColorStateList.valueOf(rippleColor()), content, mask)
    }

    private fun tileRadiusPx(): Float = when (style.corner) {
        MoreToolsPanelStyle.CornerStyle.THEME ->
            theme?.keyBorderRadius?.takeIf { it > 0f } ?: dp(MoreToolsPanelStyle.CornerStyle.ROUNDED.dp).toFloat()
        else -> dp(style.corner.dp).toFloat()
    }

    private fun cellGapDp(): Int = when (style.effectiveColumns) {
        5 -> 6
        2 -> 10
        else -> CELL_GAP_DP
    }

    private fun captionTextSp(): Float = when (style.effectiveColumns) {
        5 -> 10f
        else -> CAPTION_TEXT_SP
    }

    // ---------------------------------------------------------------------------------------
    // Theme colours, each with a fallback that stays legible if a theme leaves one unset (0).
    // ---------------------------------------------------------------------------------------

    private fun themeColor(pick: Theme.() -> Int, fallback: Int): Int {
        val t = this.theme ?: return fallback
        val value = pick(t)
        return if (value != 0) value else fallback
    }

    private fun fieldColor(): Int = themeColor({ colorKeyboardBackground }, 0xCC141619.toInt())

    private fun labelColor(): Int = themeColor({ labelColor }, 0xFFFFFFFF.toInt())

    private fun subLabelColor(): Int = themeColor({ subLabelColor }, 0x99FFFFFF.toInt())

    private fun activeAccentColor(): Int {
        val themeEnter = themeColor({ colorKeyEnter }, 0)
        val themeActivated = themeColor({ colorKeyActivated }, 0)
        return style.resolveAccentColor(themeEnter = themeEnter, themeActivated = themeActivated)
    }

    private fun idleCardFill(): Int {
        val key = themeColor({ colorKey }, 0x26FFFFFF)
        // Soften opaque keys slightly when outlined so hairline borders stand out crisply.
        return if (style.surface == MoreToolsPanelStyle.Surface.OUTLINED && (key ushr 24) == 0xFF) {
            MoreToolsPanelStyle.withAlpha(key, 0xCC)
        } else {
            key
        }
    }

    private fun outlineStrokeColor(): Int = MoreToolsPanelStyle.withAlpha(labelColor(), 0x22)

    private fun dividerColor(): Int = MoreToolsPanelStyle.withAlpha(labelColor(), 0x1A)

    private fun rippleColor(): Int = MoreToolsPanelStyle.withAlpha(labelColor(), 0x26)

    private fun borderlessRippleBackground(): Drawable? {
        val outValue = TypedValue()
        return if (context.theme.resolveAttribute(android.R.attr.selectableItemBackground, outValue, true)) {
            ContextCompat.getDrawable(context, outValue.resourceId)
        } else {
            null
        }
    }

    private fun dp(value: Int): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP,
        value.toFloat(),
        resources.displayMetrics
    ).toInt()

    /** Localised tool name. Reuses the command registry's own strings wherever one exists. */
    private fun labelRes(key: MoreToolsPanel.Key): Int = when (key) {
        MoreToolsPanel.Key.INCOGNITO -> R.string.cmd_incognito_toggle
        MoreToolsPanel.Key.FLOATING -> R.string.cmd_floating_toggle
        MoreToolsPanel.Key.SPLIT -> R.string.cmd_split_toggle
        MoreToolsPanel.Key.ONE_HANDED -> R.string.cmd_one_handed_toggle
        MoreToolsPanel.Key.SOUND -> R.string.settings_key_sound_title
        MoreToolsPanel.Key.EMOJI -> R.string.cmd_switch_emoji
        MoreToolsPanel.Key.CLIPBOARD -> R.string.cmd_switch_clipboard
        MoreToolsPanel.Key.THEME -> R.string.activities_theme_title
        MoreToolsPanel.Key.SETTINGS -> R.string.cmd_config
        MoreToolsPanel.Key.FONTS -> R.string.tool_fonts
        MoreToolsPanel.Key.TEXT_EDIT -> R.string.tool_text_edit
    }

    /** Material Symbols glyph per tool, added alongside the existing `ic_tool_*` set. */
    private fun iconRes(key: MoreToolsPanel.Key): Int = when (key) {
        MoreToolsPanel.Key.INCOGNITO -> R.drawable.ic_tool_incognito
        MoreToolsPanel.Key.FLOATING -> R.drawable.ic_tool_floating
        MoreToolsPanel.Key.SPLIT -> R.drawable.ic_tool_split
        MoreToolsPanel.Key.ONE_HANDED -> R.drawable.ic_tool_one_handed
        MoreToolsPanel.Key.SOUND -> R.drawable.ic_tool_sound
        MoreToolsPanel.Key.EMOJI -> R.drawable.ic_tool_emoji
        MoreToolsPanel.Key.CLIPBOARD -> R.drawable.ic_tool_clipboard
        MoreToolsPanel.Key.THEME -> R.drawable.ic_tool_theme
        MoreToolsPanel.Key.SETTINGS -> R.drawable.ic_tool_settings
        MoreToolsPanel.Key.FONTS -> R.drawable.ic_tool_fonts
        MoreToolsPanel.Key.TEXT_EDIT -> R.drawable.ic_tool_text_edit
    }

    companion object {
        private const val HEADER_HEIGHT_DP = 44
        private const val HEADER_PADDING_H_DP = 8
        private const val TITLE_PADDING_START_DP = 8
        private const val HEADER_ICON_DP = 22
        private const val HEADER_CUSTOMIZE_ICON_DP = 20

        private const val TITLE_TEXT_SP = 15f
        private const val CAPTION_TEXT_SP = 11f
        private const val PILL_TEXT_SP = 12f
        private const val SECTION_LABEL_SP = 10f

        private const val GRID_SIDE_DP = 10
        private const val GRID_TOP_DP = 2
        private const val GRID_BOTTOM_DP = 10
        private const val SECTION_GAP_DP = 8
        private const val CELL_GAP_DP = 8
        private const val TILE_PADDING_DP = 6
        private const val TILE_PADDING_V_DP = 5
        private const val CAPTION_GAP_DP = 4
        private const val DOT_DP = 6

        private const val TOUCH_MIN_DP = 48
    }
}
