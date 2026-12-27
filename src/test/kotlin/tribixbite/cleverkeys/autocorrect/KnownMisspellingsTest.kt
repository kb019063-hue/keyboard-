package tribixbite.cleverkeys.autocorrect

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import java.io.File
import org.junit.Test

/**
 * The misspellings the shipped dictionary contains, so that no rule could ever correct them
 * (`untill`, `occured`, `wierd`, …): step 1 of `WordPredictor.autoCorrect` keeps anything the
 * dictionary has, which is right for real words and fatal for these.
 *
 * The table's job is narrow, so most of these tests are about what it must NOT say: a real word
 * (`calender`, `wether`), a two-word correction (`everytime`) and anything the user added by hand
 * must all stay out of it.
 */
class KnownMisspellingsTest {

    private fun source(path: String): String {
        val file = File(path)
        assertWithMessage("$path missing — run the tests from the project root").that(file.isFile).isTrue()
        return file.readText()
    }

    @Test
    fun theTableIsSmallCuratedAndSingleWord() {
        val table = KnownMisspellings.entries()
        assertWithMessage("this table is a stop-gap, not a dictionary; it must stay tiny")
            .that(table.size).isAtMost(32)
        val lettersOnly = Regex("[a-z]{3,}")
        for ((typed, canonical) in table) {
            assertWithMessage("'$typed' must be lowercase letters only")
                .that(lettersOnly.matches(typed)).isTrue()
            assertWithMessage("'$canonical' must be lowercase letters only (no two-word answers)")
                .that(lettersOnly.matches(canonical)).isTrue()
            assertWithMessage("'$typed' maps to itself").that(canonical).isNotEqualTo(typed)
        }
        assertWithMessage("two misspellings claim the same canonical spelling")
            .that(table.values.toSet().size).isEqualTo(table.size)
        assertWithMessage("a canonical spelling is itself a key (a chain)")
            .that(table.values.intersect(table.keys)).isEmpty()
    }

    @Test
    fun theMisspellingsThisRoundMeasuredAreCovered() {
        // Measured against en_enhanced.bin on 2026-12-22: of 115 curated common misspellings, 17
        // are dictionary words; 13 of those are unambiguously wrong and are in the table.
        val expected = setOf(
            "untill", "occured", "occuring", "accomodate", "accomodation", "tommorow", "wierd",
            "publically", "grammer", "dissapointed", "embarassed", "millenium", "prefered",
        )
        assertThat(KnownMisspellings.entries().keys).containsExactlyElementsIn(expected)
    }

    @Test
    fun lookupIsCaseInsensitive() {
        assertThat(KnownMisspellings.targetFor("untill")).isEqualTo("until")
        assertThat(KnownMisspellings.targetFor("Untill")).isEqualTo("until")
        assertThat(KnownMisspellings.targetFor("UNTILL")).isEqualTo("until")
    }

    @Test
    fun correctWordsAndTheExclusionsAreNotInTheTable() {
        // Real words that are also common misspellings: rewriting them could destroy the meaning
        // the user wanted, so they are kept (pinned as kept in AutoCorrectEndToEndTest too).
        for (word in listOf("calender", "wether")) {
            assertWithMessage("'$word' is a real word and must be left alone")
                .that(KnownMisspellings.targetFor(word)).isNull()
        }
        // Two words cannot come out of a one-word table.
        assertThat(KnownMisspellings.targetFor("everytime")).isNull()
        assertThat(KnownMisspellings.targetFor("alot")).isNull()
        // Correctly spelled words, and non-words that the ordinary rules already handle.
        for (word in listOf("until", "the", "import", "imporrt", "recieve", "definately", "")) {
            assertThat(KnownMisspellings.targetFor(word)).isNull()
        }
    }

    @Test
    fun thePredictorAsksTheTableBeforeItsInDictionaryShortCircuit() {
        val source = source("src/main/kotlin/tribixbite/cleverkeys/WordPredictor.kt")
        val asked = source.indexOf("KnownMisspellings.targetFor(lowerTypedWord)")
        val shortCircuit = source.indexOf("// 1. Do not correct words already in dictionary")
        assertWithMessage("the table must be consulted").that(asked).isAtLeast(0)
        assertWithMessage("the in-dictionary short-circuit must come after it, or it can never fire")
            .that(asked).isLessThan(shortCircuit)
        assertWithMessage("a hand-added word must win over the table")
            .that(source).contains("if (misspellingTarget != null && lowerTypedWord !in customAndUserWords &&")
        assertWithMessage("a canonical spelling the user disabled must not be offered")
            .that(source).contains("isWordDisabled(misspellingTarget)")
        assertWithMessage("the answer must carry the typed capitalisation")
            .that(source).contains("preserveCapitalization(typedWord, misspellingTarget)")
    }
}
