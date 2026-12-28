package tribixbite.cleverkeys.autocorrect

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import java.io.File
import org.junit.Test

/**
 * Slips that dropped a space: `alot`, `aswell`, `ofcourse`.
 *
 * No edit-distance rule can answer them — the meant text is two words, and the sweep answers with
 * one (`alot` → `lot` on the shipped dictionary). These tests pin the table, the shape of its
 * answers, and that [SpaceCommitResolver] — the one decision the space/punctuation path and the
 * bar highlight share — asks the table *before* the single-word correction, without ever calling
 * it.
 *
 * Pure JVM: the table and the resolver are Android-free.
 */
class SplitCorrectionsTest {

    private fun source(path: String): String {
        val file = File(path)
        assertWithMessage("$path missing — run the tests from the project root").that(file.isFile).isTrue()
        return file.readText()
    }

    private fun resolve(
        typed: String,
        autocorrectEnabled: Boolean = true,
        inTerminal: Boolean = false,
        stemUnmerged: Boolean = false,
        isNonProse: Boolean = false,
        isWordDisabled: (String) -> Boolean = { false },
        isUserWord: (String) -> Boolean = { false },
        autoCorrect: (String) -> String = { error("the single-word correction must not run for a split") },
    ): SpaceCommit = SpaceCommitResolver.resolve(
        typed = typed,
        autocorrectEnabled = autocorrectEnabled,
        inTerminal = inTerminal,
        stemUnmerged = stemUnmerged,
        capitalizeI = { it },
        isNonProse = { isNonProse },
        autoCorrect = autoCorrect,
        isWordDisabled = isWordDisabled,
        isUserWord = isUserWord,
    )

    // ── the table ────────────────────────────────────────────────────────────────────────────

    @Test
    fun everyAnswerIsExactlyTwoWords() {
        val lettersOnly = Regex("[a-z]+")
        for ((joined, split) in SplitCorrections.entries()) {
            assertWithMessage("'$joined' must be one lowercase token")
                .that(Regex("[a-z]{3,}").matches(joined)).isTrue()
            val parts = split.split(' ')
            assertWithMessage("'$split' must be exactly two words")
                .that(parts.size).isEqualTo(2)
            for (part in parts) {
                assertWithMessage("'$split' has a non-word half '$part'")
                    .that(lettersOnly.matches(part)).isTrue()
            }
            assertWithMessage("'$joined' must not map to itself").that(split).isNotEqualTo(joined)
        }
    }

    @Test
    fun theTableStaysSmallAndHasNoChains() {
        val table = SplitCorrections.entries()
        assertWithMessage("a curated stop-gap, not a phrase dictionary")
            .that(table.size).isAtMost(32)
        assertWithMessage("two slips claim the same two words")
            .that(table.values.toSet().size).isEqualTo(table.size)
        assertWithMessage("an answer is itself a key")
            .that(table.values.intersect(table.keys)).isEmpty()
    }

    @Test
    fun theEverydaySlipsAreCovered() {
        val expected = setOf(
            "alot", "abit", "alittle", "aswell", "atleast", "eachother", "everytime", "infact",
            "infront", "incase", "inspite", "noone", "ofcourse", "thankyou",
        )
        assertThat(SplitCorrections.entries().keys).containsExactlyElementsIn(expected)
        assertThat(SplitCorrections.entries()["alot"]).isEqualTo("a lot")
        assertThat(SplitCorrections.entries()["ofcourse"]).isEqualTo("of course")
    }

    @Test
    fun lookupIsCaseInsensitiveAndRefusesAnythingElse() {
        assertThat(SplitCorrections.fixFor("aswell")).isEqualTo("as well")
        assertThat(SplitCorrections.fixFor("Aswell")).isEqualTo("as well")
        for (word in listOf("", "a lot", "alot ", "teh", "imporrt", "untill", "alright", "anyways", "atall")) {
            assertWithMessage("'$word' must not be split").that(SplitCorrections.fixFor(word)).isNull()
        }
    }

    // ── the decision ─────────────────────────────────────────────────────────────────────────

    @Test
    fun aSplitSlipCommitsTwoWordsWithoutAskingTheSingleWordCorrection() {
        val commit = resolve("alot")
        assertThat(commit.kind).isEqualTo(SpaceCommit.Kind.AUTOCORRECT)
        assertThat(commit.commit).isEqualTo("a lot")
        assertThat(commit.replaces).isTrue()
    }

    @Test
    fun capitalisationIsCarriedOntoTheSplit() {
        assertThat(resolve("Aswell").commit).isEqualTo("As well")
        assertThat(resolve("Ofcourse").commit).isEqualTo("Of course")
        // ALL CAPS stays ALL CAPS.
        assertThat(resolve("NOONE").commit).isEqualTo("NO ONE")
    }

    @Test
    fun theOrdinaryCorrectionStillAnswersEverythingElse() {
        val commit = resolve("teh") { "the" }
        assertThat(commit.kind).isEqualTo(SpaceCommit.Kind.AUTOCORRECT)
        assertThat(commit.commit).isEqualTo("the")
    }

    @Test
    fun theGuardsThatStopCorrectionsStopSplitsToo() {
        // Autocorrect off.
        assertThat(resolve("alot", autocorrectEnabled = false).kind).isEqualTo(SpaceCommit.Kind.KEEP)
        // A terminal: a shell token is not prose.
        assertThat(resolve("alot", inTerminal = true).kind).isEqualTo(SpaceCommit.Kind.KEEP)
        // A held joiner's unmerged tail is not a whole word.
        assertThat(resolve("alot", stemUnmerged = true).kind).isEqualTo(SpaceCommit.Kind.KEEP)
        // A URL / email / path fragment: "user@alot" must keep its token. The non-prose flag only
        // changes what is COMMITTED; like every other correction the sweep itself may still run
        // (it is the editor read that is lazy, not the call), so the predictor is given its
        // identity answer here and the assertion is that nothing replaces the typed word.
        val nonProse = resolve("alot", isNonProse = true) { it }
        assertThat(nonProse.kind).isEqualTo(SpaceCommit.Kind.KEEP)
        assertThat(nonProse.commit).isEqualTo("alot")
    }

    @Test
    fun aHandAddedWordIsNotReplacedByACuratedSplit() {
        val commit = resolve(
            "alot",
            isUserWord = { it.equals("alot", ignoreCase = true) },
            autoCorrect = { it },
        )

        assertThat(commit.kind).isEqualTo(SpaceCommit.Kind.KEEP)
        assertThat(commit.commit).isEqualTo("alot")
    }

    @Test
    fun aSplitDoesNotIntroduceAWordTheUserDisabled() {
        val commit = resolve("alot", isWordDisabled = { it == "lot" })

        assertThat(commit.kind).isEqualTo(SpaceCommit.Kind.KEEP)
        assertThat(commit.commit).isEqualTo("alot")
    }

    @Test
    fun theResolverAsksTheTableBeforeTheSweep() {
        val preview = source("src/main/kotlin/tribixbite/cleverkeys/autocorrect/SpaceCommitPreview.kt")
        val asked = preview.indexOf("SplitCorrections.fixFor(typed)")
        val sweep = preview.indexOf("val corrected = autoCorrect(typed)")
        assertWithMessage("the table must be consulted").that(asked).isAtLeast(0)
        assertWithMessage("the sweep must come after it, or a split can never win")
            .that(asked).isLessThan(sweep)
        assertWithMessage("the correction is not offered in a non-prose token, nor for a word the user added")
            .that(preview).contains("if (split != null && !isNonProse() && !isUserWord(typed))")
        // Round 35: the gate is only real if the one production caller passes a user-word predicate.
        val handler = source("src/main/kotlin/tribixbite/cleverkeys/SuggestionHandler.kt")
        assertWithMessage("SuggestionHandler must tell the resolver what the user's own words are")
            .that(handler).contains("isUserWord = { w -> predictionCoordinator.getDictionaryManager()?.isUserWordIgnoringCase(w)")
    }

    @Test
    fun aWordTheUserAddedIsKeptRatherThanSplit() {
        // Round 35: every other correction table exempts the user's own words (autoCorrect step 0.5,
        // replaceModeContractionFor, isKnownMisspelling/isRewrittenAtBoundary). The split table did
        // not, so a hand-added "everytime" was offered by the bar and then split on space.
        // `autoCorrect` is the identity here on purpose: with the split gated off, the ordinary
        // correction runs and answers "no change" — which is exactly what the real predictor does
        // for a word in the user's dictionary.
        val everytime = resolve("everytime", isUserWord = { it == "everytime" }) { it }
        assertThat(everytime.kind).isEqualTo(SpaceCommit.Kind.KEEP)
        assertThat(everytime.commit).isEqualTo("everytime")

        val alot = resolve("alot", isUserWord = { it == "alot" }) { it }
        assertThat(alot.kind).isEqualTo(SpaceCommit.Kind.KEEP)
        assertThat(alot.commit).isEqualTo("alot")

        // The typed case is what the predicate sees, exactly like the contraction guard, so a
        // case-blind predicate keeps a capitalised user word too.
        val capitalised = resolve("Alot", isUserWord = { it.equals("alot", ignoreCase = true) }) { it }
        assertThat(capitalised.kind).isEqualTo(SpaceCommit.Kind.KEEP)

        // And a user word still reaches the ordinary correction, which owns its own exemption.
        val swept = resolve("alot", isUserWord = { it == "alot" }) { "a lot" }
        assertThat(swept.kind).isEqualTo(SpaceCommit.Kind.AUTOCORRECT)
        assertThat(swept.commit).isEqualTo("a lot")
    }

    @Test
    fun theResolverDoesNotAskAboutUserWordsForOtherKeys() {
        // The predicate is a filter on the split, not a new gate on the typed word: an ordinary word
        // that is a user word is still corrected by the sweep exactly as before.
        val commit = resolve("teh", isUserWord = { true }) { "the" }
        assertThat(commit.kind).isEqualTo(SpaceCommit.Kind.AUTOCORRECT)
        assertThat(commit.commit).isEqualTo("the")
    }

    @Test
    fun aSplitIsLearnedByItsLastWord() {
        // The context window holds one word per entry, and the first word of the split was never
        // typed; learning "a lot" as one token would put a space into a unigram key. Round 37 moved
        // the rule into [SplitCorrections.learnedTokenOf] so the tapped two-word chip learns the
        // same way (its own cases are in SplitCompletionTest); the space path still calls it.
        assertThat(SplitCorrections.learnedTokenOf("a lot")).isEqualTo("lot")
        val handler = source("src/main/kotlin/tribixbite/cleverkeys/SuggestionHandler.kt")
        assertThat(handler).contains("updateContext(SplitCorrections.learnedTokenOf(correctedWord))")
    }
}
