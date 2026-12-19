package tribixbite.cleverkeys

import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test
import java.io.File

/**
 * "Allow keys to repeat when long-pressed" is not the whole story — audit 2026-12-17.
 *
 * Turning **Key Repeat Enabled** off does two things the switch never mentioned, because both hold
 * gestures are implemented inside the repeat path in `Pointers.kt`:
 *
 *  - `if (snap.keyrepeat_enabled && hasNavSubkeys)` — hold the nav key to enter **TrackPoint**
 *    (cursor mode), the gesture the Settings FAQ tells every user to use for precision navigation;
 *  - `if (snap.keyrepeat_enabled && isBackspace)` — short-swipe backspace then hold for
 *    **selection-delete**, likewise in the FAQ.
 *
 * A user who turned repeat off to stop `aaaa`-style repeats silently lost both, and no string said
 * so: the FAQ's cursor answer is unconditional, and the key-repeat description only mentioned
 * repeating. The description now names both gestures, in all 22 files.
 *
 * This test ties the copy to the gates in both directions: if the code stops depending on
 * `keyrepeat_enabled`, the copy is over-claiming; if the copy loses the dependency, the setting is
 * a trap again.
 */
class KeyRepeatDependencyTest {

    private fun read(path: String): String {
        val file = File(path)
        check(file.exists()) { "${file.path} not found — drift test must run with project root as CWD." }
        return file.readText()
    }

    private fun description(file: File): String? =
        Regex("""<string name="input_key_repeat_desc">(.*?)</string>""", RegexOption.DOT_MATCHES_ALL)
            .find(file.readText())?.groupValues?.get(1)

    @Test
    fun theHoldGesturesAreStillGatedOnKeyRepeat() {
        val pointers = read("src/main/kotlin/tribixbite/cleverkeys/Pointers.kt")
        assertWithMessage("TrackPoint's hold entry no longer reads keyrepeat_enabled — the copy " +
            "now claims a dependency the code does not have")
            .that(pointers).contains("if (snap.keyrepeat_enabled && hasNavSubkeys)")
        assertWithMessage("selection-delete's hold entry no longer reads keyrepeat_enabled")
            .that(pointers).contains("if (snap.keyrepeat_enabled && isBackspace)")
    }

    @Test
    fun theSwitchSaysWhichGesturesItAlsoControls() {
        val english = description(File("res/values/strings.xml"))
        assertWithMessage("input_key_repeat_desc is missing").that(english).isNotNull()
        assertWithMessage("the description must mention cursor navigation on the nav key")
            .that(english!!).contains("hold-to-navigate")
        assertWithMessage("the description must mention selection on backspace")
            .that(english).contains("selection on backspace")
    }

    @Test
    fun everyLocaleCarriesTheDependencyClause() {
        // The lock-out was translated into every locale's copy of the switch; the correction has
        // to reach the same files, or 21 languages keep a toggle that quietly disables two
        // documented gestures.
        val default = File("res/values/strings.xml")
        val locales = File("res").listFiles { f -> f.isDirectory && f.name.startsWith("values") }
            .orEmpty().map { File(it, "strings.xml") }
            .filter { it.isFile && it != default }
            .sortedBy { it.path }
        assertWithMessage("locale files not found").that(locales.size).isAtLeast(20)

        // The appended clause is a second sentence, so every translation must carry a sentence
        // break after the old one-line description. Length is useless here (CJK is naturally
        // short: the Japanese answer is 65 characters to English's 143), but a single unbroken
        // clause has no separator at all.
        val offenders = locales
            .mapNotNull { file ->
                val text = description(file) ?: return@mapNotNull null
                if (Regex("""[.。．]""").findAll(text).count() < 2) "${file.path}: $text" else null
            }
        assertWithMessage("a locale kept the old one-clause description").that(offenders).isEmpty()
    }
}
