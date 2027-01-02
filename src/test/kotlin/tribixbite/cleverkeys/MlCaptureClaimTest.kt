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
        // The arity moved in round 91 (the store now reports its outcome); the ORDER is what
        // this case is about, so match the call's head, not its full argument list.
        val handedToStore = body.indexOf("mlDataStore.storeSwipeData(mlData")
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
            .substringBefore("mlDataStore.storeSwipeData(mlData")
        assertThat(branch).contains("return false")

        // Defence in depth: the store still checks, because it is a public API with other callers.
        assertThat(source(store).substringAfter("fun storeSwipeData(").substringBefore("\n    }\n"))
            .contains("if (!data.isValid())")
    }

    @Test
    fun theStoresOutcomeIsTheOnlyTruthfulReport() {
        // The collector hands its caller's callback to the store, so the answer that arrives is the
        // store's own and nothing in between can soften it.
        val collectorBody = source(collector).substringAfter("fun collectAndStoreSwipeData(")
        assertThat(collectorBody).contains("mlDataStore.storeSwipeData(mlData, onResult)")

        val source = source(store)
        val body = source.substringAfter("fun storeSwipeData(data: SwipeMLData, onResult:")

        // A row refused before it is even queued reports false immediately.
        val refusal = body.substringBefore("_executor.execute")
        assertThat(refusal).contains("notifyStored(onResult, false)")

        // Inside the queued work, `stored` is true in exactly one place: a committed insert.
        assertWithMessage("only a committed insert may report a row")
            .that(body).contains("if (rowId != -1L) {\n                        stored = true")
        assertWithMessage("the outcome is reported after the write, inside the queued work")
            .that(body.substringAfter("} catch (e: Exception) {").substringBefore("notifyStored(onResult, stored)"))
            .contains("Log.e(TAG, \"Error storing swipe data\", e)")

        // And the callback cannot break the store's serialized writer.
        val notify = source.substringAfter("private fun notifyStored(").substringBefore("\n    }\n")
        assertThat(notify).contains("try {")
        assertThat(notify).contains("catch (e: Exception)")
    }

    @Test
    fun theRecorderLabelsOnlyWhatTheStoreAnswered() {
        val recorder = source("src/main/kotlin/tribixbite/cleverkeys/ml/PlaygroundTraceRecorder.kt")

        // The row is handed to the store WITH the callback that labels the panel…
        assertThat(recorder).contains("SwipeMLDataStore.getInstance(context).storeSwipeData(row) { stored ->")
        assertThat(recorder).contains("broadcast(PlaygroundPayload.storedAsForOutcome(stored))")
        assertWithMessage("a label may not be chosen before the store has answered")
            .that(recorder.substringBefore("storeSwipeData(row) { stored ->"))
            .doesNotContain("STORED_PLAYGROUND ")

        // …and a late answer may not relabel a panel that has moved on to a newer swipe.
        val broadcastFun = recorder.substringAfter("fun broadcast(storedAs: String) {").substringBefore("\n        }\n")
        assertThat(broadcastFun).contains("if (swipeSeq.get() != seq) return")

        // The two cases that owe no answer still label immediately: a globally stored swipe, and a
        // capture that is not storable.
        assertThat(recorder).contains("broadcast(PlaygroundPayload.STORED_GLOBAL)")
        assertThat(recorder).contains("broadcast(PlaygroundPayload.STORED_NONE)")
    }

    @Test
    fun thePlaygroundHearsTheOutcomeNotTheHandover() {
        val handler = source("src/main/kotlin/tribixbite/cleverkeys/SuggestionHandler.kt")

        // The handover is only "the store was given the trace"…
        assertThat(handler).contains("val handedToStore =")
        assertThat(handler).contains("onResult = { stored ->")
        // …and the recorder is called from the outcome, on the main thread, with what the store said.
        val outcomeBlock = handler.substringAfter("onResult = { stored ->").substringBefore("storedGlobally = stored")
        assertThat(outcomeBlock).contains("mainHandler.post {")
        assertThat(outcomeBlock).contains("PlaygroundTraceRecorder.recordAndBroadcast(")
        assertThat(handler).contains("storedGlobally = stored")

        // The synchronous call is now only the not-handed-over case, and says so.
        val syncCall = handler.substringAfter("if (!handedToStore && debugMode && !passwordField) {")
            .substringBefore("}")
        assertThat(syncCall).contains("PlaygroundTraceRecorder.recordAndBroadcast(")
        assertThat(syncCall).contains("storedGlobally = false")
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
