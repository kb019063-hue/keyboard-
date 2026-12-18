package tribixbite.cleverkeys.clipboard

/**
 * Whether anything deletes clipboard history for the current settings (2026-12-17 audit).
 *
 * This fork's headline claim is the one in `README.md`'s "Why this exists": *"Gboard's clipboard
 * keeps ~5 snippets and drops the oldest. This keyboard keeps them indefinitely."* That claim was
 * true, but it was true the way a comment is true — three separate inline comparisons had to keep
 * agreeing:
 *
 *  - `pruneByCountAndCleanMedia`: `if (maxHistorySize <= 0) return` (0 = unlimited);
 *  - `reconcileExpiredEntries` / `clearExpiredAndGetHistory`: `if (ttlMs == Long.MAX_VALUE)`;
 *  - and the settings copy that promises entries persist "until the duration above".
 *
 * Any one of them drifting — an off-by-one, a `>=` where the setting means "never", a new caller
 * that forgets the gate — silently converts "keeps them indefinitely" into "quietly deletes your
 * clips". The rule now lives in one pure place, so the default can be tested instead of asserted.
 *
 * The shipped defaults are `CLIPBOARD_HISTORY_LIMIT = 0` and `CLIPBOARD_HISTORY_DURATION = -1`.
 */
object ClipboardRetentionPolicy {

    /** The "never expire" sentinel for a duration in minutes (`CLIPBOARD_HISTORY_DURATION`). */
    const val NEVER_EXPIRES_MINUTES = -1

    /** The TTL sentinel for "never expires", as produced by `getHistoryTtlMs()`. */
    val NEVER_EXPIRES_TTL_MS = Long.MAX_VALUE

    /**
     * Whether a count limit prunes. `0` is "Unlimited" in the settings slider (range 0..500), so
     * only a positive limit may delete rows — the comparison is deliberately `> 0`, not `>= 0`.
     */
    fun countLimitPrunes(countLimit: Int): Boolean = countLimit > 0

    /**
     * Whether a finite duration expires rows. Every value except the `-1` sentinel is finite,
     * including `0` (expire immediately) — that is what `getHistoryTtlMs()` does with it.
     */
    fun durationExpires(durationMinutes: Int): Boolean = durationMinutes != NEVER_EXPIRES_MINUTES

    /** The same question for a TTL already converted to milliseconds. */
    fun ttlExpires(ttlMs: Long): Boolean = ttlMs != NEVER_EXPIRES_TTL_MS

    /**
     * The claim the README makes, as a predicate: at these settings, nothing deletes an unpinned
     * entry by count or by age. (Explicit actions still delete: clearing history, removing an
     * entry, and re-copying identical content, which replaces the row instead of appending.)
     */
    fun keepsEverythingIndefinitely(countLimit: Int, durationMinutes: Int): Boolean =
        !countLimitPrunes(countLimit) && !durationExpires(durationMinutes)

    /** The shipped defaults: unlimited count, never expire. */
    fun defaultsKeepEverythingIndefinitely(countLimit: Int, durationMinutes: Int): Boolean =
        keepsEverythingIndefinitely(countLimit, durationMinutes) &&
            countLimit == 0 && durationMinutes == NEVER_EXPIRES_MINUTES
}
