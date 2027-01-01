package org.abueloos.os;

/**
 * The countdown before a call (URGENCIA, PREGUNTAR), without Android types
 * (tools/countdown_rules_selftest.sh): the mark that says a call is on its way, the count itself,
 * who ended it, and the note «not called» with what Home does with it. Sheet and Home only obey.
 */
final class CountdownRules {
    /** A call just placed counts for this long at most while Telecom does not show it yet. */
    static final long PLACED_MAX_MS = 10_000L;
    /** A system dialog or a heads-up that takes the focus for less than this never ends the count. */
    static final long FOCUS_GRACE_MS = 1_000L;
    /** With the key of 112 in front of her in PREGUNTAR, a medicine waits for this long at most. */
    static final long HELP_KEYS_MS = 120_000L;
    /** The note «not called» is of no use after this. */
    static final long NOT_CALLED_MS = 120_000L;
    /** The home key that brings Home may reach it a moment after its sheet: within this she has not seen it. */
    static final long SEEN_MS = 2_000L;
    /** While the note is owed, Home looks at it again this often. */
    static final long NOT_CALLED_WATCH_MS = 1_000L;
    /** After the home key on another screen, Home comes to the front within this. */
    static final long HOME_SETTLE_MS = 700L;
    /** Added to the longest count possible for the limit of its mark. */
    private static final long MARK_MARGIN_MS = 5_000L;

    /** What ended a countdown that did not reach the call. */
    enum Cut {
        /** A call rings or is active: nothing is said over it. */
        CALL,
        /** Her own doing: the home key or the power key. «Vale, no llamo.» */
        HER,
        /** Another screen, a window over this one, or this screen made again: the call is still owed. «No he llamado.» */
        OTHER
    }

    /** What Sheet does after each step of the count. */
    enum Step { NOTHING, SAY_NUMBER, CALL, CUT }

    /**
     * Where the countdown that was cut had been asked for: it says the sentence and the key of the note. ASK_112 is the
     * 112 of PREGUNTAR after two misses: she did not ask for it by voice, so PREGUNTAR opens with its key again.
     */
    enum From { URGENT, ASK, ASK_112 }

    /** What Home does with the sheet of the note. */
    enum Do { NOTHING, SHOW, HIDE }

    private CountdownRules() {}

    static Cut cut(boolean inCall, boolean screenOn, boolean wentHome) {
        if (inCall) return Cut.CALL;
        return !screenOn || wentHome ? Cut.HER : Cut.OTHER;
    }

    /**
     * One countdown: the warning, then the numbers, until the call, her NO LLAMAR or a cut. Once it
     * is over nothing starts it again, and its reason is given once. Main thread; times are uptime.
     */
    static final class Count {
        private int left;
        private boolean counting;
        private boolean over;
        private boolean told;
        /** When the window lost the focus, 0 while it has it. */
        private long lostAt;
        private boolean wentHome;

        Count(int seconds) {
            left = Math.max(1, seconds);
        }

        int left() {
            return left;
        }

        /** The limit of its mark: longer than the warning and all its numbers can last. */
        long markMs(long warningMaxMs, long stepMs) {
            return warningMaxMs + left * stepMs + MARK_MARGIN_MS;
        }

        void focus(boolean has, long now) {
            if (has) lostAt = 0L;
            else if (lostAt == 0L) lostAt = now;
        }

        /** The warning has been said, or takes too long. away: the screen or its sheet is gone. */
        Step startNumbers(boolean away, boolean inCall, long now) {
            if (over || counting) return Step.NOTHING;
            if (lost(away, inCall, now)) return Step.CUT;
            counting = true;
            return Step.SAY_NUMBER;
        }

        /** A number has had its time. */
        Step tick(boolean away, boolean inCall, long now) {
            if (over || !counting) return Step.NOTHING;
            if (lost(away, inCall, now)) return Step.CUT;
            left--;
            if (left > 0) return Step.SAY_NUMBER;
            over = true;
            told = true;
            return Step.CALL;
        }

        private boolean lost(boolean away, boolean inCall, long now) {
            over = away || inCall || (lostAt > 0L && now - lostAt >= FOCUS_GRACE_MS);
            return over;
        }

        /** NO LLAMAR, or back. False when it was over already. */
        boolean cancelByHer() {
            if (over) return false;
            over = true;
            told = true;
            return true;
        }

        /** The screen is no longer in front: over at once, its reason a moment later. */
        boolean leave() {
            if (over) return false;
            over = true;
            return true;
        }

        /** Home in front right after leaving is the home key. False when that says nothing new. */
        boolean homeInFront() {
            if (!over || told) return false;
            wentHome = true;
            return true;
        }

        /** Whose doing the cut was; null when it has been told already. */
        Cut settle(boolean inCall, boolean screenOn) {
            if (!over || told) return null;
            told = true;
            return cut(inCall, screenOn, wentHome);
        }
    }

    /**
     * The note «not called»: something that was not her cut the count, and Home shows it until she
     * presses a key of its sheet, a new countdown or call begins, or NOT_CALLED_MS go by. It is not
     * Home's own, so it outlives a Home made again. Times are elapsedRealtime.
     */
    static final class NotCalled {
        private From from;
        private long since;
        private long shownAt;

        synchronized void write(From who, long now) {
            from = who;
            since = now;
        }

        /** A key of its sheet, a new countdown, or a call she placed. */
        synchronized void answered() {
            from = null;
        }

        /** The home key answers only if she had the sheet in front of her. frontSince: Home's, 0 = it was behind. */
        synchronized void homeKey(boolean sheetUp, long frontSince, long now) {
            if (sheetUp && frontSince > 0L && now - Math.max(frontSince, shownAt) >= SEEN_MS) from = null;
        }

        /** The countdown it is about, or null when there is nothing to show. */
        synchronized From owed(long now) {
            return from != null && now - since < NOT_CALLED_MS ? from : null;
        }

        /** Home is in front. Never over a call or a countdown, and it waits for a medicine to be answered. */
        synchronized Do next(boolean sheetUp, boolean callOnItsWay, boolean medicine, long now) {
            if (callOnItsWay || owed(now) == null) return sheetUp ? Do.HIDE : Do.NOTHING;
            if (sheetUp || medicine) return Do.NOTHING;
            shownAt = now;
            return Do.SHOW;
        }
    }

    /**
     * A call she asked for that Telecom does not show yet: a countdown is running, or its call was
     * just placed. Both have a time limit, so the mark never stays on whatever happens to the
     * screen. Read from any thread; times are elapsedRealtime.
     */
    static final class Mark {
        private Object countdown;
        private long countdownUntil;
        private long placedUntil;

        synchronized void countdownStarted(Object who, long now, long maxMs) {
            countdown = who;
            countdownUntil = now + maxMs;
        }

        synchronized void countdownEnded(Object who) {
            if (countdown == who) countdown = null;
        }

        synchronized void placed(long now) {
            placedUntil = now + PLACED_MAX_MS;
        }

        /** The call placed has come and gone. */
        synchronized void arrived() {
            placedUntil = 0L;
        }

        synchronized boolean on(long now) {
            return now < placedUntil || (countdown != null && now < countdownUntil);
        }
    }
}
