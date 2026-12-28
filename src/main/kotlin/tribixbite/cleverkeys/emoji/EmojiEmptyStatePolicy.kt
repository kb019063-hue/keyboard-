package tribixbite.cleverkeys

/**
 * When the emoji pane's "No emoji found" message is the right thing to show (2026-12-17 audit).
 *
 * The decision used to be made once, by `EmojiSearchManager.onSearchQueryChanged`, from the count
 * `searchEmojis()` returned at that keystroke:
 *
 * ```kotlin
 * val results = emojiGrid?.searchEmojis(query)
 * if (results == 0) showNoResults(query) else showGrid()
 * ```
 *
 * The grid, however, filters what it shows through `isRenderable` — glyph support — and re-filters
 * itself when EmojiCompat's font finishes downloading (`refilter()` on the settle callback). While
 * the font is still loading, `EmojiCompatGlyphs.supports()` answers false, so a query whose matches
 * are newer than the system font returns **0** and the message goes up; seconds later the font
 * lands, the grid re-populates with those same matches — and the message stays up over a grid that
 * is not allowed to show them. A "no results" that outlives the results.
 *
 * So the empty state must be decided by the *landing*, not by the keystroke that asked for it: the
 * grid reports every population through one funnel (a search, a category tap, the EmojiCompat
 * re-filter), and this rule turns that report into the message's visibility. It is the same shape as
 * the GIF pane's fix (`GifEmptyStatePolicy`), for the same reason.
 *
 * A group landing passes no query ([showsNoResults] then answers false on principle: the message
 * names a query, and a category is not one — an empty category is the browse-entry problem
 * `EmojiBrowseEntryPolicy` already resolves by never opening on an empty recents grid).
 *
 * Pure, so the rule is unit-tested ([EmojiEmptyStatePolicyTest]).
 */
object EmojiEmptyStatePolicy {

    /**
     * @param query the query the landing belongs to, or null when it is a category
     * @param count how many cells the landing left in the grid
     */
    fun showsNoResults(query: String?, count: Int): Boolean {
        if (count > 0) return false
        // A blank query is the clear-search path: it restores browsing, it does not "find nothing".
        if (query.isNullOrBlank()) return false
        return true
    }
}
