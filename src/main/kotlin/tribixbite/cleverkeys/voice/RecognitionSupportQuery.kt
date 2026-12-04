package tribixbite.cleverkeys.voice

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.speech.RecognizerIntent
import android.util.Log

/**
 * The one working way to ask a speech recogniser which languages it can decode.
 *
 * This replaces the query [DictationController] shipped on 2026-11-04, which has never once
 * returned an answer (BUG-HUNT-2026-11-11-PART-2, D-b), for two reasons that can be read off its
 * code:
 *
 *  1. The reply was read from the wrong place. `ACTION_GET_LANGUAGE_DETAILS` is an ordered
 *     broadcast, and the answer to an ordered broadcast arrives in the RESULT extras
 *     (`getResultExtras(true)`). The old receiver read `EXTRA_SUPPORTED_LANGUAGES` from the
 *     intent it was handed — the intent that was sent — and got null on every phone.
 *  2. The question was addressed to no one. It was sent without a target, and an untargeted
 *     broadcast is not delivered to a manifest-declared receiver of an app built for Android 8+.
 *     [RecognizerIntent.getVoiceDetailsIntent] exists precisely to build the targeted form.
 *
 * The answer feeds [VoiceLanguagePolicy.pick], so the recogniser is only ever asked for a tag it
 * advertises (an unsupported region such as en-GH becomes a decodable variant) instead of the
 * silent retry having to rescue every first attempt.
 *
 * Why the broadcast and not `SpeechRecognizer.checkRecognitionSupport`: that API (33+) is an
 * instance method — it needs a recogniser built just to ask the question — and its
 * `RecognitionSupport` answer shape changed across releases (the language-list getters of 33 are
 * the on-device getters of 34+). The broadcast contract above is public, undeprecated, and
 * identical on every API level this app runs on. A recogniser with no voice-search entry point
 * (no answer to `getVoiceDetailsIntent`) yields an empty answer, which [VoiceLanguagePolicy.pick]
 * treats as "pass the wanted tag through" — exactly the behaviour that has been live all along,
 * so a recogniser that will not say can never make dictation worse than it was.
 */
internal object RecognitionSupportQuery {

    /**
     * Ask once; [onAnswer] runs on [handler]'s thread exactly once, with the advertised language
     * tags (normalised) and the service's own preferred tag (null when it did not say).
     */
    fun query(context: Context, handler: Handler, onAnswer: (List<String>, String?) -> Unit) {
        val intent = try {
            RecognizerIntent.getVoiceDetailsIntent(context)
        } catch (t: Throwable) {
            Log.w(TAG, "getVoiceDetailsIntent threw: $t")
            null
        }
        if (intent == null) {
            // No recogniser exposes a language-details receiver: nothing to negotiate against.
            onAnswer(emptyList(), null)
            return
        }
        try {
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(ctx: Context?, broadcast: Intent?) {
                    // The reply to an ordered broadcast is in the RESULT extras, not the intent
                    // (that is the 2026-11-04 bug this class exists to fix). This receiver is the
                    // broadcast's result receiver, owned by the broadcast itself — it needs, and
                    // must never get, an unregister call.
                    val extras = try {
                        getResultExtras(true)
                    } catch (t: Throwable) {
                        null
                    }
                    val list = extras?.getStringArrayList(RecognizerIntent.EXTRA_SUPPORTED_LANGUAGES)
                    val pref = extras?.getString(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE)
                    onAnswer(
                        list?.mapNotNull { VoiceLanguagePolicy.normalise(it) } ?: emptyList(),
                        pref
                    )
                }
            }
            context.sendOrderedBroadcast(intent, null, receiver, handler, 0, null, null)
        } catch (t: Throwable) {
            Log.w(TAG, "language-details broadcast threw: $t")
            onAnswer(emptyList(), null)
        }
    }

    private const val TAG = "RecognitionSupportQuery"
}
