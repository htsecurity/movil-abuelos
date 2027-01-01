package org.abueloos.os;

/**
 * When a finger touched, by the finger's own clock (MotionEvent's event times), never by when the phone got
 * round to it: a busy phone hands over the down and the up together, long after both.
 */
final class TouchTimes {
    private TouchTimes() {}

    /** A press and not the brush of a palm: the finger stayed at least minMs. */
    static boolean isPress(long touchedAt, long liftedAt, long minMs) {
        return liftedAt - touchedAt >= minMs;
    }

    /** The lock is on now, or was on when the finger touched: a tap made before the new screen could be read is not hers. */
    static boolean isLocked(long touchedAt, long now, long lockUntil) {
        return now < lockUntil || touchedAt < lockUntil;
    }
}
