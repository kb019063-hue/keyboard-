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
    // Horizontal ellipsis — punctuation, never offered for the dictionary (GH #201, R10)
    // =========================================================================
    // The WORD-TRACKER side was already fixed by R2-1: `isWordChar` excludes Po
    // (U+2026), so `extractWordPrefix`/`extractWordSuffix` never glue `word…`
    // into a token. The remaining gap was the add-to-dictionary / autocorrect
    // GUARD, which tokenises the editor on whitespace only and did not treat an
    // ellipsis-neighbour token as non-prose — so "wait…" was offered to save.
    // These pin the guard fix (… added to NON_PROSE_CHARS) against the tracker
    // staying correct.

    @Test
    fun `ellipsis-neighbour tokens are not prose, so they never prompt add-to-dictionary`() {
        // A completed word followed/preceded by U+2026 in the EDITOR is punctuation
        // glue, not a new word: the add-to-dictionary prompt would otherwise offer
        // "wait…" for saving (GH #201).
        val guard = tribixbite.cleverkeys.autocorrect.AutocorrectContextGuard
        assertThat(guard.isNonProseContext("wait… ")).isTrue()
        assertThat(guard.isNonProseContext("just…wow ")).isTrue()
        assertThat(guard.isNonProseContext("…wow ")).isTrue()
        // Control: a plain word still prompts (the flag did not widen to all prose).
        assertThat(guard.isNonProseContext("hello ")).isFalse()
        // Control: the ASCII "..." is already non-prose via '.' (unchanged behaviour).
        assertThat(guard.isNonProseContext("wait... ")).isTrue()
    }

    @Test
    fun `quotes and guillemets are word boundaries, curly ones included`() {
        // The three curly/straight entries had all become the straight quote, so in “hello the
        // quote was tracked as the word's first letter and nothing in the dictionary matched.
        val field = PredictionContextTracker::class.java.getDeclaredField("WORD_BOUNDARIES")
        field.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val boundaries = field.get(null) as Set<Char>
        for (c in listOf('"', '\u201C', '\u201D', '\u201E', '\u00AB', '\u00BB')) {
            assertThat(boundaries).contains(c)
        }
        // The apostrophe forms stay inside words: don’t is one word.
        assertThat(boundaries).doesNotContain('\u2019')
    }

    @Test
    fun `inline fields delete and step over a whole emoji`() {
        val grin = "\uD83D\uDE00"
        assertThat(InlineFieldState.withoutLastCharacter("ab$grin")).isEqualTo("ab")
        assertThat(InlineFieldState.withoutLastCharacter("ab")).isEqualTo("a")
        assertThat(InlineFieldState.withoutLastCharacter("")).isEmpty()
        assertThat(InlineFieldState.characterBefore("a${grin}b", 3)).isEqualTo(1)
        assertThat(InlineFieldState.characterAfter("a${grin}b", 1)).isEqualTo(3)
        assertThat(InlineFieldState.characterBefore("a", 0)).isEqualTo(0)
        assertThat(InlineFieldState.characterAfter("a", 1)).isEqualTo(1)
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
