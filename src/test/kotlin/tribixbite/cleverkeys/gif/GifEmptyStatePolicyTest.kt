package tribixbite.cleverkeys.gif

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.io.File

/**
 * Guards [GifEmptyStatePolicy] and the reporting that feeds it.
 *
 * The defect: the GIF pane's "No GIFs found" state was armed **only** by the search path, and only
 * when a query was active (`query.isNotEmpty() && count == 0`). `loadCategory` — the landing every
 * category chip tap, page reset, the opening view and its recently-used→all fallback go through —
 * reported nothing, so:
 *
 *  - an **empty category** (no packs installed, or the category's only pack just removed) was a
 *    completely blank grid with no explanation, and
 *  - the **inverse** was worse: a zero-hit search left the message up, so tapping a populated
 *    category showed "No GIFs found" floating over a full grid of GIFs until the next search.
 *
 * The policy is pure and tested directly; the wiring (category landings report, the receiver routes
 * through the policy instead of re-deriving a query gate) is pinned as a source drift check, since a
 * JVM test cannot hold a live grid.
 *
 * Runs with the project root as CWD (same convention as `TestRunnerListDriftTest`).
 */
class GifEmptyStatePolicyTest {

    private fun source(relativePath: String): String {
        val file = File(relativePath)
        check(file.exists()) {
            "$relativePath not found at ${file.absolutePath} — drift test must run with project root as CWD."
        }
        return file.readText()
    }

    /** Strips `//` line comments so a documented call cannot satisfy a code assertion. */
    private fun code(text: String): String =
        text.lines().joinToString("\n") { line ->
            val idx = line.indexOf("//")
            if (idx >= 0 && !line.substring(0, idx).contains("\"://")) line.substring(0, idx) else line
        }

    // ── the rule ─────────────────────────────────────────────────────────────

    @Test
    fun anEmptyResultSetShowsTheEmptyState() {
        // No packs installed, an emptied category, or a search with no hits.
        assertThat(GifEmptyStatePolicy.showsEmptyState(0)).isTrue()
    }

    @Test
    fun aNonEmptyResultSetDoesNotShowIt() {
        assertThat(GifEmptyStatePolicy.showsEmptyState(1)).isFalse()
        // A full page of results (ITEMS_PER_PAGE = 100) is obviously not empty either.
        assertThat(GifEmptyStatePolicy.showsEmptyState(100)).isFalse()
    }

    @Test
    fun anEmptyPageOfANonEmptyViewIsNotAnEmptyView() {
        // The count passed in is the VIEW's size, so a page that paged past the end of a populated
        // category (or one a pack removal shrank under the current page) must not claim emptiness.
        assertThat(GifEmptyStatePolicy.showsEmptyState(250)).isFalse()
    }

    // ── the wiring ───────────────────────────────────────────────────────────

    @Test
    fun categoryLandingsReportTheirSize() {
        val lines = code(source("src/main/kotlin/tribixbite/cleverkeys/gif/GifGridView.kt")).lines()

        val start = lines.indexOfFirst { it.contains("private suspend fun loadCategory(") }
        assertThat(start).isAtLeast(0)
        val body = lines.drop(start).takeWhile { it != "    }" }.joinToString("\n")

        assertThat(body).contains("onResultsChanged?.invoke(")
        // …with the category's TOTAL, not the page's size (a short last page is not an empty view).
        assertThat(body).contains("onResultsChanged?.invoke(currentSearchQuery, total)")
    }

    @Test
    fun searchLandingsReportTheResultSetSizeNotThePage() {
        val lines = code(source("src/main/kotlin/tribixbite/cleverkeys/gif/GifGridView.kt")).lines()

        val start = lines.indexOfFirst { it.contains("fun search(query: String)") }
        assertThat(start).isAtLeast(0)
        val body = lines.drop(start).takeWhile { it != "    }" }.joinToString("\n")

        // The landing computes the hit count into `total` — the same number `paging` publishes — so
        // the pane must get that, not the first page's size. They differ whenever the hits span more
        // than one page, and the count is documented as the view's size, never the page's.
        assertThat(body).contains("onResultsChanged?.invoke(query, total)")
        assertThat(body).doesNotContain("onResultsChanged?.invoke(query, gifList.size)")
    }

    @Test
    fun onlyALandingReportsResults() {
        val source = code(source("src/main/kotlin/tribixbite/cleverkeys/gif/GifGridView.kt"))

        // Two reporters: the category load and the search landing, both behind the load gate. The
        // cleared-query branch used to add a third of its own — ungated, so it could report for
        // paints the gate had rejected — on top of the reports its landings already made.
        assertThat(Regex("onResultsChanged\\?\\.invoke\\(").findAll(source).count()).isEqualTo(2)
    }

    @Test
    fun theReceiverRoutesThroughThePolicy() {
        val receiver = code(source("src/main/kotlin/tribixbite/cleverkeys/KeyboardReceiver.kt"))

        assertThat(receiver).contains("GifEmptyStatePolicy.showsEmptyState(count)")
        // The regression to prevent: a query gate and a raw `count == 0` re-derived at the call site,
        // which is what made an empty category silent and a stale message stick over a full grid.
        assertThat(receiver).doesNotContain("query.isNotEmpty() && count == 0")
    }

    @Test
    fun theIndicatorTextFitsBothCases() {
        // The same view serves "search found nothing" and "this category is empty", so the copy must
        // not mention a query (it would be wrong for an empty category).
        val strings = source("res/values/strings.xml")
        val line = strings.lines().first { it.contains("name=\"gif_no_results\"") }
        assertThat(line).doesNotContain("%")
        assertThat(line).contains("No GIFs found")
    }
}
