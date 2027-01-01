package org.abueloos.os;

import android.app.Activity;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;

/**
 * What ReminderScreen needs around the methods it takes from ReminderActivity (prepare.py): instead
 * of being drawn and heard, it tells NightPhone what it asks her.
 */
abstract class ReminderScreenParts extends Activity {
    final NightPhone phone;
    final Handler main = new Handler(Looper.getMainLooper());
    final Runnable afterChime = () -> {};
    final Runnable watchForCall = () -> {};
    static int onScreen = 0;
    static int alive = 0;
    AbueloStore.ReminderItem item;
    String doseDay;
    boolean done;
    boolean alarmRound;
    long lastAnnounceAt;
    String restoredId;

    ReminderScreenParts(NightPhone phone) {
        super(phone);
        this.phone = phone;
    }

    abstract void present(Intent i);

    abstract void onYes();

    abstract void onLater();

    void build() {}

    boolean playChime() {
        return false;
    }

    void playVoice() {
        phone.asked(item);
    }

    void vibrate() {}

    void stopAudio() {}

    void refreshKeepScreenOn() {}

    void speakInsteadOfSheet(int spokenRes) {}

    static final class Sheet {
        static void confirm(ReminderScreenParts a, int icon, CharSequence title, CharSequence sentence, long ms, Runnable after) {
            after.run();
        }
    }

    /** What the screen leaves for another thread: the internet may take its time. */
    final class Thread {
        private final Runnable work;

        Thread(Runnable work, String name) {
            this.work = work;
        }

        void start() {
            phone.later(phone.slowMs, work);
        }
    }
}
