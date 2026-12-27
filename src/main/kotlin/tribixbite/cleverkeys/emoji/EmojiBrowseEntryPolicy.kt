package tribixbite.cleverkeys

/**
 * Which group a **browse** entry opens on — the pane opening, a cleared query, a cleared search.
 *
 * The grid's own construction already knew the rule: recents only when there is history, otherwise
 * the first group. `EmojiSearchManager` bypassed it in three places
 * (`onSearchQueryChanged`'s blank branch, `clearSearch`, `onPaneOpened`) with an unconditional
 * `setEmojiGroup(GROUP_LAST_USE)`, so a user with **no emoji history** — a fresh install, or
 * anyone after clearing app data — opened the pane onto an empty grid:
 *
 *  - `getLastEmojis()` is built from `lastUsed`, which is empty, so `emojiArray` is empty and the
 *    adapter has no cells to draw;
 *  - the pane's "No emoji found…" view (`emoji_no_results`) is only ever armed by a *search*, so
 *    nothing on screen explains the blank; and
 *  - the category bar's first chip (🕙 recents) is what the pane highlights, because it follows
 *    `EmojiGridView.currentGroup()`.
 *
 * A blank pane on first use is the emoji twin of the GIF pane's empty-category bug (#139): a view
 * landing that cannot be empty, presented as empty and unexplained.
 *
 * Pure so the rule is unit-testable ([EmojiBrowseEntryPolicyTest]); the two group ids are passed in
 * rather than referenced, so it carries no Android/`EmojiGridView` dependency.
 */
object EmojiBrowseEntryPolicy {

    /**
     * @param hasHistory whether any emoji has been used yet
     * @param recentlyUsedGroup id of the recents group (only meaningful with history)
     * @param firstGroup id of the first real group, used when there is nothing to show in recents
     */
    fun entryGroup(hasHistory: Boolean, recentlyUsedGroup: Int, firstGroup: Int): Int =
        if (hasHistory) recentlyUsedGroup else firstGroup
}
