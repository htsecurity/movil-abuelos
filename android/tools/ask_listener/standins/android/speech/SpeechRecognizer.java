package android.speech;

import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/** Answers with the attempts a test has written, in order, as the Google app was seen to do. */
public final class SpeechRecognizer {
    public static final String RESULTS_RECOGNITION = "results_recognition";
    public static final int ERROR_NETWORK_TIMEOUT = 1;
    public static final int ERROR_NETWORK = 2;
    public static final int ERROR_SERVER = 4;
    public static final int ERROR_CLIENT = 5;
    public static final int ERROR_SPEECH_TIMEOUT = 6;
    public static final int ERROR_NO_MATCH = 7;
    public static final int ERROR_RECOGNIZER_BUSY = 8;

    /** What one attempt does with the listener. */
    public interface Attempt {
        void run(RecognitionListener listener);
    }

    public static final Deque<Attempt> SCRIPT = new ArrayDeque<>();
    /** «device» or «default», and «offline» or «online», of each attempt. */
    public static final List<String> ASKED = new ArrayList<>();
    public static boolean onDeviceAvailable;
    /** The shortest time from the end of an attempt to the start of the next one. */
    public static long pause;
    private static long closedAt;

    private final String kind;
    private RecognitionListener listener;

    private SpeechRecognizer(String kind) {
        this.kind = kind;
    }

    public static boolean isRecognitionAvailable(Context c) {
        return true;
    }

    public static boolean isOnDeviceRecognitionAvailable(Context c) {
        return onDeviceAvailable;
    }

    public static SpeechRecognizer createSpeechRecognizer(Context c) {
        return new SpeechRecognizer("default");
    }

    public static SpeechRecognizer createOnDeviceSpeechRecognizer(Context c) {
        return new SpeechRecognizer("device");
    }

    public void setRecognitionListener(RecognitionListener l) {
        listener = l;
    }

    public void startListening(Intent i) {
        ASKED.add(kind + " " + ((Boolean) i.extras.get(RecognizerIntent.EXTRA_PREFER_OFFLINE) ? "offline" : "online"));
        Attempt next = SCRIPT.poll();
        if (next == null) throw new AssertionError("one attempt too many: " + ASKED);
        if (closedAt != 0) pause = Math.min(pause, SystemClock.now - closedAt);
        // The callbacks come later, never inside startListening.
        new Handler(Looper.getMainLooper()).post(() -> next.run(listener));
    }

    public static void reset() {
        SCRIPT.clear();
        ASKED.clear();
        pause = Long.MAX_VALUE;
        closedAt = 0;
        onDeviceAvailable = false;
        SystemClock.now += 60_000L;
    }

    public void stopListening() {}

    public void cancel() {}

    public void destroy() {
        closedAt = SystemClock.now;
    }
}
