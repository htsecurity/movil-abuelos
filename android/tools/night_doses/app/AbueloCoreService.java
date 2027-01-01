package org.abueloos.os;

import android.content.Context;

public final class AbueloCoreService {
    static void startWhenFree(Context c, Runnable done) {
        done.run();
    }

    static void enforceSafeState(Context c, String reason) {}

    static int currentBatteryPercent(Context c) {
        return 50;
    }

    static boolean isCharging(Context c) {
        return false;
    }
}
