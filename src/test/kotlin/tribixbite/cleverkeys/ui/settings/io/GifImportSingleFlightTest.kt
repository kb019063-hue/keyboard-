package tribixbite.cleverkeys.ui.settings.io

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import java.io.File
import org.junit.Test

/**
 * Two GIF pack imports could run at once (audit 2026-12-17, the day after round 16 fixed the
 * space check and the partial-file clean-up).
 *
 * `performGifPackImport` set `gifImportInProgress = true` and never read it. The only reader was
 * `GifPanelSection`, which disables its button — so the section's own entry point was guarded by
 * the UI and nothing else was. The two share entry points (`onCreate` for a fresh share,
 * `onNewIntent` for one arriving while the screen is open) called it unconditionally, so sharing a
 * second pack while the first was still unpacking started a second run over the same packs
 * directory: step 5 of `GifPackManager.importPackFromUri` removes an installed pack before copying
 * the new one, so an interleaved pair can leave neither, and the first run's `finally` cleared the
 * flag under the second — re-enabling a third start while two were going.
 *
 * The guard is a few lines of Android-side state, so this is a drift test in the repository's
 * established style: it keeps the guard at the top of the function, keeps it the only way the flag
 * can be set, and keeps the share handler going through it. Runs with the project root as CWD.
 */
class GifImportSingleFlightTest {

    private fun handlerSource(): String {
        val file = File("src/main/kotlin/tribixbite/cleverkeys/ui/settings/io/SettingsGifHandlers.kt")
        check(file.exists()) { "${file.path} not found — drift test must run with project root as CWD." }
        return file.readText()
    }

    private fun importBody(): String {
        val flat = handlerSource().replace(Regex("\\s+"), " ")
        return flat.substringAfter("internal fun SettingsActivity.performGifPackImport(")
            .substringBefore("internal fun SettingsActivity.performGifRemovePack(")
    }

    /** The guard has to come first: after `gifImportInProgress = true` it would never fire. */
    @Test
    fun theGuardComesBeforeTheFlagIsSet() {
        val body = importBody()
        val guard = body.indexOf("if (gifImportInProgress)")
        val set = body.indexOf("gifImportInProgress = true")
        assertWithMessage("performGifPackImport no longer refuses to start a second run")
            .that(guard).isAtLeast(0)
        assertWithMessage("the guard sits after the flag is set, so it can never see a running import")
            .that(guard).isLessThan(set)
        assertThat(body.indexOf("return }")).isGreaterThan(guard)
    }

    /** One assignment, and it is the guarded one — a second start must not slip past. */
    @Test
    fun theFlagIsSetOnlyOnceAndClearedInFinally() {
        val body = importBody()
        assertThat(Regex("gifImportInProgress = true").findAll(body).count()).isEqualTo(1)
        assertThat(body).contains("finally")
        assertThat(body).contains("gifImportInProgress = false")
    }

    /** A share is the unguarded entry point: it must go through the guarded function. */
    @Test
    fun theShareHandlerGoesThroughTheGuardedEntryPoint() {
        val flat = handlerSource().replace(Regex("\\s+"), " ")
        val share = flat.substringAfter("internal fun SettingsActivity.handleGifPackShareIntent(")
            .substringBefore("// GIF pack management methods")
        assertWithMessage("the share handler stopped calling performGifPackImport")
            .that(share).contains("performGifPackImport(uri)")
        assertWithMessage("the share handler started importing without the single-flight guard")
            .that(share).doesNotContain("importPackFromUri")
    }
}
