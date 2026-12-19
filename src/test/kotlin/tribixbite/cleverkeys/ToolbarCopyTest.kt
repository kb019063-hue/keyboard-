package tribixbite.cleverkeys

import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test
import java.io.File

/**
 * "Show toolbar" described a row that stopped existing on 2026-11-28 — audit 2026-12-17.
 *
 * `toolbar_enable_desc` said:
 *
 *     A row of one-tap buttons above the suggestions: undo, copy, paste, cursor moves and more.
 *
 * Both halves were wrong by the time it shipped.
 *
 * 1. **Not a second row.** The toolbar and the suggestion strip are ONE 40 dp band: the toolbar
 *    takes it only while the strip has nothing to say, and the moment words, a message or the
 *    password toggle appear the strip keeps the band and draws just the tools button (left) and the
 *    microphone (right) itself (`SuggestionStripPolicy.stripTakesRow`,
 *    `KeyboardToolbar.setHiddenForStrip` / `rowEnds`). The two-row layout was what the owner
 *    rejected; the copy was never updated.
 * 2. **Not those buttons.** Copy, paste and the cursor moves were removed from the default set on
 *    purpose (`ToolbarConfig.DEFAULT_KEYS` is more_tools, undo, select_word, switch_clipboard,
 *    config, switch_gif, voice_typing), so three of the four named examples were not on the row.
 *
 * The description now describes the shared band, the switch that keeps the band for the strip, and
 * the buttons that are actually there. These tests keep it that way in both directions: change the
 * default buttons or the band policy and the copy has to follow.
 */
class ToolbarCopyTest {

    private fun read(path: String): String {
        val file = File(path)
        check(file.exists()) { "${file.path} not found — drift test must run with project root as CWD." }
        return file.readText()
    }

    private fun description(): String {
        val xml = read("res/values/strings.xml")
        return Regex("""<string name="toolbar_enable_desc">(.*?)</string>""", RegexOption.DOT_MATCHES_ALL)
            .find(xml)?.groupValues?.get(1)
            ?: error("toolbar_enable_desc is gone; this audit's copy no longer exists")
    }

    @Test
    fun theDescriptionNoLongerPromisesASecondRow() {
        val desc = description()
        assertWithMessage("the copy claims a row ABOVE the suggestions again — the toolbar shares " +
            "the strip's single 40 dp band")
            .that(desc).doesNotContain("above the suggestions")
        assertWithMessage("the copy must say the row is shared with the suggestions")
            .that(desc).contains("shares the row above the keys")
        assertWithMessage("the copy must name the switch that keeps the band for the strip — with " +
            "it on, the toolbar buttons never appear")
            .that(desc).contains("Always Show Suggestion Strip")
        assertWithMessage("the copy must say the strip carries its own two buttons when it takes " +
            "the band")
            .that(desc).contains("More Tools")
        assertWithMessage("...including the microphone end").that(desc).contains("Voice Typing")
    }

    @Test
    fun everyButtonTheCopyNamesIsOnTheToolbarByDefault() {
        // The wording the settings screen actually shows for each default button.
        val named = mapOf(
            "undo" to "undo",
            "select word" to "select_word",
            "clipboard" to "switch_clipboard",
            "settings" to "config",
            "more tools" to "more_tools",
            "gif" to "switch_gif",
            "voice typing" to "voice_typing",
        )
        val desc = description().lowercase()
        val defaults = ToolbarConfig.DEFAULT_KEYS
        val offenders = mutableListOf<String>()
        for ((text, command) in named) {
            if (!desc.contains(text)) continue
            if (command !in defaults) offenders += "the copy names \"$text\" but $command is not a " +
                "default button (defaults: $defaults)"
        }
        assertWithMessage("the copy advertises a button the shipped toolbar does not show")
            .that(offenders).isEmpty()
    }

    @Test
    fun theCopyDoesNotNameTheButtonsThatWereTakenOffTheDefaultRow() {
        val desc = description().lowercase()
        // Each of these was explicitly dropped from DEFAULT_KEYS (ToolbarConfig's KDoc: "redo/copy/
        // paste and the two cursor keys are all reachable by long-press and swipe").
        val dropped = listOf("copy", "paste", "redo", "cursor", "left/right")
        val offenders = dropped.filter { desc.contains(it) }
        assertWithMessage("the copy names a button that is no longer on the default toolbar: " +
            "$offenders — either put it back in ToolbarConfig.DEFAULT_KEYS or take it out of the copy")
            .that(offenders).isEmpty()
    }

    @Test
    fun theSharedRowPolicyStillMatchesWhatTheCopySays() {
        // Idle strip + a usable toolbar → the toolbar takes the band (the copy's "fills it only
        // while the strip has nothing to show").
        assertWithMessage("the toolbar no longer takes the band when the strip is idle")
            .that(SuggestionStripPolicy.stripTakesRow(occupied = false, toolbarCanFill = true, alwaysVisible = false))
            .isFalse()
        assertWithMessage("the strip no longer takes the band when it has content — the toolbar " +
            "would stack above it again")
            .that(SuggestionStripPolicy.stripTakesRow(occupied = true, toolbarCanFill = true, alwaysVisible = false))
            .isTrue()
        assertWithMessage("'Always Show Suggestion Strip' no longer keeps the band for the strip, so " +
            "the copy's caveat about it is wrong")
            .that(SuggestionStripPolicy.stripTakesRow(occupied = false, toolbarCanFill = true, alwaysVisible = true))
            .isTrue()
        assertWithMessage("the copy says 'up to 12'")
            .that(ToolbarConfig.MAX_TOOLBAR_KEYS).isEqualTo(12)
    }

    @Test
    fun theStripEndsAreToolsOnTheLeftAndTheMicOnTheRight() {
        val toolbar = read("src/main/kotlin/tribixbite/cleverkeys/KeyboardToolbar.kt")
        assertWithMessage("rowEnds() no longer puts More Tools at the start of the row")
            .that(Regex("""val start = if \(enabledRow\) rowEnd\(MORE_TOOLS\) else null""")
                .containsMatchIn(toolbar)).isTrue()
        assertWithMessage("rowEnds() no longer puts Voice Typing at the end of the row")
            .that(Regex("""start to rowEnd\(VOICE_TYPING\)""").containsMatchIn(toolbar)).isTrue()
        assertWithMessage("the band-sharing setter is gone; re-read this audit")
            .that(toolbar).contains("fun setHiddenForStrip(")
    }
}
