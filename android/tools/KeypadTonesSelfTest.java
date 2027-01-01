package org.abueloos.os;

/** What the line hears of the call keypad, with a clock that is moved by hand. touch_times_selftest.sh runs it. */
public final class KeypadTonesSelfTest {
    private static int checks;
    private static int failures;

    private final StringBuilder heard = new StringBuilder();
    private long now;
    private long due;
    private Runnable waiting;
    private final KeypadTones tones = new KeypadTones(new KeypadTones.Line() {
        @Override
        public void start(char digit) {
            heard.append(digit).append('@').append(now);
        }

        @Override
        public void stop() {
            heard.append('-').append(now).append(' ');
        }
    }, new KeypadTones.Clock() {
        @Override
        public void after(long ms, Runnable next) {
            if (waiting != null) heard.append("two timers ");
            due = now + ms;
            waiting = next;
        }

        @Override
        public void forget(Runnable next) {
            waiting = null;
        }
    });

    private KeypadTonesSelfTest() {}

    public static void main(String[] args) {
        KeypadTonesSelfTest stuck = new KeypadTonesSelfTest();
        for (char c : "551".toCharArray()) stuck.tones.add(c);
        stuck.until(2_000L);
        stuck.expect("5 5 1 typed on a stuck phone", "5@0-200 5@300-500 1@600-800 ");

        KeypadTonesSelfTest free = new KeypadTonesSelfTest();
        free.tones.add('1');
        free.until(1_000L);
        free.tones.add('2');
        free.until(2_000L);
        free.expect("one digit and later another sound at once", "1@0-200 2@1000-1200 ");

        KeypadTonesSelfTest quick = new KeypadTonesSelfTest();
        quick.tones.add('1');
        quick.until(150L);
        quick.tones.add('2');
        quick.until(210L);
        quick.tones.add('3');
        quick.until(1_000L);
        quick.expect("a digit typed during a tone, and one during the silence", "1@0-200 2@300-500 3@600-800 ");

        KeypadTonesSelfTest hung = new KeypadTonesSelfTest();
        for (char c : "123".toCharArray()) hung.tones.add(c);
        hung.until(100L);
        hung.tones.clear();
        hung.until(1_000L);
        hung.expect("hanging up stops the tone and drops the rest", "1@0-100 ");
        hung.tones.clear();
        hung.tones.add('4');
        hung.until(2_000L);
        hung.expect("and the next call starts clean", "1@0-100 4@1000-1200 ");

        KeypadTonesSelfTest soon = new KeypadTonesSelfTest();
        soon.tones.add('1');
        soon.until(100L);
        soon.tones.clear();
        soon.tones.add('4');
        soon.until(1_000L);
        soon.expect("a digit right after is not cut by the one before", "1@0-100 4@100-300 ");

        KeypadTonesSelfTest silence = new KeypadTonesSelfTest();
        silence.tones.add('1');
        silence.tones.add('2');
        silence.until(250L);
        silence.tones.clear();
        silence.until(1_000L);
        silence.expect("hanging up between two tones", "1@0-200 ");

        System.out.println((failures == 0 ? "KEYPAD TONES SELFTEST OK (" : "FAILED (" + failures + " of ") + checks + " checks)");
        if (failures > 0) System.exit(1);
    }

    private void until(long end) {
        while (waiting != null && due <= end) {
            now = due;
            Runnable next = waiting;
            waiting = null;
            next.run();
        }
        now = end;
    }

    private void expect(String what, String expected) {
        checks++;
        if (heard.toString().equals(expected)) return;
        failures++;
        System.out.println("FAIL " + what + ": " + heard + "not " + expected);
    }
}
