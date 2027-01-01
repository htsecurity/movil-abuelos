package org.abueloos.os;

import android.content.Context;
import android.os.SystemClock;

public final class StatusCenter {
    static final CountdownRules.NotCalled NOT_CALLED = new CountdownRules.NotCalled();
    private static final CountdownRules.Mark HELP_KEYS = new CountdownRules.Mark();
    /** She is on the phone. */
    static boolean call = false;
    /** The 3, 2, 1 before a call is on the screen. */
    static boolean counting = false;

    static boolean isInCall(Context c) {
        return call;
    }

    static boolean callOnItsWay(Context c) {
        return call || counting;
    }

    static boolean callScreenBusy(Context c) {
        return callOnItsWay(c);
    }

    static void helpKeysShown(Object screen) {
        HELP_KEYS.countdownStarted(screen, SystemClock.elapsedRealtime(), CountdownRules.HELP_KEYS_MS);
    }

    static void helpKeysGone(Object screen) {
        HELP_KEYS.countdownEnded(screen);
    }

    static boolean helpKeysUp() {
        return HELP_KEYS.on(SystemClock.elapsedRealtime());
    }

    static void forgetHelpKeys() {
        HELP_KEYS.countdownStarted(null, 0L, 0L);
    }

    static boolean isFamilyMaintenance(Context c) {
        return false;
    }
}
