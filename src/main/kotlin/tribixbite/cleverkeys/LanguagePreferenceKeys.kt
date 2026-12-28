package tribixbite.cleverkeys

import android.content.SharedPreferences
import android.util.Log
import com.google.gson.Gson
import com.google.gson.JsonParser
import com.google.gson.reflect.TypeToken
import java.io.IOException

/**
 * Helper for language-specific preference keys.
 *
 * Prior to v1.1.86, custom_words and disabled_words were global (not language-specific).
 * This helper provides language-specific keys and migration utilities.
 *
 * @since v1.1.86
 */
object LanguagePreferenceKeys {
    private const val TAG = "LanguagePreferenceKeys"

    private val gson = Gson()
    private val wordMapType = object : TypeToken<MutableMap<String, Int>>() {}.type

    /** Added to a custom-words key to name the copy a damaged value is kept in. */
    const val UNREADABLE_SUFFIX = "_unreadable"

    // Legacy global keys (pre-v1.1.86)
    private const val LEGACY_CUSTOM_WORDS = "custom_words"
    private const val LEGACY_DISABLED_WORDS = "disabled_words"

    // Version flag for migration
    private const val MIGRATION_VERSION_KEY = "lang_pref_migration_version"
    private const val CURRENT_MIGRATION_VERSION = 1

    /**
     * Get the custom words preference key for a language.
     *
     * @param languageCode ISO 639-1 language code (e.g., "en", "es", "fr")
     * @return Preference key like "custom_words_en"
     */
    fun customWordsKey(languageCode: String): String = "custom_words_${languageCode.lowercase()}"

    /**
     * What a custom-words key holds, and whether it could be read. [json] is null for a key
     * that was never written, and for one that holds something unreadable: only [damaged]
     * tells those apart, and a damaged one must never be treated as "no words yet" — the next
     * change would replace it and lose every word in it.
     *
     * Every writer of that key reads it through here first: the Dictionary Manager, the
     * keyboard's own add-word path, the importer and the legacy migration (round 17).
     */
    class StoredCustomWords(
        val json: String?,
        val words: MutableMap<String, Int>,
        val damaged: Boolean,
        /** The raw value, including a wrong-typed value that cannot be written with putString. */
        val rawValue: Any? = json,
    ) {
        /** Whether the damaged value can be copied to the string aside without losing its type. */
        val canPreserve: Boolean get() = !damaged || rawValue is String
    }

    fun readCustomWords(prefs: SharedPreferences, key: String): StoredCustomWords {
        // Inspect the raw map first. Some preference implementations/mocks return the default
        // from getString() instead of throwing for a wrong-typed value; that must not make a
        // damaged value look absent and authorize a subsequent overwrite.
        val rawValue = runCatching { prefs.all[key] }.getOrNull()
        if (rawValue != null && rawValue !is String) {
            return StoredCustomWords(null, LinkedHashMap(), true, rawValue)
        }
        val stored = try {
            prefs.getString(key, null)
        } catch (e: ClassCastException) {
            // SharedPreferences throws when a key contains another kind of value. Do not turn
            // that into an empty list: retain the raw value and make every writer fail closed.
            val raw = rawValue ?: runCatching { prefs.all[key] }.getOrNull()
            return StoredCustomWords(null, LinkedHashMap(), true, raw)
        } ?: return StoredCustomWords(null, LinkedHashMap(), false)
        val words: MutableMap<String, Int>? = try {
            val json = JsonParser.parseString(stored)
            if (!json.isJsonObject) null else gson.fromJson<MutableMap<String, Int>>(json, wordMapType)
        } catch (_: Exception) {
            null
        }
        return if (words == null) StoredCustomWords(stored, LinkedHashMap(), true, stored)
        else StoredCustomWords(stored, words, false, stored)
    }

    /**
     * The key to keep a damaged custom-words value in, or null when there is no preservable
     * damaged value. A wrong-typed value cannot be represented by [SharedPreferences.Editor]
     * `putString`; writers must refuse to replace it rather than silently losing it.
     */
    fun damagedCustomWordsKey(key: String, read: StoredCustomWords): String? =
        if (read.damaged && read.canPreserve) "$key$UNREADABLE_SUFFIX" else null

    /**
     * The stored custom words under [key], or null when they could not be read. A reader that
     * only shows them can take an unreadable list for an empty one; a writer must not, and the
     * keyboard's own paths ask here before they decide anything from "not found" (round 17):
     * the list that could not be read may still hold every word
     * (`docs/BUG-HUNT-2026-12-22-R17.md`, fix 2).
     */
    fun readableCustomWordList(prefs: SharedPreferences, key: String): Map<String, Int>? =
        readCustomWords(prefs, key).let { if (it.damaged) null else it.words }

    /**
     * Get the disabled words preference key for a language.
     *
     * @param languageCode ISO 639-1 language code (e.g., "en", "es", "fr")
     * @return Preference key like "disabled_words_en"
     */
    fun disabledWordsKey(languageCode: String): String = "disabled_words_${languageCode.lowercase()}"

    /**
     * Get the swipe-priority preference key for a language: a JSON object
     * `{word: storedLevel}` of the personal-dictionary words the user RAISED for swiping
     * ([SwipePriority]). Absent = every word at [SwipePriority.NORMAL].
     *
     * @param languageCode ISO 639-1 language code (e.g., "en", "es", "fr")
     * @return Preference key like "swipe_priority_en"
     * @since 2026-10-08 (user swipe priority)
     */
    fun swipePriorityKey(languageCode: String): String = "swipe_priority_${languageCode.lowercase()}"

    /**
     * Check if migration from global keys to language-specific keys is needed.
     *
     * @param prefs SharedPreferences to check
     * @return true if migration is needed
     */
    fun needsMigration(prefs: SharedPreferences): Boolean {
        val migrationVersion = prefs.getInt(MIGRATION_VERSION_KEY, 0)
        return migrationVersion < CURRENT_MIGRATION_VERSION
    }

    /**
     * Migrate legacy global custom/disabled words to English-specific keys.
     *
     * This should be called once on app startup (or vocabulary load) to
     * migrate existing user data to the new per-language format.
     *
     * Migration sources (in priority order):
     * 1. `custom_words` in DirectBootAwarePreferences (JSON Map format)
     * 2. `user_words` in separate "user_dictionary" SharedPreferences (StringSet format)
     * 3. `disabled_words` in DirectBootAwarePreferences (StringSet format)
     *
     * @param prefs SharedPreferences to migrate (DirectBootAwarePreferences)
     * @return true if migration was performed, false if already done
     */
    fun migrateToLanguageSpecific(prefs: SharedPreferences): Boolean {
        if (!needsMigration(prefs)) {
            return false
        }

        val editor = prefs.edit()
        val enCustomKey = customWordsKey("en")
        val enDisabledKey = disabledWordsKey("en")

        // Migrate custom_words JSON format to custom_words_en
        val legacyCustomWords = prefs.getString(LEGACY_CUSTOM_WORDS, null)
        if (legacyCustomWords != null && legacyCustomWords != "{}" && !prefs.contains(enCustomKey)) {
            editor.putString(enCustomKey, legacyCustomWords)
            Log.i(TAG, "Migrated custom_words (JSON) to $enCustomKey")
        }

        // Migrate disabled_words to disabled_words_en
        val legacyDisabledWords = prefs.getStringSet(LEGACY_DISABLED_WORDS, null)
        if (legacyDisabledWords != null && legacyDisabledWords.isNotEmpty() && !prefs.contains(enDisabledKey)) {
            editor.putStringSet(enDisabledKey, legacyDisabledWords)
            Log.i(TAG, "Migrated disabled_words to $enDisabledKey (${legacyDisabledWords.size} words)")
        }

        // Mark migration complete
        editor.putInt(MIGRATION_VERSION_KEY, CURRENT_MIGRATION_VERSION)
        editor.apply()

        Log.i(TAG, "Language preference migration complete (version $CURRENT_MIGRATION_VERSION)")
        return true
    }

    // NOTE: migrateUserDictionary() was removed in v1.2.2 - it was vestigial code that duplicated
    // DictionaryManager.migrateLegacyCustomWords() but with bugs (hardcoded "en", didn't clear legacy data).
    // DictionaryManager now handles all legacy migration correctly using Locale.getDefault().language.

    /**
     * Inverse of customWordsKey — given a pref key, return the language code if
     * it matches the custom-words prefix pattern, or null otherwise. The copy kept beside a
     * list that could not be read (`custom_words_<lang>_unreadable`, round 17) is not a
     * language's list and has no language: until then it was taken for a language of its own,
     * "en_unreadable", which backups then carried as a word list.
     */
    fun languageFromCustomWordsKey(key: String): String? {
        // The legacy global list's own aside copy is `custom_words_unreadable`: without this
        // line it read back as the language "unreadable" (round 17, found by the test below).
        if (key == LEGACY_CUSTOM_WORDS + UNREADABLE_SUFFIX) return null
        if (!key.startsWith("custom_words_") || key.length <= "custom_words_".length) return null
        return key.removePrefix("custom_words_").takeIf { !it.endsWith(UNREADABLE_SUFFIX) }
    }

    /**
     * Inverse of swipePriorityKey (user swipe priority, 2026-10-08).
     */
    fun languageFromSwipePriorityKey(key: String): String? =
        if (key.startsWith("swipe_priority_") && key.length > "swipe_priority_".length)
            key.removePrefix("swipe_priority_") else null

    /**
     * Inverse of disabledWordsKey.
     */
    fun languageFromDisabledWordsKey(key: String): String? =
        if (key.startsWith("disabled_words_") && key.length > "disabled_words_".length)
            key.removePrefix("disabled_words_") else null

    /**
     * Get all language codes that have custom words stored.
     *
     * @param prefs SharedPreferences to scan
     * @return List of language codes with custom words
     */
    fun getLanguagesWithCustomWords(prefs: SharedPreferences): List<String> {
        return prefs.all.keys
            .filter { it.startsWith("custom_words_") }
            .mapNotNull { languageFromCustomWordsKey(it) }
            .distinct()
    }

    /**
     * Get all language codes that have a swipe-priority map stored.
     *
     * @param prefs SharedPreferences to scan
     * @return List of language codes with a `swipe_priority_<lang>` key
     */
    fun getLanguagesWithSwipePriorities(prefs: SharedPreferences): List<String> {
        return prefs.all.keys
            .filter { it.startsWith("swipe_priority_") && it.length > "swipe_priority_".length }
            .map { it.removePrefix("swipe_priority_") }
            .distinct()
    }

    /**
     * Get all language codes that have disabled words stored.
     *
     * @param prefs SharedPreferences to scan
     * @return List of language codes with disabled words
     */
    fun getLanguagesWithDisabledWords(prefs: SharedPreferences): List<String> {
        return prefs.all.keys
            .filter { it.startsWith("disabled_words_") }
            .map { it.removePrefix("disabled_words_") }
            .distinct()
    }
}
