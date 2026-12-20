package tribixbite.cleverkeys

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Audit guard for the subkey popover's worked example (2026-12-17).
 *
 * The settings description of the popover teaches the gesture with one concrete key: hold it, let
 * go, and a named symbol is typed. It used to say `hold k, let go, get a left bracket`.
 *
 * That is not what the keyboard does. The popover opens with its first filled slot already
 * selected, counting clockwise from the north ([tribixbite.cleverkeys.popover.SubkeyPopoverState]
 * `primary`), and on the shipped QWERTY `k` carries `{` at the northwest, `}` at the northeast,
 * `[` at the southwest and `]` at the southeast — so the northeast `}` wins and a hold-release on k
 * types `}`. The left bracket the copy promised is one slot away, and the same sentence then tells
 * the user to "slide back to the middle for the plain letter", which is a different action again.
 *
 * `v` is the key the description names now: its only subkey is the southwest `,`, so the example
 * holds whatever the slot order is. This test recomputes that example from the layout file and
 * from the shipping constants instead of trusting the prose — change k/v's subkeys, reorder the
 * directions, or change the dwell time, and the sentence has to change with them.
 */
class SubkeyPopoverExampleCopyTest {

    private val baseStrings: String by lazy { File("res/values/strings.xml").readText() }

    private val layout: String by lazy {
        // The layout the keyboard starts on; the example has to be true there.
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

    /** A layout `<key>`'s direction → glyph map, from its `c`/`n`/`ne`/… attributes. */
    private fun keyAttrs(letter: String): Map<String, String> {
        val match = Regex("""<key ([^/]*\bc="$letter"[^/]*)/>""").find(layout)
            ?: error("latn_qwerty_us.xml has no c=\"$letter\" key")
        return Regex("(\\w+)=\"([^\"]*)\"").findAll(match.groupValues[1])
            .associate { it.groupValues[1] to it.groupValues[2] }
    }

    /** The slot the popover selects on open: the first direction that holds something. */
    private fun primarySlot(letter: String): String? {
        val attrs = keyAttrs(letter)
        return clockwise.firstOrNull { it in attrs }
    }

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
    )

    // ── the example ─────────────────────────────────────────────────────────────────────

    @Test
    fun theWorkedExampleNamesAKeyAndASymbolThatTheLayoutActuallyProduces() {
        val example = Regex("""hold (\w), let go, get an? ([a-z ]+?)\.""")
            .find(desc) ?: error("the description no longer has a worked example: $desc")
        val key = example.groupValues[1]
        val word = example.groupValues[2]
        val expected = glyphForWord[word] ?: error("unmapped example symbol '$word'")

        val slot = primarySlot(key)
            ?: error("the layout has no filled subkey on '$key'")
        assertEquals(
            "holding '$key' and letting go types its $slot subkey; the copy promises a $word",
            expected,
            keyAttrs(key)[slot],
        )
    }

    @Test
    fun theExampleNoLongerPromisesTheLeftBracketOnK() {
        assertFalse(
            "k's northeast `}` is its first filled slot clockwise from north, so the left bracket " +
                "was one slot away from what the keyboard types: $desc",
            desc.contains("left bracket"),
        )
        // Keep the trap visible: if k ever gains a northeast-free layout, the reasoning above is
        // what a future edit has to re-check.
        val k = keyAttrs("k")
        assertEquals("k's northeast subkey is still `}`", "}", k["ne"])
        assertEquals("k's southwest subkey is still `[`", "[", k["sw"])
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
