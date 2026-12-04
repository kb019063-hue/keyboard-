package tribixbite.cleverkeys

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * R2-1 / R2-2 (BUG-HUNT-2026-11-30-R2): regression tests for
 *  - emoji/symbol word-gluing in PredictionContextTracker.isWordChar, and
 *  - the code-point-safe deleteLastChar (no lone surrogate), and
 *  - Utils.capitalize_string being locale-independent (Turkish-i).
 *
 * PredictionContextTracker and Utils are pure JVM here (appendToCurrentWord /
 * deleteLastChar / getCurrentWord do not touch Android), so these run on the host.
 */
class WordBoundaryAndCaseTest {

    // =========================================================================
    // deleteLastChar — code-point aware (R2-1)
    // =========================================================================

    @Test
    fun `deleteLastChar removes a full surrogate pair, leaving no lone surrogate`() {
        val tracker = PredictionContextTracker()
        // Feed a word that ends in a supplementary char (Deseret capital, U+10400).
        tracker.appendToCurrentWord("ab𐐀")
        tracker.deleteLastChar()
        // The whole supplementary code point must go — no dangling high surrogate.
        val word = tracker.getCurrentWord()
        assertThat(word).isEqualTo("ab")
        for (c in word) {
            assertThat(Character.isSurrogate(c)).isFalse()
        }
    }

    @Test
    fun `deleteLastChar on plain ASCII removes exactly one char`() {
        val tracker = PredictionContextTracker()
        tracker.appendToCurrentWord("hello")
        tracker.deleteLastChar()
        assertThat(tracker.getCurrentWord()).isEqualTo("hell")
    }

    // =========================================================================
    // Horizontal ellipsis — punctuation, never glued into a word (GH #201, R10)
    // =========================================================================

    @Test
    fun `ellipsis stays out of the tracked word`() {
        val tracker = PredictionContextTracker()
        // U+2026 is Unicode Po (OTHER_PUNCTUATION): typed alongside letters it
        // must NOT be appended ("wait…"), and "…typing" must not adopt it into
        // a glued token either ("…next"). Plain letters and dots still track.
        val cases = listOf(
            "wait…" to "wait",
            "…next" to "next",
            "well…" to "well",
            "wait.…" to "wait",
        )
        for ((typed, expected) in cases) {
            tracker.clearCurrentWord()
            tracker.appendToCurrentWord(typed)
            assertThat(tracker.getCurrentWord()).isEqualTo(expected)
        }
    }

    @Test
    fun `three-dot sequence still stays out of the tracked word`() {
        // The ASCII approximation "..." must behave exactly like "…".
        val tracker = PredictionContextTracker()
        tracker.appendToCurrentWord("wait...")
        assertThat(tracker.getCurrentWord()).isEqualTo("wait")
    }

    @Test
    fun `ellipsis-neighbour tokens are not prose words, so they never prompt add-to-dictionary`() {
        // A completed word followed by U+2026 in the EDITOR (autocorrect bar) is
        // punctuation glue, not a new word: the add-to-dictionary prompt would
        // otherwise offer "wait…" for saving. The guard tokenises on whitespace
        // only, so it must see the ellipsis as non-prose.
        assertThat(tribixbite.cleverkeys.autocorrect.AutocorrectContextGuard.isNonProseContext("wait… ")).isTrue()
        assertThat(tribixbite.cleverkeys.autocorrect.AutocorrectContextGuard.isNonProseContext("just…wow ")).isTrue()
        // And a plain word still prompts (control: the flag did not widen).
        assertThat(tribixbite.cleverkeys.autocorrect.AutocorrectContextGuard.isNonProseContext("hello ")).isFalse()
    }

    @Test
    fun `deleteLastChar on empty word is a no-op`() {
        val tracker = PredictionContextTracker()
        tracker.deleteLastChar()
        assertThat(tracker.getCurrentWord()).isEmpty()
    }

    @Test
    fun `deleteLastChar twice on BMP word removes two chars`() {
        val tracker = PredictionContextTracker()
        tracker.appendToCurrentWord("abc")
        tracker.deleteLastChar()
        tracker.deleteLastChar()
        assertThat(tracker.getCurrentWord()).isEqualTo("a")
    }

    // =========================================================================
    // capitalize_string — locale-independent (R2-2)
    // =========================================================================

    @Test
    fun `capitalize_string uppercases the first letter`() {
        assertThat(Utils.capitalize_string("hello")).isEqualTo("Hello")
    }

    @Test
    fun `capitalize_string is locale-independent for i (Turkish-i)`() {
        val prev = java.util.Locale.getDefault()
        try {
            java.util.Locale.setDefault(java.util.Locale.forLanguageTag("tr"))
            // Char path (uppercaseChar) yields "I"; the String path must agree (Locale.ROOT).
            assertThat(Utils.capitalize_string("i")).isEqualTo("I")
            assertThat(Utils.capitalize_string("istanbul")).isEqualTo("Istanbul")
        } finally {
            java.util.Locale.setDefault(prev)
        }
    }

    @Test
    fun `capitalize_string does not split a leading supplementary code point`() {
        // '𝔞' (U+1D51E) is a supplementary letter; capitalizing must not cut the pair.
        val out = Utils.capitalize_string("𝔞bc")
        assertThat(out.length).isEqualTo("𝔞bc".length)
        // codePoints().count() is a Long; compare against a Long to avoid a Truth type mismatch.
        assertThat(out.codePoints().count()).isEqualTo(3L)
    }

    @Test
    fun `capitalize_string of empty and single char`() {
        assertThat(Utils.capitalize_string("")).isEmpty()
        assertThat(Utils.capitalize_string("a")).isEqualTo("A")
    }
}
