package tribixbite.cleverkeys.gif

import com.google.common.truth.Truth.assertThat
import org.junit.Before
import org.junit.Test
import java.io.File

/**
 * Guards [GifPackChangeSignal] and its wiring.
 *
 * The defect: the GIF pane loads its tiles once, on open. Pack import and removal run in Settings —
 * the same process — and delete both the rows and the thumbnail/full files, but nothing told the
 * live grid. Removing a pack while its category was on screen left the removed pack's tiles in
 * the grid: their thumbnails were gone, and a tap fell back to a URL text commit or "GIF media
 * unavailable" for a tile the user could still see. An installed pack was invisible the same way
 * until the pane was reopened. The IME keeps its view around while Settings is in front, so this
 * is what the user got when they came back to the text field.
 *
 * The signal's own contract is tested directly; the wiring (who publishes, who subscribes, and
 * that the subscription is released with the grid) is pinned as a source drift check, since a JVM
 * test cannot hold a live Android grid.
 *
 * Runs with the project root as CWD (same convention as `TestRunnerListDriftTest`).
 */
class GifPackChangeSignalTest {

    @Before
    fun resetSignal() {
        GifPackChangeSignal.reset()
    }

    private fun source(relativePath: String): String {
        val file = File(relativePath)
        check(file.exists()) {
            "$relativePath not found at ${file.absolutePath} — drift test must run with project root as CWD."
        }
        return file.readText()
    }

    /** Strips `//` line comments so a documented call cannot satisfy a code assertion. */
    private fun code(text: String): String =
        text.lines().joinToString("\n") { line ->
            val idx = line.indexOf("//")
            if (idx >= 0 && !line.substring(0, idx).contains("\"://")) line.substring(0, idx) else line
        }

    // ── the signal ───────────────────────────────────────────────────────────

    @Test
    fun publishingWithNoListenersReportsNoFailures() {
        assertThat(GifPackChangeSignal.publish()).isEqualTo(0)
        assertThat(GifPackChangeSignal.listenerCount()).isEqualTo(0)
    }

    @Test
    fun aSubscribedListenerIsCalledOncePerPublish() {
        var calls = 0
        GifPackChangeSignal.subscribe { calls++ }

        assertThat(GifPackChangeSignal.listenerCount()).isEqualTo(1)
        assertThat(GifPackChangeSignal.publish()).isEqualTo(0)
        assertThat(calls).isEqualTo(1)
        assertThat(GifPackChangeSignal.publish()).isEqualTo(0)
        assertThat(calls).isEqualTo(2)
    }

    @Test
    fun unsubscribingStopsNotificationsAndIsIdempotent() {
        var calls = 0
        val unsubscribe = GifPackChangeSignal.subscribe { calls++ }
        GifPackChangeSignal.publish()
        assertThat(calls).isEqualTo(1)

        unsubscribe()
        unsubscribe() // a second release must not throw or unregister somebody else
        GifPackChangeSignal.publish()

        assertThat(calls).isEqualTo(1)
        assertThat(GifPackChangeSignal.listenerCount()).isEqualTo(0)
    }

    @Test
    fun unsubscribingOneCallbackLeavesAnotherRegistered() {
        var first = 0
        var second = 0
        val unsubscribeFirst = GifPackChangeSignal.subscribe { first++ }
        GifPackChangeSignal.subscribe { second++ }

        unsubscribeFirst()
        GifPackChangeSignal.publish()

        assertThat(first).isEqualTo(0)
        assertThat(second).isEqualTo(1)
        assertThat(GifPackChangeSignal.listenerCount()).isEqualTo(1)
    }

    @Test
    fun releasingACallbackDropsEveryRegistrationOfIt() {
        // A double subscribe of the same instance is the shape a missed unsubscribe leaves behind;
        // releasing it must not leave a second registration firing forever.
        var calls = 0
        val listener: () -> Unit = { calls++ }
        GifPackChangeSignal.subscribe(listener)
        val unsubscribe = GifPackChangeSignal.subscribe(listener)
        assertThat(GifPackChangeSignal.listenerCount()).isEqualTo(2)

        unsubscribe()
        GifPackChangeSignal.publish()

        assertThat(calls).isEqualTo(0)
        assertThat(GifPackChangeSignal.listenerCount()).isEqualTo(0)
    }

    @Test
    fun aListenerThatUnsubscribesDuringPublishDoesNotSkipSiblings() {
        // Publish runs over a snapshot: closing the pane mid-publish must not swallow the
        // notification of a grid that is still on screen.
        var secondCalls = 0
        lateinit var unsubscribeSecond: () -> Unit
        GifPackChangeSignal.subscribe { unsubscribeSecond() }
        unsubscribeSecond = GifPackChangeSignal.subscribe { secondCalls++ }

        assertThat(GifPackChangeSignal.publish()).isEqualTo(0)
        assertThat(secondCalls).isEqualTo(1)

        // …and the unsubscription still took effect for the next publish.
        GifPackChangeSignal.publish()
        assertThat(secondCalls).isEqualTo(1)
    }

    @Test
    fun aThrowingListenerIsIsolatedAndCounted() {
        var healthyCalls = 0
        GifPackChangeSignal.subscribe { throw IllegalStateException("listener exploded") }
        GifPackChangeSignal.subscribe { healthyCalls++ }

        val failures = GifPackChangeSignal.publish()

        assertThat(failures).isEqualTo(1)
        assertThat(healthyCalls).isEqualTo(1)
        assertThat(GifPackChangeSignal.lastFailure).isInstanceOf(IllegalStateException::class.java)
    }

    @Test
    fun resetDropsEveryRegistrationAndTheLastFailure() {
        GifPackChangeSignal.subscribe { throw RuntimeException("boom") }
        GifPackChangeSignal.publish()

        GifPackChangeSignal.reset()

        assertThat(GifPackChangeSignal.listenerCount()).isEqualTo(0)
        assertThat(GifPackChangeSignal.lastFailure).isNull()
        assertThat(GifPackChangeSignal.publish()).isEqualTo(0)
    }

    // ── the wiring ───────────────────────────────────────────────────────────

    @Test
    fun everyPackMutatorPublishesTheChange() {
        val lines = code(source("src/main/kotlin/tribixbite/cleverkeys/gif/GifPackManager.kt")).lines()

        fun functionBodyContaining(needle: String): String {
            val start = lines.indexOfFirst { it.contains("fun $needle") }
            check(start >= 0) { "GifPackManager: fun $needle not found" }
            // Up to the next member declaration at the same indentation level.
            val end = lines.drop(start + 1).indexOfFirst {
                it.startsWith("    /**") || it.startsWith("    suspend fun ") ||
                    it.startsWith("    fun ") || it.startsWith("    private ") ||
                    it == "    }"
            }
            return lines.subList(start, if (end < 0) lines.size else start + 1 + end).joinToString("\n")
        }

        // Removal is the defect; installation is the same signal's other direction.
        assertThat(functionBodyContaining("removePack(")).contains("publishPackChange(")
        assertThat(functionBodyContaining("removeAll()")).contains("publishPackChange(")
        // Round 78 split the import into the locking entry point and the body it runs under the
        // lock. The publish lives in the body, and the entry point must still be the only way in —
        // otherwise an edit could mutate a pack without publishing, which is the defect above.
        assertThat(functionBodyContaining("importPackLocked(")).contains("publishPackChange(")
        assertThat(functionBodyContaining("importPackFromUri("))
            .contains("importLock.withLock { importPackLocked(")
        // The publisher must actually publish (and report, not rethrow, a bad listener).
        assertThat(functionBodyContaining("publishPackChange(")).contains("GifPackChangeSignal.publish()")
    }

    @Test
    fun theLiveGridSubscribesAndReleasesTheSubscription() {
        val lines = code(source("src/main/kotlin/tribixbite/cleverkeys/gif/GifGridView.kt")).lines()

        val subscribe = lines.indexOfFirst {
            it.contains("unsubscribePackChanges = GifPackChangeSignal.subscribe")
        }
        assertThat(subscribe).isAtLeast(0)

        // The reload must hop onto the grid's main-confined scope: publish arrives from Settings'
        // IO thread, and the load gate is main-thread-confined.
        val refresh = lines.indexOfFirst { it.contains("private fun refreshAfterPackChange()") }
        assertThat(refresh).isAtLeast(0)
        val refreshBody = lines.drop(refresh).takeWhile { it.trim() != "}" }.joinToString("\n")
        assertThat(refreshBody).contains("scope.launch")
        // A shrunk pack set must not leave pagination pointing past the end, and a search must
        // re-run through its own path (which owns the result count).
        assertThat(refreshBody).contains("currentPage = 0")
        assertThat(refreshBody).contains("search(currentSearchQuery)")
        assertThat(refreshBody).contains("setCategory(currentCategory)")

        // The subscription dies with the grid, or the signal pins every closed grid forever.
        val destroy = lines.indexOfFirst { it.contains("fun destroy()") }
        assertThat(destroy).isAtLeast(0)
        val destroyBody = lines.drop(destroy).takeWhile { it.trim() != "}" }.joinToString("\n")
        assertThat(destroyBody).contains("unsubscribePackChanges?.invoke()")
        assertThat(destroyBody.indexOf("unsubscribePackChanges"))
            .isLessThan(destroyBody.indexOf("scope.cancel()"))
    }
}
