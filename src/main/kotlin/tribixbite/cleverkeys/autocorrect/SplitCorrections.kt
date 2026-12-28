package tribixbite.cleverkeys.autocorrect

/**
 * Everyday English slips that dropped a space, and the two words they meant.
 *
 * # Why a table, and why here
 *
 * Every other correction in this keyboard is an edit of one word into one word, so it can never
 * answer these: the intended text is **two** words. `WordPredictor.autoCorrect` answers with the
 * nearest single dictionary word, and for `alot` that word is `lot` — the leading word simply
 * deleted (measured 2026-12-22 on the shipped `en_enhanced.bin`: `autoCorrect("alot")` = `lot`).
 * The bar and the space/punctuation path ask [SpaceCommitResolver] what to commit, so the split
 * belongs there, ahead of the sweep: one decision point, still one answer for the bar and the key.
 *
 * # What is in it
 *
 * A slip is here when **both halves are dictionary words** and the joined form is not standard
 * English — or, for `everytime`, `infact`, `inspite` and `thankyou`, when the joined form is a
 * misspelling the bundled dictionary happens to carry, so the in-dictionary short-circuit would
 * otherwise keep it forever (round 28's finding, the same reason [KnownMisspellings] exists).
 *
 * # What is deliberately out
 *
 * - **`alright`, `anyways`, `already`, `cannot`** — standard, or at least widely accepted, single
 *   words; rewriting them would be the keyboard arguing with the dictionary, not correcting a slip.
 * - **`atall`, `aslong`, `inorder`** — rare as joined strings, and the sweep already leaves them
 *   alone; a table entry would be a guess about what was meant.
 * - **Anything that is a real word on its own** — `incase` exists as a verb in some dictionaries
 *   but not in the shipped asset, and `noone` is archaic Scots; both are listed because in this
 *   keyboard's vocabulary they are simply not words.
 *
 * Pure and Android-free: unit-tested on the JVM runner, consulted by [SpaceCommitResolver].
 */
internal object SplitCorrections {

    /** Typed (lowercase, one token) → the two words that commit instead. */
    private val TABLE: Map<String, String> = mapOf(
        "alot" to "a lot",
        "abit" to "a bit",
        "alittle" to "a little",
        "aswell" to "as well",
        "atleast" to "at least",
        "eachother" to "each other",
        "everytime" to "every time",
        "infact" to "in fact",
        "infront" to "in front",
        "incase" to "in case",
        "inspite" to "in spite",
        "noone" to "no one",
        "ofcourse" to "of course",
        "thankyou" to "thank you",
    )

    /** Read-only view for tests and the docs. */
    fun entries(): Map<String, String> = TABLE

    /**
     * The two-word correction for [word] when it is one of these slips, or null.
     *
     * Case-insensitive: the caller carries the typed word's capitalisation onto the answer
     * (`Alot` → `A lot`, `ALOT` → `A LOT`).
     */
    fun fixFor(word: String): String? = if (word.isEmpty()) null else TABLE[word.lowercase()]

    /**
     * The word a two-word commit teaches: its last one.
     *
     * The context window holds one word per entry, and the earlier word of a split (`a` of
     * `a lot`) was never typed — it is the artifact of the correction. Both commit paths learn by
     * this answer: the space bar's split (`correctedWord` = `a lot`) and a tapped two-word chip
     * (round 37, `in fact`). A single word comes back unchanged, so callers can apply it
     * unconditionally.
     */
    fun learnedTokenOf(commit: String): String = commit.trim().substringAfterLast(' ')
}
