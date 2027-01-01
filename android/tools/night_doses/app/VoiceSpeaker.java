package org.abueloos.os;

import android.content.Context;

final class VoiceSpeaker {
    static boolean hasWaitingAmbient() {
        return false;
    }

    static boolean isSpeaking() {
        return false;
    }

    static void stop() {}

    static void speak(Context c, String text) {
        ((AskPanelParts) c).phone.heard(text);
    }

    static void speakThen(Context c, String text, Runnable done) {
        speak(c, text);
    }
}
