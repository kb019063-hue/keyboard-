package tribixbite.cleverkeys

/**
 * Bounds the emoji "recents" history (2026-12-17 audit).
 *
 * `EmojiGridView.GROUP_LAST_USE` is the pane the picker opens on, but its history is a single
 * in-memory `lastUsed` map (`Emoji` -> tap count) that nothing ever removed an entry from. Two
 * consequences, both silent:
 *
 *  - **The list grows for the lifetime of the install.** Every emoji the user ever tapped stays
 *    in the recents group forever, so after a few months the pane opens on a list that is
 *    indistinguishable from a category grid (it eventually *is* the whole emoji table), and
 *    `getLastEmojis()` re-sorts all of it every time the group is shown.
 *  - **The persisted blob grows with it.** `scheduleSaveLastUsed()` serialises the *entire* map
 *    into a `Set<String>` of `"count-emoji"` entries on every selection, so the write queued by
 *    each tap carries the whole history, and `loadLastUsed()` re-parses all of it on every pane
 *    construction.
 *
 * Recents is ordered by tap count (`getLastEmojis()` sorts descending), so the tail this policy
 * drops is exactly the part a user never reaches while browsing, and a dropped emoji simply
 * comes back at count 1 if it is used again.
 *
 * Entries are matched by their **emoji string**, not by `Emoji` instance: `Emoji` is a plain
 * class with no `equals`, so the string is the only stable identity — and it is the identity the
 * persisted format (`"count-emoji"`) already uses. Every `Emoji` the grid can hold comes from
 * `Emoji.getEmojiByString()`, i.e. the canonical instance in `stringMap`, so string identity and
 * instance identity agree.
 */
object EmojiRecentsPolicy {

    /**
     * Entries kept: eight rows of a ten-column phone grid. Long enough that a heavy user does not
     * notice eviction while browsing, short enough that "recents" stays a history instead of a
     * second copy of the category grid and that the debounced prefs write stays small
     * (80 entries of `"count-emoji"` is on the order of 1-2 KB).
     */
    const val MAX_RECENTS = 80

    /**
     * The emoji strings to forget, given each entry's tap count.
     *
     * Nothing is evicted while [counts] fits in [max]. Otherwise the lowest counts go first;
     * entries with equal counts are kept in the order [counts] iterates them (the grid hands over
     * a `LinkedHashMap`, i.e. first-seen insertion order), so eviction is deterministic and
     * testable instead of depending on hash order.
     *
     * A non-positive [max] is treated as "no cap" rather than "keep nothing": a misconfigured
     * limit must never be able to wipe the user's history.
     */
    fun evicted(counts: Map<String, Int>, max: Int = MAX_RECENTS): Set<String> {
        if (max <= 0 || counts.size <= max) return emptySet()
        // `sortedByDescending` is a stable sort, so equal counts keep their incoming order.
        val ordered = counts.entries.sortedByDescending { it.value }
        return ordered.drop(max).mapTo(HashSet()) { it.key }
    }
}
