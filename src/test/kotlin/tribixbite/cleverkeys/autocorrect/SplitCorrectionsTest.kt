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
        autoCorrect: (String) -> String = { error("the single-word correction must not run for a split") },
    ): SpaceCommit = SpaceCommitResolver.resolve(
        typed = typed,
        autocorrectEnabled = autocorrectEnabled,
        inTerminal = inTerminal,
        stemUnmerged = stemUnmerged,
        capitalizeI = { it },
        isNonProse = { isNonProse },
        autoCorrect = autoCorrect,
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
    fun theResolverAsksTheTableBeforeTheSweep() {
        val preview = source("src/main/kotlin/tribixbite/cleverkeys/autocorrect/SpaceCommitPreview.kt")
        val asked = preview.indexOf("SplitCorrections.fixFor(typed)")
        val sweep = preview.indexOf("val corrected = autoCorrect(typed)")
        assertWithMessage("the table must be consulted").that(asked).isAtLeast(0)
        assertWithMessage("the sweep must come after it, or a split can never win")
            .that(asked).isLessThan(sweep)
        assertWithMessage("the correction is not offered in a non-prose token")
            .that(preview).contains("if (split != null && !isNonProse())")
    }

    @Test
    fun aSplitIsLearnedByItsLastWord() {
        // The context window holds one word per entry, and the first word of the split was never
        // typed; learning "a lot" as one token would put a space into a unigram key.
        val handler = source("src/main/kotlin/tribixbite/cleverkeys/SuggestionHandler.kt")
        assertThat(handler).contains("updateContext(correctedWord.substringAfterLast(' '))")
    }
}
