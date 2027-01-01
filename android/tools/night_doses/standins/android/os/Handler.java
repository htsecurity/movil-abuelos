package android.os;

import org.abueloos.os.TestClock;

import java.util.ArrayList;
import java.util.List;

/** One queue for every handler, run by the test's clock (NightPhone). */
public class Handler {
    private static final class Job {
        final Handler owner;
        final Runnable work;
        final long at;

        Job(Handler owner, Runnable work, long at) {
            this.owner = owner;
            this.work = work;
            this.at = at;
        }
    }

    private static final List<Job> JOBS = new ArrayList<>();

    public Handler(Looper looper) {}

    public final boolean postDelayed(Runnable r, long delayMs) {
        JOBS.add(new Job(this, r, TestClock.uptime() + delayMs));
        return true;
    }

    public final void removeCallbacks(Runnable r) {
        JOBS.removeIf(j -> j.owner == this && j.work == r);
    }

    public final void removeCallbacksAndMessages(Object token) {
        JOBS.removeIf(j -> j.owner == this);
    }

    /** When the next one falls due; Long.MAX_VALUE when there is none. */
    public static long next() {
        return JOBS.stream().mapToLong(j -> j.at + TestClock.moved).min().orElse(Long.MAX_VALUE);
    }

    public static void runDue() {
        for (Job j : new ArrayList<>(JOBS)) {
            if (j.at <= TestClock.uptime() && JOBS.remove(j)) j.work.run();
        }
    }

    /** The app is closed: nothing of it is left waiting. */
    public static void forgetAll() {
        JOBS.clear();
    }
}
