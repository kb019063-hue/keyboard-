package tribixbite.cleverkeys

/**
 * Which band of the Theme Manager's built-in list a theme belongs in (2026-11-28).
 *
 * The list was 26 cards in one flat scroll, ordered by nothing in particular, with the two
 * Gboard halves separated from each other by 20 entries and "Material You" at the very bottom.
 * The owner went looking for "the Gboard dark one" and found one ambiguous card instead. Short
 * bands with a heading give the eye a place to land: the three Gboard looks first (they are the
 * default family), then the system-derived ones, then everything else split dark/light.
 *
 * The split is **computed from the swatch colours the picker already carries** — not hand-listed —
 * so adding a theme to `ThemeSettingsActivity.BUILTIN_THEMES` cannot leave it in no band or in the
 * wrong one. The tile colour decides it, not the field: a light theme on a coloured field (jungle's
 * teal) is a light theme, and judging by the field colour alone would file it under dark.
 *
 * Pure Kotlin: the picker calls it, the tests are JVM ones.
 */
enum class BuiltinThemeGroup {
    /** `gboard`, `gboarddark`, `gboardlight` — the default family, halves adjacent. */
    GBOARD,

    /** `monet`, `monetlight`, `monetdark` — colours taken from the wallpaper (Android 12+). */
    SYSTEM,

    /** Light ink on dark tiles. */
    DARK,

    /** Dark ink on light tiles. */
    LIGHT,
}

object BuiltinThemeGroups {

    /** Render order. Gboard first because it is the default; system themes are not a colour. */
    val ORDER: List<BuiltinThemeGroup> = listOf(
        BuiltinThemeGroup.GBOARD,
        BuiltinThemeGroup.SYSTEM,
        BuiltinThemeGroup.DARK,
        BuiltinThemeGroup.LIGHT,
    )

    /**
     * The band for a theme, from its stored id and its swatch's TILE colour (`0xAARRGGBB`).
     *
     * The ids win over the colour where the family means something: the Gboard halves are one
     * family even though one is dark and one is light, and a Material You theme is dark or light
     * depending on the wallpaper, not on its swatch.
     */
    fun groupOf(id: String, keyColor: Long): BuiltinThemeGroup = when {
        id.startsWith("gboard") -> BuiltinThemeGroup.GBOARD
        id.startsWith("monet") -> BuiltinThemeGroup.SYSTEM
        isDarkSurface(keyColor) -> BuiltinThemeGroup.DARK
        else -> BuiltinThemeGroup.LIGHT
    }

    /** True when ink on [argb] has to be light: relative luminance below mid-grey. */
    fun isDarkSurface(argb: Long): Boolean = relativeLuminance(argb) < 0.5

    /**
     * WCAG relative luminance (sRGB linearised, then 0.2126/0.7152/0.0722). Alpha is ignored: the
     * swatches are opaque, and a translucent one has already been drawn over a known field.
     */
    fun relativeLuminance(argb: Long): Double {
        fun channel(shift: Int): Double {
            val raw = ((argb shr shift) and 0xFF).toDouble() / 255.0
            return if (raw <= 0.03928) raw / 12.92 else Math.pow((raw + 0.055) / 1.055, 2.4)
        }
        return 0.2126 * channel(16) + 0.7152 * channel(8) + 0.0722 * channel(0)
    }
}
