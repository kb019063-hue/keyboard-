package tribixbite.cleverkeys

/**
 * Colour text as a **machine-readable** hex string, never in the device's own digits (round 20).
 *
 * `String.format("#%08X", argb)` formats with the default locale, and `Formatter` writes integer
 * conversions in the locale's own digits: on a Persian (or Arabic, Bengali, Devanagari, Nepali…)
 * device `0x80FF0088` comes out as `#۸۰FF۰۰۸۸`. The custom-theme colour field then showed a value
 * that is not a hex string, and — worse — its own parser (`#[0-9A-Fa-f]{6,8}`) refused it, so the
 * hex box could be opened but never used. Persian is one of the 23 locales this app ships.
 *
 * Hex is not prose: it is a value that is read back, typed back and compared. It is written and
 * read here in ASCII only, and [parse] accepts the device's own digits anyway, because the
 * keyboard that fills that field types them.
 *
 * Pure Kotlin (no Android deps) so it runs under runPureTests.
 */
internal object ColorHex {

    /** `#RRGGBB`, no alpha; the form the colour list shows beside its swatch. */
    fun formatRgb(argb: Int): String = format(argb, withAlpha = false)

    /**
     * `#AARRGGBB` when [withAlpha], `#RRGGBB` otherwise — always ASCII digits, in every locale.
     */
    fun format(argb: Int, withAlpha: Boolean): String {
        val value = if (withAlpha) argb.toLong() and 0xFFFFFFFFL else argb.toLong() and 0xFFFFFFL
        val hex = java.lang.Long.toHexString(value).uppercase(java.util.Locale.ROOT)
        val width = if (withAlpha) 8 else 6
        return "#" + "0".repeat(width - hex.length) + hex
    }

    /**
     * The ARGB value of [text] — `#RRGGBB`, `RRGGBB`, `#AARRGGBB` or `AARRGGBB`, with or without
     * upper case, or null when it is not one of those.
     *
     * Every Unicode decimal digit counts as its own value (`Character.digit`), so a value typed
     * on this keyboard in Persian, Arabic or Devanagari digits is understood rather than silently
     * dropped. A six-digit value is opaque (alpha `FF`), like CSS.
     */
    fun parse(text: String?): Int? {
        val body = text?.trim()?.removePrefix("#")?.removePrefix("＃") ?: return null
        if (body.length != 6 && body.length != 8) return null
        var value = 0L
        for (ch in body) {
            val digit = Character.digit(ch, 16)
            if (digit < 0) return null
            value = (value shl 4) or digit.toLong()
        }
        if (body.length == 6) value = value or 0xFF000000L
        return value.toInt()
    }
}
