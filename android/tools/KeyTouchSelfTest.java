package org.abueloos.os;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Two fingers on two keys, a phone that is stuck and hands over everything together, and the way back to a
 * call. touch_times_selftest.sh runs it.
 */
public final class KeyTouchSelfTest {
    private static final long MIN_MS = 55L;
    private static final long GUARD_MS = 350L;
    private static final long HOLD_MS = 4_000L;
    private static int checks;
    private static int failures;

    private KeyTouchSelfTest() {}

    public static void main(String[] args) {
        ownFinger();
        repeats();
        typed();
        afterTouch();
        wayBack();
        System.out.println((failures == 0 ? "KEY TOUCH SELFTEST OK (" : "FAILED (" + failures + " of ") + checks + " checks)");
        if (failures > 0) System.exit(1);
    }

    /** A thumb has rested on another key since 1 000: it never counts for this one. */
    private static void ownFinger() {
        KeyTouch key = new KeyTouch(GUARD_MS);
        key.touched(9_000L);
        check("a brush of 15 ms with a thumb resting elsewhere is no press", !key.stayed(9_015L, MIN_MS));
        check("a press of 120 ms with a thumb resting elsewhere is one", key.stayed(9_120L, MIN_MS));
        key.touched(20_000L);
        check("each touch is measured from its own start", !key.stayed(20_030L, MIN_MS));
        KeyTouch column = new KeyTouch(0L);
        column.touched(9_000L);
        check("a tap on «Dejar de compartir» is not the family's hold", !column.stayed(9_150L, HOLD_MS));
        check("the family's hold is four seconds of that finger", column.stayed(13_000L, HOLD_MS));
    }

    private static void repeats() {
        KeyTouch yes = new KeyTouch(GUARD_MS);
        check("the first press answers", yes.answers(1_000L, 1_000L));
        check("a tremor's second one does not", !yes.answers(1_200L, 1_200L));
        check("a press after the guard answers", yes.answers(1_360L, 1_360L));
        KeyTouch stuck = new KeyTouch(GUARD_MS);
        int said = 0;
        for (long lifted : new long[]{1_000L, 1_600L, 2_200L}) if (stuck.answers(lifted, 3_000L)) said++;
        check("three taps on a stuck SÍ are one, not " + said, said == 1);
        KeyTouch free = new KeyTouch(GUARD_MS);
        free.setGuardMs(0L);
        check("a key without a guard answers every time", free.answers(5L, 5L) && free.answers(5L, 5L));
    }

    /** 600 112 233 while the phone is stuck: all of it arrives at 9 000. */
    private static void typed() {
        KeyTouch[] keys = new KeyTouch[10];
        for (int i = 0; i < keys.length; i++) {
            keys[i] = new KeyTouch(GUARD_MS);
            keys[i].setTyped();
        }
        StringBuilder card = new StringBuilder();
        long lifted = 5_000L;
        for (char c : "000112233".toCharArray()) {
            lifted += 400L;
            if (keys[c - '0'].answers(lifted, 9_000L)) card.append(c);
        }
        check("no digit is lost while the phone is stuck: " + card, "000112233".contentEquals(card));
        check("a tremor on a digit is still one", !keys[3].answers(lifted + 200L, 9_000L));
        check("TalkBack types the same digit again", keys[3].answers(20_000L, 20_000L));
    }

    /** Android's own loop: it hands a touch to the keys under each finger, one after the other. */
    private static void afterTouch() {
        AfterTouch after = new AfterTouch();
        List<String> screen = new ArrayList<>(Arrays.asList("CONTESTAR", "NO CONTESTAR"));
        List<String> order = new ArrayList<>();
        boolean handled = false;
        try {
            handled = after.handOut(() -> {
                for (int i = 0, fingers = 2; i < fingers; i++) {
                    order.add(screen.get(i));
                    if (i == 0) after.run(() -> {
                        screen.clear();
                        order.add("answered");
                    });
                }
                return true;
            });
        } catch (IndexOutOfBoundsException e) {
            order.add("crash");
        }
        check("the screen changes after the last finger: " + order,
                order.equals(Arrays.asList("CONTESTAR", "NO CONTESTAR", "answered")));
        check("what the touch answered is kept", handled);

        List<String> stuck = new ArrayList<>();
        after.handOut(() -> {
            after.run(() -> stuck.add("NO LLAMAR"));
            return true;
        });
        stuck.add("the last second");
        check("NO LLAMAR runs before anything that waited behind the touch", stuck.get(0).equals("NO LLAMAR"));

        List<String> talkBack = new ArrayList<>();
        after.run(() -> talkBack.add("pressed"));
        check("without a touch (TalkBack) it runs at once", talkBack.equals(Collections.singletonList("pressed")));

        List<String> nested = new ArrayList<>();
        after.handOut(() -> {
            after.handOut(() -> {
                after.run(() -> nested.add("action"));
                return true;
            });
            nested.add("outer root");
            return true;
        });
        check("with a root inside another the outer one runs it: " + nested,
                nested.equals(Arrays.asList("outer root", "action")));

        List<String> chained = new ArrayList<>();
        after.handOut(() -> {
            after.run(() -> after.run(() -> chained.add("inner")));
            return false;
        });
        check("an action that presses another key does it at once", chained.size() == 1);
        try {
            after.handOut(() -> {
                throw new IllegalStateException();
            });
        } catch (IllegalStateException expected) {
            after.run(() -> chained.add("later"));
        }
        check("a touch that failed does not hold back the next action", chained.contains("later"));
    }

    private static void wayBack() {
        way("our call", CallReturn.Way.OURS, true, true, true, null);
        way("the end card of ours", CallReturn.Way.OURS, true, false, false, null);
        way("the call has just ended", CallReturn.Way.OURS, false, false, false, null);
        way("112, held by the phone's own app", CallReturn.Way.PHONE_APP, false, true, true, null);
        way("a call of WhatsApp", CallReturn.Way.OTHER_APP, false, true, false, "com.whatsapp");
        way("nobody can tell whose it is", CallReturn.Way.SAY, false, true, false, null);

        app("the only app with calls", "lab.meet", "lab.meet");
        app("two apps: no guess, not even WhatsApp", null, "lab.meet", "com.whatsapp");
        app("no app at all", null);
    }

    private static void way(String what, CallReturn.Way expected, boolean ours, boolean inCall, boolean sim, String app) {
        CallReturn.Way got = CallReturn.way(ours, inCall, sim, app);
        check(what + ": " + got, got == expected);
    }

    private static void app(String what, String expected, String... callApps) {
        String got = CallReturn.app(Arrays.asList(callApps));
        check(what + ": " + got, expected == null ? got == null : expected.equals(got));
    }

    private static void check(String what, boolean ok) {
        checks++;
        if (ok) return;
        failures++;
        System.out.println("FAIL " + what);
    }
}
