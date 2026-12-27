package tribixbite.cleverkeys

import android.view.inputmethod.InputConnection
import io.mockk.every
import io.mockk.mockk
import io.mockk.verifyOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The check made before a remembered word is deleted from the editor. */
class WordAtCaretTest {

    private fun editor(text: String?): InputConnection = mockk(relaxed = true) {
        every { getTextBeforeCursor(any(), any()) } answers { text?.takeLast(firstArg<Int>()) }
        every { commitText(any(), any()) } returns true
    }

    @Test
    fun theExpectedWordMatches_whateverItsCase() {
        assertEquals(WordAtCaret.Match.MATCHES, WordAtCaret.match("go Teh ", "teh "))
    }

    @Test
    fun otherTextIsOtherText() {
        assertEquals(WordAtCaret.Match.OTHER_TEXT, WordAtCaret.match("go home ", "teh "))
        assertEquals("the space is missing", WordAtCaret.Match.OTHER_TEXT, WordAtCaret.match("go teh", "teh "))
    }

    /** Terminals and some web fields show nothing; refusing there would end autocorrect in them. */
    @Test
    fun noTextIsUnreadable_notOtherText() {
        assertEquals(WordAtCaret.Match.UNREADABLE, WordAtCaret.match(null, "teh "))
        assertEquals(WordAtCaret.Match.UNREADABLE, WordAtCaret.match("", "teh "))
    }

    @Test
    fun aNoBreakSpaceCountsAsTheSpace() {
        assertEquals(WordAtCaret.Match.MATCHES, WordAtCaret.match("teh\u00A0", "teh "))
    }

    @Test
    fun anEditorThatThrowsIsUnreadable() {
        val ic = mockk<InputConnection> {
            every { getTextBeforeCursor(any(), any()) } throws IllegalStateException("gone")
        }
        assertEquals(WordAtCaret.Match.UNREADABLE, WordAtCaret.check(ic, "teh "))
    }

    @Test
    fun deletionOf_countsTheWordAndItsSpace() {
        assertEquals(4, WordAtCaret.deletionOf(editor("a the "), "the", withSpace = true))
        assertEquals(3, WordAtCaret.deletionOf(editor("a the"), "the", withSpace = false))
    }

    /** gh #151: some editors drop the space. Deleting it anyway took the character in front. */
    @Test
    fun deletionOf_leavesOutASpaceTheEditorDropped() {
        assertEquals(3, WordAtCaret.deletionOf(editor("a the"), "the", withSpace = true))
    }

    @Test
    fun deletionOf_refusesOtherText_butNotAnUnreadableEditor() {
        assertNull(WordAtCaret.deletionOf(editor("a dog "), "the", withSpace = true))
        assertEquals(4, WordAtCaret.deletionOf(editor(null), "the", withSpace = true))
    }

    /**
     * Round 27: a correction carried by punctuation leaves `the(` in the field. The undo has to
     * take that character with the word and put it back — the space path would delete nothing here.
     */
    @Test
    fun deletionOfWordBeforePunctuation_takesTheCharacterAndHandsItBack() {
        assertEquals(4 to '(', WordAtCaret.deletionOfWordBeforePunctuation(editor("see the("), "the"))
        assertEquals(4 to '!', WordAtCaret.deletionOfWordBeforePunctuation(editor("see the!"), "the"))
        assertEquals(4 to '}', WordAtCaret.deletionOfWordBeforePunctuation(editor("THE}"), "the"))
    }

    @Test
    fun deletionOfWordBeforePunctuation_refusesEverythingElse() {
        // A space is the older path's business, not a punctuation trigger.
        assertNull(WordAtCaret.deletionOfWordBeforePunctuation(editor("see the "), "the"))
        assertNull(WordAtCaret.deletionOfWordBeforePunctuation(editor("see them("), "the"))
        assertNull(WordAtCaret.deletionOfWordBeforePunctuation(editor("see the@"), "the"))
        assertNull(WordAtCaret.deletionOfWordBeforePunctuation(editor("see the"), "the"))
    }

    @Test
    fun lastWordDeletion_takesTheWordAndTheSpacesAfterIt() {
        assertEquals(5, WordAtCaret.lastWordDeletion("hello world"))
        assertEquals(7, WordAtCaret.lastWordDeletion("hello world  "))
        assertEquals(0, WordAtCaret.lastWordDeletion("   "))
        assertEquals(0, WordAtCaret.lastWordDeletion(""))
    }

    @Test
    fun lastWordDeletion_isLimited_andNeverSplitsAnEmoji() {
        assertEquals(50, WordAtCaret.lastWordDeletion("x".repeat(80)))
        // 2-char emoji after one letter, then 49: the limit lands inside the emoji.
        assertEquals(49, WordAtCaret.lastWordDeletion("a\uD83D\uDE00" + "x".repeat(49)))
    }

    /**
     * Round 19: an invisible break (zero width space, soft hyphen — what pasted web and Word text
     * carries) is whitespace to nobody, so one "delete word" used to take every word back to the
     * last visible space.
     */
    @Test
    fun lastWordDeletion_stopsAtAnInvisibleBreak() {
        assertEquals(5, WordAtCaret.lastWordDeletion("hello\u200Bworld"))
        assertEquals(5, WordAtCaret.lastWordDeletion("hello\u00ADworld"))
        // The word and the invisible break that trails it still go together.
        assertEquals(6, WordAtCaret.lastWordDeletion("hello\u200B"))
    }

    /** The no-break spaces never needed this: Kotlin's `isWhitespace()` covers them (see TextSpacesTest). */
    @Test
    fun lastWordDeletion_takesTheNoBreakSpacesToo() {
        assertEquals(5, WordAtCaret.lastWordDeletion("hello\u00A0world"))
        assertEquals(5, WordAtCaret.lastWordDeletion("hello\u202Fworld"))
        assertEquals(6, WordAtCaret.lastWordDeletion("hello\u00A0"))
        assertEquals(0, WordAtCaret.lastWordDeletion("\u00A0"))
    }

    @Test
    fun aNarrowNoBreakSpaceOrATabCountsAsTheSpace() {
        assertEquals(WordAtCaret.Match.MATCHES, WordAtCaret.match("teh\u202F", "teh "))
        assertEquals(WordAtCaret.Match.MATCHES, WordAtCaret.match("teh\t", "teh "))
    }

    @Test
    fun replace_isOneEdit() {
        val ic = editor("teh ")
        assertTrue(WordAtCaret.replace(ic, 4, "the "))
        verifyOrder {
            ic.beginBatchEdit()
            ic.deleteSurroundingText(4, 0)
            ic.commitText("the ", 1)
            ic.endBatchEdit()
        }
    }
}
