package tribixbite.cleverkeys

/**
 * Why the emoji grid is being re-populated — and therefore whether the user's scroll position
 * survives it.
 *
 * The grid used to build a **new adapter** on every update, and `GridView.setAdapter` resets the
 * scroll position to the top. That is right for a chip tap or a search keystroke (the result set is
 * entirely different), but it is wrong for the EmojiCompat re-filter: when the downloadable emoji
 * font finishes loading — asynchronously, seconds after the pane opened, from an `InitCallback`
 * that the grid itself posts — the grid re-applies the *same* group and the user is yanked from
 * wherever they had scrolled to back to the first row, with no input of their own in between.
 *
 * Now there is one adapter whose list is swapped in place, so `notifyDataSetChanged` keeps the
 * position by default, and this enum is the only thing that decides to reset it. Pure and free of
 * Android types so the decision is unit-testable ([EmojiGridUpdateTest]).
 */
internal enum class EmojiGridUpdate {

    /**
     * A category chip tap or a browse entry (pane open, cleared search): a different group, from
     * the top.
     */
    GROUP,

    /** A search keystroke or a cleared query: different results, from the top. */
    SEARCH,

    /**
     * EmojiCompat settled and the current view was re-filtered: the same view the user is already
     * looking at, so their position is kept.
     */
    FILTER_SETTLED,
    ;

    /** Whether the grid must jump back to its first row after this update. */
    val resetScroll: Boolean get() = this != FILTER_SETTLED
}
