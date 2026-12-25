package tribixbite.cleverkeys

import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test
import java.io.File

/**
 * Settings must follow a value that changed somewhere else (round 15, fix 9).
 *
 * ## What was wrong
 * The keyboard writes many of these settings itself — the toolbar's incognito button, the language
 * toggle key, dragging or resizing the floating keyboard, the one-handed key — and the other
 * Settings screens write the rest. The settings screen only kept the Compose state in step for the
 * keys it had a branch for. For every other key it went on showing the OLD value after the change,
 * and the next tap on that switch wrote that old value back, undoing what the user had just done
 * somewhere else.
 *
 * ## How it is tested
 * `handlePreferenceChanged` needs a live Activity and a Compose runtime, and no test in this repo
 * runs under Robolectric (see `ImeTeardownExecutorShutdownTest`), so this pins the wiring: every
 * key in the "written elsewhere" list has a branch, and that branch assigns the Compose field it is
 * there for. A branch that is deleted, or renamed to write a different field, fails here.
 */
class SettingsFollowsChangesElsewhereTest {

    private val sourcePath = "src/main/kotlin/tribixbite/cleverkeys/ui/settings/SettingsPersistence.kt"

    /** The preference key as it appears in the source, and the Compose field that must follow it. */
    private val branches = listOf(
        Triple("\"incognito_enabled\"", "incognitoEnabled", "the toolbar's incognito button"),
        Triple("\"sound_enabled\"", "soundEnabled", "the keyboard's sound toggle"),
        Triple("FloatingConfig.PREF_ENABLED", "floatingEnabled", "dragging the keyboard out of floating"),
        Triple("FloatingConfig.PREF_WIDTH_PERCENT", "floatingWidthPercent", "resizing the floating keyboard"),
        Triple("SplitConfig.PREF_ENABLED", "splitEnabled", "the split-keyboard key"),
        Triple("OneHandedConfig.PREF_ENABLED", "oneHandedEnabled", "the one-handed key"),
        Triple("OneHandedConfig.PREF_SIDE", "oneHandedSide", "the one-handed key's side"),
        Triple("\"pref_primary_language\"", "primaryLanguage", "the language toggle key"),
        Triple("\"pref_secondary_language\"", "secondaryLanguage", "the language toggle key"),
        Triple("\"pref_primary_language_alt\"", "primaryLanguageAlt", "the language selector"),
        Triple("\"pref_secondary_language_alt\"", "secondaryLanguageAlt", "the language selector"),
        Triple("\"swipe_trail_color\"", "swipeTrailColor", "the trail colour picker"),
    )

    private fun source(): List<String> {
        val file = File(sourcePath)
        check(file.exists()) { "${file.path} not found — drift test must run with project root as CWD." }
        return file.readLines()
    }

    @Test
    fun everySettingWrittenSomewhereElseHasABranchThatFollowsIt() {
        val lines = source()

        for ((key, field, who) in branches) {
            val at = lines.indexOfFirst { it.trimStart().startsWith("$key ->") }
            assertWithMessage("no branch for $key ($who writes it)").that(at).isAtLeast(0)
            // The branch is one or two lines: the assignment may sit on the next line.
            val branch = lines.subList(at, minOf(at + 3, lines.size)).joinToString("\n")
            assertWithMessage("the $key branch must update $field, or the screen keeps the old value")
                .that(branch).contains(field)
        }
    }

    @Test
    fun theKeysAreStillTheOnesTheRestOfTheSettingsScreenUses() {
        // Guard against a rename that satisfies the test above with a stale key: the field's
        // initial value is read from the SAME key when the screen starts.
        val lines = source().joinToString("\n")
        for ((_, field, _) in branches) {
            assertWithMessage("$field is never read when the screen starts")
                .that(lines).contains("$field = prefs.getSafe")
        }
    }
}
