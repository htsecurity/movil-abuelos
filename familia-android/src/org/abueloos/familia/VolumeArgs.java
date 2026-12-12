package org.abueloos.familia;

import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The args text of a "set_volume" order (docs/REMOTE_ORDERS.md §3): exactly
 * {"ring":R,"call":C,"media":M}, keys in that order, no spaces, each value a multiple of 10 between
 * its floor and 100. It is signed byte for byte, so it is built with a fixed format and never with
 * a JSON library. Pure Java (no android.*), so tools/VolumeArgsSelfTest.java runs it on a plain JVM.
 */
final class VolumeArgs {
    private VolumeArgs() {}

    static final String KIND = "set_volume";
    static final int MAX = 100;
    static final int STEP = 10;

    /** The three groups of sounds of his phone. */
    static final int RING = 0;
    static final int CALL = 1;
    static final int MEDIA = 2;
    static final int GROUPS = 3;

    /** Lowest level of each group: below it he could stop hearing calls or the radio. */
    private static final int[] FLOORS = {30, 30, 10};

    private static final Pattern EXACT = Pattern.compile(
            "\\{\"ring\":(0|[1-9][0-9]{0,2}),\"call\":(0|[1-9][0-9]{0,2}),\"media\":(0|[1-9][0-9]{0,2})\\}");

    static int floor(int group) {
        return FLOORS[group];
    }

    /** Three percents (immutable). */
    static final class Levels {
        final int ring;
        final int call;
        final int media;

        Levels(int ring, int call, int media) {
            this.ring = ring;
            this.call = call;
            this.media = media;
        }

        int get(int group) {
            return group == RING ? ring : group == CALL ? call : media;
        }

        /** A copy with one group changed. */
        Levels with(int group, int value) {
            return new Levels(group == RING ? value : ring, group == CALL ? value : call,
                    group == MEDIA ? value : media);
        }

        boolean isAllMax() {
            return ring == MAX && call == MAX && media == MAX;
        }

        @Override public boolean equals(Object o) {
            if (!(o instanceof Levels)) return false;
            Levels l = (Levels) o;
            return l.ring == ring && l.call == call && l.media == media;
        }

        @Override public int hashCode() {
            return (ring * 1000 + call) * 1000 + media;
        }

        @Override public String toString() {
            return format(this);
        }
    }

    /** What his phone does when the family never set a level: everything at 100. */
    static final Levels DEFAULT = new Levels(MAX, MAX, MAX);

    static boolean validValue(int group, int value) {
        return value >= FLOORS[group] && value <= MAX && value % STEP == 0;
    }

    static boolean valid(Levels l) {
        return l != null && validValue(RING, l.ring) && validValue(CALL, l.call) && validValue(MEDIA, l.media);
    }

    /** The exact args text that is signed and sent. Throws for levels the phone would reject. */
    static String format(Levels l) {
        if (!valid(l)) throw new IllegalArgumentException("volume levels out of range");
        return String.format(Locale.ROOT, "{\"ring\":%d,\"call\":%d,\"media\":%d}", l.ring, l.call, l.media);
    }

    /** Levels of an args text, or null when it is not exactly the format above with valid values. */
    static Levels parse(String args) {
        if (args == null) return null;
        Matcher m = EXACT.matcher(args);
        if (!m.matches()) return null;
        Levels l = new Levels(Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)),
                Integer.parseInt(m.group(3)));
        return valid(l) ? l : null;
    }

    /** value moved by delta steps of 10, kept between the group's floor and 100 on the 10 grid. */
    static int step(int group, int value, int delta) {
        int snapped = Math.round(value / (float) STEP) * STEP;
        int next = snapped + delta * STEP;
        return Math.max(FLOORS[group], Math.min(MAX, next));
    }

    static boolean canLower(int group, int value) {
        return value > FLOORS[group];
    }

    static boolean canRaise(int value) {
        return value < MAX;
    }

    // ------------------------------------------------------------------------------------------
    // Picking from the latest orders (newest first)

    /** One set_volume row as read from the cloud. */
    static final class Row {
        final String status;
        final String args;

        Row(String status, String args) {
            this.status = status;
            this.args = args;
        }
    }

    static boolean isWaiting(String status) {
        return "pending".equals(status) || "running".equals(status);
    }

    /** Index of the newest done row with valid args, or -1 (then his phone is at DEFAULT). */
    static int currentIndex(List<Row> newestFirst) {
        for (int i = 0; i < newestFirst.size(); i++) {
            Row r = newestFirst.get(i);
            if ("done".equals(r.status) && parse(r.args) != null) return i;
        }
        return -1;
    }

    /** 0 when the newest row is still pending or running, else -1. */
    static int waitingIndex(List<Row> newestFirst) {
        return !newestFirst.isEmpty() && isWaiting(newestFirst.get(0).status) ? 0 : -1;
    }

    // ------------------------------------------------------------------------------------------
    // How a waiting or refused order is told to the family

    /** His phone refuses orders older than this (abueloos RemoteSigning.MAX_AGE_MS). */
    static final long ORDER_MAX_AGE_MS = 48L * 60 * 60_000;
    /** How the card follows a fresh order before calling it late. */
    static final long WATCH_MS = 120_000;
    /** How an older phone app answers an order kind it does not know. */
    static final String UNKNOWN_ORDER_PREFIX = "Orden desconocida";
    static final String NEEDS_PHONE_UPDATE = "Su móvil necesita actualizar su app para poder cambiar el volumen.";

    /** The phone's reason for a refused order, or a plain request to update an older phone app. */
    static String failedText(String result) {
        String r = result == null ? "" : result;
        if (r.startsWith(UNKNOWN_ORDER_PREFIX)) return NEEDS_PHONE_UPDATE;
        return "No se pudo: " + (r.isEmpty() ? "su móvil no lo aceptó." : r);
    }

    /** Older than his phone accepts (cloud created_at; a few minutes of clock skew do not matter). */
    static boolean tooOld(long createdAt, long now) {
        return createdAt > 0 && now - createdAt > ORDER_MAX_AGE_MS;
    }

    /**
     * A waiting order is late once the card stopped following it (watchOver). One this card sent
     * goes by that local clock only, so a family phone whose clock runs ahead of the cloud never
     * calls a fresh order late; any other one is also late when its cloud age passed WATCH_MS.
     */
    static boolean isLate(long createdAt, long now, boolean watchOver, boolean sentHere) {
        if (sentHere) return watchOver;
        return watchOver || (createdAt > 0 && now - createdAt > WATCH_MS);
    }

    /** "timbre 70 %, llamadas 100 %, radio y voz 60 %", or "todo al máximo". */
    static String describe(Levels l) {
        if (l.isAllMax()) return "todo al máximo";
        return "timbre " + l.ring + " %, llamadas " + l.call + " %, radio y voz " + l.media + " %";
    }
}
