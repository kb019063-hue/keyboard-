package tribixbite.cleverkeys.voice

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.speech.SpeechRecognizer
import android.util.Log
import androidx.core.content.ContextCompat
import tribixbite.cleverkeys.Config

/**
 * The voice-typing self-check (2026-12-03, mic round).
 *
 * Five rounds of dictation fixes shared one weakness: the failure could only be observed on the
 * owner's phone, and the report came back as "the mic doesn't work" — which of the half-dozen
 * links in the chain had broken was anyone's guess. This runs every link the mic key depends on,
 * on demand, on the real device, and formats the answers as one block of plain text the user can
 * read out (Settings → Input → Voice typing self-check):
 *
 *  1. a recogniser exists at all, and which apps provide one;
 *  2. on-device recognition support (API 31+);
 *  3. the RECORD_AUDIO permission;
 *  4. the mode/self-test preferences the key will read;
 *  5. the language the keyboard would dictate in vs the device locale;
 *  6. audio focus — the gate EMUI-style builds enforce before delivering any audio;
 *  7. what the recogniser actually advertises, through the same [RecognitionSupportQuery] the
 *     dictation session uses.
 *
 * Everything is best-effort: each check reports its own failure instead of aborting the rest,
 * because the one that throws is the one the report is for. [onDone] runs on the main thread.
 */
internal object DictationDiagnostics {

    fun collect(context: Context, onDone: (String) -> Unit) {
        val lines = ArrayList<String>(16)
        lines += "Voice typing self-check"
        lines += "Android API: ${Build.VERSION.SDK_INT}"

        lines += try {
            "Recogniser available: ${if (SpeechRecognizer.isRecognitionAvailable(context)) "yes" else "NO — nothing to dictate with"}"
        } catch (t: Throwable) {
            "Recogniser available: check threw ($t)"
        }

        lines += try {
            val services = context.packageManager.queryIntentServices(
                Intent("android.speech.RecognitionService"), 0
            )
            if (services.isEmpty()) {
                "Recognition services installed: NONE"
            } else {
                "Recognition services installed: " + services.joinToString {
                    it.serviceInfo.packageName.substringAfterLast('.')
                }
            }
        } catch (t: Throwable) {
            "Recognition services installed: query threw ($t)"
        }

        lines += try {
            if (Build.VERSION.SDK_INT >= 31) {
                "On-device recognition: " +
                    if (SpeechRecognizer.isOnDeviceRecognitionAvailable(context)) "yes"
                    else "no (needs the recogniser's network)"
            } else {
                "On-device recognition: unknown before API 31"
            }
        } catch (t: Throwable) {
            "On-device recognition: check threw ($t)"
        }

        lines += try {
            val granted = ContextCompat.checkSelfPermission(
                context, Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
            "Microphone permission: ${if (granted) "granted" else "NOT GRANTED — tap the mic key once to be asked"}"
        } catch (t: Throwable) {
            "Microphone permission: check threw ($t)"
        }

        lines += try {
            val prefs = Config.globalPrefs()
            val mode = Config.safeGetString(
                prefs, VoiceTypingConfig.PREF_MODE, VoiceTypingConfig.DEFAULT_MODE
            )
            val selfTest = Config.safeGetBoolean(
                prefs, VoiceTypingConfig.PREF_SELF_TEST, VoiceTypingConfig.DEFAULT_SELF_TEST
            )
            "Mode: $mode (self-test ${if (selfTest) "ON — the key types a fixed sentence, it does not listen" else "off"})"
        } catch (t: Throwable) {
            "Mode: prefs unreadable ($t)"
        }

        val keyboardLanguage = try {
            Config.globalConfigOrNull()?.activeLanguages()?.primary
        } catch (t: Throwable) {
            null
        }
        val deviceLocale = try {
            if (Build.VERSION.SDK_INT >= 24) {
                context.resources.configuration.locales[0]?.toLanguageTag()
            } else {
                @Suppress("DEPRECATION") context.resources.configuration.locale?.toLanguageTag()
            }
        } catch (t: Throwable) {
            null
        }
        lines += "Would dictate in: ${keyboardLanguage ?: deviceLocale ?: "unknown"} " +
            "(keyboard: ${keyboardLanguage ?: "unset"}, device: ${deviceLocale ?: "unknown"})"

        lines += probeAudioFocus(context)

        // The same query a real session negotiates with. It is asynchronous; the report completes
        // when it answers. A recogniser that never answers still returns, empty, because
        // RecognitionSupportQuery treats every failure as "no negotiation".
        RecognitionSupportQuery.query(context, Handler(Looper.getMainLooper())) { supported, pref ->
            lines += if (supported.isEmpty()) {
                "Advertised languages: none reported (negotiation will pass the keyboard's tag " +
                    "through; that is the pre-fix behaviour, not a new failure)"
            } else {
                "Advertised languages: ${supported.size}, service prefers ${pref ?: "none"}, e.g. " +
                    supported.take(6).joinToString()
            }
            val report = lines.joinToString("\n")
            Log.w(TAG, "\n$report")
            onDone(report)
        }
    }

    @Suppress("DEPRECATION")
    private fun probeAudioFocus(context: Context): String = try {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        if (am == null) {
            "Audio focus: no AudioManager"
        } else {
            val granted = am.requestAudioFocus(
                null, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT
            ) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
            if (granted) am.abandonAudioFocus(null)
            "Audio focus: ${if (granted) "granted" else "REFUSED — some builds gate the microphone on this"}"
        }
    } catch (t: Throwable) {
        "Audio focus: probe threw ($t)"
    }

    private const val TAG = "DictationDiagnostics"
}
