package tribixbite.cleverkeys

import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import tribixbite.cleverkeys.voice.DictationController
import tribixbite.cleverkeys.voice.DictationPolicy
import tribixbite.cleverkeys.voice.VoiceTypingConfig
import java.util.concurrent.CopyOnWriteArrayList

/**
 * The mic key against a real `SpeechRecognizer` session: what the recogniser returns is what gets
 * typed. The recogniser is `voice.FakeRecognitionService` in the test package.
 */
@RunWith(AndroidJUnit4::class)
class DictationInstrumentedTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val testPackage = instrumentation.context.packageName

    private lateinit var scenario: ActivityScenario<ClipboardEditTestActivity>
    private var controller: DictationController? = null
    private var previousService = ""

    @Before
    fun setUp() {
        previousService = shell("settings get secure voice_recognition_service").trim()
        shell("settings put secure voice_recognition_service $testPackage/$FAKE_SERVICE")
        // Not only "while in use": the recogniser's process has no window of its own.
        shell("appops set $testPackage RECORD_AUDIO allow")
        // Android only lets an app on screen use the microphone.
        scenario = ActivityScenario.launch(ClipboardEditTestActivity::class.java)
    }

    @After
    fun tearDown() {
        instrumentation.runOnMainSync { controller?.destroy() }
        if (::scenario.isInitialized) scenario.close()
        if (previousService.isEmpty() || previousService == "null") {
            shell("settings delete secure voice_recognition_service")
        } else {
            shell("settings put secure voice_recognition_service $previousService")
        }
    }

    private val typed = CopyOnWriteArrayList<String>()
    private val messages = CopyOnWriteArrayList<String>()
    private val sink = object : DictationController.Sink {
        override fun commitText(text: String) { typed += text }
        override fun textBeforeCursor(): String? = "Hi" + typed.joinToString("")
        override fun showMessage(message: String) { messages += message }
    }

    /** One tap on the mic key of a keyboard set to [language]. */
    private fun tap(language: String?): DictationPolicy.Press? {
        var decision: DictationPolicy.Press? = null
        instrumentation.runOnMainSync {
            val target = controller ?: DictationController(context) { language }.also { controller = it }
            decision = target.press(
                VoiceTypingConfig.Mode.DICTATION, selfTest = false, voiceImeAvailable = false, sink = sink
            )
        }
        return decision
    }

    private fun waitUntil(condition: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 20_000
        while (!condition() && SystemClock.uptimeMillis() < deadline) SystemClock.sleep(100)
    }

    /** Tap, say nothing, tap again: the microphone used to open a second time, for the retry. */
    @Test
    fun aSessionTheUserStoppedStaysStopped() {
        assertEquals(DictationPolicy.Press.START_LISTENING, tap(SILENT_LANGUAGE))
        waitUntil { messages.isNotEmpty() }
        SystemClock.sleep(1_000) // the service is up and listening

        assertEquals(DictationPolicy.Press.STOP_LISTENING, tap(SILENT_LANGUAGE))
        waitUntil { controller?.isListening() == false }
        SystemClock.sleep(2_000) // room for a second session, which would hear the sentence

        assertEquals("nothing was said", emptyList<String>(), typed.toList())
        assertEquals(
            "one \"Listening\", then the reason it ended: $messages",
            listOf(
                context.getString(R.string.voice_typing_listening),
                context.getString(R.string.voice_typing_nothing_heard) + " (no match)"
            ),
            messages.toList()
        )
    }

    @Test
    fun aDictatedSentenceIsTyped() {
        assertEquals(DictationPolicy.Press.START_LISTENING, tap(null))
        waitUntil { controller?.isListening() == false }

        assertEquals("messages shown: $messages", listOf(" hello from the recogniser"), typed.toList())
        assertEquals(
            "silence after the utterance must end quietly without an error: $messages",
            listOf(context.getString(R.string.voice_typing_listening)),
            messages.distinct()
        )
    }

    @Test
    fun aMultiUtteranceSessionKeepsListeningAcrossPauses() {
        assertEquals(DictationPolicy.Press.START_LISTENING, tap(MULTI_LANGUAGE))
        waitUntil { controller?.isListening() == false }

        assertEquals(
            "messages shown: $messages",
            listOf(" first two words", " then the rest"),
            typed.toList()
        )
        assertEquals(
            "no error banner when the speaker stops talking after dictating: $messages",
            listOf(context.getString(R.string.voice_typing_listening)),
            messages.distinct()
        )
    }

    private fun shell(command: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(
            instrumentation.uiAutomation.executeShellCommand(command)
        ).bufferedReader().use { it.readText() }

    private companion object {
        /** `FakeRecognitionService.SILENT_LANGUAGE`. */
        const val SILENT_LANGUAGE = "la"
        /** `FakeRecognitionService.MULTI_LANGUAGE`. */
        const val MULTI_LANGUAGE = "eo"
        const val FAKE_SERVICE = "tribixbite.cleverkeys.voice.FakeRecognitionService"
    }
}
