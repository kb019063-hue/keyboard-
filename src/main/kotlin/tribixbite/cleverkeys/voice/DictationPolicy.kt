package tribixbite.cleverkeys.voice

/**
 * The mic key's whole decision table, as pure Kotlin (phase 4 part 1).
 *
 * [DictationController] owns the Android side -- `SpeechRecognizer`, the permission, the
 * InputConnection -- and holds no branching of its own, so every "what should the key do" answer
 * here is JVM-testable without a device or a microphone. That is the same split the GIF pipeline
 * uses ([tribixbite.cleverkeys.gif.GifInsertPolicy]) and the incognito gate
 * ([tribixbite.cleverkeys.IncognitoPolicy]).
 *
 * The order of the checks in [onPress] is the interesting part and is deliberate:
 *
 *  1. a session already running means this press is the STOP button, whatever else changed while
 *     it was listening -- otherwise a second tap starts a second recogniser and the first one's
 *     transcript lands in whatever field has focus by then;
 *  2. the self-test short-circuits before availability, because its whole purpose is to prove the
 *     commit path on a device that has no recogniser at all (the CI emulator is exactly that);
 *  3. no recogniser means asking for the microphone is pointless, so fall back to the legacy IME
 *     switch instead of stranding the key behind a permission dialog that leads nowhere;
 *  4. permission that was already refused once is NOT asked for again: Android stops showing the
 *     system prompt after two denials, so a second ask would be a panel that can never succeed.
 *     The key does what the denial message promises and hands the field to a voice IME, or — with
 *     no voice IME installed — says the permission is off and where to turn it back on;
 *  5. only then permission, and only then listening.
 */
object DictationPolicy {

    /** What one press of the mic key should do. */
    enum class Press {
        /** Begin a recognition session. */
        START_LISTENING,

        /** A session is running: stop it and accept whatever it heard. */
        STOP_LISTENING,

        /** RECORD_AUDIO is not granted: ask, through the translucent permission activity. */
        REQUEST_PERMISSION,

        /** No in-app recogniser: hand the field to a voice IME, the pre-phase-4 behaviour. */
        SWITCH_TO_VOICE_IME,

        /** Neither a recogniser nor a voice IME exists. The key must say so, not do nothing. */
        REPORT_NO_VOICE_INPUT,

        /**
         * Handed back to the caller: the microphone was refused and no voice IME can take over,
         * so the key says permission is off and where to turn it back on. It must NOT claim there
         * is no speech recogniser — there is one, and the user can unblock it in ten seconds.
         */
        REPORT_PERMISSION_REFUSED,

        /** Self-test: commit the fixed transcript through the real commit path. */
        COMMIT_SELF_TEST
    }

    /** What a recognition callback should do with the text it was handed. */
    enum class Delivery {
        /** Commit into the focused editor, with [commitPrefix] in front of it. */
        COMMIT,

        /** Throw it away. */
        DISCARD
    }

    /** Why a session ended without usable text. The controller turns these into user-visible lines. */
    enum class Failure {
        /** Silence, or speech the recogniser could not match. Worth retrying, not worth alarming. */
        NOTHING_HEARD,

        /** The microphone permission went away mid-session, or was never really granted. */
        PERMISSION,

        /** The recogniser was already busy with someone else. A retry usually works. */
        BUSY,

        /**
         * The recogniser could not reach its speech service: no network, the network timed out, or
         * the server refused. The recogniser exists — the earlier wording ("no speech recogniser
         * is available on this device") was simply false, and told an offline user to look for a
         * missing app instead of a missing connection or an un-downloaded offline language.
         */
        SERVICE_UNREACHABLE,

        /** The microphone itself would not open: another app is recording, or the input is dead. */
        MICROPHONE,

        /**
         * The recogniser has no model for the language it was asked for (API 30+:
         * ERROR_LANGUAGE_UNSUPPORTED / ERROR_LANGUAGE_UNAVAILABLE). Before these codes were
         * mapped they surfaced as UNKNOWN ("voice input could not start") — true but useless,
         * when the fix is one download away in the recogniser's offline-pack settings.
         */
        LANGUAGE_MISSING,

        /** Anything the table does not recognise; reported generically rather than swallowed. */
        UNKNOWN
    }

    // android.speech.SpeechRecognizer error codes, spelled out as literals so this file stays pure
    // Kotlin and the table below is testable off-device. Values are API-stable public constants.
    const val ERROR_NETWORK_TIMEOUT = 1
    const val ERROR_NETWORK = 2
    const val ERROR_AUDIO = 3
    const val ERROR_SERVER = 4
    const val ERROR_CLIENT = 5
    const val ERROR_SPEECH_TIMEOUT = 6
    const val ERROR_NO_MATCH = 7
    const val ERROR_RECOGNIZER_BUSY = 8
    const val ERROR_INSUFFICIENT_PERMISSIONS = 9
    // API 23+.
    const val ERROR_TOO_MANY_REQUESTS = 10
    // API 30+.
    const val ERROR_LANGUAGE_UNSUPPORTED = 11
    const val ERROR_LANGUAGE_UNAVAILABLE = 12
    // API 33+: the answer to SpeechRecognizer.checkRecognitionSupport, not a session error.
    const val ERROR_CANNOT_CHECK_SUPPORT = 13
    // API 33+: endpointed with no speech detected in the requested language.
    const val ERROR_LANGUAGE_TIMEOUT = 14

    /**
     * @param permissionRefused the microphone was already asked for once and is still not granted,
     *   so asking again cannot produce a working session (Android stops showing the system prompt
     *   after two denials and answers "denied" immediately after that).
     */
    fun onPress(
        mode: VoiceTypingConfig.Mode,
        selfTest: Boolean,
        listening: Boolean,
        recognizerAvailable: Boolean,
        permissionGranted: Boolean,
        voiceImeAvailable: Boolean,
        permissionRefused: Boolean = false
    ): Press {
        if (listening) return Press.STOP_LISTENING
        if (selfTest && mode == VoiceTypingConfig.Mode.DICTATION) return Press.COMMIT_SELF_TEST
        if (mode == VoiceTypingConfig.Mode.SWITCH_IME) return switchOrFail(voiceImeAvailable)
        if (!recognizerAvailable) return switchOrFail(voiceImeAvailable)
        if (!permissionGranted) {
            // Refused once: stop asking, and do what the denial message says the key now does.
            if (permissionRefused) {
                return if (voiceImeAvailable) Press.SWITCH_TO_VOICE_IME
                else Press.REPORT_PERMISSION_REFUSED
            }
            return Press.REQUEST_PERMISSION
        }
        return Press.START_LISTENING
    }

    private fun switchOrFail(voiceImeAvailable: Boolean): Press =
        if (voiceImeAvailable) Press.SWITCH_TO_VOICE_IME else Press.REPORT_NO_VOICE_INPUT

    /**
     * Recogniser callbacks are asynchronous and can outlive the session that started them, so the
     * session flag is part of the decision: a late result must never type into whatever field the
     * user has moved on to. Partials are discarded on purpose -- the suggestion strip belongs to
     * the prediction engine, and fighting it for a live transcript is a worse experience than one
     * clean commit at the end.
     */
    fun onTranscript(text: String?, isFinal: Boolean, sessionActive: Boolean): Delivery {
        if (!sessionActive) return Delivery.DISCARD
        if (!isFinal) return Delivery.DISCARD
        if (text.isNullOrBlank()) return Delivery.DISCARD
        return Delivery.COMMIT
    }

    /**
     * How long a single listening session may run before the keyboard gives up on it.
     *
     * The recogniser is supposed to end a session with `onResults` or `onError`. Two real cases
     * leave it silent instead: a service that dies after `startListening` (some OEM builds, and
     * any recogniser whose process is killed mid-session), and a session that begins its own
     * silent retry while the previous attempt never reported anything. Both leave `sessionActive`
     * true with nothing coming, which turns the mic key into a stop button for a dead session: the
     * user presses, the bar says "Listening…", nothing is ever heard, and every later press only
     * ever cancels. That is the "the mic key does nothing now" report.
     *
     * 60 s is deliberately generous: a dictated paragraph plus silence-endpointing fits well
     * inside it, and the cost of being too long is one dead press, while the cost of being too
     * short is truncating a real sentence.
     */
    const val SESSION_WATCHDOG_MS = 60_000L

    /**
     * Silence endpointing hints sent to `SpeechRecognizer` so OEM/system recognisers do not cut
     * off a speaker after a brief pause (or after two words).
     *
     * On 2026-11-04 the previous extras (`MINIMUM_LENGTH 1000 ms`, `COMPLETE_SILENCE 1500 ms`) were
     * removed because they were far too short; omitting them altogether left devices like Huawei
     * on their own short single-utterance defaults. `MINIMUM_LENGTH` stays unset so the user is
     * never forced to wait through dead air after finishing a sentence.
     */
    const val POSSIBLY_COMPLETE_SILENCE_MS = 4_000L
    const val COMPLETE_SILENCE_MS = 5_000L

    /** Brief pause before re-opening the recogniser for the next utterance in one dictation session. */
    const val CONTINUATION_DELAY_MS = 250L

    /** Safety cap on consecutive auto-restarted utterances in a single mic press. */
    const val MAX_CONTINUATION_UTTERANCES = 20

    /**
     * Whether to keep listening automatically after committing an utterance.
     *
     * Android's `SpeechRecognizer` ends an utterance on its own after any pause (sometimes just
     * two words on aggressive OEM services). Restarting keeps the mic live across natural pauses
     * until the user taps stop, stays silent through a continuation, or reaches the cap.
     */
    fun shouldContinueAfterCommit(stopRequested: Boolean, committedUtterances: Int): Boolean =
        !stopRequested && committedUtterances < MAX_CONTINUATION_UTTERANCES

    /**
     * Whether a silence / no-match ending should finish the session quietly without showing
     * "Didn't catch that".
     *
     * Once at least one phrase has already been committed in this session, silence during the
     * automatic follow-up means the speaker finished talking — not that dictation failed.
     */
    fun shouldEndQuietlyOnSilence(
        failure: Failure,
        committedUtterances: Int,
        bestPartial: String?
    ): Boolean =
        committedUtterances > 0 && failure == Failure.NOTHING_HEARD && bestPartial.isNullOrBlank()

    /**
     * Whether the watchdog above should end the session that started [elapsedMs] ago.
     *
     * Pure so the threshold is testable: the controller only owns the timer that feeds it.
     */
    fun onSessionExpired(elapsedMs: Long, sessionActive: Boolean): Boolean =
        sessionActive && elapsedMs >= SESSION_WATCHDOG_MS

    /**
     * The space that joins dictated text to what was already there. A blank field gets none; a
     * field ending in whitespace gets none; anything else gets exactly one, so two dictations in a
     * row read as two words and never as "hellohello" or "hello  world".
     */
    fun commitPrefix(textBeforeCursor: String?): String {
        val last = textBeforeCursor?.lastOrNull() ?: return ""
        return if (last.isWhitespace()) "" else " "
    }

    fun onFailure(errorCode: Int): Failure = when (errorCode) {
        ERROR_SPEECH_TIMEOUT, ERROR_NO_MATCH, ERROR_LANGUAGE_TIMEOUT -> Failure.NOTHING_HEARD
        ERROR_INSUFFICIENT_PERMISSIONS -> Failure.PERMISSION
        ERROR_RECOGNIZER_BUSY, ERROR_TOO_MANY_REQUESTS -> Failure.BUSY
        // Offline is the common case of these three, and it is NOT "no recogniser installed".
        ERROR_NETWORK_TIMEOUT, ERROR_NETWORK, ERROR_SERVER -> Failure.SERVICE_UNREACHABLE
        ERROR_AUDIO -> Failure.MICROPHONE
        ERROR_LANGUAGE_UNSUPPORTED, ERROR_LANGUAGE_UNAVAILABLE -> Failure.LANGUAGE_MISSING
        // ERROR_CLIENT and anything a future framework adds: report it, never swallow it.
        else -> Failure.UNKNOWN
    }

    /**
     * Whether this error means the recogniser *instance* is suspect and must be dropped, so the
     * next press builds a fresh one.
     *
     * A wedged service keeps answering every later startListening with ERROR_RECOGNIZER_BUSY —
     * the wedge the 60 s watchdog exists to escape. But the watchdog only fires when NO callback
     * arrives; a recogniser that answers BUSY (or ERROR_CLIENT, the binding itself having failed)
     * promptly was kept, so every later press reused the same broken instance and failed the same
     * way forever — one bad session permanently disabled the mic key until the process died.
     * Dropping the instance on those two codes is the recovery; other failures are session-scoped
     * and the instance is fine.
     */
    fun shouldDropRecognizer(errorCode: Int): Boolean =
        errorCode == ERROR_RECOGNIZER_BUSY || errorCode == ERROR_CLIENT

    /**
     * The best partial transcript heard in a session so far: the longest non-blank one.
     *
     * Partials are never committed as they arrive (the strip belongs to the prediction engine),
     * but they are the only transcript some recognisers ever produce: several builds deliver the
     * whole utterance as partials and then end with ERROR_NO_MATCH / ERROR_SPEECH_TIMEOUT and no
     * final result. Remembering the longest one is what lets [onSessionFailed] turn that dead end
     * into typed text. Longest, not latest: recognisers grow partials, but a few emit a shorter
     * "correction" last, and the longest prefix is the one closest to a full utterance.
     */
    fun rememberPartial(current: String?, incoming: String?): String? {
        val inc = incoming?.trim()?.takeIf { it.isNotEmpty() } ?: return current
        val cur = current?.takeIf { it.isNotEmpty() }
        return if (cur == null || inc.length > cur.length) inc else cur
    }

    /** What the controller should do with a session that ended in failure. */
    enum class EndOfSession {
        /** Show the failure's message in the suggestion bar. */
        REPORT_FAILURE,

        /**
         * The recogniser heard speech but never delivered a final result — commit the best partial
         * instead of reporting "didn't catch that". Typed text the user can see (and fix) beats a
         * failure message for a session that demonstrably heard them.
         */
        COMMIT_PARTIAL
    }

    /**
     * Only NOTHING_HEARD may fall back to a partial: it means the recogniser got audio it could
     * not finish decoding, which is exactly the quirky-recogniser shape [rememberPartial] exists
     * for. A permission, microphone, busy or language failure is reported — committing a
     * half-decoded guess there would hide a problem the user can fix.
     */
    fun onSessionFailed(failure: Failure, bestPartial: String?): EndOfSession =
        if (failure == Failure.NOTHING_HEARD && !bestPartial.isNullOrBlank()) {
            EndOfSession.COMMIT_PARTIAL
        } else {
            EndOfSession.REPORT_FAILURE
        }
}
