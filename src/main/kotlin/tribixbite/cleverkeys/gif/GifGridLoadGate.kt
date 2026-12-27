package tribixbite.cleverkeys.gif

/**
 * Which GIF-grid load may paint. Pure, so it is unit-tested rather than drift-tested.
 *
 * The grid has three independent ways to start a load — a category tap ([GifGridManager.setCategory]),
 * a page step ([GifGridManager.nextPage]/[GifGridManager.previousPage]) and a search — and each one
 * launches a coroutine that suspends into the database's `withContext(Dispatchers.IO)`. Cancelling the
 * previous job does not stop a query that is already on the IO dispatcher; it only drops the result if
 * cancellation is observed on resumption. Two loads therefore race, and without a gate the **slower**
 * query wins: tapping "All" after "Recently used" can leave All's (larger) result painting over the
 * newer chip's, so the grid shows one category's tiles while the category bar highlights another, and
 * a page step finishing late can paint page *n* of the previous category.
 *
 * The gate is last-request-wins: every load takes a token, and only the newest token may apply its
 * result. Confined to the main thread (every caller runs on the grid's main-dispatcher scope), so a
 * plain counter is enough.
 */
class GifGridLoadGate {

    private var current = 0

    /** Start a load. Only the token returned here may paint until the next [begin]. */
    fun begin(): Int = ++current

    /**
     * Whether the load that took [token] is still the newest one.
     *
     * Tokens come from [begin] and start at 1, so the zero a caller would get from an
     * uninitialised field never counts as a current load — a default token cannot paint.
     */
    fun isCurrent(token: Int): Boolean = token > 0 && token == current

    /** The number of loads started so far — for logs and tests. */
    val started: Int get() = current
}
