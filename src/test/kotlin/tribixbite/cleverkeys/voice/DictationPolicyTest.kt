package tribixbite.cleverkeys.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tribixbite.cleverkeys.voice.DictationPolicy.Press
import tribixbite.cleverkeys.voice.VoiceTypingConfig.Mode

/**
 * Pins the mic key's decision table (phase 4 part 1).
 *
 * The regression this whole file exists for is the owner's phone: the key switched the IME, the
 * system toasted "Google voice typing", and nothing was ever dictated. So the rows that matter
 * most are the fallback ones -- what the key does when there is no recogniser, and what it does
 * when there is neither a recogniser nor a voice IME, because "silently nothing" is not an allowed
 * answer in either case.
 */
class DictationPolicyTest {

    private fun press(
        mode: Mode = Mode.DICTATION,
        selfTest: Boolean = false,
        listening: Boolean = false,
        recognizerAvailable: Boolean = true,
        permissionGranted: Boolean = true,
        voiceImeAvailable: Boolean = true,
        permissionRefused: Boolean = false
    ): Press = DictationPolicy.onPress(
        mode = mode,
        selfTest = selfTest,
        listening = listening,
        recognizerAvailable = recognizerAvailable,
        permissionGranted = permissionGranted,
        voiceImeAvailable = voiceImeAvailable,
        permissionRefused = permissionRefused
    )

    @Test
    fun `the happy path listens`() {
        assertEquals(Press.START_LISTENING, press())
    }

    @Test
    fun `a second press stops the running session`() {
        // Even with the permission revoked and the recogniser gone: the session that exists has to
        // be the one this press ends.
        assertEquals(
            Press.STOP_LISTENING,
            press(listening = true, permissionGranted = false, recognizerAvailable = false)
        )
    }

    @Test
    fun `a missing permission is asked for, not worked around`() {
        assertEquals(Press.REQUEST_PERMISSION, press(permissionGranted = false))
    }

    @Test
    fun `no recogniser falls back to the voice ime instead of asking for a useless permission`() {
        assertEquals(
            Press.SWITCH_TO_VOICE_IME,
            press(recognizerAvailable = false, permissionGranted = false, voiceImeAvailable = true)
        )
    }

    /**
     * The denial path is a promise the UI makes: `voice_typing_permission_denied` tells the user the
     * mic key "switches to a voice keyboard instead of dictating here". Before this row existed the
     * key asked again instead, and once Android had stopped showing the system prompt (two denials)
     * that was a panel that could never succeed — the key was effectively dead while telling the
     * user it had done something else.
     */
    @Test
    fun `a permission refused once is not asked for again, it falls back to the voice ime`() {
        assertEquals(
            Press.SWITCH_TO_VOICE_IME,
            press(permissionGranted = false, permissionRefused = true, voiceImeAvailable = true)
        )
    }

    /**
     * With no voice IME to hand over to, the message must be about the permission — the recogniser
     * exists, and `REPORT_NO_VOICE_INPUT` would send the user looking for a missing app.
     */
    @Test
    fun `a refused permission with no voice ime reports the permission, not a missing recogniser`() {
        assertEquals(
            Press.REPORT_PERMISSION_REFUSED,
            press(permissionGranted = false, permissionRefused = true, voiceImeAvailable = false)
        )
    }

    /** A refusal is irrelevant once the permission is actually held (a later grant or a restore). */
    @Test
    fun `a granted permission listens even if it was refused earlier`() {
        assertEquals(
            Press.START_LISTENING,
            press(permissionGranted = true, permissionRefused = true)
        )
    }

    @Test
    fun `no recogniser and no voice ime says so rather than doing nothing`() {
        assertEquals(Press.REPORT_NO_VOICE_INPUT, press(recognizerAvailable = false, voiceImeAvailable = false))
    }

    @Test
    fun `the legacy mode switches even when a recogniser is available`() {
        assertEquals(Press.SWITCH_TO_VOICE_IME, press(mode = Mode.SWITCH_IME))
    }

    @Test
    fun `the legacy mode with no voice ime reports instead of failing silently`() {
        assertEquals(Press.REPORT_NO_VOICE_INPUT, press(mode = Mode.SWITCH_IME, voiceImeAvailable = false))
    }

    @Test
    fun `self test commits without a recogniser or a permission`() {
        // This is the row CI runs on: the emulator image has no speech service at all.
        assertEquals(
            Press.COMMIT_SELF_TEST,
            press(selfTest = true, recognizerAvailable = false, permissionGranted = false)
        )
    }

    @Test
    fun `self test is ignored in legacy mode, which never commits text`() {
        assertEquals(Press.SWITCH_TO_VOICE_IME, press(mode = Mode.SWITCH_IME, selfTest = true))
    }

    @Test
    fun `a final transcript commits while the session is live`() {
        assertEquals(
            DictationPolicy.Delivery.COMMIT,
            DictationPolicy.onTranscript("hello there", isFinal = true, sessionActive = true)
        )
    }

    @Test
    fun `a late transcript is discarded after the session ended`() {
        assertEquals(
            DictationPolicy.Delivery.DISCARD,
            DictationPolicy.onTranscript("hello there", isFinal = true, sessionActive = false)
        )
    }

    @Test
    fun `partials never commit`() {
        assertEquals(
            DictationPolicy.Delivery.DISCARD,
            DictationPolicy.onTranscript("hel", isFinal = false, sessionActive = true)
        )
    }

    @Test
    fun `a blank final transcript never commits`() {
        assertEquals(
            DictationPolicy.Delivery.DISCARD,
            DictationPolicy.onTranscript("   ", isFinal = true, sessionActive = true)
        )
        assertEquals(
            DictationPolicy.Delivery.DISCARD,
            DictationPolicy.onTranscript(null, isFinal = true, sessionActive = true)
        )
    }

    @Test
    fun `the joining space appears only after real text`() {
        assertEquals("", DictationPolicy.commitPrefix(null))
        assertEquals("", DictationPolicy.commitPrefix(""))
        assertEquals("", DictationPolicy.commitPrefix("hello "))
        assertEquals(" ", DictationPolicy.commitPrefix("hello"))
        assertEquals(" ", DictationPolicy.commitPrefix("hello."))
    }

    @Test
    fun `recogniser errors map onto something the user can be told`() {
        assertEquals(
            DictationPolicy.Failure.NOTHING_HEARD,
            DictationPolicy.onFailure(DictationPolicy.ERROR_SPEECH_TIMEOUT)
        )
        assertEquals(DictationPolicy.Failure.NOTHING_HEARD, DictationPolicy.onFailure(DictationPolicy.ERROR_NO_MATCH))
        assertEquals(
            DictationPolicy.Failure.PERMISSION,
            DictationPolicy.onFailure(DictationPolicy.ERROR_INSUFFICIENT_PERMISSIONS)
        )
        assertEquals(DictationPolicy.Failure.BUSY, DictationPolicy.onFailure(DictationPolicy.ERROR_RECOGNIZER_BUSY))
        // Offline is not "no recogniser installed": these three are the connection, and the user is
        // told so. Mistaking one for the other sent an offline user looking for a missing app.
        assertEquals(
            DictationPolicy.Failure.SERVICE_UNREACHABLE,
            DictationPolicy.onFailure(DictationPolicy.ERROR_NETWORK)
        )
        assertEquals(
            DictationPolicy.Failure.SERVICE_UNREACHABLE,
            DictationPolicy.onFailure(DictationPolicy.ERROR_NETWORK_TIMEOUT)
        )
        assertEquals(
            DictationPolicy.Failure.SERVICE_UNREACHABLE,
            DictationPolicy.onFailure(DictationPolicy.ERROR_SERVER)
        )
        assertEquals(DictationPolicy.Failure.MICROPHONE, DictationPolicy.onFailure(DictationPolicy.ERROR_AUDIO))
        assertEquals(DictationPolicy.Failure.UNKNOWN, DictationPolicy.onFailure(DictationPolicy.ERROR_CLIENT))
        assertEquals(DictationPolicy.Failure.UNKNOWN, DictationPolicy.onFailure(999))
    }

    // --- 2026-12-03 mic round (R7) ---------------------------------------------

    @Test
    fun `the api 23-33 error codes map onto something the user can act on`() {
        // TOO_MANY_REQUESTS is a rate limit: the same guidance as BUSY.
        assertEquals(
            DictationPolicy.Failure.BUSY,
            DictationPolicy.onFailure(DictationPolicy.ERROR_TOO_MANY_REQUESTS)
        )
        // These two are the recogniser saying the LANGUAGE is the problem. Before this mapping
        // they fell through to UNKNOWN ("could not start") — useless when the fix is downloading
        // an offline pack.
        assertEquals(
            DictationPolicy.Failure.LANGUAGE_MISSING,
            DictationPolicy.onFailure(DictationPolicy.ERROR_LANGUAGE_UNSUPPORTED)
        )
        assertEquals(
            DictationPolicy.Failure.LANGUAGE_MISSING,
            DictationPolicy.onFailure(DictationPolicy.ERROR_LANGUAGE_UNAVAILABLE)
        )
        // Endpointed with no speech in the requested language: heard nothing.
        assertEquals(
            DictationPolicy.Failure.NOTHING_HEARD,
            DictationPolicy.onFailure(DictationPolicy.ERROR_LANGUAGE_TIMEOUT)
        )
        // Only ever the support-query callback's code; still never swallowed.
        assertEquals(
            DictationPolicy.Failure.UNKNOWN,
            DictationPolicy.onFailure(DictationPolicy.ERROR_CANNOT_CHECK_SUPPORT)
        )
    }

    @Test
    fun `busy and client errors condemn the recogniser instance, session errors do not`() {
        // The wedge loop: a recogniser that answers BUSY keeps answering BUSY, so the instance
        // must be dropped. Before this predicate existed only the watchdog released one, and the
        // watchdog never runs for a recogniser that DOES call back — one busy error poisoned the
        // mic key until the process died.
        assertTrue(DictationPolicy.shouldDropRecognizer(DictationPolicy.ERROR_RECOGNIZER_BUSY))
        assertTrue(DictationPolicy.shouldDropRecognizer(DictationPolicy.ERROR_CLIENT))
        assertFalse(DictationPolicy.shouldDropRecognizer(DictationPolicy.ERROR_NO_MATCH))
        assertFalse(DictationPolicy.shouldDropRecognizer(DictationPolicy.ERROR_SPEECH_TIMEOUT))
        assertFalse(DictationPolicy.shouldDropRecognizer(DictationPolicy.ERROR_AUDIO))
        assertFalse(DictationPolicy.shouldDropRecognizer(DictationPolicy.ERROR_LANGUAGE_UNAVAILABLE))
    }

    @Test
    fun `the best partial is the longest non-blank one heard`() {
        assertNull(DictationPolicy.rememberPartial(null, null))
        assertNull(DictationPolicy.rememberPartial(null, "   "))
        assertEquals("he", DictationPolicy.rememberPartial(null, "he"))
        assertEquals("hello", DictationPolicy.rememberPartial("he", "hello"))
        // A shorter later "correction" must not shrink the remembered transcript.
        assertEquals("hello", DictationPolicy.rememberPartial("hello", "he"))
        assertEquals("hello", DictationPolicy.rememberPartial("hello", null))
        assertEquals("hello", DictationPolicy.rememberPartial("hello", "  "))
    }

    @Test
    fun `a nothing-heard failure commits the partial when one was heard`() {
        // The recogniser that only ever delivers partials: the session ends in NO_MATCH with the
        // whole utterance in bestPartial, and "didn't catch that" would be a lie.
        assertEquals(
            DictationPolicy.EndOfSession.COMMIT_PARTIAL,
            DictationPolicy.onSessionFailed(DictationPolicy.Failure.NOTHING_HEARD, "hello there")
        )
        assertEquals(
            DictationPolicy.EndOfSession.REPORT_FAILURE,
            DictationPolicy.onSessionFailed(DictationPolicy.Failure.NOTHING_HEARD, null)
        )
        assertEquals(
            DictationPolicy.EndOfSession.REPORT_FAILURE,
            DictationPolicy.onSessionFailed(DictationPolicy.Failure.NOTHING_HEARD, "   ")
        )
        // Only NOTHING_HEARD falls back: a partial committed over a permission, language or
        // microphone failure would hide a problem the user can fix.
        assertEquals(
            DictationPolicy.EndOfSession.REPORT_FAILURE,
            DictationPolicy.onSessionFailed(DictationPolicy.Failure.LANGUAGE_MISSING, "hello")
        )
        assertEquals(
            DictationPolicy.EndOfSession.REPORT_FAILURE,
            DictationPolicy.onSessionFailed(DictationPolicy.Failure.MICROPHONE, "hello")
        )
        assertEquals(
            DictationPolicy.EndOfSession.REPORT_FAILURE,
            DictationPolicy.onSessionFailed(DictationPolicy.Failure.PERMISSION, "hello")
        )
    }

    @Test
    fun `silence endpointing hints are generous and minimum length stays unset`() {
        assertTrue(
            "possibly-complete silence must be at least 3 s",
            DictationPolicy.POSSIBLY_COMPLETE_SILENCE_MS >= 3_000L
        )
        assertTrue(
            "complete silence must be at least as long as possibly-complete",
            DictationPolicy.COMPLETE_SILENCE_MS >= DictationPolicy.POSSIBLY_COMPLETE_SILENCE_MS
        )
        val controller = java.io.File(
            "src/main/kotlin/tribixbite/cleverkeys/voice/DictationController.kt"
        ).readText()
        assertTrue(
            controller.contains("EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS")
        )
        assertTrue(
            controller.contains("EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS")
        )
        assertFalse(
            "do not set MINIMUM_LENGTH or users wait through dead air after speaking",
            controller.contains("EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS")
        )
    }

    @Test
    fun `continuous dictation keeps listening until stop or cap`() {
        assertTrue(DictationPolicy.shouldContinueAfterCommit(stopRequested = false, committedUtterances = 1))
        assertTrue(
            DictationPolicy.shouldContinueAfterCommit(
                stopRequested = false,
                committedUtterances = DictationPolicy.MAX_CONTINUATION_UTTERANCES - 1
            )
        )
        assertFalse(
            "user tapping stop must end after committing",
            DictationPolicy.shouldContinueAfterCommit(stopRequested = true, committedUtterances = 1)
        )
        assertFalse(
            "safety cap stops unbounded loops",
            DictationPolicy.shouldContinueAfterCommit(
                stopRequested = false,
                committedUtterances = DictationPolicy.MAX_CONTINUATION_UTTERANCES
            )
        )
        assertTrue(DictationPolicy.CONTINUATION_DELAY_MS in 100L..1_000L)
    }

    @Test
    fun `silence after a committed phrase ends quietly without showing an error`() {
        assertTrue(
            DictationPolicy.shouldEndQuietlyOnSilence(
                DictationPolicy.Failure.NOTHING_HEARD, committedUtterances = 1, bestPartial = null
            )
        )
        assertFalse(
            "first utterance silence must still tell the user nothing was heard",
            DictationPolicy.shouldEndQuietlyOnSilence(
                DictationPolicy.Failure.NOTHING_HEARD, committedUtterances = 0, bestPartial = null
            )
        )
        assertFalse(
            "if a partial was heard in the follow-up, do not discard it quietly",
            DictationPolicy.shouldEndQuietlyOnSilence(
                DictationPolicy.Failure.NOTHING_HEARD, committedUtterances = 1, bestPartial = "more words"
            )
        )
        assertFalse(
            "real errors (mic/permission/network) must still be reported",
            DictationPolicy.shouldEndQuietlyOnSilence(
                DictationPolicy.Failure.MICROPHONE, committedUtterances = 1, bestPartial = null
            )
        )
    }
}
