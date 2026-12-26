package tribixbite.cleverkeys

/**
 * Which characters separate words — and which ones separate nothing at all (round 19).
 *
 * `Char.isWhitespace()` is Java's `Character.isWhitespace`, and it says **false** for the
 * no-break spaces (U+00A0, U+202F narrow, U+2007 figure) even though Unicode classes them
 * `SPACE_SEPARATOR`, and for the invisible `FORMAT` characters (U+200B zero width space,
 * U+00AD soft hyphen, U+FEFF byte-order mark, the direction marks). Text copied out of a web
 * page, a PDF, Word or Google Docs is full of both — [WordAtCaret] already notes that "web
 * editors show a trailing space as a no-break space".
 *
 * Every word test that asked `isWhitespace()` therefore read `"hello\u00A0world"` as ONE word:
 * "delete last word" took both words, the token handed to the learned dictionary was the two of
 * them, and a suggestion committed after a no-break space got a second space. One reader, so the
 * answers cannot drift apart again.
 *
 * Pure Kotlin (no Android deps) so it runs under runPureTests.
 */
internal object TextSpaces {

    /**
     * Format characters that sit between characters and make no mark of their own, so a word test
     * has to look through them. They are NOT all "separators": U+200C/U+200D (zero-width
     * non-joiner / joiner) and U+2060 (word joiner) exist to keep the characters around them in
     * one word — emoji sequences, Indic and Arabic joining — and are deliberately absent.
     */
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
     * True when [c] ends a word: any Unicode whitespace (spaces, tabs, line and paragraph
     * breaks), any `SPACE_SEPARATOR` including the no-break ones, or one of the invisible
     * format characters that sit between words.
     */
    fun isWordSeparator(c: Char): Boolean =
        c.isWhitespace() ||
            Character.getType(c) == Character.SPACE_SEPARATOR.toInt() ||
            c in INVISIBLE_BETWEEN_WORDS

    /**
     * [text] with every horizontal space rewritten as a plain `' '`, for comparing what an editor
     * shows against the word the keyboard thinks it committed. Only spaces change: letters,
     * digits and punctuation are left exactly as they are, so a comparison can never start
     * matching text the user did not type.
     */
    fun withPlainSpaces(text: CharSequence): String {
        val out = StringBuilder(text.length)
        for (c in text) out.append(if (c != ' ' && isHorizontalSpace(c)) ' ' else c)
        return out.toString()
    }
}
