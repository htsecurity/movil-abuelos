package org.abueloos.os;

import android.content.Context;
import android.media.AudioManager;
import android.os.Bundle;
import android.speech.tts.TextToSpeech;
import android.speech.tts.Voice;
import android.util.Log;

import java.util.Locale;

/**
 * Speaks Spanish aloud with the warmest Spanish voice installed on the phone (Android TextToSpeech).
 */
public final class VoiceSpeaker {
    private static final String TAG = "AbueloVoice";
    private static TextToSpeech tts;
    private static boolean ttsReady = false;
    /** Set by engineFailed; read right after the engine is constructed. */
    private static boolean initFailed = false;
    private static String pendingText = null;
    /** pendingText goes on the alarm stream (a medicine reminder), not on «Radio y voz». */
    private static boolean pendingOnAlarm = false;

    private VoiceSpeaker() {}

    public static synchronized void speak(Context c, String text) {
        speak(c, text, false);
    }

    /**
     * onAlarm: on the alarm stream, which always stays at the top, instead of the media stream
     * that follows the family's «Radio y voz» level (docs/REMOTE_ORDERS.md, set_volume).
     */
    private static synchronized void speak(Context c, String text, boolean onAlarm) {
        if (text == null || text.trim().isEmpty()) return;
        Context app = c.getApplicationContext();
        if (tts == null) {
            pendingText = humanizePhoneNumbersForSpeech(text);
            pendingOnAlarm = onAlarm;
            pendingDone = null;
            AbueloCoreService.enforceSafeState(app, "tts_init");
            initFailed = false;
            TextToSpeech created = new TextToSpeech(app, status -> {
                synchronized (VoiceSpeaker.class) {
                    if (status != TextToSpeech.SUCCESS) {
                        engineFailed(status);
                        return;
                    }
                    if (tts != null) {
                        Locale es = new Locale("es", "ES");
                        tts.setLanguage(es);
                        selectWarmestSpanishVoice(tts);
                        tts.setSpeechRate(0.91f);
                        tts.setPitch(0.98f);
                        ttsReady = true;
                        tts.setOnUtteranceProgressListener(new FocusReleaser(app));
                        if (pendingText != null) {
                            speakNow(app, pendingText, pendingDone, pendingOnAlarm);
                            pendingText = null;
                            pendingDone = null;
                        }
                    }
                }
            });
            // With no engine at all the failure arrives inside the constructor, before the assignment.
            if (initFailed) {
                created.shutdown();
            } else {
                tts = created;
            }
        } else if (ttsReady) {
            AbueloCoreService.enforceSafeState(app, "tts_speak");
            speakNow(app, humanizePhoneNumbersForSpeech(text), null, onAlarm);
        } else {
            pendingText = humanizePhoneNumbersForSpeech(text);
            pendingOnAlarm = onAlarm;
            pendingDone = null;
        }
    }

    /** Cuts the voice now, including a sentence still waiting for the engine to start. */
    public static synchronized void stop() {
        if (tts != null && ttsReady) {
            tts.stop();
        }
        pendingText = null;
        pendingDone = null;
    }

    private static void selectWarmestSpanishVoice(TextToSpeech engine) {
        try {
            if (engine.getVoices() == null) return;
            Voice best = null;
            int bestScore = -1;
            for (Voice v : engine.getVoices()) {
                Locale loc = v.getLocale();
                if (loc != null && "es".equalsIgnoreCase(loc.getLanguage())) {
                    int score = v.getQuality();
                    if ("ES".equalsIgnoreCase(loc.getCountry())) score += 200;
                    if (v.getName().toLowerCase().contains("network")
                            || v.getName().toLowerCase().contains("wavenet")
                            || v.getName().toLowerCase().contains("neural")) {
                        score += 150;
                    }
                    if (score > bestScore) {
                        bestScore = score;
                        best = v;
                    }
                }
            }
            if (best != null) {
                engine.setVoice(best);
            }
        } catch (RuntimeException ignored) {}
    }

    /**
     * The engine did not start: forget the waiting sentence and the engine, so isSpeaking() is
     * false again and the next speak() tries a fresh engine.
     */
    private static void engineFailed(int status) {
        Log.w(TAG, "text-to-speech engine failed to start: " + status);
        initFailed = true;
        pendingText = null;
        pendingDone = null;
        ttsReady = false;
        if (tts != null) {
            try {
                tts.shutdown();
            } catch (RuntimeException e) {
                Log.w(TAG, "engine shutdown failed", e);
            }
            tts = null;
        }
    }

    private static final String[] SPANISH_DIGITS = {
            "cero", "uno", "dos", "tres", "cuatro", "cinco", "seis", "siete", "ocho", "nueve"
    };

    private static final java.util.regex.Pattern PHONE_IN_SPEECH = java.util.regex.Pattern.compile(
            "(?<![0-9:])(?:\\+34[\\s-]*)?([0-9][0-9\\s-]{5,16}[0-9])(?![0-9:])");

    /**
     * Converts any 6..13 digit phone number (e.g. "600 000 001") into natural Spanish blocks of three
     * ("seis cero cero, cero cero cero, cero cero uno") so TTS never says "seiscientos millones...".
     */
    public static String humanizePhoneNumbersForSpeech(String text) {
        if (text == null || text.isEmpty()) return "";
        java.util.regex.Matcher m = PHONE_IN_SPEECH.matcher(text);
        StringBuffer out = new StringBuffer();
        while (m.find()) {
            String digits = m.group(1).replaceAll("[^0-9]", "");
            if (digits.length() == 11 && digits.startsWith("34")) {
                digits = digits.substring(2);
            }
            if (digits.length() >= 6 && digits.length() <= 13) {
                StringBuilder words = new StringBuilder();
                for (int i = 0; i < digits.length(); i++) {
                    int d = digits.charAt(i) - '0';
                    words.append(SPANISH_DIGITS[d]);
                    if (i < digits.length() - 1) {
                        words.append(((i + 1) % 3 == 0) ? ", " : " ");
                    }
                }
                m.appendReplacement(out, java.util.regex.Matcher.quoteReplacement(words.toString()));
            }
        }
        m.appendTail(out);
        return out.toString();
    }

    // --- Audio focus, speech that waits for the end of a call, and "speak, then" ----------------

    /** How long an ambient sentence held during a call may wait; older ones are dropped. */
    public static final long AMBIENT_MAX_WAIT_MS = 120_000L;
    private static final long AMBIENT_POLL_MS = 1_000L;
    private static final android.os.Handler MAIN = new android.os.Handler(android.os.Looper.getMainLooper());
    private static final java.util.Map<String, Runnable> DONE_CALLBACKS = new java.util.HashMap<>();
    private static Runnable pendingDone = null;
    private static String lastUtteranceId = null;
    private static int utteranceSeq = 0;
    private static String ambientText = null;
    private static long ambientQueuedAt = 0L;
    private static Context ambientContext = null;
    private static boolean ambientOnAlarm = false;

    /** Every utterance takes transient focus first, so music ducks instead of talking over her. */
    private static void speakNow(Context app, String spoken, Runnable onDone, boolean onAlarm) {
        utteranceSeq++;
        String id = "abuelo_utt_" + utteranceSeq;
        lastUtteranceId = id;
        if (onDone != null) DONE_CALLBACKS.put(id, onDone);
        AudioFocus.speech(app);
        if (tts.speak(spoken, TextToSpeech.QUEUE_FLUSH, streamParams(onAlarm), id) != TextToSpeech.SUCCESS) {
            // Nothing will be spoken, so no progress callback will ever give the focus back.
            Log.w(TAG, "text-to-speech refused the sentence");
            DONE_CALLBACKS.remove(id);
            lastUtteranceId = null;
            AudioFocus.releaseSpeech(app);
        }
    }

    /** null = the engine's default stream (media); else the alarm stream for this sentence only. */
    private static Bundle streamParams(boolean onAlarm) {
        if (!onAlarm) return null;
        Bundle params = new Bundle();
        params.putInt(TextToSpeech.Engine.KEY_PARAM_STREAM, AudioManager.STREAM_ALARM);
        return params;
    }

    /**
     * Speech nobody asked for with a tap (reminders, notice read-aloud, radio and assistant replies).
     * During a call (and its end card) it waits; once the call screen is done it is spoken, or
     * dropped if it waited longer than AMBIENT_MAX_WAIT_MS. Only the newest waiting sentence is kept.
     */
    public static synchronized void speakAmbient(Context c, String text) {
        speakAmbient(c, text, false);
    }

    /** speakAmbient on the alarm stream: the spoken part of a medicine reminder. */
    public static synchronized void speakAmbientOnAlarm(Context c, String text) {
        speakAmbient(c, text, true);
    }

    private static synchronized void speakAmbient(Context c, String text, boolean onAlarm) {
        if (text == null || text.trim().isEmpty()) return;
        Context app = c.getApplicationContext();
        if (!StatusCenter.isInCall(app) && !InCallActivity.endCardBusy()) {
            speak(app, text, onAlarm);
            return;
        }
        boolean polling = ambientText != null;
        ambientText = text;
        ambientOnAlarm = onAlarm;
        ambientQueuedAt = android.os.SystemClock.uptimeMillis();
        ambientContext = app;
        if (!polling) MAIN.postDelayed(VoiceSpeaker::checkAmbient, AMBIENT_POLL_MS);
    }

    /** True while an ambient sentence is waiting for a call to end. */
    public static synchronized boolean hasWaitingAmbient() {
        return ambientText != null;
    }

    private static synchronized void checkAmbient() {
        if (ambientText == null || ambientContext == null) return;
        if (StatusCenter.callScreenBusy(ambientContext)) { // the call, its end card or its sentence
            MAIN.postDelayed(VoiceSpeaker::checkAmbient, AMBIENT_POLL_MS);
            return;
        }
        String text = ambientText;
        boolean fresh = android.os.SystemClock.uptimeMillis() - ambientQueuedAt <= AMBIENT_MAX_WAIT_MS;
        Context app = ambientContext;
        boolean onAlarm = ambientOnAlarm;
        ambientText = null;
        ambientContext = null;
        if (fresh) speak(app, text, onAlarm);
    }

    /**
     * Speaks like speak(), then runs onDone on the main thread when this sentence finishes.
     * onDone never runs if the sentence is cut short by stop() or by a newer sentence.
     */
    public static synchronized void speakThen(Context c, String text, Runnable onDone) {
        speak(c, text);
        if (onDone == null || text == null || text.trim().isEmpty()) return;
        if (pendingText != null) {
            pendingDone = onDone;
        } else if (lastUtteranceId != null) {
            DONE_CALLBACKS.put(lastUtteranceId, onDone);
        }
    }

    /**
     * speakThen on the alarm stream, which stays at the top: her agenda's notices (docs/AGENDA.md),
     * which, like the medicine reminders, must be heard whatever the «Radio y voz» level is.
     */
    public static synchronized void speakThenOnAlarm(Context c, String text, Runnable onDone) {
        speak(c, text, true);
        if (onDone == null || text == null || text.trim().isEmpty()) return;
        if (pendingText != null) {
            pendingDone = onDone;
        } else if (lastUtteranceId != null) {
            DONE_CALLBACKS.put(lastUtteranceId, onDone);
        }
    }

    /** True while the text-to-speech voice is talking (or about to, once the engine is ready). */
    public static synchronized boolean isSpeaking() {
        if (pendingText != null) return true;
        return tts != null && ttsReady && tts.isSpeaking();
    }

    private static final class FocusReleaser extends android.speech.tts.UtteranceProgressListener {
        private final Context app;

        FocusReleaser(Context app) {
            this.app = app;
        }

        @Override
        public void onStart(String utteranceId) {}

        @Override
        public void onDone(String utteranceId) {
            finished(utteranceId, true);
        }

        @Override
        @Deprecated
        public void onError(String utteranceId) {
            finished(utteranceId, false);
        }

        @Override
        public void onError(String utteranceId, int errorCode) {
            finished(utteranceId, false);
        }

        @Override
        public void onStop(String utteranceId, boolean interrupted) {
            finished(utteranceId, false);
        }

        private void finished(String utteranceId, boolean completed) {
            Runnable done;
            synchronized (VoiceSpeaker.class) {
                done = DONE_CALLBACKS.remove(utteranceId);
                if (utteranceId != null && utteranceId.equals(lastUtteranceId)) {
                    AudioFocus.releaseSpeech(app);
                }
            }
            if (completed && done != null) MAIN.post(done);
        }
    }
}
