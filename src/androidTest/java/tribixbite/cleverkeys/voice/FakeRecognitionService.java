package tribixbite.cleverkeys.voice;

import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.RemoteException;
import android.speech.RecognitionService;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import java.util.ArrayList;
import java.util.Collections;

/**
 * A speech recogniser that hears the same sentence every time. The emulator has none, so nothing had
 * ever checked that dictation types what a recogniser returns (it did not, until 2026-12-22).
 *
 * Java, like the activities beside it: it runs in the test package's own process, which has no
 * Kotlin runtime.
 */
public class FakeRecognitionService extends RecognitionService {

    /** Asked for this language, it hears nothing, and says so when the session is stopped. */
    public static final String SILENT_LANGUAGE = "la";

    /** Asked for this language, it delivers two phrases across separate utterances then silence. */
    public static final String MULTI_LANGUAGE = "eo";

    public static final String HEARD = "hello from the recogniser";
    public static final String MULTI_FIRST = "first two words";
    public static final String MULTI_SECOND = "then the rest";

    private final Handler main = new Handler(Looper.getMainLooper());
    private boolean singleDelivered = false;
    private int multiStep = 0;

    private static Bundle transcript(String text) {
        Bundle bundle = new Bundle();
        bundle.putStringArrayList(
            SpeechRecognizer.RESULTS_RECOGNITION, new ArrayList<>(Collections.singletonList(text)));
        return bundle;
    }

    @Override
    protected void onStartListening(Intent intent, final Callback listener) {
        String language = intent.getStringExtra(RecognizerIntent.EXTRA_LANGUAGE);
        if (language != null && language.startsWith(SILENT_LANGUAGE)) return;
        if (language != null && language.startsWith(MULTI_LANGUAGE)) {
            final int step = multiStep;
            if (step == 0) {
                multiStep = 1;
                deliverUtterance(listener, MULTI_FIRST);
            } else if (step == 1) {
                multiStep = 2;
                deliverUtterance(listener, MULTI_SECOND);
            } else {
                multiStep = 0;
                deliverNoMatch(listener);
            }
            return;
        }
        if (!singleDelivered) {
            singleDelivered = true;
            deliverUtterance(listener, HEARD);
        } else {
            singleDelivered = false;
            deliverNoMatch(listener);
        }
    }

    private void deliverUtterance(final Callback listener, final String text) {
        main.postDelayed(new Runnable() {
            @Override
            public void run() {
                try {
                    listener.readyForSpeech(new Bundle());
                    listener.partialResults(transcript("hello"));
                    listener.results(transcript(text));
                } catch (RemoteException e) {
                    throw new IllegalStateException(e);
                }
            }
        }, 200);
    }

    private void deliverNoMatch(final Callback listener) {
        main.postDelayed(new Runnable() {
            @Override
            public void run() {
                try {
                    listener.error(SpeechRecognizer.ERROR_NO_MATCH);
                } catch (RemoteException e) {
                    throw new IllegalStateException(e);
                }
            }
        }, 100);
    }

    @Override
    protected void onCancel(Callback listener) {}

    @Override
    protected void onStopListening(Callback listener) {
        try {
            listener.error(SpeechRecognizer.ERROR_NO_MATCH);
        } catch (RemoteException e) {
            throw new IllegalStateException(e);
        }
    }
}
