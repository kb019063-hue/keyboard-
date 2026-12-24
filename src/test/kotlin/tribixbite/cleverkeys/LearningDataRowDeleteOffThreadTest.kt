package tribixbite.cleverkeys

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import java.io.File
import org.junit.Test

/**
 * The two learning-data browse dialogs bumped their reload counter from a background thread (audit
 * 2026-12-17).
 *
 * `LearnedPhraseBrowserDialog` and `LearnedWordBrowserDialog` delete one row at a time. Both did it
 * from a raw `Thread { }` and ended that thread with `loadKey++`, writing a Compose
 * `mutableIntStateOf` from a non-composition thread. Compose only observes such a write when it
 * happens on (or is applied to) the composition's dispatcher, so the `LaunchedEffect(loadKey)`
 * reload that follows a per-row delete did not reliably run: the row the user had just deleted
 * stayed in the dialog until it was dismissed and reopened, and the list could still offer a row
 * whose store entry was already gone.
 *
 * The same file gets this right two hundred lines above — the bulk "Forget phrases"/"Forget words"
 * paths write `refreshKey++` inside `runOnUiThread { }` — so the per-row paths were the outlier, not
 * a deliberate style.
 *
 * The fix is Android-side Compose code, so this is a drift test in the repository's usual style: the
 * delete runs on IO inside the dialog's own `rememberCoroutineScope`, and the reload counter is
 * written after that IO block returns, i.e. on the composition's dispatcher. Runs with the project
 * root as CWD.
 */
class LearningDataRowDeleteOffThreadTest {

    private fun source(): String {
        val file =
            File("src/main/kotlin/tribixbite/cleverkeys/ui/settings/sections/LearningDataSection.kt")
        check(file.exists()) { "${file.path} not found — drift test must run with project root as CWD." }
        return file.readText()
    }

    /** Body of one top-level `private fun` in the file, up to its closing brace. */
    private fun body(name: String): String {
        val text = source()
        val start = text.indexOf("private fun $name(")
        check(start >= 0) { "$name not found in LearningDataSection.kt — re-point this test." }
        val end = text.indexOf("\n}\n", start)
        check(end > start) { "$name body not terminated as expected — re-point this test." }
        return text.substring(start, end)
    }

    /** The bug's shape: a raw thread that reaches straight into composition state. */
    @Test
    fun neitherBrowseDialogStartsARawThread() {
        listOf("LearnedPhraseBrowserDialog", "LearnedWordBrowserDialog").forEach { name ->
            val body = body(name)
            assertWithMessage(
                "$name once again runs its per-row delete on a raw thread, where Compose may " +
                    "never observe the reload key and the deleted row stays on screen"
            ).that(body).doesNotContain("Thread")
            assertWithMessage("$name no longer deletes on a coroutine scope of its own")
                .that(Regex("""scope\.launch\s*\{""").findAll(body).count()).isEqualTo(1)
            assertWithMessage("$name lost its `rememberCoroutineScope()`")
                .that(Regex("""rememberCoroutineScope\(\)""").findAll(body).count()).isEqualTo(1)
        }
    }

    /** Both deletes hit the store on IO and write the key only after that block returns. */
    @Test
    fun eachDeleteReloadsFromTheCompositionDispatcher() {
        listOf("LearnedPhraseBrowserDialog", "LearnedWordBrowserDialog").forEach { name ->
            val body = body(name)
            assertWithMessage("$name writes its reload counter more than once")
                .that(Regex("""loadKey\+\+""").findAll(body).count()).isEqualTo(1)
            val reload = body.indexOf("loadKey++")
            val launch = body.lastIndexOf("scope.launch {", reload)
            val io = body.lastIndexOf("withContext(Dispatchers.IO)", reload)
            assertWithMessage("$name bumps its reload key outside a scope.launch { } block")
                .that(launch).isAtLeast(0)
            assertWithMessage(
                "$name no longer deletes on Dispatchers.IO before bumping the reload key, so the " +
                    "key write can once again race the store delete"
            ).that(io > launch && io < reload).isTrue()
        }
    }

    /** Deleting the last row must empty the list rather than leave a stale row behind. */
    @Test
    fun theReloadIsStillKeyedOnTheCounterAndTheViewsStayGated() {
        val text = source()
        assertWithMessage("the dialogs no longer reload their rows when `loadKey` changes")
            .that(Regex("""LaunchedEffect\(loadKey\)""").findAll(text).count()).isEqualTo(2)
        assertWithMessage("the phrase browser stopped rendering its empty state")
            .that(text).contains("learning_data_phrases_dialog_empty")
        assertWithMessage("the word browser stopped rendering its empty state")
            .that(text).contains("learning_data_words_dialog_empty")
    }

    /** The bulk clears, which already did this correctly, must keep doing it. */
    @Test
    fun theBulkClearsStillTouchStateOnTheUiThread() {
        assertWithMessage("a bulk clear stopped refreshing the summary on the UI thread")
            .that(Regex("""runOnUiThread\s*\{\s*refreshKey\+\+\s*\}""").findAll(source()).count())
            .isEqualTo(2)
    }
}
