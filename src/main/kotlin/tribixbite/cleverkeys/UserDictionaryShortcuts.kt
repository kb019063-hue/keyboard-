package tribixbite.cleverkeys

import java.util.Locale

/**
 * One personal-dictionary text-expansion shortcut row from Android's `UserDictionary.Words`
 * provider (`SHORTCUT` -> `WORD`).
 *
 * Pure Kotlin (no `android.*`) so every matching, indexing, and verification rule is JVM-tested.
 */
data class ShortcutEntry(
    val shortcut: String,
    val expansion: String,
    val frequency: Int
)

/**
 * Immutable lookup table for one language's personal-dictionary shortcuts.
 *
 * Exact-case matches win over lowercase-folded matches so users can distinguish `OMW` and `omw`
 * if both exist, while typing `OMW` still matches a lowercase `omw` shortcut.
 */
class ShortcutTable private constructor(
    private val exact: Map<String, ShortcutEntry>,
    private val folded: Map<String, ShortcutEntry>
) {
    val isEmpty: Boolean get() = exact.isEmpty()

    fun match(token: String?): ShortcutEntry? {
        if (token.isNullOrEmpty() || exact.isEmpty()) return null
        return exact[token] ?: folded[token.lowercase(Locale.ROOT)]
    }

    companion object {
        val EMPTY = ShortcutTable(emptyMap(), emptyMap())

        fun of(rows: List<ShortcutEntry>): ShortcutTable {
            if (rows.isEmpty()) return EMPTY
            val exact = HashMap<String, ShortcutEntry>(rows.size)
            val folded = HashMap<String, ShortcutEntry>(rows.size)
            for (row in rows) {
                val key = row.shortcut
                val exp = row.expansion
                if (key.isEmpty() || exp.isEmpty()) continue
                if (key.length > ShortcutMatcher.MAX_SHORTCUT_LENGTH) continue
                if (key.any { it.isWhitespace() }) continue

                val prevExact = exact[key]
                if (prevExact == null || row.frequency >= prevExact.frequency) {
                    exact[key] = row
                }

                val foldedKey = key.lowercase(Locale.ROOT)
                val prevFolded = folded[foldedKey]
                if (prevFolded == null || row.frequency >= prevFolded.frequency) {
                    folded[foldedKey] = row
                }
            }
            return if (exact.isEmpty()) EMPTY else ShortcutTable(exact, folded)
        }
    }
}

/**
 * Observer-gated cache for [ShortcutTable], mirroring [UserDictionarySnapshotCache].
 *
 * Main-thread callers that only want a best-effort lookup (e.g. suppressing "Add to dictionary?")
 * use [cachedOrNull] so no ContentResolver query ever runs on the UI thread.
 */
internal class UserDictionaryShortcutCache {
    private data class Entry(val epoch: Long, val table: ShortcutTable)

    private val entries = HashMap<String, Entry>()
    private var epoch = 0L
    private var observerCount = 0

    @Synchronized
    fun shortcuts(language: String, read: (String) -> ShortcutTable): ShortcutTable {
        if (observerCount <= 0) return read(language)
        entries[language]?.let { if (it.epoch == epoch) return it.table }
        val fresh = read(language)
        entries[language] = Entry(epoch, fresh)
        return fresh
    }

    @Synchronized
    fun cachedOrNull(language: String): ShortcutTable? {
        if (observerCount <= 0) return null
        val entry = entries[language] ?: return null
        return if (entry.epoch == epoch) entry.table else null
    }

    @Synchronized
    fun providerChanged() {
        epoch++
        entries.clear()
    }

    @Synchronized
    fun observerStarted() {
        observerCount++
        entries.clear()
    }

    @Synchronized
    fun observerStopped() {
        if (observerCount > 0) observerCount--
        if (observerCount == 0) entries.clear()
    }
}

/**
 * Pure matching, trigger-verification, and suggestion-bar insertion helpers for personal
 * dictionary text-expansion shortcuts.
 */
object ShortcutMatcher {
    const val MAX_SHORTCUT_LENGTH = 32
    const val SHORTCUT_SCORE_FLOOR = 1_000_000

    /**
     * Extract the trailing whitespace-delimited token immediately before the cursor (e.g. `"@@"`
     * or `";sig"` or `"omw"`). Returns `null` when empty, ending in whitespace, or longer than
     * [MAX_SHORTCUT_LENGTH] (never matches a truncated suffix of a longer token).
     */
    fun extractTrailingToken(textBeforeCursor: CharSequence?): String? {
        if (textBeforeCursor.isNullOrEmpty()) return null
        val end = textBeforeCursor.length
        if (textBeforeCursor[end - 1].isWhitespace()) return null
        var start = end
        while (start > 0 && !textBeforeCursor[start - 1].isWhitespace()) {
            start--
            if (end - start > MAX_SHORTCUT_LENGTH) return null
        }
        return textBeforeCursor.subSequence(start, end).toString()
    }

    /**
     * Verify that [trigger] is still the complete trailing whitespace-delimited token immediately
     * before the cursor so tapping a shortcut chip never deletes unrelated text after a cursor
     * jump or edit.
     */
    fun verifyTriggerBeforeCursor(textBeforeCursor: CharSequence?, trigger: String): Boolean {
        if (textBeforeCursor == null || trigger.isEmpty()) return false
        if (textBeforeCursor.length < trigger.length) return false
        val start = textBeforeCursor.length - trigger.length
        if (textBeforeCursor.subSequence(start, textBeforeCursor.length).toString() != trigger) {
            return false
        }
        return start == 0 || textBeforeCursor[start - 1].isWhitespace()
    }

    /**
     * Prepend [entry]'s expansion at slot 0 of the suggestion bar, removing any duplicate entry
     * with the exact same text so the expansion appears cleanly once at the front.
     */
    fun insertExpansion(
        words: List<String>,
        scores: List<Int>,
        metas: List<SuggestionMeta>,
        entry: ShortcutEntry,
        originMeta: SuggestionMeta
    ): Triple<List<String>, List<Int>, List<SuggestionMeta>> {
        val outWords = ArrayList<String>(words.size + 1)
        val outScores = ArrayList<Int>(scores.size + 1)
        val outMetas = ArrayList<SuggestionMeta>(metas.size + 1)

        val expansion = entry.expansion
        val topScore = maxOf((scores.maxOrNull() ?: 0) + 10_000, SHORTCUT_SCORE_FLOOR)
        outWords.add(expansion)
        outScores.add(topScore)
        outMetas.add(originMeta)

        for (i in words.indices) {
            if (words[i] == expansion) continue
            outWords.add(words[i])
            outScores.add(scores.getOrElse(i) { 0 })
            outMetas.add(metas.getOrElse(i) { SuggestionMeta(SuggestionOrigin.DICTIONARY_PREFIX) })
        }

        return Triple(outWords, outScores, outMetas)
    }
}
