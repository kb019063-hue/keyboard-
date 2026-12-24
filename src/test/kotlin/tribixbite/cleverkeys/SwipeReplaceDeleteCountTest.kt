package tribixbite.cleverkeys

import android.content.res.Resources
import android.text.InputType
import android.util.Log
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import com.google.common.truth.Truth.assertThat
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.objenesis.ObjenesisStd

/**
 * GH #192 (R10): with "Auto space after suggestion" OFF, tapping a different
 * suggestion right after a swipe deleted the user's space before the word —
 * `hello ` + swipe + tap → `helloworld`.
 *
 * Root cause (SuggestionHandler): the swipe-replace branch deleted
 * `lastAutoInsertedWord.length + 1` — the "+1" assumed a trailing space that
 * only exists when auto-space-after is enabled. With the pref off the "+1"
 * ate the space the user had typed before swiping. Now the "+1" is gated on
 * the SAME three-way decision the commit itself used
 * ([SmartAutoSpace.decideTrailingSpace]), so delete and insert agree.
 *
 * Drives the real `SuggestionHandler.onSuggestionSelected` against an editor
 * double (same seam as [SuggestionSpanCommitTest]).
 */
class SwipeReplaceDeleteCountTest {

    private val objenesis = ObjenesisStd()
    private val editorText = StringBuilder()

    private lateinit var contextTracker: PredictionContextTracker
    private lateinit var bar: SuggestionBar
    private lateinit var config: Config
    private lateinit var ic: InputConnection

    @Before
    fun setup() {
        mockkStatic(Log::class)
        every { Log.d(any(), any<String>()) } returns 0
        every { Log.i(any(), any<String>()) } returns 0
        every { Log.w(any(), any<String>()) } returns 0
        every { Log.w(any(), any<String>(), any()) } returns 0
        every { Log.e(any(), any<String>()) } returns 0
        every { Log.e(any(), any<String>(), any()) } returns 0

        mockkObject(Config.Companion)
        config = mockk(relaxed = true)
        config.auto_space_before_suggestion = true
        config.primary_language = "en"
        every { Config.globalConfig() } returns config
        every { Config.globalConfigOrNull() } returns config

        bar = mockk(relaxed = true)
        every { bar.getMetaForSuggestion(any()) } returns null

        contextTracker = mockk(relaxed = true)
        every { contextTracker.getLastCommitSource() } returns PredictionSource.SWIPE
        every { contextTracker.wasLastInputSwipe() } returns false // this tap is manual
        every { contextTracker.shouldSyncForInputType(any()) } returns true
        every { contextTracker.getCharsToDeleteForPrediction() } returns Pair(0, 0)
        every { contextTracker.getCurrentWord() } returns ""

        ic = mockk(relaxed = true)
        every { ic.getTextBeforeCursor(any(), any()) } answers {
            editorText.takeLast(firstArg<Int>()).toString()
        }
        every { ic.getTextAfterCursor(any(), any()) } returns ""
        every { ic.deleteSurroundingText(any(), any()) } answers {
            editorText.setLength((editorText.length - firstArg<Int>()).coerceAtLeast(0)); true
        }
        every { ic.commitText(any(), any()) } answers {
            editorText.append(firstArg<CharSequence>()); true
        }

        mockkObject(SuggestionSpanCommit)
        every { SuggestionSpanCommit.decorate(any(), any(), any()) } answers { firstArg<CharSequence>() }
    }

    @After
    fun teardown() = unmockkAll()

    private fun handler(): SuggestionHandler = objenesis.newInstance(SuggestionHandler::class.java).apply {
        setField("contextTracker", contextTracker)
        setField("predictionCoordinator", mockk<PredictionCoordinator>(relaxed = true))
        setField("suggestionBar", bar)
        setField("config", config)
        setField("contractionManager", mockk<ContractionManager>(relaxed = true))
        setField("keyeventhandler", mockk<KeyEventHandler>(relaxed = true))
        setField("predictionTasks", mockk<PredictionTaskRunner>(relaxed = true))
    }

    private fun editor(type: Int, pkg: String = "com.example.notes"): EditorInfo =
        objenesis.newInstance(EditorInfo::class.java).apply { packageName = pkg; inputType = type }

    private val plain = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_NORMAL

    /**
     * The reported flow: `hello ` typed (space is the user's own), then a swipe
     * auto-inserted `wrld` (no trailing space when the pref is off), then the
     * user taps the `world` correction.
     */
    private fun replaceSwipedWord(
        swiped: String,
        tapped: String,
        autoSpaceAfter: Boolean,
    ) {
        editorText.clear()
        editorText.append("hello ").append(swiped) // no trailing space: pref off
        every { contextTracker.getLastAutoInsertedWord() } returns swiped
        config.auto_space_after_suggestion = autoSpaceAfter
        handler().onSuggestionSelected(
            tapped, ic, editor(plain), mockk<Resources>(relaxed = true),
            isManualSelection = true,
        )
    }

    @Test
    fun `auto-space OFF keeps the user's space before the replaced word`() {
        replaceSwipedWord(swiped = "wrld", tapped = "world", autoSpaceAfter = false)
        // Regression: pre-fix this was "helloworld" — the deleted "+1" ate the
        // space before "wrld" and the insert (needsSpaceBefore) put it back
        // only between the words, leaving "hello world" with the leading gap
        // gone. Pin the full line.
        assertThat(editorText.toString()).isEqualTo("hello world")
    }

    @Test
    fun `auto-space ON still deletes the inserted trailing space`() {
        // With the pref ON the swipe DID commit "wrld " — replacing it must eat
        // that trailing space too (the +1), or the replacement would double-space.
        editorText.clear()
        editorText.append("hello ").append("wrld ")
        every { contextTracker.getLastAutoInsertedWord() } returns "wrld"
        config.auto_space_after_suggestion = true
        handler().onSuggestionSelected(
            "world", ic, editor(plain), mockk(relaxed = true), isManualSelection = true,
        )
        assertThat(editorText.toString()).isEqualTo("hello world ")
    }

    @Test
    fun `auto-space ON mid-sentence (space already after) deletes only the word`() {
        // Trailing-space mode NO_SPACE_MID_SENTENCE: the swipe inserted no space,
        // so the replace must not delete the char after the word.
        editorText.clear()
        editorText.append("hello ").append("wrld")
        every { contextTracker.getLastAutoInsertedWord() } returns "wrld"
        config.auto_space_after_suggestion = true
        every { ic.getTextAfterCursor(any(), any()) } returns " " // mid-sentence
        handler().onSuggestionSelected(
            "world", ic, editor(plain), mockk(relaxed = true), isManualSelection = true,
        )
        assertThat(editorText.toString()).isEqualTo("hello world")
    }

    @Test
    fun `other text at the caret is not deleted`() {
        editorText.clear()
        editorText.append("wrld is big ") // the user moved on; the tracker still names "wrld"
        every { contextTracker.getLastAutoInsertedWord() } returns "wrld"
        config.auto_space_after_suggestion = true
        handler().onSuggestionSelected(
            "world", ic, editor(plain), mockk(relaxed = true), isManualSelection = true,
        )
        assertThat(editorText.toString()).isEqualTo("wrld is big world ")
    }

    @Test
    fun `the gap stays when no leading space is added`() {
        // Setting off: nothing puts the space back, so removing it joined the words.
        config.auto_space_before_suggestion = false
        editorText.clear()
        editorText.append("hello wrld ")
        every { contextTracker.getLastAutoInsertedWord() } returns "wrld"
        config.auto_space_after_suggestion = true
        handler().onSuggestionSelected(
            "world", ic, editor(plain), mockk(relaxed = true), isManualSelection = true,
        )
        assertThat(editorText.toString()).isEqualTo("hello world ")
    }

    private fun Any.setField(name: String, value: Any?) {
        var cls: Class<*>? = javaClass
        while (cls != null) {
            val field = cls.declaredFields.firstOrNull { it.name == name }
            if (field != null) {
                field.isAccessible = true
                field.set(this, value)
                return
            }
            cls = cls.superclass
        }
        throw AssertionError("field $name not found on ${javaClass.name}")
    }
}
