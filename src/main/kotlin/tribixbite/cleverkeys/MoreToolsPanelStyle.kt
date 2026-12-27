package tribixbite.cleverkeys

/**
 * Pure visual style model for the keyboard Tools panel ([MoreToolsPanelView]) and the
 * interactive Tools UI Style Designer ([tribixbite.cleverkeys.ui.settings.ToolsStyleDialog]).
 *
 * Zero Android dependencies so every layout rule, preset, serialization round-trip and contrast
 * calculation is pinned by plain JVM unit tests (`MoreToolsPanelStyleTest`).
 *
 * Stored as a single compact key-value string under [PREF_KEY] in DirectBootAwarePreferences so
 * changes made in Settings apply immediately on the next panel open with zero migration burden.
 */
data class MoreToolsPanelStyle(
    val shape: Shape = Shape.CARDS,
    val columns: Int = DEFAULT_COLUMNS,
    val accent: Accent = Accent.BLUE,
    val surface: Surface = Surface.OUTLINED,
    val corner: CornerStyle = CornerStyle.ROUNDED,
    val density: Density = Density.STANDARD,
    val showLabels: Boolean = true,
    val showActiveDot: Boolean = true,
    val groupSections: Boolean = true,
) {
    /** Tile geometry. */
    enum class Shape {
        /** Rounded rectangular cards with icon and caption inside. */
        CARDS,
        /** Gboard-style circular icon badges with caption centered below. */
        CIRCLES,
        /** Horizontal capsule rows: icon on start, caption middle, status dot end. */
        PILLS,
        /** Clean borderless icons (optional caption), tinted with accent when active. */
        MINIMAL,
    }

    /** Idle tile background treatment. */
    enum class Surface {
        /** Solid tinted card fill. */
        FILLED,
        /** Soft card fill with a crisp hairline border. */
        OUTLINED,
        /** Transparent background at rest (press ripple still visible). */
        FLAT,
    }

    /** Corner curvature for card/pill tiles (circles are always fully round). */
    enum class CornerStyle(val dp: Int) {
        THEME(0),
        SHARP(6),
        ROUNDED(14),
        SOFT(22),
    }

    /** Vertical sizing budget for each tile. */
    enum class Density(val cardHeightDp: Int, val circleBadgeDp: Int, val pillHeightDp: Int, val iconDp: Int) {
        COMPACT(54, 42, 46, 20),
        STANDARD(64, 48, 52, 24),
        SPACIOUS(74, 54, 58, 26),
    }

    /** Active/selected toggle color. `THEME` defers to the active keyboard theme's enter/activated fill. */
    enum class Accent(val argb: Int) {
        BLUE(0xFF1A73E8.toInt()),
        THEME(0),
        TEAL(0xFF00897B.toInt()),
        PURPLE(0xFF7C4DFF.toInt()),
        CORAL(0xFFE53935.toInt()),
        AMBER(0xFFF59E0B.toInt()),
    }

    /** Ready-made one-tap visual presets shown at the top of the designer. */
    enum class Preset(val style: MoreToolsPanelStyle) {
        CARDS(
            MoreToolsPanelStyle(
                shape = Shape.CARDS,
                columns = 4,
                accent = Accent.BLUE,
                surface = Surface.OUTLINED,
                corner = CornerStyle.ROUNDED,
                density = Density.STANDARD,
                showLabels = true,
                showActiveDot = true,
                groupSections = true,
            )
        ),
        GBOARD(
            MoreToolsPanelStyle(
                shape = Shape.CIRCLES,
                columns = 4,
                accent = Accent.BLUE,
                surface = Surface.FILLED,
                corner = CornerStyle.SOFT,
                density = Density.STANDARD,
                showLabels = true,
                showActiveDot = true,
                groupSections = true,
            )
        ),
        LIST(
            MoreToolsPanelStyle(
                shape = Shape.PILLS,
                columns = 2,
                accent = Accent.BLUE,
                surface = Surface.FILLED,
                corner = CornerStyle.SOFT,
                density = Density.STANDARD,
                showLabels = true,
                showActiveDot = true,
                groupSections = true,
            )
        ),
        MINIMAL(
            MoreToolsPanelStyle(
                shape = Shape.MINIMAL,
                columns = 4,
                accent = Accent.TEAL,
                surface = Surface.FLAT,
                corner = CornerStyle.ROUNDED,
                density = Density.STANDARD,
                showLabels = false,
                showActiveDot = true,
                groupSections = false,
            )
        ),
        COMPACT(
            MoreToolsPanelStyle(
                shape = Shape.CARDS,
                columns = 5,
                accent = Accent.PURPLE,
                surface = Surface.FILLED,
                corner = CornerStyle.SHARP,
                density = Density.COMPACT,
                showLabels = true,
                showActiveDot = false,
                groupSections = false,
            )
        ),
    }

    /** Logical group header shown when [groupSections] is enabled. */
    enum class SectionKind { TOGGLES, SHORTCUTS }

    /** One rendered section containing rows padded to [columns] with `null` blanks. */
    data class Section(val kind: SectionKind?, val rows: List<List<MoreToolsPanel.Cell?>>)

    /** Columns clamped to a usable range. */
    val effectiveColumns: Int
        get() = columns.coerceIn(MIN_COLUMNS, MAX_COLUMNS)

    /** Total rendered tile height in dp for this shape & density. */
    fun tileHeightDp(): Int = when (shape) {
        Shape.CARDS -> if (showLabels) density.cardHeightDp else density.cardHeightDp - 14
        Shape.CIRCLES -> density.circleBadgeDp + if (showLabels) 30 else 10
        Shape.PILLS -> density.pillHeightDp
        Shape.MINIMAL -> if (showLabels) density.cardHeightDp - 2 else density.circleBadgeDp + 4
    }

    /** Matching preset when all fields agree, or `null` for a custom combination. */
    fun matchingPreset(): Preset? = Preset.values().firstOrNull { it.style == this }

    /** Split [state] into padded grid rows, optionally grouped into Toggles and Shortcuts. */
    fun buildSections(state: MoreToolsPanel.State): List<Section> {
        val cols = effectiveColumns
        return if (groupSections) {
            val toggleCells = MoreToolsPanel.SWITCHES.map { MoreToolsPanel.Cell(it, state.checked(it)) }
            val launcherCells = MoreToolsPanel.LAUNCHERS.map { MoreToolsPanel.Cell(it, false) }
            listOf(
                Section(SectionKind.TOGGLES, padRows(toggleCells, cols)),
                Section(SectionKind.SHORTCUTS, padRows(launcherCells, cols)),
            )
        } else {
            listOf(Section(null, padRows(MoreToolsPanel.cells(state), cols)))
        }
    }

    /**
     * Resolve the active fill colour for a lit switch (or selected TextEdit toggle).
     * When [accent] is [Accent.THEME], prefers `themeEnter` (if distinct from idle/special) then
     * `themeActivated`, then Gboard blue.
     */
    fun resolveAccentColor(themeEnter: Int, themeActivated: Int): Int {
        if (accent != Accent.THEME) return accent.argb
        return when {
            themeEnter != 0 -> themeEnter
            themeActivated != 0 -> themeActivated
            else -> Accent.BLUE.argb
        }
    }

    /** Compact, forward-compatible serialization string stored in SharedPreferences. */
    fun serialize(): String = buildString {
        append("shape=").append(shape.name)
        append(";cols=").append(effectiveColumns)
        append(";accent=").append(accent.name)
        append(";surface=").append(surface.name)
        append(";corner=").append(corner.name)
        append(";density=").append(density.name)
        append(";labels=").append(if (showLabels) "1" else "0")
        append(";dot=").append(if (showActiveDot) "1" else "0")
        append(";group=").append(if (groupSections) "1" else "0")
    }

    companion object {
        const val PREF_KEY = "tools_panel_style"
        const val MIN_COLUMNS = 2
        const val MAX_COLUMNS = 5
        const val DEFAULT_COLUMNS = 4

        val DEFAULT: MoreToolsPanelStyle = Preset.CARDS.style

        /** Parse a serialized style string; missing/unknown entries gracefully fall back to [DEFAULT]. */
        fun parse(raw: String?): MoreToolsPanelStyle {
            if (raw.isNullOrBlank()) return DEFAULT
            val map = HashMap<String, String>()
            for (part in raw.split(';')) {
                val eq = part.indexOf('=')
                if (eq > 0 && eq < part.lastIndex) {
                    map[part.substring(0, eq).trim()] = part.substring(eq + 1).trim()
                }
            }
            val shape = enumOrNull<Shape>(map["shape"]) ?: DEFAULT.shape
            val cols = map["cols"]?.toIntOrNull()?.coerceIn(MIN_COLUMNS, MAX_COLUMNS) ?: DEFAULT.columns
            val accent = enumOrNull<Accent>(map["accent"]) ?: DEFAULT.accent
            val surface = enumOrNull<Surface>(map["surface"]) ?: DEFAULT.surface
            val corner = enumOrNull<CornerStyle>(map["corner"]) ?: DEFAULT.corner
            val density = enumOrNull<Density>(map["density"]) ?: DEFAULT.density
            val labels = parseBool(map["labels"], DEFAULT.showLabels)
            val dot = parseBool(map["dot"], DEFAULT.showActiveDot)
            val group = parseBool(map["group"], DEFAULT.groupSections)
            return MoreToolsPanelStyle(
                shape = shape,
                columns = cols,
                accent = accent,
                surface = surface,
                corner = corner,
                density = density,
                showLabels = labels,
                showActiveDot = dot,
                groupSections = group,
            )
        }

        /** Pad a flat list of cells into rows of exactly [columns] width using `null` blanks. */
        fun padRows(cells: List<MoreToolsPanel.Cell>, columns: Int): List<List<MoreToolsPanel.Cell?>> {
            val width = columns.coerceIn(MIN_COLUMNS, MAX_COLUMNS)
            if (cells.isEmpty()) return emptyList()
            val rows = ArrayList<List<MoreToolsPanel.Cell?>>((cells.size + width - 1) / width)
            var index = 0
            while (index < cells.size) {
                val row = ArrayList<MoreToolsPanel.Cell?>(width)
                for (c in 0 until width) {
                    row.add(cells.getOrNull(index + c))
                }
                rows.add(row)
                index += width
            }
            return rows
        }

        /**
         * High-contrast ink colour (dark slate or white) for text/icons rendered on top of
         * [backgroundArgb]. Handles light accents like Amber and bright theme fills cleanly.
         */
        fun contrastOn(backgroundArgb: Int): Int {
            val r = ((backgroundArgb ushr 16) and 0xFF) / 255.0
            val g = ((backgroundArgb ushr 8) and 0xFF) / 255.0
            val b = (backgroundArgb and 0xFF) / 255.0
            val luminance = 0.2126 * r + 0.7152 * g + 0.0722 * b
            return if (luminance > 0.62) 0xFF111827.toInt() else 0xFFFFFFFF.toInt()
        }

        /** Adjust the alpha byte of [argb] while keeping RGB unchanged. */
        fun withAlpha(argb: Int, alpha: Int): Int =
            ((alpha.coerceIn(0, 255)) shl 24) or (argb and 0x00FFFFFF)

        private fun parseBool(value: String?, fallback: Boolean): Boolean = when (value) {
            "1", "true" -> true
            "0", "false" -> false
            else -> fallback
        }

        private inline fun <reified T : Enum<T>> enumOrNull(name: String?): T? =
            if (name == null) null else enumValues<T>().firstOrNull { it.name == name }
    }
}
