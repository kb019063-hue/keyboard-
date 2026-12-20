package tribixbite.cleverkeys

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Audit guard for the empty suggestion strip's hint (2026-12-17).
 *
 * The row keeps its 40 dp space all the time (the owner's "it moves when typing" fix), and with
 * nothing else to show it prints `SuggestionStripBandPolicy.Placeholder.Hint` — which used to be
 * the single text "Swipe to type", unconditionally. With swipe typing switched off (Settings →
 * Swipe typing), the strip still told the user to swipe, on a keyboard that no longer decodes a
 * swipe into a word. A hint that invites a gesture the keyboard will not honour is worse than no
 * hint, because the user reads it as a broken keyboard rather than as a disabled feature.
 *
 * The hint now follows the setting: "Swipe to type" while swiping types, "Type to see suggestions"
 * when it does not — the truth, since word prediction is what fills the row.
 */
class SuggestionStripHintCopyTest {

    private val bar: String by lazy {
        File("src/main/kotlin/tribixbite/cleverkeys/SuggestionBar.kt").readText()
    }

    private val baseStrings: Map<String, String> by lazy {
        val text = File("res/values/strings.xml").readText()
        Regex("""<string name="([^"]+)"[^>]*>(.*?)</string>""", RegexOption.DOT_MATCHES_ALL)
            .findAll(text)
            .associate { it.groupValues[1] to it.groupValues[2] }
    }

    // ── the policy ──────────────────────────────────────────────────────────────────────

    @Test
    fun anEmptyFieldGetsTheHintThatMatchesTheSetting() {
        assertEquals(
            SuggestionStripBandPolicy.Placeholder.Hint(swipeTypingEnabled = true),
            SuggestionStripBandPolicy.placeholder(
                passwordField = false, textBeforeCursor = "", swipeTypingEnabled = true,
            ),
        )
        assertEquals(
            SuggestionStripBandPolicy.Placeholder.Hint(swipeTypingEnabled = false),
            SuggestionStripBandPolicy.placeholder(
                passwordField = false, textBeforeCursor = "", swipeTypingEnabled = false,
            ),
        )
        assertEquals(
            SuggestionStripBandPolicy.Placeholder.Hint(swipeTypingEnabled = false),
            SuggestionStripBandPolicy.placeholder(
                passwordField = false, textBeforeCursor = null, swipeTypingEnabled = false,
            ),
        )
    }

    @Test
    fun theHintSettingCannotLeakIntoPasswordModeOrTheWordEcho() {
        assertEquals(
            SuggestionStripBandPolicy.Placeholder.None,
            SuggestionStripBandPolicy.placeholder(
                passwordField = true, textBeforeCursor = "", swipeTypingEnabled = false,
            ),
        )
        assertEquals(
            SuggestionStripBandPolicy.Placeholder.LastWord("call"),
            SuggestionStripBandPolicy.placeholder(
                passwordField = false, textBeforeCursor = "Yoo, call", swipeTypingEnabled = false,
            ),
        )
    }

    // ── the view ───────────────────────────────────────────────────────────────────────

    @Test
    fun theBarReadsTheLiveSettingAndPicksTheHint() {
        val service = File("src/main/kotlin/tribixbite/cleverkeys/CleverKeysService.kt").readText()
        assertTrue(
            "the bar must pass its swipe-typing state into the policy",
            bar.contains("swipeTypingEnabled = swipeTypingEnabled"),
        )
        assertTrue(
            "the service must push the setting in — setPasswordMode's pattern",
            bar.contains("fun setSwipeTypingEnabled(enabled: Boolean)"),
        )
        assertTrue(
            "…from the live config",
            service.contains("_suggestionBar?.setSwipeTypingEnabled(_config?.snapshot?.swipe_typing_enabled"),
        )
        assertFalse(
            "the view must not read the static config itself (ARC-072 ratchet)",
            bar.contains("Config.globalConfig()"),
        )
        assertTrue(
            "the swipe-off branch must use its own string",
            bar.contains("R.string.suggestion_strip_hint_type"),
        )
        assertTrue(
            "the swipe-on branch must keep the original hint",
            bar.contains("R.string.suggestion_strip_hint_swipe"),
        )
        assertFalse(
            "the hint may not be hard-coded to the swipe text any more",
            Regex("""showPlaceholder\(context\.getString\(R\.string\.suggestion_strip_hint_swipe\)""")
                .containsMatchIn(bar),
        )
    }

    // ── the two sentences ──────────────────────────────────────────────────────────────

    @Test
    fun eachHintSaysOnlyWhatThatModeDoes() {
        val swipe = baseStrings.getValue("suggestion_strip_hint_swipe").lowercase()
        val type = baseStrings.getValue("suggestion_strip_hint_type").lowercase()
        assertTrue("the swipe hint names swiping: $swipe", swipe.contains("swipe"))
        assertFalse("the swipe-off hint must not invite swiping: $type", type.contains("swipe"))
        assertTrue("…it points at typing instead: $type", type.contains("type"))
        assertTrue("…and says what typing produces: $type", type.contains("suggestion"))
        assertTrue("the two hints must differ", swipe != type)
    }
}
