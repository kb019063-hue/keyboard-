package tribixbite.cleverkeys

/**
 * The group line of `res/raw/emojis.txt`, read without trusting it (2026-12-17 audit, round 77).
 *
 * The table is one emoji per line, a blank line, then one line of boundaries:
 *
 * ```
 * 0 171 2589 2749 2880 3099 3184 3450 3674 3944 3951     (4070 emoji in total)
 * ```
 *
 * [Emoji.init] used to walk it inline: `tokens[i].toInt()` for every token after the first, then
 * `subList(last, next)`. Nothing checked the tokens or the ranges, and the file is a resource a
 * build (or a translation of it) can get wrong, so one bad byte had two ways to take the keyboard
 * down:
 *
 * * `"0 5 x 12"` → `NumberFormatException` out of `init`, which only caught `IOException`, so it
 *   escaped into whatever ran first — the service's prewarm coroutine or `EmojiGroupButtonsBar`'s
 *   constructor, i.e. the IME's main thread;
 * * `"0 5 5 12"` → a **zero-length group**, and `EmojiGroupButtonsBar` read `getEmojisByGroup(i)[0]`
 *   to label the chip → `IndexOutOfBoundsException` while the pane inflated;
 * * `"0 5 12"` on a table of 10 → `subList(5, 12)` → `IndexOutOfBoundsException`, same place.
 *
 * This returns ranges instead, and never throws: the table's own list stays the source of truth for
 * *contents*, this decides only how they are cut up. An untrustworthy line degrades to one group
 * holding every emoji — the pane still browses, it just cannot offer categories, which is a far
 * better failure than a keyboard that dies when the emoji key is pressed.
 *
 * Rules, in order:
 *
 * 1. `null` (no group line at all) → no groups, exactly as before: the file ended early.
 * 2. `total <= 0` → no groups: there is nothing to cut up.
 * 3. Otherwise every token after the first must be an integer, strictly greater than the one before
 *    it, and smaller than `total` (a boundary at `total` would leave a trailing empty group; it is
 *    what a well-formed line does not do — `3951` above the last emoji starts the final group).
 *    Anything else → one group, `[0, total)`.
 * 4. A valid line → one range per gap, from the first token (ignored, it names the group count)
 *    through the final boundary to `total`.
 *
 * The first token is ignored on purpose: the shipped line starts at `0`, but nothing has ever
 * required it to, and the parse has always started its cursor at zero.
 */
object EmojiGroupOffsets {

    /**
     * @param groupLine the line after the table's blank separator, or `null` if the file ended.
     * @param total number of emoji read from the table (the length those offsets index into).
     * @return disjoint, ascending, non-empty ranges covering every index in `[0, total)`, or an
     *   empty list when there is nothing to cover.
     */
    fun parse(groupLine: String?, total: Int): List<IntRange> {
        if (groupLine == null) return emptyList()
        if (total <= 0) return emptyList()

        val whole = listOf(0 until total)
        val tokens = groupLine.trim().split(' ').filter { it.isNotEmpty() }
        if (tokens.size <= 1) return whole

        val boundaries = ArrayList<Int>(tokens.size - 1)
        for (i in 1 until tokens.size) {
            val boundary = tokens[i].toIntOrNull() ?: return whole
            if (boundary <= 0 || boundary >= total) return whole
            if (boundaries.isNotEmpty() && boundary <= boundaries.last()) return whole
            boundaries.add(boundary)
        }

        val ranges = ArrayList<IntRange>(boundaries.size + 1)
        var start = 0
        for (boundary in boundaries) {
            ranges.add(start until boundary)
            start = boundary
        }
        ranges.add(start until total)
        return ranges
    }
}
