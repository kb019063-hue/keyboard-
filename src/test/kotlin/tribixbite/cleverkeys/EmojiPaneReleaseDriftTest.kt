package tribixbite.cleverkeys

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.io.File

/**
 * Drift guard for the emoji pane's lifetime.
 *
 * `EmojiSearchManager` is a **service-lifetime singleton** (#41 v5: it persists across
 * `onStartInputView` calls), and `initialize(pane)` binds it to whichever pane was just inflated.
 * The pane is inflated fresh on every open and removed on every close, but closing released
 * nothing: `onPaneClosed()` cleared the search text and left all six view references in place, so
 * the singleton kept the closed pane's whole detached tree — the `EmojiGridView` and its adapter,
 * the search `EditText`, the buttons, the no-results view — reachable until the pane was opened
 * again or the process died. `isInitialized` also kept claiming a live pane, so a late
 * `onEmojiInserted()` could re-enable search routing onto a field that was no longer on screen.
 *
 * `cleanup()`, written for exactly this, had **no caller anywhere in the tree** — not from the pane
 * close, not from the IME teardown.
 *
 * These are Android views, so the invariant is pinned as a source scan: every view the manager
 * binds must be released, the release must happen on close, and the next `initialize` must re-arm
 * it (or closing would break reopening).
 *
 * Runs with the project root as CWD (same convention as `TestRunnerListDriftTest`).
 */
class EmojiPaneReleaseDriftTest {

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

    private val manager by lazy { code(source("src/main/kotlin/tribixbite/cleverkeys/emoji/EmojiSearchManager.kt")) }
    private val receiver by lazy { code(source("src/main/kotlin/tribixbite/cleverkeys/KeyboardReceiver.kt")) }

    /** The manager's view references — every one of these must be released. */
    private val viewFields = listOf(
        "searchInput", "clearButton", "closeButton", "noResultsView", "emojiGrid", "groupButtonsBar",
    )

    /**
     * Body of the member whose declaration line contains [needle], bounded at member indentation
     * (`    }`) — a nested block's closing brace is deeper and must not end it.
     */
    private fun memberBody(text: String, needle: String): String {
        val lines = text.lines()
        val start = lines.indexOfFirst { it.contains(needle) }
        assertThat(start).isAtLeast(0)
        return lines.drop(start).takeWhile { it != "    }" }.joinToString("\n")
    }

    @Test
    fun theReleaseDropsEveryViewTheManagerBinds() {
        val release = memberBody(manager, "private fun releasePaneViews()")

        for (field in viewFields) {
            assertThat(release).contains("$field = null")
        }
        // The watcher goes with the field it was added to.
        assertThat(release).contains("removeTextChangedListener")
        // A released manager must not claim a live pane (onEmojiInserted keys its routing off this).
        assertThat(release).contains("isInitialized = false")
    }

    @Test
    fun closingThePaneReleasesItsViews() {
        val closed = memberBody(manager, "fun onPaneClosed()")

        assertThat(closed).contains("releasePaneViews()")
        // …and the routing flag is still cleared first: isEmojiPaneOpen() must be false at once.
        assertThat(closed).contains("searchActive = false")
    }

    @Test
    fun theNextOpenRebindsEverythingTheCloseReleased() {
        // If initialize() stopped binding a field, closing the pane would break reopening silently.
        val initialize = memberBody(manager, "fun initialize(emojiPane: ViewGroup)")

        for (field in viewFields) {
            assertThat(initialize).contains("$field = emojiPane.findViewById(")
        }
        assertThat(initialize).contains("isInitialized = true")
        assertThat(initialize).contains("setupTextWatcher()")
    }

    @Test
    fun cleanupDelegatesInsteadOfKeepingASecondFieldList() {
        val cleanup = memberBody(manager, "fun cleanup()")

        assertThat(cleanup).contains("releasePaneViews()")
        // One list of references to release, not two that can drift apart.
        for (field in viewFields) {
            assertThat(cleanup).doesNotContain("$field = null")
        }
        // IME teardown also drops the callbacks that capture the receiver.
        assertThat(cleanup).contains("onCloseCallback = null")
        assertThat(cleanup).contains("onBrowseCallback = null")
    }

    @Test
    fun openingAPaneIsGuardedByInitialization() {
        val opened = memberBody(manager, "fun onPaneOpened(")

        assertThat(opened).contains("if (!isInitialized)")
        assertThat(opened).contains("searchActive = true")
    }

    @Test
    fun imeTeardownCleansTheManagerUp() {
        val destroy = memberBody(receiver, "fun destroy()")

        // cleanup() had no caller at all before this; without it the last pane survives the IME view.
        assertThat(destroy).contains("emojiSearchManager?.cleanup()")
        // The other process-lifetime resources released by this method stay released together.
        assertThat(destroy).contains("dictationController?.destroy()")
        assertThat(destroy).contains("releaseGifGrid()")
    }
}
