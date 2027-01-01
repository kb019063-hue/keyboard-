package tribixbite.cleverkeys.autocorrect

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test
import java.io.File

/**
 * Round 88: the worker's correction sweep runs BEFORE its dictionary search, so the word boundary
 * has an answer to reuse instead of paying for the sweep on the main thread.
 *
 * Round 87 taught the boundary to reuse a sweep the worker was still running; that only pays off if
 * the worker starts the sweep early. It did not: `updatePredictionsForCurrentWord` searched first
 * (the longer job) and swept last, so at the moment a space/punctuation boundary asked, the answer
 * either did not exist yet or had just been started. Moving the sweep to the head of the task puts
 * the answer in place within milliseconds of the keystroke while the search — whose result nothing
 * before the bar's post can use — runs behind it.
 *
 * Two things the move must not cost:
 *  - **the gate**: no sweep with autocorrect off and none in a terminal, exactly as before;
 *  - **the dictionary**: the sweep used to run *after* the search, and it is the search
 *    (`predictInternal` → `checkAndReload`) that consumes a pending dictionary reload. A sweep that
 *    runs first must consume it too, or a just-added / just-disabled word is judged against the
 *    previous dictionary and that wrong answer is what the boundary commits.
 *
 * Source scans, project root as CWD (the `SpaceCommitWiringTest` convention).
 */
class WarmSweepOrderingTest {

    private val handlerPath = "src/main/kotlin/tribixbite/cleverkeys/SuggestionHandler.kt"

    @Test
    fun theSweepRunsBeforeTheSearch() {
        val task = taskBody()
        val sweep = task.indexOf("warmAutocorrectOnWorker(")
        val search = task.indexOf("predictWordsWithContext(")
        assertWithMessage("the warm-up must be in the task").that(sweep).isAtLeast(0)
        assertWithMessage("the dictionary search must be in the task").that(search).isAtLeast(0)
        assertWithMessage(
            "the sweep must come FIRST: sweeping last is what left the boundary to sweep on the " +
                "main thread (round 87 could only reuse a sweep that had already started)"
        ).that(sweep).isLessThan(search)
    }

    @Test
    fun theWarmUpIsGatedExactlyLikeTheSweepItReplaces() {
        val task = taskBody()
        // The gate that stood in front of `wouldCorrect`; a warm-up without it would sweep in a
        // terminal and with autocorrect off, where the boundary never asks.
        assertThat(task).contains("if (config.autocorrectEffective && !inTerminal) {")
        val gate = task.substringAfter("if (config.autocorrectEffective && !inTerminal) {")
            .substringBefore("}")
        assertThat(gate).contains("warmAutocorrectOnWorker(predictionCoordinator.getWordPredictor(), partial)")
        // …and an interrupted task does not go on to search after paying for the sweep.
        assertThat(gate.substringAfter("warmAutocorrectOnWorker(")).contains("isInterrupted")

        // The late read is still there — it is what the post's "nothing to offer" test needs — and
        // it is now a memo hit, not a second sweep.
        val handler = source(handlerPath)
        assertThat(handler).contains(
            "memoizedAutoCorrectOnWorker(predictionCoordinator.getWordPredictor(), partial) != partial"
        )
        assertThat(handler).contains("val wouldCorrect = config.autocorrectEffective && !inTerminal &&")
    }

    @Test
    fun theWarmUpConsumesAPendingDictionaryReloadFirst() {
        val handler = source(handlerPath)
        val warm = handler.substringAfter("private fun warmAutocorrectOnWorker(").substringBefore("\n\n")
        // Ordering inside the sweep, not just presence: a reload consumed after the sweep is no
        // reload at all for the answer the boundary will commit.
        val reload = warm.indexOf("predictor.consumePendingDictionaryReload()")
        val sweep = warm.indexOf("predictor.autoCorrect(w)")
        assertWithMessage("the warm-up must consume the pending reload").that(reload).isAtLeast(0)
        assertWithMessage("the reload must be consumed BEFORE the sweep").that(sweep).isAtLeast(0)
        assertThat(reload).isLessThan(sweep)
        assertThat(warm).contains("autocorrectMemo.publishing(")
    }

    @Test
    fun theReloadHookIsTheSearchesOwnFirstStep() {
        val predictor = source("src/main/kotlin/tribixbite/cleverkeys/WordPredictor.kt")
        val override = predictor.substringAfter("override fun consumePendingDictionaryReload(")
            .substringBefore("\n    }")
        assertThat(override).contains("checkAndReload()")

        // The signal `checkAndReload` consumes is the same one the search consumes, once:
        assertThat(predictor).contains("private fun checkAndReload() {")
        assertThat(predictor).contains("needsReload = false")

        // …and the handler reaches the hook from exactly one place: the warm-up. The boundary asks
        // the memo, and nothing on the main thread consumes the dictionary signal.
        val handler = source(handlerPath)
        assertThat(Regex("consumePendingDictionaryReload\\(").findAll(handler).count()).isEqualTo(1)
    }

    @Test
    fun everyPredictorWithoutADictionaryIsUnaffected() {
        // The interface default does nothing and returns nothing, so a stand-in can neither corrupt
        // a sweep's result nor start reloading anything: a MockK `Predictor` answers this call with
        // Unit, exactly as an in-memory fake does, and the sweep it stubs still decides the word.
        val contract = source("src/main/kotlin/tribixbite/cleverkeys/Predictor.kt")
        assertThat(contract).contains("fun consumePendingDictionaryReload() = Unit")
    }

    // ── helpers ───────────────────────────────────────────────────────────

    /** The worker task of `updatePredictionsForCurrentWord`, from submission to the ready check. */
    private fun taskBody(): String {
        val handler = source(handlerPath)
        val start = handler.indexOf("// Cancel previous task if running, then submit new prediction task")
        check(start >= 0) { "the worker task's comment anchor is gone from $handlerPath" }
        val body = handler.substring(start)
        val end = body.indexOf("val prediction = result ?: return@cancelAndSubmit")
        check(end >= 0) { "the task's end anchor is gone from $handlerPath" }
        return body.substring(0, end)
    }

    private fun source(path: String): String {
        val file = File(path)
        check(file.exists()) { "${file.path} not found — drift test must run with project root as CWD." }
        return file.readText()
    }
}
