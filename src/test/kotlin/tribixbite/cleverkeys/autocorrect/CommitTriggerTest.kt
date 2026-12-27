package tribixbite.cleverkeys.autocorrect

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import java.io.File
import org.junit.Test

/**
 * Typing `tbe` and then a bracket left `tbe(` in the field: the word was finished, the correction
 * was never looked for, because only the space bar asked the question.
 *
 * [CommitTrigger] is the narrow answer to "which character that finishes a word may carry its
 * autocorrection". These tests pin the set itself — a wrong entry here rewrites text the user just
 * typed in a context where it must not (a domain, an address, a version number) — and the call
 * shapes in the typing path that keep the character the user typed instead of inventing a space.
 */
class CommitTriggerTest {

    private fun source(path: String): String {
        val file = File(path)
        assertWithMessage("$path missing — run the tests from the project root").that(file.isFile).isTrue()
        return file.readText()
    }

    // ── what triggers a correction ────────────────────────────────────────────────────────────

    @Test
    fun theSpaceBarTriggers() {
        assertThat(CommitTrigger.mayCarryCorrection(" ")).isTrue()
    }

    @Test
    fun sentenceAndClausePunctuationTriggers() {
        for (mark in listOf(".", ",", "!", "?", ";", ":")) {
            assertWithMessage("'$mark' ends a word in prose").that(CommitTrigger.mayCarryCorrection(mark)).isTrue()
        }
    }

    @Test
    fun bracketsBothWaysTrigger() {
        // The owner's own example was a bracket; an opening one finishes the word before it just
        // as a closing one does ("see (this)").
        for (mark in listOf("(", ")", "[", "]", "{", "}")) {
            assertWithMessage("'$mark' finishes the word before it").that(CommitTrigger.mayCarryCorrection(mark)).isTrue()
        }
    }

    @Test
    fun quotesTrigger() {
        for (mark in listOf("\"", "'", "’", "‘", "“", "”", "«", "»")) {
            assertWithMessage("'$mark' finishes the word before it").that(CommitTrigger.mayCarryCorrection(mark)).isTrue()
        }
    }

    @Test
    fun digitsAndCodeSymbolsDoNotTrigger() {
        // `tbe5`, `user@tbe`, `tbe/`, `tbe_x`, `tbe=1`, `a<b`: correcting any of these rewrites a
        // token that is not prose.
        for (mark in listOf("0", "5", "9", "@", "/", "\\", "_", "=", "+", "*", "#", "%", "&",
            "|", "~", "^", "$", "<", ">", "-")) {
            assertWithMessage("'$mark' must not carry a correction")
                .that(CommitTrigger.mayCarryCorrection(mark)).isFalse()
        }
    }

    @Test
    fun lettersAndMultiCharacterInputDoNotTrigger() {
        assertThat(CommitTrigger.mayCarryCorrection("a")).isFalse()
        assertThat(CommitTrigger.mayCarryCorrection("")).isFalse()
        assertThat(CommitTrigger.mayCarryCorrection("ab")).isFalse()
        // A paste, a composed emoji (two UTF-16 units) — no single character to put back.
        assertThat(CommitTrigger.mayCarryCorrection("(" + ")")).isFalse()
        assertThat(CommitTrigger.mayCarryCorrection("😀")).isFalse()
    }

    // ── what replaces the typed word ──────────────────────────────────────────────────────────

    @Test
    fun theTriggerCharacterIsPutBackUnchanged() {
        assertThat(CommitTrigger.replaceWith("the", " ")).isEqualTo("the ")
        assertThat(CommitTrigger.replaceWith("the", "(")).isEqualTo("the(")
        assertThat(CommitTrigger.replaceWith("the", ".")).isEqualTo("the.")
        // Not "the (" — the correction must not insert a space the user did not type.
        assertThat(CommitTrigger.replaceWith("the", "(")).isNotEqualTo("the (")
    }

    @Test
    fun capitalizationIsCarriedThroughWithTheTrigger() {
        assertThat(CommitTrigger.replaceWith("The", "!")).isEqualTo("The!")
    }

    // ── the undo's closing character ──────────────────────────────────────────────────────────

    @Test
    fun theClosingTriggerIsThePunctuationAfterTheWord() {
        assertThat(CommitTrigger.closingTriggerOf("the(", "the")).isEqualTo('(')
        assertThat(CommitTrigger.closingTriggerOf("the!", "the")).isEqualTo('!')
        assertThat(CommitTrigger.closingTriggerOf("THE}", "the")).isEqualTo('}')
    }

    @Test
    fun theClosingTriggerIgnoresSpacesAndOtherText() {
        // A space is the older, separate path — not a "punctuation trigger".
        assertThat(CommitTrigger.closingTriggerOf("the ", "the")).isNull()
        // The word itself must be the one before the caret.
        assertThat(CommitTrigger.closingTriggerOf("them(", "the")).isNull()
        assertThat(CommitTrigger.closingTriggerOf("the(l", "the")).isNull()
        assertThat(CommitTrigger.closingTriggerOf("the", "the")).isNull()
        assertThat(CommitTrigger.closingTriggerOf("", "the")).isNull()
        assertThat(CommitTrigger.closingTriggerOf(null, "the")).isNull()
        // A symbol that cannot carry a correction is not a closing trigger either.
        assertThat(CommitTrigger.closingTriggerOf("the@", "the")).isNull()
    }

    // ── the call shapes that use it ───────────────────────────────────────────────────────────

    @Test
    fun theTypingPathAsksTheTriggerAndKeepsTheCharacter() {
        val handler = source("src/main/kotlin/tribixbite/cleverkeys/SuggestionHandler.kt")
        assertWithMessage("the typing path is back to asking only the space bar")
            .that(handler).contains("if (CommitTrigger.mayCarryCorrection(text))")
        assertWithMessage("the correction must put the typed character back, not a space")
            .that(handler).contains("CommitTrigger.replaceWith(editorCorrected, text)")
        assertWithMessage("the I-capitalisation rewrite must keep the typed character too")
            .that(handler).contains("CommitTrigger.replaceWith(editorCapitalized, text)")
        assertWithMessage("a hardcoded trailing space came back into the correction")
            .that(handler).doesNotContain("\"\$editorCorrected \"")
        assertWithMessage("the editor check must expect the character the user typed")
            .that(handler).contains("WordAtCaret.check(ic, CommitTrigger.replaceWith(editorCompleted, text))")
    }

    @Test
    fun theUndoTileWorksForAPunctuationCarriedCorrection() {
        val handler = source("src/main/kotlin/tribixbite/cleverkeys/SuggestionHandler.kt")
        assertWithMessage("the undo would delete the correction but drop the user's bracket")
            .that(handler).contains("WordAtCaret.deletionOfWordBeforePunctuation(")
        val caret = source("src/main/kotlin/tribixbite/cleverkeys/WordAtCaret.kt")
        assertThat(caret).contains("fun deletionOfWordBeforePunctuation(")
        assertThat(caret).contains("CommitTrigger.closingTriggerOf(")
    }
}
