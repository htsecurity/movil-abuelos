package android.os;

/** Time moves when the test says so. */
public final class SystemClock {
    public static long now = 1_000L;

    public static long elapsedRealtime() {
        return now;
    }
}
