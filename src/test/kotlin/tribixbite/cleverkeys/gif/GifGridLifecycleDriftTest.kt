package tribixbite.cleverkeys.gif

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.io.File

/**
 * Drift guard for the GIF grid's lifetime.
 *
 * Every GIF-pane visit builds a fresh `GifGridManager`, and each one owns a coroutine scope plus a
 * Coil `ImageLoader` (a 32 MB memory cache and its own dispatcher/threads) — see its `destroy()`.
 * `destroy()` used to have **no caller anywhere in the tree**: closing the pane (the ✕ button, a
 * GIF tap, switching to another pane, the IME being torn down) only dropped the local reference, so
 * the IME process — which the system deliberately keeps alive for the keyboard — accumulated one
 * image cache and one loader's threads per visit until the process was killed.
 *
 * These assertions pin the three halves of the fix, because none of them is reachable from a JVM
 * test (Android views + a live Coil loader):
 *
 *   1. the grid still has a real [GifGridManager.destroy] that cancels the scope and shuts the
 *      loader down,
 *   2. `KeyboardReceiver` keeps the live grid in a field, assigns it where the grid is created and
 *      releases it on every teardown path (pane closed/switched/evicted, and `destroy()`),
 *   3. the *tap* path's usage write does not ride the grid's scope — releasing the grid on close
 *      happens in the same frame as the tap, and a write launched on the cancelled scope would be
 *      dropped, so the GIF would never appear in Recently used.
 *
 * Runs with the project root as CWD (same convention as `TestRunnerListDriftTest`).
 */
class GifGridLifecycleDriftTest {

    private fun source(relativePath: String): String {
        val file = File(relativePath)
        check(file.exists()) {
            "$relativePath not found at ${file.absolutePath} — drift test must run with project root as CWD."
        }
        return file.readText()
    }

    private val grid by lazy { source("src/main/kotlin/tribixbite/cleverkeys/gif/GifGridView.kt") }
    private val receiver by lazy { source("src/main/kotlin/tribixbite/cleverkeys/KeyboardReceiver.kt") }

    // Strips `//` line comments so a documented call cannot satisfy a code assertion.
    private fun code(text: String): String =
        text.lines().joinToString("\n") { line ->
            val idx = line.indexOf("//")
            // Don't treat "://" inside a string as a comment start.
            if (idx >= 0 && !line.substring(0, idx).contains("\"://")) line.substring(0, idx) else line
        }

    @Test
    fun destroyStillReleasesTheScopeAndTheLoader() {
        val body = code(grid)
        assertThat(body).contains("fun destroy()")
        assertThat(body).contains("scope.cancel()")
        assertThat(body).contains("imageLoader.shutdown()")
    }

    @Test
    fun theReceiverOwnsTheLiveGridInAField() {
        assertThat(code(receiver))
            .contains("private var gifGridManager: GifGridManager? = null")
    }

    @Test
    fun creatingAGridAssignsTheFieldRightAfterConstruction() {
        val lines = code(receiver).lines()
        val construction = lines.indexOfFirst { it.contains("GifGridManager(context") }
        assertThat(construction).isAtLeast(0)
        // The next assignment of the field must follow the construction, not precede it.
        val assignment = lines.indexOfFirst { it.trim() == "gifGridManager = gifGrid" }
        assertThat(assignment).isGreaterThan(construction)
    }

    @Test
    fun releasingTheGridDestroysItAndClearsTheField() {
        val lines = code(receiver).lines()
        val start = lines.indexOfFirst { it.contains("private fun releaseGifGrid()") }
        assertThat(start).isAtLeast(0)
        val body = lines.drop(start).takeWhile { it.trim() != "}" }.joinToString("\n")
        assertThat(body).contains("grid.destroy()")
        assertThat(body).contains("gifGridManager = null")
    }

    @Test
    fun everyPaneTeardownReleasesTheGrid() {
        val lines = code(receiver).lines()

        // a) closeCurrentPaneRoutingState() — the ✕ button, a GIF tap, a pane switch, closeOpenPane().
        val routing = lines.indexOfFirst { it.contains("private fun closeCurrentPaneRoutingState()") }
        assertThat(routing).isAtLeast(0)
        val routingBody = lines.drop(routing).takeWhile { it.trim() != "}" }.joinToString("\n")
        assertThat(routingBody).contains("releaseGifGrid()")

        // b) KeyboardReceiver.destroy() — IME teardown.
        val destroy = lines.indexOfFirst { it.contains("fun destroy() {") }
        assertThat(destroy).isAtLeast(0)
        val destroyBody = lines.drop(destroy).takeWhile { it.trim() != "}" }.joinToString("\n")
        assertThat(destroyBody).contains("releaseGifGrid()")
    }

    @Test
    fun aRepeatedOpenReleasesThePreviousGridFirst() {
        val lines = code(receiver).lines()
        val construction = lines.indexOfFirst { it.contains("GifGridManager(context") }
        assertThat(construction).isAtLeast(0)
        // Walk back to the statement that starts this build and look for the eviction.
        val window = lines.subList(maxOf(0, construction - 12), construction).joinToString("\n")
        assertThat(window).contains("releaseGifGrid()")
    }

    @Test
    fun theTapPathUsageWriteDoesNotRideTheGridScope() {
        val body = code(grid)
        assertThat(body).contains("usageWriteScope.launch { database.recordGifUsage(gif.id) }")
        // The view-owned scope must not carry the write: releasing the grid would cancel it.
        // (Word boundary: `usageWriteScope.launch` must not count as `scope.launch`.)
        assertThat(Regex("""(?<![A-Za-z])scope\.launch \{ database\.recordGifUsage""").containsMatchIn(body))
            .isFalse()
    }

    @Test
    fun theDetachedWriteScopeKeepsACrashGuard() {
        val lines = code(grid).lines()
        val start = lines.indexOfFirst { it.contains("private val usageWriteScope") }
        assertThat(start).isAtLeast(0)
        // The initializer spans several lines (guard, then the scope); read the whole statement.
        val decl = lines.drop(start).take(12).joinToString("\n")
        assertThat(decl).contains("CoroutineScope(")
        // An unguarded root coroutine exception kills the IME process (Audit E-1).
        assertThat(decl).contains("CoroutineExceptionHandler")
        assertThat(decl).contains("SupervisorJob()")
    }
}
