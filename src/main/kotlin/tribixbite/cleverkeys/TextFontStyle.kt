package tribixbite.cleverkeys

/**
 * Offline Unicode text styles ("fonts") for typed output and suggestions.
 *
 * Android does not let an IME change another app's system typeface, so a keyboard-level font
 * picker transforms ASCII letters (and digits, where Unicode has styled equivalents) into
 * Unicode characters that travel anywhere — chats, social apps, notes — with zero network
 * access and zero bundled `.ttf` assets.
 *
 * Pure Kotlin (no Android imports) so every table hole, surrogate pair, combining mark, and
 * editor-suspension rule is exercised directly by JVM unit tests.
 *
 * ## Why predictions stay plain ASCII
 * Callers keep `autocap`, `PredictionContextTracker`, `WordPredictor`, and learning on plain
 * text, and call [apply] only at the `InputConnection` boundary (commit and `WordAtCaret`
 * matching). Transforming earlier would break dictionary lookups and n-gram learning.
 */
object TextFontStyle {

    /** SharedPreferences key, persisted across apps and restarts until changed back to Normal. */
    const val PREF_KEY = "text_font_style"

    /** Default style: plain unstyled text. */
    const val DEFAULT_ID = "normal"

    /** Combining Long Stroke Overlay — renders strikethrough over the preceding glyph. */
    const val COMBINING_STRIKETHROUGH = '\u0336'

    /** Combining Low Line — renders underline beneath the preceding glyph. */
    const val COMBINING_UNDERLINE = '\u0332'

    /**
     * Curated offline styles chosen for broad rendering coverage across Android versions.
     * [preview] is pre-computed from the style itself so the picker card always shows the exact
     * characters this style will commit.
     */
    enum class Style(
        val id: String,
        val displayName: String,
        val usesCombiningMark: Boolean = false,
    ) {
        NORMAL("normal", "Normal"),
        BOLD("bold", "Bold"),
        ITALIC("italic", "Italic"),
        BOLD_ITALIC("bold_italic", "Bold Italic"),
        SANS_BOLD("sans_bold", "Sans Bold"),
        SANS_ITALIC("sans_italic", "Sans Italic"),
        SCRIPT("script", "Script"),
        SCRIPT_BOLD("script_bold", "Script Bold"),
        FRAKTUR("fraktur", "Fraktur"),
        FRAKTUR_BOLD("fraktur_bold", "Gothic Bold"),
        DOUBLE_STRUCK("double_struck", "Outline"),
        MONOSPACE("monospace", "Mono"),
        SMALL_CAPS("small_caps", "Small Caps"),
        CIRCLED("circled", "Bubble"),
        FULLWIDTH("fullwidth", "Wide"),
        STRIKETHROUGH("strikethrough", "Strike", usesCombiningMark = true),
        UNDERLINE("underline", "Underline", usesCombiningMark = true);

        /** Short sample drawn inside each picker card so the user sees the style before tapping. */
        val preview: String
            get() = when (this) {
                NORMAL -> "Aa Bb Cc"
                else -> apply(displayName, this)
            }

        /** Longer sample shown in the picker's preview bar when inspecting a style. */
        fun previewSentence(): String = apply("The quick brown fox 123", this)
    }

    // Mirrors of android.text.InputType constants so this object stays pure Kotlin.
    private const val TYPE_MASK_CLASS = 0x0000000f
    private const val TYPE_MASK_VARIATION = 0x00000ff0
    private const val TYPE_CLASS_TEXT = 0x00000001
    private const val TYPE_CLASS_NUMBER = 0x00000002
    private const val TYPE_CLASS_PHONE = 0x00000003
    private const val TYPE_CLASS_DATETIME = 0x00000004
    private const val TYPE_TEXT_VARIATION_URI = 0x00000010
    private const val TYPE_TEXT_VARIATION_EMAIL_ADDRESS = 0x00000020
    private const val TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS = 0x000000d0

    private const val PLAIN_UPPER = "ABCDEFGHIJKLMNOPQRSTUVWXYZ"
    private const val PLAIN_LOWER = "abcdefghijklmnopqrstuvwxyz"
    private const val PLAIN_DIGITS = "0123456789"

    // ---------------------------------------------------------------------------------------
    // Code-point tables. Every hole in the Unicode Mathematical Alphanumeric Symbols block
    // (where the real character lives in the BMP Letterlike Symbols block) is mapped explicitly
    // so no letter ever falls into an unassigned slot or renders as tofu.
    // ---------------------------------------------------------------------------------------

    private val boldUpper = rangePoints(0x1D400, 26)
    private val boldLower = rangePoints(0x1D41A, 26)
    private val boldDigits = rangePoints(0x1D7CE, 10)

    private val italicUpper = rangePoints(0x1D434, 26)
    private val italicLower = rangePoints(0x1D44E, 26).withOverrides(
        'h' - 'a' to 0x210E, // PLANCK CONSTANT (mathematical italic small h)
    )

    private val boldItalicUpper = rangePoints(0x1D468, 26)
    private val boldItalicLower = rangePoints(0x1D482, 26)

    private val sansBoldUpper = rangePoints(0x1D5D4, 26)
    private val sansBoldLower = rangePoints(0x1D5EE, 26)
    private val sansBoldDigits = rangePoints(0x1D7EC, 10)

    private val sansItalicUpper = rangePoints(0x1D608, 26)
    private val sansItalicLower = rangePoints(0x1D622, 26)

    private val scriptUpper = rangePoints(0x1D49C, 26).withOverrides(
        'B' - 'A' to 0x212C,
        'E' - 'A' to 0x2130,
        'F' - 'A' to 0x2131,
        'H' - 'A' to 0x210B,
        'I' - 'A' to 0x2110,
        'L' - 'A' to 0x2112,
        'M' - 'A' to 0x2133,
        'R' - 'A' to 0x211B,
    )
    private val scriptLower = rangePoints(0x1D4B6, 26).withOverrides(
        'e' - 'a' to 0x212F,
        'g' - 'a' to 0x210A,
        'o' - 'a' to 0x2134,
    )

    private val scriptBoldUpper = rangePoints(0x1D4D0, 26)
    private val scriptBoldLower = rangePoints(0x1D4EA, 26)

    private val frakturUpper = rangePoints(0x1D504, 26).withOverrides(
        'C' - 'A' to 0x212D,
        'H' - 'A' to 0x210C,
        'I' - 'A' to 0x2111,
        'R' - 'A' to 0x211C,
        'Z' - 'A' to 0x2128,
    )
    private val frakturLower = rangePoints(0x1D51E, 26)

    private val frakturBoldUpper = rangePoints(0x1D56C, 26)
    private val frakturBoldLower = rangePoints(0x1D586, 26)

    private val doubleStruckUpper = rangePoints(0x1D538, 26).withOverrides(
        'C' - 'A' to 0x2102,
        'H' - 'A' to 0x210D,
        'N' - 'A' to 0x2115,
        'P' - 'A' to 0x2119,
        'Q' - 'A' to 0x211A,
        'R' - 'A' to 0x211D,
        'Z' - 'A' to 0x2124,
    )
    private val doubleStruckLower = rangePoints(0x1D552, 26)
    private val doubleStruckDigits = rangePoints(0x1D7D8, 10)

    private val monoUpper = rangePoints(0x1D670, 26)
    private val monoLower = rangePoints(0x1D68A, 26)
    private val monoDigits = rangePoints(0x1D7F6, 10)

    // BMP small caps with broad Android font coverage. 'x' has no Unicode small capital, so it
    // stays lowercase 'x'; 'q' uses ǫ (U+01EB) which renders more reliably than rare U+A7AF.
    private val smallCapsLower: IntArray = intArrayOf(
        0x1D00, // a -> ᴀ
        0x0299, // b -> ʙ
        0x1D04, // c -> ᴄ
        0x1D05, // d -> ᴅ
        0x1D07, // e -> ᴇ
        0xA730, // f -> ꜰ
        0x0262, // g -> ɢ
        0x029C, // h -> ʜ
        0x026A, // i -> ɪ
        0x1D0A, // j -> ᴊ
        0x1D0B, // k -> ᴋ
        0x029F, // l -> ʟ
        0x1D0D, // m -> ᴍ
        0x0274, // n -> ɴ
        0x1D0F, // o -> ᴏ
        0x1D18, // p -> ᴘ
        0x01EB, // q -> ǫ
        0x0280, // r -> ʀ
        0xA731, // s -> ꜱ
        0x1D1B, // t -> ᴛ
        0x1D1C, // u -> ᴜ
        0x1D20, // v -> ᴠ
        0x1D21, // w -> ᴡ
        'x'.code,
        0x028F, // y -> ʏ
        0x1D22, // z -> ᴢ
    )

    private val circledUpper = rangePoints(0x24B6, 26)
    private val circledLower = rangePoints(0x24D0, 26)
    private val circledDigits = IntArray(10) { i ->
        if (i == 0) 0x24EA else 0x2460 + (i - 1)
    }

    /** Reverse lookup: styled code point -> plain ASCII char (for editing helpers). */
    private val reverseMap: Map<Int, Char> by lazy {
        val map = HashMap<Int, Char>(512)
        fun register(table: IntArray, plain: String) {
            for (i in table.indices) {
                val cp = table[i]
                val p = plain[i]
                if (cp != p.code) map.putIfAbsent(cp, p)
            }
        }
        register(boldUpper, PLAIN_UPPER)
        register(boldLower, PLAIN_LOWER)
        register(boldDigits, PLAIN_DIGITS)
        register(italicUpper, PLAIN_UPPER)
        register(italicLower, PLAIN_LOWER)
        register(boldItalicUpper, PLAIN_UPPER)
        register(boldItalicLower, PLAIN_LOWER)
        register(sansBoldUpper, PLAIN_UPPER)
        register(sansBoldLower, PLAIN_LOWER)
        register(sansBoldDigits, PLAIN_DIGITS)
        register(sansItalicUpper, PLAIN_UPPER)
        register(sansItalicLower, PLAIN_LOWER)
        register(scriptUpper, PLAIN_UPPER)
        register(scriptLower, PLAIN_LOWER)
        register(scriptBoldUpper, PLAIN_UPPER)
        register(scriptBoldLower, PLAIN_LOWER)
        register(frakturUpper, PLAIN_UPPER)
        register(frakturLower, PLAIN_LOWER)
        register(frakturBoldUpper, PLAIN_UPPER)
        register(frakturBoldLower, PLAIN_LOWER)
        register(doubleStruckUpper, PLAIN_UPPER)
        register(doubleStruckLower, PLAIN_LOWER)
        register(doubleStruckDigits, PLAIN_DIGITS)
        register(monoUpper, PLAIN_UPPER)
        register(monoLower, PLAIN_LOWER)
        register(monoDigits, PLAIN_DIGITS)
        register(smallCapsLower, PLAIN_LOWER)
        register(circledUpper, PLAIN_UPPER)
        register(circledLower, PLAIN_LOWER)
        register(circledDigits, PLAIN_DIGITS)
        for (c in 0x21..0x7E) {
            map.putIfAbsent(c + 0xFEE0, c.toChar())
        }
        map
    }

    /** Safely parse a persisted style id; unknown or null falls back to [Style.NORMAL]. */
    fun parse(id: String?): Style =
        Style.entries.firstOrNull { it.id == id } ?: Style.NORMAL

    /**
     * Whether stylized Unicode must be suspended for this editor input type so logins, emails,
     * URLs, phone numbers, and numeric fields never break.
     */
    fun isSuspendedForEditor(inputType: Int): Boolean {
        if (LearningGate.isPasswordInputType(inputType)) return true
        val inputClass = inputType and TYPE_MASK_CLASS
        if (inputClass == TYPE_CLASS_NUMBER ||
            inputClass == TYPE_CLASS_PHONE ||
            inputClass == TYPE_CLASS_DATETIME
        ) {
            return true
        }
        if (inputClass == TYPE_CLASS_TEXT) {
            val variation = inputType and TYPE_MASK_VARIATION
            if (variation == TYPE_TEXT_VARIATION_URI ||
                variation == TYPE_TEXT_VARIATION_EMAIL_ADDRESS ||
                variation == TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS
            ) {
                return true
            }
        }
        return false
    }

    /**
     * The style that should actually be committed to the target editor right now.
     *
     * Auto-suspends to [Style.NORMAL] inside sensitive/structured editors, terminal emulators
     * (where styled code points corrupt shell commands), and the keyboard's own inline search/tag
     * fields (where queries must match plain ASCII).
     */
    fun effectiveStyle(
        selected: Style,
        inputType: Int,
        isTerminalEditor: Boolean,
        isInlineField: Boolean,
    ): Style {
        if (selected == Style.NORMAL) return Style.NORMAL
        if (isTerminalEditor || isInlineField) return Style.NORMAL
        if (isSuspendedForEditor(inputType)) return Style.NORMAL
        return selected
    }

    /**
     * Transform [text] into [style]. Returns [text] itself when [style] is [Style.NORMAL] or
     * [text] is empty (zero allocation on the hot path).
     */
    fun apply(text: String, style: Style): String {
        if (style == Style.NORMAL || text.isEmpty()) return text
        val sb = StringBuilder(text.length * 2)
        var i = 0
        while (i < text.length) {
            val ch = text[i]
            when (style) {
                Style.NORMAL -> sb.append(ch)
                Style.BOLD -> appendMapped(sb, ch, boldUpper, boldLower, boldDigits)
                Style.ITALIC -> appendMapped(sb, ch, italicUpper, italicLower, null)
                Style.BOLD_ITALIC -> appendMapped(sb, ch, boldItalicUpper, boldItalicLower, null)
                Style.SANS_BOLD -> appendMapped(sb, ch, sansBoldUpper, sansBoldLower, sansBoldDigits)
                Style.SANS_ITALIC -> appendMapped(sb, ch, sansItalicUpper, sansItalicLower, null)
                Style.SCRIPT -> appendMapped(sb, ch, scriptUpper, scriptLower, null)
                Style.SCRIPT_BOLD -> appendMapped(sb, ch, scriptBoldUpper, scriptBoldLower, null)
                Style.FRAKTUR -> appendMapped(sb, ch, frakturUpper, frakturLower, null)
                Style.FRAKTUR_BOLD -> appendMapped(sb, ch, frakturBoldUpper, frakturBoldLower, null)
                Style.DOUBLE_STRUCK -> appendMapped(sb, ch, doubleStruckUpper, doubleStruckLower, doubleStruckDigits)
                Style.MONOSPACE -> appendMapped(sb, ch, monoUpper, monoLower, monoDigits)
                Style.SMALL_CAPS -> appendMapped(sb, ch, null, smallCapsLower, null)
                Style.CIRCLED -> appendMapped(sb, ch, circledUpper, circledLower, circledDigits)
                Style.FULLWIDTH -> {
                    if (ch.code in 0x21..0x7E) {
                        sb.append((ch.code + 0xFEE0).toChar())
                    } else {
                        sb.append(ch)
                    }
                }
                Style.STRIKETHROUGH -> appendCombining(sb, ch, COMBINING_STRIKETHROUGH)
                Style.UNDERLINE -> appendCombining(sb, ch, COMBINING_UNDERLINE)
            }
            i++
        }
        return sb.toString()
    }

    /** True when [ch] is one of this object's combining decoration marks. */
    fun isCombiningMark(ch: Char): Boolean =
        ch == COMBINING_STRIKETHROUGH || ch == COMBINING_UNDERLINE

    /**
     * Reverse a single Unicode code point back to its plain ASCII character, or `null` if it is
     * not a styled character produced by this object.
     */
    fun reverseCodePointToPlain(codePoint: Int): Char? = reverseMap[codePoint]

    /**
     * Reverse a styled string back to plain ASCII (stripping combining strike/underline marks).
     * Returns [text] unchanged when it contains no styled code points or combining marks.
     */
    fun reverseToPlain(text: String): String {
        if (text.isEmpty()) return text
        var sb: StringBuilder? = null
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            val charCount = Character.charCount(cp)
            val isMark = cp == COMBINING_STRIKETHROUGH.code || cp == COMBINING_UNDERLINE.code
            val plain = if (isMark) null else reverseMap[cp]
            if (isMark || plain != null) {
                if (sb == null) {
                    sb = StringBuilder(text.length)
                    sb.append(text, 0, i)
                }
                if (plain != null) sb.append(plain)
            } else {
                sb?.appendCodePoint(cp)
            }
            i += charCount
        }
        return sb?.toString() ?: text
    }

    /**
     * Exact UTF-16 length at the END of [raw] that corresponds to the last [plainSuffixLen]
     * plain code points (after [reverseToPlain]). Handles BMP, surrogate-pair math glyphs, and
     * trailing combining marks so `deleteSurroundingText` never leaves half a character behind.
     */
    fun rawLengthForPlainSuffix(raw: String, plainSuffixLen: Int): Int {
        if (plainSuffixLen <= 0 || raw.isEmpty()) return 0
        var seenPlain = 0
        var index = raw.length
        while (index > 0 && seenPlain < plainSuffixLen) {
            val cp = raw.codePointBefore(index)
            index -= Character.charCount(cp)
            if (cp == COMBINING_STRIKETHROUGH.code || cp == COMBINING_UNDERLINE.code) {
                continue
            }
            seenPlain++
        }
        return raw.length - index
    }

    /**
     * Exact UTF-16 length at the START of [raw] that corresponds to the first [plainPrefixLen]
     * plain code points (after [reverseToPlain]), including any immediately attached combining
     * strike/underline mark on the last base character.
     */
    fun rawLengthForPlainPrefix(raw: String, plainPrefixLen: Int): Int {
        if (plainPrefixLen <= 0 || raw.isEmpty()) return 0
        var seenPlain = 0
        var index = 0
        while (index < raw.length && seenPlain < plainPrefixLen) {
            val cp = raw.codePointAt(index)
            index += Character.charCount(cp)
            if (cp == COMBINING_STRIKETHROUGH.code || cp == COMBINING_UNDERLINE.code) {
                continue
            }
            seenPlain++
        }
        while (index < raw.length) {
            val nextCp = raw.codePointAt(index)
            if (nextCp == COMBINING_STRIKETHROUGH.code || nextCp == COMBINING_UNDERLINE.code) {
                index += Character.charCount(nextCp)
            } else {
                break
            }
        }
        return index
    }

    private fun appendMapped(
        sb: StringBuilder,
        ch: Char,
        upper: IntArray?,
        lower: IntArray?,
        digits: IntArray?,
    ) {
        val cp = when {
            upper != null && ch in 'A'..'Z' -> upper[ch - 'A']
            lower != null && ch in 'a'..'z' -> lower[ch - 'a']
            digits != null && ch in '0'..'9' -> digits[ch - '0']
            else -> {
                sb.append(ch)
                return
            }
        }
        sb.appendCodePoint(cp)
    }

    private fun appendCombining(sb: StringBuilder, ch: Char, mark: Char) {
        sb.append(ch)
        if (!TextSpaces.isWordSeparator(ch) && !ch.isSurrogate() && !isCombiningMark(ch)) {
            sb.append(mark)
        }
    }

    private fun rangePoints(start: Int, count: Int): IntArray =
        IntArray(count) { i -> start + i }

    private fun IntArray.withOverrides(vararg pairs: Pair<Int, Int>): IntArray {
        val copy = copyOf()
        for ((index, codePoint) in pairs) {
            copy[index] = codePoint
        }
        return copy
    }
}
