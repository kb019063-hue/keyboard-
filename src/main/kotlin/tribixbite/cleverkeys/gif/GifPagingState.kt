package tribixbite.cleverkeys.gif

/**
 * The grid's paging state: how many items the view on screen has, and whether that number still
 * describes what the page arrows would act on (2026-12-17 audit).
 *
 * `GifGridManager` used to keep one `totalItems` field for the whole grid, and nothing voided it
 * when the view changed. Between a category tap (or a new query) and the load that paints it, the
 * arrows were validated against the **previous** view's total, so this was reachable on any pack
 * large enough to paginate:
 *
 *  1. open "All" with 250 GIFs — `totalItems = 250`, the pager shows "1/3" and "next" is live;
 *  2. tap a 30-GIF chip — its load starts, but the pager (and its arrows) still show All's numbers,
 *     because nothing announces a new view until the load lands;
 *  3. tap "next" inside that window — `hasNextPage()` sees 250 > 100, so the page step runs at
 *     offset 100. It takes a newer gate token, which **cancels the category load still in flight**,
 *     and paints an empty page.
 *
 * The grid is then blank, the pager still claims three pages for a 30-GIF category, and no results
 * landing fires, so "No GIFs found" never appears either. The load gate cannot catch this: the page
 * step is genuinely the newest request — it is the *total* it acts on that belongs to the old view.
 *
 * A published total is therefore tagged with the view it was published for. Every view change
 * ([viewChanged]: a chip tap, a new query, a pack-change refresh) voids the old total immediately,
 * before the new load has answered, so the arrows and the pager are inert until a load that belongs
 * to the current view lands. A page step is not a view change — the total it pages through is still
 * the one on screen.
 *
 * Pure, and main-thread-confined like [GifGridLoadGate], so it is unit-tested
 * ([GifPagingStateTest]) rather than drift-tested.
 */
class GifPagingState(private val perPage: Int) {

    /** Bumped by every view change. Totals published for an older value are void. */
    private var viewGeneration = 0

    /** The [viewGeneration] the published total belongs to. */
    private var totalsGeneration = 0

    private var published = 0

    /** A new view is loading: the published total no longer describes what the arrows act on. */
    fun viewChanged() {
        viewGeneration++
    }

    /**
     * Publish the total of the view that just landed.
     *
     * Only the newest load may paint (see [GifGridLoadGate]), so the generation captured here is
     * the generation of the view on screen.
     */
    fun publishTotal(items: Int) {
        published = items
        totalsGeneration = viewGeneration
    }

    /** Whether the published total still belongs to the view on screen. */
    fun totalsAreCurrent(): Boolean = totalsGeneration == viewGeneration

    /** The total published for the current view (0 until it lands). */
    val total: Int get() = published

    /** Whether the pager has anything to page — the grid's `needsPagination`. */
    fun showsPager(): Boolean = totalsAreCurrent() && published > perPage

    /**
     * Whether [currentPage] has a successor.
     *
     * False while a view change is unanswered, even when the previous view had pages left: that is
     * the stale-total page step described in the class note.
     */
    fun hasNextPage(currentPage: Int): Boolean =
        totalsAreCurrent() && (currentPage + 1) * perPage < published
}
