package tribixbite.cleverkeys

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure JVM tests for [TextFontStyle] — covers every Unicode style table, Letterlike holes,
 * round-trip reversal, UTF-16 boundary arithmetic for surrogate pairs and combining marks, and
 * auto-suspension on sensitive/structured editors.
 */
class TextFontStyleTest {

    private val allUpper = "ABCDEFGHIJKLMNOPQRSTUVWXYZ"
    private val allLower = "abcdefghijklmnopqrstuvwxyz"
    private val allDigits = "0123456789"
    private val sampleSentence = "Hello World 123!"

    @Test
    fun `parse handles known ids, null, and unknown ids safely`() {
        for (style in TextFontStyle.Style.entries) {
            assertEquals(style, TextFontStyle.parse(style.id))
        }
        assertEquals(TextFontStyle.Style.NORMAL, TextFontStyle.parse(null))
        assertEquals(TextFontStyle.Style.NORMAL, TextFontStyle.parse(""))
        assertEquals(TextFontStyle.Style.NORMAL, TextFontStyle.parse("does_not_exist"))
    }

    @Test
    fun `style ids are unique and non-blank`() {
        val ids = TextFontStyle.Style.entries.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
        assertTrue(ids.all { it.isNotBlank() })
    }

    @Test
    fun `normal style returns the exact input string unchanged`() {
        assertSame(sampleSentence, TextFontStyle.apply(sampleSentence, TextFontStyle.Style.NORMAL))
        val empty = ""
        assertSame(empty, TextFontStyle.apply(empty, TextFontStyle.Style.BOLD))
    }

    @Test
    fun `every non-normal style changes lowercase letters and reverses cleanly to plain ASCII`() {
        for (style in TextFontStyle.Style.entries) {
            if (style == TextFontStyle.Style.NORMAL) continue
            val styled = TextFontStyle.apply(allLower, style)
            assertNotEquals("${style.id} must transform lowercase letters", allLower, styled)
            assertEquals(
                "${style.id} must reverse lowercase letters back to plain ASCII",
                allLower,
                TextFontStyle.reverseToPlain(styled)
            )
            // Every code point must be valid Unicode (no stray unpaired surrogates).
            assertTrue(
                "${style.id} must produce valid UTF-16",
                hasNoUnpairedSurrogates(styled)
            )
        }
    }

    @Test
    fun `every style with uppercase mapping reverses cleanly without holes`() {
        for (style in TextFontStyle.Style.entries) {
            if (style == TextFontStyle.Style.NORMAL) continue
            val styled = TextFontStyle.apply(allUpper, style)
            assertEquals(
                "${style.id} must reverse uppercase letters back to plain ASCII",
                allUpper,
                TextFontStyle.reverseToPlain(styled)
            )
            assertTrue("${style.id} uppercase must produce valid UTF-16", hasNoUnpairedSurrogates(styled))
        }
    }

    @Test
    fun `every style handles digits cleanly and reverses back to plain ASCII`() {
        for (style in TextFontStyle.Style.entries) {
            val styled = TextFontStyle.apply(allDigits, style)
            assertEquals(allDigits, TextFontStyle.reverseToPlain(styled))
            assertTrue(hasNoUnpairedSurrogates(styled))
        }
    }

    @Test
    fun `unicode math block holes map to real BMP Letterlike symbols`() {
        assertEquals("\u210E", TextFontStyle.apply("h", TextFontStyle.Style.ITALIC))
        assertEquals("\u212C\u2130\u2131\u210B\u2110\u2112\u2133\u211B", TextFontStyle.apply("BEFHILMR", TextFontStyle.Style.SCRIPT))
        assertEquals("\u212F\u210A\u2134", TextFontStyle.apply("ego", TextFontStyle.Style.SCRIPT))
        assertEquals("\u212D\u210C\u2111\u211C\u2128", TextFontStyle.apply("CHIRZ", TextFontStyle.Style.FRAKTUR))
        assertEquals("\u2102\u210D\u2115\u2119\u211A\u211D\u2124", TextFontStyle.apply("CHNPQRZ", TextFontStyle.Style.DOUBLE_STRUCK))
    }

    /** Round 19: an invisible break never gets a mark, so no marked invisible character is left. */
    @Test
    fun `combining styles leave an invisible break unmarked`() {
        val input = "a\u200Bb"
        val struck = TextFontStyle.apply(input, TextFontStyle.Style.STRIKETHROUGH)
        assertEquals("a\u0336\u200Bb\u0336", struck)
        assertEquals(input, TextFontStyle.reverseToPlain(struck))

        val noBreak = "a\u00A0b"
        assertEquals(
            "a\u0336\u00A0b\u0336",
            TextFontStyle.apply(noBreak, TextFontStyle.Style.STRIKETHROUGH)
        )
    }

    @Test
    fun `combining styles skip whitespace and preserve emoji`() {
        val input = "a b \uD83D\uDE00"
        val struck = TextFontStyle.apply(input, TextFontStyle.Style.STRIKETHROUGH)
        assertEquals("a\u0336 b\u0336 \uD83D\uDE00", struck)
        assertEquals(input, TextFontStyle.reverseToPlain(struck))

        val underlined = TextFontStyle.apply(input, TextFontStyle.Style.UNDERLINE)
        assertEquals("a\u0332 b\u0332 \uD83D\uDE00", underlined)
        assertEquals(input, TextFontStyle.reverseToPlain(underlined))
    }

    @Test
    fun `rawLengthForPlainSuffix and Prefix handle BMP, surrogate pairs, combining marks, and mixed words`() {
        val boldHello = TextFontStyle.apply("hello", TextFontStyle.Style.BOLD)
        assertEquals(10, boldHello.length)
        assertEquals(6, TextFontStyle.rawLengthForPlainSuffix(boldHello, 3)) // "llo"
        assertEquals(4, TextFontStyle.rawLengthForPlainPrefix(boldHello, 2)) // "he"

        val struck = TextFontStyle.apply("abc", TextFontStyle.Style.STRIKETHROUGH)
        assertEquals(6, struck.length)
        assertEquals(4, TextFontStyle.rawLengthForPlainSuffix(struck, 2)) // "b̶c̶"
        assertEquals(2, TextFontStyle.rawLengthForPlainPrefix(struck, 1)) // "a̶" (includes combining mark)

        val mixed = "hi" + TextFontStyle.apply("yo", TextFontStyle.Style.BOLD)
        assertEquals(6, mixed.length)
        assertEquals(4, TextFontStyle.rawLengthForPlainSuffix(mixed, 2)) // "𝐲𝐨"
        assertEquals(5, TextFontStyle.rawLengthForPlainSuffix(mixed, 3)) // "i𝐲𝐨"
        assertEquals(2, TextFontStyle.rawLengthForPlainPrefix(mixed, 2)) // "hi"
        assertEquals(4, TextFontStyle.rawLengthForPlainPrefix(mixed, 3)) // "hi𝐲"
    }

    @Test
    fun `sensitive, structured, terminal, and inline editors auto-suspend to normal`() {
        val typeClassText = 0x00000001
        val typeClassNumber = 0x00000002
        val typeClassPhone = 0x00000003
        val typeClassDatetime = 0x00000004
        val varUri = 0x00000010
        val varEmail = 0x00000020
        val varWebEmail = 0x000000d0
        val varPassword = 0x00000080

        assertFalse(TextFontStyle.isSuspendedForEditor(typeClassText))
        assertTrue(TextFontStyle.isSuspendedForEditor(typeClassNumber))
        assertTrue(TextFontStyle.isSuspendedForEditor(typeClassPhone))
        assertTrue(TextFontStyle.isSuspendedForEditor(typeClassDatetime))
        assertTrue(TextFontStyle.isSuspendedForEditor(typeClassText or varUri))
        assertTrue(TextFontStyle.isSuspendedForEditor(typeClassText or varEmail))
        assertTrue(TextFontStyle.isSuspendedForEditor(typeClassText or varWebEmail))
        assertTrue(TextFontStyle.isSuspendedForEditor(typeClassText or varPassword))

        assertEquals(
            TextFontStyle.Style.BOLD,
            TextFontStyle.effectiveStyle(TextFontStyle.Style.BOLD, typeClassText, false, false)
        )
        assertEquals(
            TextFontStyle.Style.NORMAL,
            TextFontStyle.effectiveStyle(TextFontStyle.Style.BOLD, typeClassText or varEmail, false, false)
        )
        assertEquals(
            TextFontStyle.Style.NORMAL,
            TextFontStyle.effectiveStyle(TextFontStyle.Style.BOLD, typeClassText, true, false)
        )
        assertEquals(
            TextFontStyle.Style.NORMAL,
            TextFontStyle.effectiveStyle(TextFontStyle.Style.BOLD, typeClassText, false, true)
        )
    }

    @Test
    fun `every style provides non-empty preview and previewSentence`() {
        for (style in TextFontStyle.Style.entries) {
            assertTrue("${style.id} preview", style.preview.isNotBlank())
            assertTrue("${style.id} previewSentence", style.previewSentence().isNotBlank())
        }
    }

    @Test
    fun `style grid is balanced and new styles map uniquely`() {
        assertEquals(30, TextFontStyle.Style.entries.size)
        assertEquals(0, TextFontStyle.Style.entries.size % 2)
        // Ensure all combining styles report usesCombiningMark and their mark is recognized.
        val combiningStyles = TextFontStyle.Style.entries.filter { it.usesCombiningMark }
        assertEquals(9, combiningStyles.size)
        for (style in combiningStyles) {
            val applied = TextFontStyle.apply("a", style)
            assertEquals("${style.id} must emit 1 base char + 1 combining mark", 2, applied.length)
            assertTrue("${style.id} mark must satisfy isCombiningMark", TextFontStyle.isCombiningMark(applied[1]))
            assertEquals("a", TextFontStyle.reverseToPlain(applied))
            assertEquals(2, TextFontStyle.rawLengthForPlainSuffix(applied, 1))
            assertEquals(2, TextFontStyle.rawLengthForPlainPrefix(applied, 1))
        }
        // Dark bubble and parenthesized digits map cleanly.
        assertEquals("\u24FF\u2776\u277E", TextFontStyle.apply("019", TextFontStyle.Style.CIRCLED_FILLED))
        assertEquals("0\u2474\u247C", TextFontStyle.apply("019", TextFontStyle.Style.PARENTHESIZED))
        assertEquals("\u2070\u00B9\u2079", TextFontStyle.apply("019", TextFontStyle.Style.SUPERSCRIPT))
    }

    @Test
    fun `reverseToPlain returns plain input unchanged without allocating`() {
        assertSame(sampleSentence, TextFontStyle.reverseToPlain(sampleSentence))
    }

    private fun hasNoUnpairedSurrogates(text: String): Boolean {
        var i = 0
        while (i < text.length) {
            val ch = text[i]
            if (ch.isHighSurrogate()) {
                if (i + 1 >= text.length || !text[i + 1].isLowSurrogate()) return false
                i += 2
            } else if (ch.isLowSurrogate()) {
                return false
            } else {
                i++
            }
        }
        return true
    }
}
