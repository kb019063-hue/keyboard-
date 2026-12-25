package tribixbite.cleverkeys.customization

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import java.io.File
import org.junit.Test
import tribixbite.cleverkeys.TranslationResources

/**
 * The two messages a short swipe change shows when it was NOT made (rounds 17 and 18).
 *
 * A change that cannot be saved used to be confirmed as a success; it now says "Short swipe
 * not saved…", and a removal with nothing to remove says so instead of "Removed …". Both must
 * exist in English and, translated, in every locale the app ships, like the success messages
 * beside them.
 */
class ShortSwipeMessageCopyTest {

    private val messages = listOf(
        "short_swipe_save_failed",
        "subkey_toast_nothing_to_remove",
        "short_swipe_toast_mapped",
        "subkey_toast_removed",
        "subkey_toast_restored",
        "short_swipe_toast_all_reset",
    )

    @Test
    fun everyShortSwipeMessageIsTranslatedInEveryLocale() {
        val english = TranslationResources.strings(TranslationResources.defaultDir)
        val locales = TranslationResources.localeDirs
        assertWithMessage("no locale folders found: run with the project root as the working directory")
            .that(locales.size).isAtLeast(20)

        val problems = mutableListOf<String>()
        for (key in messages) {
            val en = english[key]
            if (en.isNullOrBlank()) { problems += "res/values is missing $key"; continue }
            for (dir in locales) {
                val text = TranslationResources.strings(dir)[key]
                if (text.isNullOrBlank()) problems += "${dir.name} is missing $key"
                else if (text == en) problems += "${dir.name}/$key is the English text"
            }
        }
        assertWithMessage("short swipe messages: $problems").that(problems).isEmpty()
    }

    @Test
    fun eachMessageSaysWhatHappenedInItsOwnWords() {
        val english = TranslationResources.strings(TranslationResources.defaultDir)
        val failed = english["short_swipe_save_failed"]
        val nothing = english["subkey_toast_nothing_to_remove"]
        val removed = english["subkey_toast_removed"]
        val mapped = english["short_swipe_toast_mapped"]

        assertWithMessage("the failure message must say it was not saved").that(failed).contains("not saved")
        assertWithMessage("nothing-to-remove must not read as a removal").that(nothing).doesNotContain("%")
        assertThat(listOf(failed.orEmpty(), nothing.orEmpty(), removed.orEmpty(), mapped.orEmpty()).toSet().size).isEqualTo(4)
        assertWithMessage("no message of this kind takes a placeholder the others have not").that(failed).doesNotContain("%")
        assertThat(nothing).doesNotContain("%")
    }

    @Test
    fun everyLocaleKeepsThePlaceholdersOfTheSuccessMessages() {
        val english = TranslationResources.strings(TranslationResources.defaultDir)
        val withArguments = listOf("short_swipe_toast_mapped", "subkey_toast_removed", "subkey_toast_restored")
        val expected = mapOf("short_swipe_toast_mapped" to 3, "subkey_toast_removed" to 2, "subkey_toast_restored" to 2)
        // Written out by hand: a pattern for "%1$s" went through so many layers of quoting here that
        // it matched a literal backslash, found nothing in any file, and failed in CI (round 17).
        fun argumentsIn(text: String): List<String> {
            val plain = TranslationResources.unescape(text)
            val found = mutableListOf<String>()
            var i = 0
            while (i < plain.length) {
                if (plain[i] != '%') { i++; continue }
                var j = i + 1
                while (j < plain.length && plain[j].isDigit()) j++
                if (j > i + 1 && j + 1 < plain.length && plain[j] == '$' && (plain[j + 1] == 's' || plain[j + 1] == 'd')) {
                    found += plain.substring(i, j + 2)
                    i = j + 2
                } else {
                    i++
                }
            }
            return found.sorted()
        }

        val problems = mutableListOf<String>()
        for (key in withArguments) {
            val want = argumentsIn(english.getValue(key))
            if (want.size != expected.getValue(key)) problems += "res/values/$key has $want"
            for (dir in TranslationResources.localeDirs) {
                val text = TranslationResources.strings(dir)[key] ?: continue
                val got = argumentsIn(text)
                if (got != want) problems += "${dir.name}/$key has $got, English has $want"
            }
        }
        assertWithMessage("placeholders: $problems").that(problems).isEmpty()
    }

    @Test
    fun theScreenShowsTheFailureTextForAChangeThatWasNotSaved() {
        val source = File("src/main/kotlin/tribixbite/cleverkeys/customization/ShortSwipeAssignment.kt").readText()
        val toast = source.substringAfter("fun toastSaveOutcome(")
        assertWithMessage("toastSaveOutcome must decide through toastTextFor").that(toast).contains("toastTextFor(outcome)")
        assertWithMessage("a failed save shows short_swipe_save_failed").that(toast).contains("R.string.short_swipe_save_failed")
        assertWithMessage("nothing to remove shows its own text").that(toast).contains("R.string.subkey_toast_nothing_to_remove")
        assertWithMessage("the success text is shown for SUCCESS only")
            .that(toast.substringAfter("ShortSwipeToastText.SUCCESS ->")).startsWith(" successText")
    }
}
