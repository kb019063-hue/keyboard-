package tribixbite.cleverkeys

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test
import java.io.File

/**
 * Round 90: where the swipe capture is written, and who may say it was.
 *
 * The round started from my own note that "the swipe commit does a synchronous SQLite insert on the
 * main thread". **It does not** — both `storeSwipeData` and `performRetentionCleanup` queue their
 * work on the store's single-threaded executor, and the settings screen's `clearAllData` runs under
 * `Dispatchers.IO`. That correction matters, so the first two cases here pin it: a future edit that
 * moves a write back onto the caller's thread fails this file rather than quietly costing frames at
 * every swipe.
 *
 * What the examination did find is the opposite kind of defect — a claim made before the work could
 * be done. `MLDataCollector.collectAndStoreSwipeData` returned `true` and handed out the row's trace
 * id before the store had decided anything, and the store's own `isValid()` refusal is invisible to
 * that caller; the Swipe Playground, which skips its own row when the global path claims it stored
 * the swipe, then recorded *nothing* for a trace too short to be stored. The collector now refuses
 * first. `MLDataCollectionToggleTest` pins the behaviour; this file pins the order.
 *
 * Source scans, project root as CWD.
 */
class MlCaptureClaimTest {

    private val collector = "src/main/kotlin/tribixbite/cleverkeys/MLDataCollector.kt"
    private val store = "src/main/kotlin/tribixbite/cleverkeys/ml/SwipeMLDataStore.kt"
    private val settingsIo = "src/main/kotlin/tribixbite/cleverkeys/ui/settings/io/SettingsPrivacyDataHandlers.kt"

    @Test
    fun theStoresWritesRunOnItsOwnExecutorNotTheCallersThread() {
        val source = source(store)

        for (writer in listOf("fun storeSwipeData(", "fun storeSwipeDataBatch(", "fun relabelSwipe(", "fun performRetentionCleanup(")) {
            val body = source.substringAfter(writer).substringBefore("\n    }\n")
            assertWithMessage("$writer must queue on _executor: a write on the caller's thread is a " +
                "frame spent at a swipe commit (or a race with a queued insert)")
                .that(body).contains("_executor.execute")
        }

        // The one synchronous write API the store still has is used off the main thread.
        assertThat(source(settingsIo)).contains("withContext(Dispatchers.IO) { dataStore.clearAllData() }")
    }

    @Test
    fun theCollectorRefusesAnUnstorableTraceBeforeItClaimsIt() {
        val source = source(collector)
        val body = source.substringAfter("fun collectAndStoreSwipeData(")

        val validity = body.indexOf("if (!mlData.isValid())")
        val handedToStore = body.indexOf("mlDataStore.storeSwipeData(mlData)")
        val claimed = body.indexOf("onStored?.invoke(mlData.traceId)")

        assertWithMessage("the validity decision must exist").that(validity).isAtLeast(0)
        assertWithMessage("the trace is handed to the store").that(handedToStore).isAtLeast(0)
        assertWithMessage("the id is handed to the caller").that(claimed).isAtLeast(0)
        assertWithMessage("validity is decided BEFORE anything is claimed")
            .that(validity).isLessThan(handedToStore)
        assertWithMessage("validity is decided BEFORE the id is handed out")
            .that(validity).isLessThan(claimed)

        // …and the refusal is a refusal: it returns false rather than falling through to the claim.
        // (Sliced to the next statement, not to the next brace: the verbose log inside it owns one.)
        val branch = body.substringAfter("if (!mlData.isValid()) {")
            .substringBefore("mlDataStore.storeSwipeData(mlData)")
        assertThat(branch).contains("return false")

        // Defence in depth: the store still checks, because it is a public API with other callers.
        assertThat(source(store).substringAfter("fun storeSwipeData(").substringBefore("\n    }\n"))
            .contains("if (!data.isValid())")
    }

    @Test
    fun thePlaygroundIsOnlyToldAboutRowsTheCollectorClaimed() {
        val handler = source("src/main/kotlin/tribixbite/cleverkeys/SuggestionHandler.kt")
        val claimed = handler.indexOf("mlDataCollector.collectAndStoreSwipeData(")
        val playground = handler.indexOf("PlaygroundTraceRecorder.recordAndBroadcast(")
        assertWithMessage("the auto-insert path makes both calls").that(claimed).isAtLeast(0)
        assertThat(playground).isAtLeast(0)
        assertWithMessage("the playground skip flag comes from the collector's answer, so it must be asked first")
            .that(claimed).isLessThan(playground)
    }

    private fun source(path: String): String {
        val file = File(path)
        check(file.exists()) { "${file.path} not found — drift test must run with project root as CWD." }
        return file.readText()
    }
}
