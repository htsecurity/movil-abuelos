package org.abueloos.os;

import java.util.ArrayDeque;

/**
 * The tones of the call keypad, one after another. A phone that was stuck hands over several digits together,
 * and a tone that cuts the one before leaves it too short for the bank's menu to hear: each one lasts
 * TONE_MS, with a silence after it so that two equal digits are two. Main thread only.
 */
final class KeypadTones {
    static final long TONE_MS = 200L;
    static final long SILENCE_MS = 100L;

    /** The call that hears them. */
    interface Line {
        void start(char digit);

        void stop();
    }

    interface Clock {
        void after(long ms, Runnable next);

        void forget(Runnable next);
    }

    private final Line line;
    private final Clock clock;
    private final ArrayDeque<Character> waiting = new ArrayDeque<>();
    private final Runnable next = this::next;
    private boolean busy;
    private boolean sounding;

    KeypadTones(Line line, Clock clock) {
        this.line = line;
        this.clock = clock;
    }

    void add(char digit) {
        waiting.add(digit);
        if (busy) return;
        busy = true;
        next();
    }

    private void next() {
        if (sounding) {
            sounding = false;
            line.stop();
            clock.after(SILENCE_MS, next);
            return;
        }
        Character digit = waiting.poll();
        busy = digit != null;
        if (!busy) return;
        sounding = true;
        line.start(digit);
        clock.after(TONE_MS, next);
    }

    /** Hang-up, another call or another screen: the tone stops now and those that waited are not sent. */
    void clear() {
        waiting.clear();
        clock.forget(next);
        busy = false;
        if (!sounding) return;
        sounding = false;
        line.stop();
    }
}
