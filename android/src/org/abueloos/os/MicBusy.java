package org.abueloos.os;

import android.os.SystemClock;

import java.util.IdentityHashMap;
import java.util.Map;

/**
 * Whether a microphone turn is open right now (PREGUNTAR's listener, or any other screen that
 * records her voice), so that nothing else talks over it: her agenda's voice waits (docs/AGENDA.md).
 * A turn left open by mistake stops counting after MAX_TURN_MS.
 */
final class MicBusy {
    /** No listening turn lasts this long; an older mark is a turn whose end was missed. */
    private static final long MAX_TURN_MS = 2 * 60_000L;
    private static final Map<Object, Long> OPEN = new IdentityHashMap<>();

    private MicBusy() {}

    static synchronized void on(Object owner) {
        OPEN.put(owner, SystemClock.elapsedRealtime());
    }

    static synchronized void off(Object owner) {
        OPEN.remove(owner);
    }

    static synchronized boolean now() {
        long t = SystemClock.elapsedRealtime();
        OPEN.values().removeIf(since -> t - since > MAX_TURN_MS);
        return !OPEN.isEmpty();
    }
}
