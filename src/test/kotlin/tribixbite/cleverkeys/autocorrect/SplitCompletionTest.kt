package tribixbite.cleverkeys.autocorrect

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test
import tribixbite.cleverkeys.Suggestion

/**
 * The completion offer for a two-word slip (round 37).
 *
 * The rule is small and every condition is load-bearing, so each one is pinned separately: the
 * prefix must be a proper prefix of exactly one [SplitCorrections] key, at least
 * [SplitCompletion.MIN_TYPED_LENGTH] letters long, autocorrect must be on, the slip must not be the
 * user's own word, and the token must be prose. Then the chip is the two words, cased like the
 * typed text.
 *
 * Pure JVM: no Android, no dictionary — the table and the casing rule are the whole input.
 */
class SplitCompletionTest {

    // ---- the table, exhaustively -----------------------------------------------------------------

    @Test
    fun everyProperPrefixOfEverySlipOffersThatSlip() {
        for ((key, fix) in SplitCorrections.entries()) {
            for (length in SplitCompletion.MIN_TYPED_LENGTH until key.length) {
                val prefix = key.substring(0, length)
                val rivals = SplitCorrections.entries().keys.count {
                    it.length > prefix.length && it.startsWith(prefix)
                }
                val offer = SplitCompletion.offer(prefix, autocorrectEnabled = true)
                if (rivals == 1) {
                    assertWithMessage("prefix '$prefix' of '$key'")
                        .that(offer?.key).isEqualTo(key)
                    assertWithMessage("chip for '$prefix'").that(offer?.chip).isEqualTo(fix)
                    assertThat(offer?.typed).isEqualTo(prefix)
                } else {
                    assertWithMessage("'$prefix' names $rivals slips, so it may not be offered")
                        .that(offer).isNull()
                }
            }
            // The whole slip is the space-commit preview's job (BarHighlightPlanner inserts and
            // highlights the same words); a second chip for it would duplicate that entry.
            assertWithMessage("the whole slip '$key' must not be offered as a completion")
                .that(SplitCompletion.offer(key, autocorrectEnabled = true)).isNull()
        }
    }

    @Test
    fun theTwoShortestSlipsHaveNoCompletionPrefix() {
        // MIN_TYPED_LENGTH is 4, so a 4-letter slip has no proper prefix long enough. Recorded
        // rather than hidden: `alot` and `abit` are the two slips this offer cannot reach, and for
        // them the space bar's own chip (typed in full) is the only presentation.
        assertThat(SplitCorrections.fixFor("alot")).isEqualTo("a lot")
        assertThat(SplitCompletion.offer("alo", autocorrectEnabled = true)).isNull()
        assertThat(SplitCompletion.offer("abi", autocorrectEnabled = true)).isNull()
        assertThat(SplitCompletion.offer("alot", autocorrectEnabled = true)).isNull()
    }

    // ---- the ambiguity rule ---------------------------------------------------------------------

    @Test
    fun ambiguityAndTheLengthFloorBothSayDoNotGuess() {
        // `inf` is heading for `in fact` or `in front`; it is also below the four-letter floor, so
        // it offers nothing for two reasons. Today's table has no ambiguous prefix of four or more
        // letters, which is why the exhaustive case above carries the ambiguity rule: if a new
        // entry made `infa` a prefix of two slips, it would have to offer neither.
        assertThat(SplitCompletion.offer("inf", autocorrectEnabled = true)).isNull()
        // One more letter settles the phrase and clears the floor.
        assertThat(SplitCompletion.offer("infa", autocorrectEnabled = true)?.chip).isEqualTo("in fact")
        assertThat(SplitCompletion.offer("infr", autocorrectEnabled = true)?.chip).isEqualTo("in front")
    }

    @Test
    fun nothingBelowFourLetters() {
        for (typed in listOf("", "i", "in", "alo", "eve", "tha")) {
            assertWithMessage("'$typed'").that(
                SplitCompletion.offer(typed, autocorrectEnabled = true)
            ).isNull()
        }
    }

    @Test
    fun aTokenThatIsNotLettersIsNeverCompleted() {
        // A slip key is letters only; a digit, a joiner or a stray space is a different token.
        for (typed in listOf("inf4", "al-o", "in fa", "infa ")) {
            assertWithMessage("'$typed'").that(
                SplitCompletion.offer(typed, autocorrectEnabled = true)
            ).isNull()
        }
    }

    // ---- the four gates -------------------------------------------------------------------------

    @Test
    fun withAutocorrectOffNothingIsOffered() {
        // The chip writes what the boundary would write; with autocorrect off the boundary keeps
        // `infact`, so the bar must not argue with the setting (the round 32–36 rule).
        assertThat(SplitCompletion.offer("infa", autocorrectEnabled = false)).isNull()
    }

    @Test
    fun aSlipTheUserAddedIsNotASlip() {
        val offer = SplitCompletion.offer(
            "infa",
            autocorrectEnabled = true,
            isUserWord = { it == "infact" },
        )
        assertThat(offer).isNull()
        // The predicate sees the whole slip, not the prefix — that is the word the table holds.
        val seen = mutableListOf<String>()
        SplitCompletion.offer("infa", true, isUserWord = { seen.add(it); false })
        assertThat(seen).containsExactly("infact")
    }

    @Test
    fun aNonProseTokenOffersNothing() {
        assertThat(
            SplitCompletion.offer("infa", autocorrectEnabled = true, isNonProse = { true })
        ).isNull()
        // …and the editor read is lazy: an ordinary word never asks.
        var asked = false
        SplitCompletion.offer("hel", autocorrectEnabled = true, isNonProse = { asked = true; false })
        SplitCompletion.offer("in", autocorrectEnabled = true, isNonProse = { asked = true; false })
        assertThat(asked).isFalse()
    }

    // ---- what the chip is -----------------------------------------------------------------------

    @Test
    fun theChipCarriesTheTypedCapitalisationOntoBothWords() {
        assertThat(SplitCompletion.offer("infa", true)?.chip).isEqualTo("in fact")
        assertThat(SplitCompletion.offer("Infa", true)?.chip).isEqualTo("In fact")
        assertThat(SplitCompletion.offer("INFA", true)?.chip).isEqualTo("IN FACT")
        assertThat(SplitCompletion.offer("Than", true)?.chip).isEqualTo("Thank you")
        assertThat(SplitCompletion.offer("everyt", true)?.chip).isEqualTo("every time")
    }

    @Test
    fun theChipIsTwoWordsAndAnOrdinaryBarEntry() {
        for (prefix in listOf("infa", "everyt", "than", "ofcou", "noon")) {
            val chip = SplitCompletion.offer(prefix, true)?.chip
            assertWithMessage("chip for '$prefix'").that(chip).isNotNull()
            assertWithMessage("'$chip' is two words").that(chip!!.count { it == ' ' }).isEqualTo(1)
            // The bar renders/taps whatever `Suggestion.parse` calls it: no special protocol, so a
            // tap is the ordinary suggestion commit the planner's chip already uses.
            val parsed = Suggestion.parse(chip)
            assertWithMessage("'$chip'").that(parsed).isInstanceOf(Suggestion.Word::class.java)
            assertThat((parsed as Suggestion.Word).text).isEqualTo(chip)
        }
    }

    // ---- what a two-word commit teaches ---------------------------------------------------------

    @Test
    fun aTwoWordCommitTeachesItsLastWord() {
        assertThat(SplitCorrections.learnedTokenOf("in fact")).isEqualTo("fact")
        assertThat(SplitCorrections.learnedTokenOf("a lot")).isEqualTo("lot")
        assertThat(SplitCorrections.learnedTokenOf("Thank you")).isEqualTo("you")
        assertThat(SplitCorrections.learnedTokenOf("in fact ")).isEqualTo("fact")
        // A single word is returned unchanged, so callers can apply it unconditionally.
        assertThat(SplitCorrections.learnedTokenOf("fact")).isEqualTo("fact")
        assertThat(SplitCorrections.learnedTokenOf(" don't ")).isEqualTo("don't")
        assertThat(SplitCorrections.learnedTokenOf("")).isEqualTo("")
    }
}
