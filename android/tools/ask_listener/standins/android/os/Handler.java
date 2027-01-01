package android.os;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** The main thread: what is owed runs in order, and the clock goes with it. */
public final class Handler {
    private static final class Owed {
        final Runnable what;
        final long at;

        Owed(Runnable what, long at) {
            this.what = what;
            this.at = at;
        }
    }

    private static final List<Owed> OWED = new ArrayList<>();

    public Handler(Looper looper) {}

    public boolean post(Runnable r) {
        return postDelayed(r, 0);
    }

    public boolean postDelayed(Runnable r, long ms) {
        return OWED.add(new Owed(r, SystemClock.now + ms));
    }

    public void removeCallbacks(Runnable r) {
        OWED.removeIf(o -> o.what == r);
    }

    public static void runAll() {
        while (!OWED.isEmpty()) {
            Owed next = OWED.stream().min(Comparator.comparingLong((Owed o) -> o.at)).get();
            OWED.remove(next);
            SystemClock.now = Math.max(SystemClock.now, next.at);
            next.what.run();
        }
    }
}
