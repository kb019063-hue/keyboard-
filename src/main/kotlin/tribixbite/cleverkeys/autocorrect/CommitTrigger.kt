package tribixbite.cleverkeys.autocorrect

/**
 * Which single character typed after a word ends that word **and** may carry its autocorrection.
 *
 * The keyboard corrected a typo only when the word was completed by the SPACE bar. Typing `tbe`
 * and then `(` left `tbe(` in the field — the word had been ended, the correction had not been
 * looked for — while the keyboard this is modelled on (Gboard, the owner's reference) corrects
 * there too: `tbe` + `(` gives `the (`. That gap is this object: the same [SpaceCommitResolver]
 * answer the space path asks for, asked for the punctuation that also finishes a word.
 *
 * What counts is deliberately narrow, because the correction REWRITES text the user just typed:
 *
 *  - **sentence and clause punctuation** (`. , ! ? ; :`) — a word is finished at all of them;
 *  - **brackets**, opening and closing (`( ) [ ] { }`) — `tbe(` is `the (`, and the owner's own
 *    example was a bracket;
 *  - **quotes** (ASCII and typographic) — the same, and the `'`/`-` intra-word joiners never reach
 *    this decision: an apostrophe or hyphen *inside* a word is handled before it (W7).
 *
 * What does NOT count is everything that can legitimately follow letters without ending a word in
 * prose: digits (`tbe5`, version strings), and the symbols that make up addresses, code and maths
 * (`@ / \ _ = + * # % & | ~ ^ $ < > -`). Correcting `tbe` inside `user@tbe` or `tbe/` is exactly
 * the silent corruption the non-prose guard exists to prevent, and there is no reason to widen it.
 *
 * Pure, so the set itself is unit-tested rather than described in a comment.
 */
object CommitTrigger {

    /** Sentence and clause punctuation: a word is finished at any of these. */
    const val SENTENCE_PUNCTUATION = ".,!?;:"

    /** Brackets, both directions: a word can be opened or closed at one. */
    const val BRACKETS = "()[]{}"

    /** ASCII quote and the typographic/apostrophe-like quotes the layouts can produce. */
    const val QUOTES = "\"'’‘”“„«»"

    /** Every non-letter character that may carry a correction, besides the space bar. */
    const val CORRECTION_PUNCTUATION = SENTENCE_PUNCTUATION + BRACKETS + QUOTES

    /**
     * Whether [text] is one character that finishes the word before it and may therefore commit a
     * correction — the space bar, or [CORRECTION_PUNCTUATION].
     *
     * Multi-character input (a paste, a composed emoji) is never a trigger: there is no single
     * character to put back after the corrected word.
     */
    fun mayCarryCorrection(text: CharSequence): Boolean {
        if (text.length != 1) return false
        val c = text[0]
        if (c.isLetterOrDigit()) return false
        return c == ' ' || CORRECTION_PUNCTUATION.indexOf(c) >= 0
    }

    /**
     * The text that replaces the typed word and its trailing [trigger] in the editor: the corrected
     * word followed by the SAME character. Space stays one space; `(` stays `(` — the old code put
     * a space after every correction, which would have turned `the(` into `the (`.
     */
    fun replaceWith(corrected: String, trigger: CharSequence): String = corrected + trigger

    /**
     * The punctuation character that closes [word] at the end of [before] — the text in front of
     * the caret — or null when [before] is not exactly [word] followed by such a character.
     *
     * Used by the autocorrect undo: a correction carried by `(` left `the(` in the field, and the
     * undo has to put the typed word back with that same `(` rather than with a space. Space is
     * deliberately not a "closing trigger" here — the space case has its own, longer-standing path.
     *
     * Case is ignored, like every other comparison against tracked text: the editor may hold a
     * different casing than the tracker after the app re-cases it.
     */
    fun closingTriggerOf(before: CharSequence?, word: String): Char? {
        if (before == null || word.isEmpty()) return null
        if (before.length != word.length + 1) return null
        val closing = before[word.length]
        if (closing == ' ' || !mayCarryCorrection(closing.toString())) return null
        val prefix = before.subSequence(0, word.length).toString()
        return if (prefix.equals(word, ignoreCase = true)) closing else null
    }
}
