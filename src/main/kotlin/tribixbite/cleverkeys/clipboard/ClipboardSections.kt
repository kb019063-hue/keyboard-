package tribixbite.cleverkeys.clipboard

/**
 * The fragments a held clip offers on their own, for Gboard's "paste only part of it".
 *
 * Gboard's help for its clipboard ("Copy and paste sections of text") documents that a copied
 * item does not have to be pasted whole: the email address, the phone number, the number, the
 * address, the date and the time inside it can each be pasted by themselves. This repository's
 * pane pasted whole clips only, so the everyday case — a signature or a delivery note copied with
 * a dozen fields around the one value the user wants — ended with the user retyping the value or
 * editing the clip first. See `docs/CLIPBOARD-PARTIAL-PASTE-2026-12-17.md`.
 *
 * The six kinds are Gboard's documented set, in its own order. The scan is pure Kotlin (no
 * Android types) so the heuristics are unit-tested on the JVM, and it is deliberately
 * conservative: an offer that pastes the wrong text is worse than no offer, because the sheet is
 * the only place the user can see what will land in the field.
 *
 * Two rules keep the sheet honest:
 *
 *  1. **A fragment equal to the whole clip is not offered.** "Paste" already does that, and two
 *     entries that do the same thing read as a bug.
 *  2. **A clip longer than [MAX_SCAN_CHARS] is not scanned at all.** The sheet opens on a
 *     long-press, so the scan runs on the UI thread; past a document's length the affordance has
 *     stopped being about "a section of a clip" anyway. This is a latency guard, not a limit on
 *     what can be pasted — the full clip is still one tap away.
 *
 * Overlaps are resolved by kind, in Gboard's order: an ISO date is a date and not also a phone
 * number, and a phone number inside an address belongs to the address. The loser is dropped
 * whole, never split, so every offer is a substring the user can find in the clip.
 */
object ClipboardSections {

    /**
     * The documented section kinds, in the order Gboard lists them. Declaration order is also
     * overlap priority: earlier kinds claim their characters first.
     */
    enum class Kind { EMAIL, ADDRESS, DATE, TIME, PHONE, NUMBER }

    /** One pasteable fragment: [text] is `source.substring(start, end)`, trimmed. */
    data class Section(val kind: Kind, val text: String, val start: Int, val end: Int)

    /** The most fragments a single held clip offers, so the sheet stays a short list. */
    const val MAX_SECTIONS = 4

    /** Longest fragment shown in a sheet label; the pasted text is never shortened. */
    const val LABEL_CHARS = 32

    /** Clips longer than this are documents; see the class note. */
    const val MAX_SCAN_CHARS = 20_000

    /** An address longer than this is prose that happens to contain a street word. */
    private const val MAX_ADDRESS_CHARS = 120

    /** An address line has at most this many words (a delivery line, not a sentence). */
    private const val MAX_ADDRESS_WORDS = 12

    // ── Detectors ────────────────────────────────────────────────────────────────

    /** `name@host.tld`, not part of a larger token and ending in a letters-only label. */
    private val EMAIL = Regex(
        """(?<![\w.%+-])[A-Za-z0-9._%+-]+@[A-Za-z0-9-]+(?:\.[A-Za-z0-9-]+)*\.[A-Za-z]{2,}(?![\w-])"""
    )

    /**
     * A dialable number. Two shapes, both requiring a separator or a leading `+` so that a bare
     * run of digits is never read as a phone number: `+233 55 123 4567`, `(555) 010-9999`,
     * `024 123 4567`. The digit count is validated separately ([isDialable]).
     */
    private val PHONE_INTERNATIONAL = Regex(
        """(?<![\w+])\+\d{1,3}[\s.\-]?(?:\(\d{1,4}\)[\s.\-]?|\d{1,4}[\s.\-])?\d{2,4}[\s.\-]?\d{2,4}(?:[\s.\-]?\d{2,4})?(?!\w)"""
    )
    private val PHONE_GROUPED = Regex(
        """(?<![\w+])(?:\(\d{2,4}\)[\s.\-]?|\d{2,4}[\s.\-])\d{3,4}[\s.\-]?\d{3,4}(?!\w)"""
    )

    /** `2026-12-17`, `2026/12/17`, `2026.12.17`. */
    private val DATE_YMD = Regex("""(?<!\d)\d{4}[-/.]\d{1,2}[-/.]\d{1,2}(?!\d)""")

    /** `17/12/2026`, `12-17-26`, `17.12.2026` — day/month order is unknowable, the digits are not. */
    private val DATE_DMY = Regex("""(?<![\d/.-])\d{1,2}[/.-]\d{1,2}[/.-]\d{2,4}(?![\d/.-])""")

    private const val MONTH =
        "jan(?:uary)?|feb(?:ruary)?|mar(?:ch)?|apr(?:il)?|may|jun(?:e)?|jul(?:y)?|aug(?:ust)?|" +
            "sep(?:t(?:ember)?)?|oct(?:ober)?|nov(?:ember)?|dec(?:ember)?"

    /** `17 December 2026`, `Dec 17, 2026`, `17th Dec 2026`. */
    private val DATE_NAMED = Regex(
        """(?<![A-Za-z])(?:\d{1,2}(?:st|nd|rd|th)?\s+(?:$MONTH)\.?,?\s+\d{4}|""" +
            """(?:$MONTH)\.?\s+\d{1,2}(?:st|nd|rd|th)?,?\s+\d{4})(?![A-Za-z])""",
        RegexOption.IGNORE_CASE
    )

    /** `14:30`, `2:30 pm`, `09:15:42`. */
    private val TIME_CLOCK = Regex(
        """(?<![\d:])\d{1,2}:\d{2}(?::\d{2})?(?:\s?(?:am|pm|a\.m\.|p\.m\.))?(?![\d:])""",
        RegexOption.IGNORE_CASE
    )

    /** `9 am`, `7 p.m.` — the hour must be a number, so "I am" is not a time. */
    private val TIME_AMPM = Regex(
        """(?<![\w:.])\d{1,2}\s?(?:am|pm|a\.m\.|p\.m\.)(?!\w)""",
        RegexOption.IGNORE_CASE
    )

    /** The street-type words an address must carry to be offered. */
    private const val STREET_WORD =
        "street|st|road|rd|avenue|ave|av|lane|ln|drive|dr|boulevard|blvd|way|close|" +
            "crescent|cres|terrace|ter|court|ct|place|pl|square|sq|highway|hwy|parkway|pkwy|" +
            "circle|cir|gardens|gdns|estate|estates"

    /**
     * The head of an address: a house number (`12`, `221B`), at most four name words, then a
     * street-type word. Anchored mid-line on purpose — "Ship to 12 Independence Avenue" carries
     * its address after a verb.
     */
    private val ADDRESS_HEAD = Regex(
        """(?<!\w)\d{1,6}[A-Za-z]?(?:\s+[\p{L}0-9'\u2019.\-]+){1,4}\s+(?:$STREET_WORD)\b\.?""",
        RegexOption.IGNORE_CASE
    )

    /**
     * Where an embedded address stops. Without these, "…Ave, Accra on 17/12/2026 at 9 am" would
     * paste the meeting details along with the address.
     */
    private val ADDRESS_STOP = Regex(
        """\s+(?:on|at|by|before|after|for|from|and|near)\s+|\s+[\u2013\u2014-]\s+|;|\|""",
        RegexOption.IGNORE_CASE
    )

    /**
     * A standalone number worth pasting on its own: a 4+ digit run (an OTP, an account number),
     * a grouped figure (`1,234,567`) or a decimal (`12.50`). Bare 3-digit runs are left alone —
     * "2 apples" is prose, not a section — and so are bare calendar years ([isCalendarYear]).
     */
    private val NUMBER = Regex(
        """(?<![\w.,])-?(?:\d{1,3}(?:,\d{3})+(?:\.\d+)?|\d+\.\d+|\d{4,})(?!\d)(?!\.\d)"""
    )

    /** `1990-2000` is a range of years, not a dialable number. */
    private val YEAR_RANGE = Regex("""^\d{4}\s*[-–]\s*\d{4}$""")

    // ── Public API ───────────────────────────────────────────────────────────────

    /**
     * The fragments [text] offers, ordered by where they appear, at most [MAX_SECTIONS].
     *
     * @param text a clip's content, exactly as stored
     * @return fragments to offer beside "Paste"; empty when the clip is too long to scan, has no
     *   detectable section, or is nothing but the section itself
     */
    fun sectionsOf(text: String): List<Section> {
        if (text.length > MAX_SCAN_CHARS) return emptyList()

        val candidates = ArrayList<Section>()
        fun scan(kind: Kind, regex: Regex) {
            for (match in regex.findAll(text)) {
                val candidate = Section(kind, match.value, match.range.first, match.range.last + 1)
                if (isUsable(candidate)) candidates += candidate
            }
        }

        scan(Kind.EMAIL, EMAIL)
        for (line in lines(text)) scanAddress(line, candidates)
        scan(Kind.DATE, DATE_YMD)
        scan(Kind.DATE, DATE_DMY)
        scan(Kind.DATE, DATE_NAMED)
        scan(Kind.TIME, TIME_CLOCK)
        scan(Kind.TIME, TIME_AMPM)
        scan(Kind.PHONE, PHONE_INTERNATIONAL)
        scan(Kind.PHONE, PHONE_GROUPED)
        scan(Kind.NUMBER, NUMBER)

        val whole = text.trim()
        val accepted = ArrayList<Section>(MAX_SECTIONS)
        val seen = HashSet<String>()
        for (candidate in candidates.sortedWith(OVERLAP_ORDER)) {
            if (accepted.any { it.overlaps(candidate) }) continue
            if (candidate.text == whole) continue
            if (!seen.add(candidate.kind.name + '\u0000' + candidate.text)) continue
            accepted += candidate
        }
        return accepted.sortedBy { it.start }.take(MAX_SECTIONS)
    }

    /** [section]'s text collapsed onto one line and shortened for a sheet label. */
    fun labelSnippet(section: Section): String {
        val oneLine = section.text.replace(WHITESPACE_RUN, " ").trim()
        if (oneLine.length <= LABEL_CHARS) return oneLine
        return oneLine.take(LABEL_CHARS - 1).trimEnd() + "\u2026"
    }

    // ── Internals ────────────────────────────────────────────────────────────────

    private val WHITESPACE_RUN = Regex("""\s+""")

    /** Kind order first (Gboard's), then position, then longest — the greedy overlap pass. */
    private val OVERLAP_ORDER = compareBy<Section>(
        { it.kind.ordinal },
        { it.start },
        { -(it.end - it.start) }
    )

    private fun Section.overlaps(other: Section): Boolean = start < other.end && other.start < end

    private data class Line(val start: Int, val text: String)

    private fun lines(text: String): List<Line> {
        val out = ArrayList<Line>()
        var start = 0
        var index = 0
        while (index <= text.length) {
            if (index == text.length || text[index] == '\n' || text[index] == '\r') {
                if (index > start) out += Line(start, text.substring(start, index))
                start = index + 1
            }
            index++
        }
        return out
    }

    /**
     * A delivery line, not a sentence: a house number, a street-type word, at most
     * [MAX_ADDRESS_WORDS] words. The fragment runs from the house number to the end of the
     * address — "12 Independence Avenue, Accra" is one address, and the city after the comma
     * belongs to it — stopping at the first word that starts the next fact ("on", "at", "by", …).
     *
     * One capital letter is required: "2 apples and 3 oranges road" is prose, "12 Main St" is an
     * address. That trades a lowercase address for never offering a sentence, which is the
     * direction the whole detector leans.
     */
    private fun scanAddress(line: Line, out: MutableList<Section>) {
        val trimmed = line.text.trim()
        if (trimmed.isEmpty() || trimmed.length > MAX_ADDRESS_CHARS) return
        for (head in ADDRESS_HEAD.findAll(trimmed)) {
            if (head.value.none { it.isUpperCase() }) continue
            val tail = trimmed.substring(head.range.last + 1)
            val stop = ADDRESS_STOP.find(tail)?.range?.first ?: tail.length
            var fragment = (head.value + tail.substring(0, stop)).trimEnd(' ', ',', '.', '\t')
            if (fragment.length > MAX_ADDRESS_CHARS) fragment = head.value
            if (fragment.count { it.isWhitespace() } + 1 > MAX_ADDRESS_WORDS) fragment = head.value
            val start = line.start + line.text.indexOf(trimmed) + head.range.first
            val end = start + fragment.length
            val candidate = Section(Kind.ADDRESS, fragment, start, end)
            if (isUsable(candidate)) out += candidate
        }
    }

    private fun isUsable(section: Section): Boolean = when (section.kind) {
        Kind.PHONE -> isDialable(section.text)
        Kind.NUMBER -> !isCalendarYear(section.text)
        else -> section.text.isNotBlank()
    }

    /** 7–15 digits after the separators go, and not a year range wearing hyphens. */
    private fun isDialable(raw: String): Boolean {
        if (YEAR_RANGE.matches(raw.trim())) return false
        val digits = raw.count { it.isDigit() }
        return digits in 7..15
    }

    /** `2026` on its own is a year; `2026,50` and `2026.50` are amounts and stay. */
    private fun isCalendarYear(raw: String): Boolean =
        raw.length == 4 && raw.all { it.isDigit() } && raw.toInt() in 1900..2099
}
