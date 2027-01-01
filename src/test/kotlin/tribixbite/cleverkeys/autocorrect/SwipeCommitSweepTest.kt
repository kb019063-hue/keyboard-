package tribixbite.cleverkeys.autocorrect

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Round 89: the last `autoCorrect` caller on the commit path that bypassed the memo — the swipe
 * auto-insert (`onSuggestionSelected(..., isManualSelection = false)`) — now goes through it, and
 * goes through it **without waiting**.
 *
 * The premise this round started from needs stating precisely, because the obvious version of it is
 * wrong (see `docs/KEYBOARD-SWIPE-COMMIT-SWEEP-2026-12-17.md`): the commit's word is the decoder's
 * own output, so `autoCorrect` returns at step 1 (a word the dictionary already has is kept) in
 * microseconds — the 20–63 ms JVM / 35–249 ms CI sweep only runs for a word the dictionary lacks,
 * and that word exists only at commit, so it cannot be precomputed. What *was* wrong is narrower:
 * the call was uncached, so a word whose answer the memo already held was swept again on the main
 * thread; and it must not be given the word-boundary's two-frame wait, because a wait is only worth
 * it for a worker sweep that is about to answer the same word.
 */
class SwipeCommitSweepTest {

    private val handlerPath = "src/main/kotlin/tribixbite/cleverkeys/SuggestionHandler.kt"
    private val owner = Any()
    private val fingerprint = 11

    // ── the memo entry point the commit path uses ─────────────────────────

    @Test
    fun theSwipeCommitSweepIsMemoizedAndNeverWaits() {
        val parks = AtomicInteger()
        val memo = AutocorrectMemo(parkNanos = { parks.incrementAndGet() })
        val sweeps = AtomicInteger()

        // Cold: computes here, and does not park even though nothing is in flight.
        val first = memo.get("wuestion", owner, fingerprint) { sweeps.incrementAndGet(); "question" }
        assertThat(first).isEqualTo("question")
        assertThat(sweeps.get()).isEqualTo(1)
        assertThat(parks.get()).isEqualTo(0)

        // Warm: the same word again is the answer the memo already holds — no second sweep.
        val second = memo.get("wuestion", owner, fingerprint) { sweeps.incrementAndGet(); "unreachable" }
        assertThat(second).isEqualTo("question")
        assertThat(sweeps.get()).isEqualTo(1)
    }

    @Test
    fun anInFlightSweepIsNotWaitedForOnTheCommitPath() {
        // The prediction worker is sweeping this exact word; a word boundary would wait for it
        // (round 87). The swipe commit must not: its own sweep is a dictionary-word short-circuit,
        // cheaper than any wait, and the worker is almost never sweeping the word being committed.
        val parks = AtomicInteger()
        val memo = AutocorrectMemo(parkNanos = { parks.incrementAndGet() })
        val gate = CountDownLatch(1)
        val worker = Thread({
            memo.publishing("wuestion", owner, fingerprint) {
                gate.await(10, TimeUnit.SECONDS)
                "question"
            }
        }, "test-sweep")
        worker.isDaemon = true
        worker.start()
        waitUntil("the worker's sweep is in flight") { memo.isSweeping("wuestion", owner, fingerprint) }

        val inlineSweeps = AtomicInteger()
        val result = memo.get("wuestion", owner, fingerprint) { inlineSweeps.incrementAndGet(); "inline" }

        assertThat(result).isEqualTo("inline")
        assertThat(inlineSweeps.get()).isEqualTo(1)
        assertWithMessage("the commit path must not spend frames waiting for another word's sweep")
            .that(parks.get()).isEqualTo(0)
        // It also does not take the marker over: the worker still owns it.
        assertThat(memo.isSweeping("wuestion", owner, fingerprint)).isTrue()

        gate.countDown()
        worker.join(TimeUnit.SECONDS.toMillis(10))
        assertThat(worker.isAlive).isFalse()
    }

    @Test
    fun aColdCommitSweepDoesNotClaimTheWord() {
        // `get` is not `publishing`: a commit that sweeps here must not advertise the word as in
        // flight, or the word boundary would wait on a sweep that already finished.
        val memo = AutocorrectMemo()
        memo.get("wuestion", owner, fingerprint) { "question" }
        assertThat(memo.isSweeping("wuestion", owner, fingerprint)).isFalse()
    }

    // ── the wiring ────────────────────────────────────────────────────────

    @Test
    fun theSwipeCommitIsTheOnlyNonWaitingCaller() {
        val handler = source(handlerPath)

        // The commit's correction comes from the helper, not from a bare predictor call.
        assertThat(handler).contains(
            "var correctedWord: String? = memoizedAutoCorrectForCommitWithoutWaiting("
        )

        val swipeHelper = handler.substringAfter("private fun memoizedAutoCorrectForCommitWithoutWaiting(")
            .substringBefore("\n\n")
        assertThat(swipeHelper).contains("autocorrectMemo.get(")
        assertWithMessage("the commit path must not take the two-frame wait")
            .that(swipeHelper).doesNotContain("getReusing")

        // …and the word boundary keeps the waiting entry point (round 87), not this one.
        val boundaryHelper = handler.substringAfter("private fun memoizedAutoCorrectForCommit(")
            .substringBefore("\n\n")
        assertThat(boundaryHelper).contains("autocorrectMemo.getReusing(")

        // No caller reaches the predictor's sweep directly any more: every one goes through a memo
        // entry point, so one word's correction is computed once and shared.
        val bare = Regex("predictor\\??\\.autoCorrect\\(").findAll(handler).count()
        // get, publishing, getReusing (+ round 88's warm-up, whose sweep follows the reload hook).
        assertThat(bare).isEqualTo(4)
        assertThat(handler).doesNotContain("getWordPredictor()?.autoCorrect(")
    }

    // ── helpers ───────────────────────────────────────────────────────────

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
