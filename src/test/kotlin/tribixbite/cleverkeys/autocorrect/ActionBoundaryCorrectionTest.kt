package tribixbite.cleverkeys.autocorrect

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import java.io.File
import org.junit.Test

/**
 * The word Enter or the IME action is about to send.
 *
 * Round 27 corrected a word finished by a space, a bracket or punctuation. A word finished by
 * **Send** was the one boundary left: in a chat the last word often never gets a space, so `tbe`
 * went out as `tbe`. Round 31 corrects it — and, because that reverses half of an older decision,
 * these pins are mostly about what must NOT happen: no rewrite when the keyboard is merely
 * finishing (field switch, keyboard hidden), no rewrite in a password field, a terminal, an
 * unmerged joiner tail, a non-prose token or when the editor's text is not the tracked word, and
 * no autocorrect undo state left behind for the next line.
 *
 * Source scans, project root as CWD (the [SpaceCommitWiringTest] convention) — the handler itself
 * needs an InputConnection and a running IME, so the wiring is what a JVM test can hold.
 */
class ActionBoundaryCorrectionTest {

    private fun source(path: String): String {
        val file = File(path)
        assertWithMessage("$path missing — run the tests from the project root").that(file.isFile).isTrue()
        return file.readText()
    }

    private fun handler(): String = source("src/main/kotlin/tribixbite/cleverkeys/SuggestionHandler.kt")

    /** The body of `correctWordBeforeAction`, from its declaration to the next function. */
    private fun correctionBody(): String = handler()
        .substringAfter("private fun correctWordBeforeAction(ic: InputConnection?): Boolean {")
        .substringBefore("\n    /**\n     * W5 (learning-system audit")

    @Test
    fun theBoundaryCorrectsBeforeItFlushesTheWord() {
        val source = handler()
        val boundary = source.substringAfter("override fun onEditorWordBoundary(ic: InputConnection?) {")
            .substringBefore("\n    /**")
        val correct = boundary.indexOf("correctWordBeforeAction(ic)")
        val flush = boundary.indexOf("flushPendingTypedWord(ic)")
        assertWithMessage("Enter/the action must correct the word it is sending").that(correct).isAtLeast(0)
        assertWithMessage("…and correct it before the learn flush, or the typo is what gets learned")
            .that(correct).isLessThan(flush)
    }

    @Test
    fun finishingTheFieldNeverRewritesText() {
        // The half of the old rule that stays: closing the keyboard or leaving the field edits
        // nothing. If this ever calls the correction, a field switch would rewrite the user's text
        // behind them.
        val finish = handler()
            .substringAfter("fun flushTypedWordOnFinishInput(ic: InputConnection?) {")
            .substringBefore("\n    /**")
        assertThat(finish).doesNotContain("correctWordBeforeAction")
        assertThat(finish).contains("flushPendingTypedWord(ic)")
    }

    @Test
    fun theCorrectionGoesThroughTheOneSharedDecision() {
        val body = correctionBody()
        assertWithMessage("the bar and the key must never disagree about a word")
            .that(body).contains("resolveSpaceCommit(")
        // KEEP means nothing to do — which covers "the word is already right".
        assertThat(body).contains("if (!commit.replaces) return false")
        assertWithMessage("the editor must still end with the tracked word")
            .that(body).contains("WordAtCaret.check(ic, editorTyped) == WordAtCaret.Match.OTHER_TEXT")
        assertWithMessage("the rewrite deletes the typed word and writes the corrected one")
            .that(body).contains("WordAtCaret.replace(ic, editorTyped.length, editorCorrected)")
    }

    @Test
    fun everyGuardTheTypingPathHasIsHereToo() {
        val body = correctionBody()
        assertThat(body).contains("pendingTypedWord ?: return false")
        assertThat(body).contains("if (ic == null || isPasswordMode) return false")
        assertWithMessage("a joiner tail is not a whole word (W7)")
            .that(body).contains("if (pendingJoinerStem != null) return false")
        assertWithMessage("only the tracker's own word may be rewritten")
            .that(body).contains("contextTracker.getCurrentWord() != typed")
        assertWithMessage("a shell token is not prose")
            .that(body).contains("isTerminalEditor(editorInfo)")
        assertWithMessage("a URL/email/path fragment keeps its token")
            .that(body).contains("AutocorrectContextGuard.isNonProseContext(")
    }

    @Test
    fun noUndoStateIsLeftBehindForTheNextLine() {
        val body = correctionBody()
        // A backspace after Enter belongs to the next line: offering to revert a word on the
        // previous one would rewrite text the user has left.
        assertThat(body).doesNotContain("setLastAutocorrectOriginalWord")
        assertThat(body).doesNotContain("setLastAutoInsertedWord")
        assertThat(body).doesNotContain("setLastAutocorrectTrigger")
        assertThat(body).doesNotContain("setLastCommitSource")
    }

    @Test
    fun whatIsSentIsWhatIsLearned() {
        val body = correctionBody()
        assertWithMessage("a split learns its final word, not a phrase containing a space")
            .that(body).contains("updateContext(commit.commit.substringAfterLast(' '))")
        assertWithMessage("an autocorrected commit settles, rather than answers, a swipe undo")
            .that(body).contains("noteSwipeCorrectionBoundary(editorInfo)")
        assertThat(body).doesNotContain("noteTypedWordCommitted(commit.commit")
        assertThat(body).contains("pendingTypedWord = null")
        assertThat(body).contains("contextTracker.clearCurrentWord()")
    }

    @Test
    fun theHandlerCanSeeTheEditorItIsTypingInto() {
        val keys = source("src/main/kotlin/tribixbite/cleverkeys/KeyEventHandler.kt")
        assertWithMessage("the boundary hook carries only the connection; the editor info comes from here")
            .that(keys).contains("fun currentEditorInfo(): EditorInfo? = recv.getCurrentEditorInfo()")
        assertThat(correctionBody()).contains("keyeventhandler.currentEditorInfo()")
    }

    @Test
    fun theFlushStillDocumentsWhatItDoesNotDo() {
        val source = handler()
        assertWithMessage("the narrowed rule must be written down where the old one was")
            .that(source).contains("This function never rewrites text, and neither does FINISH")
        assertWithMessage("…and say who corrects the other half")
            .that(source).contains("[correctWordBeforeAction]")
    }
}
