package tribixbite.cleverkeys.voice

/**
 * Spoken punctuation for dictation, the one voice behaviour the difference map still lists as
 * Gboard-only (`docs/GBOARD-REFERENCE-2026-12-13.md`, Appendix C: "Advanced punctuation and
 * correction commands"). Gboard's advanced voice typing turns the words *period*, *comma*,
 * *question mark*, *new line* and their siblings into the characters while you dictate. This
 * keyboard committed whatever the recogniser returned, so saying "period" typed the word.
 *
 * Pure Kotlin, no Android types: the whole transform is JVM-tested in [SpokenPunctuationTest],
 * and `DictationController` only decides whether to call it.
 *
 * Three rules, chosen so a misheard word cannot silently rewrite something the user meant:
 *
 *  1. **A command is a whole word (or a whole two-word phrase), never a fragment.** `periodic`,
 *     `comma-separated` and `question marks` stay words: only a token that *is* the command,
 *     ignoring case, converts.
 *  2. **Nothing converts at the start of an empty field.** An utterance that opens with "period"
 *     into a field with nothing before the cursor keeps the word, because there is no sentence to
 *     punctuate yet and a leading "," or "." is always a surprise. When the field already has text,
 *     the same utterance DOES convert and attaches to it — see [apply]'s `leftContext`.
 *  3. **A command never doubles a symbol.** "Done period" after an existing full stop yields
 *     `Done.`, not `Done..`.
 *
 * The transform is opt-in (`voice_typing_spoken_punctuation`, off by default): "a period of rest"
 * is ordinary English, and an always-on converter would punctuate it. The preference's own
 * description says so.
 *
 * Spacing: the symbol attaches to the word before it and the transcript's own spacing after it is
 * kept, so "hello comma world" becomes `hello, world` — not `hello , world` and not `hello,world`.
 * A line command consumes the whitespace that follows it, so "first line new line second" becomes
 * `first line\nsecond` rather than leaving a space at the start of the new line.
 */
object SpokenPunctuation {

    /** Longest phrase first, so "new paragraph" wins over a shorter match that starts the same. */
    private val COMMANDS: List<Command> = listOf(
        Command(listOf("new", "paragraph"), "\n\n"),
        Command(listOf("new", "line"), "\n"),
        Command(listOf("newline"), "\n"),
        Command(listOf("exclamation", "mark"), "!"),
        Command(listOf("exclamation", "point"), "!"),
        Command(listOf("question", "mark"), "?"),
        Command(listOf("full", "stop"), "."),
        Command(listOf("semi", "colon"), ";"),
        Command(listOf("period"), "."),
        Command(listOf("comma"), ","),
        Command(listOf("colon"), ":"),
        Command(listOf("semicolon"), ";"),
    )

    /** Whitespace runs and word tokens, in transcript order. */
    private val TOKEN = Regex("""\s+|\S+""")

    private data class Command(val words: List<String>, val symbol: String)

    /**
     * The transcript with its spoken commands replaced; an empty transcript comes back empty.
     *
     * [leftContext] is the text already in the field before the cursor, and it changes two things
     * at the seam (2026-12-17 audit):
     *
     *  - it counts as content, so a transcript that OPENS with a command converts. Field "Hello",
     *    transcript "comma world" is `, world`, giving "Hello, world"; without the field's text
     *    this typed the word "comma" into a sentence that was already underway;
     *  - it seeds the no-doubling rule, so "Done." + "period" adds nothing.
     *
     * The caller passes the joining space in [transcript] (it is committed with the text), so the
     * space is trimmed by the same rule that strips the space before a mid-sentence symbol.
     */
    fun apply(transcript: String, leftContext: String = ""): String {
        if (transcript.isEmpty()) return transcript

        val tokens = TOKEN.findAll(transcript).map { it.value }.toList()
        val out = StringBuilder(transcript.length)
        var hasContent = leftContext.any { !it.isWhitespace() }
        val seamLast = leftContext.trimEnd().lastOrNull()
        var index = 0

        while (index < tokens.size) {
            val token = tokens[index]
            if (token.isBlank()) {
                out.append(token)
                index++
                continue
            }

            val command = commandAt(tokens, index)
            if (command != null && hasContent) {
                // The symbol takes the place of the space before the word: "hello comma" -> "hello,"
                while (out.isNotEmpty() && out.last().isWhitespace()) out.setLength(out.length - 1)
                appendOnce(out, command.symbol, seamLast)
                index += command.words.size * 2 - 1
                // A line break owns the whitespace that follows it; keeping it would indent the
                // next line by a space the user never said.
                if (command.symbol[0] == '\n' && index < tokens.size && tokens[index].isBlank()) {
                    index++
                }
                continue
            }

            out.append(token)
            if (token.isNotBlank()) hasContent = true
            index++
        }
        return out.toString()
    }

    /**
     * The command starting at [index], or null. Word tokens sit two apart (a whitespace run
     * between each), so a phrase is a run of tokens whose alternate entries are words.
     */
    private fun commandAt(tokens: List<String>, index: Int): Command? {
        for (command in COMMANDS) {
            var ok = true
            for ((offset, word) in command.words.withIndex()) {
                val wordIndex = index + offset * 2
                if (wordIndex >= tokens.size) { ok = false; break }
                if (!tokens[wordIndex].equals(word, ignoreCase = true)) { ok = false; break }
                // A phrase is spoken in one breath: a line break between its words ends it, or
                // "full stop" split across a newline would convert on a later pass and not this one.
                if (offset > 0 && (tokens[wordIndex - 1].isBlank().not() || tokens[wordIndex - 1].contains('\n'))) {
                    ok = false
                    break
                }
            }
            if (ok) return command
        }
        return null
    }

    /**
     * Append [symbol] unless the text already ends with the same character (no "Done.."). With
     * nothing emitted yet, "the text" is the field's last visible character, so a clip's or a
     * sentence's existing full stop is not doubled either.
     */
    private fun appendOnce(out: StringBuilder, symbol: String, seamLast: Char?) {
        if (symbol[0] == '\n') { out.append(symbol); return }
        val last = out.lastOrNull() ?: seamLast
        if (last == symbol[0]) return
        out.append(symbol)
    }

    private fun StringBuilder.lastOrNull(): Char? = if (isEmpty()) null else this[length - 1]
}
