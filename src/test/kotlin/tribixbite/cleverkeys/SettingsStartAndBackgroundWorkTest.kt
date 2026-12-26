package tribixbite.cleverkeys

import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test
import java.io.File

/**
 * Two round 15 fixes that live inside the Settings activity, pinned where they are written.
 *
 *  - fix 7: importing or deleting a language pack ran on the main thread, and a large pack froze
 *    Settings while it was read from disk. Both run their work in `withContext(Dispatchers.IO)`.
 *  - fix 11: rotating the screen after another app shared a GIF pack to Settings started the same
 *    import a second time, because `onCreate` ran again with the same intent. Only the first
 *    start imports.
 *
 * Both need an Activity, a configuration change and real files to run for real, and no test in
 * this repo runs under Robolectric (see `ImeTeardownExecutorShutdownTest`). So this reads the
 * two statements, in the style of the other source pins, and fails the moment a later edit puts
 * the work back on the main thread or imports on every start.
 */
class SettingsStartAndBackgroundWorkTest {

    private fun source(path: String): String {
        val file = File(path)
        check(file.exists()) { "${file.path} not found — drift test must run with project root as CWD." }
        return file.readText()
    }

    /** The text of one top-level function, cut at the next top-level declaration. */
    private fun bodyOf(source: String, signature: String): String {
        val start = source.indexOf(signature)
        check(start >= 0) { "`$signature` not found — was the function renamed?" }
        val rest = source.substring(start + signature.length)
        val next = Regex("\\n(fun |private fun |/[*][*])").find(rest)
        return if (next == null) rest else rest.substring(0, next.range.start)
    }

    @Test
    fun importingAndDeletingALanguagePackDoTheirWorkOffTheMainThread() {
        val handlers = source("src/main/kotlin/tribixbite/cleverkeys/ui/settings/io/SettingsLanguagePackHandlers.kt")

        assertWithMessage("the import reads and unpacks the file off the main thread")
            .that(bodyOf(handlers, "fun SettingsActivity.performLanguagePackImport("))
            .contains("withContext(Dispatchers.IO) { manager.importLanguagePack(uri) }")
        assertWithMessage("the deletion removes the files off the main thread")
            .that(bodyOf(handlers, "fun SettingsActivity.deleteLanguagePack(code: String)"))
            .contains("withContext(Dispatchers.IO) { manager.deletePack(code) }")
    }

    @Test
    fun thePerformanceStatisticsExportWritesOffTheMainThread() {
        // Round 18: the export opened the file and wrote it on the main thread, so a slow or
        // full store froze Settings while it ran.
        val handlers = source("src/main/kotlin/tribixbite/cleverkeys/ui/settings/io/SettingsPrivacyDataHandlers.kt")
        val body = bodyOf(handlers, "fun SettingsActivity.performPerfStatsExport(uri: Uri)")

        assertWithMessage("the file work must be handed to the IO dispatcher")
            .that(body).contains("withContext(Dispatchers.IO) {")
        assertWithMessage("and the export must still be inside it")
            .that(body).contains("contentResolver.openForExport(uri)")
        val io = body.substring(body.indexOf("withContext(Dispatchers.IO) {"))
        assertWithMessage("the toast is shown after the write, on the main thread again")
            .that(io.indexOf("privacy_perf_stats_exported")).isGreaterThan(io.indexOf("writer.write"))
    }

    @Test
    fun onlyTheFirstStartOfSettingsImportsASharedGifPack() {
        val activity = source("src/main/kotlin/tribixbite/cleverkeys/activities/SettingsActivity.kt")

        val call = "handleGifPackShareIntent(intent)"
        val lines = activity.lines()
        val calls = lines.indices.filter { lines[it].contains(call) }
        assertWithMessage("the shared-pack import is called from onCreate and from onNewIntent")
            .that(calls).hasSize(2)

        for (at in calls) {
            val line = lines[at]
            // The nearest declaration above the call.
            val owner = lines.subList(0, at).lastOrNull { it.contains("override fun ") }.orEmpty().trim()
            if (owner.contains("fun onNewIntent(")) {
                assertWithMessage("a NEW intent that arrives while Settings is alive is imported: $line")
                    .that(owner).contains("fun onNewIntent(intent: Intent)")
            } else {
                assertWithMessage("the import in onCreate runs only when the activity was not recreated: $line")
                    .that(line).contains("if (savedInstanceState == null) $call")
            }
        }
    }
}
