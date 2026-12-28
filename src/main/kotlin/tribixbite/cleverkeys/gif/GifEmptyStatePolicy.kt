package tribixbite.cleverkeys.gif

/**
 * When the GIF pane's "No GIFs found" state is legitimate.
 *
 * The indicator used to be driven **only** by the search path, and only when a query was active
 * (`query.isNotEmpty() && count == 0`). Category landings — `loadCategory`, which every chip tap,
 * every page step, the pane's opening view and its recently-used→all fallback go through — reported
 * nothing. Two user-visible states came out of that:
 *
 *  - An **empty category** (a fresh install with no packs, or a category whose only pack was just
 *    removed) painted a completely blank grid with no explanation at all.
 *  - The inverse, and more confusing: after a zero-hit search the message stayed up, so a tap on a
 *    populated category left "No GIFs found" floating **over a full grid of GIFs** until the next
 *    search ran.
 *
 * Both are the same root cause: a view landing that does not report itself.
 *
 * The one thing callers must get right is *which* count they pass. It is the size of the result set
 * the view represents — a category's total, or a search's hit count — never the size of the current
 * page: a page is empty whenever the user pages past the end of a non-empty category (or a removal
 * shrinks it under the current page), and that is not an empty library. Whether a query is active is
 * deliberately *not* an input here; that condition is the bug this replaces.
 *
 * Pure on purpose so the rule is unit-testable ([GifEmptyStatePolicyTest]).
 */
object GifEmptyStatePolicy {

    /**
     * @param resultCount the size of the whole result set on screen (see the class note), i.e.
     *   the grid's published total ([GifPagingState.total]) for a category view and the search's
     *   hit count for a query.
     */
    fun showsEmptyState(resultCount: Int): Boolean = resultCount <= 0
}
