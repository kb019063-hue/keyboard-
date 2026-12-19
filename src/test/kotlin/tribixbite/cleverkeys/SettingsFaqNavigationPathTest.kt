package tribixbite.cleverkeys

import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test
import java.io.File

/**
 * The numbers FAQ sent people to a card that is not in the section it named — audit 2026-12-17.
 *
 * `settings_faq_numbers_a` ended with
 *
 *     Use Settings → Activities → Customize Per-Key Actions to add your own subkey assignments.
 *
 * but `ActivitiesSection` shows Dictionary Manager, Theme Manager, Extra Keys, Layout Manager,
 * **Short Swipe Calibration** and What's New — there is no "Customize Per-Key Actions" card there.
 * That card lives one screen deeper, inside `ShortSwipeCalibrationActivity`. A user following the
 * FAQ scanned a section that did not contain the card it named and had nowhere to go.
 *
 * The answer now says the whole path:
 *
 *     Settings → Activities → Short Swipe Calibration → Customize Per-Key Actions
 *
 * Every locale builds that path from its own three labels, so the check below works the same way
 * in all 22 languages: the FAQ must name both the intermediate screen and the card, in order.
 */
class SettingsFaqNavigationPathTest {

    private fun read(path: String): String {
        val file = File(path)
        check(file.exists()) { "${file.path} not found — drift test must run with project root as CWD." }
        return file.readText()
    }

    private fun value(file: File, key: String): String? =
        Regex("""<string name="$key">(.*?)</string>""", RegexOption.DOT_MATCHES_ALL)
            .find(file.readText())?.groupValues?.get(1)?.replace("\\'", "'")

    private fun locales(): List<File> = File("res")
        .listFiles { f -> f.isDirectory && f.name.startsWith("values") }
        .orEmpty()
        .map { File(it, "strings.xml") }
        .filter { it.isFile }
        .sortedBy { it.path }

    @Test
    fun theCardIsStillNotInTheActivitiesSectionItself() {
        // If this ever changes -- the card promoted into ActivitiesSection -- the FAQ could drop
        // the middle hop again, and the third test below would fail loudly instead of letting the
        // copy drift the other way.
        val activities = read("src/main/kotlin/tribixbite/cleverkeys/ui/settings/sections/ActivitiesSection.kt")
        assertWithMessage("ActivitiesSection now shows the Customize Per-Key Actions card directly; " +
            "the FAQ's middle hop may be obsolete — re-read this test")
            .that(activities).doesNotContain("calibration_customize_title")
        assertWithMessage("the card moved out of the calibration screen entirely")
            .that(read("src/main/kotlin/tribixbite/cleverkeys/activities/ShortSwipeCalibrationActivity.kt"))
            .contains("calibration_customize_title")
        assertWithMessage("the Activities section no longer opens the calibration screen")
            .that(activities).contains("ShortSwipeCalibrationActivity::class.java")
    }

    @Test
    fun theEnglishAnswerNamesEveryHop() {
        val faq = value(File("res/values/strings.xml"), "settings_faq_numbers_a")
        assertWithMessage("settings_faq_numbers_a is missing").that(faq).isNotNull()
        assertWithMessage("the FAQ must name the screen that actually holds the card")
            .that(faq!!).contains("Activities → Short Swipe Calibration → Customize Per-Key Actions")
        assertWithMessage("the old single-hop path is back, and it points at a section without " +
            "that card")
            .that(faq).doesNotContain("Activities → Customize Per-Key Actions")
    }

    @Test
    fun everyLocaleNamesBothLabelsInOrder() {
        val missing = mutableListOf<String>()
        val outOfOrder = mutableListOf<String>()
        for (file in locales()) {
            val faq = value(file, "settings_faq_numbers_a")
            val screen = value(file, "activities_calibration_title")
            val card = value(file, "calibration_customize_title")
            when {
                faq == null || screen == null || card == null -> missing += file.path
                !faq.contains(screen) || !faq.contains(card) -> missing += file.path
                faq.indexOf(screen) > faq.indexOf(card) -> outOfOrder += file.path
            }
        }
        assertWithMessage("a locale's FAQ does not name both the calibration screen and the card " +
            "with that language's own labels").that(missing).isEmpty()
        assertWithMessage("a locale names the card before the screen that contains it")
            .that(outOfOrder).isEmpty()
    }
}
