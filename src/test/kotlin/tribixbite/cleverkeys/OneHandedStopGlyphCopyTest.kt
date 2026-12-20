package tribixbite.cleverkeys

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Audit guard for the one-handed exit control's glyph (2026-12-17).
 *
 * One-handed mode draws exactly one control of its own in the gap beside the shrunken keyboard
 * ([OneHandedRoot]), and that control's only visible label is a glyph — 40×56 dp with a single
 * character centred in it. It shipped showing `↔`.
 *
 * The keyboard already has a different one-handed action with the arrow picture: the
 * `one_handed_side` command is registered with the symbol `1H⇄`, and
 * `docs/PHASE2-ONE-HANDED-DESIGN.md` names side-flipping "a mirrored arrow" when it borrows the
 * interaction design from HeliBoard. So the button a stuck user was looking for ("make it wide
 * again") was drawn as the button for "move it to the other edge", and pressing it did neither of
 * the things its picture suggested in the order the user expected.
 *
 * The exit now shows `✕`, the close mark the rest of the platform uses for "leave this", and the
 * arrows stay with the command that actually flips the side. The words do not move: the control
 * keeps `one_handed_stop_desc` as its content description, so TalkBack still says what it does even
 * though the glyph is mute.
 */
class OneHandedStopGlyphCopyTest {

    private val baseStrings: String by lazy { File("res/values/strings.xml").readText() }

    private val root: String by lazy {
        File("src/main/kotlin/tribixbite/cleverkeys/OneHandedRoot.kt").readText()
    }

    private val registry: String by lazy {
        File("src/main/kotlin/tribixbite/cleverkeys/customization/CommandRegistry.kt").readText()
    }

    /** `<string name="…" …>value</string>`, with the attribute block kept separately. */
    private fun stringEntry(name: String): Pair<String, String>? {
        val match = Regex(
            """<string name="${Regex.escape(name)}"([^>]*)>(.*?)</string>""",
            RegexOption.DOT_MATCHES_ALL,
        ).find(baseStrings) ?: return null
        return match.groupValues[1] to match.groupValues[2]
    }

    private fun stringValue(name: String): String =
        stringEntry(name)?.second ?: error("res/values/strings.xml has no $name")

    private fun textResource(name: String): String = stringValue(name)

    // ── the glyph ───────────────────────────────────────────────────────────────────────

    @Test
    fun theOneHandedExitControlShowsACloseMark() {
        assertEquals(
            "The gap control is the only in-keyboard way out of one-handed mode; it must read as " +
                "'leave this', not as one of the arrow actions.",
            "✕",
            textResource("one_handed_stop_symbol"),
        )
    }

    @Test
    fun theExitGlyphIsNotThePictureOfTheSideSwitch() {
        val stop = textResource("one_handed_stop_symbol")
        // Every double-headed / mirrored arrow the app or HeliBoard uses to mean "flip the side".
        val flipArrows = listOf("↔", "⇄", "⇆", "⇋", "⇌", "⇔", "⇕")
        for (arrow in flipArrows) {
            assertFalse(
                "one_handed_stop_symbol must not be '$arrow': that arrow is the side-flip picture " +
                    "(one_handed_side's symbol is 1H⇄), and the control exits instead of flipping.",
                stop.contains(arrow),
            )
        }
        assertFalse("An exit control has no business pointing.", stop.contains("→") || stop.contains("←"))
    }

    @Test
    fun theSideSwitchCommandKeepsItsArrowAndDoesNotWearTheExitGlyph() {
        assertTrue(
            "the one_handed_side command should still be registered",
            registry.contains("Command(\"one_handed_side\""),
        )
        val entry = registry.substringAfter("Command(\"one_handed_side\"").take(240)
        assertTrue(
            "one_handed_side's symbol is the arrow that means 'move it to the other edge': $entry",
            entry.contains("\\u21C4"),
        )
        assertFalse(
            "the exit cross must not also be the side-switch symbol, or the two controls collapse " +
                "into one picture again",
            entry.contains(textResource("one_handed_stop_symbol")),
        )
    }

    // ── the wiring the glyph rides on ───────────────────────────────────────────────────

    @Test
    fun theControlIsStillBoundToTheResourceAndKeepsItsSpokenLabel() {
        assertTrue(
            "OneHandedRoot must keep drawing the glyph from the resource, not from a literal: " +
                "HardcodedUiStringTest treats a string assigned to `text` as UI prose.",
            root.contains("stopButton.setText(R.string.one_handed_stop_symbol)"),
        )
        assertTrue(
            "the glyph is mute; the content description is the only thing TalkBack can say",
            root.contains(
                "stopButton.contentDescription = context.getString(R.string.one_handed_stop_desc)",
            ),
        )
        val desc = textResource("one_handed_stop_desc")
        assertTrue(
            "the spoken label must still name the exit: $desc",
            desc.contains("Exit", ignoreCase = true) || desc.contains("one-handed", ignoreCase = true),
        )
    }

    @Test
    fun theSymbolIsNotTranslatedSoNoLocaleCanBringTheArrowBack() {
        val attributes = stringEntry("one_handed_stop_symbol")?.first
            ?: error("res/values/strings.xml has no one_handed_stop_symbol")
        assertTrue(
            "a glyph shown identically in every locale is translatable=\"false\", like app_name",
            attributes.contains("translatable=\"false\""),
        )
        val localised = File("res")
            .walkTopDown()
            .filter { it.isFile && it.name == "strings.xml" && it.path != "res/values/strings.xml" }
            .filter { it.readText().contains("one_handed_stop_symbol") }
            .map { it.path }
            .toList()
        assertTrue(
            "no locale file may override the glyph, or a translation could restore ↔: $localised",
            localised.isEmpty(),
        )
    }
}
