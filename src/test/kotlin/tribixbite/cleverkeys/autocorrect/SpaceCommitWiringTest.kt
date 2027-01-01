package tribixbite.cleverkeys.autocorrect

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test
import java.io.File

/**
 * The wiring behind "the highlighted entry IS what space commits" (Pixel report 2026-10-11).
 *
 * The pieces are tested — [SpaceCommitPreviewTest] drives the resolver and the planner — but the
 * *wiring* was not, and the wiring is where the reported bug lived: the bar highlighted its first
 * ranked entry while space ran `WordPredictor.autoCorrect`, a different ranker. On 2,780 real
 * misspellings the two disagreed 2,053 times (`docs/eval/2026-10-11-dropped-double-autocorrect.md`
 * §2.5). Someone re-adding `autoCorrect(...)` to the space path, or letting the bar rank its own
 * highlight again, would leave every existing test green.
 *
 * Source scans, project root as CWD (the [tribixbite.cleverkeys.LearningWiringDriftTest] convention).
 */
class SpaceCommitWiringTest {

    private val handlerPath = "src/main/kotlin/tribixbite/cleverkeys/SuggestionHandler.kt"

    private fun handler(): String {
        val file = File(handlerPath)
        check(file.exists()) { "${file.path} not found — drift test must run with project root as CWD." }
        return file.readText()
    }

    @Test
    fun thereIsExactlyOneSpaceCommitDecision() {
        val source = handler()
        // One call into the pure resolver, in the helper both consumers share.
        assertWithMessage("a second SpaceCommitResolver.resolve call is a second decision")
            .that(Regex("SpaceCommitResolver\\.resolve\\(").findAll(source).count()).isEqualTo(1)
        // And every consumer goes through that one helper: the space press, the bar highlight and
        // (round 31) the word Enter / the IME action is about to send. A consumer calling
        // `SpaceCommitResolver.resolve` directly is the failure this guards, not the count itself.
        val callSites = Regex("resolveSpaceCommit\\(").findAll(source).count()
        assertWithMessage("expected the helper, the space path, the bar and the action boundary " +
            "(4 occurrences, one a declaration)")
            .that(callSites).isEqualTo(4)
    }

    @Test
    fun theWordFinishingPathCommitsWhatTheResolverDecided() {
        val source = handler()
        // The branch asks the resolver for the word the character just finished — the space bar, or
        // the punctuation CommitTrigger accepts (round 27: `tbe(` used to skip this entirely,
        // because the gate was the literal `text == " "`).
        assertThat(source).contains("val spaceCommit = if (CommitTrigger.mayCarryCorrection(text)) {")
        assertThat(source).contains(
            "resolveSpaceCommit(completedWord, inTermuxApp, stemUnmerged) { inNonProseToken }"
        )
        // …and then dispatches on the resolver's KIND, writing the resolver's own commit string.
        assertThat(source).contains("if (spaceCommit.kind == SpaceCommit.Kind.CAPITALIZE_I)")
        assertThat(source).contains("val capitalizedWord = spaceCommit.commit")
        assertThat(source).contains("if (spaceCommit.kind == SpaceCommit.Kind.AUTOCORRECT)")
        assertThat(source).contains("val correctedWord = spaceCommit.commit")
    }

    @Test
    fun theBarHighlightComesFromTheSameDecision() {
        val source = handler()
        // The bar resolves with the same helper, on the same word, then hands the result to the
        // planner — it does not rank a highlight of its own.
        assertThat(source).contains(
            "resolveSpaceCommit(partial, inTerminal, isStemUnmerged(partial)) {"
        )
        // Round 37: the rows handed to the planner are the bar's, plus the two-word completion chip
        // when there is one (`rows`); the planner still receives the resolver's own answer.
        assertThat(source).contains(
            "BarHighlightPlanner.plan(rows.words, rows.scores, rows.metas, partial, spaceCommit)"
        )
        assertThat(source).contains("bar.setSuggestionsWithScores(plan.words, plan.scores, plan.metas, plan.highlightIndex)")
    }

    @Test
    fun thePreCheckIsAGateAndNotASecondAnswer() {
        val source = handler()
        // `wouldCorrect` exists only so an empty bar still posts when space will correct (and is
        // cleared when it will not, 2026-12-22); its value must never reach the bar as a highlight.
        assertThat(source).contains("val wouldCorrect = config.autocorrectEffective && !inTerminal &&")
        // Round 37: three things can be worth a post — a prediction, the two-word completion chip,
        // or a correction — and `wouldCorrect` is still only a gate.
        assertThat(source).contains("if (barRows.words.isEmpty() && splitChip == null && !wouldCorrect) {")
        assertThat(Regex("wouldCorrect").findAll(source).count()).isEqualTo(2)
    }

    @Test
    fun theResolverReadsTheFoldedAutocorrectSetting() {
        // Incognito and password fields close autocorrect through `autocorrectEffective`
        // (2026-12-17); the raw preference would ignore both.
        val source = handler()
        val helper = source.substringAfter("private fun resolveSpaceCommit(")
            .substringBefore("private fun memoizedAutoCorrectOnWorker(")
        assertThat(helper).contains("autocorrectEnabled = config.autocorrectEffective && predictor != null")
        assertThat(helper).doesNotContain("autocorrect_enabled")
    }
}
