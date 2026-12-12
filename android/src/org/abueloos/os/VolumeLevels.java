package org.abueloos.os;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The family's minimum volume levels of a set_volume order (docs/REMOTE_ORDERS.md §3): three
 * percents for «Timbre y avisos» (ring), «Llamadas» (call) and «Radio y voz» (media). Plain Java,
 * no Android types, so abueloos/tools/remote_volume_selftest.sh runs it on a plain JVM.
 */
final class VolumeLevels {
    static final int MAX_PCT = 100;
    static final int STEP_PCT = 10;
    static final int RING_FLOOR_PCT = 30;
    static final int CALL_FLOOR_PCT = 30;
    static final int MEDIA_FLOOR_PCT = 10;
    /** Never set by the family (or after a reinstall): every group at the top. */
    static final VolumeLevels DEFAULTS = new VolumeLevels(MAX_PCT, MAX_PCT, MAX_PCT);

    static final String INVALID_PREFIX = "Volumen no válido: ";
    static final String SAVED_WHILE_QUIET =
            "Volumen guardado: se pondrá cuando su móvil deje de estar en silencio.";
    static final String SAVED_FOR_LATER = "Volumen guardado: se pondrá en cuanto su móvil pueda.";

    /** The exact signed text: keys in this order, no spaces, plain decimal numbers. */
    private static final Pattern ARGS = Pattern.compile(
            "\\{\"ring\":([0-9]{1,3}),\"call\":([0-9]{1,3}),\"media\":([0-9]{1,3})\\}");

    final int ring;
    final int call;
    final int media;

    private VolumeLevels(int ring, int call, int media) {
        this.ring = ring;
        this.call = call;
        this.media = media;
    }

    /** The levels, or null when any of them is outside its range or not a multiple of 10. */
    static VolumeLevels of(int ring, int call, int media) {
        boolean ok = problem(ring, RING_FLOOR_PCT, "el timbre") == null
                && problem(call, CALL_FLOOR_PCT, "las llamadas") == null
                && problem(media, MEDIA_FLOOR_PCT, "la radio y voz") == null;
        return ok ? new VolumeLevels(ring, call, media) : null;
    }

    /** Result of reading an order's args: levels, or a Spanish reason for the family. */
    static final class Parsed {
        final VolumeLevels levels;
        final String error;

        private Parsed(VolumeLevels levels, String error) {
            this.levels = levels;
            this.error = error;
        }
    }

    /** Reads the args text exactly as signed; anything but the documented form is refused. */
    static Parsed parse(String args) {
        Matcher m = ARGS.matcher(args == null ? "" : args);
        if (!m.matches()) {
            return new Parsed(null, INVALID_PREFIX + "la orden no tiene la forma esperada.");
        }
        String[] raw = {m.group(1), m.group(2), m.group(3)};
        for (String r : raw) {
            if (r.length() > 1 && r.charAt(0) == '0') {
                return new Parsed(null, INVALID_PREFIX + "la orden no tiene la forma esperada.");
            }
        }
        int ring = Integer.parseInt(raw[0]);
        int call = Integer.parseInt(raw[1]);
        int media = Integer.parseInt(raw[2]);
        String why = firstProblem(ring, call, media);
        return why != null ? new Parsed(null, INVALID_PREFIX + why)
                : new Parsed(new VolumeLevels(ring, call, media), null);
    }

    private static String firstProblem(int ring, int call, int media) {
        String why = problem(ring, RING_FLOOR_PCT, "el timbre");
        if (why == null) why = problem(call, CALL_FLOOR_PCT, "las llamadas");
        if (why == null) why = problem(media, MEDIA_FLOOR_PCT, "la radio y voz");
        return why;
    }

    private static String problem(int pct, int floor, String what) {
        if (pct < floor || pct > MAX_PCT) {
            return what + " tiene que estar entre " + floor + " y " + MAX_PCT + " %.";
        }
        if (pct % STEP_PCT != 0) return what + " va de 10 en 10.";
        return null;
    }

    /** The args text the family apps sign for these levels. */
    String toArgs() {
        return String.format(Locale.ROOT, "{\"ring\":%d,\"call\":%d,\"media\":%d}", ring, call, media);
    }

    /** The done result for the family. */
    String doneSentence() {
        return "Volumen puesto: timbre " + ring + " %, llamadas " + call + " %, radio y voz " + media + " %.";
    }

    /**
     * The done result of a valid order after the phone tried to set it: put now, or saved until
     * quiet mode ends (stillPending and quiet), or saved for the next check (no audio service).
     */
    static String resultSentence(VolumeLevels levels, boolean stillPending, boolean quiet) {
        if (!stillPending) return levels.doneSentence();
        return quiet ? SAVED_WHILE_QUIET : SAVED_FOR_LATER;
    }

    // ---- Setting the streams (AbueloCoreService.enforceSafeState, outside quiet mode) ----

    /** The phone's audio streams, behind an interface so the selftest can use a fake. */
    interface Streams {
        int min(int stream);

        int max(int stream);

        int get(int stream);

        void set(int stream, int index);

        /** A stream refused a read or a change; the others still go on. */
        void failed(int stream, RuntimeException e);
    }

    /** Which streams make up each group (Android's AudioManager.STREAM_* numbers). */
    static final class Groups {
        final int[] alarm;
        final int[] ring;
        final int[] call;
        final int[] media;

        Groups(int[] alarm, int[] ring, int[] call, int[] media) {
            this.alarm = alarm.clone();
            this.ring = ring.clone();
            this.call = call.clone();
            this.media = media.clone();
        }
    }

    /**
     * One volume check. exact (right after a new order): each stream is set to its level once,
     * then a raise-only pass follows, because setting one linked stream (ring, notification,
     * system, DTMF) can pull another below its level. Otherwise only the raise-only pass runs,
     * so a stream she turned up stays up. The alarm always goes to the top.
     */
    static void enforce(Streams streams, Groups groups, VolumeLevels levels, boolean exact) {
        if (exact) applyAll(streams, groups, levels, true);
        applyAll(streams, groups, levels, false);
    }

    private static void applyAll(Streams streams, Groups groups, VolumeLevels levels, boolean exact) {
        applyGroup(streams, groups.alarm, MAX_PCT, false, exact);
        applyGroup(streams, groups.ring, levels.ring, true, exact);
        applyGroup(streams, groups.call, levels.call, false, exact);
        applyGroup(streams, groups.media, levels.media, false, exact);
    }

    private static void applyGroup(Streams streams, int[] group, int pct, boolean neverZero, boolean exact) {
        for (int stream : group) {
            try {
                int target = toIndex(pct, streams.min(stream), streams.max(stream), neverZero);
                int next = indexToSet(streams.get(stream), target, exact);
                if (next >= 0) streams.set(stream, next);
            } catch (RuntimeException e) {
                streams.failed(stream, e);
            }
        }
    }

    /** The index to set a stream to, or -1 to leave it: exact sets the target, else only raises. */
    static int indexToSet(int current, int target, boolean exact) {
        boolean change = exact ? current != target : current < target;
        return change ? target : -1;
    }

    /**
     * Percent to a stream index: ceil(pct * max / 100), clamped to [min, max]. neverZero keeps
     * the index at 1 or more (a ring stream at 0 would switch the phone to silent mode).
     */
    static int toIndex(int pct, int minIndex, int maxIndex, boolean neverZero) {
        if (maxIndex <= 0) return 0;
        int idx = (Math.max(0, pct) * maxIndex + MAX_PCT - 1) / MAX_PCT;
        int low = Math.min(maxIndex, Math.max(minIndex, neverZero ? 1 : 0));
        return Math.max(low, Math.min(maxIndex, idx));
    }
}
