package tribixbite.cleverkeys

/**
 * Pure Kotlin sizing policy for the emoji picker's configurable row density (5–9 emojis per row,
 * matching Gboard's emoji size / row-density control).
 *
 * No `android.*` dependencies so every clamping and scaling rule is JVM-tested.
 */
object EmojiGridDensity {
    const val PREF_KEY = "emoji_grid_columns"

    /** Fewest emojis per row (largest glyphs). */
    const val MIN_COLUMNS = 5

    /** Most emojis per row (densest grid). */
    const val MAX_COLUMNS = 9

    /**
     * Default row density. Eight columns matches the historic `45sp` cell width on typical
     * 360–411dp phones, so existing users keep the same layout until they move the slider.
     */
    const val DEFAULT_COLUMNS = 8

    val RANGE: IntRange = MIN_COLUMNS..MAX_COLUMNS

    /**
     * Resolved pixel dimensions for each emoji cell at a given grid width and column count.
     */
    data class CellMetrics(
        val columns: Int,
        val textSizePx: Float,
        val minHeightPx: Int,
        val verticalPaddingPx: Int,
        val horizontalPaddingPx: Int,
        val emoticonScale: Float
    )

    fun clampColumns(raw: Int): Int = raw.coerceIn(MIN_COLUMNS, MAX_COLUMNS)

    /**
     * Compute consistent cell metrics for [columns] across [gridWidthPx].
     *
     * At [DEFAULT_COLUMNS] (8), the returned [CellMetrics.textSizePx] matches [defaultTextSizePx]
     * unless a very narrow grid forces the glyph slightly smaller so it fits inside its column.
     * At fewer columns (5–7), emoji grow proportionally while remaining capped to both the cell
     * width and a sensible multiple of [defaultTextSizePx].
     */
    fun cellMetrics(
        gridWidthPx: Int,
        horizontalSpacingPx: Int,
        density: Float,
        defaultTextSizePx: Float,
        columns: Int
    ): CellMetrics {
        val clamped = clampColumns(columns)
        val safeDensity = if (density.isFinite() && density > 0f) density else 1f
        val safeDefaultText = if (defaultTextSizePx.isFinite() && defaultTextSizePx > 0f) {
            defaultTextSizePx
        } else {
            28f * safeDensity
        }
        val safeSpacing = horizontalSpacingPx.coerceAtLeast(0)

        val ratio = DEFAULT_COLUMNS.toFloat() / clamped.toFloat()
        val targetTextSize = safeDefaultText * ratio

        val textSizePx = if (gridWidthPx > 0) {
            val totalSpacing = safeSpacing * (clamped - 1)
            val cellWidthPx = ((gridWidthPx - totalSpacing).coerceAtLeast(1)) / clamped.toFloat()
            val maxForCell = cellWidthPx * 0.62f
            minOf(targetTextSize, maxForCell)
                .coerceIn(safeDefaultText * 0.65f, safeDefaultText * 1.55f)
        } else {
            targetTextSize.coerceIn(safeDefaultText * 0.72f, safeDefaultText * 1.45f)
        }

        val minHeightPx = maxOf((textSizePx * 1.35f).toInt(), (32f * safeDensity).toInt())
        val padScale = ratio.coerceIn(0.75f, 1.25f)
        val verticalPaddingPx = (4f * safeDensity * padScale).toInt().coerceAtLeast(1)
        val horizontalPaddingPx = (2f * safeDensity * padScale).toInt().coerceAtLeast(1)
        val emoticonScale = ratio.coerceIn(0.85f, 1.35f)

        return CellMetrics(
            columns = clamped,
            textSizePx = textSizePx,
            minHeightPx = minHeightPx,
            verticalPaddingPx = verticalPaddingPx,
            horizontalPaddingPx = horizontalPaddingPx,
            emoticonScale = emoticonScale
        )
    }
}
