package tribixbite.cleverkeys

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.io.File

/**
 * Pins the long-press tooltip's lifetime (2026-12-17 audit).
 *
 * The bubble names the emoji under the finger, and it was only ever taken down by its own 2 s timer
 * or by a scroll. So every *other* way the grid's contents can change left it up over a cell that no
 * longer holds that emoji: long-press 😀 ("grinning"), tap a category chip or type in the search box,
 * and for the rest of the 2 s the bubble reads "grinning" above whatever emoji the rebound cell now
 * shows.
 *
 * The manager was also `by lazy` while [EmojiGridView.onDetachedFromWindow] dismissed it — so the
 * first detach of every pane built the PopupWindow, its container and two TextViews, purely to
 * dismiss a bubble that had never existed. It is now created on the first long-press instead.
 *
 * A live grid cannot be driven from a JVM test, so the wiring is pinned by source scan (the same
 * convention as [EmojiPaneReleaseDriftTest]).
 */
class EmojiTooltipLifecycleDriftTest {

    private val source = code(readSource("emoji/EmojiGridView.kt"))

    @Test
    fun aContentSwapTakesTheBubbleDownFirst() {
        val populate = source.substringAfter("private fun populate(").substringBefore("\n    }")

        assertThat(populate).contains("dismissTooltip()")
        // Before the list is swapped, i.e. before any cell is rebound under the bubble.
        assertThat(populate.indexOf("dismissTooltip()"))
            .isLessThan(populate.indexOf("emojiArray = list"))
    }

    @Test
    fun theManagerIsBuiltOnFirstLongPressAndNotBefore() {
        // Not `by lazy`: the detach path must be able to dismiss nothing without allocating.
        assertThat(source).doesNotContain("by lazy { EmojiTooltipManager")
        assertThat(source).contains("private var tooltipManager: EmojiTooltipManager? = null")
        // Exactly one construction, in the long-press handler.
        assertThat(Regex("EmojiTooltipManager\\(").findAll(source).count()).isEqualTo(1)

        val longPress = source.substringAfter("override fun onItemLongClick(").substringBefore("\n    }")
        assertThat(longPress).contains("EmojiTooltipManager(context)")
        assertThat(longPress).contains("tooltip.show(view, emojiStr, name)")
    }

    @Test
    fun everyDismissalGoesThroughOneFunnel() {
        val dismiss = source.substringAfter("private fun dismissTooltip()").substringBefore("\n    }")
        assertThat(dismiss).contains("tooltipDismissHandler.removeCallbacksAndMessages(null)")
        assertThat(dismiss).contains("tooltipManager?.dismiss()")
        // The handler and the popup are touched here and nowhere else on the way down.
        assertThat(Regex("tooltipManager\\?\\.dismiss\\(\\)").findAll(source).count()).isEqualTo(1)
        assertThat(Regex("tooltipManager\\.dismiss\\(\\)").findAll(source).count()).isEqualTo(0)

        // Definition + the three places a bubble can be left behind: a content swap, a scroll, a
        // detach.
        assertThat(Regex("dismissTooltip\\(\\)").findAll(source).count()).isEqualTo(4)
        assertThat(source.substringAfter("override fun onDetachedFromWindow()").substringBefore("\n    }"))
            .contains("dismissTooltip()")
        assertThat(source.substringAfter("private fun setupScrollListener()").substringBefore("\n    }"))
            .contains("dismissTooltip()")
    }

    @Test
    fun theAutoDismissHoldsTheManagerNotTheView() {
        // The queued message must not be a reference to the grid (and through it the adapter and the
        // whole emoji list); it captures the manager, and the delay is named.
        assertThat(source).contains("postDelayed({ tooltip.dismiss() }, TOOLTIP_AUTO_DISMISS_MS)")
        assertThat(source).contains("private const val TOOLTIP_AUTO_DISMISS_MS = 2000L")
    }

    // ── helpers ──────────────────────────────────────────────────────────────

    private fun readSource(relative: String): String {
        val file = File("src/main/kotlin/tribixbite/cleverkeys", relative)
        check(file.isFile) {
            "${file.path} not found — drift test must run with the project root as CWD."
        }
        return file.readText()
    }

    /** Drops comment-only lines, so a documented call cannot satisfy a code assertion. */
    private fun code(text: String): String =
        text.lines()
            .filterNot { line ->
                val t = line.trim()
                t.startsWith("//") || t.startsWith("*") || t.startsWith("/*")
            }
            .joinToString("\n")
}
