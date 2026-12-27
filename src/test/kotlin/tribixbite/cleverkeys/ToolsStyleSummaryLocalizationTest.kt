package tribixbite.cleverkeys

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

/**
 * The Toolbar card's Tools-panel summary read `"Cards · 3 cols · Blue"` on every device: the
 * shape and colour names came from `stringResource`, but the count word was a Kotlin literal, so
 * 21 locales showed English there (and cs/pl/ru/uk/lv got the wrong count form — "5 колонок"
 * needs the `many` item, "2 колонки" the `few` one).
 *
 * The summary is now a `<plurals>`. These tests pin both halves: the resource is present and
 * genuinely translated in every shipped locale, and the composable reads it instead of
 * re-introducing a hand-written template. Placeholders are checked per quantity item because a
 * single missing `%2$d` in one branch is a runtime [IllegalFormatException] only when that
 * branch happens to be selected.
 */
class ToolsStyleSummaryLocalizationTest {

    private val name = "tools_style_summary"

    /** The three arguments the runtime call supplies; every quantity item must keep all three. */
    private val placeholderOne = "%1\$s"
    private val placeholderCount = "%2\$d"
    private val placeholderThree = "%3\$s"

    private val localeDirs: List<File> = File("res").listFiles().orEmpty()
        .filter { it.isDirectory && it.name.startsWith("values-") }
        .filter { it.name != "values-night" && it.name != "values-v29" }
        .sortedBy { it.name }

    private fun doc(file: File) = DocumentBuilderFactory.newInstance().apply {
        isNamespaceAware = false
        isValidating = false
        setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false)
    }.newDocumentBuilder().parse(file)

    private fun elements(file: File): List<Element> {
        val children = doc(file).documentElement.childNodes
        val out = ArrayList<Element>(children.length)
        for (i in 0 until children.length) {
            (children.item(i) as? Element)?.let(out::add)
        }
        return out
    }

    /** quantity -> text for one `<plurals>`, or null when the file has no such element. */
    private fun pluralItems(file: File, plural: String): Map<String, String>? {
        val element = elements(file).firstOrNull {
            it.tagName == "plurals" && it.getAttribute("name") == plural
        } ?: return null
        val items = LinkedHashMap<String, String>()
        val itemNodes = element.getElementsByTagName("item")
        for (i in 0 until itemNodes.length) {
            val item = itemNodes.item(i) as Element
            items[item.getAttribute("quantity")] = item.textContent.orEmpty()
        }
        return items
    }

    private val defaultItems: Map<String, String> by lazy { pluralItems(File("res/values/strings.xml"), name)!! }

    @Test
    fun englishDeclaresTheCountPhraseAsAPlural() {
        val items = defaultItems
        assertEquals("the English summary must ship a singular and a plural form", setOf("one", "other"), items.keys)
        assertEquals("%1\$s · %2\$d column · %3\$s", items.getValue("one").trim())
        assertEquals("%1\$s · %2\$d columns · %3\$s", items.getValue("other").trim())
        for ((quantity, text) in items) {
            for (placeholder in listOf(placeholderOne, placeholderCount, placeholderThree)) {
                assertTrue(
                    "res/values/strings.xml: $name#$quantity dropped $placeholder — the runtime call " +
                        "passes three arguments and formatting would throw",
                    text.contains(placeholder)
                )
            }
        }
    }

    @Test
    fun everyShippedLocaleTranslatesTheCountAndKeepsThePlaceholders() {
        assertEquals("expected the 21 shipped locale directories", 21, localeDirs.size)
        val problems = mutableListOf<String>()
        for (dir in localeDirs) {
            val file = File(dir, "strings.xml")
            val items = pluralItems(file, name)
            if (items == null) {
                problems += "${dir.name}: missing <plurals name=\"$name\"> (falls back to English)"
                continue
            }
            // Same quantity set the locale already uses for the GIF grid's column count, so a
            // locale that inflects there cannot silently lose the inflection here.
            val reference = pluralItems(file, "gif_grid_columns_display")?.keys
            if (reference != null && reference != items.keys) {
                problems += "${dir.name}: quantities ${items.keys} but gif_grid_columns_display has $reference"
            }
            for ((quantity, text) in items) {
                for (placeholder in listOf(placeholderOne, placeholderCount, placeholderThree)) {
                    if (!text.contains(placeholder)) {
                        problems += "${dir.name}: $name#$quantity dropped $placeholder"
                    }
                }
                val english = defaultItems[quantity] ?: defaultItems.getValue("other")
                if (text.trim() == english.trim()) {
                    problems += "${dir.name}: $name#$quantity is the English copy"
                }
            }
        }
        assertTrue(problems.joinToString("\n"), problems.isEmpty())
    }

    @Test
    fun theCardSummaryReadsThePluralInsteadOfItsOwnTemplate() {
        val source = File(
            "src/main/kotlin/tribixbite/cleverkeys/ui/settings/ToolsStyleDialog.kt"
        )
        assertTrue("source file missing — run from the project root", source.isFile)
        val text = source.readText()
        assertTrue(
            "toolsStyleSummary must format R.plurals.$name so the count word is translated",
            text.contains("pluralStringResource(") && text.contains("R.plurals.$name")
        )
        // The old template was `"$shapeName · ${n} cols · $accentName"`; the count word directly
        // followed by the separator is what identifies it (a plain " cols" also hits the
        // `== cols` / `columns = cols` locals in the column picker).
        assertTrue(
            "the hand-written \"cols\" template came back; the plural resource is dead code again",
            !text.contains("cols ·")
        )
        assertTrue(
            "the count and the shape/accent names must be passed to the plural, not re-interpolated",
            text.contains("style.effectiveColumns,")
        )
    }

    /** A stale resource is dead weight; the plural must still be the one the card uses. */
    @Test
    fun thePluralIsTheOneActuallyRendered() {
        val text = File(
            "src/main/kotlin/tribixbite/cleverkeys/ui/settings/ToolsStyleDialog.kt"
        ).readText()
        val calls = Regex("R\\.plurals\\.(tools_style_[a-z_]+)").findAll(text).map { it.groupValues[1] }.toSet()
        assertEquals(setOf(name), calls)
        assertNotEquals("plural must not collapse to a single form", 1, defaultItems.size)
    }
}
