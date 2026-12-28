package tribixbite.cleverkeys

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.io.File

/**
 * Guard for the emoji recents history cap (`EmojiRecentsPolicy`).
 *
 * Before this, `EmojiGridView.lastUsed` had no upper bound at all: every emoji ever tapped stayed
 * in the recents group, `getLastEmojis()` re-sorted the whole history on every open, and
 * `scheduleSaveLastUsed()` serialised all of it into prefs on every selection. These tests pin
 * the eviction rule itself and the two call sites that can grow the history.
 */
class EmojiRecentsPolicyTest {

    /** `associate`/`linkedMapOf` keep insertion order, which is the documented tie-break. */
    private fun counts(vararg pairs: Pair<String, Int>): Map<String, Int> = linkedMapOf(*pairs)

    @Test
    fun historyAtOrBelowTheCapIsUntouched() {
        assertThat(EmojiRecentsPolicy.evicted(emptyMap())).isEmpty()
        assertThat(EmojiRecentsPolicy.evicted(counts("a" to 1, "b" to 3))).isEmpty()

        val full = (1..EmojiRecentsPolicy.MAX_RECENTS).associate { "e$it" to 1 }
        assertThat(full.size).isEqualTo(EmojiRecentsPolicy.MAX_RECENTS)
        assertThat(EmojiRecentsPolicy.evicted(full)).isEmpty()
    }

    @Test
    fun theHistoryNeverGrowsPastTheCap() {
        val history = (1..500).associate { "e$it" to it }
        val evicted = EmojiRecentsPolicy.evicted(history)

        assertThat(history.size - evicted.size).isEqualTo(EmojiRecentsPolicy.MAX_RECENTS)
        assertThat(evicted).hasSize(420)
        // The survivors are the most-used entries, i.e. the tail of the count ordering.
        assertThat(history.keys - evicted).containsExactlyElementsIn((421..500).map { "e$it" })
        assertThat(evicted).contains("e1")
    }

    @Test
    fun theLeastUsedEntriesAreTheOnesForgotten() {
        val history = counts("a" to 9, "b" to 8, "c" to 7, "d" to 1)

        assertThat(EmojiRecentsPolicy.evicted(history, max = 3)).containsExactly("d")
        assertThat(EmojiRecentsPolicy.evicted(history, max = 2)).containsExactly("c", "d")
        assertThat(EmojiRecentsPolicy.evicted(history, max = 1)).containsExactly("b", "c", "d")
    }

    @Test
    fun equalCountsEvictFromTheEndOfTheOrderSupplied() {
        // Every count is 1, so the counts cannot decide: the caller's order is the tie-break (the
        // grid passes first-seen insertion order). Deterministic, not hash order.
        val history = (1..EmojiRecentsPolicy.MAX_RECENTS + 3).associate { "e$it" to 1 }
        val evicted = EmojiRecentsPolicy.evicted(history)

        assertThat(evicted).containsExactly("e81", "e82", "e83")

        val reversed = linkedMapOf<String, Int>().apply {
            (EmojiRecentsPolicy.MAX_RECENTS + 3 downTo 1).forEach { put("e$it", 1) }
        }
        assertThat(EmojiRecentsPolicy.evicted(reversed)).containsExactly("e3", "e2", "e1")
    }

    @Test
    fun aNonPositiveCapCannotWipeTheHistory() {
        val history = counts("a" to 1, "b" to 2)

        assertThat(EmojiRecentsPolicy.evicted(history, max = 0)).isEmpty()
        assertThat(EmojiRecentsPolicy.evicted(history, max = -5)).isEmpty()
    }

    @Test
    fun theGridPrunesOnLoadAndOnEveryTapBeforeSnapshotting() {
        val source = readSource("emoji/EmojiGridView.kt")

        val click = source.substringAfter("override fun onItemClick(").substringBefore("\n    }")
        assertThat(click).contains("pruneRecents()")
        // Prune BEFORE the debounced write snapshots the map, or the snapshot stays unbounded.
        assertThat(click.indexOf("pruneRecents()"))
            .isLessThan(click.indexOf("scheduleSaveLastUsed()"))

        val load = source.substringAfter("private fun loadLastUsed()").substringBefore("\n    }")
        assertThat(load).contains("pruneRecents()")

        val prune = source.substringAfter("private fun pruneRecents()").substringBefore("\n    }")
        assertThat(prune).contains("EmojiRecentsPolicy.MAX_RECENTS")
        assertThat(prune).contains("EmojiRecentsPolicy.evicted(")

        // The history is shortened in exactly one place, and never by a view filter.
        assertThat(Regex("lastUsed\\.keys\\.removeAll").findAll(source).count()).isEqualTo(1)
        assertThat(source).doesNotContain("lastUsed.remove")
    }

    @Test
    fun theQueuedWriteCarriesTheLatestSelection() {
        val source = readSource("emoji/EmojiGridView.kt")
        val write = source.substringAfter("private fun scheduleSaveLastUsed()")
            .substringBefore("\n    }")

        // The payload is re-snapshotted on every selection, so both assignments have to come BEFORE
        // the debounce guard: with the guard first, the queued runnable wrote whatever the first
        // selection of the burst had left — tap two emojis inside the 500 ms window and stop, and
        // only the first one reached disk.
        val prefsAt = write.indexOf("pendingSavePrefs =")
        val setAt = write.indexOf("pendingSaveSet =")
        val guardAt = write.indexOf("if (saveScheduled) return")

        assertThat(write).isNotEmpty()
        assertThat(guardAt).isAtLeast(0)
        assertThat(prefsAt).isAtLeast(0)
        assertThat(setAt).isAtLeast(0)
        assertThat(prefsAt).isLessThan(guardAt)
        assertThat(setAt).isLessThan(guardAt)
        // The payload is derived from the live history, not a copy taken elsewhere.
        assertThat(write).contains("lastUsed.map")

        // Still one write per burst, still on the process-wide handler (a View-scoped deadline is
        // discarded on detach, which lost the write entirely).
        assertThat(write.substringAfter("if (saveScheduled) return"))
            .contains("MAIN_HANDLER.postDelayed(saveLastUsedRunnable, 500)")
    }

    private val srcDir = File("src/main/kotlin/tribixbite/cleverkeys")

    private fun readSource(filename: String): String {
        val file = File(srcDir, filename)
        require(file.exists()) { "Source file not found: ${file.absolutePath}" }
        return file.readText()
    }
}
