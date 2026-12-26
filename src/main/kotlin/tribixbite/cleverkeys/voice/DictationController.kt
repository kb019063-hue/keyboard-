package tribixbite.cleverkeys.voice

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import androidx.core.content.ContextCompat
import tribixbite.cleverkeys.R
import tribixbite.cleverkeys.VoicePermissionActivity

/**
 * In-process dictation for the mic key (phase 4 part 1).
 *
 * Before this, `voice_typing` only ever switched the active IME to a voice IME
 * ([tribixbite.cleverkeys.VoiceImeSwitcher]), which on a phone with no cooperating voice IME
 * produces a system toast and no text. This recognises speech inside the keyboard's own process
 * and commits the transcript through the InputConnection, so the key does the thing its label says.
 *
 * All branching lives in [DictationPolicy]; this class is only the Android plumbing around it --
 * the recogniser's lifecycle, the permission, and the three ways it talks back out through [Sink].
 *
 * Threading: `SpeechRecognizer` must be created and driven on the thread that owns the looper it
 * reports on, so every recogniser call is posted to the main looper. `sessionActive` is set
 * synchronously in [press] rather than inside the posted work, because that is what makes a fast
 * double-tap a start-then-stop instead of two starts.
 */
internal class DictationController(
    private val context: Context,
    /**
     * The keyboard's active language for the current layout, e.g. `es`.
     *
     * Dictation must ask for the language the user is *typing*, not the language the phone is set
     * to: the keyboard carries its own per-layout language, so a device set to English while the
     * user types on a Spanish layout used to dictate English. Read per session (not cached), so a
     * layout switch between two presses is honoured.
     */
    private val keyboardLanguage: () -> String? = { null }
) {

    /** The three things dictation needs from the keyboard, so this class stays testable in shape. */
    interface Sink {
        /** Commit finished transcript text into the focused editor. */
        fun commitText(text: String)

        /** Text immediately before the cursor, used only to decide the joining space. */
        fun textBeforeCursor(): String?

        /** Short-lived status line in the suggestion bar; toasts are suppressed for IMEs on 13+. */
        fun showMessage(message: String)
    }

    private val main = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var sink: Sink? = null

    /**
     * When the current listening session began, for [DictationPolicy.SESSION_WATCHDOG_MS]. Stamped
     * where a session actually starts (including the silent retry, which starts a fresh one) and
     * ignored once `sessionActive` is false, so a stale stamp can never expire a later press.
     *
     * In `SystemClock.uptimeMillis()`, the clock `Handler.postDelayed` counts in. It was the wall
     * clock until 2026-11-11. The watchdog runs once and the policy's boundary is exact, so the
     * two clocks had to agree to the millisecond: they tick at unrelated sub-millisecond phases,
     * and a timer that fires at 60 000 ms of uptime can read 59 999 ms of wall time. Then the
     * check said "not yet", nothing re-armed it, and the wedged session it exists to end stayed.
     * (A clock set backwards during the session did the same.) On one clock the timer cannot
     * fire before the limit it is checked against.
     */
    private var sessionStartedAt = 0L

    /**
     * Ends the session the recogniser forgot about.
     *
     * A recogniser that never calls back is not merely slow: several builds wedge after
     * `startListening` and then answer every subsequent start with `ERROR_RECOGNIZER_BUSY`. So the
     * recovery is to drop the instance as well, which makes the next press build a fresh one,
     * rather than leaving the user with a mic key that can only ever fail.
     */
    private val watchdog = Runnable {
        val expired = DictationPolicy.onSessionExpired(
            elapsedMs = SystemClock.uptimeMillis() - sessionStartedAt,
            sessionActive = sessionActive
        )
        if (expired) {
            Log.w(TAG, "session expired with no recogniser callback; releasing it")
            val partial = bestPartial
            endSession()
            releaseRecognizer()
            if (partial != null && DictationPolicy.onSessionFailed(
                    DictationPolicy.Failure.NOTHING_HEARD, partial
                ) == DictationPolicy.EndOfSession.COMMIT_PARTIAL
            ) {
                commit(partial) // words were heard before the recogniser went quiet
            } else {
                sink?.showMessage(context.getString(R.string.voice_typing_nothing_heard))
            }
        }
    }

    /** Give the running session a full window from now. */
    private fun armWatchdog() {
        sessionStartedAt = SystemClock.uptimeMillis()
        main.removeCallbacks(watchdog)
        main.postDelayed(watchdog, DictationPolicy.SESSION_WATCHDOG_MS)
    }

    /**
     * The microphone permission has been asked for at least once and has not been granted since.
     *
     * Android shows the system prompt twice and then answers `denied` immediately, so a key that
     * asks on every press becomes a panel that can never succeed — which is what the old code did
     * while its denial message promised the key had switched to a voice keyboard. Cleared as soon
     * as the permission is actually held, so a later revoke asks properly once more.
     */
    private var askedForPermission = false

    /**
     * Audio focus, held for the length of one session.
     *
     * Without it the recogniser can open the microphone and still receive silence: on OEM builds
     * that police background recording (EMUI among them) an IME is not the app the user sees in
     * Recents, so the capture is attenuated or dropped and every attempt ends in NO_MATCH --
     * which is exactly the reported symptom (a loud voice, several tries, "Didn't catch that").
     * Asking for transient focus puts this process in the queue the platform expects, and it is
     * the same thing a voice IME does before it listens.
     */
    private var audioManager: AudioManager? = null
    private var focusHeld = false

    /** Whether this session's finished transcript gets [SpokenPunctuation]. Set by [press]. */
    private var spokenPunctuation = false

    @Suppress("DEPRECATION")
    private fun requestAudioFocus() {
        if (focusHeld) return
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        audioManager = am
        try {
            val result = am.requestAudioFocus(
                null,
                AudioManager.STREAM_MUSIC,
                AudioManager.AUDIOFOCUS_GAIN_TRANSIENT
            )
            focusHeld = result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
            Log.i(TAG, "audio focus granted=$focusHeld code=$result")
        } catch (t: Throwable) {
            Log.w(TAG, "requestAudioFocus threw: $t")
        }
    }

    @Suppress("DEPRECATION")
    private fun abandonAudioFocus() {
        if (!focusHeld) return
        focusHeld = false
        try {
            audioManager?.abandonAudioFocus(null)
        } catch (t: Throwable) {
            Log.w(TAG, "abandonAudioFocus threw: $t")
        }
    }

    @Volatile
    private var sessionActive = false

    /**
     * What the recogniser says it can handle, asked once per process
     * (`RecognizerIntent.ACTION_GET_LANGUAGE_DETAILS`). Empty until the answer arrives; empty
     * forever on a recogniser that does not answer at all, which is why [VoiceLanguagePolicy.pick]
     * falls back to the wanted tag in that case.
     */
    private var supportedLanguages: List<String> = emptyList()
    private var serviceLanguagePreference: String? = null
    private var languagesQueried = false

    /**
     * The best partial transcript of the current session ([DictationPolicy.rememberPartial]).
     *
     * Some recognisers deliver the whole utterance as partials and then end with
     * ERROR_NO_MATCH/ERROR_SPEECH_TIMEOUT and no final result; with partials discarded, that
     * shape reports "didn't catch that" after hearing every word. The best partial is the
     * fallback commit for exactly that ending ([DictationPolicy.onSessionFailed]). Reset at the
     * press and carried across the silent language retry — one press is one session.
     */
    private var bestPartial: String? = null

    /** The tag this session put in EXTRA_LANGUAGE, or null when the service chose for itself. */
    private var forcedLanguage: String? = null
    private var retriedWithDefault = false

    /** The tag and the error of the first attempt, kept for [reportFailure] when the retry fails too. */
    private var firstAttemptLanguage: String? = null
    private var firstAttemptError = 0

    /** The user tapped the key to end this session and its result is awaited. */
    private var stopRequested = false

    /** Number of utterances already committed in the current mic session. */
    private var committedUtterances = 0

    /** True while `continueListening` is queued between two utterances of the same session. */
    private var pendingContinuation = false

    /** Re-opens the recogniser after a committed phrase so dictation survives short pauses. */
    private val continueListening = Runnable {
        pendingContinuation = false
        if (!sessionActive || stopRequested) return@Runnable
        startListeningWithNegotiatedLanguage()
    }

    /**
     * The tags this recogniser could not work with, for the rest of the process: a session that
     * failed with the tag and then again without it ([VoiceLanguagePolicy.blamesLanguage]).
     * Asking for one again would repeat the same failing request on every tap. Per tag, so one
     * language that fails does not stop the others from being asked for.
     */
    private val failedLanguages = mutableSetOf<String>()

    fun isListening(): Boolean = sessionActive

    fun recognizerAvailable(): Boolean = try {
        SpeechRecognizer.isRecognitionAvailable(context)
    } catch (t: Throwable) {
        Log.w(TAG, "isRecognitionAvailable threw: $t")
        false
    }

    fun permissionGranted(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    /**
     * One press of the mic key. Returns the decision that was acted on so the caller -- and the CI
     * smoke run, through logcat -- can see which branch a given device took.
     */
    fun press(
        mode: VoiceTypingConfig.Mode,
        selfTest: Boolean,
        voiceImeAvailable: Boolean,
        sink: Sink,
        /**
         * Spoken punctuation for this session (2026-12-17). Read at the press, not at the commit,
         * so toggling the switch during a session cannot half-convert one transcript.
         */
        spokenPunctuation: Boolean = false
    ): DictationPolicy.Press {
        val recognizerAvailable = recognizerAvailable()
        val permissionGranted = permissionGranted()
        if (permissionGranted) askedForPermission = false
        val decision = DictationPolicy.onPress(
            mode = mode,
            selfTest = selfTest,
            listening = sessionActive,
            recognizerAvailable = recognizerAvailable,
            permissionGranted = permissionGranted,
            voiceImeAvailable = voiceImeAvailable,
            permissionRefused = askedForPermission
        )
        // The single most useful line this feature logs: it says why the key did what it did.
        Log.i(
            TAG,
            "press mode=$mode selfTest=$selfTest listening=$sessionActive " +
                "recognizer=$recognizerAvailable permission=$permissionGranted " +
                "askedBefore=$askedForPermission voiceIme=$voiceImeAvailable decision=$decision"
        )
        this.sink = sink
        this.spokenPunctuation = spokenPunctuation
        when (decision) {
            DictationPolicy.Press.START_LISTENING -> {
                sessionActive = true
                retriedWithDefault = false
                stopRequested = false
                committedUtterances = 0
                forcedLanguage = null
                bestPartial = null
                main.removeCallbacks(continueListening)
                // Arm the watchdog at the press, not only when listening starts (2026-11-11
                // part 2, D-c): the first press of a process defers the actual start behind
                // the language-support query, and a recogniser that hangs THERE used to leave
                // sessionActive=true with no timer — a dead session no press could end.
                // startListeningWithNegotiatedLanguage re-arms it with a fresh window once
                // audio is really open, so a slow query cannot eat the session's allowance.
                armWatchdog()
                main.post { startListening() }
            }
            DictationPolicy.Press.STOP_LISTENING -> {
                stopRequested = true
                main.post { stopListening() }
            }
            DictationPolicy.Press.REQUEST_PERMISSION -> {
                askedForPermission = true
                requestPermission()
            }
            DictationPolicy.Press.COMMIT_SELF_TEST -> commitSelfTest()
            // Both handed back to the caller: it owns the voice-IME switch and the config flag.
            DictationPolicy.Press.SWITCH_TO_VOICE_IME,
            DictationPolicy.Press.REPORT_NO_VOICE_INPUT,
            DictationPolicy.Press.REPORT_PERMISSION_REFUSED -> Unit
        }
        return decision
    }

    /**
     * End a session without committing. Called when the editor goes away
     * (`CleverKeysService.onFinishInputView`), so a transcript can never land in the next field the
     * user focuses.
     */
    fun cancel() {
        // `focusHeld` is part of the condition: a failed start can leave transient audio focus
        // held after sessionActive has already been cleared. Releasing it unconditionally here
        // is safe (abandonAudioFocus is a no-op when no focus is held) and closes that leak.
        if (!sessionActive && recognizer == null && !focusHeld) return
        sessionActive = false
        main.removeCallbacks(watchdog)
        main.removeCallbacks(continueListening)
        pendingContinuation = false
        committedUtterances = 0
        bestPartial = null
        abandonAudioFocus()
        main.post {
            try {
                recognizer?.cancel()
            } catch (t: Throwable) {
                Log.w(TAG, "cancel threw: $t")
            }
        }
    }

    /** Release the recogniser. Called when the service is destroyed. */
    fun destroy() {
        sessionActive = false
        main.removeCallbacks(watchdog)
        main.removeCallbacks(continueListening)
        pendingContinuation = false
        committedUtterances = 0
        bestPartial = null
        sink = null
        abandonAudioFocus()
        main.post {
            try {
                recognizer?.destroy()
            } catch (t: Throwable) {
                Log.w(TAG, "destroy threw: $t")
            }
            recognizer = null
        }
    }

    private fun startListening() {
        // The first press of a process asks the recogniser what it supports before listening, so
        // the very first session already asks in a language the service can decode. Every later
        // press (and the retry path) goes straight through.
        queryLanguagesOnce { startListeningWithNegotiatedLanguage() }
    }

    /**
     * @param forceDefault skip language negotiation and let the service use its own preference.
     *   Used by the one automatic retry: the service's preferred language is, by definition, one
     *   it has a model for.
     */
    private fun startListeningWithNegotiatedLanguage(forceDefault: Boolean = false) {
        // 2026-11-21: the session can be over before we get here. The FIRST press of a process
        // defers this method until the language query's broadcast is answered (see
        // queryLanguagesOnce), and `press()` has already set `sessionActive = true` for it. A
        // second tap inside that window therefore books a STOP, and `stopListening()` cannot act
        // on it: `recognizer` is still null, so `recognizer?.stopListening()` is a silent no-op
        // and the session flag stays true. This method then ran anyway -- opening the microphone
        // for a press the user cancelled, and, because onTranscript only checks `sessionActive`,
        // committing the resulting transcript into the field. Honour the cancellation instead.
        if (!sessionActive) {
            abandonAudioFocus()
            return
        }
        val active = obtainRecognizer()
        if (active == null) {
            // Recogniser vanished between the availability check and here.
            endSession()
            sink?.showMessage(context.getString(R.string.voice_typing_unavailable))
            return
        }
        // Focus BEFORE listening: see requestAudioFocus. Released in endSession/reportFailure/
        // cancel/destroy so it can never outlive the session.
        requestAudioFocus()
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(
                RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
            )
            // Partials are still discarded by DictationPolicy (only a final result commits), but
            // asking for them is not free of side effects: several recognisers only start
            // decoding -- and only arm their endpointing -- when partials are requested. Asking
            // for them costs nothing here and makes the session behave the way a real dictation
            // session does.
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
            // Generous silence hints so aggressive OEM endpointing does not cut off after a
            // short pause or two words. MINIMUM_LENGTH stays unset so users are never stuck
            // waiting after they finish speaking.
            putExtra(
                RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS,
                DictationPolicy.POSSIBLY_COMPLETE_SILENCE_MS
            )
            putExtra(
                RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS,
                DictationPolicy.COMPLETE_SILENCE_MS
            )
            //
            // Dictate in the language the user is typing -- negotiated against what the service
            // advertises, so an unsupported region (en-GH) becomes a tag it can actually decode.
            val language =
                if (forceDefault) null else negotiateLanguage()?.takeUnless { it in failedLanguages }
            forcedLanguage = language
            language?.let { putExtra(RecognizerIntent.EXTRA_LANGUAGE, it) }
        }
        Log.i(
            TAG,
            "startListening language=${forcedLanguage ?: "service default"} " +
                "offered=${supportedLanguages.size} preference=${serviceLanguagePreference ?: "none"} " +
                "retriedWithDefault=$retriedWithDefault"
        )
        try {
            active.startListening(intent)
            // Arm the watchdog from the one place a session actually begins, so the silent retry
            // gets a fresh window instead of inheriting the first attempt's.
            armWatchdog()
            sink?.showMessage(context.getString(R.string.voice_typing_listening))
        } catch (t: Throwable) {
            Log.e(TAG, "startListening threw", t)
            // No recognition callback will arrive from a start that threw, so this is the
            // only place that can release the focus requested above.
            endSession()
            sink?.showMessage(context.getString(R.string.voice_typing_failed))
        }
    }

    private fun stopListening() {
        // Cancel any queued continuation between utterances so tapping stop ends immediately.
        val hadPendingContinuation = pendingContinuation
        main.removeCallbacks(continueListening)
        pendingContinuation = false
        // 2026-11-21: a STOP that arrives before the recogniser exists (the first press defers
        // the start behind an async language query) used to fall through `?.` and leave
        // `sessionActive` true, which is what let the deferred start open the microphone. Ending
        // the session here is enough: startListeningWithNegotiatedLanguage refuses to revive one.
        if (recognizer == null || hadPendingContinuation) {
            endSession()
            return
        }
        try {
            recognizer?.stopListening()
        } catch (t: Throwable) {
            Log.w(TAG, "stopListening threw: $t")
            // Nothing will arrive now, so the session must not stay open forever.
            endSession()
        }
    }

    /**
     * Ask the recogniser which language tags it advertises, once.
     *
     * The query itself lives in [RecognitionSupportQuery]: the version that sat here from
     * 2026-11-04 until the mic round read the reply from the sent intent instead of the ordered
     * broadcast's result extras, and sent it untargeted — so it has never once returned an answer
     * (BUG-HUNT-2026-11-11-PART-2, D-b). [VoiceLanguagePolicy.pick] treats an empty answer as
     * "pass the wanted tag through", so a recogniser that still will not say degrades to exactly
     * the old behaviour instead of failing.
     */
    private fun queryLanguagesOnce(onDone: () -> Unit) {
        if (languagesQueried) {
            onDone()
            return
        }
        languagesQueried = true
        RecognitionSupportQuery.query(context, main) { supported, preference ->
            supportedLanguages = supported
            serviceLanguagePreference = preference
            // No log line of its own: startListening's per-session line already carries
            // offered=${supportedLanguages.size} and preference=$serviceLanguagePreference.
            onDone()
        }
    }

    /** The tag to ask for right now: negotiated against what the service advertises. */
    private fun negotiateLanguage(): String? = VoiceLanguagePolicy.pick(
        wanted = wantedLanguageTag(),
        supported = supportedLanguages,
        preference = serviceLanguagePreference
    )

    /**
     * The tag the user wants to dictate in: the keyboard's active language, falling back to the
     * device locale only when the keyboard has none.
     */
    private fun wantedLanguageTag(): String? = VoiceLanguagePolicy.wanted(
        keyboardLanguage = try {
            keyboardLanguage()
        } catch (t: Throwable) {
            null
        },
        deviceLocaleTag = localeLanguageTag()
    )

    /**
     * Drop the recogniser instance so the next session builds a fresh one.
     *
     * `destroy()` on a recogniser that is mid-session is the documented way to abort it, and
     * dropping the reference is what lets [obtainRecognizer] recover from a wedged service (a
     * cancelled-but-not-dead session keeps answering `ERROR_RECOGNIZER_BUSY` otherwise).
     */
    private fun releaseRecognizer() {
        val current = recognizer
        recognizer = null
        if (current == null) return
        try {
            current.destroy()
        } catch (t: Throwable) {
            Log.w(TAG, "recognizer destroy threw: $t")
        }
    }

    private fun obtainRecognizer(): SpeechRecognizer? {
        recognizer?.let { return it }
        return try {
            SpeechRecognizer.createSpeechRecognizer(context).also { created ->
                created.setRecognitionListener(listener)
                recognizer = created
            }
        } catch (t: Throwable) {
            Log.e(TAG, "createSpeechRecognizer threw", t)
            null
        }
    }

    private fun requestPermission() {
        try {
            val intent = Intent(context, VoicePermissionActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            context.startActivity(intent)
        } catch (t: Throwable) {
            // A keyboard cannot always start an activity (background-launch restrictions); tell the
            // user where the permission lives instead of failing quietly.
            Log.e(TAG, "could not start the permission activity", t)
            sink?.showMessage(context.getString(R.string.voice_typing_permission_needed))
        }
    }

    private fun commitSelfTest() {
        val text = context.getString(R.string.voice_typing_self_test_text)
        Log.i(TAG, "self-test commit length=${text.length}")
        commit(text)
    }

    private fun deliver(results: Bundle?, isFinal: Boolean) {
        val active = sessionActive
        val heard = results?.let { RecognitionTranscript.best(it::getStringArrayList) }
        if (!isFinal) {
            // Someone is still being heard, so the session is alive however long it has run.
            if (active && !heard.isNullOrBlank()) armWatchdog()
            // Never committed (the policy owns that), but remembered: on a recogniser that only
            // ever delivers partials, this is the transcript the session would otherwise lose.
            bestPartial = DictationPolicy.rememberPartial(bestPartial, heard)
        }
        when (DictationPolicy.onTranscript(heard, isFinal, active)) {
            DictationPolicy.Delivery.COMMIT -> {
                commit(heard!!.trim())
                committedUtterances++
                continueOrEndSession()
            }
            DictationPolicy.Delivery.DISCARD -> {
                if (isFinal && active) {
                    // A FINAL bundle with no usable text. Some recognisers report the session's
                    // whole transcript through partials and then finish like this; the partial
                    // is committed rather than reporting "didn't catch that" after hearing it.
                    val partial = bestPartial
                    if (DictationPolicy.onSessionFailed(
                            DictationPolicy.Failure.NOTHING_HEARD, partial
                        ) == DictationPolicy.EndOfSession.COMMIT_PARTIAL
                    ) {
                        Log.w(TAG, "blank final result; committing best partial (${partial!!.length} chars)")
                        commit(partial)
                        committedUtterances++
                        continueOrEndSession()
                    } else if (DictationPolicy.shouldEndQuietlyOnSilence(
                            DictationPolicy.Failure.NOTHING_HEARD, committedUtterances, partial
                        )
                    ) {
                        endSession()
                    } else {
                        endSession()
                        sink?.showMessage(context.getString(R.string.voice_typing_nothing_heard))
                    }
                }
            }
        }
    }

    private fun continueOrEndSession() {
        if (DictationPolicy.shouldContinueAfterCommit(stopRequested, committedUtterances)) {
            bestPartial = null
            retriedWithDefault = false
            pendingContinuation = true
            armWatchdog()
            main.removeCallbacks(continueListening)
            main.postDelayed(continueListening, DictationPolicy.CONTINUATION_DELAY_MS)
        } else {
            endSession()
        }
    }

    private fun commit(text: String) {
        val target = sink ?: return
        // One funnel for every commit (final result, partial fallback, self-test), so spoken
        // punctuation can never apply to only some of the paths a transcript reaches the field by.
        val before = target.textBeforeCursor()
        val prefix = DictationPolicy.commitPrefix(before)
        // The joining space and the field's own text are part of what the transform sees, so a
        // transcript that OPENS with a command attaches to the text already there: "Hello" plus
        // "comma world" commits ", world" -> "Hello, world", where transforming the transcript
        // alone typed the word "comma" (2026-12-17 audit).
        val combined = prefix + text
        val delivered = if (spokenPunctuation) {
            SpokenPunctuation.apply(combined, before.orEmpty())
        } else {
            combined
        }
        target.commitText(delivered)
        Log.i(TAG, "committed ${delivered.length} characters")
    }

    /**
     * End the session: nothing is listening, no watchdog is left armed, no audio focus is held.
     * Every end-of-session path funnels through here so the three cannot drift apart -- a session
     * that clears `sessionActive` but leaves the watchdog armed would fire into the *next* press.
     */
    private fun endSession() {
        sessionActive = false
        main.removeCallbacks(watchdog)
        main.removeCallbacks(continueListening)
        pendingContinuation = false
        committedUtterances = 0
        abandonAudioFocus()
        bestPartial = null
    }

    /** The language to dictate in: the keyboard's current locale as a BCP-47 tag. */
    private fun localeLanguageTag(): String? = try {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.N) {
            context.resources.configuration.locales[0]?.toLanguageTag()
        } else {
            @Suppress("DEPRECATION")
            context.resources.configuration.locale?.toLanguageTag()
        }
    } catch (t: Throwable) {
        null
    }

    /**
     * The symbolic name of a recogniser error. The numeric code alone is useless in a bug
     * report, and the difference between them is the difference between "the microphone never
     * delivered audio" (SPEECH_TIMEOUT / NO_MATCH), "the OS refused us the mic"
     * (INSUFFICIENT_PERMISSIONS) and "another session owns the recogniser" (RECOGNIZER_BUSY).
     */
    private fun errorName(code: Int): String = when (code) {
        SpeechRecognizer.ERROR_AUDIO -> "ERROR_AUDIO"
        SpeechRecognizer.ERROR_CLIENT -> "ERROR_CLIENT"
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "ERROR_INSUFFICIENT_PERMISSIONS"
        SpeechRecognizer.ERROR_NETWORK -> "ERROR_NETWORK"
        SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "ERROR_NETWORK_TIMEOUT"
        SpeechRecognizer.ERROR_NO_MATCH -> "ERROR_NO_MATCH"
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "ERROR_RECOGNIZER_BUSY"
        SpeechRecognizer.ERROR_SERVER -> "ERROR_SERVER"
        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "ERROR_SPEECH_TIMEOUT"
        DictationPolicy.ERROR_TOO_MANY_REQUESTS -> "ERROR_TOO_MANY_REQUESTS"
        DictationPolicy.ERROR_LANGUAGE_UNSUPPORTED -> "ERROR_LANGUAGE_UNSUPPORTED"
        DictationPolicy.ERROR_LANGUAGE_UNAVAILABLE -> "ERROR_LANGUAGE_UNAVAILABLE"
        DictationPolicy.ERROR_CANNOT_CHECK_SUPPORT -> "ERROR_CANNOT_CHECK_SUPPORT"
        DictationPolicy.ERROR_LANGUAGE_TIMEOUT -> "ERROR_LANGUAGE_TIMEOUT"
        else -> "ERROR_$code"
    }

    private fun reportFailure(errorCode: Int) {
        val failure = DictationPolicy.onFailure(errorCode)
        Log.w(TAG, "recognition error=$errorCode (${errorName(errorCode)}) failure=$failure")
        // A late error for a session that is already over — stopped deliberately, committed,
        // cancelled, watchdog-expired — must not shout at the user (a cancel that the service
        // reports as ERROR_CLIENT used to show "voice input could not start" AFTER the user had
        // moved on) nor condemn the fresh recogniser the next press is about to build.
        if (!sessionActive) return
        // If at least one phrase was already committed in this session, silence during the
        // follow-up listening window means the speaker finished — end quietly instead of retrying
        // or flashing "Didn't catch that".
        if (DictationPolicy.shouldEndQuietlyOnSilence(failure, committedUtterances, bestPartial)) {
            endSession()
            return
        }
        // One silent retry, only when a language tag was forced AND the failure is one a language
        // mismatch produces. The microphone stays open from the user's point of view: the bar
        // keeps saying "Listening…" rather than failing a session they can see.
        if (VoiceLanguagePolicy.shouldRetryWithDefault(
                errorCode, languageWasForced = forcedLanguage != null, alreadyRetried = retriedWithDefault,
                stopRequested = stopRequested, wordsHeard = !bestPartial.isNullOrBlank()
            )
        ) {
            retriedWithDefault = true
            firstAttemptLanguage = forcedLanguage
            firstAttemptError = errorCode
            // No extra log line: the startListening line that follows carries language="service
            // default" and retriedWithDefault=true, and this file sits close to the repo's
            // unguarded-log ceiling (VerboseLogRatchetTest).
            //
            // 2026-11-21: this used to call abandonAudioFocus() first, and
            // startListeningWithNegotiatedLanguage then immediately called requestAudioFocus()
            // again -- a release/acquire flap in the middle of a session the user still sees as
            // "Listening…". The focus is already held (requestAudioFocus returns early on
            // focusHeld), so keeping it across the retry is both cheaper and what the bar claims.
            main.post {
                // A tap between the failure and this restart means stop, and there is nothing
                // running for the recogniser to stop: end the session here.
                if (stopRequested) endSession() else startListeningWithNegotiatedLanguage(forceDefault = true)
            }
            return
        }
        if (retriedWithDefault && VoiceLanguagePolicy.blamesLanguage(firstAttemptError)) {
            // The service-default retry failed too: stop asking for that language in this process.
            firstAttemptLanguage?.let { failedLanguages += it }
            Log.w(TAG, "service-default retry failed as well; no longer asking for $firstAttemptLanguage")
        }
        // R7 wedge fix: a recogniser that answered BUSY or CLIENT is the broken instance itself,
        // and keeping it fails every later press identically (the watchdog only releases a
        // recogniser that goes SILENT). Drop it so the next press builds a fresh one.
        val dropRecognizer = DictationPolicy.shouldDropRecognizer(errorCode)
        // R7 partial fallback: the recogniser heard speech but never delivered a final result —
        // commit the best partial rather than reporting a session that demonstrably heard.
        val action = DictationPolicy.onSessionFailed(failure, bestPartial)
        val partial = bestPartial
        endSession()
        if (dropRecognizer) releaseRecognizer()
        if (action == DictationPolicy.EndOfSession.COMMIT_PARTIAL && partial != null) {
            Log.w(TAG, "no final result; committing best partial (${partial.length} chars)")
            commit(partial)
            return
        }
        val message = when (failure) {
            DictationPolicy.Failure.NOTHING_HEARD -> R.string.voice_typing_nothing_heard
            DictationPolicy.Failure.PERMISSION -> R.string.voice_typing_permission_needed
            DictationPolicy.Failure.BUSY -> R.string.voice_typing_busy
            DictationPolicy.Failure.SERVICE_UNREACHABLE -> R.string.voice_typing_service_unreachable
            DictationPolicy.Failure.MICROPHONE -> R.string.voice_typing_microphone
            DictationPolicy.Failure.LANGUAGE_MISSING -> R.string.voice_typing_language_missing
            DictationPolicy.Failure.UNKNOWN -> R.string.voice_typing_failed
        }
        // The reason travels with the message: "Didn't catch that" alone cannot tell a language
        // mismatch from a dead microphone, and the owner had exactly that report to make twice.
        sink?.showMessage(context.getString(message) + " (" + reasonName(errorCode) + ")")
    }

    /** Plain words for the status line, matching [errorName] one for one. */
    private fun reasonName(code: Int): String = when (code) {
        SpeechRecognizer.ERROR_AUDIO -> "microphone"
        SpeechRecognizer.ERROR_CLIENT -> "client error"
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "permission"
        SpeechRecognizer.ERROR_NETWORK -> "network"
        SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "network timeout"
        SpeechRecognizer.ERROR_NO_MATCH -> "no match"
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "busy"
        SpeechRecognizer.ERROR_SERVER -> "service error"
        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "nothing heard"
        DictationPolicy.ERROR_TOO_MANY_REQUESTS -> "too many requests"
        DictationPolicy.ERROR_LANGUAGE_UNSUPPORTED -> "language not supported"
        DictationPolicy.ERROR_LANGUAGE_UNAVAILABLE -> "language pack not ready"
        DictationPolicy.ERROR_CANNOT_CHECK_SUPPORT -> "cannot check support"
        DictationPolicy.ERROR_LANGUAGE_TIMEOUT -> "nothing heard"
        else -> "error $code"
    }

    private val listener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {
            sink?.showMessage(context.getString(R.string.voice_typing_listening))
        }

        override fun onBeginningOfSpeech() = Unit

        override fun onRmsChanged(rmsdB: Float) = Unit

        override fun onBufferReceived(buffer: ByteArray?) = Unit

        override fun onEndOfSpeech() = Unit

        override fun onError(error: Int) = reportFailure(error)

        override fun onResults(results: Bundle?) = deliver(results, isFinal = true)

        override fun onPartialResults(partialResults: Bundle?) = deliver(partialResults, isFinal = false)

        override fun onEvent(eventType: Int, params: Bundle?) = Unit
    }

    private companion object {
        const val TAG = "DictationController"
    }
}
