package tribixbite.cleverkeys

import com.google.common.truth.Truth.assertWithMessage
import java.io.File
import org.junit.Test

/**
 * The clipboard tag panel ran a full-table tag scan on the UI thread (audit 2026-12-17).
 *
 * `ClipboardTagPanel.populate` renders the tag chips for a pinned/todo entry. Its `refreshChips()`
 * helper opened with `service.getAllPinnedTags()` / `getAllTodoTags()`, which is `SELECT tags FROM
 * <table>` plus a JSON parse per row (`PinnedEntry.tagsFromJson`). That helper ran:
 *
 *  - once when the panel opened, from `ClipboardManager.showTagPanel` on the main thread, and
 *  - again after **every** chip tap and after every Add,
 *
 * i.e. the IME's UI thread did a full-table read + JSON parse per tag interaction, on a window where
 * a blocked main thread is a blocked keyboard.
 *
 * The fix keeps the scan but runs it once per panel open on `Dispatchers.IO`, then renders from an
 * in-memory set (`knownTags`) that the add/remove handlers maintain, and cancels a previous scan on
 * re-open so a late result cannot paint into another entry's panel.
 *
 * Drift test, in this repository's style for Android-side code. Runs with the project root as CWD.
 */
class ClipboardTagPanelOffThreadTest {

    private fun source(): String {
        val file = File("src/main/kotlin/tribixbite/cleverkeys/clipboard/ClipboardTagDialog.kt")
        check(file.exists()) {
            "${file.path} not found — drift test must run with project root as CWD."
        }
        return file.readText()
    }

    /**
     * The render helper plus the standalone `renderChips()` call that follows it, i.e. everything
     * that runs synchronously inside `populate`.
     */
    private fun renderPath(): String {
        val text = source()
        val start = text.indexOf("fun renderChips() {")
        check(start >= 0) { "renderChips() not found in ClipboardTagDialog.kt — re-point this test." }
        val endMarker = "\n        renderChips()\n\n        // One background scan per panel open"
        val end = text.indexOf(endMarker, start)
        check(end > start) {
            "the chip-render block no longer ends where this test expects — re-point this test."
        }
        return text.substring(start, end)
    }

    /** The bug's shape: a tag scan inside the code that runs on the UI thread. */
    @Test
    fun theUiThreadRenderPathDoesNotScanTheTagTables() {
        val render = renderPath()
        assertWithMessage(
            "the chip render path scans every row of the tag table again, on the UI thread, once " +
                "per chip tap — on an IME that blocks the keyboard, not just the panel"
        ).that(render.contains("getAllPinnedTags")).isFalse()
        assertWithMessage(
            "the chip render path scans every row of the todo table again, on the UI thread"
        ).that(render.contains("getAllTodoTags")).isFalse()
        assertWithMessage("the render path no longer drives the suggestions from the in-memory set")
            .that(render).contains("TagIdentity.suggestions(knownTags, currentTags)")
    }

    /** The scan itself still happens — once per open, on IO, behind the stale-result guard. */
    @Test
    fun theScanRunsOnceOnIoBehindAStaleResultGuard() {
        val text = source()
        assertWithMessage("the pinned-tag scan is gone, so suggestions can never load")
            .that(Regex("""getAllPinnedTags\(\)""").findAll(text).count()).isEqualTo(1)
        assertWithMessage("the todo-tag scan is gone, so suggestions can never load")
            .that(Regex("""getAllTodoTags\(\)""").findAll(text).count()).isEqualTo(1)

        val launch = text.indexOf("loadScope.launch {")
        check(launch > 0) { "loadScope.launch not found — re-point this test." }
        val cancel = text.lastIndexOf("tagLoadJob?.cancel()", launch)
        assertWithMessage(
            "a previous tag scan is no longer cancelled before a new panel load, so a late result " +
                "can paint another entry's suggestions"
        ).that(cancel).isAtLeast(0)

        val block = text.substring(launch, minOf(text.length, launch + 700))
        assertWithMessage("the tag scan no longer runs on Dispatchers.IO")
            .that(block).contains("withContext(Dispatchers.IO)")
        assertWithMessage("the scanned tags are no longer published to render from")
            .that(block).contains("knownTags = known")
        assertWithMessage("the chips are no longer re-rendered once the scan lands")
            .that(block).contains("renderChips()")
        assertWithMessage(
            "the scan scope no longer hops back to the main thread, so the render would touch views " +
                "from a worker thread"
        ).that(text).contains("SupervisorJob() + Dispatchers.Main.immediate")
    }

    /**
     * The WRITE behind a chip tap has the same cost as the scan that was moved off the UI thread
     * (2026-12-29): `setPinnedTags` / `setTodoTags` open the writable database and UPDATE a row,
     * from the chip's click handler — i.e. on the IME's main thread, once per tap and once per Add.
     * It now runs on IO, chained on the previous write so tap order still wins.
     */
    @Test
    fun theWriteBehindAChipTapRunsOnIoInTapOrder() {
        val text = source()
        val start = text.indexOf("private fun saveTags(")
        check(start >= 0) { "saveTags() not found — re-point this test." }
        val block = text.substring(start, minOf(text.length, start + 1_500))

        assertWithMessage(
            "a tag write still runs on the IME thread: a writable-database UPDATE there blocks " +
                "the keyboard, exactly like the scan this file pins"
        ).that(block).contains("withContext(Dispatchers.IO)")
        assertWithMessage("two quick chip taps can persist out of tap order")
            .that(block).contains("previous?.join()")
        assertWithMessage(
            "the tag list is no longer snapshotted at tap time, so a later tap can rewrite this " +
                "write's payload"
        ).that(block).contains("val snapshot = tags.toList()")
        assertWithMessage("the list reload that follows the write is gone")
            .that(block).contains("onSaved()")
        assertWithMessage("the write is no longer sequenced through the write queue")
            .that(block).contains("tagWriteJob = loadScope.launch {")
    }

    /**
     * Closing the panel must not cancel a write the user already saw applied optimistically — the
     * chips would then show tags the tables never received.
     */
    @Test
    fun closingThePanelDoesNotCancelAPendingTagWrite() {
        val text = source()
        val cancel = text.indexOf("fun cancelPendingLoad()")
        check(cancel >= 0) { "cancelPendingLoad() not found — re-point this test." }
        val block = text.substring(cancel, minOf(text.length, cancel + 240))

        assertWithMessage("closing the panel cancels a pending tag write")
            .that(block).doesNotContain("tagWriteJob")
    }

    /** Adding a tag must extend the in-memory set, or the new tag vanishes from suggestions. */
    @Test
    fun addingATagExtendsTheInMemorySet() {
        assertWithMessage("adding a tag no longer updates the in-memory suggestion set")
            .that(Regex("""knownTags = knownTags \+ """).findAll(source()).count()).isEqualTo(2)
    }
}
