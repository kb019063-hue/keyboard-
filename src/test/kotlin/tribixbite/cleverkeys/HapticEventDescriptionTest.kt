package tribixbite.cleverkeys

import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test
import java.io.File

/**
 * The per-event haptic switches named only one of the gestures they silence — audit 2026-12-17.
 *
 * These are *event* toggles, not gesture toggles, but the descriptions read as gesture toggles,
 * and two of the events are fired from places their description pointed away from:
 *
 *  - **TrackPoint Mode** ("Vibrate when entering cursor mode on nav keys") also fires when a
 *    short swipe on **backspace** turns into selection — a key the description explicitly excludes
 *    by saying "nav keys".
 *  - **Long Press** ("Vibrate on modifier lock") also fires when the **subkey popover** opens and
 *    when a popover dwell opens the slot editor.
 *
 * A user unticking "TrackPoint Mode" to stop the cursor buzz also loses the backspace-selection
 * buzz, and nothing said so. Both descriptions now name every trigger.
 */
class HapticEventDescriptionTest {

    private fun read(path: String): String {
        val file = File(path)
        check(file.exists()) { "${file.path} not found — drift test must run with project root as CWD." }
        return file.readText()
    }

    private fun description(file: File, key: String): String? =
        Regex("""<string name="$key">(.*?)</string>""", RegexOption.DOT_MATCHES_ALL)
            .find(file.readText())?.groupValues?.get(1)

    private fun locales(): List<File> = File("res")
        .listFiles { f -> f.isDirectory && f.name.startsWith("values") }
        .orEmpty()
        .map { File(it, "strings.xml") }
        .filter { it.isFile }
        .sortedBy { it.path }

    @Test
    fun trackpointHapticIsStillFiredFromTheBackspaceSelectionPath() {
        val pointers = read("src/main/kotlin/tribixbite/cleverkeys/Pointers.kt")
        assertWithMessage("TrackPoint haptics are no longer raised from exactly two places — the " +
            "description names cursor mode and backspace selection, so it must stay two")
            .that(Regex("""HapticEvent\.TRACKPOINT_ACTIVATE""").findAll(pointers).count()).isEqualTo(2)
        assertWithMessage("the selection-delete mode no longer buzzes with TRACKPOINT_ACTIVATE — " +
            "the trackpoint description claims it does")
            .that(
                Regex(
                    """FLAG_P_SELECTION_DELETE_MODE[\s\S]{0,700}?HapticEvent\.TRACKPOINT_ACTIVATE"""
                ).containsMatchIn(pointers)
            ).isTrue()
    }

    @Test
    fun longPressHapticIsStillFiredWhenThePopoverOpens() {
        val pointers = read("src/main/kotlin/tribixbite/cleverkeys/Pointers.kt")
        assertWithMessage("opening the subkey popover no longer raises LONG_PRESS — the " +
            "long-press description claims it does")
            .that(
                Regex(
                    """onSubkeyPopoverShow\(state\)[\s\S]{0,200}?HapticEvent\.LONG_PRESS"""
                ).containsMatchIn(pointers)
            ).isTrue()
    }

    @Test
    fun descriptionsNameEveryTriggerTheyGovern() {
        val default = File("res/values/strings.xml")
        val trackpoint = description(default, "accessibility_trackpoint_desc")
        val longPress = description(default, "accessibility_long_press_desc")
        assertWithMessage("accessibility_trackpoint_desc is missing").that(trackpoint).isNotNull()
        assertWithMessage("accessibility_long_press_desc is missing").that(longPress).isNotNull()

        assertWithMessage("the trackpoint description must name the backspace-selection trigger")
            .that(trackpoint!!).contains("backspace")
        assertWithMessage("the trackpoint description must still name cursor mode on nav keys")
            .that(trackpoint).contains("nav keys")
        assertWithMessage("the long-press description must name the subkey popover")
            .that(longPress!!).contains("popover")
        assertWithMessage("the long-press description must still name modifier lock")
            .that(longPress).contains("modifier lock")
    }

    /**
     * Honest limit: the 21 translations were written by hand and cannot be re-verified
     * mechanically — "backspace" and "popover" are not translation-invariant. What this checks is
     * structural: both keys exist everywhere, no locale fell back to the English sentence (which
     * would mean the second trigger was never translated), and nothing was truncated to nothing.
     */
    @Test
    fun everyLocaleCarriesBothDescriptions() {
        val keys = listOf("accessibility_trackpoint_desc", "accessibility_long_press_desc")
        val english = keys.associateWith { description(File("res/values/strings.xml"), it) }
        val translations = locales().filter { it.parentFile.name != "values" }

        assertWithMessage("locale files not found").that(translations.size).isAtLeast(20)

        val missing = mutableListOf<String>()
        val untranslated = mutableListOf<String>()
        for (file in translations) {
            for (key in keys) {
                val text = description(file, key)
                when {
                    text == null || text.length < 15 -> missing += "${file.path}: $key"
                    // A locale that still holds the English sentence was never updated with the
                    // second trigger.
                    text == english[key] -> untranslated += "${file.path}: $key"
                }
            }
        }
        assertWithMessage("a locale lost or truncated one of the haptic descriptions")
            .that(missing).isEmpty()
        assertWithMessage("a locale kept the English description").that(untranslated).isEmpty()
    }
}
