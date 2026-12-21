package tribixbite.cleverkeys

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Test
import org.w3c.dom.Element

/**
 * One layout file, one slot per value.
 *
 * `KeyboardData.getKeys()` builds a `Map<KeyValue, KeyPos>` and `KeyValue` equality is by
 * value, so two slots carrying the same thing leave ONE position behind: the later row
 * overwrites the earlier one. The layouts say so in their own headers ("`KeyboardData.getKeys()`
 * is keyed by value, so a duplicate silently loses one position"), and every layout edit that
 * wanted a symbol twice had to move it somewhere else instead
 * (`docs/GBOARD-HOLD-SYMBOLS-2026-12-17.md`, the f/h and e/c substitutions).
 *
 * Nothing checked it, and the shipped Greek/Math pane carried a repeat: `⌀` on `υ`'s
 * north-west corner *and* on `ϡ`'s. This pins the rule over every shipped layout and every
 * pane/row fragment in `res/xml`, and pins the two places where the default layout's header
 * explains a *missing* Gboard gesture, so the explanation cannot quietly become false again:
 *
 *  - the comma's empty up-corner (the emoji switch already stands on its own key, and a second
 *    `switch_emoji` value would be dropped);
 *  - the period's missing `? ! ' - :` popup (those five glyphs are letter hints, so copies
 *    here would cost one position of each pair).
 *
 * Strict XML parsing on purpose: an XML comment may not contain `--`, and `numeric.xml` learned
 * that the hard way (`NumpadKeySizeTest` caught it, not `android.util.Xml`).
 */
class LayoutKeyValueUniquenessTest {

    private companion object {
        val LAYOUT_DIR = File("src/main/layouts")
        val RES_XML_DIR = File("res/xml")
        val DEFAULT_LAYOUT = File(LAYOUT_DIR, "latn_qwerty_us_gboard_style.xml")

        /** Centre + eight corner names, in both notations the shipped files use. */
        val SLOT_ATTRS: Set<String> = buildSet {
            addAll(listOf("c", "nw", "ne", "sw", "se", "w", "e", "n", "s"))
            for (i in 0..8) add("key$i")
        }
    }

    // ── helpers ──────────────────────────────────────────────────────────────────────

    private fun doc(file: File): Element =
        DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file).documentElement

    /**
     * Layouts the rule applies to: every `<keyboard>` in `src/main/layouts`, plus every
     * `<keyboard>`/`<row>` fragment in `res/xml` (the panes and the borrowed number/bottom
     * rows). `res/xml` also holds `method.xml`, the backup rules and the like; those have no
     * keys and are skipped by the root check.
     */
    private fun layoutFiles(): List<File> {
        val fragments = (RES_XML_DIR.listFiles() ?: emptyArray())
            .filter { it.extension == "xml" }
            .filter { runCatching { doc(it).tagName }.getOrNull() in setOf("keyboard", "row") }
        return (LAYOUT_DIR.listFiles() ?: emptyArray())
            .filter { it.extension == "xml" }
            .sortedBy { it.name } + fragments.sortedBy { it.name }
    }

    /** The layout grammar's single-character escape: `\#` is `#`, `\\` is `\`. */
    private fun decode(value: String): String {
        val out = StringBuilder()
        var i = 0
        while (i < value.length) {
            val c = value[i]
            if (c == '\\' && i + 1 < value.length) {
                out.append(value[i + 1])
                i += 2
            } else {
                out.append(c)
                i++
            }
        }
        return out.toString()
    }

    /** Values that appear in more than one slot of the file, with both locations. */
    private fun duplicates(root: Element): Map<String, List<String>> {
        val seen = HashMap<String, MutableList<String>>()
        val rows = root.getElementsByTagName("row")
        for (r in 0 until rows.length) {
            val keys = (rows.item(r) as Element).getElementsByTagName("key")
            for (k in 0 until keys.length) {
                val el = keys.item(k) as Element
                for (attr in SLOT_ATTRS) {
                    if (!el.hasAttribute(attr)) continue
                    val value = decode(el.getAttribute(attr))
                    if (value.isEmpty() || value.startsWith("loc ")) continue
                    seen.getOrPut(value) { mutableListOf() }
                        .add("row ${r + 1} key ${k + 1} ($attr)")
                }
            }
        }
        return seen.filterValues { it.size > 1 }
    }

    /** value -> number of slots carrying it, over a whole layout. */
    private fun countsOf(root: Element): Map<String, Int> {
        val counts = HashMap<String, Int>()
        for (el in everyKey(root)) {
            for (attr in SLOT_ATTRS) {
                if (!el.hasAttribute(attr)) continue
                val value = decode(el.getAttribute(attr))
                if (value.isEmpty() || value.startsWith("loc ")) continue
                counts[value] = (counts[value] ?: 0) + 1
            }
        }
        return counts
    }

    /** Every `<key>` element, row by row. */
    private fun everyKey(root: Element): List<Element> {
        val rows = root.getElementsByTagName("row")
        val keys = mutableListOf<Element>()
        for (r in 0 until rows.length) {
            val rowKeys = (rows.item(r) as Element).getElementsByTagName("key")
            for (k in 0 until rowKeys.length) keys += rowKeys.item(k) as Element
        }
        return keys
    }

    // ── the rule ─────────────────────────────────────────────────────────────────────

    /**
     * Red before the fix: `res/xml/greekmath.xml` carried `⌀` on `υ` (north-west) and on `ϡ`
     * (north-west), i.e. one of the two positions was invisible to every `getKeys()` lookup.
     */
    @Test
    fun noShippedLayoutRepeatsAValue() {
        val offenders = mutableListOf<String>()
        for (file in layoutFiles()) {
            val dups = duplicates(doc(file))
            if (dups.isEmpty()) continue
            offenders += dups.entries.joinToString("; ") { (value, places) ->
                "'$value' at ${places.joinToString(" and ")} of ${file.path}"
            }
        }
        assertWithMessage(
            "a value repeated inside one layout loses one position: KeyboardData.getKeys() " +
                "is a Map keyed by KeyValue, so the later row overwrites the earlier one. Move " +
                "the symbol to a key that has no copy of it (the layouts call this \"the " +
                "nearest distinct symbol\"), rather than adding a second slot"
        ).that(offenders).isEmpty()
    }

    /** The guard has something to check: the file set is not empty and covers the panes. */
    @Test
    fun theGuardedFileSetCoversTheLayoutsAndThePanes() {
        val names = layoutFiles().map { it.name }
        // 89 shipped layouts plus the five res/xml fragments (numpad, greekmath, the two
        // number rows and the bottom row). A shrinking count means the filter stopped seeing
        // files, which would make the rule above pass for the wrong reason.
        assertThat(names.size).isGreaterThan(89)
        assertThat(names).contains("latn_qwerty_us_gboard_style.xml")
        assertThat(names).contains("numeric.xml")
        assertThat(names).contains("greekmath.xml")
    }

    // ── the default layout's documented map ──────────────────────────────────────────

    /**
     * The five hints the header says moved onto letters when the comma and period were left
     * bare. If one of these moves, the header has to move with it.
     */
    @Test
    fun defaultLayout_carriesTheHintsItsHeaderSaysMovedOntoTheLetters() {
        val root = doc(DEFAULT_LAYOUT)
        val keys = everyKey(root)
        val expected = mapOf("m" to "?", "n" to "!", "v" to ":", "f" to "-", "e" to "'")
        for ((letter, symbol) in expected) {
            val key = keys.firstOrNull { it.getAttribute("c") == letter }
            assertWithMessage("the default layout must still carry a '$letter' key")
                .that(key).isNotNull()
            assertWithMessage("'$symbol' must be the hint printed on '$letter' (the header says so)")
                .that(key!!.getAttribute("ne")).isEqualTo(symbol)
        }
        // The duplicates the header warns about cannot exist: each of these occupies exactly one
        // slot in the whole file, which is why a period popup or a comma-emoji copy is impossible.
        val counts = countsOf(root)
        for (value in listOf("?", "!", ":", "-", "'", ",", ".", "switch_emoji")) {
            assertWithMessage("'$value' must appear exactly once on the default layout")
                .that(counts[value] ?: 0).isEqualTo(1)
        }
    }

    /** The comma's corners the header names, and the emoji switch standing alone. */
    @Test
    fun defaultLayout_commaCornersAreTheOnesTheHeaderNames() {
        val root = doc(DEFAULT_LAYOUT)
        val rows = root.getElementsByTagName("row")
        val bottom = rows.item(rows.length - 1) as Element
        val keys = bottom.getElementsByTagName("key")
        val comma = (0 until keys.length)
            .map { keys.item(it) as Element }
            .first { it.getAttribute("c") == "," }
        assertThat(comma.getAttribute("nw")).isEqualTo("loc change_method")
        assertThat(comma.getAttribute("sw")).isEqualTo("loc switch_clipboard")
        assertThat(comma.getAttribute("se")).isEqualTo("switch_gif")
        assertThat(comma.getAttribute("s")).isEqualTo("switch_back_clipboard")
        // The up corner is empty on purpose: the emoji key owns `switch_emoji`.
        assertWithMessage("the comma's up corner must stay empty (switch_emoji lives on its own key)")
            .that(comma.hasAttribute("n")).isFalse()
        assertThat(comma.hasAttribute("ne")).isFalse()

        val emojiKeys = (0 until keys.length)
            .map { keys.item(it) as Element }
            .filter { it.getAttribute("c") == "switch_emoji" }
        assertThat(emojiKeys).hasSize(1)
    }

    /** The period really is bare: no punctuation popup, no duplicate of a letter hint. */
    @Test
    fun defaultLayout_periodIsBareAsTheHeaderSays() {
        val rows = doc(DEFAULT_LAYOUT).getElementsByTagName("row")
        val bottom = rows.item(rows.length - 1) as Element
        val keys = bottom.getElementsByTagName("key")
        val period = (0 until keys.length)
            .map { keys.item(it) as Element }
            .first { it.getAttribute("c") == "." }
        val corners = listOf("nw", "ne", "sw", "se", "w", "e", "n", "s")
            .filter { period.hasAttribute(it) }
        assertWithMessage(
            "the period carries no corners: Gboard prints a bare period there, and the " +
                "punctuation lives on M/N/V/F/E instead"
        ).that(corners).isEmpty()
    }
}
