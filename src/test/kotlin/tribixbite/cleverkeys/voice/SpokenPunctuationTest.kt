package tribixbite.cleverkeys.voice

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * Pins the spoken-punctuation transform (2026-12-17) — the last voice behaviour the Gboard
 * difference map still listed as Gboard-only (`docs/GBOARD-REFERENCE-2026-12-13.md`, Appendix C).
 *
 * The tests are split by the three promises [SpokenPunctuation] makes: a command is a whole
 * word, nothing converts before the first word, and a command never doubles a symbol. Everything
 * else here is spacing, because "hello comma world" becoming `hello , world` (or `hello,world`)
 * is the failure a user would notice first.
 */
class SpokenPunctuationTest {

    @Test
    fun everyCommandBecomesItsSymbol() {
        val table = listOf(
            "say it period" to "say it.",
            "hello comma world" to "hello, world",
            "is it ready question mark" to "is it ready?",
            "wow exclamation mark" to "wow!",
            "wow exclamation point" to "wow!",
            "stop full stop" to "stop.",
            "note colon here" to "note: here",
            "one semicolon two" to "one; two",
            "one semi colon two" to "one; two",
            "first line new line second" to "first line\nsecond",
            "first newline second" to "first\nsecond",
            "one new paragraph two" to "one\n\ntwo",
        )
        table.forEach { (spoken, written) ->
            assertThat(SpokenPunctuation.apply(spoken)).isEqualTo(written)
        }
    }

    @Test
    fun theSymbolTakesThePlaceOfTheSpaceBeforeIt() {
        // One space, and on the left of the symbol — never a floating comma.
        assertThat(SpokenPunctuation.apply("hello comma world")).isEqualTo("hello, world")
        // Extra spaces before the command collapse away with the one the symbol replaces.
        assertThat(SpokenPunctuation.apply("hello   comma world")).isEqualTo("hello, world")
        // Spacing after the command is the speaker's, not the converter's.
        assertThat(SpokenPunctuation.apply("a comma  b")).isEqualTo("a,  b")
    }

    @Test
    fun aLineCommandDoesNotIndentTheNextLine() {
        assertThat(SpokenPunctuation.apply("first line new line   second"))
            .isEqualTo("first line\nsecond")
        assertThat(SpokenPunctuation.apply("one new paragraph   two"))
            .isEqualTo("one\n\ntwo")
    }

    @Test
    fun aCommandAtTheStartOfAnUtteranceStaysAWord() {
        // There is no sentence to punctuate yet, and a leading "," is always a surprise.
        assertThat(SpokenPunctuation.apply("period")).isEqualTo("period")
        assertThat(SpokenPunctuation.apply("comma separated")).isEqualTo("comma separated")
        assertThat(SpokenPunctuation.apply("new line")).isEqualTo("new line")
        assertThat(SpokenPunctuation.apply("question mark at the start"))
            .isEqualTo("question mark at the start")
    }

    @Test
    fun fragmentsOfACommandStayWords() {
        assertThat(SpokenPunctuation.apply("periodic table")).isEqualTo("periodic table")
        assertThat(SpokenPunctuation.apply("comma separated values"))
            .isEqualTo("comma separated values")
        assertThat(SpokenPunctuation.apply("question marks everywhere"))
            .isEqualTo("question marks everywhere")
        // A token that merely starts with a command is not the command.
        assertThat(SpokenPunctuation.apply("done period, next")).isEqualTo("done period, next")
    }

    @Test
    fun aCommandNeverDoublesASymbol() {
        assertThat(SpokenPunctuation.apply("done period period")).isEqualTo("done.")
        // The existing symbol is kept and the command adds nothing on top of it.
        assertThat(SpokenPunctuation.apply("hello, comma world")).isEqualTo("hello, world")
    }

    @Test
    fun aCommandThatOpensTheUtteranceAttachesToTheTextAlreadyInTheField() {
        // 2026-12-17 audit: opening a transcript with a command into a field that already had
        // text used to type the WORD — "Hello" + "comma world" became "Hello comma world". The
        // field's own text is now passed in, and the joining space rides along in the transcript,
        // so the symbol attaches to the last word: "Hello" + ", world" is "Hello, world".
        assertThat(SpokenPunctuation.apply("comma world", "Hello")).isEqualTo(", world")
        assertThat(SpokenPunctuation.apply("comma world", "Hello ")).isEqualTo(", world")
        assertThat(SpokenPunctuation.apply(" period", "Hello")).isEqualTo(".")
        assertThat(SpokenPunctuation.apply("new line second", "Hello")).isEqualTo("\nsecond")
        // A transcript with no command is untouched either way.
        assertThat(SpokenPunctuation.apply(", world", "Hello")).isEqualTo(", world")
    }

    @Test
    fun anEmptyFieldStillKeepsALeadingCommandAsAWord() {
        assertThat(SpokenPunctuation.apply("comma world")).isEqualTo("comma world")
        assertThat(SpokenPunctuation.apply("comma world", "")).isEqualTo("comma world")
        // Whitespace is not content: a field holding only spaces has no sentence yet.
        assertThat(SpokenPunctuation.apply("comma world", "   ")).isEqualTo("comma world")
    }

    @Test
    fun theFieldsLastSymbolIsNotDoubled() {
        assertThat(SpokenPunctuation.apply(" period", "Done.")).isEmpty()
        assertThat(SpokenPunctuation.apply(" period", "done,")).isEqualTo(".")
        assertThat(SpokenPunctuation.apply(" comma", "done,")).isEmpty()
    }

    @Test
    fun aTwoWordCommandMustBeSpokenInOneBreath() {
        // The words are adjacent only if a space separates them. A line break between them ends
        // the phrase, so the pair is not re-converted by a later pass over the same text - the
        // 2026-12-17 fuzz found "full newline stop" (which becomes "full\nstop") converting on a
        // second pass and not the first.
        assertThat(SpokenPunctuation.apply("full newline stop")).isEqualTo("full\nstop")
        assertThat(SpokenPunctuation.apply("full\nstop")).isEqualTo("full\nstop")
        assertThat(SpokenPunctuation.apply("new\nline")).isEqualTo("new\nline")
    }

    @Test
    fun matchingIgnoresCaseAndKeepsTheRestOfTheCase() {
        assertThat(SpokenPunctuation.apply("HELLO PERIOD")).isEqualTo("HELLO.")
        assertThat(SpokenPunctuation.apply("Hello Period")).isEqualTo("Hello.")
        assertThat(SpokenPunctuation.apply("Wait Comma What")).isEqualTo("Wait, What")
    }

    @Test
    fun textWithoutCommandsComesBackUntouched() {
        assertThat(SpokenPunctuation.apply("")).isEmpty()
        assertThat(SpokenPunctuation.apply("no commands here")).isEqualTo("no commands here")
        assertThat(SpokenPunctuation.apply("double  spaces stay")).isEqualTo("double  spaces stay")
        assertThat(SpokenPunctuation.apply("punctuation, already; there!"))
            .isEqualTo("punctuation, already; there!")
        // The documented trade of an opt-in converter: this sentence becomes a full stop.
        assertThat(SpokenPunctuation.apply("a period of rest")).isEqualTo("a. of rest")
    }
}
