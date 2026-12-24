package tribixbite.cleverkeys.voice

/**
 * Reads the transcript out of the bundle a recogniser hands to `onResults` / `onPartialResults`.
 *
 * Android has two names for "the list of results", and they are not interchangeable:
 * `SpeechRecognizer.RESULTS_RECOGNITION` for a `RecognitionListener`, which is what dictation uses,
 * and `RecognizerIntent.EXTRA_RESULTS` for the activity result of the system's speech dialog. Until
 * 2026-12-22 dictation read the second one, so every transcript came back null and every session,
 * however well it was heard, ended in "Didn't catch that".
 *
 * The names are literals so this stays pure Kotlin and testable without a device; both are
 * API-stable public constants.
 */
object RecognitionTranscript {

    /** `android.speech.SpeechRecognizer.RESULTS_RECOGNITION`. */
    const val LISTENER_RESULTS = "results_recognition"

    /** `android.speech.RecognizerIntent.EXTRA_RESULTS`, for a service that fills in the wrong one. */
    const val ACTIVITY_RESULTS = "android.speech.extra.RESULTS"

    /** The best candidate, or null when there is none. [read] returns the list stored under a name. */
    fun best(read: (String) -> List<String?>?): String? =
        firstText(read(LISTENER_RESULTS)) ?: firstText(read(ACTIVITY_RESULTS))

    private fun firstText(candidates: List<String?>?): String? =
        candidates?.firstOrNull { !it.isNullOrBlank() }
}
