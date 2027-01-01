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
    fun theWarmUpConsumesAPendingDictionaryReload() {
        val handler = source(handlerPath)
        val warm = handler.substringAfter("private fun warmAutocorrectOnWorker(").substringBefore("\n\n")
        assertWithMessage("the warm-up must not use the plain sweep: the search it now precedes is " +
            "what used to consume the dictionary's reload signal")
            .that(warm).contains("predictor.autoCorrectAfterPendingReload(it)")
        assertThat(warm).doesNotContain("predictor.autoCorrect(it)")
        assertThat(warm).contains("autocorrectMemo.publishing(")
    }

    @Test
    fun theReloadAwareEntryPointIsTheSearchesOwnFirstStep() {
        val predictor = source("src/main/kotlin/tribixbite/cleverkeys/WordPredictor.kt")
        val override = predictor.substringAfter("override fun autoCorrectAfterPendingReload(")
            .substringBefore("\n    }")
        val check = override.indexOf("checkAndReload()")
        val sweep = override.indexOf("autoCorrect(typedWord)")
        assertWithMessage("the override must exist").that(check).isAtLeast(0)
        assertWithMessage("the reload must be consumed BEFORE the sweep").that(check).isLessThan(sweep)

        // The signal `checkAndReload` consumes is the same one the search consumes, once:
        assertThat(predictor).contains("private fun checkAndReload() {")
        assertThat(predictor).contains("needsReload = false")
        // …and the handler reaches it only through this one helper: the main-thread boundary asks
        // the memo, never the reload-aware sweep.
        val handler = source(handlerPath)
        assertThat(Regex("autoCorrectAfterPendingReload\\(").findAll(handler).count()).isEqualTo(1)
    }

    @Test
    fun everyPredictorWithoutADictionaryKeepsTheOldBehaviour() {
        // The interface default is the plain sweep, so a fake (and any future implementation)
        // cannot start behaving differently because a new entry point appeared — the whole
        // PredictorContractTest fake keeps returning what autoCorrect returns.
        val contract = source("src/main/kotlin/tribixbite/cleverkeys/Predictor.kt")
        assertThat(contract).contains(
            "fun autoCorrectAfterPendingReload(typedWord: String): String = autoCorrect(typedWord)"
        )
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
