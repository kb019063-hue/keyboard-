package tribixbite.cleverkeys

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.io.File

/**
 * Unit tests for [EmojiGridDensity] (Gboard-style 5–9 emojis per row slider).
 */
class EmojiGridDensityTest {

    @Test
    fun clampColumnsEnforcesFiveToNineRange() {
        assertThat(EmojiGridDensity.clampColumns(-5)).isEqualTo(5)
        assertThat(EmojiGridDensity.clampColumns(0)).isEqualTo(5)
        assertThat(EmojiGridDensity.clampColumns(4)).isEqualTo(5)
        assertThat(EmojiGridDensity.clampColumns(5)).isEqualTo(5)
        assertThat(EmojiGridDensity.clampColumns(8)).isEqualTo(8)
        assertThat(EmojiGridDensity.clampColumns(9)).isEqualTo(9)
        assertThat(EmojiGridDensity.clampColumns(12)).isEqualTo(9)
    }

    @Test
    fun defaultEightColumnsMatchesThemeTextSizeOnTypicalPhone() {
        val density = 2.75f
        val gridWidthPx = (392f * density).toInt()
        val spacingPx = (2f * density).toInt()
        val defaultTextSizePx = 28f * density

        val metrics = EmojiGridDensity.cellMetrics(
            gridWidthPx = gridWidthPx,
            horizontalSpacingPx = spacingPx,
            density = density,
            defaultTextSizePx = defaultTextSizePx,
            columns = EmojiGridDensity.DEFAULT_COLUMNS
        )

        assertThat(metrics.columns).isEqualTo(8)
        assertThat(metrics.textSizePx).isWithin(0.01f).of(defaultTextSizePx)
        assertThat(metrics.emoticonScale).isWithin(0.01f).of(1f)
    }

    @Test
    fun fewerColumnsProduceLargerEmojiAndEmoticonScale() {
        val density = 2.75f
        val gridWidthPx = (392f * density).toInt()
        val spacingPx = (2f * density).toInt()
        val defaultTextSizePx = 28f * density

        val sizes = (EmojiGridDensity.MIN_COLUMNS..EmojiGridDensity.MAX_COLUMNS).map { cols ->
            EmojiGridDensity.cellMetrics(gridWidthPx, spacingPx, density, defaultTextSizePx, cols)
        }

        for (i in 0 until sizes.lastIndex) {
            assertThat(sizes[i].textSizePx).isGreaterThan(sizes[i + 1].textSizePx)
            assertThat(sizes[i].minHeightPx).isAtLeast(sizes[i + 1].minHeightPx)
            assertThat(sizes[i].emoticonScale).isAtLeast(sizes[i + 1].emoticonScale)
        }
    }

    @Test
    fun narrowGridCapsGlyphSizeToPreventHorizontalClipping() {
        val density = 2.0f
        val narrowWidthPx = (300f * density).toInt()
        val spacingPx = (4f * density).toInt()
        val defaultTextSizePx = 28f * density

        val metrics = EmojiGridDensity.cellMetrics(
            gridWidthPx = narrowWidthPx,
            horizontalSpacingPx = spacingPx,
            density = density,
            defaultTextSizePx = defaultTextSizePx,
            columns = 9
        )

        val cellWidth = (narrowWidthPx - spacingPx * 8) / 9f
        assertThat(metrics.textSizePx).isAtMost(cellWidth * 0.62f + 0.01f)
        assertThat(metrics.textSizePx).isAtLeast(defaultTextSizePx * 0.65f - 0.01f)
    }

    @Test
    fun zeroWidthFallsBackCleanlyWithoutThrowing() {
        val density = 3.0f
        val defaultTextSizePx = 28f * density

        val metrics = EmojiGridDensity.cellMetrics(
            gridWidthPx = 0,
            horizontalSpacingPx = -10,
            density = 0f,
            defaultTextSizePx = 0f,
            columns = 6
        )

        assertThat(metrics.columns).isEqualTo(6)
        assertThat(metrics.textSizePx).isGreaterThan(0f)
        assertThat(metrics.minHeightPx).isGreaterThan(0)
        assertThat(metrics.verticalPaddingPx).isGreaterThan(0)
        assertThat(metrics.horizontalPaddingPx).isGreaterThan(0)
    }

    @Test
    fun gridDensityIsWiredThroughGridViewAndKeyboardReceiver() {
        val gridSource = File("src/main/kotlin/tribixbite/cleverkeys/emoji/EmojiGridView.kt").readText()
        val receiverSource = File("src/main/kotlin/tribixbite/cleverkeys/KeyboardReceiver.kt").readText()

        assertThat(gridSource).contains("fun applyGridDensity(columns: Int)")
        assertThat(gridSource).contains("override fun onSizeChanged(")
        assertThat(gridSource).contains("view.applyMetrics(cellMetrics)")
        assertThat(receiverSource).contains("grid.applyGridDensity(Config.globalConfig().emoji_grid_columns)")
    }
}
