package org.abueloos.os;

import org.abueloos.os.CountdownRules.Count;
import org.abueloos.os.CountdownRules.Cut;
import org.abueloos.os.CountdownRules.Do;
import org.abueloos.os.CountdownRules.From;
import org.abueloos.os.CountdownRules.NotCalled;
import org.abueloos.os.CountdownRules.Step;

/** Plain-JVM checks for the countdown before a call: its mark, its steps, who ended it and the note «not called». */
public final class CountdownRulesSelfTest {
    private static int checks;

    public static void main(String[] args) {
        markFollowsTheCountdown();
        markNeverStaysOn();
        markOutlastsTheLongestCount();
        theKeyOf112HasItsTime();
        placedCallCountsUntilItEnds();
        onlyHerOwnCancelIsHers();
        threeNumbersThenTheCall();
        noLlamarNeverCalls();
        aShortLossOfFocusIsNothing();
        aCallOrAGoneScreenCutsIt();
        theReasonIsToldOnce();
        theHomeKeyIsHers();
        theNoteStaysUntilSheAnswers();
        theNoteEndsByItself();
        theNoteCoversNothing();
        somethingInTheMiddleOf112();
        System.out.println("COUNTDOWN SELFTEST OK (" + checks + " checks)");
    }

    private static void markFollowsTheCountdown() {
        CountdownRules.Mark m = new CountdownRules.Mark();
        Object first = new Object();
        Object second = new Object();
        check(!m.on(1_000), "nothing at the start");
        m.countdownStarted(first, 1_000, 18_000);
        check(m.on(1_000) && m.on(18_999), "on while it counts");
        m.countdownStarted(second, 5_000, 18_000);
        m.countdownEnded(first);
        check(m.on(6_000), "an older countdown ending late does not clear the new one");
        m.countdownEnded(second);
        check(!m.on(6_000), "off at once when it ends");
        m.countdownEnded(second);
        check(!m.on(6_000), "ending twice is harmless");
    }

    private static void markNeverStaysOn() {
        CountdownRules.Mark m = new CountdownRules.Mark();
        m.countdownStarted(new Object(), 1_000, 18_000);
        check(!m.on(19_000), "a countdown that never said it ended stops counting by itself");
        m.placed(20_000);
        check(m.on(20_000 + CountdownRules.PLACED_MAX_MS - 1), "placed: up to 10 s");
        check(!m.on(20_000 + CountdownRules.PLACED_MAX_MS), "placed: never longer");
        check(CountdownRules.PLACED_MAX_MS == 10_000L, "10 s");
    }

    private static void markOutlastsTheLongestCount() {
        CountdownRules.Mark m = new CountdownRules.Mark();
        long limit = new Count(3).markMs(10_000, 1_000);
        m.countdownStarted(new Object(), 1_000, limit);
        check(m.on(1_000 + 10_000 + 3_000 + 4_000), "a voice that never reports, three numbers and a slow phone");
        check(!m.on(1_000 + 10_000 + 3_000 + 6_000), "and not much longer");
        check(new Count(5).markMs(10_000, 1_000) == limit + 2_000, "a longer count, a longer mark");
    }

    /** Two minutes for her to reach for 112, and the medicine rings. */
    private static void theKeyOf112HasItsTime() {
        CountdownRules.Mark m = new CountdownRules.Mark();
        Object ask = new Object();
        m.countdownStarted(ask, 1_000L, CountdownRules.HELP_KEYS_MS);
        check(m.on(120_999L), "a medicine waits two minutes for the key of 112");
        check(!m.on(121_000L), "and no more");
        m.countdownStarted(ask, 200_000L, CountdownRules.HELP_KEYS_MS);
        m.countdownEnded(ask);
        check(!m.on(200_001L), "once the key is gone it does not wait");
    }

    private static void placedCallCountsUntilItEnds() {
        CountdownRules.Mark m = new CountdownRules.Mark();
        Object who = new Object();
        m.countdownStarted(who, 1_000, 18_000);
        m.placed(8_000);
        m.countdownEnded(who);
        check(m.on(8_001), "no gap between the last number and the call");
        m.arrived();
        check(!m.on(8_002), "it came and went: a short call leaves nothing behind");
        m.countdownStarted(who, 9_000, 18_000);
        m.arrived();
        check(m.on(9_001), "a call ending does not end the countdown's own mark");
    }

    private static void onlyHerOwnCancelIsHers() {
        check(CountdownRules.cut(true, true, false) == Cut.CALL, "a call rang: silent");
        check(CountdownRules.cut(true, false, true) == Cut.CALL, "a call wins over everything");
        check(CountdownRules.cut(false, false, false) == Cut.HER, "power key");
        check(CountdownRules.cut(false, true, true) == Cut.HER, "home key");
        check(CountdownRules.cut(false, true, false) == Cut.OTHER, "another screen, the focus, a recreated screen");
    }

    private static void threeNumbersThenTheCall() {
        Count c = new Count(3);
        check(c.tick(false, false, 1_000) == Step.NOTHING && c.left() == 3, "no number before the warning is said");
        check(c.startNumbers(false, false, 1_000) == Step.SAY_NUMBER && c.left() == 3, "three");
        check(c.startNumbers(false, false, 1_100) == Step.NOTHING, "the voice and its time limit both report: one count");
        check(c.tick(false, false, 2_000) == Step.SAY_NUMBER && c.left() == 2, "two");
        check(c.tick(false, false, 3_000) == Step.SAY_NUMBER && c.left() == 1, "one");
        check(c.tick(false, false, 4_000) == Step.CALL, "the call");
        check(c.tick(false, false, 5_000) == Step.NOTHING, "one call only");
        check(!c.cancelByHer() && !c.leave() && !c.homeInFront(), "the call screen in front is no cut");
        check(c.settle(false, true) == null, "nothing to tell: the call went out");
        check(new Count(0).left() == 1, "never a call without a number");
    }

    private static void noLlamarNeverCalls() {
        Count c = started();
        check(c.cancelByHer(), "NO LLAMAR in the numbers");
        check(c.tick(false, false, 2_000) == Step.NOTHING, "no number and no call after NO LLAMAR");
        check(!c.cancelByHer(), "said once");
        check(!c.leave() && c.settle(false, true) == null, "nothing more to tell");
        Count w = new Count(3);
        check(w.cancelByHer(), "NO LLAMAR in the warning");
        check(w.startNumbers(false, false, 2_000) == Step.NOTHING, "the numbers never start");
    }

    private static void aShortLossOfFocusIsNothing() {
        Count c = started();
        c.focus(false, 50_000);
        check(c.tick(false, false, 50_000) == Step.SAY_NUMBER, "just lost");
        c.focus(false, 50_900);
        check(c.tick(false, false, 50_999) == Step.SAY_NUMBER, "less than a second");
        c.focus(true, 51_000);
        check(c.tick(false, false, 60_000) == Step.CALL, "it came back");
        Count d = started();
        d.focus(false, 50_000);
        d.focus(false, 50_900);
        check(d.tick(false, false, 51_000) == Step.CUT, "a second since it was first lost");
        check(d.settle(false, true) == Cut.OTHER, "a window over it was not her");
        Count w = new Count(3);
        w.focus(false, 50_000);
        check(w.startNumbers(false, false, 58_000) == Step.CUT, "lost during the warning");
    }

    private static void aCallOrAGoneScreenCutsIt() {
        Count c = started();
        check(c.tick(false, true, 2_000) == Step.CUT, "a call rings in the numbers");
        check(c.settle(true, true) == Cut.CALL, "and nothing is said over it");
        check(c.tick(false, false, 3_000) == Step.NOTHING, "it does not go on after the call");
        check(new Count(3).startNumbers(false, true, 2_000) == Step.CUT, "a call rings in the warning");
        Count gone = started();
        check(gone.tick(true, false, 2_000) == Step.CUT && gone.settle(false, true) == Cut.OTHER, "its screen is gone");
        check(new Count(3).startNumbers(true, false, 2_000) == Step.CUT, "gone in the warning");
    }

    private static void theReasonIsToldOnce() {
        Count c = started();
        check(c.settle(false, true) == null, "nothing to tell while it counts");
        check(c.leave(), "another screen in front");
        check(!c.leave(), "paused, then destroyed: one end");
        check(c.tick(false, false, 2_000) == Step.NOTHING, "over at once, before the reason is known");
        check(!c.cancelByHer(), "over: NO LLAMAR says nothing");
        check(c.settle(false, true) == Cut.OTHER, "the call is still owed");
        check(c.settle(false, true) == null, "told once");
        check(!c.homeInFront(), "Home later on says nothing new");
    }

    private static void theHomeKeyIsHers() {
        Count c = started();
        check(!c.homeInFront(), "Home in front while it counts is where it counts");
        check(c.leave() && c.homeInFront(), "Home right after leaving");
        check(c.settle(false, true) == Cut.HER, "the home key");
        Count p = started();
        check(p.leave() && p.settle(false, false) == Cut.HER, "the power key");
        check(CountdownRules.HOME_SETTLE_MS == 700L, "Home has time to come, and she does not wait for the answer");
    }

    private static void theNoteStaysUntilSheAnswers() {
        NotCalled n = new NotCalled();
        check(n.owed(1_000) == null && n.next(false, false, false, 1_000) == Do.NOTHING, "nothing at the start");
        n.write(From.URGENT, 1_000);
        check(n.next(false, false, false, 1_000) == Do.SHOW, "shown as soon as Home is in front");
        check(n.next(true, false, false, 2_000) == Do.NOTHING, "it stays up, said once");
        check(n.next(false, false, false, 3_000) == Do.SHOW, "a Home made again, or hidden before she saw it, shows it again");
        n.homeKey(true, 0, 9_000);
        n.homeKey(false, 1_000, 9_000);
        check(n.next(false, false, false, 4_000) == Do.SHOW, "the home key on another screen answers nothing");
        check(n.owed(4_000) == From.URGENT, "URGENCIA's sentence and key");
        n.homeKey(true, 3_900, 4_100);
        check(n.owed(4_100) != null, "the home key that brings Home arrives after Home itself");
        n.homeKey(true, 1_000, 5_999);
        check(n.owed(6_000) != null, "Home in front for long, its sheet for less than two seconds");
        n.homeKey(true, 1_000, 6_000);
        check(n.owed(6_000) == null, "the home key with the sheet in front of her");
        n.write(From.ASK, 5_000);
        check(n.owed(5_000) == From.ASK, "PREGUNTAR's sentence and key");
        n.answered();
        check(n.owed(5_000) == null && n.next(false, false, false, 5_000) == Do.NOTHING, "a key of the sheet");
    }

    private static void theNoteEndsByItself() {
        NotCalled n = new NotCalled();
        n.write(From.URGENT, 1_000);
        check(CountdownRules.NOT_CALLED_WATCH_MS == 1_000L, "Home looks again every second");
        check(n.next(false, false, false, 120_999) == Do.SHOW, "two minutes");
        check(n.next(false, false, false, 121_000) == Do.NOTHING, "not later");
        check(n.next(true, false, false, 121_000) == Do.HIDE, "its sheet goes with it");
        n.write(From.URGENT, 130_000);
        check(n.next(false, false, false, 130_000) == Do.SHOW, "another cut, another two minutes");
    }

    private static void theNoteCoversNothing() {
        NotCalled n = new NotCalled();
        n.write(From.URGENT, 1_000);
        check(n.next(false, true, false, 2_000) == Do.NOTHING, "not over a call or a countdown");
        check(n.next(true, true, false, 2_000) == Do.HIDE, "a call takes its place");
        check(n.next(false, false, true, 2_000) == Do.NOTHING, "not over a medicine");
        check(n.next(true, false, true, 2_000) == Do.NOTHING, "already there under the medicine: it stays");
        check(n.next(false, false, false, 3_000) == Do.SHOW, "and after them it is still owed");
    }

    /** The 112 of PREGUNTAR after two misses, with each thing that can come in the middle of its 3, 2, 1. */
    private static void somethingInTheMiddleOf112() {
        CountdownRules.Mark mark = new CountdownRules.Mark();
        Count c = started();
        mark.countdownStarted(c, 1_000, c.markMs(10_000, 1_000));
        check(mark.on(2_000), "a medicine and a video ring wait: a call is on its way");
        check(c.tick(false, false, 2_000) == Step.SAY_NUMBER && c.tick(false, false, 3_000) == Step.SAY_NUMBER
                && c.tick(false, false, 4_000) == Step.CALL, "and 112 is called");

        NotCalled n = new NotCalled();
        Count covered = started();
        check(covered.leave() && covered.settle(false, true) == Cut.OTHER, "a medicine that got in front all the same");
        n.write(From.ASK_112, 2_000);
        check(n.next(false, false, true, 3_000) == Do.NOTHING, "Home does not cover the medicine");
        check(n.next(false, false, false, 9_000) == Do.SHOW && n.owed(9_000) == From.ASK_112,
                "after it, the note still knows that it was 112");
        check(n.next(true, true, false, 10_000) == Do.HIDE, "another count or a call takes its place");
        n.answered();
        check(n.owed(10_000) == null, "and answers it");

        Count video = started();
        check(video.tick(false, true, 2_000) == Step.CUT && video.settle(true, true) == Cut.CALL,
                "a call that rings: nothing is said over it");
        Count home = started();
        check(home.leave() && home.homeInFront() && home.settle(false, true) == Cut.HER, "the home key is a NO LLAMAR");
        Count screen = started();
        check(screen.tick(true, false, 2_000) == Step.CUT && screen.settle(false, true) == Cut.OTHER, "another screen");
    }

    private static Count started() {
        Count c = new Count(3);
        c.startNumbers(false, false, 1_000);
        return c;
    }

    private static void check(boolean ok, String label) {
        checks++;
        if (!ok) throw new AssertionError(label);
    }
}
