package org.abueloos.os;

import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.speech.tts.Voice;
import android.util.Log;
import java.io.IOException;
import java.util.Locale;
import java.util.Set;

/** One audible turn at a time. Recorded sentences and offline TTS share focus and cancellation. */
public final class VoiceSpeaker {
    private static final String TAG = "AbueloVoice";
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static TextToSpeech tts;
    private static boolean ready;
    private static long engineVersion;
    private static long version;
    private static Turn current;

    private VoiceSpeaker() {}

    public static synchronized void speak(Context c, String text) {
        begin(c, text, false, null);
    }

    private static void speak(Context c, String text, boolean alarm) {
        begin(c, text, alarm, null);
    }

    public static synchronized void speakThen(Context c, String text, Runnable onDone) {
        begin(c, text, false, onDone);
    }

    public static synchronized void speakThenOnAlarm(Context c, String text, Runnable onDone) {
        begin(c, text, true, onDone);
    }

    private static void begin(Context c, String text, boolean alarm, Runnable done) {
        if (text == null || text.trim().isEmpty()) return;
        stop();
        if (occupied()) return;
        Turn turn = new Turn(c.getApplicationContext(), text, alarm, done);
        current = turn;
        String path = Language.italian() ? null : VoiceBank.find(turn.app.getAssets(), text);
        if (path != null) {
            turn.play(player -> {
                try (AssetFileDescriptor fd = turn.app.getAssets().openFd(path)) {
                    player.setDataSource(fd.getFileDescriptor(), fd.getStartOffset(), fd.getLength());
                }
            });
        } else {
            turn.synthesize();
        }
    }

    private static boolean occupied() {
        CallBell bell = CallBell.instance;
        return MicBusy.now() || CallBell.active || (bell != null && !bell.ring.isEmpty());
    }

    /** Invalidate even completion callbacks posted before the user tapped stop. */
    public static synchronized void stop() {
        version++;
        if (current != null) current.end(false);
    }

    public static synchronized boolean isSpeaking() {
        return current != null;
    }

    /** The turn being said, or -1: a later sentence, or silence, is never mistaken for it. */
    static synchronized long speakingTurn() {
        return current == null ? -1L : current.token;
    }

    private interface Source { void open(MediaPlayer player) throws IOException; }

    /** All state transitions hold the VoiceSpeaker monitor, including callbacks from binder. */
    private static final class Turn {
        final Context app;
        final String text;
        final boolean alarm;
        final Runnable done;
        final long token = version;
        final String id = "turn_" + token;
        final AudioAttributes attributes;
        MediaPlayer player;
        AudioFocusRequest focus;
        boolean speaking;
        final Runnable timeout = () -> {
            synchronized (VoiceSpeaker.class) {
                if (current != this) return;
                if (player != null) fallback(player);
                else {
                    if (!ready) discardEngine();
                    end(false);
                }
            }
        };

        Turn(Context app, String text, boolean alarm, Runnable done) {
            this.app = app;
            this.text = text;
            this.alarm = alarm;
            this.done = done;
            attributes = new AudioAttributes.Builder()
                    .setUsage(alarm ? AudioAttributes.USAGE_ALARM : AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build();
        }

        boolean takeFocus() {
            if (occupied()) return false;
            if (focus != null) return true;
            AudioManager audio = app.getSystemService(AudioManager.class);
            if (audio == null) return false;
            AudioFocusRequest request = new AudioFocusRequest.Builder(
                    AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                    .setAudioAttributes(attributes)
                    .setWillPauseWhenDucked(true)
                    .setOnAudioFocusChangeListener(change -> {
                        synchronized (VoiceSpeaker.class) {
                            if (change < 0 && current == this) end(false);
                        }
                    }, MAIN).build();
            if (audio.requestAudioFocus(request) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return false;
            focus = request;
            return true;
        }

        void play(Source source) {
            try {
                player = new MediaPlayer();
                player.setAudioAttributes(attributes);
                source.open(player);
                player.setOnPreparedListener(mp -> {
                    synchronized (VoiceSpeaker.class) {
                        if (current != this || player != mp) return;
                        MAIN.removeCallbacks(timeout);
                        try {
                            if (!takeFocus()) { end(false); return; }
                            MAIN.postDelayed(timeout, Math.max(10000L, mp.getDuration() + 4000L));
                            mp.start();
                        } catch (RuntimeException failed) { fallback(mp); }
                    }
                });
                player.setOnCompletionListener(mp -> {
                    synchronized (VoiceSpeaker.class) {
                        if (current == this && player == mp) end(true);
                    }
                });
                player.setOnErrorListener((mp, what, extra) -> {
                    synchronized (VoiceSpeaker.class) { fallback(mp); }
                    return true;
                });
                MAIN.postDelayed(timeout, 3000L);
                player.prepareAsync();
            } catch (IOException | RuntimeException failed) { fallback(player); }
        }

        void fallback(MediaPlayer mp) {
            if (current != this || player != mp) return;
            MAIN.removeCallbacks(timeout);
            releasePlayer();
            synthesize();
        }

        void releasePlayer() {
            MediaPlayer old = player;
            player = null;
            if (old != null) try { old.release(); } catch (RuntimeException ignored) {}
        }

        void synthesize() {
            try {
                if (ready) { speakNow(); return; }
                MAIN.postDelayed(timeout, 8000L);
                if (tts == null) {
                    long expected = ++engineVersion;
                    // Defer even synchronous failure until the constructor has returned.
                    tts = new TextToSpeech(app, status -> MAIN.post(() -> initialized(expected, status)));
                }
            } catch (RuntimeException failed) { discardEngine(); end(false); }
        }

        void speakNow() {
            MAIN.removeCallbacks(timeout);
            try {
                if (!offlineForLanguage(tts.getVoice()) && !selectOfflineVoice(tts)) {
                    discardEngine();
                    end(false);
                    return;
                }
                if (!takeFocus()) { end(false); return; }
                tts.setAudioAttributes(attributes);
                Bundle params = new Bundle();
                if (alarm) params.putInt(TextToSpeech.Engine.KEY_PARAM_STREAM, AudioManager.STREAM_ALARM);
                speaking = true;
                MAIN.postDelayed(timeout, Math.max(15000L, 5000L + 250L * text.length()));
                if (tts.speak(humanizePhoneNumbersForSpeech(text), TextToSpeech.QUEUE_FLUSH, params, id)
                        != TextToSpeech.SUCCESS) end(false);
            } catch (RuntimeException failed) { discardEngine(); end(false); }
        }

        void end(boolean complete) {
            if (current != this) return;
            current = null;
            MAIN.removeCallbacks(timeout);
            releasePlayer();
            if (!complete && speaking && tts != null) {
                try { tts.stop(); } catch (RuntimeException ignored) {}
            }
            if (focus != null) AudioFocus.abandon(app, focus);
            if (complete && done != null) MAIN.post(() -> {
                synchronized (VoiceSpeaker.class) {
                    if (version != token || occupied()) return;
                }
                done.run();
            });
        }
    }

    private static synchronized void initialized(long expected, int status) {
        if (expected != engineVersion) return;
        try {
            if (status == TextToSpeech.SUCCESS && selectOfflineVoice(tts)) {
                tts.setSpeechRate(0.91f);
                tts.setPitch(0.98f);
                ready = tts.setOnUtteranceProgressListener(new Progress()) == TextToSpeech.SUCCESS;
            }
        } catch (RuntimeException ignored) { ready = false; }
        if (!ready) {
            Log.w(TAG, "Offline voice unavailable for the selected language");
            discardEngine();
        }
        if (current != null && current.player == null) {
            if (ready) current.speakNow();
            else current.end(false);
        }
    }

    private static void discardEngine() {
        ++engineVersion;
        ready = false;
        if (tts != null) try { tts.shutdown(); } catch (RuntimeException ignored) {}
        tts = null;
    }

    static boolean offlineForLanguage(Voice voice) {
        if (voice == null || voice.getLocale() == null ||
                !Language.locale().getLanguage().equalsIgnoreCase(voice.getLocale().getLanguage()) ||
                voice.isNetworkConnectionRequired()) return false;
        Set<String> features = voice.getFeatures();
        return features == null || !features.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED);
    }

    static boolean selectOfflineVoice(TextToSpeech tts) {
        Set<Voice> voices = tts.getVoices();
        if (voices == null) return offlineForLanguage(tts.getVoice());
        java.util.List<Voice> candidates = new java.util.ArrayList<>();
        for (Voice voice : voices) if (offlineForLanguage(voice)) candidates.add(voice);
        candidates.sort(java.util.Comparator.comparingInt(VoiceSpeaker::score).reversed()
                .thenComparing(Voice::getName));
        for (Voice voice : candidates) {
            if (tts.setVoice(voice) == TextToSpeech.SUCCESS && offlineForLanguage(tts.getVoice())) return true;
        }
        return offlineForLanguage(tts.getVoice());
    }

    private static int score(Voice voice) {
        return (Language.locale().getCountry().equalsIgnoreCase(voice.getLocale().getCountry()) ? 1000 : 0)
                + voice.getQuality() + (voice.getName().toLowerCase(Locale.ROOT).contains("neural") ? 50 : 0);
    }

    private static final class Progress extends UtteranceProgressListener {
        @Override public void onStart(String id) {}
        @Override public void onDone(String id) { finished(id, true); }
        @Override @Deprecated public void onError(String id) { finished(id, false); }
        @Override public void onError(String id, int code) { finished(id, false); }
        @Override public void onStop(String id, boolean cut) { finished(id, false); }
        private void finished(String id, boolean complete) {
            MAIN.post(() -> {
                synchronized (VoiceSpeaker.class) {
                    if (current != null && current.id.equals(id)) {
                        current.speaking = false;
                        current.end(complete);
                    }
                }
            });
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
            String digits = (Language.italian() ? m.group() : m.group(1)).replaceAll("[^0-9]", "");
            if (!Language.italian() && digits.length() == 11 && digits.startsWith("34")) {
                digits = digits.substring(2);
            }
            if (digits.length() >= 6 && digits.length() <= 13) {
                StringBuilder words = new StringBuilder();
                for (int i = 0; i < digits.length(); i++) {
                    int d = digits.charAt(i) - '0';
                    words.append(Language.italian() ? ItalianTime.number(d) : SPANISH_DIGITS[d]);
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
    private static String ambientText = null;
    private static long ambientQueuedAt = 0L;
    private static Context ambientContext = null;
    private static boolean ambientOnAlarm = false;

    /**
     * Speech nobody asked for with a tap (reminders, notice read-aloud, radio and assistant replies).
     * During a call (its countdown and its end card too) it waits; once the call screen is done it is spoken, or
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
        if (!occupied() && !StatusCenter.callOnItsWay(app) && !InCallActivity.endCardBusy()) {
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
        if (occupied() || StatusCenter.callScreenBusy(ambientContext)) { // the call, its end card or its sentence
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
}
