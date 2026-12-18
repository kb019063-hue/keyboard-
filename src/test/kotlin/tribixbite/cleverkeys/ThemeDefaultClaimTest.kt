package tribixbite.cleverkeys

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test
import java.io.File

/**
 * "Only one theme card may call itself the default" — audit 2026-12-17.
 *
 * The Theme Manager lists every built-in theme with a one-line description, and two of them used
 * to end the same way:
 *
 *  - `theme_builtin_gboard_desc` — "Light on a light phone, dark on a dark one — the default."
 *  - `theme_builtin_harbor_desc` — "Night navy. **The default.**"
 *
 * Only one can be true, and it is Gboard (`Defaults.THEME = "gboard"`). Harbor is the *fallback*:
 * `ThemeProvider.FALLBACK_THEME_ID`, shown when a stored theme id can not be read — a state a user
 * reaches after restoring an old backup or deleting an active custom theme. It was a default in an
 * earlier release, which is how the copy went stale, and `Config.PREVIOUS_DEFAULTS` still lists it.
 *
 * Two cards claiming the default is a small thing with a real cost: the user cannot tell which
 * theme they will get, and the card that *is* the fallback does not say what it is for.
 */
class ThemeDefaultClaimTest {

    private fun read(path: String): String {
        val file = File(path)
        check(file.exists()) { "${file.path} not found — drift test must run with project root as CWD." }
        return file.readText()
    }

    /** The shipped default theme id, read from `Config.kt`'s Defaults. */
    private fun defaultThemeId(): String {
        val config = read("src/main/kotlin/tribixbite/cleverkeys/Config.kt")
        val match = Regex("""const val THEME = "([a-z0-9_]+)"""").find(config)
        assertWithMessage("Defaults.THEME moved or changed shape")
            .that(match).isNotNull()
        return match!!.groupValues[1]
    }

    /** `theme_builtin_<id>_desc` descriptions, keyed by theme id, from the default strings. */
    private fun builtInDescriptions(): Map<String, String> =
        Regex("""<string name="theme_builtin_([a-z0-9_]+)_desc">(.*?)</string>""")
            .findAll(read("res/values/strings.xml"))
            .associate { it.groupValues[1] to it.groupValues[2] }

    @Test
    fun exactlyOneThemeCardCallsItselfTheDefault() {
        val descriptions = builtInDescriptions()
        assertWithMessage("theme descriptions not found — wrong CWD or the naming changed")
            .that(descriptions).isNotEmpty()

        val claimants = descriptions
            .filterValues { it.contains("the default", ignoreCase = true) }
            .keys

        assertWithMessage("exactly one theme card may say it is the default")
            .that(claimants).containsExactly(defaultThemeId())
    }

    @Test
    fun theFallbackThemeSaysWhatItIsFor() {
        // Harbor is not a default; it is what the keyboard paints when a stored theme id cannot be
        // read. The card should say so, and that promise has to match the real mechanism.
        val fallbackId = Regex("""const val FALLBACK_THEME_ID = "([a-z0-9_]+)"""")
            .find(read("src/main/kotlin/tribixbite/cleverkeys/theme/ThemeProvider.kt"))
            ?.groupValues?.get(1)
        assertWithMessage("FALLBACK_THEME_ID moved or changed shape").that(fallbackId).isNotNull()

        val description = builtInDescriptions()[fallbackId]
        assertWithMessage("the fallback theme ($fallbackId) has no description")
            .that(description).isNotNull()
        assertThat(description).contains("cannot be read")
        assertWithMessage("the fallback theme must not also claim to be the default")
            .that(description!!.contains("the default", ignoreCase = true)).isFalse()
    }

    @Test
    fun theDefaultThemeIsTheOneTheConfigShipsWith() {
        // Guards the join between the two assertions above: the card allowed to claim the default
        // and the id Config actually stores must be the same theme.
        assertThat(builtInDescriptions()).containsKey(defaultThemeId())
        assertWithMessage("the default theme id must not be one of the retired defaults")
            .that(Regex("""val PREVIOUS_DEFAULTS = setOf\(([^)]*)\)""")
                .find(read("src/main/kotlin/tribixbite/cleverkeys/Config.kt"))?.groupValues?.get(1))
            .doesNotContain("\"${defaultThemeId()}\"")
    }
}
