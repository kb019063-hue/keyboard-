package tribixbite.cleverkeys

import android.view.inputmethod.InputConnection
import tribixbite.cleverkeys.autocorrect.CommitTrigger

/**
 * What stands before the caret, checked before a word there is deleted or replaced.
 *
 * The keyboard remembers the word it last typed or inserted and used to delete that many
 * characters without looking. When the app had changed the text, or the caret had moved, that took
 * characters out of some other word.
 *
 * Editors that show no text (null or empty) keep the old delete-by-length: refusing there would
 * break autocorrect in fields that work today. Only text that is readably something else blocks.
 */
internal object WordAtCaret {

    /** Longest run delete-word removes at once. */
    const val MAX_WORD_DELETION = 50

    enum class Match { MATCHES, OTHER_TEXT, UNREADABLE }

    /** Whether [before], the text in front of the caret, ends with [expected] (case ignored). */
    fun match(before: CharSequence?, expected: String): Match {
        if (before == null || before.isEmpty()) return Match.UNREADABLE
        // Web editors show a trailing space as a no-break space, and macOS inserts a narrow one
        // (U+202F) where the older code only knew the first: every horizontal space now compares
        // as a plain space, and nothing else changes (round 19).
        val text = TextSpaces.withPlainSpaces(before)
        return if (text.endsWith(expected, ignoreCase = true)) Match.MATCHES else Match.OTHER_TEXT
    }

    /** [match] against the live editor. */
    fun check(ic: InputConnection, expected: String): Match = match(read(ic, expected.length), expected)

    /**
     * How many characters to delete to remove [word], and the space committed after it when
     * [withSpace], from in front of the caret. Null when other text is there.
     *
     * Some editors drop that space; then only the word goes, not the character before it.
     */
    fun deletionOf(ic: InputConnection, word: String, withSpace: Boolean): Int? {
        val full = if (withSpace) "$word " else word
        val before = read(ic, full.length)
        return when {
            match(before, full) != Match.OTHER_TEXT -> full.length
            withSpace && match(before, word) == Match.MATCHES -> word.length
            else -> null
        }
    }

    /**
     * [deletionOf] for a correction carried by punctuation instead of a space (`the(` — round 27).
     *
     * Returns how many characters to delete and the character to put back, or null when the text
     * in front of the caret is not exactly [word] followed by a correction-carrying punctuation
     * character.
     */
    fun deletionOfWordBeforePunctuation(ic: InputConnection, word: String): Pair<Int, Char>? {
        val before = read(ic, word.length + 1)
        val closing = CommitTrigger.closingTriggerOf(before, word) ?: return null
        return (word.length + 1) to closing
    }

    /**
     * Length of the last word in [before] with the whitespace after it, at most
     * [MAX_WORD_DELETION] and never half an emoji. 0 when there is only whitespace.
     *
     * "Whitespace" is [TextSpaces.isWordSeparator], not `Char.isWhitespace()`, which says nothing
     * about the invisible characters copied text carries: a zero width space or a soft hyphen
     * between two words read as part of the word, so one "delete word" swallowed both (round 19).
     */
    fun lastWordDeletion(before: CharSequence): Int {
        var end = before.length
        while (end > 0 && TextSpaces.isWordSeparator(before[end - 1])) end--
        if (end == 0) return 0
        var start = end
        while (start > 0 && !TextSpaces.isWordSeparator(before[start - 1])) start--
        if (before.length - start > MAX_WORD_DELETION) {
            start = before.length - MAX_WORD_DELETION
            if (before[start].isLowSurrogate() && before[start - 1].isHighSurrogate()) start++
        }
        return before.length - start
    }

    /**
     * Delete [deleteCount] characters before the caret and insert [text], as one edit. Nothing is
     * read in between: an editor may answer a read inside a batch with the text from before it.
     */
    fun replace(ic: InputConnection, deleteCount: Int, text: CharSequence): Boolean {
        ic.beginBatchEdit()
        try {
            if (deleteCount > 0) ic.deleteSurroundingText(deleteCount, 0)
            return ic.commitText(text, 1)
        } finally {
            ic.endBatchEdit()
        }
    }

    private fun read(ic: InputConnection, length: Int): CharSequence? =
        try {
            ic.getTextBeforeCursor(length, 0)
        } catch (e: Exception) {
            null
        }
}
