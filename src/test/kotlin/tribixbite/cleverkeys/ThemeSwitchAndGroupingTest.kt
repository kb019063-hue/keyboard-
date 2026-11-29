package tribixbite.cleverkeys

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import java.io.File
import org.junit.Test

/**
 * The Theme Manager applies a theme live, and its list is banded (2026-11-28).
 *
 * Two things the owner met on the same screen. Selecting a theme ended in
 * `Process.killProcess()` half a second later — the settings screen vanished and the keyboard came
 * back from scratch, for a change the service's `ACTION_THEME_CHANGED` receiver had already applied
 * live since Audit H-4. And the built-in list was 26 cards in one flat scroll, so "Gboard dark"
 * was 20 entries away from the "Gboard" entry whose dark half it is.
 *
 * These pins hold the parts a refactor could quietly undo: the picker must keep writing both
 * preference stores synchronously and must keep broadcasting — without either, a live switch
 * silently does nothing — and it must not be allowed to bring the kill back. The banding is
 * checked against the REAL list, parsed out of the picker, so a new theme cannot land in no band
 * or in a band its own swatch contradicts.
 */
class ThemeSwitchAndGroupingTest {

    private val activity = File(
        "src/main/kotlin/tribixbite/cleverkeys/activities/ThemeSettingsActivity.kt"
    ).readText()

    /** `BuiltinTheme(id, nameRes, descRes, bg, key, label)` from the picker source. */
    private val swatches: Map<String, Triple<Long, Long, Long>> =
        Regex(
            "BuiltinTheme\\(\"([a-z0-9_]+)\"(?:[^,]*,){3}" +
                "\\s*(0x[0-9A-Fa-f]{8}),\\s*(0x[0-9A-Fa-f]{8}),\\s*(0x[0-9A-Fa-f]{8})\\)"
        ).findAll(activity).associate { m ->
            m.groupValues[1] to Triple(
                m.groupValues[2].removePrefix("0x").toLong(16),
                m.groupValues[3].removePrefix("0x").toLong(16),
                m.groupValues[4].removePrefix("0x").toLong(16)
            )
        }

    // ── live switching ───────────────────────────────────────────────────────

    @Test
    fun selectingAThemeNoLongerKillsTheProcess() {
        assertWithMessage("a theme switch must not take the app down")
            .that(activity).doesNotContain("android.os.Process.killProcess")
        assertWithMessage("nor exit the VM by hand")
            .that(activity).doesNotContain("System.exit(")
    }

    @Test
    fun theApplyPathStillTellsTheKeyboard() {
        assertWithMessage("without the broadcast the live keyboard never rebuilds")
            .that(activity).contains("notifyKeyboardThemeChanged(this)")
        assertWithMessage("the broadcast is what CleverKeysService listens for")
            .that(activity).contains("CleverKeysService.ACTION_THEME_CHANGED")
        assertWithMessage("the device-protected store is the one the service reads")
            .that(activity).contains("DirectBootAwarePreferences.get_shared_preferences")
        assertWithMessage("both stores are still written (backup reads the default one)")
            .that(activity).contains("PreferenceManager.getDefaultSharedPreferences(this)")
        assertWithMessage("the theme write must stay synchronous: the receiver re-reads it at once")
            .that(activity).contains(".commit()")
    }

    // ── banding ──────────────────────────────────────────────────────────────

    @Test
    fun everyBuiltInThemeLandsInExactlyOneBand() {
        assertWithMessage("the picker's list must parse").that(swatches.size).isAtLeast(26)
        val banded = swatches.mapValues { (id, c) -> BuiltinThemeGroups.groupOf(id, c.second) }
        assertWithMessage("no theme may be unbucketed")
            .that(banded.values).hasSize(swatches.size)
        assertWithMessage("the four bands must cover the list, Gboard first")
            .that(BuiltinThemeGroups.ORDER.toSet()).isEqualTo(BuiltinThemeGroup.entries.toSet())
        assertThat(banded.values.toSet()).containsAtLeast(
            BuiltinThemeGroup.GBOARD, BuiltinThemeGroup.SYSTEM,
            BuiltinThemeGroup.DARK, BuiltinThemeGroup.LIGHT
        )
    }

    @Test
    fun theGboardHalvesSitTogether() {
        for (id in listOf("gboard", "gboarddark", "gboardlight")) {
            assertThat(BuiltinThemeGroups.groupOf(id, swatches.getValue(id).second))
                .isEqualTo(BuiltinThemeGroup.GBOARD)
        }
        assertWithMessage("the three Gboard looks are the first band")
            .that(BuiltinThemeGroups.ORDER.first()).isEqualTo(BuiltinThemeGroup.GBOARD)
    }

    @Test
    fun monetsAreTheirOwnBand() {
        val monets = swatches.keys.filter { it.startsWith("monet") }
        assertThat(monets).isNotEmpty()
        for (id in monets) {
            assertThat(BuiltinThemeGroups.groupOf(id, swatches.getValue(id).second))
                .isEqualTo(BuiltinThemeGroup.SYSTEM)
        }
    }

    @Test
    fun darkAndLightAreJudgedByTheTilesNotTheField() {
        val expectations = mapOf(
            // dark tiles
            "harbor" to BuiltinThemeGroup.DARK,
            "signal" to BuiltinThemeGroup.DARK,
            "ember" to BuiltinThemeGroup.DARK,
            "cleverkeysdark" to BuiltinThemeGroup.DARK,
            "dark" to BuiltinThemeGroup.DARK,
            "black" to BuiltinThemeGroup.DARK,
            "altblack" to BuiltinThemeGroup.DARK,
            "rosepine" to BuiltinThemeGroup.DARK,
            "cobalt" to BuiltinThemeGroup.DARK,
            "pine" to BuiltinThemeGroup.DARK,
            "epaperblack" to BuiltinThemeGroup.DARK,
            // light tiles
            "daybreak" to BuiltinThemeGroup.LIGHT,
            "kiln" to BuiltinThemeGroup.LIGHT,
            "cleverkeyslight" to BuiltinThemeGroup.LIGHT,
            "light" to BuiltinThemeGroup.LIGHT,
            "white" to BuiltinThemeGroup.LIGHT,
            "desert" to BuiltinThemeGroup.LIGHT,
            "epaper" to BuiltinThemeGroup.LIGHT,
            "everforestlight" to BuiltinThemeGroup.LIGHT,
            // jungle is the case the field colour gets wrong: a saturated teal field (dark by
            // luminance) carrying near-white tiles. It is a light theme, and the owner would
            // read it as one.
            "jungle" to BuiltinThemeGroup.LIGHT
        )
        for ((id, expected) in expectations) {
            val colours = swatches[id]
            assertWithMessage("$id must be in the picker's list").that(colours).isNotNull()
            assertWithMessage("$id's band")
                .that(BuiltinThemeGroups.groupOf(id, colours!!.second)).isEqualTo(expected)
        }
        assertWithMessage("jungle's FIELD really is the dark one — that is why tiles decide")
            .that(BuiltinThemeGroups.isDarkSurface(swatches.getValue("jungle").first)).isTrue()
    }

    @Test
    fun luminanceIsTheUsualSrgbOne() {
        assertThat(BuiltinThemeGroups.relativeLuminance(0xFF000000)).isWithin(0.001).of(0.0)
        assertThat(BuiltinThemeGroups.relativeLuminance(0xFFFFFFFF)).isWithin(0.001).of(1.0)
        assertWithMessage("alpha is not a colour")
            .that(BuiltinThemeGroups.relativeLuminance(0x00FFFFFF))
            .isEqualTo(BuiltinThemeGroups.relativeLuminance(0xFFFFFFFF))
        assertWithMessage("mid-grey by eye is still on the dark side of 0.5")
            .that(BuiltinThemeGroups.isDarkSurface(0xFF808080)).isTrue()
        assertWithMessage("white tiles")
            .that(BuiltinThemeGroups.isDarkSurface(0xFFFFFFFF)).isFalse()
    }
}
