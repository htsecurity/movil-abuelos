package org.abueloos.os;

/**
 * How many times in a row PREGUNTAR has not understood her, or has heard nothing. She may be asking for help
 * with words it does not know: from the second time on, the screen offers somebody to call.
 */
final class AskMisses {
    /** Two misses further apart than this are not in a row: she has been doing something else. */
    static final long IN_A_ROW_MS = 2 * 60_000L;
    private static final long NONE = -1L;

    /** When the last miss was, or NONE after an answer. */
    private long lastAt = NONE;

    /**
     * @param now a clock that never goes back (SystemClock.elapsedRealtime)
     * @return true from the second miss in a row on
     */
    boolean missed(long now) {
        boolean again = lastAt != NONE && now - lastAt <= IN_A_ROW_MS;
        lastAt = now;
        return again;
    }

    /** She got an answer: the next miss is a first one. */
    void understood() {
        lastAt = NONE;
    }
}
