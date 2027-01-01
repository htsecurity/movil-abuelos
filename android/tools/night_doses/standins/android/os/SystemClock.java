package android.os;

import org.abueloos.os.TestClock;

public final class SystemClock {
    public static long uptimeMillis() {
        return TestClock.uptime();
    }

    public static long elapsedRealtime() {
        return TestClock.uptime();
    }
}
