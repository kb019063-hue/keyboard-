package tribixbite.cleverkeys

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.io.File

/**
 * The emoji pane could show "No emoji found" over results it had just found (2026-12-17 audit).
 *
 * `EmojiSearchManager` decided the message once, from the count a keystroke got back:
 *
 * ```kotlin
 * val results = emojiGrid?.searchEmojis(query)
 * if (results == 0) showNoResults(query) else showGrid()
 * ```
 *
 * The grid filters what it shows through `isRenderable` (glyph support) and re-filters itself when
 * EmojiCompat's downloadable font settles (`refilter()`). While the font is loading,
 * `EmojiCompatGlyphs.supports()` answers false, so a query whose matches are newer than the system
 * font returns 0 and the message goes up; when the font lands the grid re-populates with those same
 * matches — and the message stays up, with the grid hidden behind it.
 *
 * [EmojiEmptyStatePolicy] is the rule applied to every *landing* instead (search, category tap, the
 * re-filter). These tests pin the rule and the wiring that feeds it.
 */
class EmojiEmptyStatePolicyTest {

    @Test
    fun aQueryWithNothingBehindItShowsTheMessage() {
        assertThat(EmojiEmptyStatePolicy.showsNoResults("zzzz", 0)).isTrue()
        assertThat(EmojiEmptyStatePolicy.showsNoResults("cat", 0)).isTrue()
    }

    @Test
    fun aLandingWithResultsNeverShowsIt() {
        assertThat(EmojiEmptyStatePolicy.showsNoResults("cat", 1)).isFalse()
        assertThat(EmojiEmptyStatePolicy.showsNoResults("cat", 250)).isFalse()
        // ...including the re-filter case this exists for: the same query, now drawable.
        assertThat(EmojiEmptyStatePolicy.showsNoResults("newer-emoji", 3)).isFalse()
    }

    @Test
    fun aCategoryLandingIsNeverReportedAsAMissingQuery() {
        // A category passes no query; the message names one, and an empty category is the
        // browse-entry problem EmojiBrowseEntryPolicy resolves instead.
        assertThat(EmojiEmptyStatePolicy.showsNoResults(null, 0)).isFalse()
        assertThat(EmojiEmptyStatePolicy.showsNoResults(null, 12)).isFalse()
    }

    @Test
    fun clearingTheSearchIsNotAQueryWithNoResults() {
        // The clear path restores browsing (recents/first group); on a fresh install that landing is
        // empty, and "No emoji found for \"\"" is not what the user did.
        assertThat(EmojiEmptyStatePolicy.showsNoResults("", 0)).isFalse()
        assertThat(EmojiEmptyStatePolicy.showsNoResults("   ", 0)).isFalse()
    }

    @Test
    fun theGridReportsEveryLandingFromOneFunnel() {
        val grid = code(readSource("emoji/EmojiGridView.kt"))

        val populate = grid.substringAfter("private fun populate(").substringBefore("\n    }")
        assertThat(populate).contains("onResultsChanged?.invoke(shownQuery, emojiArray.size)")
        // Exactly one report site: a landing cannot be announced twice or forgotten.
        assertThat(Regex("onResultsChanged\\?\\.invoke\\(").findAll(grid).count()).isEqualTo(1)

        // The EmojiCompat re-filter goes through the same funnels, so it reports too.
        val refilter = grid.substringAfter("private fun refilter()").substringBefore("\n    }")
        assertThat(refilter).contains("applySearch(")
        assertThat(refilter).contains("applyGroup(")
    }

    @Test
    fun theManagerDecidesFromTheLandingAndDropsTheCallbackOnClose() {
        val manager = code(readSource("emoji/EmojiSearchManager.kt"))

        assertThat(manager).contains("emojiGrid?.onResultsChanged = ::onGridResultsLanded")
        assertThat(manager).contains("EmojiEmptyStatePolicy.showsNoResults(query, count)")

        // The old shape — deciding from this keystroke's return value — must not come back.
        val queryChanged = manager.substringAfter("private fun onSearchQueryChanged(")
            .substringBefore("\n    }\n")
        assertThat(queryChanged).doesNotContain("results == 0")
        assertThat(queryChanged).doesNotContain("showNoResults(")

        // Releasing the pane's views releases the callback with them.
        val release = manager.substringAfter("private fun releasePaneViews()").substringBefore("\n    }")
        assertThat(release).contains("emojiGrid?.onResultsChanged = null")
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
