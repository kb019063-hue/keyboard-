package tribixbite.cleverkeys.gif

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.io.File

/**
 * The GIF grid validated its page arrows against the previous view's total (2026-12-17 audit).
 *
 * `GifGridManager` kept a single `totalItems` that nothing voided when the view changed, so the
 * window between a chip tap (or a new query) and the load that paints it left the arrows acting on
 * the old count: `hasNextPage()` returned true off 250 GIFs while a 30-GIF category was loading, and
 * the resulting page step — genuinely the newest request, so the load gate lets it through — took a
 * newer token, **cancelled the category load still in flight**, and painted an empty page at offset
 * 100. Blank grid, pager still claiming three pages, and no results landing, so "No GIFs found"
 * never showed either.
 *
 * `GifPagingState` tags a published total with the view it belongs to and voids it on every view
 * change. These tests pin the rule itself (pure, main-confined like `GifGridLoadGate`) and the fake
 * it cannot drift away from: the grid's two view-change entry points.
 */
class GifPagingStateTest {

    private val perPage = 100

    @Test
    fun aFreshViewShowsNoPagerAndOffersNoNextPage() {
        val paging = GifPagingState(perPage)

        assertThat(paging.total).isEqualTo(0)
        assertThat(paging.showsPager()).isFalse()
        assertThat(paging.hasNextPage(0)).isFalse()
    }

    @Test
    fun aPublishedTotalDrivesTheArrows() {
        val paging = GifPagingState(perPage)
        paging.publishTotal(250)

        assertThat(paging.totalsAreCurrent()).isTrue()
        assertThat(paging.total).isEqualTo(250)
        assertThat(paging.showsPager()).isTrue()
        assertThat(paging.hasNextPage(0)).isTrue()
        assertThat(paging.hasNextPage(1)).isTrue()
        // Last page of 250 at 100 per page: (2 + 1) * 100 is not below 250.
        assertThat(paging.hasNextPage(2)).isFalse()

        // A page that fits needs no pager at all.
        val single = GifPagingState(perPage)
        single.publishTotal(100)
        assertThat(single.showsPager()).isFalse()
        assertThat(single.hasNextPage(0)).isFalse()
    }

    @Test
    fun aViewChangeVoidsTheTotalBeforeTheNewViewLands() {
        val paging = GifPagingState(perPage)
        paging.publishTotal(250)

        // A chip tap (or a new query) has begun loading; its count is not in yet.
        paging.viewChanged()

        assertThat(paging.totalsAreCurrent()).isFalse()
        assertThat(paging.showsPager()).isFalse()
        // The stale-total page step this class exists to prevent.
        assertThat(paging.hasNextPage(0)).isFalse()
        // The number is retained for display, but it is not trusted for a paging decision.
        assertThat(paging.total).isEqualTo(250)
    }

    @Test
    fun theNewViewsTotalTakesOver() {
        val paging = GifPagingState(perPage)
        paging.publishTotal(250)
        paging.viewChanged()

        paging.publishTotal(30)
        assertThat(paging.totalsAreCurrent()).isTrue()
        assertThat(paging.total).isEqualTo(30)
        assertThat(paging.showsPager()).isFalse()
        assertThat(paging.hasNextPage(0)).isFalse()

        // ...and the next view can paginate again.
        paging.viewChanged()
        paging.publishTotal(120)
        assertThat(paging.showsPager()).isTrue()
        assertThat(paging.hasNextPage(0)).isTrue()
    }

    @Test
    fun aPageStepKeepsWorkingBecauseItIsNotAViewChange() {
        val paging = GifPagingState(perPage)
        paging.publishTotal(250)

        // nextPage()/previousPage() change currentPage only: no viewChanged(), no new total.
        assertThat(paging.hasNextPage(1)).isTrue()
        assertThat(paging.showsPager()).isTrue()
        // (hasPreviousPage is currentPage > 0 in the grid; paging does not model it.)
    }

    @Test
    fun anEmptyViewHasNoPagerAndNoNextPage() {
        val paging = GifPagingState(perPage)
        paging.viewChanged()
        paging.publishTotal(0)

        assertThat(paging.totalsAreCurrent()).isTrue()
        assertThat(paging.total).isEqualTo(0)
        assertThat(paging.showsPager()).isFalse()
        assertThat(paging.hasNextPage(0)).isFalse()
    }

    @Test
    fun theGridVoidsTheTotalAtEveryViewChange() {
        val source = readSource("gif/GifGridView.kt")

        val setCategory = source.substringAfter("fun setCategory(").substringBefore("\n    }")
        assertThat(setCategory).contains("paging.viewChanged()")
        // ...and announces it, so the pager and its arrows go inert while the load runs.
        assertThat(setCategory).contains("notifyPagination()")

        val searchHead = source.substringAfter("fun search(").substringBefore("searchJob = scope.launch")
        assertThat(searchHead).contains("paging.viewChanged()")
        assertThat(searchHead).contains("notifyPagination()")

        // Two publishing landings: a category load and a search; page steps publish nothing.
        assertThat(Regex("paging\\.publishTotal\\(").findAll(source).count()).isEqualTo(2)
        assertThat(source.substringAfter("fun hasNextPage():").substringBefore("\n"))
            .contains("paging.hasNextPage(currentPage)")
        assertThat(source.substringAfter("private fun notifyPagination()").substringBefore("\n    }"))
            .contains("paging.showsPager()")

        // No second, untracked copy of the total.
        assertThat(source).doesNotContain("totalItems")
    }

    private val srcDir = File("src/main/kotlin/tribixbite/cleverkeys")

    private fun readSource(filename: String): String {
        val file = File(srcDir, filename)
        require(file.exists()) { "Source file not found: ${file.absolutePath}" }
        return file.readText()
    }
}
