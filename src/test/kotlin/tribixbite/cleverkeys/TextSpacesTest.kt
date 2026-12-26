package tribixbite.cleverkeys

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * Which characters end a word (round 19).
 *
 * The bug these pin: `Char.isWhitespace()` is Java's `Character.isWhitespace`, which answers
 * false for the no-break spaces and for the invisible format characters — exactly the characters
 * that arrive when text is pasted from a web page, a PDF, Word or Google Docs. Every word test
 * built on it read `"hello\u00A0world"` as one word.
 */
class TextSpacesTest {

    @Test
    fun `the no-break spaces end a word even though isWhitespace says no`() {
        // Guard the premise: if a future Kotlin or Android ever changes isWhitespace, these
        // cases would start passing for the wrong reason.
        assertThat("\u00A0".single().isWhitespace()).isFalse()
        assertThat("\u202F".single().isWhitespace()).isFalse()
        assertThat("\u2007".single().isWhitespace()).isFalse()

        assertThat(TextSpaces.isWordSeparator(' ')).isTrue()
        assertThat(TextSpaces.isWordSeparator('\t')).isTrue()
        assertThat(TextSpaces.isWordSeparator('\n')).isTrue()
        assertThat(TextSpaces.isWordSeparator('\u00A0')).isTrue() // no-break space
        assertThat(TextSpaces.isWordSeparator('\u202F')).isTrue() // narrow no-break space
        assertThat(TextSpaces.isWordSeparator('\u2007')).isTrue() // figure space
        assertThat(TextSpaces.isWordSeparator('\u3000')).isTrue() // ideographic space
    }

    @Test
    fun `the invisible characters that sit between words end one`() {
        assertThat(TextSpaces.isWordSeparator('\u200B')).isTrue() // zero width space
        assertThat(TextSpaces.isWordSeparator('\u00AD')).isTrue() // soft hyphen
        assertThat(TextSpaces.isWordSeparator('\uFEFF')).isTrue() // BOM at the head of pasted text
        assertThat(TextSpaces.isWordSeparator('\u200E')).isTrue()
        assertThat(TextSpaces.isWordSeparator('\u200F')).isTrue()
    }

    /** Joiners exist to hold characters together; they must not break a word apart. */
    @Test
    fun `joiners and word joiners do not end a word`() {
        assertThat(TextSpaces.isWordSeparator('\u200C')).isFalse() // zero width non-joiner
        assertThat(TextSpaces.isWordSeparator('\u200D')).isFalse() // zero width joiner (emoji)
        assertThat(TextSpaces.isWordSeparator('\u2060')).isFalse() // word joiner
    }

    @Test
    fun `letters, digits, punctuation and emoji are word characters`() {
        for (c in listOf('a', 'Z', '9', 'é', '\u0301', '\'', '-', '\uDE00')) {
            assertThat(TextSpaces.isWordSeparator(c)).isFalse()
        }
        // Half an emoji is a surrogate unit, not a separator.
        assertThat(TextSpaces.isWordSeparator('\uD83D')).isFalse()
    }

    @Test
    fun `horizontal space stays on the line, a line break does not`() {
        assertThat(TextSpaces.isHorizontalSpace(' ')).isTrue()
        assertThat(TextSpaces.isHorizontalSpace('\t')).isTrue()
        assertThat(TextSpaces.isHorizontalSpace('\u00A0')).isTrue()
        assertThat(TextSpaces.isHorizontalSpace('\u202F')).isTrue()

        assertThat(TextSpaces.isHorizontalSpace('\n')).isFalse()
        assertThat(TextSpaces.isHorizontalSpace('\r')).isFalse()
        assertThat(TextSpaces.isHorizontalSpace('\u2028')).isFalse()
        assertThat(TextSpaces.isHorizontalSpace('\u000B')).isFalse()
    }

    @Test
    fun `comparison sees every no-break space as a plain space and changes nothing else`() {
        assertThat(TextSpaces.withPlainSpaces("go teh\u00A0")).isEqualTo("go teh ")
        assertThat(TextSpaces.withPlainSpaces("go teh\u202F")).isEqualTo("go teh ")
        assertThat(TextSpaces.withPlainSpaces("go teh\t")).isEqualTo("go teh ")
        // Line breaks are left alone: they are not a space the editor dropped.
        assertThat(TextSpaces.withPlainSpaces("go teh\n")).isEqualTo("go teh\n")
        assertThat(TextSpaces.withPlainSpaces("Go Teh\u00A0World")).isEqualTo("Go Teh World")
    }
}
