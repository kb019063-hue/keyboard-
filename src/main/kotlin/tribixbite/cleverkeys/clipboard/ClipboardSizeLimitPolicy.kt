package tribixbite.cleverkeys.clipboard

/**
 * Eviction plan for the SIZE-based history limit (2026-12-17 audit).
 *
 * `ClipboardDatabase.applySizeLimitBytes` accumulated the active rows from the OLDEST and deleted
 * every row once the running total crossed the limit — which deletes the **newest** clips and keeps
 * the oldest. With a 5 MB limit and ten 1 MB clips it kept the ten-month-old five and threw away
 * every new copy. The count-based sibling (`applySizeLimit`) has always deleted the oldest rows, and
 * so does the size function's own documentation.
 *
 * The rule belongs here, in pure code: drop the oldest until the rest fits. Both the database
 * function and its tests read the same decision.
 */
object ClipboardSizeLimitPolicy {

    /**
     * How many of the OLDEST rows must go for the remaining total to fit [maxBytes].
     *
     * [sizesOldestFirst] holds the active rows' sizes in history order (oldest first). The bound is
     * inclusive — a total exactly at [maxBytes] keeps everything, matching the `>` comparison the
     * database has always used. A non-positive budget keeps nothing.
     */
    fun evictionsOldestFirst(sizesOldestFirst: List<Long>, maxBytes: Long): Int {
        if (maxBytes <= 0) return sizesOldestFirst.size
        var total = sizesOldestFirst.sumOf { it }
        var evicted = 0
        while (total > maxBytes && evicted < sizesOldestFirst.size) {
            total -= sizesOldestFirst[evicted]
            evicted++
        }
        return evicted
    }

    /**
     * The sizes that survive, oldest first. Always a contiguous **suffix** of the input: history
     * loses its tail from the old end, never a hole in the middle.
     */
    fun survivorsOldestFirst(sizesOldestFirst: List<Long>, maxBytes: Long): List<Long> {
        val evicted = evictionsOldestFirst(sizesOldestFirst, maxBytes)
        return sizesOldestFirst.subList(evicted, sizesOldestFirst.size)
    }
}
