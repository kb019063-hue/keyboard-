package tribixbite.cleverkeys.autocorrect

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Round 87: the word boundary reused the sweep the bar's worker was ALREADY running for the same
 * word, instead of sweeping the dictionary again on the main thread.
 *
 * The memo (`AutocorrectMemo`) was introduced so pressing space would not sweep a second time when
 * the bar had already swept the same word. That only helps when the worker got there first: type
 * faster than a sweep takes — measured 35 ms mean and 249 ms worst in
 * `docs/KEYBOARD-LATENCY-2026-11-12.md` finding 7 — and every boundary is a miss, so the main
 * thread ran the whole sweep itself while the worker was, at that instant, sweeping the identical
 * word (same word, same predictor instance, same settings: the same computation).
 *
 * The fix is a third memo entry point: [AutocorrectMemo.publishing] marks the key in flight while
 * the worker sweeps it, and [AutocorrectMemo.getReusing] — the only one the space/punctuation/Enter
 * path uses — waits for that result instead of repeating it, for at most
 * [AutocorrectMemo.REUSE_WAIT_NANOS] (two frames); when nothing is in flight, or the wait runs out,
 * it sweeps here exactly as before. The ANSWER is identical either way, so these tests are about
 * the cost: how many sweeps run, and whether the main thread ever waits on the wrong thing.
 */
class AutocorrectMemoReuseTest {

    private val owner = Any()
    private val fingerprint = 7

    /** A `publishing` sweep started on its own thread, plus the latch that lets it finish. */
    private class Sweep(val thread: Thread, val gate: CountDownLatch)

    // ── the reuse itself ──────────────────────────────────────────────────

    @Test
    fun aMemoHitIsReturnedWithoutComputingOrWaiting() {
        val parks = AtomicInteger()
        val memo = AutocorrectMemo(parkNanos = { parks.incrementAndGet() })
        memo.publishing("helo", owner, fingerprint) { "hello" }

        val inlineSweeps = AtomicInteger()
        val result = memo.getReusing("helo", owner, fingerprint, {
            inlineSweeps.incrementAndGet()
            "inline"
        })

        assertThat(result).isEqualTo("hello")
        assertThat(inlineSweeps.get()).isEqualTo(0)
        assertThat(parks.get()).isEqualTo(0)
    }

    @Test
    fun withNothingInFlightTheSweepRunsHereAtOnce() {
        val parks = AtomicInteger()
        val memo = AutocorrectMemo(parkNanos = { parks.incrementAndGet() })
        val inlineSweeps = AtomicInteger()

        val result = memo.getReusing("helo", owner, fingerprint, {
            inlineSweeps.incrementAndGet()
            "inline"
        })

        assertThat(result).isEqualTo("inline")
        assertThat(inlineSweeps.get()).isEqualTo(1)
        assertThat(parks.get()).isEqualTo(0)
    }

    /**
     * The reported case: the worker is sweeping `helo` right now (its result lands a little
     * later), and the word boundary must take that result rather than sweep the dictionary again.
     */
    @Test
    fun aRunningSweepForTheSameWordIsReusedNotRepeated() {
        val memo = AutocorrectMemo()
        val sweep = startSweep(memo, "helo", owner, fingerprint, releaseAfterMs = 200, result = "hello")

        val inlineSweeps = AtomicInteger()
        val result = memo.getReusing(
            "helo", owner, fingerprint,
            compute = {
                inlineSweeps.incrementAndGet()
                "inline"
            },
            budgetNanos = TimeUnit.SECONDS.toNanos(10),
        )

        assertThat(result).isEqualTo("hello")
        assertWithMessage("the main thread repeated a sweep it could have waited for")
            .that(inlineSweeps.get()).isEqualTo(0)
        finish(sweep)
    }

    @Test
    fun theWaitGivesUpAtTheBudgetAndSweepsHere() {
        val memo = AutocorrectMemo()
        // This sweep does not finish inside the test's budget: the wait must end, not hang.
        val sweep = startSweep(memo, "helo", owner, fingerprint, releaseAfterMs = 10_000, result = "hello")

        val budget = TimeUnit.MILLISECONDS.toNanos(20)
        val startedAt = System.nanoTime()
        val result = memo.getReusing("helo", owner, fingerprint, { "inline" }, budgetNanos = budget)
        val elapsed = System.nanoTime() - startedAt

        assertThat(result).isEqualTo("inline")
        assertWithMessage("the wait must last about the budget, not less")
            .that(elapsed).isAtLeast(budget)
        assertWithMessage("the wait must end at the budget, not with the worker's own sweep")
            .that(elapsed).isLessThan(TimeUnit.SECONDS.toNanos(2))

        finish(sweep)
    }

    // ── what must NOT be waited for ───────────────────────────────────────

    @Test
    fun aDifferentWordInFlightIsNotWaitedFor() {
        val parks = AtomicInteger()
        val memo = AutocorrectMemo(parkNanos = { parks.incrementAndGet() })
        val sweep = startSweep(memo, "other", owner, fingerprint, releaseAfterMs = 10_000, result = "another")

        val result = memo.getReusing(
            "helo", owner, fingerprint, { "inline" },
            budgetNanos = TimeUnit.SECONDS.toNanos(5),
        )

        assertThat(result).isEqualTo("inline")
        assertWithMessage("a sweep for another word cannot answer this one")
            .that(parks.get()).isEqualTo(0)

        finish(sweep)
    }

    @Test
    fun aDifferentFingerprintInFlightIsNotReused() {
        // The settings changed while the worker swept: its answer was computed under other rules.
        val parks = AtomicInteger()
        val memo = AutocorrectMemo(parkNanos = { parks.incrementAndGet() })
        val sweep = startSweep(memo, "helo", owner, fingerprint, releaseAfterMs = 10_000, result = "hello")

        val result = memo.getReusing(
            "helo", owner, fingerprint + 1, { "inline" },
            budgetNanos = TimeUnit.SECONDS.toNanos(5),
        )

        assertThat(result).isEqualTo("inline")
        assertThat(parks.get()).isEqualTo(0)

        finish(sweep)
    }

    @Test
    fun aZeroBudgetNeverWaits() {
        val parks = AtomicInteger()
        val memo = AutocorrectMemo(parkNanos = { parks.incrementAndGet() })
        val sweep = startSweep(memo, "helo", owner, fingerprint, releaseAfterMs = 10_000, result = "hello")

        val result = memo.getReusing("helo", owner, fingerprint, { "inline" }, budgetNanos = 0L)

        assertThat(result).isEqualTo("inline")
        assertThat(parks.get()).isEqualTo(0)

        finish(sweep)
    }

    @Test
    fun theBudgetIsTwoFramesAtMost() {
        // A wait longer than the frame it is trying to save is the lag it is trying to remove.
        assertThat(AutocorrectMemo.REUSE_WAIT_NANOS).isEqualTo(2L * 16_666_667L)
        assertThat(AutocorrectMemo.REUSE_SLICE_NANOS).isGreaterThan(0L)
        assertThat(AutocorrectMemo.REUSE_SLICE_NANOS).isAtMost(AutocorrectMemo.REUSE_WAIT_NANOS)
    }

    // ── the wiring: which side of the memo each caller is on ──────────────

    @Test
    fun theWordBoundaryWaitsAndTheWorkerPublishes() {
        val handler = source("src/main/kotlin/tribixbite/cleverkeys/SuggestionHandler.kt")
        val memoFile = source("src/main/kotlin/tribixbite/cleverkeys/autocorrect/SpaceCommitPreview.kt")

        // The one decision every commit path goes through asks the memo for the reusing answer…
        assertThat(handler).contains("autoCorrect = { w -> memoizedAutoCorrectForCommit(predictor, w) },")
        val commitHelper = handler.substringAfter("private fun memoizedAutoCorrectForCommit(")
            .substringBefore("\n\n")
        assertThat(commitHelper).contains("autocorrectMemo.getReusing(")
        assertThat(commitHelper).doesNotContain("autocorrectMemo.publishing(")

        // …and the worker's speculative sweep is the one that says "this key is in flight".
        val workerHelper = handler.substringAfter("private fun memoizedAutoCorrectOnWorker(")
            .substringBefore("\n\n")
        assertThat(workerHelper).contains("autocorrectMemo.publishing(")
        assertThat(workerHelper).doesNotContain("autocorrectMemo.getReusing(")

        // The bar's sweep — the one the boundary reuses — is the publishing one.
        assertThat(handler).contains(
            "memoizedAutoCorrectOnWorker(predictionCoordinator.getWordPredictor(), partial) != partial"
        )

        // The word boundary's entry point is the waiting one; two frames is what it may spend.
        assertThat(memoFile).contains("fun getReusing(")
        assertThat(memoFile).contains("fun publishing(")
        // Round 89: a non-waiting entry point exists for the swipe commit, and only there — see
        // SwipeCommitSweepTest. What must not happen is the boundary using it.
        assertThat(handler.substringAfter("private fun memoizedAutoCorrectForCommit(")
            .substringBefore("\n\n")).contains("autocorrectMemo.getReusing(")
    }

    // ── helpers ───────────────────────────────────────────────────────────

    /**
     * Starts a thread inside [AutocorrectMemo.publishing] for [word] and returns once the memo says
     * that sweep is in flight — `publishing` marks the key BEFORE it calls `compute`, so the marker
     * is visible while the sweep body runs.
     */
    private fun startSweep(
        memo: AutocorrectMemo,
        word: String,
        owner: Any,
        fingerprint: Any,
        releaseAfterMs: Long,
        result: String,
    ): Sweep {
        val gate = CountDownLatch(1)
        val thread = Thread({
            memo.publishing(word, owner, fingerprint) {
                gate.await(releaseAfterMs, TimeUnit.MILLISECONDS)
                result
            }
        }, "test-sweep-$word")
        thread.isDaemon = true
        thread.start()
        waitUntil("the sweep for '$word' is in flight") {
            memo.isSweeping(word, owner, fingerprint)
        }
        return Sweep(thread, gate)
    }

    private fun finish(sweep: Sweep) {
        sweep.gate.countDown()
        sweep.thread.join(TimeUnit.SECONDS.toMillis(10))
        assertThat(sweep.thread.isAlive).isFalse()
    }

    private fun waitUntil(what: String, condition: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (!condition()) {
            assertWithMessage("timed out waiting until $what")
                .that(System.nanoTime()).isLessThan(deadline)
            Thread.onSpinWait()
        }
    }

    private fun source(path: String): String {
        val file = File(path)
        check(file.exists()) { "${file.path} not found — drift test must run with project root as CWD." }
        return file.readText()
    }
}
