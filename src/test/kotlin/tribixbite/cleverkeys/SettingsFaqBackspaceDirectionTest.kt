package tribixbite.cleverkeys

import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test
import java.io.File

/**
 * The Settings FAQ sent people swiping the wrong way on backspace — audit 2026-12-17.
 *
 * `settings_faq_select_delete_a` ended with *"Swipe left on backspace deletes the word before
 * cursor."* Every shipped layout that carries the gesture puts it on **nw** (up-left):
 *
 *     <key width="1.5" c="backspace" ne="delete" nw="delete_last_word"/>
 *
 * A straight-left swipe is `w`, which no layout assigns, so it resolves to no subkey at all — the
 * instruction was simply wrong, in all 22 languages. It reads as Gboard's rule ("swipe left on
 * backspace deletes a word"), but this keyboard implements delete-word as a subkey rather than a
 * horizontal gesture.
 *
 * The copy now says up-left and admits the layout dependency; this test keeps the two halves
 * together. If a layout ever moves the subkey, the assertion fails and the FAQ has to be re-read
 * rather than silently drifting out of date.
 */
class SettingsFaqBackspaceDirectionTest {

    private val faqKey = "settings_faq_select_delete_a"
    private val subkeyAttr = Regex("""(\w+)="([^"]*delete_last_word[^"]*)"""")

    private fun read(path: String): String {
        val file = File(path)
        check(file.exists()) { "${file.path} not found — drift test must run with project root as CWD." }
        return file.readText()
    }

    private fun faq(file: File): String? =
        Regex("""<string name="$faqKey">(.*?)</string>""", RegexOption.DOT_MATCHES_ALL)
            .find(file.readText())?.groupValues?.get(1)?.replace("\\'", "'")

    private fun locales(): List<File> = File("res")
        .listFiles { f -> f.isDirectory && f.name.startsWith("values") }
        .orEmpty()
        .map { File(it, "strings.xml") }
        .filter { it.isFile }
        .sortedBy { it.path }

    @Test
    fun theFaqNamesTheDirectionTheLayoutsUse() {
        val english = faq(File("res/values/strings.xml"))
        assertWithMessage("$faqKey is missing").that(english).isNotNull()
        assertWithMessage("the FAQ must send people up-left, which is where every layout puts it")
            .that(english!!).contains("Swipe up-left on backspace")
        assertWithMessage("the old Gboard-style instruction is back — a straight-left swipe " +
            "resolves to no subkey on every shipped layout")
            .that(english).doesNotContain("Swipe left on backspace")
    }

    @Test
    fun everyLayoutWithTheGestureUsesTheNorthWestSlot() {
        val layouts = File("src/main/layouts").listFiles { f -> f.extension == "xml" }.orEmpty()
        assertWithMessage("layout files not found").that(layouts.size).isAtLeast(5)

        val wrongSlot = mutableListOf<String>()
        var carriers = 0
        for (file in layouts) {
            for ((attr, value) in subkeyAttr.findAll(file.readText()).map {
                it.groupValues[1] to it.groupValues[2]
            }) {
                carriers++
                if (attr != "nw") wrongSlot += "${file.name}: $attr=\"$value\""
            }
        }
        assertWithMessage("no layout carries delete_last_word any more — the FAQ promises a " +
            "gesture nothing implements").that(carriers).isAtLeast(1)
        assertWithMessage("a layout moved delete_last_word off nw; the FAQ says up-left")
            .that(wrongSlot).isEmpty()
    }

    @Test
    fun everyLocaleCarriesTheCorrectedAnswer() {
        val english = faq(File("res/values/strings.xml"))!!
        val translations = locales().filter { it.parentFile.name != "values" }
        assertWithMessage("locale files not found").that(translations.size).isAtLeast(20)

        val missing = mutableListOf<String>()
        val untranslated = mutableListOf<String>()
        val reshaped = mutableListOf<String>()
        for (file in translations) {
            val text = faq(file)
            when {
                text == null || text.isBlank() -> missing += file.path
                text == english -> untranslated += file.path
                // The answer is four sentences; a translation that lost the corrected one shows up
                // as a different count. The words themselves are not checkable off-device.
                Regex("""[.。]""").findAll(text).count() !=
                    Regex("""[.。]""").findAll(english).count() -> reshaped += file.path
            }
        }
        assertWithMessage("a locale lost the selection-delete answer").that(missing).isEmpty()
        assertWithMessage("a locale kept the English answer").that(untranslated).isEmpty()
        assertWithMessage("a locale has a different sentence count — the corrected direction " +
            "sentence may have been dropped").that(reshaped).isEmpty()
    }
}
