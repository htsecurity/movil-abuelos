package org.abueloos.os;

import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.util.Log;

import java.util.ArrayList;
import java.util.List;

/**
 * PREGUNTAR: listens with the phone's own speech recognizer (Spanish of Spain, offline when
 * possible), so understanding costs nothing. On Android 13+ the on-device recognizer is tried
 * first; if it fails because the language is missing or it errors, the default one is used.
 * Main thread only (SpeechRecognizer requires it).
 */
final class AskListener {
    /** How a listening turn ended. */
    interface Callback {
        void onPartial(String text);

        /** The recognizer's guesses, best first (never empty). */
        void onHeard(List<String> guesses);

        /** Nothing understood (silence, noise): ask again. */
        void onNotHeard();

        /** No recognizer works on this phone: use the buttons (or another path). */
        void onUnavailable();
    }

    private static final String LANG = "es-ES";
    /** Older people pause mid-sentence: allow a longer silence before ending (hint; some engines ignore it). */
    private static final long END_SILENCE_MS = 2_000L;
    private static final int ERROR_LANGUAGE_NOT_SUPPORTED = 12;
    private static final int ERROR_LANGUAGE_UNAVAILABLE = 13;
    /** lastError(): no speech recognition service on the phone. */
    static final int ERROR_NO_SERVICE = -1;
    /** lastError(): a recognizer threw while starting. */
    static final int ERROR_START_FAILED = -2;

    private final Context context;
    private final Callback callback;
    private SpeechRecognizer recognizer;
    private boolean onDevice;
    private boolean triedDefault;
    /** EXTRA_PREFER_OFFLINE for this turn; dropped once when the offline Spanish pack is missing. */
    private boolean preferOffline = true;
    private boolean listening;
    /** Why the last turn failed: a SpeechRecognizer error, ERROR_NO_SERVICE or ERROR_START_FAILED; 0 = none. */
    private int lastError;
    /** Some attempt of this turn said Spanish is not supported / unavailable (kept across fallbacks). */
    private boolean languageMissing;

    AskListener(Context context, Callback callback) {
        this.context = context;
        this.callback = callback;
    }

    /** True when some speech recognizer is installed and enabled on this phone. */
    static boolean isAvailable(Context c) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && SpeechRecognizer.isOnDeviceRecognitionAvailable(c)) return true;
        return SpeechRecognizer.isRecognitionAvailable(c);
    }

    boolean isListening() {
        return listening;
    }

    /**
     * Why the last turn ended without words (after every fallback): the SpeechRecognizer error
     * code, ERROR_NO_SERVICE or ERROR_START_FAILED; 0 when it has not failed.
     */
    int lastError() {
        return lastError;
    }

    /**
     * True when some attempt of the last turn (the on-device one, or the default one offline) said
     * Spanish is not supported or unavailable, even if a later fallback failed for another reason.
     */
    boolean languageMissingSeen() {
        return languageMissing;
    }

    /** Starts one listening turn; false (and nothing started) when no recognizer works. */
    boolean start() {
        destroy();
        triedDefault = false;
        preferOffline = true;
        lastError = 0;
        languageMissing = false;
        boolean preferDevice = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && SpeechRecognizer.isOnDeviceRecognitionAvailable(context);
        return begin(preferDevice);
    }

    private boolean begin(boolean device) {
        try {
            if (device && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                recognizer = SpeechRecognizer.createOnDeviceSpeechRecognizer(context);
            } else if (SpeechRecognizer.isRecognitionAvailable(context)) {
                recognizer = SpeechRecognizer.createSpeechRecognizer(context);
                triedDefault = true;
            } else {
                lastError = ERROR_NO_SERVICE;
                return false;
            }
            onDevice = device;
            recognizer.setRecognitionListener(new Turn());
            recognizer.startListening(intent(preferOffline));
            listening = true;
            MicBusy.on(this);
            Log.i(AskWeb.TAG, "listening (" + (device ? "on-device" : "default") + " recognizer"
                    + (preferOffline ? ")" : ", online allowed)"));
            return true;
        } catch (RuntimeException e) {
            Log.w(AskWeb.TAG, "recognizer failed to start: " + e.getClass().getSimpleName());
            lastError = ERROR_START_FAILED;
            destroy();
            return !triedDefault && device && begin(false);
        }
    }

    private static Intent intent(boolean preferOffline) {
        return new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, LANG)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, LANG)
                .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, preferOffline)
                .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
                .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, END_SILENCE_MS)
                .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, END_SILENCE_MS);
    }

    /** Ends the turn now and keeps what was heard (the «YA TERMINÉ» button). */
    void finish() {
        if (recognizer != null && listening) recognizer.stopListening();
    }

    /** Stops without an answer and frees the recognizer. */
    void destroy() {
        listening = false;
        MicBusy.off(this);
        if (recognizer == null) return;
        try {
            recognizer.cancel();
            recognizer.destroy();
        } catch (RuntimeException ignored) {
            // already gone
        }
        recognizer = null;
    }

    private static List<String> texts(Bundle b) {
        List<String> out = new ArrayList<>();
        ArrayList<String> r = b == null ? null : b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
        if (r != null) for (String s : r) if (s != null && !s.trim().isEmpty()) out.add(s.trim());
        return out;
    }

    private final class Turn implements RecognitionListener {
        @Override public void onReadyForSpeech(Bundle params) {}
        @Override public void onBeginningOfSpeech() {}
        @Override public void onRmsChanged(float rmsdB) {}
        @Override public void onBufferReceived(byte[] buffer) {}
        @Override public void onEndOfSpeech() {}
        @Override public void onEvent(int eventType, Bundle params) {}

        @Override
        public void onPartialResults(Bundle partial) {
            List<String> t = texts(partial);
            if (!t.isEmpty() && listening) callback.onPartial(t.get(0));
        }

        @Override
        public void onResults(Bundle results) {
            if (!listening) return;
            List<String> t = texts(results);
            destroy();
            if (t.isEmpty()) callback.onNotHeard();
            else callback.onHeard(t);
        }

        @Override
        public void onError(int error) {
            if (!listening) return;
            Log.i(AskWeb.TAG, "recognizer error " + error + (onDevice ? " (on-device)" : ""));
            boolean silence = error == SpeechRecognizer.ERROR_NO_MATCH
                    || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT;
            lastError = error;
            if (error == ERROR_LANGUAGE_NOT_SUPPORTED || error == ERROR_LANGUAGE_UNAVAILABLE) languageMissing = true;
            destroy();
            if (silence) {
                callback.onNotHeard();
            } else if (onDevice && !triedDefault && (error == ERROR_LANGUAGE_NOT_SUPPORTED
                    || error == ERROR_LANGUAGE_UNAVAILABLE || error == SpeechRecognizer.ERROR_CLIENT
                    || error == SpeechRecognizer.ERROR_SERVER)) {
                if (!begin(false)) {
                    // A client or server error stays the reason; the fallback finding nothing does not replace it.
                    if (error == SpeechRecognizer.ERROR_CLIENT || error == SpeechRecognizer.ERROR_SERVER) {
                        lastError = error;
                    }
                    callback.onUnavailable();
                }
            } else if (!onDevice && preferOffline && (error == ERROR_LANGUAGE_NOT_SUPPORTED
                    || error == ERROR_LANGUAGE_UNAVAILABLE)) {
                // No offline Spanish pack: the phone's own online recognizer may still understand her.
                preferOffline = false;
                if (!begin(false)) callback.onUnavailable();
            } else if (error == SpeechRecognizer.ERROR_NETWORK || error == SpeechRecognizer.ERROR_NETWORK_TIMEOUT
                    || error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY) {
                callback.onNotHeard();
            } else {
                callback.onUnavailable();
            }
        }
    }
}
