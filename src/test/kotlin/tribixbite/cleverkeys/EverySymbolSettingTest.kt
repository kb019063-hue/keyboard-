package tribixbite.cleverkeys

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Audit guard for "Print Every Symbol on Keys" (2026-12-17).
 *
 * The setting's own text promises *"Show every corner symbol each key carries, the way the layout
 * files define them … Placement markers written as `loc` in a layout are never printed either way"*,
 * `CornerLabelPolicy` documents `drawn(printAll = true, …)` as "the pre-phase-4 rendering, unchanged,
 * bit for bit", and `docs/PHASE4-POLISH-DESIGN.md` calls the toggle the way back to the dense
 * rendering. None of that was true: the draw loop narrowed the slot set with
 * `isPrintableCornerKind(...)` *before* the `printAll` override could apply, so with the setting ON
 * every command corner stayed hidden — `esc` on Q, home/end/tab/capslock on shift, menu/page_up/
 * page_down on backspace, the gear on the comma, the scissors on X. The toggle could not restore the
 * rendering it exists to restore.
 *
 * The gate now lives in [CornerLabelPolicy.printsCorner], where the override is applied to the kind
 * filter itself and `loc` stays the one exclusion both modes share.
 */
class EverySymbolSettingTest {

    private val view: String by lazy {
        File("src/main/kotlin/tribixbite/cleverkeys/Keyboard2View.kt").readText()
    }

    private val baseStrings: Map<String, String> by lazy {
        val text = File("res/values/strings.xml").readText()
        Regex("""<string name="([^"]+)"[^>]*>(.*?)</string>""", RegexOption.DOT_MATCHES_ALL)
            .findAll(text)
            .associate { it.groupValues[1] to it.groupValues[2] }
    }

    private fun bits(vararg slots: Int): Int = slots.fold(0) { acc, s -> acc or (1 shl s) }

    // ── the override reaches the kind filter ────────────────────────────────────────────

    @Test
    fun theSettingRestoresCommandCorners() {
        // Calm mode hides command icons…
        assertFalse(CornerLabelPolicy.printsCorner(printAll = false, kind = KeyValue.Kind.Editing, locPlaced = false))
        assertFalse(CornerLabelPolicy.printsCorner(printAll = false, kind = KeyValue.Kind.Modifier, locPlaced = false))
        assertFalse(CornerLabelPolicy.printsCorner(printAll = false, kind = KeyValue.Kind.Event, locPlaced = false))
        assertFalse(CornerLabelPolicy.printsCorner(printAll = false, kind = KeyValue.Kind.Slider, locPlaced = false))
        // …and the setting brings them back — this is the row that was broken.
        for (kind in listOf(KeyValue.Kind.Editing, KeyValue.Kind.Modifier, KeyValue.Kind.Event,
                KeyValue.Kind.Keyevent, KeyValue.Kind.Slider, KeyValue.Kind.Macro)) {
            assertTrue(
                "print-all must restore a $kind corner",
                CornerLabelPolicy.printsCorner(printAll = true, kind = kind, locPlaced = false),
            )
        }
    }

    @Test
    fun symbolsKeepTheirCalmModeBehaviour() {
        for (kind in listOf(KeyValue.Kind.Char, KeyValue.Kind.String,
                KeyValue.Kind.Compose_pending, KeyValue.Kind.Hangul_initial)) {
            assertTrue(CornerLabelPolicy.printsCorner(printAll = false, kind = kind, locPlaced = false))
        }
    }

    @Test
    fun locPlacementIsTheOneThingNeitherModePrints() {
        assertEquals(
            "a `loc` marker is never printed, in either mode — the copy says exactly this",
            false,
            CornerLabelPolicy.printsCorner(printAll = true, kind = KeyValue.Kind.Char, locPlaced = true),
        )
        assertEquals(false, CornerLabelPolicy.printsCorner(printAll = false, kind = KeyValue.Kind.Char, locPlaced = true))
    }

    @Test
    fun calmModeStillPrintsExactlyOneHintPerCharacterKeyAndNoneElsewhere() {
        val all = bits(1, 2, 3, 4, 5, 6, 7, 8)
        assertEquals(1, Integer.bitCount(CornerLabelPolicy.drawn(false, mainIsCharacter = true, present = all)))
        assertEquals(0, CornerLabelPolicy.drawn(false, mainIsCharacter = false, present = all))
    }

    // ── the draw loop asks the policy, and only the policy ──────────────────────────────

    @Test
    fun theDrawLoopGoesThroughThePolicyGate() {
        assertTrue(
            "the corner gate must go through CornerLabelPolicy.printsCorner(...)",
            view.contains("CornerLabelPolicy.printsCorner("),
        )
        assertFalse(
            "a raw kind filter in the draw loop bypasses the print-all override again",
            view.contains("isPrintableCornerKind(cornerKv"),
        )
        assertTrue(
            "`loc` corners must still be skipped in the draw loop itself",
            view.contains("!k.keyHasFlag(i, KeyboardData.Key.F_LOC)"),
        )
    }

    // ── the copy the code has to match ──────────────────────────────────────────────────

    @Test
    fun theSettingsTextPromisesEveryCornerWithOnlyTheLocException() {
        val title = baseStrings.getValue("input_key_symbols_title")
        val desc = baseStrings.getValue("input_key_symbols_desc")
        assertTrue("the switch is named for the promise: $title", title.contains("Every Symbol"))
        assertTrue("the description promises every corner symbol: $desc", desc.contains("every corner symbol"))
        assertTrue("…states the one exclusion: $desc", desc.contains("loc"))
        assertTrue("…and where the hidden ones remain: $desc", desc.contains("long-press"))
        assertFalse(
            "…without inventing a second exclusion the code does not implement: $desc",
            desc.contains("icon") || desc.contains("command"),
        )
    }
}
