package tribixbite.cleverkeys.voice;

import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.RemoteException;
import android.speech.RecognitionService;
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

    public static final String HEARD = "hello from the recogniser";

    private final Handler main = new Handler(Looper.getMainLooper());

    private static Bundle transcript(String text) {
        Bundle bundle = new Bundle();
        bundle.putStringArrayList(
            SpeechRecognizer.RESULTS_RECOGNITION, new ArrayList<>(Collections.singletonList(text)));
        return bundle;
    }

    @Override
    protected void onStartListening(Intent intent, final Callback listener) {
        main.postDelayed(new Runnable() {
            @Override
            public void run() {
                try {
                    listener.readyForSpeech(new Bundle());
                    listener.partialResults(transcript("hello"));
                    listener.results(transcript(HEARD));
                } catch (RemoteException e) {
                    throw new IllegalStateException(e);
                }
            }
        }, 200);
    }

    @Override
    protected void onCancel(Callback listener) {}

    @Override
    protected void onStopListening(Callback listener) {}
}
