package org.abueloos.os;

/** A press is measured by the finger and not by a busy phone. touch_times_selftest.sh runs it. */
public final class TouchTimesSelfTest {
    private static final long MIN_MS = 55L;
    private static int checks;
    private static int failures;

    private TouchTimesSelfTest() {}

    public static void main(String[] args) {
        check("a finger of 120 ms is a press", TouchTimes.isPress(1_000L, 1_120L, MIN_MS));
        check("exactly the limit is a press", TouchTimes.isPress(1_000L, 1_055L, MIN_MS));
        check("a palm that brushes is not", !TouchTimes.isPress(1_000L, 1_054L, MIN_MS));
        check("a tap during the lock is dropped", TouchTimes.isLocked(1_100L, 1_110L, 1_600L));
        check("a tap during the lock, handed over after it, is dropped", TouchTimes.isLocked(1_100L, 3_000L, 1_600L));
        check("a tap after the lock is hers", !TouchTimes.isLocked(1_600L, 1_600L, 1_600L));
        check("a tap after the lock, handed over late, is hers", !TouchTimes.isLocked(1_700L, 5_000L, 1_600L));
        check("a tap before a lock that starts while it waits is dropped", TouchTimes.isLocked(900L, 1_000L, 1_600L));
        System.out.println((failures == 0 ? "TOUCH TIMES SELFTEST OK (" : "FAILED (" + failures + " of ") + checks + " checks)");
        if (failures > 0) System.exit(1);
    }

    private static void check(String what, boolean ok) {
        checks++;
        if (ok) return;
        failures++;
        System.out.println("FAIL " + what);
    }
}
