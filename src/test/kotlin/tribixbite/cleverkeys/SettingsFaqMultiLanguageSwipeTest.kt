package tribixbite.cleverkeys

import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test
import java.io.File

/**
 * "Both languages contribute to swipe predictions" was unconditional — audit 2026-12-17.
 *
 * `settings_faq_switch_language_a` promised both languages in swipe predictions whenever
 * Multi-Language mode was on. The code says otherwise, in two places:
 *
 *  - `CtcEngineAdapter.decodeAsync` takes a `secondaryLanguage`, merges the two slates
 *    (`CtcRankMerger`) and only when the secondary is served, has a lexicon, and **shares the
 *    primary's emission alphabet** — a Latin secondary beside a Cyrillic primary is deliberately
 *    not a dual-language slate.
 *  - `GeometricEngineAdapter.decodeAsync` takes a single `language` and has no secondary parameter
 *    at all. Geometric is what serves every layout and language CTC cannot.
 *
 * So the promise held only under the CTC engine with a script-compatible secondary. The answer now
 * says so, and this test ties the sentence to the two adapters' signatures — the place the
 * difference actually lives. It is also the reason `multilang_secondary_weight_desc` can say
 * "Swipe suggestions are unaffected" and still be right: the weight is a prediction weight, while
 * the secondary language's presence in the slate is the engine's business (ARC-018).
 */
class SettingsFaqMultiLanguageSwipeTest {

    private fun read(path: String): String {
        val file = File(path)
        check(file.exists()) { "${file.path} not found — drift test must run with project root as CWD." }
        return file.readText()
    }

    private fun value(file: File, key: String): String? =
        Regex("""<string name="$key">(.*?)</string>""", RegexOption.DOT_MATCHES_ALL)
            .find(file.readText())?.groupValues?.get(1)?.replace("\\'", "'")

    @Test
    fun theGeometricEngineStillTakesOneLanguageOnly() {
        val geometric = read("src/main/kotlin/tribixbite/cleverkeys/swipe/GeometricEngineAdapter.kt")
        val signature = geometric.substringAfter("fun decodeAsync(").substringBefore(")")
        assertWithMessage("the geometric signature changed shape; re-read the FAQ's caveat")
            .that(signature).contains("language: String")
        assertWithMessage("the geometric engine now accepts a secondary language — the FAQ's " +
            "caveat can be softened, but the copy and this test must move together")
            .that(signature).doesNotContain("secondaryLanguage")
    }

    @Test
    fun theCtcEngineStillMergesAPrimaryAndASecondary() {
        val ctc = read("src/main/kotlin/tribixbite/cleverkeys/swipe/CtcEngineAdapter.kt")
        assertWithMessage("CTC no longer takes a secondary language")
            .that(ctc).contains("secondaryLanguage: String? = null")
        assertWithMessage("the secondary is no longer gated on sharing the primary's alphabet")
            .that(ctc).contains("sharesEmissionAlphabet(")
    }

    @Test
    fun theAnswerNamesTheConditionAndBothEngines() {
        val faq = value(File("res/values/strings.xml"), "settings_faq_switch_language_a")
        assertWithMessage("settings_faq_switch_language_a is missing").that(faq).isNotNull()
        assertWithMessage("the answer must name the engine the promise depends on")
            .that(faq!!).contains("CTC engine can decode both")
        assertWithMessage("and the engine that does not take a secondary")
            .that(faq).contains("Geometric engine decodes the primary language only")
    }

    @Test
    fun everyLocaleCarriesTheQualifier() {
        val english = value(File("res/values/strings.xml"), "settings_faq_switch_language_a")!!
        val locales = File("res")
            .listFiles { f -> f.isDirectory && f.name.startsWith("values") }
            .orEmpty()
            .map { File(it, "strings.xml") }
            .filter { it.isFile && it.parentFile.name != "values" }
            .sortedBy { it.path }
        assertWithMessage("locale files not found").that(locales.size).isAtLeast(20)

        // The engine names are proper nouns and are not translated, so they are the one part of
        // the sentence that can be checked in every language.
        val offenders = locales.mapNotNull { file ->
            val text = value(file, "settings_faq_switch_language_a")
            when {
                text == null -> "${file.path}: missing"
                text == english -> "${file.path}: still English"
                !text.contains("CTC") || !text.contains("Geometric") -> "${file.path}: no qualifier"
                else -> null
            }
        }
        assertWithMessage("a locale is missing the engine qualifier").that(offenders).isEmpty()
    }
}
