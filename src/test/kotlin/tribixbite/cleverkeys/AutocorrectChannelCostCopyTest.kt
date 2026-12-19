package tribixbite.cleverkeys

import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test
import tribixbite.cleverkeys.autocorrect.KeyAdjacency
import tribixbite.cleverkeys.ui.settings.AutocorrectTuningSliders
import java.io.File
import java.util.Locale
import kotlin.math.abs

/**
 * Two adjacent sliders quoted two different prices for the same typo — audit 2026-12-17.
 *
 * The channel ranking's cost of a substitution is `1 + s₁ × keyDistance` (`ChannelRanking.kt`), and
 * both settings that mention it use "one wrong neighbouring key" as their yardstick. They disagreed:
 *
 *   - Missing or extra letter:  "One wrong neighbouring key costs **1**."
 *   - Correction cutoff (κ):    "One wrong neighbouring key costs about **1.3**."
 *
 * At the shipped neighbour-key cost (`s₁ = 2.0`, `Config.Defaults.AUTOCORRECT_CHANNEL_DISTANCE_COST`)
 * a neighbour slip is `1 + 2.0 × 1/9 = 1.22`: neither number was right, and a user comparing the
 * two sliders was told two prices for the same thing.
 *
 * The number also moves with the neighbour-key slider (`0 … 4` → 1.0 … 1.44), so no fixed string
 * can be correct for every user. Both descriptions now take the live value as `%1$s`; the screen
 * fills it from [AutocorrectTuningSliders.neighbourKeyCost], which reads the same
 * [KeyAdjacency.ONE_KEY_PITCH] the ranking's substitution term multiplies by.
 *
 * These tests pin the arithmetic, the placeholders in every locale, and the two call sites — so the
 * copy cannot quietly go back to a hardcoded number that disagrees with the code or with itself.
 */
class AutocorrectChannelCostCopyTest {

    private val copyKeys = listOf(
        "autocorrect_channel_indel_cost_desc",
        "autocorrect_channel_max_correction_cost_desc",
    )

    private fun value(file: File, key: String): String? =
        Regex("""<string name="$key">(.*?)</string>""", RegexOption.DOT_MATCHES_ALL)
            .find(file.readText())?.groupValues?.get(1)

    private fun locales(): List<File> = File("res")
        .listFiles { f -> f.isDirectory && f.name.startsWith("values") }
        .orEmpty()
        .map { File(it, "strings.xml") }
        .filter { it.isFile }
        .sortedBy { it.path }

    @Test
    fun oneWrongNeighbouringKeyCostsOnePlusTheDistanceTerm() {
        // The yardstick depends on two things only: the weight s₁ and one key pitch.
        assertWithMessage("ONE_KEY_PITCH must stay one ninth of the grid span (q ↔ p = 9); the " +
            "copy's 1.2 at defaults is 1 + 2.0 × 1/9")
            .that(abs(KeyAdjacency.ONE_KEY_PITCH - 1f / 9f) < 1e-5f).isTrue()
        assertWithMessage("a neighbour slip is a substitution at one key pitch: 1 + s₁ × pitch")
            .that(abs(AutocorrectTuningSliders.neighbourKeyCost(2f) - 1.2222222f) < 1e-4f).isTrue()
        assertWithMessage("at the shipped s₁ = 2.0 the copy must print 1.2 — it used to print 1 " +
            "in one control and about 1.3 in the other")
            .that(AutocorrectTuningSliders.formatNeighbourKeyCost(2f, Locale.ROOT)).isEqualTo("1.2")
        // The point of the live value: it tracks the slider rather than a fixed number.
        assertWithMessage("s₁ = 0 makes every wrong key cost the same, so a neighbour slip is 1.0")
            .that(AutocorrectTuningSliders.formatNeighbourKeyCost(0f, Locale.ROOT)).isEqualTo("1.0")
        assertWithMessage("s₁ = 4 (the top of the slider) makes a neighbour slip 1.4")
            .that(AutocorrectTuningSliders.formatNeighbourKeyCost(4f, Locale.ROOT)).isEqualTo("1.4")
    }

    @Test
    fun everyLocaleTakesTheLivePriceAsAnArgument() {
        val missing = mutableListOf<String>()
        val doubled = mutableListOf<String>()
        for (file in locales()) {
            for (key in copyKeys) {
                val text = value(file, key)
                if (text == null) {
                    missing += "${file.path}: $key is missing"
                    continue
                }
                when (text.split("%1\$s").size - 1) {
                    0 -> missing += "${file.path}: $key quotes no live cost"
                    1 -> Unit
                    else -> doubled += "${file.path}: $key has more than one %1\$s"
                }
            }
        }
        assertWithMessage("every locale's copy must take the cost as %1\$s — a hardcoded number is " +
            "wrong for anyone who moved the neighbour-key slider")
            .that(missing).isEmpty()
        assertWithMessage("exactly one placeholder per string").that(doubled).isEmpty()
    }

    @Test
    fun theContradictoryNumbersAreGone() {
        val english = File("res/values/strings.xml")
        val indel = value(english, "autocorrect_channel_indel_cost_desc")!!
        val cutoff = value(english, "autocorrect_channel_max_correction_cost_desc")!!
        assertWithMessage("the indel copy still hardcodes the old price")
            .that(indel).doesNotContain("costs 1.")
        assertWithMessage("the cutoff copy still says 1.3")
            .that(cutoff).doesNotContain("1.3")
        // A locale that kept its translated numeral would show the old price beside the new one.
        val stale = locales().mapNotNull { file ->
            val offender = copyKeys.firstOrNull { key ->
                val text = value(file, key) ?: return@firstOrNull false
                Regex("""\d+[.,٫]\d""").containsMatchIn(text)
            }
            offender?.let { "${file.path}: $it still carries a decimal price" }
        }
        assertWithMessage("no locale may keep a hardcoded decimal price beside the placeholder")
            .that(stale).isEmpty()
    }

    @Test
    fun bothCallSitesPassTheCostIntoTheString() {
        val section = File(
            "src/main/kotlin/tribixbite/cleverkeys/ui/settings/sections/AutoCorrectionSection.kt"
        )
        check(section.exists()) { "${section.path} not found — test must run with project root as CWD." }
        val source = section.readText()
        assertWithMessage("the yardstick must be computed from the live weights")
            .that(source).contains("sliders.formatNeighbourKeyCost(weights.distanceCost)")
        assertWithMessage("the indel description is rendered without its cost argument — it would " +
            "display a literal %1\$s")
            .that(Regex("""R\.string\.autocorrect_channel_indel_cost_desc,\s*\w""").containsMatchIn(source))
            .isTrue()
        assertWithMessage("the correction-cutoff description is rendered without its cost argument")
            .that(Regex("""R\.string\.autocorrect_channel_max_correction_cost_desc,\s*\n?\s*\w""")
                .containsMatchIn(source)).isTrue()
    }
}
