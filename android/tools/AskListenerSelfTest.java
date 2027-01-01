package org.abueloos.os;

import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.speech.SpeechRecognizer;
import android.speech.SpeechRecognizer.Attempt;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * PREGUNTAR's real AskListener against a recognizer that fails as the Google app was seen to fail on
 * Android 10 and 11 without the offline Spanish pack. ask_listener_selftest.sh runs it.
 */
public final class AskListenerSelfTest {
    private static final int NETWORK_TIMEOUT = 1, NETWORK = 2, AUDIO = 3, SERVER = 4, CLIENT = 5, SPEECH_TIMEOUT = 6,
            NO_MATCH = 7, BUSY = 8, PERMISSIONS = 9, NOT_SUPPORTED = 12, UNAVAILABLE = 13;
    private static final String HEARD = "heard qué hora es", NOT_HEARD = "not heard", NO_MIC = "unavailable";
    private static AskListener listener;
    private static String end;
    private static int ready;
    private static int checks;
    private static int failures;

    private AskListenerSelfTest() {}

    public static void main(String[] args) {
        // Android 11, no pack, internet on: Google app 9.91 and 11.13 say 4, 14.3 says 5, 17.11 says 13. Others may differ.
        for (int code : new int[] {SERVER, CLIENT, UNAVAILABLE, NOT_SUPPORTED, NO_MATCH, SPEECH_TIMEOUT, NETWORK, NETWORK_TIMEOUT}) {
            turn("no pack, code " + code + " before the microphone opens", HEARD, "default offline, default online",
                    fails(code, -1, 80), words());
            turn("no pack, code " + code + " just after it opens", HEARD, "default offline, default online",
                    fails(code, 90, 120), words());
        }
        turn("no pack, the Google app wakes up slowly", HEARD, "default offline, default online",
                fails(SERVER, 2_973, 3_000), words());
        turn("no pack, and then she says nothing", NOT_HEARD, "default offline, default online",
                fails(SERVER, -1, 80), fails(SPEECH_TIMEOUT, 60, 5_050));

        // Never a third attempt, and never «no te he oído bien» if it has not listened.
        for (int code : new int[] {SERVER, CLIENT, UNAVAILABLE, NETWORK, NETWORK_TIMEOUT, NO_MATCH}) {
            turn("no pack and no internet, code " + code + " at once", NO_MIC, "default offline, default online",
                    fails(UNAVAILABLE, -1, 30), fails(code, 20, 140));
        }
        turn("the internet goes while it listens", NOT_HEARD, "default offline, default online",
                fails(CLIENT, -1, 10), fails(NETWORK, 30, 5_009));

        // The microphone of the first attempt is still closing: the second one waits, and it is the same turn for her.
        for (int code : new int[] {SERVER, CLIENT, NOT_SUPPORTED, UNAVAILABLE}) {
            turn("the pause, code " + code, HEARD, "default offline, default online", fails(code, 20, 60), words());
            check("the second attempt waits for the microphone, code " + code, "true",
                    String.valueOf(SpeechRecognizer.pause >= 250L && SpeechRecognizer.pause <= 1_000L));
        }
        turn("in the pause it is still listening, and a late word of the first attempt does not count", HEARD,
                "default offline, default online", then(fails(SERVER, -1, 30), 100, l -> {
                    check("still her turn in the pause", "true", String.valueOf(listener.isListening() && MicBusy.now()));
                    ready = 0;
                    l.onReadyForSpeech(null);
                    l.onError(SERVER);
                    listener.finish();
                    check("«te escucho» waits for the second attempt", "0", String.valueOf(ready));
                }), words());
        turn("she leaves in the pause", "", "default offline", then(fails(SERVER, -1, 30), 100, l -> listener.destroy()));

        // With the pack nothing goes to the internet.
        turn("pack: understood", HEARD, "default offline", words());
        turn("pack: a silence", NOT_HEARD, "default offline", fails(SPEECH_TIMEOUT, 60, 5_050));
        turn("pack: a silence, other code", NOT_HEARD, "default offline", fails(NO_MATCH, 20, 5_100));
        turn("pack: words it does not understand", NOT_HEARD, "default offline", speaksAndFails(NO_MATCH, 900));
        turn("pack: it breaks after her words", NO_MIC, "default offline", speaksAndFails(SERVER, 900));
        turn("pack: she ends the turn at once", NOT_HEARD, "default offline", endsAndFails(NO_MATCH));

        // Not a matter of the pack.
        turn("no permission", NO_MIC, "default offline", fails(PERMISSIONS, -1, 3));
        turn("the microphone fails", NO_MIC, "default offline", fails(AUDIO, -1, 3));
        turn("the recognizer is busy", NOT_HEARD, "default offline", fails(BUSY, -1, 3));

        // Android 13 and later: its own recognizer first, as before.
        Build.VERSION.SDK_INT = 34;
        device("own recognizer: understood", HEARD, "device offline", words());
        device("own recognizer: silence", NOT_HEARD, "device offline", fails(NO_MATCH, 20, 5_100));
        device("own recognizer: no match at once", NOT_HEARD, "device offline", fails(NO_MATCH, 20, 100));
        device("own recognizer: network", NOT_HEARD, "device offline", fails(NETWORK, 20, 100));
        device("own recognizer: no language", HEARD, "device offline, default offline", fails(UNAVAILABLE, -1, 50), words());
        device("no language anywhere", HEARD, "device offline, default offline, default online",
                fails(UNAVAILABLE, -1, 50), fails(UNAVAILABLE, -1, 50), words());
        device("own recognizer: no permission", NO_MIC, "device offline", fails(PERMISSIONS, -1, 3));

        System.out.println((failures == 0 ? "ASK LISTENER SELFTEST OK (" : "FAILED (" + failures + " of ") + checks + " checks)");
        if (failures > 0) System.exit(1);
    }

    /** @param openAt ms from the start to the microphone's opening, or -1: it never opens */
    private static Attempt fails(int code, int openAt, int endAt) {
        return l -> {
            long start = SystemClock.now;
            if (openAt >= 0) {
                SystemClock.now = start + openAt;
                l.onReadyForSpeech(null);
            }
            SystemClock.now = start + endAt;
            l.onError(code);
        };
    }

    /** And something else this long after. */
    private static Attempt then(Attempt first, long ms, Attempt later) {
        return l -> {
            first.run(l);
            new Handler(Looper.getMainLooper()).postDelayed(() -> later.run(l), ms);
        };
    }

    private static Attempt words() {
        return l -> {
            l.onReadyForSpeech(null);
            SystemClock.now += 900L;
            l.onBeginningOfSpeech();
            SystemClock.now += 1_500L;
            Bundle said = new Bundle(new ArrayList<>(Arrays.asList("qué hora es", "qué hora")));
            l.onResults(said);
            l.onResults(said); // Google app 11.13 says it twice
        };
    }

    private static Attempt speaksAndFails(int code, int afterMs) {
        return l -> {
            l.onReadyForSpeech(null);
            l.onBeginningOfSpeech();
            SystemClock.now += afterMs;
            l.onError(code);
        };
    }

    private static Attempt endsAndFails(int code) {
        return l -> {
            l.onReadyForSpeech(null);
            SystemClock.now += 200L;
            listener.finish();
            l.onError(code);
        };
    }

    private static void turn(String what, String expectedEnd, String expectedAttempts, Attempt... script) {
        run(what, false, expectedEnd, expectedAttempts, script);
    }

    private static void device(String what, String expectedEnd, String expectedAttempts, Attempt... script) {
        run(what, true, expectedEnd, expectedAttempts, script);
    }

    private static void run(String what, boolean device, String expectedEnd, String expectedAttempts, Attempt... script) {
        SpeechRecognizer.reset();
        SpeechRecognizer.onDeviceAvailable = device;
        SpeechRecognizer.SCRIPT.addAll(Arrays.asList(script));
        end = "";
        listener = new AskListener(null, new AskListener.Callback() {
            @Override
            public void ready() {
                ready++;
            }

            @Override
            public void onPartial(String text) {}

            @Override
            public void onHeard(List<String> guesses) {
                end += "heard " + guesses.get(0);
            }

            @Override
            public void onNotHeard() {
                end += NOT_HEARD;
            }

            @Override
            public void onUnavailable() {
                end += NO_MIC;
            }
        });
        listener.start();
        Handler.runAll();
        String asked = String.join(", ", SpeechRecognizer.ASKED);
        check(what, expectedEnd + " [" + expectedAttempts + "]", end + " [" + asked + "]");
        check(what + ": the turn is over", "false", String.valueOf(listener.isListening() || MicBusy.now()));
    }

    private static void check(String what, String expected, String got) {
        checks++;
        if (expected.equals(got)) return;
        failures++;
        System.out.println("FAIL " + what + ": expected " + expected + ", got " + got);
    }
}
