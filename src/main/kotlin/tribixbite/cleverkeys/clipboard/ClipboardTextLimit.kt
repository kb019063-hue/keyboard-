package tribixbite.cleverkeys.clipboard

/**
 * Where a clip longer than the clipboard's per-item limit is cut (round 18).
 *
 * A text clip that arrives as a content URI (`text/uri-list`, a file dragged in from a file
 * manager) is read through a stream and cut at the size limit. The cut was a plain
 * `substring(0, maxChars)`, so it could land between the two halves of a surrogate pair: the clip
 * was then stored ending in a lone high surrogate, which is not a character. Anything that later
 * carried that text (a paste, the backup file, a To-do entry made from it) carried half an emoji.
 *
 * The rule: a cut may never keep half a pair. If the last character that would be kept is a high
 * surrogate, it goes with the rest — one emoji fewer, and every character that is stored is a
 * character.
 */
object ClipboardTextLimit {

    /**
     * [text] cut to at most [maxChars] characters, never splitting a surrogate pair.
     *
     * @param maxChars the number of characters to keep; nothing is cut when it is not smaller
     *   than [text].
     */
    fun cut(text: CharSequence, maxChars: Int): CharSequence {
        if (maxChars >= text.length) return text
        if (maxChars <= 0) return ""
        // A high surrogate in the last kept position is the first half of a pair whose second
        // half is being cut away: keep neither.
        return if (Character.isHighSurrogate(text[maxChars - 1])) text.subSequence(0, maxChars - 1)
        else text.subSequence(0, maxChars)
    }
}
