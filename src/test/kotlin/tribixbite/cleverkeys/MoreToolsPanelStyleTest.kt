package tribixbite.cleverkeys

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class MoreToolsPanelStyleTest {

    private val mixedState = MoreToolsPanel.State(
        incognito = true,
        floating = false,
        split = true,
        oneHanded = false,
        sound = true,
    )

    @Test
    fun parseAndSerializeRoundTripEveryField() {
        val custom = MoreToolsPanelStyle(
            shape = MoreToolsPanelStyle.Shape.PILLS,
            columns = 2,
            accent = MoreToolsPanelStyle.Accent.TEAL,
            surface = MoreToolsPanelStyle.Surface.FLAT,
            corner = MoreToolsPanelStyle.CornerStyle.SOFT,
            density = MoreToolsPanelStyle.Density.SPACIOUS,
            showLabels = false,
            showActiveDot = false,
            groupSections = false,
        )
        assertThat(MoreToolsPanelStyle.parse(custom.serialize())).isEqualTo(custom)
    }

    @Test
    fun parseFallsBackGracefullyOnCorruptOrPartialInput() {
        assertThat(MoreToolsPanelStyle.parse(null)).isEqualTo(MoreToolsPanelStyle.DEFAULT)
        assertThat(MoreToolsPanelStyle.parse("")).isEqualTo(MoreToolsPanelStyle.DEFAULT)
        assertThat(MoreToolsPanelStyle.parse("shape=NOPE;cols=99;accent=???;labels=maybe"))
            .isEqualTo(
                MoreToolsPanelStyle.DEFAULT.copy(columns = MoreToolsPanelStyle.MAX_COLUMNS)
            )
    }

    @Test
    fun buildSectionsGroupedAndUnifiedPreserveAllElevenTools() {
        val grouped = MoreToolsPanelStyle.DEFAULT.copy(groupSections = true, columns = 4)
            .buildSections(mixedState)
        assertThat(grouped).hasSize(2)
        assertThat(grouped[0].kind).isEqualTo(MoreToolsPanelStyle.SectionKind.TOGGLES)
        assertThat(grouped[1].kind).isEqualTo(MoreToolsPanelStyle.SectionKind.SHORTCUTS)
        assertThat(grouped[0].rows.flatten().filterNotNull().map { it.key })
            .isEqualTo(MoreToolsPanel.SWITCHES)
        assertThat(grouped[1].rows.flatten().filterNotNull().map { it.key })
            .isEqualTo(MoreToolsPanel.LAUNCHERS)
        // Every row padded to full column width.
        assertThat(grouped.flatMap { it.rows }.all { it.size == 4 }).isTrue()

        val unified = MoreToolsPanelStyle.DEFAULT.copy(groupSections = false, columns = 5)
            .buildSections(mixedState)
        assertThat(unified).hasSize(1)
        assertThat(unified[0].kind).isNull()
        assertThat(unified[0].rows).hasSize(3)
        assertThat(unified[0].rows.all { it.size == 5 }).isTrue()
        assertThat(unified[0].rows.flatten().filterNotNull().map { it.key })
            .isEqualTo(MoreToolsPanel.ALL)
    }

    @Test
    fun presetsRoundTripAndMatchThemselves() {
        for (preset in MoreToolsPanelStyle.Preset.values()) {
            assertThat(preset.style.matchingPreset()).isEqualTo(preset)
            assertThat(MoreToolsPanelStyle.parse(preset.style.serialize())).isEqualTo(preset.style)
        }
    }

    @Test
    fun contrastOnPicksDarkInkForLightBackgroundsAndWhiteForDark() {
        assertThat(MoreToolsPanelStyle.contrastOn(0xFFFFFFFF.toInt())).isEqualTo(0xFF111827.toInt())
        assertThat(MoreToolsPanelStyle.contrastOn(0xFFF59E0B.toInt())).isEqualTo(0xFF111827.toInt())
        assertThat(MoreToolsPanelStyle.contrastOn(0xFF1A73E8.toInt())).isEqualTo(0xFFFFFFFF.toInt())
        assertThat(MoreToolsPanelStyle.contrastOn(0xFF141619.toInt())).isEqualTo(0xFFFFFFFF.toInt())
    }

    @Test
    fun resolveAccentColorHonorsThemeAndExplicitAccents() {
        val blueStyle = MoreToolsPanelStyle(accent = MoreToolsPanelStyle.Accent.BLUE)
        assertThat(blueStyle.resolveAccentColor(themeEnter = 0xFF00AA00.toInt(), themeActivated = 0))
            .isEqualTo(0xFF1A73E8.toInt())

        val themeStyle = MoreToolsPanelStyle(accent = MoreToolsPanelStyle.Accent.THEME)
        assertThat(themeStyle.resolveAccentColor(themeEnter = 0xFF00AA00.toInt(), themeActivated = 0))
            .isEqualTo(0xFF00AA00.toInt())
        assertThat(themeStyle.resolveAccentColor(themeEnter = 0, themeActivated = 0xFF445566.toInt()))
            .isEqualTo(0xFF445566.toInt())
        assertThat(themeStyle.resolveAccentColor(themeEnter = 0, themeActivated = 0))
            .isEqualTo(MoreToolsPanelStyle.Accent.BLUE.argb)
    }
}
