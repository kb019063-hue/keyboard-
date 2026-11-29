package tribixbite.cleverkeys

/**
 * The repeat-interval values the settings screen offers, in ms (`longpress_interval`).
 *
 * The preference is a 25..200 range, and it was exposed as a slider in 5 ms steps. Every value
 * anyone actually asks for was reachable on it — the owner asked for "50 ms, or 35, 45" — but a
 * slider has no landmarks: it shows one number at a time and says nothing about which numbers
 * matter. This is the short ladder those numbers come from, with Gboard's own 50 ms named.
 *
 * A stored value that is not on the ladder keeps its own entry, so upgrading never silently
 * changes a setting somebody chose on the slider. [optionsFor] is sorted and clamped to the
 * shared [SettingsRanges.LONGPRESS_INTERVAL], the same range the importer's validator uses.
 *
 * Pure Kotlin: the settings screen is the only caller and the tests are JVM ones.
 */
object RepeatIntervalChoices {

    /** The offered intervals, ms. Order is the display order. */
    val LADDER: List<Int> = listOf(25, 35, 45, 50, 75, 100, 150, 200)

    /**
     * The rows to show for a currently stored [current] ms value: [LADDER] clamped to [range],
     * plus [current] itself when it falls inside the range but is not on the ladder.
     */
    fun optionsFor(
        current: Int,
        range: IntRange = SettingsRanges.LONGPRESS_INTERVAL
    ): List<Int> {
        val base = LADDER.filter { it in range }
        if (current in range && current !in base) {
            return (base + current).sorted()
        }
        return base
    }

    /** Index of [current] among [options], or the index of the fastest option when it is absent. */
    fun indexOf(current: Int, options: List<Int>): Int =
        options.indexOf(current).takeIf { it >= 0 } ?: 0

    /**
     * What one row says. The two ends of the ladder and Gboard's own interval carry a word, so
     * the numbers mean something at a glance; the rest are bare.
     */
    fun label(ms: Int, fastest: Int = LADDER.first(), slowest: Int = LADDER.last()): String = when (ms) {
        fastest -> "$ms ms · fastest (default)"
        50 -> "$ms ms · Gboard's"
        slowest -> "$ms ms · slowest"
        else -> "$ms ms"
    }
}
