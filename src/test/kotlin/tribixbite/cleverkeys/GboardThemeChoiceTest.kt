package tribixbite.cleverkeys

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import java.io.File
import org.junit.Test

/**
 * Gboard dark is a choice, not a coincidence (2026-11-28).
 *
 * The Theme Manager offered ONE Gboard entry, `"gboard"`, whose chip was drawn with the dark pair's
 * colours and whose description promised "light or dark with the system". The owner picked the chip
 * that looked like Gboard's dark keyboard — "the one Gboard is using right now" — and his phone,
 * which is in light mode, gave him `GboardLight`. Two things were wrong: the chip promised a
 * palette the entry did not promise, and there was no way to pin dark at all.
 *
 * The fix is two pinned ids (`gboarddark`, `gboardlight`) that ignore the system mode, a neutral
 * chip for the system-following entry, and honest descriptions. These pins hold the parts that a
 * copy-paste could silently undo: the two styles are really dark and light, the pinned ids really
 * ignore `systemLight`, every list that enumerates themes knows them, and no two Gboard chips
 * advertise the same look.
 */
class GboardThemeChoiceTest {

    private fun read(path: String): String {
        val f = File(path)
        assertWithMessage("$path must exist for this pin to mean anything").that(f.isFile).isTrue()
        return f.readText()
    }

    private val config = read("src/main/kotlin/tribixbite/cleverkeys/Config.kt")
    private val themesXml = read("res/values/themes.xml")
    private val strings = read("res/values/strings.xml")
    private val picker = read("src/main/kotlin/tribixbite/cleverkeys/activities/ThemeSettingsActivity.kt")
    private val provider = read("src/main/kotlin/tribixbite/cleverkeys/theme/ThemeProvider.kt")

    private fun styleBlock(name: String): String =
        Regex("<style name=\"$name\"[^>]*>(.*?)</style>", RegexOption.DOT_MATCHES_ALL)
            .find(themesXml)?.groupValues?.get(1)
            ?: error("res/values/themes.xml has no <style name=\"$name\">")

    // ── the styles themselves ────────────────────────────────────────────────

    @Test
    fun gboardDarkIsDarkAndGboardLightIsLight() {
        assertWithMessage("GboardDark must declare itself a dark theme")
            .that(styleBlock("GboardDark")).contains("isLightTheme\" tools:targetApi=\"29\">false")
        assertWithMessage("GboardLight must declare itself a light theme")
            .that(styleBlock("GboardLight")).contains("isLightTheme\" tools:targetApi=\"29\">true")
        // A copy-pasted key colour is exactly how a "dark" theme ends up rendering light.
        assertWithMessage("GboardDark's white ink")
            .that(styleBlock("GboardDark")).contains("<item name=\"colorLabel\">#FFFFFFFF</item>")
        assertWithMessage("GboardLight's dark ink")
            .that(styleBlock("GboardLight")).contains("<item name=\"colorLabel\">#FF1F1F1F</item>")
    }

    // ── the two pinned ids ───────────────────────────────────────────────────

    @Test
    fun thePinnedIdsIgnoreTheSystemMode() {
        assertWithMessage("gboarddark must resolve to GboardDark whatever the phone is set to")
            .that(config).contains("\"gboarddark\" -> R.style.GboardDark")
        assertWithMessage("gboardlight must resolve to GboardLight whatever the phone is set to")
            .that(config).contains("\"gboardlight\" -> R.style.GboardLight")
        assertWithMessage("the system-following entry must still follow the system")
            .that(config).contains("\"gboard\" -> if (systemLight) R.style.GboardLight else R.style.GboardDark")
    }

    @Test
    fun everyThemeListKnowsThem() {
        assertWithMessage("ThemeProvider's availability list")
            .that(provider).contains("\"gboarddark\", \"gboardlight\"")
        assertWithMessage("the Theme Manager's list")
            .that(picker).contains("BuiltinTheme(\"gboarddark\"")
        assertWithMessage("and the light half")
            .that(picker).contains("BuiltinTheme(\"gboardlight\"")
        assertWithMessage("the light half needs a light starting palette for the theme creator")
            .that(provider).contains("\"gboardlight\" -> lightKeyboardColorScheme(")
    }

    @Test
    fun theDescriptionsSayWhichOneStaysDark() {
        assertWithMessage("the pinned dark entry must name the phone's light mode")
            .that(strings).contains("Stays dark even when the phone is in light mode")
        assertWithMessage("the system-following entry must say it follows the phone")
            .that(strings).contains("Light on a light phone, dark on a dark one")
    }

    // ── the chips ────────────────────────────────────────────────────────────

    @Test
    fun noTwoGboardChipsAdvertiseTheSameLook() {
        val chips = Regex(
            // id, then the name and description resources, then the three swatch colours.
            "BuiltinTheme\\(\"(gboard[a-z]*)\"(?:[^,]*,){3}\\s*(0x[0-9A-Fa-f]{8}),\\s*(0x[0-9A-Fa-f]{8}),\\s*(0x[0-9A-Fa-f]{8})\\)"
        ).findAll(picker).map {
            it.groupValues[1] to listOf(it.groupValues[2], it.groupValues[3], it.groupValues[4])
        }.toMap()
        assertWithMessage("all three Gboard entries must be in the picker")
            .that(chips.keys).containsExactly("gboard", "gboarddark", "gboardlight")
        assertWithMessage("every Gboard entry must advertise a different palette")
            .that(chips.values.toSet().size).isEqualTo(3)
        assertWithMessage("the dark chip must be the dark one")
            .that(chips["gboarddark"]!!.first()).isEqualTo("0xFF141619")
        assertWithMessage("the light chip must be the light one")
            .that(chips["gboardlight"]!!.first()).isEqualTo("0xFFE7EAEE")
    }
}
