package tribixbite.cleverkeys

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * Which characters end a word (round 19).
 *
 * The first test pins the answer this round nearly got wrong: **Kotlin's** `Char.isWhitespace()`
 * is `Character.isWhitespace(c) || Character.isSpaceChar(c)`, so the no-break spaces — which
 * plain Java's `isWhitespace` excludes — are already whitespace in this repo's Kotlin. What is
 * left over is the invisible `FORMAT` characters (zero width space, soft hyphen, BOM, direction
 * marks), which no whitespace test sees and which pasted web, PDF and Word text is full of.
 */
class TextSpacesTest {

    @Test
    fun `Kotlin already treats the no-break spaces as whitespace`() {
        assertThat("\u00A0".single().isWhitespace()).isTrue() // no-break space
        assertThat("\u202F".single().isWhitespace()).isTrue() // narrow no-break space
        assertThat("\u2007".single().isWhitespace()).isTrue() // figure space
        // Kotlin, not Java: Character.isWhitespace says no for these. This is the trap the round
        // walked into — added to isSpaceChar, they are whitespace here anyway.
        assertThat(Character.isWhitespace('\u00A0')).isFalse()
    }

    @Test
    fun `the invisible characters are not whitespace but do end a word`() {
        assertThat("\u200B".single().isWhitespace()).isFalse() // zero width space
        assertThat("\u00AD".single().isWhitespace()).isFalse() // soft hyphen
        assertThat("\uFEFF".single().isWhitespace()).isFalse() // BOM at the head of pasted text

        assertThat(TextSpaces.isWordSeparator('\u200B')).isTrue()
        assertThat(TextSpaces.isWordSeparator('\u00AD')).isTrue()
        assertThat(TextSpaces.isWordSeparator('\uFEFF')).isTrue()
        assertThat(TextSpaces.isWordSeparator('\u200E')).isTrue() // left-to-right mark
        assertThat(TextSpaces.isWordSeparator('\u200F')).isTrue() // right-to-left mark
        assertThat(TextSpaces.isWordSeparator('\u061C')).isTrue() // Arabic letter mark
    }

    @Test
    fun `every kind of whitespace ends a word`() {
        for (c in listOf(' ', '\t', '\n', '\r', '\u00A0', '\u202F', '\u2007', '\u3000')) {
            assertThat(TextSpaces.isWordSeparator(c)).isTrue()
        }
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
        for (c in listOf('a', 'Z', '9', 'é', '\u0301', '\'', '-', '\uDE00', '\uD83D')) {
            assertThat(TextSpaces.isWordSeparator(c)).isFalse()
        }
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
    fun `comparison sees every horizontal space as a plain space and changes nothing else`() {
        assertThat(TextSpaces.withPlainSpaces("go teh\u00A0")).isEqualTo("go teh ")
        // The one the older code missed: macOS and iOS insert a narrow no-break space.
        assertThat(TextSpaces.withPlainSpaces("go teh\u202F")).isEqualTo("go teh ")
        assertThat(TextSpaces.withPlainSpaces("go teh\t")).isEqualTo("go teh ")
        // Line breaks are left alone: they are not a space the editor dropped.
        assertThat(TextSpaces.withPlainSpaces("go teh\n")).isEqualTo("go teh\n")
        assertThat(TextSpaces.withPlainSpaces("Go Teh\u00A0World")).isEqualTo("Go Teh World")
    }
}
