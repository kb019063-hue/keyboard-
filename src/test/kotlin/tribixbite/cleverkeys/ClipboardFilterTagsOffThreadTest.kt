package tribixbite.cleverkeys

import com.google.common.truth.Truth.assertWithMessage
import java.io.File
import org.junit.Test

/**
 * The clipboard FILTER DIALOG scanned the whole tag table on the IME thread (audit 2026-12-24).
 *
 * `ClipboardManager.showFilterDialog` built the tag section with
 * `service.getAllPinnedTags()` / `getAllTodoTags()`: a second `SELECT tags FROM <table>` over every
 * Pinned/To-do row plus a `JSONArray` parse per row, executed synchronously in the click handler
 * that opens the dialog, i.e. on the thread that draws the keyboard. That is the exact scan #203
 * moved off the IME thread for the tag panel (`ClipboardTagPanelOffThreadTest`) — the panel fixed
 * one consumer of it, and the dialog kept the other.
 *
 * The fix needs no thread hop: the rows the pane already holds were read by the same query on the
 * load thread, tags included (`getPinnedEntries`/`getTodoEntries` parse each row's tags), so the
 * dialog now derives the tag set from them (`ClipboardHistoryView.knownTags()`), folded by
 * `TagIdentity`. While the tab is still loading there are no checkboxes, and Apply must then leave
 * the tag filter untouched rather than read an empty list as "nothing selected".
 *
 * Drift test, in this repository's style for Android-side code. Runs with the project root as CWD.
 */
class ClipboardFilterTagsOffThreadTest {

    private fun source(relativePath: String): String {
        val file = File(relativePath)
        check(file.exists()) {
            "${file.path} not found — drift test must run with project root as CWD."
        }
        return file.readText()
    }

    private fun managerSource(): String =
        source("src/main/kotlin/tribixbite/cleverkeys/clipboard/ClipboardManager.kt")

    /** Everything that runs synchronously inside `showFilterDialog`, from its first line to show. */
    private fun showFilterDialogBody(): String {
        val text = managerSource()
        val start = text.indexOf("fun showFilterDialog(anchorView: View) {")
        check(start >= 0) { "showFilterDialog not found in ClipboardManager.kt — re-point this test." }
        val endMarker = "        Utils.show_dialog_on_ime(dialog, anchorView.windowToken)\n    }"
        val end = text.indexOf(endMarker, start)
        check(end > start) {
            "showFilterDialog no longer ends with show_dialog_on_ime — re-point this test."
        }
        return text.substring(start, end)
    }

    /** The bug's shape: a full-table tag scan inside the dialog-open path. */
    @Test
    fun openingTheFilterDialogDoesNotScanTheTagTables() {
        val body = showFilterDialogBody()
        assertWithMessage(
            "showFilterDialog reads the tag table again — a full scan plus a JSON parse per row, " +
                "on the IME thread, every time the funnel is tapped"
        ).that(body.contains("getAllPinnedTags")).isFalse()
        assertWithMessage(
            "showFilterDialog reads the To-do tag table on the IME thread"
        ).that(body.contains("getAllTodoTags")).isFalse()
    }

    /** …and the tags it offers come from the rows the pane already loaded. */
    @Test
    fun theDialogOffersTheLoadedRowsTags() {
        assertWithMessage("the tag section no longer derives its chips from the loaded rows")
            .that(showFilterDialogBody().contains("historyView.knownTags()")).isTrue()
    }

    /**
     * A tab that has not finished loading has no checkboxes: Apply must not read that empty list
     * and clear the filter.
     */
    @Test
    fun applyLeavesTheTagFilterAloneUntilTheCheckboxesExist() {
        val body = showFilterDialogBody()
        val marker = "// Tag filter (PINNED/TODOS)"
        val at = body.indexOf(marker)
        check(at >= 0) { "the Apply handler's tag block moved — re-point this test." }
        val block = body.substring(at, minOf(body.length, at + 600))
        assertWithMessage(
            "Apply reads the tag checkboxes unconditionally, so an Apply on a still-loading tab " +
                "clears the user's tag filter"
        ).that(block.contains("if (tagsReady) {")).isTrue()
        val gate = block.indexOf("if (tagsReady) {")
        val apply = block.indexOf("historyView.setTagFilter(")
        assertWithMessage("setTagFilter must be inside the readiness gate")
            .that(apply).isGreaterThan(gate)
    }

    /** The derivation itself stays in memory: no query, no second scan. */
    @Test
    fun knownTagsIsDerivedFromTheLoadedRows() {
        val text = source("src/main/kotlin/tribixbite/cleverkeys/clipboard/ClipboardHistoryView.kt")
        val start = text.indexOf("fun knownTags(): Set<String> =")
        check(start >= 0) { "ClipboardHistoryView.knownTags() moved — re-point this test." }
        val line = text.substring(start, text.indexOf('\n', start))
        assertWithMessage("knownTags must fold the loaded rows' tags by identity")
            .that(line.contains("TagIdentity.distinct(history")).isTrue()
        assertWithMessage("knownTags must not touch the database")
            .that(line.contains("getAll") || line.contains("rawQuery")).isFalse()
        assertWithMessage("the dialog's readiness gate needs rowsReady()")
            .that(text.contains("fun rowsReady(): Boolean = dataReady")).isTrue()
    }
}
