package tribixbite.cleverkeys

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class LanguagePreferenceKeysReverseLookupTest {

    @Test
    fun customWordsKey_andReverse_roundTrip() {
        val key = LanguagePreferenceKeys.customWordsKey("en")
        assertThat(key).isEqualTo("custom_words_en")
        assertThat(LanguagePreferenceKeys.languageFromCustomWordsKey(key)).isEqualTo("en")
    }

    @Test
    fun reverseLookup_unrelatedKey_returnsNull() {
        assertThat(LanguagePreferenceKeys.languageFromCustomWordsKey("custom_words")).isNull()  // prefix-only
        assertThat(LanguagePreferenceKeys.languageFromCustomWordsKey("layouts")).isNull()
        assertThat(LanguagePreferenceKeys.languageFromCustomWordsKey("custom_word_en")).isNull()
    }

    @Test
    fun theCopyKeptBesideAnUnreadableListIsNotALanguage() {
        // Round 17: `custom_words_en_unreadable` read back as the language "en_unreadable", and
        // backups then carried it as a word list of its own.
        val aside = LanguagePreferenceKeys.customWordsKey("en") + LanguagePreferenceKeys.UNREADABLE_SUFFIX
        assertThat(aside).isEqualTo("custom_words_en_unreadable")
        assertThat(LanguagePreferenceKeys.languageFromCustomWordsKey(aside)).isNull()
        assertThat(LanguagePreferenceKeys.languageFromCustomWordsKey("custom_words_unreadable")).isNull()
    }

    @Test
    fun theLanguagesWithCustomWordsLeaveTheAsideCopiesOut() {
        val prefs = MockSharedPreferences()
        prefs.putString("custom_words_en", """{"alpha":255}""")
        prefs.putString("custom_words_en_unreadable", """{"beta":255""")
        prefs.putString("custom_words_fr_unreadable", "whatever was there")

        assertThat(LanguagePreferenceKeys.getLanguagesWithCustomWords(prefs)).containsExactly("en")
    }

    @Test
    fun disabledWordsKey_andReverse_roundTrip() {
        val key = LanguagePreferenceKeys.disabledWordsKey("fr")
        assertThat(LanguagePreferenceKeys.languageFromDisabledWordsKey(key)).isEqualTo("fr")
    }

    @Test
    fun reverseLookup_emptyLanguageSuffix_returnsNull() {
        assertThat(LanguagePreferenceKeys.languageFromCustomWordsKey("custom_words_")).isNull()
        assertThat(LanguagePreferenceKeys.languageFromDisabledWordsKey("disabled_words_")).isNull()
    }

    @Test
    fun reverseLookup_caseFolding_consistentWithCustomWordsKey() {
        // customWordsKey lowercases its input, so "EN" produces "custom_words_en".
        // The reverse must round-trip through that lowercased form, NOT the raw input.
        val key = LanguagePreferenceKeys.customWordsKey("EN")
        assertThat(key).isEqualTo("custom_words_en")
        assertThat(LanguagePreferenceKeys.languageFromCustomWordsKey(key)).isEqualTo("en")
    }

    @Test
    fun removingAKeyDeletesItFromTheMockStore() {
        val prefs = MockSharedPreferences()
        prefs.putString("key", "value")

        assertThat(prefs.edit().remove("key").commit()).isTrue()

        assertThat(prefs.contains("key")).isFalse()
        assertThat(prefs.getAll()).doesNotContainKey("key")
        assertThat(prefs.getString("key", "fallback")).isEqualTo("fallback")
    }

    @Test
    fun clearIsStagedAndPendingPutsSurviveIt() {
        val prefs = MockSharedPreferences()
        prefs.putString("old", "value")
        val editor = prefs.edit()

        editor.clear()
        editor.putString("new", "value")

        assertThat(prefs.getString("old", null)).isEqualTo("value")
        assertThat(prefs.getString("new", null)).isNull()
        assertThat(editor.commit()).isTrue()
        assertThat(prefs.getAll()).containsExactly("new", "value")
    }
}
