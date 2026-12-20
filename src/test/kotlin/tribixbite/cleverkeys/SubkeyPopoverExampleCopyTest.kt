package tribixbite.cleverkeys

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Audit guard for the subkey popover's worked example (2026-12-17).
 *
 * The settings description teaches the gesture with one concrete key: hold it, let go, and a named
 * symbol is typed. It used to say `hold k, let go, get a left bracket`, which was false on the
 * plain QWERTY layout (k carries `{ } [ ]` there, so the north-first walk preselected `}`). The
 * owner then corrected the reference itself: on his Gboard a hold on **K** gives `(` and a hold on
 * **T** gives `[`, and that is the behaviour he wants here.
 *
 * The keyboard's default layout is `latn_qwerty_us_gboard_style` (see
 * `GboardDefaultLayoutMigration`), where T's corner hint was transcribed as `|`. A hold-release
 * types whichever hint the key prints — the popover preselects the first filled slot clockwise from
 * the top — so T now carries `[` and the description demonstrates it with that key.
 *
 * This test recomputes the example from the layout file instead of trusting the prose, and pins the
 * wider rule behind it: on the default layout every letter prints exactly one hint and that hint is
 * the one a hold-release types.
 */
class SubkeyPopoverExampleCopyTest {

    private val baseStrings: String by lazy { File("res/values/strings.xml").readText() }

    /** The layout the keyboard starts on: the example has to be true there. */
    private val layout: String by lazy {
        File("src/main/layouts/latn_qwerty_us_gboard_style.xml").readText().substringAfter("<keyboard")
    }

    /** The other shipped US layout, which the copy must not be describing by accident. */
    private val plainLayout: String by lazy {
        File("src/main/layouts/latn_qwerty_us.xml").readText().substringAfter("<keyboard")
    }

    private val popoverState: String by lazy {
        File("src/main/kotlin/tribixbite/cleverkeys/popover/SubkeyPopoverState.kt").readText()
    }

    private val directions: String by lazy {
        File("src/main/kotlin/tribixbite/cleverkeys/customization/SwipeDirection.kt").readText()
    }

    private val desc: String by lazy {
        val match = Regex(
            """<string name="gesture_subkey_popover_desc"[^>]*>(.*?)</string>""",
            RegexOption.DOT_MATCHES_ALL,
        ).find(baseStrings) ?: error("no gesture_subkey_popover_desc")
        match.groupValues[1].replace(Regex("\\s+"), " ").trim()
    }

    /** `SwipeDirection.clockwiseFromNorth()` — the order [primarySlot] walks. */
    private val clockwise = listOf("n", "ne", "e", "se", "s", "sw", "w", "nw")

    /** A layout `<key>`'s attribute map, from its `c`/`n`/`ne`/… attributes. */
    private fun keyAttrs(letter: String, source: String = layout): Map<String, String> {
        val keys = Regex("""<key ([^>]*)>""").findAll(source).map { match ->
            Regex("""(\w+)="([^"]*)"""").findAll(match.groupValues[1])
                .associate { it.groupValues[1] to it.groupValues[2] }
        }
        return keys.firstOrNull { it["c"] == letter }
            ?: error("the layout has no c=\"$letter\" key")
    }

    /** Printed hints only: `loc` markers are placement, never drawn (Keyboard2View's draw loop). */
    private fun printedHints(letter: String): Map<String, String> =
        keyAttrs(letter).filterKeys { it in clockwise }
            .filterValues { !it.startsWith("loc ") }

    /** The slot the popover preselects: the first printed hint in clockwise order. */
    private fun primarySlot(letter: String): String? =
        clockwise.firstOrNull { it in printedHints(letter) }

    /** The glyph a hold-release types: whatever that preselecting slot holds. */
    private fun heldGlyph(letter: String): String? =
        primarySlot(letter)?.let { printedHints(letter)[it] }

    private val glyphForWord = mapOf(
        "comma" to ",",
        "period" to ".",
        "colon" to ":",
        "semicolon" to ";",
        "plus" to "+",
        "left bracket" to "[",
        "right bracket" to "]",
        "left brace" to "{",
        "right brace" to "}",
        "left parenthesis" to "(",
        "right parenthesis" to ")",
    )

    // ── the owner's reference pair ─────────────────────────────────────────────────────

    @Test
    fun holdingKTypesLeftParenthesisAndHoldingTTypesLeftBracket() {
        assertEquals("hold on K must give `(`, as on the owner's Gboard", "(", heldGlyph("k"))
        assertEquals("hold on T must give `[`, as on the owner's Gboard", "[", heldGlyph("t"))
        // Nothing else in the default layout may claim those two, or KeyboardData.getKeys() —
        // keyed by value — would silently drop a position.
        for (letter in ('a'..'z')) {
            for ((slot, glyph) in printedHints(letter.toString())) {
                if (letter == 'k' || letter == 't') continue
                assertFalse(
                    "letter $letter $slot=$glyph is no longer unique in the layout",
                    glyph == "(" || glyph == "[",
                )
            }
        }
    }

    @Test
    fun everyLetterPrintsExactlyOneHintAndTypesItOnAHold() {
        for (letter in ('a'..'z')) {
            val hints = printedHints(letter.toString())
            assertEquals(
                "letter $letter must print exactly one corner hint (the calm Gboard look): $hints",
                1,
                hints.size,
            )
            val slot = hints.keys.single()
            assertEquals(
                "letter $letter prints $slot but the popover preselects " +
                    "${primarySlot(letter.toString())}, so hold and print would disagree",
                slot,
                primarySlot(letter.toString()),
            )
            assertEquals(
                "letter $letter must type the hint it prints on a hold-release",
                hints[slot],
                heldGlyph(letter.toString()),
            )
        }
    }

    // ── the copy's example ─────────────────────────────────────────────────────────────

    @Test
    fun theWorkedExampleNamesAKeyAndASymbolThatTheDefaultLayoutTypes() {
        val example = Regex("""hold (\w), let go, get an? ([a-z ]+?)\.""")
            .find(desc) ?: error("the description no longer has a worked example: $desc")
        val key = example.groupValues[1]
        val word = example.groupValues[2]
        val expected = glyphForWord[word] ?: error("unmapped example symbol '$word'")
        assertEquals(
            "holding '$key' and letting go types ${heldGlyph(key)}; the copy promises a $word",
            expected,
            heldGlyph(key),
        )
    }

    @Test
    fun theExampleNoLongerPromisesTheLeftBracketOnK() {
        assertFalse(
            "on the plain latn_qwerty_us k carries four brackets, so its north-first walk picks " +
                "`}` — that example was never true anywhere: $desc",
            desc.contains("hold k"),
        )
        val plainK = keyAttrs("k", plainLayout)
        assertEquals("plain k still holds `}` at the north-east", "}", plainK["ne"])
        assertEquals("plain k still holds `[` at the south-west", "[", plainK["sw"])
    }

    @Test
    fun theDescriptionStatesTheRuleTheCodeImplements() {
        assertTrue(
            "the copy says which slot is preselected, so a user can predict any key: $desc",
            desc.contains("clockwise from the top"),
        )
        assertEquals(
            "SwipeDirection.clockwiseFromNorth() is the order primary walks; a reorder here means " +
                "the description's rule is wrong",
            "listOf(N, NE, E, SE, S, SW, W, NW)",
            Regex("""clockwiseFromNorth\(\): List<SwipeDirection> = (listOf\([^)]*\))""")
                .find(directions)?.groupValues?.get(1),
        )
        assertTrue(
            "primary is still the first filled slot clockwise from north",
            popoverState.contains("firstOrNull { it !is PopoverSlot.Empty }?.direction"),
        )
        assertEquals(
            "the copy measures the north-first walk in the same direction the enum does",
            listOf("n", "ne", "e", "se", "s", "sw", "w", "nw"),
            clockwise,
        )
    }

    @Test
    fun theThreeSecondDwellInTheCopyIsTheConstantTheCodeUses() {
        assertTrue(
            "the description tells the user to rest 3 seconds: $desc",
            desc.contains("rest 3 seconds"),
        )
        val dwell = Regex("""const val DWELL_EDIT_MS = ([\d_]+)L""")
            .find(popoverState)?.groupValues?.get(1)?.replace("_", "")?.toInt() ?: -1
        assertEquals("DWELL_EDIT_MS is what 'rest 3 seconds' means", 3000, dwell)
    }
}
