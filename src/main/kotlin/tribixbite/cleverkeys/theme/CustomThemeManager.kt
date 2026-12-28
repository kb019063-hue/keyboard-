package tribixbite.cleverkeys.theme

import android.content.Context
import android.content.SharedPreferences
import android.content.res.Resources
import android.os.Build
import android.util.Log
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import tribixbite.cleverkeys.R
import java.io.File
import java.util.UUID

/**
 * Manager for custom user-created keyboard themes.
 *
 * Features:
 * - Create and save custom themes
 * - Delete custom themes
 * - Export themes to JSON
 * - Import themes from JSON
 * - Reactive theme list updates
 * - Persistent storage via SharedPreferences
 *
 * Usage:
 * ```kotlin
 * val themeManager = CustomThemeManager(context)
 *
 * // Create custom theme
 * val theme = CustomTheme(
 *     name = "My Theme",
 *     colors = customColorScheme
 * )
 * themeManager.saveCustomTheme(theme)
 *
 * // Export theme
 * themeManager.exportTheme(theme, File("/path/to/theme.json"))
 *
 * // Import theme
 * themeManager.importTheme(File("/path/to/theme.json"))
 * ```
 */
class CustomThemeManager(private val context: Context) {

    // Use Device Encrypted storage for Direct Boot compatibility
    // Theme preferences are non-sensitive and needed at lock screen
    private val prefs: SharedPreferences = if (Build.VERSION.SDK_INT >= 24) {
        context.createDeviceProtectedStorageContext()
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    } else {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    /**
     * The raw text of stored entries that could not be parsed, re-written on every save.
     *
     * One damaged theme used to disappear on the next save — and with the whole array unreadable
     * ([unreadableStoredJson]) the next save replaced every theme the user had. Round 18 keeps
     * both: an entry that cannot be parsed travels with the next write untouched, and the text of
     * a list that could not be read at all is copied to [KEY_THEMES_UNREADABLE] before the first
     * write over it.
     */
    private val unparsedThemes = mutableListOf<String>()

    /** The stored list when none of it could be read, or null. Copied aside before a write. */
    private var unreadableStoredJson: String? = null

    /** A non-string value cannot be copied with putString; refuse every overwrite of it. */
    private var wrongTypedStoredValue = false

    /** Exact text last read from KEY_THEMES, used to detect a concurrent save or import. */
    private var loadedThemesJson: String? = null

    // Reactive list of custom themes
    private val _customThemes = MutableStateFlow<List<CustomTheme>>(loadCustomThemes())
    val customThemes: StateFlow<List<CustomTheme>> = _customThemes.asStateFlow()

    companion object {
        private const val TAG = "CustomThemeManager"
        private const val PREFS_NAME = "custom_keyboard_themes"
        private const val KEY_THEMES = "themes"

        /** Added to [KEY_THEMES] for the copy of a list that could not be read. */
        internal const val KEY_THEMES_UNREADABLE = "themes_unreadable"
        private const val MAX_CUSTOM_THEMES = 50
    }

    /**
     * Save a custom theme.
     *
     * @param theme CustomTheme to save
     * @return true if successful, false if limit reached or error occurred
     */
    fun saveCustomTheme(theme: CustomTheme): Boolean {
        val current = _customThemes.value.toMutableList()

        // Check if theme already exists (update)
        val existingIndex = current.indexOfFirst { it.id == theme.id }
        if (existingIndex >= 0) {
            current[existingIndex] = theme
        } else {
            // Check limit
            if (current.size >= MAX_CUSTOM_THEMES) {
                return false
            }
            current.add(theme)
        }

        // Save to preferences
        return if (saveCustomThemesToPrefs(current)) {
            _customThemes.value = current
            true
        } else {
            false
        }
    }

    /**
     * Delete a custom theme by ID.
     *
     * @param themeId ID of theme to delete
     * @return true if deleted, false if not found
     */
    fun deleteCustomTheme(themeId: String): Boolean {
        val current = _customThemes.value.toMutableList()
        // removeAll{} (Kotlin stdlib) replaces Collection#removeIf (API 24); both return
        // whether the list changed, so the `removed` flag semantics are preserved.
        val removed = current.removeAll { it.id == themeId }

        return if (removed && saveCustomThemesToPrefs(current)) {
            _customThemes.value = current
            true
        } else {
            false
        }
    }

    /**
     * Get a custom theme by ID.
     * Handles both raw UUID and "custom_" prefixed IDs.
     *
     * @param themeId ID of theme to retrieve (with or without "custom_" prefix)
     * @return CustomTheme if found, null otherwise
     */
    fun getCustomTheme(themeId: String): CustomTheme? {
        // Strip "custom_" prefix if present
        val rawId = themeId.removePrefix("custom_")
        return _customThemes.value.find { it.id == rawId }
    }

    /**
     * Get all custom theme IDs.
     * Used by ThemeProvider to list available custom themes.
     */
    fun getAllCustomThemeIds(): List<String> {
        return _customThemes.value.map { it.id }
    }

    /**
     * Export a theme to JSON file.
     *
     * @param theme Theme to export
     * @param file File to write to
     * @return true if successful
     */
    fun exportTheme(theme: CustomTheme, file: File): Boolean {
        return try {
            val json = theme.toJson()
            file.writeText(json.toString(2))
            true
        } catch (e: Exception) {
            Log.e(TAG, "Failed to export theme '${theme.name}' to ${file.name}", e)
            false
        }
    }

    /**
     * Export a theme to JSON string.
     *
     * @param theme Theme to export
     * @return JSON string
     */
    fun exportThemeToString(theme: CustomTheme): String {
        return theme.toJson().toString(2)
    }

    /**
     * Import a theme from JSON file.
     *
     * @param file File to read from
     * @return CustomTheme if successful, null otherwise
     */
    fun importTheme(file: File): CustomTheme? {
        return try {
            val json = JSONObject(file.readText())
            val theme = CustomTheme.fromJson(json)

            // Save imported theme
            if (saveCustomTheme(theme)) {
                theme
            } else {
                null
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to import theme from file ${file.name}", e)
            null
        }
    }

    /**
     * Import a theme from JSON string.
     *
     * @param jsonString JSON string to parse
     * @return CustomTheme if successful, null otherwise
     */
    fun importThemeFromString(jsonString: String): CustomTheme? {
        return try {
            val json = JSONObject(jsonString)
            val theme = CustomTheme.fromJson(json)

            // Save imported theme
            if (saveCustomTheme(theme)) {
                theme
            } else {
                null
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to import theme from JSON string", e)
            null
        }
    }

    /**
     * Get all themes (predefined + custom).
     *
     * @return Map of category to themes
     */
    fun getAllThemes(): Map<ThemeCategory, List<ThemeInfo>> {
        val predefined = getAllPredefinedThemes().toMutableMap()

        // Add custom themes
        val customThemeInfos = _customThemes.value.map { it.toThemeInfo() }
        if (customThemeInfos.isNotEmpty()) {
            predefined[ThemeCategory.CUSTOM] = customThemeInfos
        }

        return predefined
    }

    /**
     * Get a flat list of all themes (predefined + custom).
     */
    fun getAllThemesList(): List<ThemeInfo> {
        return getAllThemes().values.flatten()
    }

    /**
     * Get a theme by ID (searches both predefined and custom).
     *
     * @param themeId ID of theme to retrieve
     * @return ThemeInfo if found, null otherwise
     */
    fun getThemeByIdAny(themeId: String): ThemeInfo? {
        // Check predefined first
        getThemeById(themeId)?.let { return it }

        // Check custom
        return getCustomTheme(themeId)?.toThemeInfo()
    }

    /**
     * Load custom themes from SharedPreferences.
     */
    private fun loadCustomThemes(): List<CustomTheme> {
        unparsedThemes.clear()
        unreadableStoredJson = null
        wrongTypedStoredValue = false
        loadedThemesJson = null
        // inspect the raw map first when it is available: this also covers stores whose typed
        // getter does not throw, while the fallback keeps the usual SharedPreferences mocks.
        val rawValue = runCatching { prefs.all[KEY_THEMES] }.getOrNull()
        if (rawValue != null && rawValue !is String) {
            wrongTypedStoredValue = true
            Log.e(TAG, "The stored custom themes have a non-string type; writes are disabled")
            return emptyList()
        }
        val themesJson = try {
            prefs.getString(KEY_THEMES, null) ?: return emptyList()
        } catch (e: Exception) {
            // The value is not a string at all (another kind of value under the key). Nothing
            // can be read, and nothing must be written over it without a copy.
            wrongTypedStoredValue = true
            Log.e(TAG, "The stored custom themes are not readable as text", e)
            return emptyList()
        }
        loadedThemesJson = themesJson

        val jsonArray = try {
            JSONArray(themesJson)
        } catch (e: Exception) {
            // None of the list could be read: keep the text, so the next save can put it aside
            // instead of replacing the user's themes with nothing.
            unreadableStoredJson = themesJson
            Log.e(TAG, "Failed to load custom themes from preferences", e)
            return emptyList()
        }

        return (0 until jsonArray.length()).mapNotNull { index ->
            try {
                CustomTheme.fromJson(jsonArray.getJSONObject(index))
            } catch (e: Exception) {
                // One corrupt entry must not discard the rest of the stored themes — and it must
                // not vanish on the next save either (round 18): its raw text is kept and written
                // back, so a theme this version cannot parse is still there for the next one.
                jsonArray.optString(index, null)?.let { unparsedThemes += it }
                Log.e(TAG, "Keeping unparseable stored theme at index $index as it is", e)
                null
            }
        }
    }

    /**
     * Save custom themes to SharedPreferences.
     */
    private fun saveCustomThemesToPrefs(themes: List<CustomTheme>): Boolean {
        return try {
            // Re-read at write time, not only at construction: another writer or an imported
            // preference may have changed the value since this manager was created. Never merge
            // against stale in-memory themes or overwrite a list nobody asked us to replace.
            val expectedStoredJson = loadedThemesJson
            loadCustomThemes()
            if (wrongTypedStoredValue || loadedThemesJson != expectedStoredJson) {
                // Keep the baseline from before this attempt. Otherwise a second save would see
                // the externally changed text as the expected value and overwrite it with stale
                // in-memory themes.
                loadedThemesJson = expectedStoredJson
                Log.e(TAG, "Refusing to replace a changed or non-string custom-theme preference")
                return false
            }
            val jsonArray = JSONArray()
            themes.forEach { theme ->
                jsonArray.put(theme.toJson())
            }
            // Entries that could not be parsed this time go back exactly as they were stored.
            unparsedThemes.forEach { raw ->
                runCatching { jsonArray.put(JSONObject(raw)) }.onFailure { jsonArray.put(raw) }
            }

            // Round 18: `apply()` reported nothing, so a write the store did not take showed the
            // theme as saved and it was gone after a restart. The copy of a list that could not
            // be read goes in the SAME editor, so the two can never disagree on disk.
            val editor = prefs.edit()
            unreadableStoredJson?.let { editor.putString(KEY_THEMES_UNREADABLE, it) }
            editor.putString(KEY_THEMES, jsonArray.toString())
            if (!editor.commit()) {
                Log.e(TAG, "The store did not take ${themes.size} custom themes; nothing was saved")
                return false
            }
            loadedThemesJson = jsonArray.toString()
            true
        } catch (e: Exception) {
            Log.e(TAG, "Failed to persist ${themes.size} custom themes to preferences", e)
            false
        }
    }
}

/**
 * Custom theme data class with JSON serialization.
 */
data class CustomTheme(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val colors: KeyboardColorScheme,
    val createdAt: Long = System.currentTimeMillis(),
    val modifiedAt: Long = System.currentTimeMillis()
) {
    /**
     * Convert to ThemeInfo for use in theme selector.
     */
    fun toThemeInfo(): ThemeInfo = ThemeInfo(
        id = id,
        name = name,
        category = ThemeCategory.CUSTOM,
        colorScheme = colors,
        createdAt = createdAt,
        isDeletable = true,
        isExportable = true
    )

    /**
     * Convert to JSON for export/storage.
     */
    fun toJson(): JSONObject {
        return JSONObject().apply {
            put("id", id)
            put("name", name)
            put("createdAt", createdAt)
            put("modifiedAt", modifiedAt)
            put("colors", colors.toJson())
        }
    }

    companion object {
        /**
         * Create CustomTheme from JSON.
         */
        fun fromJson(json: JSONObject): CustomTheme {
            return CustomTheme(
                id = json.getString("id"),
                name = json.getString("name"),
                createdAt = json.getLong("createdAt"),
                modifiedAt = json.getLong("modifiedAt"),
                colors = KeyboardColorSchemeHelper.fromJson(json.getJSONObject("colors"))
            )
        }

        private const val DAY_MS = 24L * 60 * 60 * 1000

        /**
         * Localized "Custom theme created <age>" description for a custom theme card.
         * Each age bucket is a whole sentence (plurals for counts) so translators never
         * assemble fragments. A creation time in the future (clock change) reads as "today".
         */
        fun createdDescription(res: Resources, createdAt: Long, now: Long): String {
            val days = ((now - createdAt) / DAY_MS).coerceAtLeast(0L)
            return when {
                days == 0L -> res.getString(R.string.theme_custom_created_today)
                days == 1L -> res.getString(R.string.theme_custom_created_yesterday)
                days < 7 -> days.toInt().let {
                    res.getQuantityString(R.plurals.theme_custom_created_days_ago, it, it)
                }
                days < 30 -> (days / 7).toInt().let {
                    res.getQuantityString(R.plurals.theme_custom_created_weeks_ago, it, it)
                }
                else -> (days / 30).toInt().let {
                    res.getQuantityString(R.plurals.theme_custom_created_months_ago, it, it)
                }
            }
        }
    }
}

/**
 * Extension to convert KeyboardColorScheme to JSON.
 */
fun KeyboardColorScheme.toJson(): JSONObject {
    return JSONObject().apply {
        put("keyDefault", keyDefault.toArgb())
        put("keyActivated", keyActivated.toArgb())
        put("keyLocked", keyLocked.toArgb())
        put("keyModifier", keyModifier.toArgb())
        put("keySpecial", keySpecial.toArgb())

        put("keyLabel", keyLabel.toArgb())
        put("keySubLabel", keySubLabel.toArgb())
        put("keySecondaryLabel", keySecondaryLabel.toArgb())

        put("keyBorder", keyBorder.toArgb())
        put("keyBorderActivated", keyBorderActivated.toArgb())

        put("swipeTrail", swipeTrail.toArgb())
        put("ripple", ripple.toArgb())

        put("suggestionText", suggestionText.toArgb())
        put("suggestionBackground", suggestionBackground.toArgb())
        put("suggestionHighConfidence", suggestionHighConfidence.toArgb())

        put("keyboardBackground", keyboardBackground.toArgb())
        put("keyboardSurface", keyboardSurface.toArgb())
    }
}

/**
 * Helper object for KeyboardColorScheme JSON operations.
 */
object KeyboardColorSchemeHelper {
    /**
     * Create KeyboardColorScheme from JSON.
     */
    fun fromJson(json: JSONObject): KeyboardColorScheme {
        return KeyboardColorScheme(
            keyDefault = Color(json.getInt("keyDefault")),
            keyActivated = Color(json.getInt("keyActivated")),
            keyLocked = Color(json.getInt("keyLocked")),
            keyModifier = Color(json.getInt("keyModifier")),
            keySpecial = Color(json.getInt("keySpecial")),

            keyLabel = Color(json.getInt("keyLabel")),
            keySubLabel = Color(json.getInt("keySubLabel")),
            keySecondaryLabel = Color(json.getInt("keySecondaryLabel")),

            keyBorder = Color(json.getInt("keyBorder")),
            keyBorderActivated = Color(json.getInt("keyBorderActivated")),

            swipeTrail = Color(json.getInt("swipeTrail")),
            ripple = Color(json.getInt("ripple")),

            suggestionText = Color(json.getInt("suggestionText")),
            suggestionBackground = Color(json.getInt("suggestionBackground")),
            suggestionHighConfidence = Color(json.getInt("suggestionHighConfidence")),

            keyboardBackground = Color(json.getInt("keyboardBackground")),
            keyboardSurface = Color(json.getInt("keyboardSurface"))
        )
    }
}
