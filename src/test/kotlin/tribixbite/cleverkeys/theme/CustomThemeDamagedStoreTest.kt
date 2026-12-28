package tribixbite.cleverkeys.theme

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import com.google.common.truth.Truth.assertWithMessage
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Before
import org.junit.Test
import tribixbite.cleverkeys.MockSharedPreferences

/**
 * Custom themes must survive a store that cannot be read, and a store that refuses a write
 * (round 18, the same two defects round 17 found in the personal dictionary).
 *
 *  - `saveCustomThemesToPrefs` wrote with `apply()` and returned true whatever the store did. A
 *    full disk then showed the new theme as saved, and it was gone after a restart.
 *  - One theme this version cannot parse was dropped on load and therefore erased by the next
 *    save — and when the WHOLE list could not be parsed, the next save replaced every theme the
 *    user had made.
 *
 * The real [CustomThemeManager] runs against [MockSharedPreferences], which applies a commit's
 * values in memory before reporting whether the disk write worked — as Android does.
 */
class CustomThemeDamagedStoreTest {

    private lateinit var prefs: MockSharedPreferences
    private lateinit var context: Context

    @Before
    fun setUp() {
        mockkStatic(Log::class)
        every { Log.d(any(), any<String>()) } returns 0
        every { Log.w(any(), any<String>()) } returns 0
        every { Log.e(any(), any<String>()) } returns 0
        every { Log.e(any(), any<String>(), any()) } returns 0

        prefs = MockSharedPreferences()
        context = mockk(relaxed = true)
        every { context.getSharedPreferences(any(), any()) } returns prefs
        // Android 7 and later read the device-protected store; this mock is its own.
        every { context.createDeviceProtectedStorageContext() } returns context
    }

    @After
    fun tearDown() = unmockkStatic(Log::class)

    private fun manager() = CustomThemeManager(context)

    private fun theme(id: String) = CustomTheme(
        id = id,
        name = "t-$id",
        colors = darkKeyboardColorScheme(),
    )

    private fun storedIds(): List<String> {
        val stored = prefs.getString("themes", null) ?: return emptyList()
        val array = JSONArray(stored)
        return (0 until array.length()).map { array.getJSONObject(it).getString("id") }
    }

    @Test
    fun aThemeTheStoreDoesNotTakeIsNotReportedAsSaved() {
        val manager = manager()
        prefs.failCommits = 1

        val saved = manager.saveCustomTheme(theme("dark-one"))

        assertWithMessage("the store refused the write, so the theme is not saved")
            .that(saved).isFalse()
        assertWithMessage("and the list the screens read does not pretend otherwise")
            .that(manager.customThemes.value).isEmpty()
    }

    @Test
    fun aWrongTypedStoreIsNotOverwrittenByASave() {
        prefs.strictTypes = true
        prefs.putRaw("themes", 42)
        val manager = manager()

        val saved = manager.saveCustomTheme(theme("dark-one"))

        assertWithMessage("a raw non-string value cannot be copied with putString")
            .that(saved).isFalse()
        assertWithMessage("the original value remains untouched")
            .that(prefs.getAll()["themes"]).isEqualTo(42)
    }

    @Test
    fun aStoreDamagedAfterLoadingIsStillNotOverwritten() {
        val manager = manager()
        prefs.putRaw("themes", 42)

        val saved = manager.saveCustomTheme(theme("dark-one"))

        assertWithMessage("a later wrong-typed value must fail closed").that(saved).isFalse()
        assertWithMessage("the later raw value must remain untouched")
            .that(prefs.getAll()["themes"]).isEqualTo(42)
    }

    @Test
    fun aValidListChangedAfterLoadingIsNotOverwrittenByAStaleSave() {
        val manager = manager()
        prefs.putRaw("themes", JSONArray().put(theme("external").toJson()).toString())

        val saved = manager.saveCustomTheme(theme("stale-save"))

        assertWithMessage("the fresh value differs from the list this save was based on")
            .that(saved).isFalse()
        assertWithMessage("the externally changed list remains intact")
            .that(storedIds()).containsExactly("external")
        assertWithMessage("a retry must not mistake the external value for its own baseline")
            .that(manager.saveCustomTheme(theme("stale-save-retry"))).isFalse()
        assertWithMessage("the retry also leaves the external list intact")
            .that(storedIds()).containsExactly("external")
    }

    @Test
    fun aStoredListThatCannotBeReadIsKeptBesideTheKeyBeforeTheFirstSave() {
        prefs.putRaw("themes", "this is not a JSON array")
        val manager = manager()
        assertWithMessage("nothing could be read from it").that(manager.customThemes.value).isEmpty()

        assertWithMessage("the save itself goes through")
            .that(manager.saveCustomTheme(theme("dark-one"))).isTrue()

        assertWithMessage("the text that could not be read is kept beside the key")
            .that(prefs.getString(CustomThemeManager.KEY_THEMES_UNREADABLE, null))
            .isEqualTo("this is not a JSON array")
        assertThatIds(listOf("dark-one"))
    }

    @Test
    fun aDamagedEntryIsWrittenBackInsteadOfBeingDroppedByTheNextSave() {
        // One theme this version can parse, and one object it cannot (no colours).
        val good = theme("dark-one").toJson()
        val half = JSONObject().put("name", "half a theme")
        prefs.putRaw("themes", JSONArray().apply { put(good); put(half) }.toString())
        val manager = manager()
        assertWithMessage("the readable theme is loaded")
            .that(manager.customThemes.value.map { it.id }).containsExactly("dark-one")

        assertSaved(manager.saveCustomTheme(theme("dark-two")))

        val stored = prefs.getString("themes", null).orEmpty()
        assertWithMessage("both readable themes are stored: $stored")
            .that(stored).contains("dark-one")
        assertWithMessage("and the entry that cannot be parsed is still there: $stored")
            .that(stored).contains("half a theme")
    }

    @Test
    fun aSaveTheStoreDoesNotTakeIsNotReportedAsSaved() {
        // The copy of the unreadable list and the new list go into ONE editor, so a store that
        // takes neither leaves the old text under the key: a later start reads it again and tries
        // again. What can be asserted here is the answer the user gets — a failed commit still
        // shows its values in memory (docs/TEST-PITFALLS.md, pitfall 14), so reading the key back
        // would only prove that.
        prefs.putRaw("themes", "this is not a JSON array")
        val manager = manager()
        prefs.failCommits = 1

        val saved = manager.saveCustomTheme(theme("dark-one"))

        assertWithMessage("the store took neither the copy nor the list").that(saved).isFalse()
        assertWithMessage("and the screens are not told the theme is there")
            .that(manager.customThemes.value).isEmpty()
    }

    // ------------------------------------------------------------------ helpers

    private fun assertThatIds(expected: List<String>) =
        assertWithMessage("the stored themes").that(storedIds()).containsExactlyElementsIn(expected)

    private fun assertSaved(saved: Boolean) =
        assertWithMessage("the save goes through").that(saved).isTrue()
}
