package tribixbite.cleverkeys.autocorrect

/**
 * The two-word slip offered as a **completion** while it is still being typed (round 37).
 *
 * # The hole this closes
 *
 * Rounds 29 and 35 taught the boundary to write `a lot` for `alot`, and round 35 stopped the bar
 * offering the joined form. What the bar never did was offer the thing the user was actually
 * heading for: typing `infac` showed nothing about `in fact` (round 35 had just removed the joined
 * `infact` from the row), and typing `everyt` showed only `everything`. The split was only
 * discoverable by typing the whole slip and reading the chip the space-commit preview inserted —
 * the one moment the user no longer needs to be told.
 *
 * So the bar now offers `in fact` as a chip the moment the typed text names the slip it is going
 * to become. Pressing SPACE is unchanged: `SpaceCommitResolver` still decides what a boundary
 * commits, and this chip is a *completion the user taps*, not a claim about the space bar. The
 * tap goes through the ordinary suggestion path, which already carries a phrase (`BarHighlightPlanner`
 * has inserted `in fact` into the row since round 29; `Suggestion.parse` reads it as an ordinary
 * word and a tap replaces the typed partial with it).
 *
 * # The four conditions, and why each one
 *
 *  - **Autocorrect is on.** The chip writes exactly what the boundary would write if the whole slip
 *    were typed, so the campaign's rule holds here too: never offer a rewrite the keyboard would
 *    not make. With autocorrect off (or suspended by incognito, which `autocorrectEffective` folds
 *    in) `infact` is kept as typed, and the bar does not argue with the setting.
 *  - **The prefix names exactly one slip.** `inf` is a prefix of both `infact` and `infront`; the bar
 *    has no business guessing which phrase the user meant, so it says nothing until four letters
 *    have told it (`infa` → `in fact`, `infr` → `in front`). This also keeps the 3-letter bar — where
 *    every word is still a guess — free of phrase chips.
 *  - **The slip is not the user's own word.** Round 35's exemption: a hand-added `everytime` is not
 *    a slip, so nothing offers to split it.
 *  - **The token is prose.** The split itself is refused in a URL/email/path token
 *    (`AutocorrectContextGuard.isNonProseContext`) and in a terminal; the offer obeys the same two
 *    guards, so the chip cannot appear where the space bar would have kept the word. The terminal
 *    half is the caller's (it already knows); the non-prose read is this object's, and it is
 *    evaluated only once a slip actually matched, so the common keystroke never reads the editor.
 *
 * # Casing
 *
 * The chip carries the typed text's capitalisation onto both words — `Infac` → `In fact`,
 * `INFAC` → `IN FACT` — through the same [SpaceCommitResolver.preserveCapitalization] the boundary
 * uses, so the chip and a space press agree letter for letter.
 *
 * Pure and Android-free: unit-tested on the JVM runner, wired into the tap-typing bar by
 * `SuggestionHandler`.
 */
internal object SplitCompletion {

    /**
     * No chip before four characters. A three-letter prefix is still a guess about which word is
     * being typed (`alo` is as likely `along` as `a lot`), and the bar's ordinary completions are
     * better there; four characters plus a unique slip is a reading the offer can stand behind.
     */
    const val MIN_TYPED_LENGTH = 4

    /**
     * @param typed the word being typed, exactly as typed (case preserved).
     * @param key the [SplitCorrections] key the prefix is heading for (`infact`).
     * @param chip the two words to show and commit, cased like [typed] (`In fact`).
     */
    data class Offer(val typed: String, val key: String, val chip: String)

    /**
     * The chip to offer for [typed], or null when nothing should be offered.
     *
     * @param typed the tracked word (the part typed so far), case preserved.
     * @param autocorrectEnabled `config.autocorrectEffective` — the setting **and** incognito.
     * @param isUserWord the user's own dictionary; a hand-added slip is never split.
     * @param isNonProse lazily reports a URL/email/path token at the cursor. Only invoked once a
     *   slip matched, so it never costs an editor read on an ordinary keystroke.
     */
    fun offer(
        typed: String,
        autocorrectEnabled: Boolean,
        isUserWord: (String) -> Boolean = { false },
        isNonProse: () -> Boolean = { false },
    ): Offer? {
        if (!autocorrectEnabled) return null
        if (typed.length < MIN_TYPED_LENGTH) return null
        // A slip key is letters only; anything else (a digit, a joiner, a stray space) is a
        // different token and must never be completed into two words.
        if (!typed.all { it.isLetter() }) return null

        val lower = typed.lowercase()
        var key: String? = null
        for (candidate in SplitCorrections.entries().keys) {
            // Proper prefix only: the whole slip is already covered by the space-commit preview,
            // which inserts (and highlights) the very same words.
            if (candidate.length <= lower.length || !candidate.startsWith(lower)) continue
            if (key != null) return null // two slips answer this prefix: no guess
            key = candidate
        }
        val slip = key ?: return null

        if (isUserWord(slip)) return null
        if (isNonProse()) return null
        val fix = SplitCorrections.fixFor(slip) ?: return null
        return Offer(typed, slip, SpaceCommitResolver.preserveCapitalization(typed, fix))
    }
}
