package tribixbite.cleverkeys.autocorrect

/**
 * What one backspace right after an autocorrect has to delete from the editor.
 *
 * # Why the character that finished the word matters
 *
 * The keyboard remembers the word it corrected (`the`) and the word the user typed (`tbe`), then
 * backspace undoes the correction by deleting the corrected word **and the character that finished
 * it**: `"the "` → delete 4 → write `"tbe "` back → the tracker drops one character → the field
 * holds `tbe`, which is what the user meant to have.
 *
 * That check was written for the space bar only, because the space bar was the only boundary. Since
 * a word finished by punctuation is corrected too (round 27), `"the("` matched neither branch: the
 * undo did nothing, the first backspace deleted the bracket, and the tracked correction stayed live
 * — so the *second* press unexpectedly reverted the word. This object is that decision, made once
 * and testable: it is told the text before the caret, the corrected word, and the character
 * recorded with the correction.
 *
 * The bracket is not written back: in the space case the space is not written back either. The user
 * asked for the correction to be undone, and they were about to type something else anyway.
 */
internal object BackspaceUndoPlan {

    /** What the one backspace does. */
    sealed class Plan {
        /** The text before the caret is not this correction (the user moved on): do nothing. */
        data object Nothing : Plan()

        /**
         * Delete [deleteCount] characters before the caret and write the typed word back, followed
         * by [trailing] when the editor is expected to keep it (only the space case does).
         */
        data class Undo(val deleteCount: Int, val trailing: Char?) : Plan()
    }

    /**
     * @param beforeCursor the text in front of the caret, read for `corrected.length + 1` characters
     *   (null/empty when the editor reports nothing).
     * @param corrected the corrected word as the editor holds it (styling applied).
     * @param trigger the character recorded with the correction: `' '` for the space bar, a
     *   punctuation character for a word finished by punctuation, null when it was not recorded.
     */
    fun forCorrection(beforeCursor: CharSequence?, corrected: String, trigger: Char?): Plan {
        if (corrected.isEmpty()) return Plan.Nothing
        val before = beforeCursor?.toString() ?: ""
        // An editor that reports nothing is left alone — the behaviour this path always had.
        if (before.isEmpty()) return Plan.Nothing

        // The space-bearing branches are the space bar's, and only its own: after a bracket-carried
        // correction the text may end with the corrected word alone, and reverting it then would be
        // undoing a correction the user has already moved past.
        val spaceCarried = trigger == null || trigger == ' '
        if (spaceCarried && before.endsWith("$corrected ")) {
            return Plan.Undo(corrected.length + 1, ' ')
        }
        // gh #151: some editors drop the space; then only the word goes.
        if (spaceCarried && before.endsWith(corrected)) {
            return Plan.Undo(corrected.length, null)
        }
        // A word finished by punctuation: the corrected word is followed by that character, and it
        // goes with the correction the same way the space does.
        if (trigger != null && trigger != ' ' && before.endsWith("$corrected$trigger")) {
            return Plan.Undo(corrected.length + 1, null)
        }
        return Plan.Nothing
    }
}
