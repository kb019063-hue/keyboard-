package tribixbite.cleverkeys.customization

import android.util.Log
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import io.mockk.every
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import tribixbite.cleverkeys.CustomDictionarySource
import tribixbite.cleverkeys.DisabledDictionarySource
import tribixbite.cleverkeys.LanguagePreferenceKeys
import tribixbite.cleverkeys.MockSharedPreferences
import tribixbite.cleverkeys.SwipePriority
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
 * The keyboard's own add-word path (`DictionaryManager`) has its cases in
 * `DictionaryManagerTest`, which knows how to build that class.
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
    fun openingTheListShowsNothingAndLeavesItAlone() {
        runBlocking {
            val source = source()

            assertThat(source.getAllWords()).isEmpty()
            assertThat(source.searchWords("a")).isEmpty()
            assertThat(source.legacyFrequencyWords()).isEmpty()
            assertThat(prefs.getString(key, null)).isEqualTo(damaged)
            assertThat(prefs.getString(aside, null)).isNull()
        }
    }

    // ------------------------------------------------------ the Dictionary Manager

    @Test
    fun addingAWordToADamagedListKeepsTheDamagedList() {
        runBlocking {
            source().addWord("gamma", 255)

            assertThat(prefs.getString(aside, null)).isEqualTo(damaged)
            assertThat(storedWords()).containsExactly("gamma", 255)
        }
    }

    @Test
    fun editingAWordInADamagedListKeepsTheDamagedList() {
        runBlocking {
            source().updateWord("alpha", "delta", 200)

            assertThat(prefs.getString(aside, null)).isEqualTo(damaged)
            assertThat(storedWords()).containsExactly("delta", 200)
        }
    }

    @Test
    fun deletingAWordFromADamagedListKeepsTheDamagedList() {
        runBlocking {
            source().deleteWord("alpha")

            assertThat(prefs.getString(aside, null)).isEqualTo(damaged)
        }
    }

    @Test
    fun raisingTheOldFrequenciesInADamagedListChangesNothing() {
        runBlocking {
            assertThat(source().raiseLegacyFrequencies(listOf("alpha"))).isEqualTo(0)

            assertWithMessage("nothing was written: the list cannot be read, so there is nothing to raise")
                .that(prefs.getString(key, null)).isEqualTo(damaged)
            assertThat(prefs.getString(aside, null)).isNull()
        }
    }

    @Test
    fun whenTheDamagedListCannotBeCopiedNothingIsChanged() {
        prefs.failCommits = 1   // the commit that writes the copy

        val failure = runCatching { runBlocking { source().addWord("gamma", 255) } }.exceptionOrNull()

        assertWithMessage("the change fails rather than write over the damaged list: $failure")
            .that(failure).isInstanceOf(IOException::class.java)
        assertWithMessage("the damaged list itself is not replaced")
            .that(prefs.getString(key, null)).isEqualTo(damaged)
        // The copy can still be READ back here: SharedPreferences (and this mock) put a value in
        // memory first and only then report that the disk write failed. What this test is about
        // is that nothing was written OVER the damaged list.
    }

    @Test
    fun aDamagedListThatCannotBeCopiedIsNotReplacedByAnEditEither() {
        prefs.failCommits = 1   // the commit that writes the copy

        val failure = runCatching { runBlocking { source().deleteWord("alpha") } }.exceptionOrNull()

        assertWithMessage("the change fails rather than write over the damaged list: $failure")
            .that(failure).isInstanceOf(IOException::class.java)
        assertThat(prefs.getString(key, null)).isEqualTo(damaged)
    }

    @Test
    fun aWordAddedWithAPriorityKeepsADamagedListToo() {
        runBlocking {
            val source = source()
            source.addWord("gamma", 255, SwipePriority.HIGHEST)

            assertThat(prefs.getString(aside, null)).isEqualTo(damaged)
            assertThat(storedWords()).containsExactly("gamma", 255)
            assertThat(prefs.getString(LanguagePreferenceKeys.swipePriorityKey("en"), null)).contains("gamma")
        }
    }

    @Test
    fun aReadableListIsChangedAsBeforeWithNoCopy() {
        runBlocking {
            val store = MockSharedPreferences().apply { putString(key, """{"alpha":255}""") }
            val words = CustomDictionarySource(store, "en")

            words.addWord("gamma", 200)
            words.updateWord("gamma", "GAMMA", 100)
            words.deleteWord("alpha")

            assertThat(LanguagePreferenceKeys.readCustomWords(store, key).words).containsExactly("GAMMA", 100)
            assertThat(store.getString(aside, null)).isNull()
        }
    }

    @Test
    fun theLegacyGlobalListIsProtectedTheSameWay() {
        runBlocking {
            val store = MockSharedPreferences().apply { putString("custom_words", damaged) }

            CustomDictionarySource(store, null).addWord("gamma", 255)

            assertThat(store.getString("custom_words_unreadable", null)).isEqualTo(damaged)
            assertThat(LanguagePreferenceKeys.readCustomWords(store, "custom_words").words).containsExactly("gamma", 255)
        }
    }

    @Test
    fun aChangeTheStoreDidNotTakeIsReportedToTheScreenInsteadOfPassing() {
        // Until round 17 the Custom tab wrote with `apply()`: a full disk changed nothing on
        // disk and the screen said nothing, so the word was gone after a restart. The screen's
        // "…failed" dialog can only appear if it is told.
        val store = MockSharedPreferences().apply { putString(key, """{"alpha":255}""") }
        val words = CustomDictionarySource(store, "en")
        store.failCommits = 1   // the commit that writes the words

        val addFailure = runCatching { runBlocking { words.addWord("gamma", 255) } }.exceptionOrNull()

        assertWithMessage("an add that was not saved throws: $addFailure")
            .that(addFailure).isInstanceOf(IOException::class.java)
        assertWithMessage("a list that can be read gets no copy beside it")
            .that(store.getString(aside, null)).isNull()
    }

    @Test
    fun aSwipeLevelTheStoreDidNotTakeIsReportedToo() {
        val store = MockSharedPreferences().apply { putString(key, """{"alpha":255}""") }
        val words = CustomDictionarySource(store, "en")
        // The words are written first and their commit succeeds; the level's is the second.
        store.failCommitNumbers = setOf(store.commitsSoFar + 2)

        val failure = runCatching {
            runBlocking { words.addWord("gamma", 255, SwipePriority.HIGHEST) }
        }.exceptionOrNull()

        assertWithMessage("a level that was not saved throws: $failure")
            .that(failure).isInstanceOf(IOException::class.java)
        assertWithMessage("the word itself was written before the level")
            .that(LanguagePreferenceKeys.readCustomWords(store, key).words).containsExactly("alpha", 255, "gamma", 255)
    }

    @Test
    fun aWrongTypedCustomListIsPreservedAndWritesFailClosed() {
        val store = MockSharedPreferences()
        // Even a getter that returns its default must not hide the raw wrong-typed value.
        store.putRaw(key, 42)
        val words = CustomDictionarySource(store, "en")

        val failure = runCatching { runBlocking { words.addWord("gamma", 255) } }.exceptionOrNull()

        assertWithMessage("an un preservable value must not be replaced: $failure")
            .that(failure).isInstanceOf(IOException::class.java)
        assertWithMessage("the raw wrong-typed value is still there")
            .that(store.getAll()[key]).isEqualTo(42)
        assertWithMessage("no string copy was invented for it")
            .that(store.getAll()[aside]).isNull()
    }

    @Test
    fun aDisabledWordListStoredAsAnotherKindOfValueIsTakenForNone() {
        val store = MockSharedPreferences()
        store.strictTypes = true
        // Another kind of value under the key (an older version's, a restore of one).
        store.putRaw(LanguagePreferenceKeys.disabledWordsKey("en"), "alpha")
        val disabled = DisabledDictionarySource(store, "en")

        assertWithMessage("reading the Disabled tab must not throw ClassCastException")
            .that(disabled.getDisabledWords()).isEmpty()
    }

    @Test
    fun aWrongTypedDisabledListCannotBeOverwrittenByAToggle() {
        val store = MockSharedPreferences()
        val key = LanguagePreferenceKeys.disabledWordsKey("en")
        store.putRaw(key, "alpha")
        val disabled = DisabledDictionarySource(store, "en")

        val failure = runCatching { disabled.setWordEnabled("beta", false) }.exceptionOrNull()

        assertThat(failure).isInstanceOf(IOException::class.java)
        assertThat(store.getAll()[key]).isEqualTo("alpha")
    }

    @Test
    fun switchingAWordOffThatCouldNotBeSavedIsReported() {
        val store = MockSharedPreferences()
        val disabled = DisabledDictionarySource(store, "en")
        disabled.setWordEnabled("alpha", false)
        assertThat(disabled.getDisabledWords()).containsExactly("alpha")

        store.failCommits = 1
        val failure = runCatching { disabled.setWordEnabled("beta", false) }.exceptionOrNull()

        assertWithMessage("the switch must not show a state a restart takes back: $failure")
            .that(failure).isInstanceOf(IOException::class.java)
    }

    @Test
    fun theWordsAreWhatWasSavedWhenWrittenThroughTheStore() {
        runBlocking {
            val words = source()
            words.addWord("gamma", UserWordFrequency.DEFAULT)
            words.addWord("delta", 100)
            words.deleteWord("gamma")

            assertThat(storedWords()).containsExactly("delta", 100)
            assertThat(words.getAllWords()).hasSize(1)
            assertThat(prefs.getString(aside, null)).isEqualTo(damaged)
        }
    }

    @Test
    fun deletingTheLastRaisedWordRemovesItsPriorityKeyAndLanguage() {
        val store = MockSharedPreferences()
        val words = CustomDictionarySource(store, "en")

        runBlocking {
            words.addWord("alpha", 255, SwipePriority.HIGHEST)
            words.deleteWord("alpha")
        }

        val priorityKey = LanguagePreferenceKeys.swipePriorityKey("en")
        assertThat(store.contains(priorityKey)).isFalse()
        assertThat(LanguagePreferenceKeys.getLanguagesWithSwipePriorities(store)).isEmpty()
    }
}
