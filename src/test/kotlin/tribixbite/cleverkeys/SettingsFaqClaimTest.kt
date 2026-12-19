package tribixbite.cleverkeys

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test
import java.io.File

/**
 * The Settings FAQ makes two claims a reader can check against the code — audit 2026-12-17.
 *
 * **"Re-copying text already in history won't duplicate or reorder it."** The first half is true;
 * the second half was false. `ClipboardDatabase.addClipboardEntry` recognises the duplicate and, by
 * design since #108, *"Move duplicate to top by updating its timestamp instead of ignoring"* — it
 * refreshes the row's timestamp (and expiry, and merges privacy, #156). So a re-copied clip jumps to
 * the top of History. The FAQ's parenthetical tip — "(tip: use search instead)" — was premised on
 * the false half. The copy now says what happens, in all 22 files.
 *
 * **"…and 119 text emoticons (kaomoji)."** The number could not be confirmed: the emoticon block in
 * `Emoji.kt` holds 135 name→emoticon pairs over **117 distinct** values, while the picker assembles
 * its set from `stringMap` rather than that one block, so 119 matches neither. An unverifiable exact
 * count in user-facing copy is worse than no count; the numeral is gone.
 */
class SettingsFaqClaimTest {

    private fun read(path: String): String {
        val file = File(path)
        check(file.exists()) { "${file.path} not found — drift test must run with project root as CWD." }
        return file.readText()
    }

    /** All `res/values…/strings.xml` files, default `values/` first. */
    private fun localeFiles(): List<File> {
        val default = File("res/values/strings.xml")
        check(default.exists()) { "res/values/strings.xml not found (wrong CWD?)" }
        val locales = File("res").listFiles { f -> f.isDirectory && f.name.startsWith("values") }
            .orEmpty()
            .map { File(it, "strings.xml") }
            .filter { it.isFile && it != default }
            .sortedBy { it.path }
        return listOf(default) + locales
    }

    private fun string(file: File, name: String): String? =
        Regex("""<string name="$name">(.*?)</string>""", RegexOption.DOT_MATCHES_ALL)
            .find(file.readText())?.groupValues?.get(1)

    @Test
    fun theClipboardFaqDescribesTheDuplicateRuleThatExists() {
        // The behaviour: a duplicate refreshes its timestamp, i.e. moves to the top (#108).
        val database = read("src/main/kotlin/tribixbite/cleverkeys/clipboard/ClipboardDatabase.kt")
        assertWithMessage("the duplicate branch no longer moves the row to the top — if this is " +
            "deliberate, the FAQ answer must change with it")
            .that(database).contains("put(COLUMN_TIMESTAMP, currentTime)")

        val english = string(File("res/values/strings.xml"), "settings_faq_clipboard_a")
        assertWithMessage("the FAQ answer is missing").that(english).isNotNull()
        assertWithMessage("the FAQ must say that the existing entry moves to the top")
            .that(english!!).contains("moves to the top")
        assertWithMessage("the FAQ must not claim re-copying leaves the order alone")
            .that(english.contains("reorder", ignoreCase = true)).isFalse()
        assertWithMessage("the old 'use search instead' tip was premised on the false claim")
            .that(english.contains("use search instead", ignoreCase = true)).isFalse()
    }

    @Test
    fun noLocaleRepeatsTheReorderDenial() {
        // The denial was translated into all 21 locales; each keeps its own wording, so this pins
        // the one string every translation of it contained — the tip that explained the false half.
        val offenders = localeFiles().mapNotNull { file ->
            val answer = string(file, "settings_faq_clipboard_a") ?: return@mapNotNull null
            val tip = Regex("""[\(（][^()（）]*(tip|Tipp|ヒント|팁|dica|sfat|совет|порада|mẹo|tips|wskazówka|提示|نکته|padoms|consejo|astuce|tipp|ipucu)[^()（）]*[\)）]""",
                RegexOption.IGNORE_CASE)
            if (tip.containsMatchIn(answer)) "${file.path}: ${tip.find(answer)!!.value}" else null
        }
        assertWithMessage("a locale still tells users the entry does not move").that(offenders).isEmpty()
    }

    @Test
    fun theEmojiFaqClaimsNoCountItCannotVerify() {
        // 117 distinct emoticons in Emoji.kt's emoticon block, and the picker's set is assembled
        // from more than that block — neither matches "119", so no number belongs in the copy.
        val offenders = localeFiles().mapNotNull { file ->
            val answer = string(file, "settings_faq_emoji_a") ?: return@mapNotNull null
            if (Regex("""\d""").containsMatchIn(answer) ||
                answer.contains('۱') || answer.contains('１')) "${file.path}" else null
        }
        assertWithMessage("the emoji FAQ states a number nobody can check against a single source")
            .that(offenders).isEmpty()
    }

    @Test
    fun everyLocaleStillHasBothAnswers() {
        // Guards the tests above from going green by absence.
        val files = localeFiles()
        assertThat(files.size).isAtLeast(20)
        for (file in files) {
            assertWithMessage("${file.path} lost settings_faq_clipboard_a")
                .that(string(file, "settings_faq_clipboard_a")).isNotNull()
        }
        val emojiAnswers = files.count { string(it, "settings_faq_emoji_a") != null }
        assertWithMessage("the emoji FAQ answer disappeared from the translations")
            .that(emojiAnswers).isAtLeast(15)
    }
}
