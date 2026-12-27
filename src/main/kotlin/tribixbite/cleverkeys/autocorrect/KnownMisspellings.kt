package tribixbite.cleverkeys.autocorrect

/**
 * Common English misspellings that the bundled tap dictionary carries as **words**, and the
 * canonical spelling each one should commit instead.
 *
 * # The gap this closes
 *
 * `WordPredictor.autoCorrect` step 1 returns the typed word unchanged when the dictionary contains
 * it — the right call for real words, and the reason no amount of typo machinery can reach
 * `untill`: `en_enhanced.bin` (the corpus-built tap dictionary, 98,181 words) lists it at rank 180
 * of 255, so it is "valid vocabulary" and every boundary keeps it. Measured on 2026-12-22: of 115
 * curated common misspellings, **17 are in the shipped dictionary**, and 13 of those are
 * unambiguously wrong spellings of a 1.6–2.9× more frequent canonical word. Those 13 are the table
 * below. The rest are correctable already, because the dictionary does not contain them
 * (`imporrt`, `recieve`, `definately`, `wich`, …) and the ordinary steps 1.4/1.45/sweep handle
 * them — see `AutoCorrectEndToEndTest.typingSlipClasses_allCorrectOnSpace`.
 *
 * # What is deliberately NOT here
 *
 * - **Real words.** `calender` (a machine that presses paper) and `wether` (a castrated ram) are
 *   both in the dictionary and are also the commonest misspellings of `calendar` and `whether`.
 *   Rewriting a specialist word a user may have meant on purpose is worse than leaving a slip
 *   alone; both are pinned as kept.
 * - **Corrections that are two words.** `everytime` → `every time`, `alot` → `a lot`,
 *   `aswell`/`atleast`/`incase`/`infront`. This table answers with a single word; splitting a typed
 *   word into two is a different rewrite with its own display and undo rules, so it is left out
 *   rather than smuggled in here (`everytime` is in the dictionary; the other four are not).
 * - **`maintainable`** — it is spelled correctly; the corpus simply has it once.
 * - **Anything a personal word covers.** The caller checks the user's own words first, exactly as
 *   step 0's contraction aliases do: a hand-added "Grammer" (the surname) keeps.
 *
 * The proper long-term fix is the dictionary generator, not this table: a misspelling in the asset
 * is also offered by prediction. Until the asset changes, this is the smallest change that lets the
 * keyboard correct the mistakes it otherwise could not reach at all.
 *
 * Pure and Android-free: unit-tested on the JVM runner, consulted by `WordPredictor.autoCorrect`
 * before its in-dictionary short-circuit.
 */
internal object KnownMisspellings {

    /**
     * Typed (lowercase) → the spelling that commits. Every key is a dictionary word (that is why it
     * needs the entry) and every value is a different, more frequent dictionary word.
     */
    private val TABLE: Map<String, String> = mapOf(
        "untill" to "until",
        "occured" to "occurred",
        "occuring" to "occurring",
        "accomodate" to "accommodate",
        "accomodation" to "accommodation",
        "tommorow" to "tomorrow",
        "wierd" to "weird",
        "publically" to "publicly",
        "grammer" to "grammar",
        "dissapointed" to "disappointed",
        "embarassed" to "embarrassed",
        "millenium" to "millennium",
        "prefered" to "preferred",
    )

    /** Read-only view for tests and the docs. */
    fun entries(): Map<String, String> = TABLE

    /**
     * The canonical spelling for [word] when it is one of the known misspellings, or null.
     *
     * Case-insensitive: the caller carries the typed word's capitalisation onto the answer.
     */
    fun targetFor(word: String): String? = if (word.isEmpty()) null else TABLE[word.lowercase()]
}
