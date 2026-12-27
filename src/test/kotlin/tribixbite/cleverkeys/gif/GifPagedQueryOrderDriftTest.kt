package tribixbite.cleverkeys.gif

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.io.File

/**
 * Drift guard for the GIF grid's paged SQL.
 *
 * `GifGridView` pages with `LIMIT ? OFFSET ?` and tells the user "page 2 of 3", so every paged
 * query must be a **deterministic window**. Two of the four were not: the FTS search window
 * (`gifs_fts … MATCH`) and the named-category window (`gif_category_map`) had no `ORDER BY` at all,
 * while "All" (`ORDER BY g.gif_id`) and "Recently used" (`ORDER BY u.last_used DESC`) did. SQLite is
 * free to return an unordered result in any order it likes — and to change it between the two
 * queries — so page 2 can repeat tiles page 1 already showed, or skip tiles that no page ever
 * shows. Any row insert or delete (a pack install) shifts an unordered window as well.
 *
 * "Recently used" had the second half of the same problem: `last_used` is a millisecond timestamp,
 * which several GIFs legitimately share (a pack restore writes a batch in one pass), so ordering by
 * it alone left ties undefined — the same duplicate/skip window between pages.
 *
 * The guard is a source scan: `GifDatabase` is SQLite-and-Android, so the queries cannot be run
 * here, but the invariant is textual and exact.
 *
 * Runs with the project root as CWD (same convention as `TestRunnerListDriftTest`).
 */
class GifPagedQueryOrderDriftTest {

    private val source by lazy {
        val file = File("src/main/kotlin/tribixbite/cleverkeys/gif/GifDatabase.kt")
        check(file.exists()) {
            "GifDatabase.kt not found at ${file.absolutePath} — drift test must run with project root as CWD."
        }
        file.readText()
    }

    /** Every raw SQL literal in the file, with its surrounding Kotlin removed. */
    private fun sqlBlocks(): List<String> =
        Regex("\"\"\"(.*?)\"\"\"", RegexOption.DOT_MATCHES_ALL)
            .findAll(source)
            .map { it.groupValues[1] }
            .toList()

    private fun pagedQueries(): List<String> = sqlBlocks().filter { it.contains("LIMIT ? OFFSET ?") }

    @Test
    fun thePagedQueriesStillExist() {
        // If this fails the scan is broken (or paging moved), not the SQL — fix the test, not the code.
        assertThat(pagedQueries().size).isAtLeast(3)
    }

    @Test
    fun everyPagedQueryHasADeterministicOrder() {
        val unordered = pagedQueries().filterNot { it.contains("ORDER BY") }
        assertThat(unordered).isEmpty()
    }

    @Test
    fun theSearchAndCategoryWindowsOrderByGifId() {
        val search = pagedQueries().first { it.contains("MATCH ?") }
        val category = pagedQueries().first { it.contains("gif_category_map") }

        // docid == gif_id for the content-synced FTS table, so this is the same stable key "All" uses.
        assertThat(search).contains("ORDER BY g.gif_id")
        assertThat(category).contains("ORDER BY g.gif_id")
    }

    @Test
    fun theRecentlyUsedWindowBreaksTiesOnGifId() {
        val recent = pagedQueries().first { it.contains("gif_usage") }

        assertThat(recent).contains("ORDER BY u.last_used DESC")
        // Millisecond timestamps tie (a batch restore writes many rows in one pass); the tiebreaker
        // is what keeps page 2 from repeating page 1's rows.
        assertThat(recent).contains("ORDER BY u.last_used DESC, g.gif_id")
    }

    @Test
    fun theOrderingContextStaysOutsideTheCommentScan() {
        // The queries must carry their ORDER BY in SQL, not only in the Kotlin comment above them:
        // strip `//` comments before scanning, then re-assert the invariant.
        val withoutComments = source.lines().joinToString("\n") { line ->
            val idx = line.indexOf("//")
            if (idx >= 0 && !line.substring(0, idx).contains("\"://")) line.substring(0, idx) else line
        }
        val blocks = Regex("\"\"\"(.*?)\"\"\"", RegexOption.DOT_MATCHES_ALL)
            .findAll(withoutComments)
            .map { it.groupValues[1] }
            .filter { it.contains("LIMIT ? OFFSET ?") }
            .toList() // Truth's assertThat has no Sequence overload
        assertThat(blocks.filterNot { it.contains("ORDER BY") }).isEmpty()
        assertThat(blocks.size).isAtLeast(3)
    }
}
