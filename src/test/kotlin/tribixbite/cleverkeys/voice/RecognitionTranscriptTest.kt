package tribixbite.cleverkeys.voice

import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Where a dictated sentence is read from (2026-12-22). Dictation looked under the name used by the
 * system's speech dialog, not the one a `RecognitionListener` gets, so it never typed anything.
 */
class RecognitionTranscriptTest {

    private fun best(vararg stored: Pair<String, List<String?>>): String? =
        RecognitionTranscript.best { name -> stored.toMap()[name] }

    @Test
    fun `the names are the ones Android uses`() {
        // Compile-time constants, so this holds against android.jar and needs no device.
        assertEquals(SpeechRecognizer.RESULTS_RECOGNITION, RecognitionTranscript.LISTENER_RESULTS)
        assertEquals(RecognizerIntent.EXTRA_RESULTS, RecognitionTranscript.ACTIVITY_RESULTS)
    }

    @Test
    fun `a listener's result is found`() {
        assertEquals("hello there", best("results_recognition" to listOf("hello there", "yellow there")))
    }

    @Test
    fun `a service that uses the dialog's name is still understood`() {
        assertEquals("hello", best("android.speech.extra.RESULTS" to listOf("hello")))
        assertEquals("hello", best("results_recognition" to listOf(""), "android.speech.extra.RESULTS" to listOf("hello")))
    }

    @Test
    fun `blank and missing candidates are skipped`() {
        assertEquals("second", best("results_recognition" to listOf(null, "  ", "second")))
        assertNull(best("results_recognition" to listOf("", " ")))
        assertNull(best("results_recognition" to emptyList()))
        assertNull(best())
    }

    @Test
    fun `the controller reads transcripts through it`() {
        val text = java.io.File("src/main/kotlin/tribixbite/cleverkeys/voice/DictationController.kt").readText()
        assertTrue(text.contains("RecognitionTranscript.best"))
        assertTrue("no second reader", !text.contains("RecognizerIntent.EXTRA_RESULTS"))
    }
}
