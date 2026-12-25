package tribixbite.cleverkeys.customization

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.google.gson.Gson
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import tribixbite.cleverkeys.CustomDictionarySource
import tribixbite.cleverkeys.DictionaryManager
import tribixbite.cleverkeys.LanguagePreferenceKeys
import tribixbite.cleverkeys.MockSharedPreferences
import tribixbite.cleverkeys.UserWordFrequency

/**
 * A custom word list that cannot be read must not be written over as if it were empty.
 *
 * Found in the hunt of round 17. The list is kept as one JSON value, `custom_words_<lang>`. The
 * Dictionary Manager took a value it could not read for an empty list, so adding, editing or
 * deleting one word from a damaged list replaced the whole of it, with no copy kept. The same
 * held for the keyboard's own add-word path, the dictionary import and the legacy migration.
 * Now the unreadable value is kept in `custom_words_<lang>_unreadable` first, and in the
 * Dictionary Manager nothing is changed when that copy cannot be written.
 *
 * In this package, beside the short swipe tests, so that `runMockTests -PtestClass=` finds it.
 */
class CustomWordListDamagedTest {

    private val damaged = """{"alpha":255,"beta":"""
    private val key = LanguagePreferenceKeys.customWordsKey("en")
    private val aside = key + LanguagePreferenceKeys.UNREADABLE_SUFFIX
    private lateinit var prefs: MockSharedPreferences

    @Before
    fun setup() {
        mockkStatic(Log::class)
        every { Log.d(any(), any<String>()) } returns 0
        every { Log.i(any(), any<String>()) } returns 0
        every { Log.w(any(), any<String>()) } returns 0
        every { Log.w(any(), any<String>(), any()) } returns 0
        every { Log.e(any(), any<String>()) } returns 0
        every { Log.e(any(), any<String>(), any()) } returns 0
        prefs = MockSharedPreferences()
        prefs.putString(key, damaged)
        mockkStatic(tribixbite.cleverkeys.DirectBootAwarePreferences::get_shared_preferences)
        every { tribixbite.cleverkeys.DirectBootAwarePreferences.get_shared_preferences(any()) } answers { prefs }
    }

    @After
    fun teardown() {
        unmockkAll()
    }

    private fun source() = CustomDictionarySource(prefs, "en")

    private fun storedWords(): Map<String, Int> =
        LanguagePreferenceKeys.readCustomWords(prefs, key).words

    // ------------------------------------------------------------------ reading

    @Test
    fun aListThatCannotBeReadIsKnownApartFromAListThatWasNeverWritten() {
        val never = LanguagePreferenceKeys.readCustomWords(MockSharedPreferences(), key)
        assertThat(never.damaged).isFalse()
        assertThat(never.json).isNull()
        assertThat(never.words).isEmpty()

        val read = LanguagePreferenceKeys.readCustomWords(prefs, key)
        assertThat(read.damaged).isTrue()
        assertThat(read.json).isEqualTo(damaged)
        assertThat(read.words).isEmpty()
        assertThat(LanguagePreferenceKeys.damagedCustomWordsKey(key, read)).isEqualTo(aside)
    }

    @Test
    fun valuesThatAreNotAWordListCountAsDamaged() {
        for (value in listOf("", "not json at all", "[\"alpha\"]", "\"alpha\"", "null")) {
            val store = MockSharedPreferences().apply { putString(key, value) }
            assertWithMessage("stored value: '$value'")
                .that(LanguagePreferenceKeys.readCustomWords(store, key).damaged).isTrue()
        }
        val good = MockSharedPreferences().apply { putString(key, """{"alpha":255}""") }
        assertThat(LanguagePreferenceKeys.readCustomWords(good, key).damaged).isFalse()
    }

    @Test
    fun openingTheListShowsNothingAndLeavesItAlone() = runBlocking {
        assertThat(source().getAllWords()).isEmpty()
        assertThat(source().searchWords("a")).isEmpty()
        assertThat(source().legacyFrequencyWords()).isEmpty()
        assertThat(prefs.getString(key, null)).isEqualTo(damaged)
        assertThat(prefs.getString(aside, null)).isNull()
    }

    // ------------------------------------------------------ the Dictionary Manager

    @Test
    fun addingAWordToADamagedListKeepsTheDamagedList() = runBlocking {
        source().addWord("gamma", 255)

        assertThat(prefs.getString(aside, null)).isEqualTo(damaged)
        assertThat(storedWords()).containsExactly("gamma", 255)
    }

    @Test
    fun editingAWordInADamagedListKeepsTheDamagedList() = runBlocking {
        source().updateWord("alpha", "delta", 200)

        assertThat(prefs.getString(aside, null)).isEqualTo(damaged)
        assertThat(storedWords()).containsExactly("delta", 200)
    }

    @Test
    fun deletingAWordFromADamagedListKeepsTheDamagedList() = runBlocking {
        source().deleteWord("alpha")

        assertThat(prefs.getString(aside, null)).isEqualTo(damaged)
    }

    @Test
    fun raisingTheOldFrequenciesInADamagedListKeepsTheDamagedList() = runBlocking {
        assertThat(source().raiseLegacyFrequencies(listOf("alpha"))).isEqualTo(0)

        assertThat(prefs.getString(aside, null)).isEqualTo(damaged)
    }

    @Test
    fun whenTheDamagedListCannotBeCopiedNothingIsChanged() {
        prefs.failCommits = 1   // the commit that writes the copy

        val failure = runCatching { runBlocking { source().addWord("gamma", 255) } }.exceptionOrNull()

        assertWithMessage("the change fails rather than write over the damaged list: $failure")
            .that(failure).isInstanceOf(IOException::class.java)
        assertThat(prefs.getString(key, null)).isEqualTo(damaged)
    }

    @Test
    fun aReadableListIsChangedAsBeforeWithNoCopy() = runBlocking {
        val store = MockSharedPreferences().apply { putString(key, """{"alpha":255}""") }
        val words = CustomDictionarySource(store, "en")

        words.addWord("gamma", 200)
        words.updateWord("gamma", "GAMMA", 100)
        words.deleteWord("alpha")

        assertThat(LanguagePreferenceKeys.readCustomWords(store, key).words).containsExactly("GAMMA", 100)
        assertThat(store.getString(aside, null)).isNull()
    }

    @Test
    fun theLegacyGlobalListIsProtectedTheSameWay() = runBlocking {
        val store = MockSharedPreferences().apply { putString("custom_words", damaged) }

        CustomDictionarySource(store, null).addWord("gamma", 255)

        assertThat(store.getString("custom_words_unreadable", null)).isEqualTo(damaged)
        assertThat(LanguagePreferenceKeys.readCustomWords(store, "custom_words").words).containsExactly("gamma", 255)
    }

    // ---------------------------------------------------- the keyboard's own path

    @Test
    fun theKeyboardsAddWordKeepsADamagedList() {
        val manager = keyboardManager()

        assertThat(manager.addUserWord("gamma")).isTrue()

        assertThat(prefs.getString(aside, null)).isEqualTo(damaged)
        assertThat(storedWords()).containsExactly("gamma", UserWordFrequency.DEFAULT)
        assertThat(manager.isUserWord("gamma")).isTrue()
    }

    @Test
    fun theKeyboardsRemoveWordKeepsADamagedList() {
        val manager = keyboardManager()

        manager.removeUserWord("alpha")

        assertThat(prefs.getString(aside, null)).isEqualTo(damaged)
        assertThat(storedWords()).isEmpty()
    }

    @Test
    fun clearingTheDictionaryIsAllowedToReplaceADamagedList() {
        val manager = keyboardManager()

        manager.clearUserDictionary()

        assertThat(prefs.getString(key, null)).isEqualTo("{}")
    }

    /**
     * The production [DictionaryManager] over this test's store: built without its constructor
     * (the constructor needs an Android Context and a Handler) and given the fields it reads,
     * as `DictionaryManagerTest` does.
     */
    private fun keyboardManager(): DictionaryManager {
        val manager = org.objenesis.ObjenesisStd().newInstance(DictionaryManager::class.java)
        fun field(name: String, value: Any) = DictionaryManager::class.java.getDeclaredField(name)
            .apply { isAccessible = true }.set(manager, value)
        field("prefs", prefs)
        field("gson", Gson())
        field("userWords", mutableSetOf<String>())
        field("currentLanguage", "en")
        val fold = DictionaryManager::class.java.getDeclaredField("foldedUserWordsCache")
        fold.isAccessible = true
        fold.set(manager, null)
        DictionaryManager::class.java.getDeclaredMethod("loadUserWords").apply { isAccessible = true }.invoke(manager)
        return manager
    }
}
