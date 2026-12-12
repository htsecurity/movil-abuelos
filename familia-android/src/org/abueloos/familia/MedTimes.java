package org.abueloos.familia;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Rules for one medicine at several times of the day (iPhone MedTimes.swift). Each time is its own
 * elder_reminders row with the same title; her phone rings and confirms each row on its own.
 * Pure Java (no android.*, no org.json): tools/med_times_selftest.sh runs it on a plain JVM.
 * Every list returned is new; inputs are never changed.
 */
final class MedTimes {
    private MedTimes() {}

    /** Most times one medicine can have in all (one row each), counting its rows already there. */
    static final int MAX_TIMES = 6;
    /** A fasting alert's time is the time of the test, so it has exactly one. */
    static final int FASTING_MAX_TIMES = 1;
    /** Time of a new reminder, and of a text that is not a time. */
    static final String DEFAULT_TIME = "09:00";
    /** «Añadir otra hora» suggests this hour first, then the next whole hours that fit. */
    static final int FIRST_EXTRA_HOUR = 12;
    /**
     * Least time between two doses of one medicine. Her phone shows a dose without an alarm from
     * 30 min before to 90 min after its time (abueloos ReminderScheduler CONTEXT_BEFORE_MIN +
     * CONTEXT_AFTER_MIN), so two doses closer than this could come up one right after the other.
     */
    static final int MIN_GAP_MIN = 120;

    private static final int HOURS_PER_DAY = 24;
    private static final int MINUTES_PER_HOUR = 60;
    private static final int MINUTES_PER_DAY = HOURS_PER_DAY * MINUTES_PER_HOUR;
    private static final int DEFAULT_HOUR = 9;
    /** atTimes and ofTimes say «la 01:00» (one o'clock) and «las» for every other hour. */
    private static final int SINGULAR_HOUR = 1;

    /** One quick option of the editor: a meal and its usual time. */
    static final class Meal {
        final String label;
        final String timeHm;

        Meal(String label, String timeHm) {
            this.label = label;
            this.timeHm = timeHm;
        }
    }

    /** The quick options, in the order of the day. Each time can be changed in the editor. */
    static final List<Meal> MEALS = Collections.unmodifiableList(Arrays.asList(
            new Meal("Desayuno", "09:00"),
            new Meal("Comida", "14:00"),
            new Meal("Cena", "21:00")));

    /** What the rules need of a reminder already in the list. */
    static final class Row {
        final String id;
        final String title;
        final String timeHm;

        Row(String id, String title, String timeHm) {
            this.id = id == null ? "" : id;
            this.title = title == null ? "" : title;
            this.timeHm = timeHm == null ? "" : timeHm;
        }
    }

    // ---- Times ---------------------------------------------------------------------------

    /** "HH:mm" → {h, m}; DEFAULT_TIME when the text is not a time. */
    static int[] parse(String hm) {
        int h = DEFAULT_HOUR;
        int m = 0;
        if (hm != null) {
            String[] p = hm.trim().split(":");
            try {
                if (p.length > 0) h = Integer.parseInt(p[0].trim());
                if (p.length > 1) m = Integer.parseInt(p[1].trim());
            } catch (NumberFormatException ignored) {
                h = DEFAULT_HOUR;
                m = 0;
            }
        }
        if (h < 0 || h >= HOURS_PER_DAY) h = DEFAULT_HOUR;
        if (m < 0 || m >= MINUTES_PER_HOUR) m = 0;
        return new int[]{h, m};
    }

    static String format(int h, int m) {
        return String.format(Locale.ROOT, "%02d:%02d", h, m);
    }

    /** Always "HH:mm" (zero-padded, 24 h), so times sort as text: "9:5" → "09:05". */
    static String normalize(String hm) {
        int[] t = parse(hm);
        return format(t[0], t[1]);
    }

    /** Normalized, without repeats, in the order of the day. */
    static List<String> sortedUnique(List<String> times) {
        List<String> out = new ArrayList<>();
        if (times == null) return out;
        for (String t : times) {
            String n = normalize(t);
            if (!out.contains(n)) out.add(n);
        }
        Collections.sort(out);
        return out;
    }

    /** True when the list holds the same time twice ("9:00" and "09:00" count as the same). */
    static boolean hasRepeats(List<String> times) {
        return times != null && sortedUnique(times).size() < times.size();
    }

    /** Whether one more time fits. */
    static boolean canAddTime(int count, boolean fasting) {
        return count < maxTimes(fasting);
    }

    static int maxTimes(boolean fasting) {
        return fasting ? FASTING_MAX_TIMES : MAX_TIMES;
    }

    /** Minutes since midnight of "HH:mm". */
    static int minutesOf(String hm) {
        int[] t = parse(hm);
        return t[0] * MINUTES_PER_HOUR + t[1];
    }

    /** Minutes between two times of the day, the short way round midnight (23:30 to 00:30 = 60). */
    static int gapMinutes(String a, String b) {
        int d = Math.abs(minutesOf(a) - minutesOf(b));
        return Math.min(d, MINUTES_PER_DAY - d);
    }

    /**
     * The first whole hour from FIRST_EXTRA_HOUR on (wrapping at midnight) at least MIN_GAP_MIN
     * from every taken time; when none is, the middle of the longest stretch between two of them.
     */
    static String suggestedExtraTime(List<String> taken) {
        List<String> used = sortedUnique(taken);
        for (int i = 0; i < HOURS_PER_DAY; i++) {
            String t = format((FIRST_EXTRA_HOUR + i) % HOURS_PER_DAY, 0);
            if (farFromAll(t, used)) return t;
        }
        return middleOfLongestGap(used);
    }

    private static boolean farFromAll(String t, List<String> times) {
        for (String o : times) if (gapMinutes(t, o) < MIN_GAP_MIN) return false;
        return true;
    }

    /** Middle of the longest stretch between consecutive times (round midnight too). */
    private static String middleOfLongestGap(List<String> sorted) {
        if (sorted.isEmpty()) return format(FIRST_EXTRA_HOUR, 0);
        int bestStart = 0;
        int bestLength = -1;
        for (int i = 0; i < sorted.size(); i++) {
            int start = minutesOf(sorted.get(i));
            int end = i + 1 < sorted.size() ? minutesOf(sorted.get(i + 1)) : minutesOf(sorted.get(0)) + MINUTES_PER_DAY;
            if (end - start > bestLength) {
                bestLength = end - start;
                bestStart = start;
            }
        }
        int mid = (bestStart + bestLength / 2) % MINUTES_PER_DAY;
        return format(mid / MINUTES_PER_HOUR, mid % MINUTES_PER_HOUR);
    }

    /**
     * Two times, sorted, one of them from mine, that are less than MIN_GAP_MIN apart (the other
     * from mine or from others); empty when there are none. Equal times are left to the repeat
     * and clash checks.
     */
    static List<String> tooClose(List<String> mine, List<String> others) {
        List<String> a = sortedUnique(mine);
        List<String> all = new ArrayList<>(a);
        for (String o : sortedUnique(others)) if (!all.contains(o)) all.add(o);
        Collections.sort(all);
        for (String t : a) {
            for (String o : all) {
                if (o.equals(t)) continue;
                if (gapMinutes(t, o) < MIN_GAP_MIN) {
                    List<String> pair = new ArrayList<>(Arrays.asList(t, o));
                    Collections.sort(pair);
                    return pair;
                }
            }
        }
        return new ArrayList<>();
    }

    // ---- Same medicine -------------------------------------------------------------------

    /**
     * Title compared without case, outer spaces or repeated inner spaces. Any Unicode space counts
     * (a non-breaking space too), as Swift's Character.isWhitespace does on the iPhone.
     */
    static String titleKey(String title) {
        if (title == null) return "";
        StringBuilder b = new StringBuilder();
        boolean gap = false;
        for (int i = 0; i < title.length(); ) {
            int cp = title.codePointAt(i);
            i += Character.charCount(cp);
            if (Character.isWhitespace(cp) || Character.isSpaceChar(cp)) {
                gap = b.length() > 0;
                continue;
            }
            if (gap) b.append(' ');
            gap = false;
            b.appendCodePoint(cp);
        }
        return b.toString().toLowerCase(Locale.ROOT);
    }

    static boolean sameMedicine(String a, String b) {
        String ka = titleKey(a);
        return !ka.isEmpty() && ka.equals(titleKey(b));
    }

    /**
     * The times among `times` at which another row (any id but ignoreId) already has this title,
     * sorted. Saving there would make her phone ring twice for the same dose.
     */
    static List<String> clashes(List<Row> rows, String title, List<String> times, String ignoreId) {
        List<String> wanted = sortedUnique(times);
        List<String> out = new ArrayList<>();
        if (rows == null) return out;
        for (Row r : rows) {
            if (ignoreId != null && ignoreId.equals(r.id)) continue;
            if (!sameMedicine(r.title, title)) continue;
            String t = normalize(r.timeHm);
            if (wanted.contains(t) && !out.contains(t)) out.add(t);
        }
        Collections.sort(out);
        return out;
    }

    /** The times of the other rows (any id but ignoreId) with this title, sorted, without repeats. */
    static List<String> timesOf(List<Row> rows, String title, String ignoreId) {
        List<String> out = new ArrayList<>();
        if (rows == null) return out;
        for (Row r : rows) {
            if (ignoreId != null && ignoreId.equals(r.id)) continue;
            if (sameMedicine(r.title, title)) out.add(r.timeHm);
        }
        return sortedUnique(out);
    }

    /** The row with this id, or null. */
    static Row find(List<Row> rows, String id) {
        if (rows == null || id == null) return null;
        for (Row r : rows) if (r.id.equals(id)) return r;
        return null;
    }

    /** The other times of the same medicine as `row`, sorted, without its own time. */
    static List<String> otherTimes(List<Row> rows, Row row) {
        List<String> out = new ArrayList<>();
        if (rows == null || row == null) return out;
        String own = normalize(row.timeHm);
        for (Row r : rows) {
            if (r.id.equals(row.id) || !sameMedicine(r.title, row.title)) continue;
            String t = normalize(r.timeHm);
            if (!t.equals(own) && !out.contains(t)) out.add(t);
        }
        Collections.sort(out);
        return out;
    }

    /** rows with `row` in place of the one with its id (added when there is none). */
    static List<Row> withRow(List<Row> rows, Row row) {
        List<Row> out = new ArrayList<>();
        boolean replaced = false;
        if (rows != null) {
            for (Row r : rows) {
                if (r.id.equals(row.id)) {
                    out.add(row);
                    replaced = true;
                } else {
                    out.add(r);
                }
            }
        }
        if (!replaced) out.add(row);
        return out;
    }

    // ---- What to tell the family ---------------------------------------------------------

    /**
     * Why these rows cannot be saved, in Spanish, or null when they can. title and times are
     * what the editor holds; ignoreId is the row being edited (null for new rows).
     */
    static String saveProblem(List<Row> rows, String title, List<String> times, boolean fasting, String ignoreId) {
        if (titleKey(title).isEmpty()) return "Escribe qué tiene que tomar.";
        int count = times == null ? 0 : times.size();
        if (count == 0) return "Elige al menos una hora.";
        if (hasRepeats(times)) return "Has puesto dos veces la misma hora. Quita una.";
        if (fasting && count > FASTING_MAX_TIMES) {
            return "Un aviso en ayunas lleva una sola hora: la del análisis. Deja solo esa.";
        }
        if (count > MAX_TIMES) return "Como mucho " + MAX_TIMES + " horas por medicina.";
        List<String> clash = clashes(rows, title, times, ignoreId);
        if (!clash.isEmpty()) {
            return "«" + title.trim() + "» ya suena " + atTimes(clash) + ". Quita esa hora para no avisarle dos veces.";
        }
        List<String> others = timesOf(rows, title, ignoreId);
        if (!fasting && others.size() + count > MAX_TIMES) return tooMany(title, others);
        List<String> close = tooClose(times, others);
        if (!close.isEmpty()) return tooCloseText(title, close);
        return null;
    }

    /**
     * Why an existing row cannot be saved with these fields, or null. Only what the edit itself
     * changes is checked: a row whose title and time stay as they are saves even when another
     * device already left a duplicate or a close time of it.
     */
    static String editProblem(List<Row> rows, String id, String title, String time, boolean fasting) {
        Row before = find(rows, id);
        boolean same = before != null && !titleKey(title).isEmpty()
                && titleKey(before.title).equals(titleKey(title))
                && normalize(before.timeHm).equals(normalize(time));
        if (same) return null;
        return saveProblem(rows, title, Collections.singletonList(time), fasting, id);
    }

    private static String tooMany(String title, List<String> others) {
        return "«" + title.trim() + "» ya suena " + atTimes(others) + ". Como mucho " + MAX_TIMES
                + " horas por medicina.";
    }

    private static String tooCloseText(String title, List<String> pair) {
        return "«" + title.trim() + "» " + atTimes(pair) + " son dos tomas demasiado seguidas. Deja al menos "
                + MIN_GAP_MIN / MINUTES_PER_HOUR + " horas entre una y otra: su móvil enseña cada aviso desde "
                + "media hora antes hasta hora y media después, y se podrían juntar.";
    }

    /** Why `title` cannot be copied to `time`, in Spanish, or null when it can. */
    static String copyProblem(List<Row> rows, String title, String time, boolean fasting) {
        if (fasting) return "Un aviso en ayunas lleva una sola hora: la del análisis. No se copia.";
        List<String> one = Collections.singletonList(normalize(time));
        List<String> clash = clashes(rows, title, one, null);
        if (!clash.isEmpty()) {
            return "«" + title.trim() + "» ya suena " + atTimes(clash) + ". Elige otra hora.";
        }
        List<String> others = timesOf(rows, title, null);
        if (others.size() + 1 > MAX_TIMES) return tooMany(title, others);
        List<String> close = tooClose(one, others);
        if (!close.isEmpty()) return tooCloseText(title, close);
        return null;
    }

    /** "a las 09:00", "a la 01:30", "a las 09:00 y 14:00", "a las 09:00, 14:00 y 21:00". */
    static String atTimes(List<String> times) {
        List<String> t = sortedUnique(times);
        if (t.isEmpty()) return "";
        return (singular(t) ? "a la " : "a las ") + joinTimes(t);
    }

    /** "de las 09:00", "de la 01:30", "de las 14:00 y 21:00". */
    static String ofTimes(List<String> times) {
        List<String> t = sortedUnique(times);
        if (t.isEmpty()) return "";
        return (singular(t) ? "de la " : "de las ") + joinTimes(t);
    }

    private static boolean singular(List<String> sorted) {
        return sorted.size() == 1 && parse(sorted.get(0))[0] == SINGULAR_HOUR;
    }

    /** "09:00", "09:00 y 14:00", "09:00, 14:00 y 21:00". */
    static String joinTimes(List<String> times) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < times.size(); i++) {
            if (i > 0) b.append(i == times.size() - 1 ? " y " : ", ");
            b.append(times.get(i));
        }
        return b.toString();
    }

    /** Caption under a row whose medicine also rings at other times; "" when it does not. */
    static String alsoAtCaption(List<String> otherTimes) {
        if (otherTimes == null || otherTimes.isEmpty()) return "";
        return "También " + atTimes(otherTimes);
    }

    /** What the family reads once the rows are saved, before the cloud part of the message. */
    static String savedWhat(String title, List<String> times) {
        List<String> t = sortedUnique(times);
        if (t.size() == 1) return "Aviso " + ofTimes(t) + " guardado";
        return t.size() + " avisos de «" + title.trim() + "» guardados (" + joinTimes(t) + ")";
    }

    /** What the family reads once a copy is saved, before the cloud part of the message. */
    static String copiedWhat(String time) {
        return "Aviso copiado " + atTimes(Collections.singletonList(time));
    }

    /**
     * The part of the message that says which saved rows the cloud did not take: all of them
     * ("la nube no lo aceptó") or only some ("no llegó a la nube el aviso de las 21:00").
     */
    static String failedPart(List<String> failedTimes, int total) {
        List<String> t = sortedUnique(failedTimes);
        if (t.isEmpty() || t.size() >= total) return "la nube no lo aceptó";
        if (t.size() == 1) return "no llegó a la nube el aviso " + ofTimes(t);
        return "no llegaron a la nube los avisos " + ofTimes(t);
    }
}
