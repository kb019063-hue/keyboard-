package tribixbite.cleverkeys

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import java.io.File
import org.junit.Test

/**
 * The Privacy section ran the collected-data statistics query on the main thread (audit
 * 2026-12-17).
 *
 * The counts above the Export/Delete buttons came from
 * `remember(collectedRefreshKey) { SwipeMLDataStore.getStatistics() }` — a composition-time call,
 * i.e. on the main thread, for a function that makes three passes over the swipe table
 * (`COUNT(*)`, `GROUP BY source`, `COUNT(DISTINCT target_word)`), on a table whose rows carry JSON
 * trace blobs. The learned-data counts 180 lines above already load through
 * `LaunchedEffect(learnedRefreshKey)` + `withContext(Dispatchers.IO)`, and
 * `loadCollectedDataPage` was fixed for the same query with the note "the reads below ran on the
 * main thread … none of them is small"; this one was missed.
 *
 * The fix is Android-side Compose code, so this is a drift test in the repository's usual style:
 * the synchronous `remember` keyed on the refresh counter must not come back, the read must be in a
 * `LaunchedEffect` that is on `Dispatchers.IO`, and Delete must still bump the key so the block
 * re-reads. Runs with the project root as CWD.
 */
class PrivacyCollectedStatsOffThreadTest {

    private fun source(): String {
        val file = File("src/main/kotlin/tribixbite/cleverkeys/ui/settings/sections/PrivacySection.kt")
        check(file.exists()) { "${file.path} not found — drift test must run with project root as CWD." }
        return file.readText()
    }

    /** The bug's shape: `remember(collectedRefreshKey) { …getStatistics() }` in composition. */
    @Test
    fun theStatisticsAreNotReadInARememberBlock() {
        val text = source()
        assertWithMessage("the collected-data statistics are once again read during composition")
            .that(text).doesNotContain("remember(collectedRefreshKey)")
        assertWithMessage("the statistics are no longer loaded from a LaunchedEffect")
            .that(text).contains("LaunchedEffect(collectedRefreshKey)")
    }

    /** The read sits inside the `LaunchedEffect`, wrapped in `withContext(Dispatchers.IO)`. */
    @Test
    fun everyStatisticsReadIsOnTheIoDispatcher() {
        val text = source()
        assertWithMessage("the section no longer reads the collected-data statistics at all")
            .that(text).contains("getStatistics()")
        val block = text.substringAfter("LaunchedEffect(collectedRefreshKey)")
            .substringBefore("val stats = collectedStats")
        assertWithMessage("the statistics read is no longer inside the LaunchedEffect")
            .that(block).contains("getStatistics()")
        assertWithMessage("the statistics read is not on Dispatchers.IO")
            .that(block).contains("withContext(Dispatchers.IO)")
        assertWithMessage("the IO dispatcher is used after the read, not around it")
            .that(block.indexOf("withContext(Dispatchers.IO)"))
            .isLessThan(block.indexOf("getStatistics()"))
    }

    /** Deleting must still re-run the load — the refresh counter is the only trigger. */
    @Test
    fun deletingStillRefreshesTheBlock() {
        assertThat(source()).contains("deleteCollectedData { collectedRefreshKey++ }")
    }
}
