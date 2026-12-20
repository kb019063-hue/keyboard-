package tribixbite.cleverkeys

import android.util.Log
import android.util.Xml
import com.google.common.truth.Truth.assertWithMessage
import io.mockk.every
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import java.io.File
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.kxml2.io.KXmlParser

/**
 * The `?123` pane half of the owner's symbol model (2026-12-17).
 *
 * The owner asked for the Gboard arrangement: "All the letters have one symbol when you
 * hold the letter. The rest are found by pressing the number option to switch where you
 * can find all the symbols." The letters half is pinned by [StyleLayoutsTest] (one
 * north-east hint per letter, no key carrying two). This file pins the second half, which
 * had drifted: the default layout's letters page deliberately no longer carries the rare
 * symbols, so `src/main/layouts/numeric.xml` is the ONLY place a user can reach symbols
 * such as `~`, `|`, `\`, `±`, `√`, `Σ` and `÷` — and calm rendering
 * ([CornerLabelPolicy], the shipped default) draws at most one corner per key, only on a
 * key whose centre types a character.
 *
 * Before the 2026-12-17 promotion those seven symbols sat on corners that are never
 * drawn: `~`/`!` on the pane's `loc esc` cell, `|`/`\` on its `loc tab` cell, `±` on the
 * `enter` cell, `√`/`Σ`/`÷` under a printed sibling. Holding those keys did not help
 * either — the subkey popover only starts on a key that types a character — so on the
 * default layout the only way to type them was to guess that an unlabelled corner of an
 * Esc/Tab/Enter key exists and swipe it. That is exactly what "press ?123 and find all
 * the symbols" is not.
 *
 * Contract pinned here, over the REAL production parser ([KeyboardData.load_string_exn],
 * with kxml2 substituted for the off-device `android.util.Xml` stub):
 *
 *  - every symbol the pane carries but the letters page does not is a PRINTED slot, i.e.
 *    it is the corner [CornerLabelPolicy] draws on some character-centred key;
 *  - the four symbols with no other home at all (`~ | \ ±`) are printed on their own
 *    keys, so the fix cannot silently regress;
 *  - no printable symbol sits, alone, on a command-centred cell (`loc esc`, `loc tab`,
 *    `space`, `enter`, …) — those cells draw no hint and never open the popover;
 *  - no symbol appears twice on the pane (the parser keys a key's values by `KeyValue`,
 *    so a duplicate silently drops one position);
 *  - letters page + pane still covers every printable ASCII character besides A–Z, so
 *    nothing was lost in the move.
 */
class NumericPaneSymbolVisibilityTest {

    private companion object {
        val LAYOUT_DIR = File("src/main/layouts")
        val LETTERS = File(LAYOUT_DIR, "latn_qwerty_us_gboard_style.xml")
        val PANE = File(LAYOUT_DIR, "numeric.xml")

        /**
         * Calm-mode corner priority, matching [CornerLabelPolicy.PRIORITY] in order:
         * north-east, north-west, south-east, south-west, west, east, north, south.
         */
        val PRINT_ORDER = intArrayOf(2, 1, 4, 3, 5, 6, 7, 8)

        /** Printable ASCII minus A–Z: what the two pages have to cover together. */
        val REQUIRED: Set<Char> =
            ((33..126).map { it.toChar() } - ('A'..'Z').toSet()).toSet()
    }

    @Before
    fun setup() {
        mockkStatic(Log::class)
        every { Log.d(any(), any<String>()) } returns 0
        every { Log.i(any(), any<String>()) } returns 0
        every { Log.w(any(), any<String>()) } returns 0
        every { Log.e(any(), any<String>()) } returns 0
        every { Log.e(any(), any<String>(), any()) } returns 0
        mockkStatic(Xml::class)
        every { Xml.newPullParser() } answers { KXmlParser() }
    }

    @After
    fun teardown() = unmockkAll()

    // ── helpers ──────────────────────────────────────────────────────────────────────

    private fun parse(file: File): KeyboardData = KeyboardData.load_string_exn(file.readText())

    private fun keys(data: KeyboardData): List<KeyboardData.Key> =
        data.rows.flatMap { row -> row.keys }

    /** A slot as the user experiences it: a single character, or null for commands/`loc`. */
    private fun charAt(key: KeyboardData.Key, slot: Int): Char? {
        val value = key.getKeyValue(slot) ?: return null
        if (key.keyHasFlag(slot, KeyboardData.Key.F_LOC)) return null
        if (value.getKind() != KeyValue.Kind.Char) return null
        val c = value.getChar()
        return if (c == '\u0000') null else c
    }

    /** Every character a page can type, centres included. */
    private fun characters(data: KeyboardData): List<Char> =
        keys(data).flatMap { key -> (0..8).mapNotNull { charAt(key, it) } }

    /**
     * The one character calm rendering prints on a key: the highest-priority corner of a
     * key whose centre types a character, or null when the key draws no hint at all.
     */
    private fun printedChar(key: KeyboardData.Key): Char? {
        val centre = key.getKeyValue(0) ?: return null
        if (key.keyHasFlag(0, KeyboardData.Key.F_LOC)) return null
        if (!CornerLabelPolicy.isCharacterKind(centre.getKind())) return null
        for (slot in PRINT_ORDER) {
            charAt(key, slot)?.let { return it }
        }
        return null
    }

    private fun centreChar(key: KeyboardData.Key): Char? = charAt(key, 0)

    // ── the model ────────────────────────────────────────────────────────────────────

    /**
     * Red before the fix: `~`, `|`, `\`, `±`, `√`, `Σ` and `÷` were pane-only and unprinted,
     * so the default layout could only type them by an unlabelled corner swipe.
     */
    @Test
    fun everySymbolThePaneCarriesButTheLettersDoNot_isPrinted() {
        val letters = characters(parse(LETTERS)).toSet()
        val pane = parse(PANE)
        val paneOnly = characters(pane).toSet() - letters
        val printed = keys(pane).mapNotNull { printedChar(it) }.toSet()

        assertWithMessage("pane-only symbols (the model says ?123 is where you find them)")
            .that(paneOnly).isNotEmpty()
        val invisible = paneOnly.filter { it !in printed }
        assertWithMessage(
            "these symbols exist only on the ?123 pane but are never drawn: calm mode " +
                "prints one corner per character key, and a command-centred cell " +
                "(esc/tab/space/enter) prints none and cannot open the subkey popover — " +
                "move them into a character key's printed corner"
        ).that(invisible).isEmpty()
    }

    /** The four symbols with no other home on the default layout, on the keys that print them. */
    @Test
    fun theSymbolsWithNoOtherHome_arePrintedOnTheirOwnKeys() {
        val pane = keys(parse(PANE))
        val expected = mapOf(
            '4' to '~',   // was a corner of the `loc esc` cell: never drawn, no popover
            '5' to '|',   // was a corner of the `loc tab` cell
            '6' to '\\',  // was a corner of the `loc tab` cell
            '0' to '±',   // was a corner of the `enter` cell
        )
        for ((centre, symbol) in expected) {
            val key = pane.firstOrNull { centreChar(it) == centre }
            assertWithMessage("the ?123 pane must still carry a '$centre' key")
                .that(key).isNotNull()
            assertWithMessage("'$centre' on the ?123 pane must print '$symbol'")
                .that(printedChar(key!!)).isEqualTo(symbol)
        }
    }

    /**
     * A printable symbol alone on a command-centred cell is invisible twice over: calm
     * mode draws no corner there and the popover cannot start there. The letters page must
     * therefore already carry it.
     */
    @Test
    fun noSymbolIsHiddenAloneOnACommandCentredCell() {
        val letters = characters(parse(LETTERS)).toSet()
        val offenders = mutableListOf<String>()
        for (key in keys(parse(PANE))) {
            if (centreChar(key) != null) continue
            for (slot in 1..8) {
                val symbol = charAt(key, slot) ?: continue
                if (symbol !in letters) {
                    offenders += "'$symbol' on slot $slot of centre " +
                        key.getKeyValue(0)?.getKind()
                }
            }
        }
        assertWithMessage(
            "symbols with no other home were parked on a cell that prints nothing and " +
                "cannot open the subkey popover"
        ).that(offenders).isEmpty()
    }

    /** KeyValue-keyed parsing drops a duplicated position, so repeats must not exist. */
    @Test
    fun noSymbolAppearsTwiceOnThePane() {
        val pane = characters(parse(PANE))
        val repeated = pane.groupingBy { it }.eachCount().filterValues { it > 1 }
        assertWithMessage("duplicated pane symbols (one position is silently lost)")
            .that(repeated).isEmpty()
    }

    /** Nothing was lost in the move: the two pages still cover every printable character. */
    @Test
    fun lettersPageAndPaneStillCoverEveryPrintableCharacter() {
        val reachable = characters(parse(LETTERS)).toSet() + characters(parse(PANE)).toSet()
        assertWithMessage("each of these is typed nowhere on the default layout")
            .that(REQUIRED.filter { it !in reachable }).isEmpty()
    }
}
