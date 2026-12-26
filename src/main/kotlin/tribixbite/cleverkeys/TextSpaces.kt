package tribixbite.cleverkeys

/**
 * Which characters end a word — and which ones separate words without being whitespace (round 19).
 *
 * **Kotlin's `Char.isWhitespace()` is not Java's.** It answers `Character.isWhitespace(c) ||
 * Character.isSpaceChar(c)`, so the no-break spaces (`U+00A0`, `U+202F` narrow, `U+2007` figure)
 * are whitespace to Kotlin even though plain `Character.isWhitespace` says no. Round 19 opened the
 * file expecting a bug there, and there is none; `TextSpacesTest` pins that answer so the next
 * reader does not have to work it out again.
 *
 * What `isWhitespace()` really misses is the invisible `FORMAT` characters that do separate words:
 * `U+200B` zero width space, `U+00AD` soft hyphen, `U+FEFF` byte-order mark at the head of copied
 * text, and the direction marks. Text copied from a web page, a PDF, Word or Google Docs is full of
 * them, and every word test built on `isWhitespace()` read `"hello\u200Bworld"` as ONE word:
 * "delete last word" took both words, and the token handed to the learned dictionary was the two
 * of them. They are what this object adds.
 *
 * The joiners are deliberately **not** separators: `U+200C`/`U+200D` (zero-width non-joiner /
 * joiner) and `U+2060` (word joiner) exist to keep the characters around them in one word — emoji
 * sequences, Indic and Arabic joining.
 *
 * Pure Kotlin (no Android deps) so it runs under runPureTests.
 */
internal object TextSpaces {

    /** Invisible format characters that mark a break between words and nothing else. */
    private val INVISIBLE_BETWEEN_WORDS = setOf(
        '\u200B', // ZERO WIDTH SPACE — a word break with no width
        '\u00AD', // SOFT HYPHEN — a break point inside a long word
        '\uFEFF', // ZERO WIDTH NO-BREAK SPACE / BOM at the start of copied text
        '\u200E', // LEFT-TO-RIGHT MARK
        '\u200F', // RIGHT-TO-LEFT MARK
        '\u061C', // ARABIC LETTER MARK
    )

    /**
     * True when [c] is space on the line without ending it: a plain space, a tab, or any
     * `SPACE_SEPARATOR` (no-break, narrow no-break, figure space, em space…).
     *
     * Line and paragraph breaks are **not** horizontal space — that distinction is what
     * [SmartAutoSpace.hasSpaceAfterCursor] relies on, so that a suggestion committed at the end of
     * a line still gets its trailing space.
     */
    fun isHorizontalSpace(c: Char): Boolean =
        c == ' ' || c == '\t' || Character.getType(c) == Character.SPACE_SEPARATOR.toInt()

    /**
     * True when [c] ends a word: any Unicode whitespace (spaces, tabs, line and paragraph breaks,
     * and — in Kotlin — the no-break spaces), or one of the invisible format characters.
     */
    fun isWordSeparator(c: Char): Boolean =
        c.isWhitespace() ||
            Character.getType(c) == Character.SPACE_SEPARATOR.toInt() ||
            c in INVISIBLE_BETWEEN_WORDS

    /**
     * [text] with every horizontal space rewritten as a plain `' '`, for comparing what an editor
     * shows against the word the keyboard thinks it committed. Only spaces change: letters,
     * digits, punctuation and line breaks are left exactly as they are, so a comparison can never
     * start matching text the user did not type.
     */
    fun withPlainSpaces(text: CharSequence): String {
        val out = StringBuilder(text.length)
        for (c in text) out.append(if (c != ' ' && isHorizontalSpace(c)) ' ' else c)
        return out.toString()
    }
}
