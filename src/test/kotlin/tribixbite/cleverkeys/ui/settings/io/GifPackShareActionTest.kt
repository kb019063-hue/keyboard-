package tribixbite.cleverkeys.ui.settings.io

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import java.io.File
import org.junit.Test

/**
 * A shared GIF pack was imported again on every configuration change (audit 2026-12-17).
 *
 * `SettingsActivity.onCreate` called `handleGifPackShareIntent(intent)` unconditionally. `onCreate`
 * runs again after every configuration change — rotation, dark mode, font size, split screen — and
 * Android re-delivers the SAME creation intent, so each of those re-ran `performGifPackImport` on
 * the ZIP the user had shared: an installed pack re-opened the "already installed — replace?"
 * dialog on every rotation, and a rotation during a running import started a second one over a
 * file the first was still reading.
 *
 * `GifPackShareAction` decides this without Android types; the wiring assertions below keep the
 * activity from going back to an unguarded call. Runs with the project root as CWD.
 */
class GifPackShareActionTest {

    private fun read(path: String): String {
        val file = File(path)
        check(file.exists()) { "${file.path} not found — drift test must run with project root as CWD." }
        return file.readText()
    }

    /** A fresh start from a share sheet is the one time the share must be consumed. */
    @Test
    fun aPackShareOnAFreshStartIsConsumed() {
        for (action in listOf(GifPackShareAction.SEND, GifPackShareAction.VIEW)) {
            assertWithMessage("action=$action")
                .that(GifPackShareAction.mayConsume(isRecreated = false, action = action))
                .isTrue()
        }
    }

    /** The bug: a re-created activity replayed a share that had already been imported. */
    @Test
    fun aRecreatedActivityDoesNotReplayTheShare() {
        for (action in listOf(GifPackShareAction.SEND, GifPackShareAction.VIEW)) {
            assertWithMessage("action=$action must not be consumed again after a configuration change")
                .that(GifPackShareAction.mayConsume(isRecreated = true, action = action))
                .isFalse()
        }
    }

    /** The launcher entry point and anything else are not shares. */
    @Test
    fun otherActionsAreNotPackShares() {
        for (action in listOf(null, "", "android.intent.action.MAIN")) {
            assertWithMessage("action=$action")
                .that(GifPackShareAction.mayConsume(isRecreated = false, action = action))
                .isFalse()
        }
        assertThat(GifPackShareAction.isPackShare("android.intent.action.SEND")).isTrue()
        assertThat(GifPackShareAction.isPackShare("android.intent.action.VIEW")).isTrue()
        assertThat(GifPackShareAction.isPackShare("android.intent.action.MAIN")).isFalse()
    }

    /**
     * The wiring: `onCreate` must ask the policy before handling the share, and `onNewIntent` must
     * keep handling a share that arrives while the screen is already open (the hot path the guard
     * must not disable).
     */
    @Test
    fun onCreateAsksThePolicyAndOnNewIntentStillHandlesLiveShares() {
        val source = read("src/main/kotlin/tribixbite/cleverkeys/activities/SettingsActivity.kt")
        val createSlice = source.substringAfter("override fun onCreate(")
            .substringBefore("override fun onNewIntent(")
        val flatCreate = createSlice.replace(Regex("\\s+"), " ")
        assertWithMessage(
            "onCreate no longer guards the share intent — a rotation will re-import the pack"
        ).that(flatCreate).contains(
            "if (GifPackShareAction.mayConsume( isRecreated = savedInstanceState != null, " +
                "action = intent?.action ) ) { handleGifPackShareIntent(intent) }"
        )

        val newIntentSlice = source.substringAfter("override fun onNewIntent(")
        assertWithMessage("onNewIntent stopped handling a share that arrives while settings is open")
            .that(newIntentSlice).contains("handleGifPackShareIntent(intent)")
    }
}
