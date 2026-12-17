package tribixbite.cleverkeys.clipboard

import com.google.common.truth.Truth.assertWithMessage
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Test
import org.w3c.dom.Element

/**
 * Wiring for Gboard's "paste only part of a clipped item" (2026-12-17).
 *
 * `ClipboardSectionsTest` proves the detector finds the right fragments. This test proves the
 * fragments reach the user: the held-clip sheet asks the detector about a text clip, offers one
 * entry per section after "Paste", and pastes the fragment — not the whole clip — when one is
 * tapped. It also pins the label string's presence in the base resources and in every shipped
 * locale, the same 22-file rule the clipboard row's content descriptions follow.
 *
 * Pure JVM — reads sources and XML straight off disk, with the project root as CWD.
 */
class ClipboardPartialPasteWiringTest {

    private fun source(path: String): String {
        val file = File(path)
        check(file.exists()) { "${file.path} not found — drift test must run with project root as CWD." }
        return file.readText()
    }

    private val sheet: String by lazy {
        source("src/main/kotlin/tribixbite/cleverkeys/clipboard/ClipboardHistoryView.kt")
            .substringAfter("private fun showEntryActions(")
            .substringBefore("fun copyEntryToSystemClipboard(")
    }

    @Test
    fun theSheetAsksTheDetectorAboutTextClips() {
        assertWithMessage(
            "the held-clip sheet must offer ClipboardSections.sectionsOf(entry.content) — " +
                "without it Gboard's partial paste never reaches the user"
        ).that(sheet).contains("ClipboardSections.sectionsOf(entry.content)")
        assertWithMessage("media clips have no text sections to offer")
            .that(sheet).contains("if (!entry.isMedia)")
    }

    @Test
    fun anOfferPastesOnlyTheFragment() {
        assertWithMessage(
            "a partial-paste entry must commit the fragment, not the whole clip"
        ).that(sheet).contains("ClipboardHistoryService.paste(section.text)")
        assertWithMessage(
            "the fragment offer must also close the pane, like the whole-clip Paste entry"
        ).that(sheet).contains("onPasteDone?.invoke()")
    }

    @Test
    fun everyOfferIsLabelledWithTheFragment() {
        assertWithMessage("the sheet must label a fragment with the new string")
            .that(sheet).contains("R.string.clipboard_action_paste_part")
        assertWithMessage("the label carries the shortened fragment")
            .that(sheet).contains("ClipboardSections.labelSnippet(section)")
    }

    @Test
    fun theLabelExistsInTheBaseResourcesAndEveryShippedLocale() {
        val localeFiles = File("res").listFiles { f ->
            f.isDirectory && (f.name == "values" || f.name.startsWith("values-")) &&
                File(f, "strings.xml").exists()
        }!!.sortedBy { it.name }
        assertWithMessage("expected the full 22-locale strings set")
            .that(localeFiles.size).isEqualTo(22)

        val factory = DocumentBuilderFactory.newInstance()
        for (dir in localeFiles) {
            val root: Element = factory.newDocumentBuilder()
                .parse(File(dir, "strings.xml")).documentElement
            val strings = root.getElementsByTagName("string")
            var found = false
            for (i in 0 until strings.length) {
                val element = strings.item(i) as Element
                if (element.getAttribute("name") == "clipboard_action_paste_part") {
                    found = true
                    assertWithMessage("${dir.name}: the label must keep the %1\$s placeholder")
                        .that(element.textContent).contains("%1\$s")
                }
            }
            assertWithMessage("${dir.name}/strings.xml has no clipboard_action_paste_part")
                .that(found).isTrue()
        }
    }
}
