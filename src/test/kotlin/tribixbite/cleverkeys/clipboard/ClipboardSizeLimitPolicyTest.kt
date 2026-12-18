package tribixbite.cleverkeys.clipboard

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.io.File

/**
 * The size-based history limit, pinned (2026-12-17 audit).
 *
 * It used to delete the **newest** clips: the running total was accumulated from the oldest row and
 * every row after the crossing point was removed, so a 5 MB budget with ten 1 MB clips kept the five
 * oldest and threw away every new copy. The count-based sibling has always dropped the oldest, and
 * so did the size function's own KDoc. [ClipboardSizeLimitPolicy] now owns the decision, which makes
 * the direction testable — including the assertion that matters: which rows survive.
 */
class ClipboardSizeLimitPolicyTest {

    private val mb = 1024L * 1024L

    private fun evictions(sizes: List<Long>, budgetMb: Long) =
        ClipboardSizeLimitPolicy.evictionsOldestFirst(sizes, budgetMb * mb)

    private fun survivors(sizes: List<Long>, budgetMb: Long) =
        ClipboardSizeLimitPolicy.survivorsOldestFirst(sizes, budgetMb * mb)

    @Test
    fun aHistoryThatFitsIsLeftAlone() {
        assertThat(evictions(listOf(mb, 2 * mb), 5)).isEqualTo(0)
        assertThat(survivors(listOf(mb, 2 * mb), 5)).containsExactly(mb, 2 * mb).inOrder()
    }

    @Test
    fun aTotalExactlyAtTheLimitKeepsEverything() {
        // Inclusive bound, matching the `>` comparison the database always used.
        assertThat(evictions(listOf(2 * mb, 3 * mb), 5)).isEqualTo(0)
    }

    @Test
    fun theNewestClipsSurviveAndTheOldestGo() {
        val tenOneMegabyteClips = List(10) { mb }
        // Five survive, five go — and it is the LAST five that survive. Under the old behaviour the
        // count was the same but the survivors were the first five: the pane kept year-old clips and
        // discarded everything the user had just copied.
        assertThat(evictions(tenOneMegabyteClips, 5)).isEqualTo(5)
        assertThat(survivors(tenOneMegabyteClips, 5)).isEqualTo(tenOneMegabyteClips.takeLast(5))
    }

    @Test
    fun survivorsAreAlwaysAContiguousSuffix() {
        val sizes = listOf(mb, 3 * mb, mb, 4 * mb, 2 * mb, mb, 5 * mb)
        for (budget in 0L..20L) {
            val evicted = evictions(sizes, budget)
            assertThat(survivors(sizes, budget)).isEqualTo(sizes.drop(evicted))
            // Never a hole in the middle: what stays is the newest run of clips.
            assertThat(survivors(sizes, budget)).isEqualTo(sizes.takeLast(sizes.size - evicted))
        }
    }

    @Test
    fun aClipLargerThanTheWholeBudgetCannotStay() {
        val sizes = listOf(mb, mb, 100 * mb)
        assertThat(evictions(sizes, 50)).isEqualTo(3)
        assertThat(survivors(sizes, 50)).isEmpty()
    }

    @Test
    fun aBudgetWithRoomForOnlyTheNewestKeepsIt() {
        // The 100 MB oldest clip goes first, and the two 1 MB clips then fit in the 50 MB budget:
        // dropping from the old end is exactly what lets the newest clips survive.
        assertThat(survivors(listOf(100 * mb, mb, mb), 50)).containsExactly(mb, mb).inOrder()
    }

    @Test
    fun noBudgetEvictsEverythingAndAnEmptyHistoryIsUntouched() {
        assertThat(ClipboardSizeLimitPolicy.evictionsOldestFirst(listOf(mb), 0)).isEqualTo(1)
        assertThat(ClipboardSizeLimitPolicy.evictionsOldestFirst(listOf(mb), -1)).isEqualTo(1)
        assertThat(ClipboardSizeLimitPolicy.evictionsOldestFirst(emptyList(), mb)).isEqualTo(0)
    }

    @Test
    fun evictionsNeverDecreaseAsTheBudgetShrinks() {
        val sizes = List(8) { mb }
        var previous = 0
        for (budget in 8L downTo 0L) {
            val evicted = evictions(sizes, budget)
            assertThat(evicted).isAtLeast(previous)
            previous = evicted
        }
        assertThat(previous).isEqualTo(8)
    }

    /**
     * The database must render this decision rather than keep its own arithmetic — the bug was a
     * hand-rolled running total that crossed the limit in the wrong direction.
     */
    @Test
    fun theDatabaseDeletesTheOldestIdsThePolicyNames() {
        val file = File("src/main/kotlin/tribixbite/cleverkeys/clipboard/ClipboardDatabase.kt")
        check(file.exists()) { "drift test must run with project root as CWD" }
        val source = file.readText()
        val start = source.indexOf("fun applySizeLimitBytes(")
        assertThat(start).isAtLeast(0)
        val body = source.substring(start).substringBefore("fun isMediaPathReferenced(")
        assertThat(body).contains("ClipboardSizeLimitPolicy.evictionsOldestFirst(sizes, maxSizeBytes)")
        assertThat(body).contains("val idsToDelete = ids.subList(0, evictions)")
        // The inverted accumulation is gone.
        assertThat(body).doesNotContain("totalSize")
        // Oldest-first collection survives: the subList order is only correct if the query orders
        // by timestamp ascending.
        assertThat(body).contains("ORDER BY \$COLUMN_TIMESTAMP ASC")
    }
}
