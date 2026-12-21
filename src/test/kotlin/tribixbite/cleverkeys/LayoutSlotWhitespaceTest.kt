package tribixbite.cleverkeys

import android.util.Log
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import io.mockk.every
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.w3c.dom.Element

/**
 * No accidental whitespace in a slot value.
 *
 * A slot value is what the key types. Exactly one shipped layout is allowed to carry a space
 * in one — `latn_qwerty_us_julow`, whose word shortcuts commit a word plus a trailing space
 * (`LayoutCatalogueTest` pins them as `"we "`-style). Everywhere else a space inside a value is
 * a typo, and `tools/check_layout.py` says so in `check_layout.output` on every preBuild — but
 * as a WARNING, which no test reads.
 *
 * The Colemak layout was carrying one: `w`'s north-east corner held `" ́"` — U+0020 followed
 * by U+0301 COMBINING ACUTE ACCENT — inherited verbatim from upstream Unexpected Keyboard.
 * North-east is the one corner calm rendering prints and the slot the subkey popover
 * preselects, so that key showed a stray floating accent and a swipe on it committed a space
 * and a combining mark, which attaches the accent to the *space* instead of to the letter
 * before it. It is now the `combining_aigu` key: the same U+0301, no space, and the key font's
 * dotted-circle label.
 *
 * This is the guard for that class: whitespace only in the documented word-shortcut layout, and
 * only as a single trailing space there.
 */
class LayoutSlotWhitespaceTest {

    private companion object {
        val LAYOUT_DIR = File("src/main/layouts")
        val RES_XML_DIR = File("res/xml")
        val COLEMAK = File(LAYOUT_DIR, "latn_colemak.xml")

        /** The one layout whose values are words plus a committed trailing space. */
        const val WORD_SHORTCUT_LAYOUT = "latn_qwerty_us_julow.xml"

        val SLOT_ATTRS: Set<String> = buildSet {
            addAll(listOf("c", "nw", "ne", "sw", "se", "w", "e", "n", "s"))
            for (i in 0..8) add("key$i")
        }
    }

    @Before
    fun setup() {
        mockkStatic(Log::class)
        every { Log.d(any(), any<String>()) } returns 0
        every { Log.i(any(), any<String>()) } returns 0
        every { Log.w(any(), any<String>()) } returns 0
        every { Log.e(any(), any<String>()) } returns 0
        every { Log.e(any(), any<String>(), any()) } returns 0
    }

    @After
    fun teardown() = unmockkAll()

    // ── helpers ──────────────────────────────────────────────────────────────────────

    private fun doc(file: File): Element =
        DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file).documentElement

    private fun layoutFiles(): List<File> {
        val fragments = (RES_XML_DIR.listFiles() ?: emptyArray())
            .filter { it.extension == "xml" }
            .filter { runCatching { doc(it).tagName }.getOrNull() in setOf("keyboard", "row") }
        return (LAYOUT_DIR.listFiles() ?: emptyArray())
            .filter { it.extension == "xml" }
            .sortedBy { it.name } + fragments.sortedBy { it.name }
    }

    private fun decode(value: String): String {
        val out = StringBuilder()
        var i = 0
        while (i < value.length) {
            val c = value[i]
            if (c == '\\' && i + 1 < value.length) {
                out.append(value[i + 1]); i += 2
            } else {
                out.append(c); i++
            }
        }
        return out.toString()
    }

    private fun everyKey(root: Element): List<Element> {
        val rows = root.getElementsByTagName("row")
        val keys = mutableListOf<Element>()
        for (r in 0 until rows.length) {
            val rowKeys = (rows.item(r) as Element).getElementsByTagName("key")
            for (k in 0 until rowKeys.length) keys += rowKeys.item(k) as Element
        }
        return keys
    }

    /** Every (attribute, decoded value) a key declares, `loc` markers excluded. */
    private fun slotsOf(root: Element): List<Pair<String, String>> =
        everyKey(root).flatMap { el ->
            SLOT_ATTRS.filter { el.hasAttribute(it) }
                .map { attr -> attr to decode(el.getAttribute(attr)) }
                .filterNot { (_, value) -> value.isEmpty() || value.startsWith("loc ") }
        }

    private fun keyWithCentre(root: Element, centre: String): Element? =
        everyKey(root).firstOrNull { it.getAttribute("c") == centre || it.getAttribute("key0") == centre }

    // ── the rule ─────────────────────────────────────────────────────────────────────

    /**
     * Red before the fix: `latn_colemak.xml` had `key0="w" key2=" ́"`, and
     * `check_layout.output` reported it as "unexpected whitespace" on every build.
     */
    @Test
    fun onlyTheWordShortcutLayoutPutsWhitespaceInAValue() {
        val offenders = mutableListOf<String>()
        for (file in layoutFiles()) {
            if (file.name == WORD_SHORTCUT_LAYOUT) continue
            for ((attr, value) in slotsOf(doc(file))) {
                if (value.any { it.isWhitespace() }) {
                    offenders += "${file.path}: $attr=${value.map { it.code.toString(16) }}"
                }
            }
        }
        assertWithMessage(
            "a whitespace inside a slot value types itself: U+0020 then a combining mark " +
                "attaches the accent to a space, not to the letter before it. Use the named " +
                "combining key instead (combining_aigu, combining_grave, …), which carries the " +
                "same codepoint with no space and prints a proper label"
        ).that(offenders).isEmpty()
    }

    /** The word-shortcut layout keeps its contract: a word, then exactly one trailing space. */
    @Test
    fun theWordShortcutLayoutUsesOneTrailingSpacePerValue() {
        val file = File(LAYOUT_DIR, WORD_SHORTCUT_LAYOUT)
        val values = slotsOf(doc(file)).map { it.second }
        val withSpace = values.filter { it.any { ch -> ch.isWhitespace() } }
        assertWithMessage("the julow layout still carries its word shortcuts")
            .that(withSpace).isNotEmpty()
        for (value in withSpace) {
            assertWithMessage("'$value' must end with exactly one trailing space")
                .that(value).endsWith(" ")
            assertWithMessage("'$value' must not have a second space")
                .that(value.dropLast(1).any { it.isWhitespace() }).isFalse()
            assertWithMessage("'$value' must be a word, not just a space")
                .that(value.trim()).isNotEmpty()
        }
    }

    // ── the fixed key ────────────────────────────────────────────────────────────────

    /** Colemak's `w` prints and types a real combining acute, not a space with one attached. */
    @Test
    fun colemak_wCornerIsTheCombiningAcuteKey() {
        val w = keyWithCentre(doc(COLEMAK), "w")
        assertWithMessage("the Colemak layout must still carry a 'w' key").that(w).isNotNull()
        // This file uses the numeric notation (key0..key8), so the north-east corner is `key2`
        // and the north-west one `key1` — the cardinals are the same slots.
        assertThat(w!!.getAttribute("key2")).isEqualTo("combining_aigu")
        // `loc accent_grave` on the north-west is untouched: this fix only replaced the value
        // that typed a space first.
        assertThat(w.getAttribute("key1")).isEqualTo("loc accent_grave")
    }

    /** …and that key really is U+0301 with no space in front of it. */
    @Test
    fun theCombiningAiguKeyCarriesTheMarkAlone() {
        val combining = KeyValue.getKeyByName("combining_aigu")
        assertThat(combining.getKind()).isEqualTo(KeyValue.Kind.Char)
        assertWithMessage("combining_aigu must be the bare combining acute")
            .that(combining.getChar()).isEqualTo('\u0301')
        assertWithMessage("the mark must not start with a space")
            .that(combining.getChar().isWhitespace()).isFalse()
    }
}
