package tribixbite.cleverkeys

/**
 * Bounds the emoji "recents" history, and defines what the number stored per entry means
 * (2026-12-17 audit, extended the same day by the ordering audit).
 *
 * `EmojiGridView.GROUP_LAST_USE` is the group the picker opens on, the one behind the clock chip,
 * and the FAQ calls it "recents". Its history is a single in-memory `lastUsed` map
 * (`Emoji` -> rank) persisted as a `Set<String>` of `"rank-emoji"` entries.
 *
 * **What the number is.** It used to be a *tap count* — `lastUsed[emoji] = (used ?: 0) + 1` — and
 * `getLastEmojis()` sorts by it descending, so the group was really a *most-used* list wearing a
 * clock icon: pick 😂 for the first time after using 😀 thirty times and 😂 is appended below every
 * heavily used emoji, at the bottom of the list you just opened to find it. The number is now a
 * **recency rank**: one above every rank in the history when an entry is selected, so the newest
 * selection always sorts first and ties cannot occur ([nextRank]).
 *
 * **What the cap does.** Nothing ever removed an entry, so the list grew for the lifetime of the
 * install until it was indistinguishable from a category grid (and the per-tap prefs write carried
 * all of it). [evicted] keeps the [MAX_RECENTS] highest ranks — the most recent entries — and
 * forgets the rest, which is why the rank semantics matter here too: dropping the lowest ranks
 * drops what the user has not picked lately, rather than something they picked once yesterday.
 *
 * Entries are matched by their **emoji string**, not by `Emoji` instance: `Emoji` is a plain
 * class with no `equals`, so the string is the only stable identity — and it is the identity the
 * persisted format (`"rank-emoji"`) already uses. Every `Emoji` the grid can hold comes from
 * `Emoji.getEmojiByString()`, i.e. the canonical instance in `stringMap`, so string identity and
 * instance identity agree.
 */
object EmojiRecentsPolicy {

    /**
     * Entries kept: eight rows of a ten-column phone grid. Long enough that a heavy user does not
     * notice eviction while browsing, short enough that "recents" stays a history instead of a
     * second copy of the category grid and that the debounced prefs write stays small
     * (80 entries of `"rank-emoji"` is on the order of 1-2 KB).
     */
    const val MAX_RECENTS = 80

    /**
     * The rank a new selection takes: one above every rank already in the history.
     *
     * Monotonic by construction, so "highest rank" *is* "picked most recently" and two selections
     * can never share a rank. An empty history starts at 1, which also means the numbers a legacy
     * install stored as *counts* are still usable as ranks: new selections immediately outrank
     * them, and until then the order is the one that build showed.
     *
     * Ranks grow by one per selection and are bounded by `Int.MAX_VALUE` — 2^31 taps, at which
     * point the history is 80 entries deep and long since evicted everything but the tail.
     */
    fun nextRank(ranks: Collection<Int>): Int = (ranks.maxOrNull() ?: 0) + 1

    /**
     * The emoji strings to forget, given each entry's recency rank.
     *
     * Nothing is evicted while [ranks] fits in [max]. Otherwise the lowest ranks (the least recently
     * picked) go first; entries with equal ranks are kept in the order [ranks] iterates them (the
     * grid hands over a `LinkedHashMap`, i.e. first-seen insertion order), so eviction is
     * deterministic and testable instead of depending on hash order. Equal ranks only occur in a
     * history written by an older build, where the number was a count.
     *
     * A non-positive [max] is treated as "no cap" rather than "keep nothing": a misconfigured
     * limit must never be able to wipe the user's history.
     */
    fun evicted(ranks: Map<String, Int>, max: Int = MAX_RECENTS): Set<String> {
        if (max <= 0 || ranks.size <= max) return emptySet()
        // `sortedByDescending` is a stable sort, so equal ranks keep their incoming order.
        val ordered = ranks.entries.sortedByDescending { it.value }
        return ordered.drop(max).mapTo(HashSet()) { it.key }
    }
}
