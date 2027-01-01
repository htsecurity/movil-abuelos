package org.abueloos.os;

/**
 * One key and the finger on it. Times are the finger's own (MotionEvent.getEventTime() of what this key
 * receives), never getDownTime(): with two fingers down that is when the first one touched, on another key.
 */
final class KeyTouch {
    private long touchedAt;
    private long answeredAt = Long.MIN_VALUE / 2;
    private long guardMs;
    private boolean typed;

    KeyTouch(long guardMs) {
        this.guardMs = guardMs;
    }

    void setGuardMs(long ms) {
        guardMs = Math.max(0L, ms);
    }

    /** Digits and BORRAR: pressed several times in a row on purpose. */
    void setTyped() {
        typed = true;
    }

    /** This key's own finger arrived. */
    void touched(long eventTime) {
        touchedAt = eventTime;
    }

    /** That finger stayed at least minMs: a press and not the brush of a palm. */
    boolean stayed(long liftedAt, long minMs) {
        return TouchTimes.isPress(touchedAt, liftedAt, minMs);
    }

    /**
     * False for a repeat inside the guard. It counts from when the phone got round to each press, so three
     * impatient taps on a stuck SÍ are one; a typed key counts from the finger, so a
     * slow phone does not swallow a digit. The same digit twice inside the guard is still one.
     */
    boolean answers(long liftedAt, long handledAt) {
        long at = typed ? liftedAt : handledAt;
        if (at - answeredAt < guardMs) return false;
        answeredAt = at;
        return true;
    }
}
