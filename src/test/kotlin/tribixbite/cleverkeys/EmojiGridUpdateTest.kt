package tribixbite.cleverkeys

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.io.File

/**
 * Guards [EmojiGridUpdate] and the single-adapter funnel that uses it.
 *
 * The defect: `EmojiGridView` built a **new** `EmojiViewAdapter` on every update, and
 * `GridView.setAdapter` puts the grid back at its first row. That is correct for a chip tap or a
 * search keystroke (the result set is entirely different), but wrong for the EmojiCompat re-filter:
 * when the downloadable emoji font settles — asynchronously, seconds after the pane opened, from an
 * `InitCallback` the grid itself posts — the grid re-applied the *same* group and threw the user
 * back to the top of a list they had scrolled themselves, with no input of their own in between.
 *
 * The rule is pure and tested here; the wiring (one adapter, the funnel, and which update each entry
 * point passes) is pinned as a source drift check.
 *
 * Runs with the project root as CWD (same convention as `TestRunnerListDriftTest`).
 */
class EmojiGridUpdateTest {

    // ── the rule ─────────────────────────────────────────────────────────────

    @Test
    fun aDifferentViewStartsFromTheTop() {
        assertThat(EmojiGridUpdate.GROUP.resetScroll).isTrue()
        assertThat(EmojiGridUpdate.SEARCH.resetScroll).isTrue()
    }

    @Test
    fun aSettledFilterKeepsThePosition() {
        // The user is looking at this view and scrolled it; the font settling is not their input.
        assertThat(EmojiGridUpdate.FILTER_SETTLED.resetScroll).isFalse()
    }

    // ── the wiring ───────────────────────────────────────────────────────────

    private val grid: String by lazy {
        val file = File("src/main/kotlin/tribixbite/cleverkeys/emoji/EmojiGridView.kt")
        check(file.exists()) {
            "EmojiGridView.kt not found at ${file.absolutePath} — drift test must run with project root as CWD."
        }
        file.readText()
    }

    /**
     * Keeps executable code only: drops `//` line comments, and blank lines that are part of a
     * KDoc/block comment (a `*` continuation or a block-comment opener), so a documented call
     * cannot satisfy a code assertion — `populate`'s own KDoc quotes the
     * `adapter = EmojiViewAdapter(…)` line.
     */
    private fun code(text: String): String =
        text.lines().joinToString("\n") { line ->
            val t = line.trim()
            when {
                t.startsWith("*") || t.startsWith("/*") -> ""
                else -> {
                    val idx = line.indexOf("//")
                    if (idx >= 0 && !line.substring(0, idx).contains("\"://")) line.substring(0, idx) else line
                }
            }
        }

    /** Body of the member whose declaration line contains [needle], bounded at its indentation. */
    private fun bodyOf(text: String, needle: String): String {
        val lines = text.lines()
        val start = lines.indexOfFirst { it.contains(needle) }
        assertThat(start).isAtLeast(0)
        val line = lines[start]
        val terminator = " ".repeat(line.length - line.trimStart().length) + "}"
        return lines.drop(start).takeWhile { it != terminator }.joinToString("\n")
    }

    @Test
    fun theAdapterIsCreatedOnceAndUpdatedInPlace() {
        val source = code(grid)

        // Exactly one construction site: every update goes through `populate`, which creates it the
        // first time and swaps the list afterwards. A second site is how the reset came back.
        val constructions = source.lines().count { it.contains("adapter = EmojiViewAdapter(") }
        assertThat(constructions).isEqualTo(1)

        val populate = bodyOf(source, "private fun populate(")
        assertThat(populate).contains("existing.update(emojiArray)")
        assertThat(populate).contains("EmojiViewAdapter(context, emojiArray, currentCellMetrics)")
        // The scroll reset is the update's decision, not an accident of adapter replacement.
        assertThat(populate).contains("if (update.resetScroll) setSelection(0)")

        // The adapter keeps its instance and swaps its list.
        val update = bodyOf(source, "fun update(list: List<Emoji>?)")
        assertThat(update).contains("emojiArray = list")
        assertThat(update).contains("notifyDataSetChanged()")
    }

    @Test
    fun eachEntryPointDeclaresItsIntent() {
        val source = code(grid)

        assertThat(bodyOf(source, "fun setEmojiGroup(group: Int)"))
            .contains("applyGroup(group, EmojiGridUpdate.GROUP)")
        assertThat(bodyOf(source, "fun searchEmojis(query: String): Int"))
            .contains("applySearch(query, EmojiGridUpdate.SEARCH)")

        // The one that must not jump: EmojiCompat settling re-applies the SAME view.
        val refilter = bodyOf(source, "private fun refilter()")
        assertThat(refilter).contains("EmojiGridUpdate.FILTER_SETTLED")
        assertThat(refilter).doesNotContain("searchEmojis(")
        assertThat(refilter).doesNotContain("setEmojiGroup(")
    }
}
