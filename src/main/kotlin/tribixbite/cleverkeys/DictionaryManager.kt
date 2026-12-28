package tribixbite.cleverkeys

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import com.google.gson.Gson
import java.util.Locale

/**
 * The active prediction language and the user's custom words for it.
 *
 * v1.2.2: Uses same storage as CustomDictionarySource (custom_words_{lang} in DirectBootAwarePreferences)
 * so words added here appear in Dictionary Manager UI and can be deleted.
 *
 * ## What this class is NOT (ARC-079, 2026-08-29)
 *
 * It used to also keep a per-language [WordPredictor] cache, retaining one predictor for each
 * of the up-to-4 configured language slots so a slot toggle would not pay an async reload.
 * Each of those predictors loaded a **full dictionary** — the same ~5-10 MB
 * `PredictionCoordinator` had already loaded for the language actually being typed in — and
 * **no consumer ever read a prediction out of them**: nothing here handed a predictor out, and
 * every consumer gets theirs from `PredictionCoordinator.getWordPredictor()`. The cache's only
 * readers were its own bookkeeping (`isLoading`/`flushLearnedData`/`cleanup`) plus a
 * `preloadLanguages()` with zero callers. It also started a redundant UserDictionary
 * ContentObserver per cached language.
 *
 * The learned data those predictors appeared to protect is not per-instance: `ContextModel`
 * goes through `BigramStore`/`TrigramStore.getInstance`, and `PersonalizationEngine` through
 * `UserVocabulary.getInstance` — process singletons. So the coordinator's single predictor
 * flushes exactly the same stores, and the deletion loses no user learning. See
 * `PredictionCoordinatorLifecycleTest` for the surviving flush/teardown contract and
 * `LearningWiringDriftTest` for the residency pin that keeps a predictor out of this class.
 */
class DictionaryManager(private val context: Context) {

    // Use DirectBootAwarePreferences for consistency with CustomDictionarySource
    private val prefs: SharedPreferences = DirectBootAwarePreferences.get_shared_preferences(context)
    private val gson = Gson()
    private val userWords = mutableSetOf<String>()
    private var currentLanguage: String = "en"

    /**
     * Case-folded shadow of [userWords] — a READ-SIDE view, never the storage.
     *
     * [userWords] keeps exact, case-sensitive membership: a user who added both `Foo` and `foo`
     * owns two entries, removing one leaves the other, and both persist verbatim. This view
     * exists so [isUserWordIgnoringCase] can answer "did the user claim ANY casing of this
     * string?" as a set lookup, without changing what is stored, added, removed or written back.
     *
     * `null` means "not computed" — which is also the state of a freshly allocated instance —
     * so [mutateUserWords] can invalidate by assignment and the worst case of a missed read is a
     * rebuild, never a stale answer.
     */
    private var foldedUserWordsCache: Set<String>? = null

    init {
        // Pre-v1.1.86 GLOBAL custom_words/disabled_words → the per-language `_en` keys.
        // Re-homed here 2026-08-18: this ran inside OptimizedVocabulary's load, which is
        // being deleted with the neural engine. It must run BEFORE migrateLegacyCustomWords
        // below, because that one CREATES custom_words_<lang> and this one skips whenever
        // custom_words_en already exists — reversing the order would strand every
        // pre-v1.1.86 user's custom and disabled words. Idempotent (version-flagged).
        LanguagePreferenceKeys.migrateToLanguageSpecific(prefs)

        // Migrate legacy custom words BEFORE loading (one-time migration)
        migrateLegacyCustomWords()
        setLanguage(Locale.getDefault().language)
        loadUserWords()
    }

    /**
     * Migrate custom words from legacy storage format to new format.
     *
     * Legacy format (pre-v1.2.2):
     *   - SharedPreferences file: "user_dictionary"
     *   - Key: "user_words"
     *   - Format: StringSet
     *
     * New format (v1.2.2+):
     *   - SharedPreferences: DirectBootAwarePreferences
     *   - Key: "custom_words_{lang}" (e.g., "custom_words_en")
     *   - Format: JSON map {"word": frequency}
     *
     * This migration runs once and clears the legacy data after successful migration.
     */
    private fun migrateLegacyCustomWords() {
        try {
            val legacyPrefs = context.getSharedPreferences("user_dictionary", Context.MODE_PRIVATE)
            val legacyWords = legacyPrefs.getStringSet("user_words", null)

            if (legacyWords.isNullOrEmpty()) {
                // No legacy data to migrate
                return
            }

            Log.i(TAG, "Found ${legacyWords.size} legacy custom words to migrate")

            // Migrate to the default language (usually "en", but use system locale)
            val migrationLang = Locale.getDefault().language
            val targetKey = LanguagePreferenceKeys.customWordsKey(migrationLang)

            // Load any existing words in the new format
            val stored = LanguagePreferenceKeys.readCustomWords(prefs, targetKey)
            val existingWords: MutableMap<String, Int> = stored.words
            // A list that cannot be read is kept beside the key before it is replaced (round 17).
            val damagedKey = LanguagePreferenceKeys.damagedCustomWordsKey(targetKey, stored)
            if (stored.damaged && damagedKey == null) {
                // A wrong-typed value cannot be copied with putString. Never migrate over it.
                Log.e(TAG, "The custom words in $targetKey have an unreadable type; migration stopped")
                return
            }

            // Merge legacy words (don't overwrite existing words with same key)
            var migratedCount = 0
            for (word in legacyWords) {
                if (!existingWords.containsKey(word)) {
                    // Wave U2: user-added words default to the top of the 1..255
                    // stored scale — the legacy set had no frequencies, and these
                    // are words the user explicitly claimed.
                    existingWords[word] = UserWordFrequency.DEFAULT
                    migratedCount++
                }
            }

            // Save merged words to new format. The copy of a list that could not be read goes in
            // the same editor, and the legacy set is dropped ONLY once this commit answered true:
            // with `apply()` a write the store did not take was still followed by the removal of
            // the legacy set, and the user's words were then in neither place (round 17).
            val merged = prefs.edit().apply {
                damagedKey?.let { putString(it, stored.json) }
                putString(targetKey, gson.toJson(existingWords))
            }.commit()

            if (!merged) {
                // The legacy set is the only copy left: keep it, so the next start tries again.
                Log.e(TAG, "Could not write the migrated custom words to '$targetKey'; the legacy set is kept")
                return
            }

            // Clear legacy data after successful migration
            legacyPrefs.edit()
                .remove("user_words")
                .apply()

            Log.i(TAG, "Migrated $migratedCount legacy words to '$targetKey' (${existingWords.size} total)")

        } catch (e: Exception) {
            Log.e(TAG, "Failed to migrate legacy custom words", e)
        }
    }

    /**
     * Set the active prediction language.
     *
     * Pure bookkeeping since ARC-079: it records the language and swaps in that language's
     * user-word set. The dictionary behind it is loaded by the ONE predictor the process
     * owns — `PredictionCoordinator.reloadWordPredictorDictionary` / `setConfig` call
     * `wordPredictor.loadDictionaryAsync(...)` and this method together, so there is no path
     * that moves the active language without reloading the serving dictionary.
     *
     * Callers rely on this being SYNCHRONOUS: `PreferenceUIUpdateHandler` re-warms the swipe
     * engine immediately afterwards and the prewarm reads [getCurrentLanguage].
     */
    fun setLanguage(languageCode: String?) {
        val code = languageCode ?: "en"
        val languageChanged = currentLanguage != code
        if (BuildConfig.ENABLE_VERBOSE_LOGGING) Log.d(TAG, "Active language: '$currentLanguage' -> '$code'")
        currentLanguage = code

        // Reload user words if language changed
        if (languageChanged) {
            loadUserWords()
        }
    }

    /**
     * Add a word to the user dictionary for current language.
     * Uses same storage as CustomDictionarySource so words appear in Dictionary Manager.
     *
     * @return true when [word] was NEW to the store (exact case, against a fresh read — so a word
     *   another writer stored since load counts as already present). The IME's undoable
     *   "Added … to dictionary" confirmation offers its undo only for a true add, so an undo can
     *   never remove a word the user already had. False also when the word could not be stored
     *   at all (the list could not be read and could not be copied aside); a caller that has to
     *   tell those apart asks [addUserWordReporting] instead (round 17).
     */
    fun addUserWord(word: String?): Boolean = addUserWordReporting(word) == UserWordAdd.ADDED

    /**
     * [addUserWord], saying which it was: new to the store, already stored, or NOT stored at
     * all because the stored list could not be read and could not be copied aside first
     * ([UserWordAdd.NOT_SAVED], round 17; see `docs/BUG-HUNT-2026-12-22-R17.md`). Until then
     * the caller got a plain false for both
     * "already there" and "not saved", and told the user "Added … to dictionary" for the
     * second.
     */
    fun addUserWordReporting(word: String?): UserWordAdd {
        if (word.isNullOrEmpty()) return UserWordAdd.NOT_SAVED

        val (inserted, outcome) = persistUserWords(added = setOf(word))
        val added = when {
            outcome != UserWordWrite.WRITTEN -> UserWordAdd.NOT_SAVED
            word in inserted -> UserWordAdd.ADDED
            else -> UserWordAdd.ALREADY_STORED
        }
        if (BuildConfig.ENABLE_VERBOSE_LOGGING) Log.d(TAG, "Add to custom words for '$currentLanguage': $added")
        return added
    }

    /**
     * Remove a word from the user dictionary.
     *
     * @return true when [word] WAS stored (exact case, against a fresh read) and is gone now.
     *   The IME's undoable "Removed … from dictionary" confirmation offers its undo only for
     *   a true removal, so an undo can never put back a word that was never there (round 17).
     */
    fun removeUserWord(word: String): Boolean = removeUserWordReporting(word) == UserWordRemove.REMOVED

    /**
     * [removeUserWord], saying which it was: the word was stored and is gone
     * ([UserWordRemove.REMOVED]); it was not stored ([UserWordRemove.NOT_STORED]); the stored
     * list could not be read, so whether the word was in it is not known and nothing was
     * changed ([UserWordRemove.UNKNOWN], round 17); or the list could not be copied aside and
     * nothing was changed ([UserWordRemove.NOT_SAVED]). Until then all four were one void
     * call, and the undo said "Removed … from dictionary" every time.
     */
    fun removeUserWordReporting(word: String): UserWordRemove {
        val stored = LanguagePreferenceKeys.readCustomWords(prefs, getCustomWordsKey())
        val (_, outcome) = persistUserWords(removed = setOf(word))
        return when (outcome) {
            UserWordWrite.NOT_IN_UNREADABLE_LIST -> UserWordRemove.UNKNOWN
            UserWordWrite.NOT_COPIED_ASIDE, UserWordWrite.NOT_WRITTEN -> UserWordRemove.NOT_SAVED
            UserWordWrite.WRITTEN -> if (word in stored.words) UserWordRemove.REMOVED else UserWordRemove.NOT_STORED
        }
    }

    /**
     * Where a custom-words key that could not be read is copied before anything is written over
     * it, or null when it could not be copied — in which case nothing is written at all.
     * Until round 17 a failed copy was ignored, so the word list was replaced all the same.
     */
    private fun damagedCopyKey(key: String, stored: LanguagePreferenceKeys.StoredCustomWords): String? =
        LanguagePreferenceKeys.damagedCustomWordsKey(key, stored)?.takeIf {
            prefs.edit().putString(it, stored.json).commit()
        }

    /**
     * The swipe priority of personal-dictionary word [word] (any casing), or null when [word]
     * is not a personal-dictionary word at all. Read fresh from the store, so a level set in
     * the Dictionary Manager is seen immediately. Used by the "Prefer … when swiping?" offer to
     * decide whether there is still a level to raise to ([SwipeCorrectionPolicy.offerLevel]).
     * A word list that cannot be read answers [SwipePriority.NORMAL] rather than null (round 17):
     * the word may well be in it.
     */
    fun getSwipePriority(word: String): SwipePriority? {
        // An unreadable list may hold the word without being able to say so: the answer is
        // the default level, never null ("not the user's") for a word that may well exist.
        val stored = storedOrUnknown(word) ?: return null
        return swipePriorityOf(stored)
    }

    /** The level [stored] has in the freshly read priority key; NORMAL when it has none. */
    private fun swipePriorityOf(stored: String): SwipePriority {
        val map = SwipePriority.parseMap(
            prefs.getString(LanguagePreferenceKeys.swipePriorityKey(currentLanguage), null)
        )
        return map[stored] ?: SwipePriority.NORMAL
    }

    /**
     * Set the swipe priority of personal-dictionary word [word] (matched in any casing; the
     * level is stored under the casing the dictionary holds). [SwipePriority.NORMAL] removes
     * the entry.
     *
     * @return false (nothing written) when [word] is not a personal-dictionary word — a level
     *   only ever applies to a word the user owns. When the stored list cannot be read that
     *   cannot be told, so the level is written under [word] itself (round 17): the level lives
     *   in a key of its own, nothing of the unreadable list is touched, and the level counts
     *   again for the day the list can be read.
     */
    fun setSwipePriority(word: String, priority: SwipePriority): Boolean {
        val stored = storedOrUnknown(word) ?: return false
        val key = LanguagePreferenceKeys.swipePriorityKey(currentLanguage)
        val updated = SwipePriority.withLevel(SwipePriority.parseMap(prefs.getString(key, null)), stored, priority)
        val editor = prefs.edit()
        if (updated.isEmpty()) editor.remove(key) else editor.putString(key, SwipePriority.toJson(updated))
        editor.apply()
        return true
    }

    /**
     * The stored spelling of [word] in the FRESHLY read store: exact first, then case-folded.
     * When the stored list cannot be read, [word] itself: it may well be in that list, and the
     * level lives in a key of its own, so nothing of the unreadable list is touched.
     */
    private fun storedOrUnknown(word: String): String? =
        if (LanguagePreferenceKeys.readableCustomWordList(prefs, getCustomWordsKey()) == null) word
        else storedUserWordFor(word)

    /** The stored spelling of [word] in the FRESHLY read store: exact first, then case-folded. */
    private fun storedUserWordFor(word: String): String? {
        val keys = readStoredWordMap(getCustomWordsKey()).keys
        if (word in keys) return word
        val folded = word.lowercase(Locale.ROOT)
        return keys.firstOrNull { it.lowercase(Locale.ROOT) == folded }
    }

    /**
     * Check if a word is in the user dictionary, EXACTLY as stored.
     *
     * This is the storage's own semantics and the right question for "is this string, as
     * written, one the user added". For "did the user claim this word at all", which is what a
     * destructive rewrite must ask, use [isUserWordIgnoringCase].
     */
    fun isUserWord(word: String): Boolean = word in userWords

    /**
     * True when the user dictionary holds [word] in ANY casing.
     *
     * The one consumer is `SuggestionHandler.replaceModeContractionFor`, guard #4 of the
     * contraction system: a REPLACE-mode mapping SUBSTITUTES the display form and takes the
     * typed word's slot, so it must not fire on a word the user added by hand. That question is
     * about the word, not about its casing — someone who added `DONT` in caps has claimed the
     * string just as firmly as someone who added `dont`, and rewriting either to `don't`
     * destroys it in its own slot.
     *
     * It reads [foldedUserWordsCache] rather than folding the set on every lookup because the
     * call sits on the typing hot path (every prediction, every keystroke); the fold is built
     * once per mutation of the set, which happens only when the user adds, removes or clears a
     * word, or the active language reloads.
     *
     * **Why [Locale.ROOT] and not the user's locale.** Locale-sensitive case pairs — Turkish
     * dotless `ı`/`I`, Lithuanian accented `i` — would make the fold disagree with itself
     * depending on the device locale, so `Foo` could be found under one locale and missed under
     * another for the SAME stored set. `Locale.ROOT` is deterministic, and the languages that
     * ship REPLACE-mode contraction data (en, fr, it, de, nl) contain no such pair, so nothing
     * is lost by it. Do not "fix" this into a per-locale fold: it would make the answer depend
     * on state that is not the word set.
     */
    fun isUserWordIgnoringCase(word: String): Boolean =
        word.lowercase(Locale.ROOT) in foldedUserWords()

    /**
     * Clear the user dictionary — the whole store, including entries other writers
     * added since our last load. "Clear" is the one mutation whose scope is
     * legitimately everything, so it bypasses the fresh-read merge by declaring the
     * stored map empty.
     */
    fun clearUserDictionary() {
        persistUserWords(clearStored = true)
    }

    /**
     * Mutate [userWords] and drop the derived case-folded view, together.
     *
     * Every write to the set goes through here so the two cannot drift. A new write site that
     * skipped it would leave [isUserWordIgnoringCase] describing the previous contents —
     * protecting a word the user deleted, or failing to protect one they just added — with no
     * behavioural test necessarily noticing, which is why `ContractionUserWordGuardTest` also
     * pins this structurally.
     */
    private fun mutateUserWords(block: MutableSet<String>.() -> Unit) {
        userWords.block()
        foldedUserWordsCache = null
    }

    /** The case-folded view, rebuilt on first read after any mutation. */
    private fun foldedUserWords(): Set<String> =
        foldedUserWordsCache
            ?: userWords.mapTo(HashSet<String>(userWords.size)) { it.lowercase(Locale.ROOT) }
                .also { foldedUserWordsCache = it }

    /**
     * Get the custom words key for current language.
     * Uses LanguagePreferenceKeys for consistency with CustomDictionarySource.
     */
    private fun getCustomWordsKey(): String {
        return LanguagePreferenceKeys.customWordsKey(currentLanguage)
    }

    /**
     * Load user words from preferences (JSON format matching CustomDictionarySource)
     */
    private fun loadUserWords() {
        val stored = readStoredWordMap(getCustomWordsKey())

        // Clear + repopulate is ONE mutation as far as the folded view is concerned: it is
        // invalidated once, at the end, so a language switch cannot leave the previous
        // language's words visible to the contraction guard.
        mutateUserWords {
            clear()
            addAll(stored.keys)
        }
        if (BuildConfig.ENABLE_VERBOSE_LOGGING) Log.d(TAG, "Loaded ${userWords.size} custom words for '$currentLanguage'")
    }

    /** The stored word→frequency map for [key], freshly read; empty on absence or parse failure. */
    private fun readStoredWordMap(key: String): Map<String, Int> {
        val stored = LanguagePreferenceKeys.readCustomWords(prefs, key)
        if (stored.damaged) Log.e(TAG, "The custom words in $key could not be read")
        return stored.words
    }

    /**
     * The ONE write path to `custom_words_<lang>`: apply this mutation's delta on top of a
     * FRESH read of the store, adopt the result in RAM, persist it.
     *
     * C-4 (2026-09-06 audit, P1): the store has other writers — `CustomDictionarySource`
     * (Dictionary Manager UI) and backup import — and the old `saveUserWords` rewrote the
     * whole pref from the in-RAM [userWords] set, which is loaded only at construction and
     * on language change. Any word another writer added since then was silently DELETED by
     * the next IME-side add, and any word they deleted was resurrected. Membership is
     * therefore rebuilt as `freshStoredKeys + added − removed`: stale RAM never
     * contributes, so both stomp directions are closed. [userWords] is then synced to the
     * merged result (through [mutateUserWords], so the contraction guard's folded view
     * follows), which also lets `isUserWordIgnoringCase` see foreign adds at the next
     * mutation instead of the next language switch.
     *
     * Wave U2 (preserved here): frequencies already stored are KEPT — only words new to
     * the store get [UserWordFrequency.DEFAULT]. Removal is exact-case, matching the
     * set's case-sensitive membership contract (see [foldedUserWordsCache] KDoc).
     *
     * @param clearStored treat the store as empty regardless of its contents — the
     *   "clear everything" semantics of [clearUserDictionary], the one whole-store scope.
     * @return the words of [added] that were NOT in the freshly read store (the true inserts),
     *   and what became of the write ([UserWordWrite])
     */
    private fun persistUserWords(
        added: Set<String> = emptySet(),
        removed: Set<String> = emptySet(),
        clearStored: Boolean = false,
    ): Pair<Set<String>, UserWordWrite> {
        val key = getCustomWordsKey()
        val read = LanguagePreferenceKeys.readCustomWords(prefs, key)
        val stored: Map<String, Int> = if (clearStored) emptyMap() else read.words
        // A stored list that could not be read is copied aside first (rounds 17 and 18), and
        // the copy must be on disk before anything is replaced. Without it nothing changes, in
        // memory either: adding to, or removing from, "no words yet" would replace the only
        // copy of them.
        // Removing a word from a list that cannot be read changes nothing either: the list may
        // hold that word and every other, and the only honest answer is to keep it as it is.
        val unpreservable = read.damaged && !read.canPreserve
        val changesNothing = read.damaged &&
            (unpreservable || added.isEmpty() || damagedCopyKey(key, read) == null)
        // Even an explicit clear must not replace a value whose raw type cannot be preserved.
        val keepAsItIs = (!clearStored || unpreservable) && changesNothing
        val merged: Set<String> = if (keepAsItIs) stored.keys else {
            LinkedHashSet(stored.keys).apply {
                addAll(added)
                removeAll(removed)
            }
        }
        val outcome: UserWordWrite
        if (keepAsItIs) {
            // "Could not be read" and "could not be copied aside" are told apart for the log and
            // for the caller (round 17).
            val removing = added.isEmpty()
            outcome = if (removing) UserWordWrite.NOT_IN_UNREADABLE_LIST else UserWordWrite.NOT_COPIED_ASIDE
            Log.e(
                TAG,
                if (removing) "The custom words in $key could not be read; nothing was changed"
                else "The custom words in $key could not be read or copied aside; nothing was changed",
            )
        } else {
            outcome = UserWordWrite.WRITTEN
        }
        // In memory, the words being added count either way, so an undo offered for "added"
        // finds its word and takes it back out again.
        mutateUserWords {
            clear()
            addAll(merged)
            addAll(added)
        }
        if (keepAsItIs) return emptySet<String>() to outcome
        val wordsMap = merged.associateWith { stored[it] ?: UserWordFrequency.DEFAULT }
        val editor = prefs.edit().putString(key, gson.toJson(wordsMap))
        // The copy of the unreadable list was committed above and is already on disk. Nothing
        // to keep when the user asked for the whole list to be cleared.
        // A word that leaves the store leaves its swipe priority too (same editor, so the two
        // keys can never disagree on disk): re-adding it later starts at NORMAL.
        //
        // The levels are left EXACTLY as they are when the word list could not be read (round 17).
        // Which words are stored is then not known: they may be the very words the unreadable
        // list (or the copy of it kept beside the key) holds, and pruning them to the words this
        // write knows about would drop every level the user ever set. A level of a word that is
        // not in the list is never consulted (getSwipePriority answers null for it), so keeping
        // it costs nothing and loses nothing. Clearing the dictionary is the one write that
        // drops them all, with the words.
        val priorityKey = LanguagePreferenceKeys.swipePriorityKey(currentLanguage)
        val priorities = SwipePriority.parseMap(prefs.getString(priorityKey, null))
        val kept = if (read.damaged && !clearStored) priorities else priorities.filterKeys { it in merged }
        if (kept.size != priorities.size) {
            if (kept.isEmpty()) editor.remove(priorityKey) else editor.putString(priorityKey, SwipePriority.toJson(kept))
        }
        // Round 17: this used to be `apply()`, which says nothing about whether the store took
        // the write. A full disk then left the keyboard saying "Added … to dictionary" for a
        // word that was gone after a restart. `commit()` is the only form that answers; the
        // write is one small string, on the same path that already read and committed the copy
        // of an unreadable list.
        if (!editor.commit()) {
            Log.e(TAG, "The custom words in $key could not be written to storage; they are kept in memory only")
            return emptySet<String>() to UserWordWrite.NOT_WRITTEN
        }
        return added.filterTo(HashSet<String>()) { it !in stored && it !in removed } to outcome
    }

    /**
     * Get the current language code
     */
    fun getCurrentLanguage(): String? = currentLanguage

    // ARC-079 (2026-08-29) — deleted with the per-language predictor cache:
    //
    //   isLoading()             had no production caller (one instrumented smoke test only);
    //                           load state belongs to the serving predictor, which consumers
    //                           reach via PredictionCoordinator.getWordPredictor().
    //   preloadLanguages()      had NO callers at all — it existed solely to warm the cache.
    //   getConfiguredLanguages() served only the cache's eviction retention set.
    //   flushLearnedData()      \ both fanned out to cached predictors that were never fed a
    //   cleanup()               / word; the coordinator flushes the same singleton stores.
    //
    // PredictionCoordinator.flushLearnedData/shutdown are now the sole learned-data
    // checkpoints (PredictionCoordinatorLifecycleTest).

    companion object {
        private const val TAG = "DictionaryManager"
    }
}

/** What became of the one write [DictionaryManager] makes to the stored word list. */
internal enum class UserWordWrite {
    /** The list was read and the change written. */
    WRITTEN,

    /** The list could not be read, and the change was not an addition: nothing was changed. */
    NOT_IN_UNREADABLE_LIST,

    /** The list could not be read and could not be copied aside first: nothing was changed. */
    NOT_COPIED_ASIDE,

    /**
     * The change was made in memory but the store did not take it (there was room for the copy
     * of an unreadable list, or none was needed). Before round 17 this was silent: the keyboard
     * said "Added … to dictionary" and the word was gone after a restart.
     */
    NOT_WRITTEN,
}

/** What [DictionaryManager.addUserWordReporting] did. */
enum class UserWordAdd {
    /** The word is new to the store and was written. */
    ADDED,

    /** The word was stored already; the store is as it was. */
    ALREADY_STORED,

    /**
     * Nothing was stored: the stored list could not be read and could not be copied aside
     * first (or, for an empty word, there was nothing to store).
     */
    NOT_SAVED,
}

/** What [DictionaryManager.removeUserWordReporting] did. */
enum class UserWordRemove {
    /** The word was stored and is gone. */
    REMOVED,

    /** The word was not stored; the store is as it was. */
    NOT_STORED,

    /** The stored list could not be read: whether it held the word is not known, and it was kept as it is. */
    UNKNOWN,

    /** The stored list could not be copied aside first; nothing was changed. */
    NOT_SAVED,
}
