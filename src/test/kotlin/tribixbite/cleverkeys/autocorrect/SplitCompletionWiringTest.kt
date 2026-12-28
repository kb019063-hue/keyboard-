package tribixbite.cleverkeys.autocorrect

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import java.io.File
import org.junit.Test

/**
 * The wiring behind the two-word completion chip (round 37).
 *
 * [SplitCompletionTest] drives the rule; this pins the things a careless refactor would silently
 * undo, each of which leaves every other test green:
 *
 *  - the offer is decided in ONE place (`splitCompletion`), so the bar cannot grow a second,
 *    differently-gated opinion about which slip the user is heading for;
 *  - that one place asks all four questions — the terminal editor, the autocorrect setting
 *    (`config.autocorrectEffective`, i.e. setting AND incognito), the user's dictionary, and the
 *    lazy non-prose read on the main thread;
 *  - the chip counts as "something to show" (the bar's empty-row early return), because for
 *    `infac` it is the only entry the row has after round 35 removed the joined form;
 *  - it is APPENDED, never placed at the front, so it cannot displace a ranked completion or
 *    become the bar highlight — the highlight is what space commits, and space does not split a
 *    half-typed slip.
 *
 * Source scans, project root as CWD (the [SpaceCommitWiringTest] / `LearningWiringDriftTest`
 * convention).
 */
class SplitCompletionWiringTest {

    private val handlerPath = "src/main/kotlin/tribixbite/cleverkeys/SuggestionHandler.kt"

    private fun handler(): String {
        val file = File(handlerPath)
        check(file.exists()) { "${file.path} not found — drift test must run with project root as CWD." }
        return file.readText()
    }

    @Test
    fun thereIsExactlyOnePlaceThatOffersTheChip() {
        val source = handler()
        assertWithMessage("a second SplitCompletion.offer call is a second offer rule")
            .that(Regex("SplitCompletion\\.offer\\(").findAll(source).count()).isEqualTo(1)
        // Two consumers: the worker's "is there anything to show" pass, and the main-thread pass
        // that knows the token context. Both go through the helper (declaration + 2 calls).
        assertThat(Regex("splitCompletion\\(").findAll(source).count()).isEqualTo(3)
    }

    @Test
    fun theHelperAsksEveryOneOfTheFourQuestions() {
        val source = handler()
        val helper = source.substringAfter("private fun splitCompletion(")
            .substringBefore("/** `autoCorrect(word)` through")
        assertThat(helper).contains("if (inTerminal) return null")
        assertThat(helper).contains("autocorrectEnabled = config.autocorrectEffective")
        assertThat(helper).contains("isUserWordIgnoringCase")
        assertThat(helper).contains("isNonProse = isNonProse")
    }

    @Test
    fun theChipCountsAsSomethingToShow() {
        // The worker clears the bar when there is nothing to offer. If the chip did not count,
        // typing `infac` — where round 35 removed the joined form, leaving no prediction at all —
        // would clear the bar and the chip would never be posted.
        assertThat(handler()).contains("if (barRows.words.isEmpty() && splitChip == null && !wouldCorrect) {")
    }

    @Test
    fun theMainThreadPassAsksTheProseGuardBeforeShowingIt() {
        val source = handler()
        val posted = source.substringAfter("val chip = splitChip?.let {").substringBefore("val plan = BarHighlightPlanner.plan")
        assertThat(posted).contains("splitCompletion(partial, inTerminal) {")
        assertThat(posted).contains("AutocorrectContextGuard.isNonProseContext(editorTextBeforeCursor(ic, 72))")
    }

    @Test
    fun theChipIsAppendedAndNamed() {
        val source = handler()
        assertThat(source).contains("barRows.words + chip.chip,")
        // Appended with the exact-add score convention (0 = listed, not ranked) and a provenance
        // note naming the typed text it is a correction of.
        assertThat(source).contains("barRows.scores + 0, // appended, not ranked (the exact-add convention)")
        assertThat(source).contains("note = ProvenanceNote.TypoCorrectionOf(partial),")
        // Never the highlight: the plan still receives the resolver's answer for the typed word.
        assertThat(source).contains("BarHighlightPlanner.plan(rows.words, rows.scores, rows.metas, partial, spaceCommit)")
    }
}
