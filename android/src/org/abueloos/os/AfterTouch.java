package org.abueloos.os;

import java.util.ArrayDeque;
import java.util.function.BooleanSupplier;

/**
 * What a key does waits until Android has handed the touch to every view under it. An action that rebuilds
 * the screen halfway leaves Android a removed view to deliver a second finger to, and the app dies.
 * It runs right after, before the next touch or timer: View.post() would be late on a stuck screen, and
 * NO LLAMAR would arrive when URGENCIA has already called. Main thread only.
 */
final class AfterTouch {
    private final ArrayDeque<Runnable> waiting = new ArrayDeque<>();
    private boolean handingOut;

    /** Now, when no touch is being handed out (TalkBack, a keyboard, a timer). */
    void run(Runnable action) {
        if (handingOut) waiting.add(action);
        else action.run();
    }

    /** Hands out one touch, then runs what its keys asked for. */
    boolean handOut(BooleanSupplier touch) {
        if (handingOut) return touch.getAsBoolean(); // a root inside another: the outer one runs them
        handingOut = true;
        boolean handled;
        try {
            handled = touch.getAsBoolean();
        } finally {
            handingOut = false;
        }
        for (Runnable action; (action = waiting.poll()) != null; ) action.run();
        return handled;
    }
}
