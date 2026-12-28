package tribixbite.cleverkeys.backup

import android.content.SharedPreferences
import android.util.Log
import com.google.gson.Gson
import tribixbite.cleverkeys.LanguagePreferenceKeys
import tribixbite.cleverkeys.SwipePriority
import java.io.IOException

/**
 * Stateless apply step for `DictImportPlan`.
 *
 * Atomicity contract: ONE editor + ONE `editor.commit()` regardless of
 * language count. Replaces the legacy `importDictionaries` flow which
 * called `editor.apply()` separately per language (BackupRestoreManager.kt
 * lines 1248, 1271, 1298, 1329) — that's a pre-existing partial-state risk
 * we get to fix as a side-effect.
 */
object DictImportApplier {

    private const val TAG = "DictImportApplier"
    private val gson = Gson()

    /**
     * Returns count summary as `Pair<customApplied, disabledApplied>`.
     * Caller wraps into the project's `DictionaryImportResult` type.
     *
     * @throws IOException when the words could not be saved. `SharedPreferences` keeps them in
     *   memory even then; `BackupRestoreManager` puts the previous values back.
     */
    fun apply(
        plan: DictImportPlan,
        excludedCustom: Set<LangWord>,
        excludedDisabled: Set<LangWord>,
        prefs: SharedPreferences,
    ): Pair<Int, Int> {
        val editor = prefs.edit()
        var customApplied = 0
        var disabledApplied = 0

        // The custom-word map each language ends up with — what swipe priorities are
        // checked against below.
        val finalCustom = HashMap<String, Set<String>>()

        // Custom words: read-modify-write per language, but write goes through
        // the SAME editor so commit() is atomic across all languages.
        for ((lang, words) in plan.mergedCustomWordsByLang) {
            val key = LanguagePreferenceKeys.customWordsKey(lang)
            val stored = LanguagePreferenceKeys.readCustomWords(prefs, key)
            val existing: MutableMap<String, Int> = stored.words
            // A list that cannot be read is kept beside the key before it is replaced. Until
            // round 17 the import took it for an empty list and wrote over it. A wrong-typed
            // value has no lossless string copy; refuse the import instead of replacing it.
            val damagedKey = LanguagePreferenceKeys.damagedCustomWordsKey(key, stored)
            if (stored.damaged && damagedKey == null) {
                throw IOException("The custom words in $key have an unreadable type; import stopped")
            }
            damagedKey?.let { aside ->
                editor.putString(aside, stored.json)
            }

            for ((word, freq) in words) {
                val lw = LangWord(lang, word)
                if (lw in excludedCustom) continue
                if (existing.containsKey(word)) continue   // already present (current state)
                existing[word] = freq
                customApplied++
            }

            editor.putString(key, gson.toJson(existing))
            finalCustom[lang] = existing.keys.toSet()
        }

        // Swipe priorities (2026-10-08): a level is applied only to a word that IS a
        // personal-dictionary word once this import lands (so a deselected word gets none),
        // and only where this device has no level for it yet — an import adds, never lowers.
        var prioritiesApplied = 0
        for ((lang, levels) in plan.mergedSwipePrioritiesByLang) {
            val words = finalCustom[lang] ?: readCustomWordKeys(prefs, lang)
            val key = LanguagePreferenceKeys.swipePriorityKey(lang)
            var current = SwipePriority.parseMap(prefs.getString(key, null))
            var changed = false
            for ((word, level) in levels) {
                if (word !in words || word in current) continue
                current = SwipePriority.withLevel(current, word, level)
                changed = true
                prioritiesApplied++
            }
            if (changed) editor.putString(key, SwipePriority.toJson(current))
        }
        if (prioritiesApplied > 0) Log.i(TAG, "Applied $prioritiesApplied swipe priorities")

        // Word lists that could not be read where the backup was made (round 17): put back
        // beside their keys, and only where this device keeps none of its own — an import
        // must never overwrite the only copy of THIS device's unreadable list.
        for ((lang, rawText) in plan.keptAsideCustomWordsByLang) {
            val asideKey = LanguagePreferenceKeys.customWordsKey(lang) + LanguagePreferenceKeys.UNREADABLE_SUFFIX
            if (prefs.getString(asideKey, null) == null) editor.putString(asideKey, rawText)
        }

        // Disabled words: same pattern with StringSet storage.
        for ((lang, words) in plan.mergedDisabledWordsByLang) {
            val key = LanguagePreferenceKeys.disabledWordsKey(lang)
            val existing = readDisabledWordsForImport(prefs, key)

            for (word in words) {
                val lw = LangWord(lang, word)
                if (lw in excludedDisabled) continue
                if (word in existing) continue
                existing.add(word)
                disabledApplied++
            }

            editor.putStringSet(key, existing)
        }

        if (!editor.commit()) {
            // Thrown, not logged: the counts below would tell the user the words are saved.
            throw IOException("The dictionary words could not be saved (editor.commit() returned false)")
        }
        return customApplied to disabledApplied
    }

    /** Read a disabled-word set without ever treating a wrong-typed value as an empty set. */
    private fun readDisabledWordsForImport(prefs: SharedPreferences, key: String): MutableSet<String> {
        val raw = runCatching { prefs.all[key] }.getOrNull()
        if (raw != null && (raw !is Set<*> || raw.any { it !is String })) {
            throw IOException("The disabled words in $key have an unreadable type; import stopped")
        }
        return try {
            prefs.getStringSet(key, emptySet())?.toMutableSet() ?: mutableSetOf()
        } catch (e: Exception) {
            throw IOException("The disabled words in $key could not be read; import stopped", e)
        }
    }

    /**
     * The stored custom-word keys of [lang] (a language the plan carries no words for).
     *
     * The KEY is built from the language: until round 17 [lang] itself was passed where a
     * preference key belongs, so `getString("en")` answered null and every swipe level the
     * backup carried for a language whose words were already all there was dropped
     * (`docs/BUG-HUNT-2026-12-22-R17.md`, fix 8).
     */
    private fun readCustomWordKeys(prefs: SharedPreferences, lang: String): Set<String> =
        LanguagePreferenceKeys.readCustomWords(prefs, LanguagePreferenceKeys.customWordsKey(lang)).words.keys
}
