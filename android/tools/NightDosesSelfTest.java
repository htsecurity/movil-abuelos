package org.abueloos.os;

import android.content.Intent;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TimeZone;
import java.util.function.Consumer;

/**
 * A dose is of the day of its time, whenever it rings or is answered. Whole nights with the app's real
 * alarms, store, sync and reminder screen (tools/night_doses): no dose is skipped, none counts as
 * taken without her yes to it, and none is asked again after it.
 * Run: tools/night_doses_selftest.sh.
 */
public final class NightDosesSelfTest {
    static final long SEC = 1_000L;
    static final long MIN = NightPhone.MIN;
    private static final long DAY = 24 * 60 * MIN;
    private static final int GRACE_MIN = 20;
    static final int ROUND = 1 + Ui.REMINDER_REPEATS;
    static final String EVENING = "2026-12-29";
    static final String MORNING = "2026-12-30";

    private static final Map<String, List<String>> FAILED = new LinkedHashMap<>();
    private static String name = "";
    /** For a copy of the app broken on purpose (night_doses_mutants.py): one case that notices is enough. */
    private static boolean stopAtFirst;
    private static int checks = 0;

    static void check(boolean ok, String what) {
        checks++;
        if (!ok) FAILED.computeIfAbsent(name, n -> new ArrayList<>()).add(what);
    }

    static void same(Object expected, Object got, String what) {
        check(expected.equals(got), what + ": «" + got + "», not «" + expected + "»");
    }

    static void noFaults(NightPhone p, String what) {
        check(p.faults.isEmpty(), what + ": " + p.faults);
    }

    // ---- how she answers ----

    /** The first time she is asked for a dose, this long after. */
    static Consumer<NightPhone> yesAfter(long ms) {
        return p -> {
            if (p.times() == 1) p.in(ms, p::yes);
        };
    }

    private static Consumer<NightPhone> putsItOff(int times) {
        return p -> {
            if (p.times() <= times) p.in(20 * SEC, p::askLater);
            else p.in(10 * SEC, p::yes);
        };
    }

    /** She was asleep: the screen is still there when she gets up. */
    private static final Consumer<NightPhone> IN_THE_MORNING = p -> {
        if (p.times() > 1) return;
        LocalDate day = NightPhone.local(TestClock.now).toLocalDate();
        if (NightPhone.local(TestClock.now).toLocalTime().isAfter(LocalTime.NOON)) day = day.plusDays(1);
        p.at(NightPhone.at(day.atTime(8, 0)), p::yes);
    };

    private static final Map<String, Consumer<NightPhone>> HABITS = new LinkedHashMap<>();

    static {
        HABITS.put("yes at once", yesAfter(10 * SEC));
        HABITS.put("yes in 4 minutes", yesAfter(4 * MIN + 30 * SEC));
        HABITS.put("yes in 15 minutes", yesAfter(15 * MIN + 30 * SEC));
        HABITS.put("puts it off once", putsItOff(1));
        HABITS.put("puts it off three times", putsItOff(3));
        HABITS.put("leaves with the home key once", p -> p.in(20 * SEC, p.times() == 1 ? p::home : p::yes));
        HABITS.put("yes in the morning", IN_THE_MORNING);
        HABITS.put("no answer", p -> {});
    }

    static List<String> hours(String from, int steps, int everyMin) {
        List<String> out = new ArrayList<>();
        LocalTime t = LocalTime.parse(from);
        for (int i = 0; i < steps; i++, t = t.plusMinutes(everyMin)) out.add(t.toString());
        return out;
    }

    /** Syncs every so many minutes until then, when there is a cloud. */
    private static void syncs(NightPhone p, long everyMs, long end) {
        if (p.cloud == null) return;
        for (long t = TestClock.now + 90 * SEC; t < end; t += everyMs) p.at(t, p::sync);
    }

    /** Every one of these days: asked for its dose, and taken when she always answers. */
    private static void everyDay(NightPhone p, String id, LocalDate first, int days, boolean answers, String what) {
        noFaults(p, what);
        for (LocalDate d = first; d.isBefore(first.plusDays(days)); d = d.plusDays(1)) {
            String dose = id + " " + d;
            check(p.asked(dose) > 0, what + ": never asked for " + dose);
            check(p.yeses.contains(dose) == answers, what + ": " + dose + (answers ? " not taken" : " taken with no yes"));
        }
    }

    private static long ring(String day, String hm) {
        return NightPhone.at(LocalDate.parse(day).atTime(LocalTime.parse(hm)).plusMinutes(GRACE_MIN));
    }

    /** The only alarm the phone keeps is that of the dose of that day. */
    private static void nextRing(NightPhone p, String day, String hm, String what) {
        same(NightPhone.time(ring(day, hm)), p.alarms.next() == null ? "none" : NightPhone.time(p.alarms.next().at), what + ": the next ring");
    }

    // ---- the cases ----

    /** Thirty nights in a row, the last night of the year among them. */
    private static void aMonth() {
        for (String hm : List.of("20:00", "22:00", "23:00", "23:30", "23:40", "23:45", "23:55", "00:10", "01:35")) {
            for (Map.Entry<String, Consumer<NightPhone>> h : HABITS.entrySet()) {
                for (boolean cloud : new boolean[]{true, false}) {
                    String what = hm + ", " + h.getKey() + (cloud ? ", with a cloud" : ", no cloud");
                    NightPhone p = new NightPhone("2026-12-10 12:00", cloud, hm + " Gotas");
                    p.habit = h.getValue();
                    long end = NightPhone.at("2027-01-10 12:00");
                    syncs(p, 21 * MIN, end);
                    p.until(end);
                    boolean answers = !h.getKey().equals("no answer");
                    LocalDate first = LocalDate.parse(hm.compareTo("12:00") > 0 ? "2026-12-10" : "2026-12-11");
                    everyDay(p, "m1", first, 30, answers, what);
                    int times = answers ? 1 : ROUND;
                    if (!answers || h.getKey().equals("yes at once")) for (int i = 0; i < 30; i++) same(times, p.asked("m1 " + first.plusDays(i)), what + ": rings");
                }
            }
        }
    }

    /** Every five minutes from 20:00 to 02:00, also the two nights the hour changes. */
    private static void everyHour() {
        for (String night : List.of(EVENING, "2027-03-27", "2027-10-30")) {
            LocalDate first = LocalDate.parse(night);
            for (String hm : hours("20:00", 73, 5)) {
                boolean evening = hm.compareTo("12:00") > 0;
                int i = 0;
                for (Map.Entry<String, Consumer<NightPhone>> h : HABITS.entrySet()) {
                    boolean cloud = i++ % 2 == 0;
                    String what = night + " " + hm + ", " + h.getKey() + (cloud ? ", with a cloud" : ", no cloud");
                    NightPhone p = new NightPhone(night + " 12:00", cloud, hm + " Gotas");
                    p.habit = h.getValue();
                    long end = NightPhone.at(first.plusDays(3).atTime(12, 0));
                    syncs(p, 3 * MIN, NightPhone.at(first.plusDays(1).atTime(3, 0)));
                    p.until(end);
                    everyDay(p, "m1", evening ? first : first.plusDays(1), 3, !h.getKey().equals("no answer"), what);
                }
            }
        }
    }

    /** What may happen to the phone in the middle of it. */
    private static Map<String, Consumer<NightPhone>> disturbances() {
        Map<String, Consumer<NightPhone>> out = new LinkedHashMap<>();
        out.put("a sync", p -> {
            if (p.cloud != null) p.sync();
        });
        out.put("a restart", NightPhone::restart);
        out.put("the clock set again", p -> p.send(Intent.ACTION_TIME_CHANGED));
        out.put("another medicine in the list", p -> edit(p, "m2", "13:00", "Crema"));
        out.put("another name", p -> edit(p, "m1", p.row("m1").timeHm, "Gotas de noche"));
        out.put("somebody else's phone for a moment", p -> {
            if (p.cloud == null) return;
            somebodyElse(p, "pepe");
            somebodyElse(p, NightPhone.HER);
        });
        return out;
    }

    /** The family writes a medicine, in its app or, with no cloud, on the phone. */
    static void edit(NightPhone p, String id, String hm, String title) {
        if (p.cloud != null) {
            p.cloud.family(NightPhone.HER, id, hm, title);
            p.sync();
            return;
        }
        List<AbueloStore.ReminderItem> list = new ArrayList<>();
        AbueloStore.ReminderItem before = p.row(id);
        for (AbueloStore.ReminderItem r : AbueloStore.reminders(p)) if (!r.id.equals(id)) list.add(r);
        list.add(new AbueloStore.ReminderItem(id, hm, title, "", "", false, before == null ? "" : before.confirmedDate));
        p.save(list);
    }

    private static void somebodyElse(NightPhone p, String person) {
        AbueloStore.chooseElder(p, person, "", false);
        p.sync();
    }

    private static void atEachStep(int everyMin, List<String> hours) {
        for (Map.Entry<String, Consumer<NightPhone>> d : disturbances().entrySet()) {
            for (String hm : hours) {
                LocalDate day = LocalDate.parse(hm.compareTo("12:00") > 0 ? EVENING : MORNING);
                long from = NightPhone.at(day.atTime(LocalTime.parse(hm))) - 30 * MIN;
                for (long at = from; at <= from + 210 * MIN; at += everyMin * MIN) {
                    int i = 0;
                    for (Map.Entry<String, Consumer<NightPhone>> h : HABITS.entrySet()) {
                        if (h.getKey().equals("yes in the morning") || h.getKey().equals("no answer")) continue;
                        boolean cloud = i++ % 2 == 0 || d.getKey().contains("sync") || d.getKey().contains("somebody");
                        String what = hm + ", " + h.getKey() + (cloud ? ", with a cloud, " : ", no cloud, ") + d.getKey() + " at " + NightPhone.time(at);
                        NightPhone p = new NightPhone(EVENING + " 12:00", cloud, hm + " Gotas");
                        p.habit = h.getValue();
                        p.at(at, () -> d.getValue().accept(p));
                        p.until("2027-01-01 12:00");
                        noFaults(p, what);
                        for (int n = 0; n < 2; n++) check(p.asked("m1 " + day.plusDays(n)) > 0, what + ": never asked for the dose of " + day.plusDays(n));
                    }
                }
            }
        }
    }

    /** From then on it is somebody else's phone, with a medicine at the same hour. */
    private static void anotherPerson() {
        for (String hm : List.of("22:00", "23:30", "23:45", "00:10")) {
            LocalDate day = LocalDate.parse(hm.compareTo("12:00") > 0 ? EVENING : MORNING);
            long time = NightPhone.at(day.atTime(LocalTime.parse(hm)));
            for (Map.Entry<String, Consumer<NightPhone>> h : HABITS.entrySet()) {
                for (long at = time - 30 * MIN; at <= time + 180 * MIN; at += 10 * MIN) {
                    String what = hm + ", " + h.getKey() + ", another person at " + NightPhone.time(at);
                    NightPhone p = new NightPhone(EVENING + " 12:00", true, hm + " Gotas");
                    p.cloud.family("pepe", "x1", hm, "Jarabe");
                    p.habit = h.getValue();
                    p.at(at, () -> {
                        p.home(); // the family opens FAMILIA on the phone
                        somebodyElse(p, "pepe");
                    });
                    p.until("2027-01-02 12:00");
                    noFaults(p, what);
                    String first = "x1 " + (at < time + GRACE_MIN * MIN ? day : day.plusDays(1));
                    check(p.asked(first) > 0, what + ": never asked for " + first);
                    check(p.asked("x1 " + day.plusDays(1)) > 0, what + ": never asked for the next one");
                    if (h.getKey().equals("no answer")) same("", p.cloud.confirmed("x1"), what + ": the other person's");
                }
            }
        }
    }

    private static void lateAnswer() {
        NightPhone p = new NightPhone(EVENING + " 20:00", true, "23:30 Gotas");
        syncs(p, 3 * MIN, NightPhone.at("2027-01-01 03:00"));
        p.at(NightPhone.at(MORNING + " 00:05"), p::yes);
        p.until(MORNING + " 00:30");
        same(EVENING, p.row("m1").confirmedDate, "a yes at 00:05, on her phone");
        same(EVENING, p.cloud.confirmed("m1"), "a yes at 00:05, for the family");
        p.habit = yesAfter(10 * SEC);
        p.until("2026-12-31 00:30");
        same(MORNING, p.row("m1").confirmedDate, "the next night, on her phone");
        same(MORNING, p.cloud.confirmed("m1"), "the next night, for the family");
        noFaults(p, "a yes at 00:05");
    }

    /** What the family sees does not depend on how long the internet takes. */
    private static void toldLate() {
        NightPhone p = new NightPhone(EVENING + " 20:00", true, "23:00 Gotas");
        p.slowMs = 5 * SEC;
        p.at(NightPhone.at(MORNING + " 00:00") - 2 * SEC, p::yes);
        p.until(MORNING + " 00:01");
        p.sync();
        same(EVENING, p.cloud.confirmed("m1"), "a yes at 23:59:58 told after midnight");
        same(EVENING, p.row("m1").confirmedDate, "the same, on her phone after a sync");
        p.until("2026-12-31 12:00");
        check(p.asked("m1 " + MORNING) > 0, "the dose of the next night was not asked for");

        p = new NightPhone(EVENING + " 20:00", true, "23:30 Gotas");
        p.at(NightPhone.at(MORNING + " 00:05"), p::yes);
        p.until(MORNING + " 00:04");
        p.cloud.online = false;
        p.until(MORNING + " 00:30");
        p.cloud.online = true;
        p.sync();
        same(EVENING, p.row("m1").confirmedDate, "a yes with no internet, after the next sync");
        p.habit = yesAfter(10 * SEC);
        p.until("2026-12-31 00:30");
        same(MORNING, p.cloud.confirmed("m1"), "the night after one with no internet");
        noFaults(p, "a yes with no internet");
    }

    /** A medicine still waiting to be uploaded goes with the day of its yes. */
    private static void uploadedLate() {
        NightPhone p = new NightPhone(EVENING + " 20:00", true);
        p.cloud.online = false;
        AbueloStore.ReminderItem added = AbueloStore.addReminder(p, "23:30", "Gotas", false);
        ReminderScheduler.rescheduleAll(p);
        p.at(NightPhone.at(MORNING + " 00:05"), p::yes);
        p.until(MORNING + " 09:00");
        p.cloud.online = true;
        p.sync();
        same(EVENING, p.cloud.confirmed(added.id), "a medicine uploaded the morning after its yes");
        same(EVENING, p.row(added.id).confirmedDate, "the same, on her phone");
    }

    /** Another phone of hers already has the yes of the next dose: an answer to the older one does not take it away. */
    private static void anotherPhone() {
        NightPhone p = new NightPhone(EVENING + " 08:00", true, "09:00 Gotas");
        p.until(MORNING + " 08:40");
        p.cloud.medicines.get("m1").map().put("confirmed_date", MORNING);
        p.screen.onYes();
        p.sync();
        same(MORNING, p.cloud.confirmed("m1"), "the later yes, for the family");
        same(MORNING, p.row("m1").confirmedDate, "the later yes, on this phone");
        int before = p.asks.size();
        p.until(MORNING + " 12:00");
        same(before, p.asks.size(), "times asked after the yes of the other phone");

        p = new NightPhone(EVENING + " 20:00", true, "23:30 Gotas");
        p.habit = putsItOff(9);
        p.until(MORNING + " 00:01");
        p.cloud.medicines.get("m1").map().put("confirmed_date", EVENING);
        p.sync();
        nextRing(p, MORNING, "23:30", "a put-off dose taken on the other phone");
        before = p.asks.size();
        p.until(MORNING + " 12:00");
        same(before, p.asks.size(), "times asked for a put-off dose taken on the other phone");

        // Yesterday's is still being put off when the other phone already has today's.
        p = new NightPhone(EVENING + " 08:00", true, "09:00 Gotas");
        p.habit = putsItOff(999);
        p.until(MORNING + " 08:50");
        p.cloud.medicines.get("m1").map().put("confirmed_date", MORNING);
        p.sync();
        before = p.asks.size();
        p.until(MORNING + " 12:00");
        same(before, p.asks.size(), "times asked for yesterday's with today's taken on the other phone");
    }

    /** The version before noted neither the day of what was put off nor that of the screen, and used the day of the clock. */
    private static void updatedInTheMiddle() {
        for (String hm : List.of("21:00", "23:00", "23:30", "23:45")) {
            for (int passed = GRACE_MIN + 1; passed <= 150; passed += 2) {
                for (boolean repeats : new boolean[]{true, false}) {
                    LocalDate day = LocalDate.parse(EVENING);
                    long now = NightPhone.at(day.atTime(LocalTime.parse(hm))) + passed * MIN;
                    String what = hm + ", updated at " + NightPhone.time(now) + (repeats ? " while it repeats" : " while it is put off");
                    NightPhone p = new NightPhone(NightPhone.time(now), true, hm + " Gotas");
                    p.alarms.armed.clear();
                    AbueloStore.setSnoozedUntil(p, "m1", now + (repeats ? MIN : 9 * MIN));
                    if (repeats) {
                        p.getSharedPreferences("reminder_repeats", 0).edit()
                                .putString("episode_day_m1", NightPhone.local(now).toLocalDate().toString())
                                .putInt("repeats_m1", 2).putLong("repeat_at_m1", now + MIN).apply();
                    }
                    p.updated();
                    p.habit = yesAfter(10 * SEC);
                    p.until("2027-01-01 12:00");
                    everyDay(p, "m1", day, 2, true, what);
                    if (NightPhone.local(now).toLocalDate().equals(day)) continue;
                    // A screen of the older version, made again by the new one: its intent does not say the day.
                    p = new NightPhone(NightPhone.time(now), true, hm + " Gotas");
                    p.startActivity(new Intent(p, ReminderActivity.class).putExtra(SystemEventReceiver.EXTRA_REMINDER_ID, "m1"));
                    p.yes();
                    same(EVENING, p.row("m1").confirmedDate, what + ", its screen");
                }
            }
        }
    }

    /** The dose of last night is still on the screen, unanswered: the one of the morning rings all the same. */
    private static void theMorningAfter() {
        for (String night : List.of("21:00", "23:30", "23:45")) {
            NightPhone p = new NightPhone(EVENING + " 20:00", true, night + " Gotas", "08:00 Jarabe");
            p.until(MORNING + " 08:20");
            same(1, p.asked("m2 " + MORNING), night + ": times the morning's rang by 08:20");
            p.yes();
            same(MORNING, p.row("m2").confirmedDate, "the morning's");
            same("", p.row("m1").confirmedDate, night + ": the night's, unanswered");
        }
        // The answer to last night's, when the new one is about to begin, is for last night's.
        NightPhone p = new NightPhone(EVENING + " 08:00", true, "09:00 Gotas");
        p.at(NightPhone.at(MORNING + " 08:45"), p::yes);
        p.until(MORNING + " 12:00");
        check(p.asked("m1 " + MORNING) > 0, "yesterday's answered at 08:45, today's was not asked for");
        noFaults(p, "yesterday's answered at 08:45");
        // Put off for so long that the next one's own ring comes: the only alarm is for the new one.
        p = new NightPhone(EVENING + " 08:00", false, "09:00 Gotas");
        p.habit = q -> q.in(20 * SEC, TestClock.now < NightPhone.at(MORNING + " 09:20") ? q::askLater : q::yes);
        p.until("2026-12-31 08:00");
        same(MORNING, p.row("m1").confirmedDate, "put off until the next one rang");
        noFaults(p, "put off until the next one rang");
        check(p.asked("m1 " + EVENING) > 90, "a dose put off all day and all night: " + p.asked("m1 " + EVENING));
        // The same one waits for a call to end when today's could already be offered.
        p = new NightPhone(EVENING + " 08:00", false, "09:00 Gotas");
        p.habit = q -> q.in(20 * SEC, TestClock.now < NightPhone.at(MORNING + " 08:43") ? q::askLater : q::yes);
        p.at(NightPhone.at(MORNING + " 08:33"), p::callBegins);
        p.at(NightPhone.at(MORNING + " 08:43"), p::callEnds);
        p.until(MORNING + " 08:50");
        same(EVENING, p.row("m1").confirmedDate, "yesterday's, after a call at 08:33");
        p.until(MORNING + " 12:00");
        same(MORNING, p.row("m1").confirmedDate, "today's, after a call at 08:33");
        noFaults(p, "yesterday's, after a call at 08:33");
    }

    /**
     * The dose of the day before is still on the screen, unanswered. Until the hour of the new one, her
     * yes is for the old one and the new one is asked for; from then on it is for the new one, which is
     * not asked again. Whatever else she does with that screen, the new one is asked for.
     */
    private static void yesterdaysScreen() {
        for (String hm : List.of("08:00", "14:30", "22:00", "23:45", "00:10")) {
            for (int m = -45; m <= 60; m++) {
                NightPhone p = leftSinceYesterday(hm, m % 2 == 0, m);
                String what = hm + ", yesterday's screen, her yes at " + NightPhone.time(TestClock.now);
                p.yes();
                String noted = m < 0 ? EVENING : MORNING;
                same(noted, p.row("m1").confirmedDate, what);
                if (p.cloud != null) same(noted, p.cloud.confirmed("m1"), what + ", for the family");
                int before = p.asks.size();
                p.until(hourOf(MORNING, hm) + 180 * MIN);
                same(m < 0 ? ROUND : 0, p.asks.size() - before, what + ": times asked after it");
                noFaults(p, what);
            }
            // A call over it, also over the ring of the new one, and her yes once it is back.
            for (int begins = -30; begins <= 25; begins++) {
                for (int lasts : new int[]{2, 7, 26}) {
                    NightPhone p = leftSinceYesterday(hm, begins % 2 == 0, begins);
                    String what = hm + ", yesterday's screen, a call of " + lasts + " min at " + NightPhone.time(TestClock.now);
                    p.callBegins();
                    p.in(lasts * MIN, () -> {
                        p.callEnds();
                        p.habit = q -> q.in(10 * SEC, q::yes);
                    });
                    p.until(hourOf(MORNING, hm) + 180 * MIN);
                    same(MORNING, p.row("m1").confirmedDate, what);
                    noFaults(p, what);
                }
            }
        }
        Map<String, Consumer<NightPhone>> leaves = new LinkedHashMap<>();
        leaves.put("AVÍSAME LUEGO", NightPhone::askLater);
        leaves.put("the home key", NightPhone::home);
        leaves.put("closed by the system", NightPhone::closeScreen);
        leaves.put("a call of 9 min", p -> {
            p.callBegins();
            p.in(9 * MIN, p::callEnds);
        });
        for (Map.Entry<String, Consumer<NightPhone>> l : leaves.entrySet()) {
            for (String hm : List.of("08:00", "23:45", "00:10")) {
                for (int m = -20; m <= 19; m++) {
                    // The yes she gave to the old one on another phone of hers arrives this much later, or never.
                    for (int late = -1; late <= 17; late += 2) {
                        NightPhone p = leftSinceYesterday(hm, true, m);
                        String what = hm + ", yesterday's screen, " + l.getKey() + " at " + NightPhone.time(TestClock.now)
                                + (late < 0 ? "" : ", yesterday's yes from the other phone " + late + " min later");
                        l.getValue().accept(p);
                        if (late >= 0) p.in(late * MIN, () -> {
                            if (p.cloud.confirmed("m1").isEmpty()) p.cloud.medicines.get("m1").map().put("confirmed_date", EVENING);
                            p.sync();
                        });
                        p.habit = q -> q.in(150 * SEC, q::yes);
                        p.until(hourOf(MORNING, hm) + 180 * MIN);
                        same(MORNING, p.row("m1").confirmedDate, what);
                        noFaults(p, what);
                    }
                }
            }
        }
    }

    /** Nobody answered the dose of the evening's date; it is m minutes and a half from the next one's hour. */
    private static NightPhone leftSinceYesterday(String hm, boolean cloud, int m) {
        NightPhone p = new NightPhone(EVENING + " 00:00", cloud, hm + " Gotas");
        p.until(hourOf(MORNING, hm) + m * MIN + 30 * SEC);
        return p;
    }

    private static long hourOf(String day, String hm) {
        return NightPhone.at(day + " " + hm);
    }

    /** A call over the ring, and one after which it is offered. */
    private static void calls() {
        for (String hm : List.of("23:00", "23:30", "23:45", "23:55")) {
            long ring = NightPhone.at(LocalDate.parse(EVENING).atTime(LocalTime.parse(hm))) + GRACE_MIN * MIN;
            for (int begins = -25; begins <= 12; begins += 1) {
                for (int lasts : new int[]{2, 10, 33}) {
                    String what = hm + ", a call of " + lasts + " min at " + NightPhone.time(ring + begins * MIN + 30 * SEC);
                    NightPhone p = new NightPhone(EVENING + " 20:00", begins % 2 == 0, hm + " Gotas");
                    p.at(ring + begins * MIN + 30 * SEC, p::callBegins);
                    p.at(ring + (begins + lasts) * MIN + 30 * SEC, () -> {
                        p.callEnds();
                        p.habit = yesAfter(10 * SEC);
                    });
                    p.at(ring + (begins + lasts) * MIN + 40 * SEC, p::yes);
                    p.until("2027-01-01 12:00");
                    everyDay(p, "m1", LocalDate.parse(EVENING), 2, true, what);
                }
            }
        }
        // She lets it repeat after the call; in the other, the call screen closes the reminder's.
        for (boolean closes : new boolean[]{false, true}) {
            String what = "23:35, a call until 00:03" + (closes ? " that closes the screen" : "");
            NightPhone p = new NightPhone(EVENING + " 20:00", true, "23:35 Gotas");
            p.at(closes ? NightPhone.at(MORNING + " 00:00") + 30 * SEC : NightPhone.at(EVENING + " 23:54"), () -> {
                StatusCenter.call = true;
                if (closes) p.closeScreen();
            });
            p.at(NightPhone.at(MORNING + " 00:03"), p::callEnds);
            p.until(MORNING + " 00:08");
            check(p.asks.size() > 1 && p.asks.get(p.asks.size() - 1).at > NightPhone.at(MORNING + " 00:04"), what + ": it does not repeat: " + p.asks);
            p.yes();
            same(EVENING, p.row("m1").confirmedDate, what);
            noFaults(p, what);
        }
    }

    /**
     * From half an hour before its hour (never the day before) until an hour and a half after, also past
     * midnight, a dose is offered after a call.
     */
    private static void offeredAfterACall() {
        for (String hm : List.of("20:00", "22:50", "23:30", "23:45", "23:55", "00:10", "00:25", "08:00")) {
            LocalDate day = LocalDate.parse(hm.compareTo("12:00") > 0 ? EVENING : MORNING);
            long time = NightPhone.at(day.atTime(LocalTime.parse(hm)));
            for (int m = -41; m <= 101; m++) {
                String what = hm + ", a call that ends at " + NightPhone.time(time + m * MIN);
                NightPhone p = new NightPhone("2026-12-28 12:00", m % 2 == 0, hm + " Gotas");
                p.habit = yesAfter(10 * SEC); // the one of the day before
                p.until(NightPhone.time(time - 60 * MIN));
                p.habit = q -> {};
                p.alarms.armed.clear(); // the call is the only thing that asks
                p.until(NightPhone.time(time + m * MIN));
                int before = p.asks.size();
                p.callBegins();
                p.callEnds();
                p.until(NightPhone.time(time + m * MIN + MIN));
                boolean offered = m >= -30 && m <= 90 && time + m * MIN >= NightPhone.at(day.atStartOfDay());
                same(offered ? 1 : 0, p.asks.size() - before, what + ": times offered");
                if (!offered) continue;
                p.yes();
                same(day.toString(), p.row("m1").confirmedDate, what);
                noFaults(p, what);
                p.sync();
                p.restart();
                nextRing(p, day.plusDays(1).toString(), hm, what);
            }
        }
        // One taken does not hide the next one.
        NightPhone p = new NightPhone(EVENING + " 20:00", true, "23:30 Gotas", "23:40 Jarabe");
        p.at(NightPhone.at(EVENING + " 23:55"), p::yes);
        p.until(EVENING + " 23:56");
        p.alarms.armed.clear();
        p.until(MORNING + " 00:10");
        p.callBegins();
        p.callEnds();
        p.until(MORNING + " 00:11");
        same(1, p.asked("m2 " + EVENING), "the second one, after a call at 00:10");
        // Offered before its hour, put off and then not answered: that was its round, and it is over.
        p = new NightPhone(EVENING + " 20:00", true, "23:45 Gotas");
        p.habit = q -> {
            if (q.times() == 1) q.in(20 * SEC, q::askLater);
        };
        p.at(NightPhone.at(EVENING + " 23:19"), p::callBegins);
        p.at(NightPhone.at(EVENING + " 23:20"), p::callEnds);
        p.until(MORNING + " 12:00");
        same(1 + ROUND, p.asked("m1 " + EVENING), "offered at 23:20, put off and not answered: times asked");
    }

    /** Two medicines whose rings meet around midnight: one screen, and each one with its day. */
    private static void twoMedicines() {
        for (String hm : List.of("23:20", "23:35", "23:38", "23:45", "23:55")) {
            for (int gap = 0; gap <= 14; gap += 2) {
                LocalTime second = LocalTime.parse(hm).plusMinutes(gap);
                for (Map.Entry<String, Consumer<NightPhone>> h : HABITS.entrySet()) {
                    String what = hm + " and " + second + ", " + h.getKey();
                    NightPhone p = new NightPhone(EVENING + " 12:00", gap % 4 == 0, hm + " Gotas", second + " Jarabe");
                    p.habit = h.getValue();
                    p.until("2027-01-01 12:00");
                    noFaults(p, what);
                    LocalDate other = LocalDate.parse(second.isAfter(LocalTime.NOON) ? EVENING : MORNING);
                    for (int n = 0; n < 2; n++) {
                        check(p.asked("m1 " + LocalDate.parse(EVENING).plusDays(n)) > 0, what + ": the first one, never asked for on day " + n);
                        check(p.asked("m2 " + other.plusDays(n)) > 0, what + ": the second one, never asked for on day " + n);
                    }
                }
            }
        }
    }

    /** The family changes the hour of a dose that was put off or is about to ring. */
    private static void anotherHour() {
        for (boolean cloud : new boolean[]{true, false}) {
            NightPhone p = new NightPhone(EVENING + " 20:00", cloud, "23:30 Gotas");
            p.habit = putsItOff(1);
            p.at(NightPhone.at(EVENING + " 23:55"), () -> edit(p, "m1", "00:30", "Gotas"));
            p.until(MORNING + " 00:20");
            same(EVENING, p.row("m1").confirmedDate, "23:30 put off and moved to 00:30: her yes at 00:05");
            p.until(MORNING + " 01:10");
            same(MORNING, p.row("m1").confirmedDate, "the dose of 00:30, the same night");
            noFaults(p, "moved to 00:30");

            NightPhone q = new NightPhone(EVENING + " 08:00", cloud, "09:00 Gotas");
            q.habit = putsItOff(1);
            q.at(NightPhone.at(EVENING + " 09:30"), () -> edit(q, "m1", "21:00", "Gotas"));
            q.until(EVENING + " 23:00");
            same(EVENING, q.row("m1").confirmedDate, "09:00 put off and moved to 21:00");
            noFaults(q, "moved to 21:00");

            NightPhone r = new NightPhone(EVENING + " 20:00", cloud, "23:45 Gotas");
            r.habit = yesAfter(10 * SEC);
            r.at(NightPhone.at(MORNING + " 00:01"), () -> edit(r, "m1", "23:50", "Gotas"));
            r.until("2027-01-01 12:00");
            everyDay(r, "m1", LocalDate.parse(EVENING), 2, true, "23:45 moved to 23:50 at 00:01");
        }
    }

    /** The screen is made again or closed after midnight, or the clock was a day ahead and is put back under it. */
    private static void sameScreen() {
        NightPhone p = new NightPhone(EVENING + " 20:00", true, "23:30 Gotas");
        p.until(MORNING + " 00:10");
        p.screenMadeAgain();
        p.yes();
        same(EVENING, p.row("m1").confirmedDate, "a screen made again at 00:10");

        p = new NightPhone(EVENING + " 20:00", true, "23:30 Gotas");
        p.until(MORNING + " 00:10");
        p.cloud.medicines.get("m1").map().put("confirmed_date", EVENING);
        p.sync();
        int before = p.asks.size();
        p.screenMadeAgain();
        same(before, p.asks.size(), "times asked by a screen made again, once taken on the other phone");

        // It is made again with what it showed last, not with what it was opened for.
        p = new NightPhone(EVENING + " 20:00", true, "22:00 Gotas", "08:00 Jarabe");
        p.until(MORNING + " 08:21");
        p.screenMadeAgain();
        same("m2", p.screen.item.id, "last night's screen, taken by the morning's and made again: what it shows");
        p.yes();
        same(MORNING, p.row("m2").confirmedDate, "the morning's, on a screen made again");
        same("", p.row("m1").confirmedDate, "last night's, unanswered, after a screen made again");
        noFaults(p, "last night's screen, taken by the morning's and made again");

        for (String hm : List.of("23:30", "23:45")) {
            p = new NightPhone(EVENING + " 20:00", true, hm + " Gotas");
            p.until(MORNING + " 00:10");
            p.closeScreen();
            p.until(MORNING + " 00:26");
            p.yes();
            same(EVENING, p.row("m1").confirmedDate, hm + ", closed by the system at 00:10 and asked again");
            noFaults(p, hm + ", closed by the system");
        }

        p = new NightPhone(MORNING + " 20:00", true, "21:00 Gotas");
        p.until(MORNING + " 21:21");
        TestClock.now -= 24 * 60 * MIN;
        p.send(Intent.ACTION_TIME_CHANGED);
        p.screen.onYes();
        same(EVENING, p.row("m1").confirmedDate, "a yes after the clock is put back a day");
        same(EVENING, p.cloud.confirmed("m1"), "the same, for the family");

        p = new NightPhone(MORNING + " 20:00", false, "21:00 Gotas");
        p.habit = yesAfter(10 * SEC);
        p.until(MORNING + " 21:30");
        TestClock.now -= 25 * 60 * MIN;
        p.send(Intent.ACTION_TIME_CHANGED);
        p.until(EVENING + " 21:30");
        check(p.asked("m1 " + EVENING) > 0, "a yes of a day still to come: today's was not asked for");
    }

    /** Midnight may fall between any two times the app reads the clock. */
    private static void midnightInBetween() {
        Map<String, Consumer<NightPhone>> moments = new LinkedHashMap<>();
        moments.put("her yes", NightPhone::yes);
        moments.put("AVÍSAME LUEGO", NightPhone::askLater);
        moments.put("a sync", NightPhone::sync);
        moments.put("a call that ends", p -> ReminderScheduler.findContextualDueReminder(p));
        for (Map.Entry<String, Consumer<NightPhone>> m : moments.entrySet()) {
            for (int n = 0; ; n++) {
                String what = m.getKey() + ", midnight at reading " + n;
                NightPhone p = new NightPhone(EVENING + " 20:00", true, "23:30 Gotas");
                p.until(NightPhone.time(NightPhone.at(MORNING + " 00:00") - MIN));
                TestClock.now = NightPhone.at(MORNING + " 00:00") - 1;
                boolean[] fell = {false};
                TestClock.readings = n;
                TestClock.tick = () -> {
                    TestClock.now++;
                    fell[0] = true;
                };
                m.getValue().accept(p);
                TestClock.readings = -1;
                if (!fell[0]) break;
                p.habit = yesAfter(10 * SEC);
                p.until("2026-12-31 12:00");
                noFaults(p, what);
                check(p.asked("m1 " + MORNING) > 0, what + ": the next dose was not asked for");
                same(MORNING, p.row("m1").confirmedDate, what + ": the next dose");
            }
        }
    }

    /** A fasting alert is of one day, rings before its test and never after midnight. */
    private static void fasting() {
        for (String hm : List.of("00:10", "00:40", "06:20", "08:00", "23:50")) {
            for (boolean answers : new boolean[]{true, false}) {
                String what = "a test at " + hm + (answers ? ", ENTENDIDO" : ", no answer");
                NightPhone p = new NightPhone(EVENING + " 12:00", false);
                p.save(List.of(new AbueloStore.ReminderItem("a1", hm, "", "", "", true, "", MORNING)));
                if (answers) p.habit = yesAfter(10 * SEC);
                long test = NightPhone.at(LocalDate.parse(MORNING).atTime(LocalTime.parse(hm)));
                p.until(test + 9 * MIN);
                check(p.alarms.next() == null, what + ": its day is over and an alarm is left: " + (p.alarms.next() == null ? "" : NightPhone.time(p.alarms.next().at)));
                p.until("2026-12-31 07:00");
                check(!p.asks.isEmpty(), what + ": never shown");
                for (NightPhone.Ask a : p.asks) {
                    check(a.at >= NightPhone.at(MORNING + " 00:00") && a.at < test, what + ": shown at " + NightPhone.time(a.at));
                }
                int before = p.asks.size();
                p.yes();
                if (!answers && p.row("a1").confirmedDate.length() > 0) same(MORNING, p.row("a1").confirmedDate, what + ": answered the day after");
                p.until("2027-01-03 12:00");
                same(before, p.asks.size(), what + ": times shown");
            }
        }
        // She sees it when she gets up, before its alarm, and leaves it: the alarm rings all the same.
        for (boolean home : new boolean[]{true, false}) {
            for (int m = 5; m < 120; m++) {
                NightPhone p = new NightPhone(EVENING + " 12:00", false);
                p.save(List.of(new AbueloStore.ReminderItem("a1", "08:30", "", "", "", true, "", MORNING)));
                p.until(NightPhone.at(MORNING + " 05:00") + m * MIN);
                String what = "a test at 08:30, seen and left at " + NightPhone.time(TestClock.now) + (home ? " with the home key" : " with back");
                ReminderScheduler.onScreenOn(p);
                same(1, p.asks.size(), what + ": times shown");
                p.in(8 * SEC, home ? p::home : p::askLater);
                p.until(MORNING + " 12:00");
                check(p.asks.get(p.asks.size() - 1).at >= NightPhone.at(MORNING + " 07:00"), what + ": its alarm did not ring: " + p.asks);
                check(p.alarms.next() == null, what + ": an alarm is left the day after");
            }
        }
    }

    /**
     * The date was ahead by mistake while a dose was asked, and is put right before it is asked again.
     * That one is asked in a quarter of an hour, or at its own ring when that is still to come.
     */
    private static void clockWasAhead() {
        for (long days : new long[]{1, 7, 365}) {
            for (String hm : List.of("08:00", "14:00", "23:20", "23:45")) {
                for (boolean putsOff : new boolean[]{true, false}) {
                    for (int passed : new int[]{0, 1, 3, 7, 9, 40, 100}) {
                        if (!putsOff && passed > 9) continue; // its round is over
                        for (boolean cloud : new boolean[]{true, false}) {
                            String what = hm + ", " + days + " days ahead, " + (putsOff ? "put off" : "not answered") + ", put right "
                                    + passed + " min after its ring" + (cloud ? ", with a cloud" : ", no cloud");
                            NightPhone p = new NightPhone(EVENING + " 00:00", cloud, hm + " Gotas");
                            p.habit = yesAfter(10 * SEC);
                            p.until(hourOf(EVENING, hm) - 40 * MIN);
                            if (putsOff) p.habit = q -> q.in(20 * SEC, q::askLater);
                            else p.habit = q -> {};
                            aheadUntil(p, days * DAY, ring(EVENING, hm) + passed * MIN + 40 * SEC);
                            long right = TestClock.now;
                            int before = p.asks.size();
                            p.habit = q -> q.in(10 * SEC, q::yes);
                            syncs(p, 3 * MIN, right + 60 * MIN);
                            p.until(right + 16 * MIN);
                            same(1, p.asks.size() - before, what + ": times asked in the next 16 min");
                            same(EVENING, p.row("m1").confirmedDate, what);
                            nextRing(p, MORNING, hm, what);
                        }
                    }
                }
            }
        }
        // The hour was wrong too: its own ring is still ahead, and nobody asks before it.
        for (long ahead : new long[]{3 * 60 * MIN, 12 * 60 * MIN, 7 * DAY + 3 * 60 * MIN}) {
            for (boolean restarts : new boolean[]{false, true}) {
                String what = "21:00, " + ahead / (60 * MIN) + " h ahead" + (restarts ? " and a restart" : "");
                NightPhone p = new NightPhone(EVENING + " 08:00", true, "21:00 Gotas");
                p.habit = q -> q.in(20 * SEC, q::askLater);
                aheadUntil(p, ahead, ring(EVENING, "21:00") + MIN - ahead % DAY);
                if (restarts) p.restart();
                nextRing(p, EVENING, "21:00", what);
                p.habit = q -> q.in(10 * SEC, q::yes);
                p.until(EVENING + " 21:21");
                same(EVENING, p.row("m1").confirmedDate, what);
            }
        }
        // The hour was wrong the other way: today's hour is over, and it was never asked for.
        for (long ahead : new long[]{21 * 60 * MIN, 6 * DAY + 21 * 60 * MIN}) {
            for (String hm : List.of("14:00", "20:30")) {
                NightPhone p = new NightPhone(EVENING + " 10:00", true, hm + " Gotas");
                p.habit = q -> q.in(20 * SEC, q::askLater);
                aheadUntil(p, ahead, ring(EVENING, hm) + 181 * MIN);
                String what = hm + ", " + ahead / (60 * MIN) + " h ahead, put right at " + NightPhone.time(TestClock.now);
                p.habit = q -> q.in(10 * SEC, q::yes);
                p.until(TestClock.now + 16 * MIN);
                same(EVENING, p.row("m1").confirmedDate, what);
                nextRing(p, MORNING, hm, what);
            }
        }
        // The hour changes between the right date and the wrong one.
        for (String day : List.of("2027-03-25", "2027-10-28")) {
            LocalDate wrong = LocalDate.parse(day).plusDays(7);
            NightPhone p = new NightPhone(day + " 13:00", true, "14:00 Gotas");
            p.setClock(NightPhone.at(wrong + " 13:00"));
            p.until(wrong + " 14:21");
            p.setClock(NightPhone.at(day + " 14:21"));
            p.habit = q -> q.in(10 * SEC, q::yes);
            p.until(day + " 14:37");
            same(day, p.row("m1").confirmedDate, "14:00, the date a week ahead of " + day);
        }
        // It is morning and the dose of the day before is taken: nothing to ask until today's.
        NightPhone p = new NightPhone(EVENING + " 08:00", true, "14:00 Gotas");
        p.habit = yesAfter(10 * SEC);
        p.until(MORNING + " 09:00");
        p.habit = q -> {};
        aheadUntil(p, 7 * DAY + 260 * MIN, NightPhone.at(MORNING + " 10:01"));
        nextRing(p, MORNING, "14:00", "yesterday's taken, put right at 10:01");
        // Put right by a few minutes, what she put off stays where it was.
        p = new NightPhone(EVENING + " 08:00", true, "14:00 Gotas");
        p.habit = q -> q.in(20 * SEC, q::askLater);
        p.until(EVENING + " 14:21");
        p.setClock(TestClock.now - 10 * MIN);
        same(NightPhone.at(EVENING + " 14:35") + 20 * SEC, p.alarms.next().at, "put off at 14:20 and the clock put back 10 min: the next ring");
        // The date was put back by mistake and is right again at once: she is asked when she was told.
        for (String hm : List.of("14:00", "23:30", "23:45")) {
            for (boolean putsOff : new boolean[]{true, false}) {
                for (long back : new long[]{3 * 60 * MIN, DAY, 7 * DAY, 365 * DAY}) {
                    p = new NightPhone(EVENING + " 10:00", true, hm + " Gotas");
                    if (putsOff) p.habit = q -> q.in(20 * SEC, q::askLater);
                    p.until(ring(EVENING, hm) + 40 * SEC);
                    long rings = p.alarms.next().at;
                    aheadUntil(p, -back, TestClock.now + MIN);
                    String what = hm + (putsOff ? ", put off" : ", not answered") + ", the clock " + back / (60 * MIN) + " h back for a minute";
                    same(NightPhone.time(rings), NightPhone.time(p.alarms.next().at), what + ": the next ring");
                    p.habit = q -> q.in(10 * SEC, q::yes);
                    p.until(rings + MIN);
                    same(EVENING, p.row("m1").confirmedDate, what);
                    nextRing(p, MORNING, hm, what);
                }
            }
        }
        // What the wrong date was put off until is forgotten once she is asked again, or says yes before it.
        p = new NightPhone(EVENING + " 10:00", true, "14:00 Gotas");
        p.habit = q -> q.in(20 * SEC, q::askLater);
        aheadUntil(p, 7 * DAY, NightPhone.at(EVENING + " 14:21"));
        p.habit = q -> {};
        p.until("2027-01-05 13:30");
        p.sync();
        nextRing(p, "2027-01-05", "14:00", "14:00, a week after it was put off with the date a week ahead");
        p = new NightPhone(EVENING + " 10:00", true, "14:00 Gotas");
        p.until(EVENING + " 14:21");
        p.setClock(TestClock.now - 7 * DAY);
        p.in(20 * SEC, p::yes);
        p.until(TestClock.now + MIN);
        p.setClock(NightPhone.at(EVENING + " 14:21") + 30 * SEC);
        nextRing(p, MORNING, "14:00", "14:00, a yes while the clock was a week back");
        // A call over the ring, and the date is put right during it. The app may be stopped before the call ends.
        for (boolean stopped : new boolean[]{false, true}) {
            String what = "a call over the ring, put right during it" + (stopped ? ", and the app is stopped" : "");
            p = new NightPhone(EVENING + " 13:00", true, "14:00 Gotas");
            p.setClock(TestClock.now + 7 * DAY);
            p.until("2027-01-05 14:19");
            p.callBegins();
            p.until("2027-01-05 14:22");
            p.setClock(TestClock.now - 7 * DAY);
            same(0, p.asks.size(), what + ": times asked during the call");
            p.habit = q -> q.in(10 * SEC, q::yes);
            if (stopped) p.updated();
            p.until(EVENING + " 14:25");
            p.callEnds();
            p.until(EVENING + " 14:38");
            same(1, p.asks.size(), what + ": times asked");
            same(EVENING, p.row("m1").confirmedDate, what);
            nextRing(p, MORNING, "14:00", what);
        }
    }

    /** A fasting alert rung while the date was ahead: again before its test, and never at night, after it or on another day. */
    private static void fastingWithTheClockAhead() {
        // A test at 08:30 rings at 07:00. The date was a week ahead, and the hour the phone said was 07:01.
        for (String right : List.of("23:50", "04:00", "05:10", "06:50", "07:01", "07:40", "08:10", "08:20", "10:00")) {
            for (boolean oneDay : new boolean[]{false, true}) {
                String what = "a test at 08:30" + (oneDay ? " of the wrong date" : "") + ", put right at " + right;
                NightPhone p = new NightPhone(EVENING + " 00:00", false);
                p.save(List.of(new AbueloStore.ReminderItem("a1", "08:30", "", "", "", true, "", oneDay ? "2027-01-05" : "")));
                p.setClock(NightPhone.at("2027-01-05 06:00"));
                p.habit = q -> q.in(20 * SEC, q::askLater);
                p.until("2027-01-05 07:01");
                same(1, p.asks.size(), what + ": times asked while the date is ahead");
                p.setClock(NightPhone.at(EVENING + " " + right));
                boolean soon = !oneDay && right.compareTo("07:00") > 0 && right.compareTo("08:15") < 0;
                boolean today = right.compareTo("07:00") < 0;
                long expected = soon ? TestClock.now + 15 * MIN : NightPhone.at((oneDay ? "2027-01-05" : today ? EVENING : MORNING) + " 07:00");
                same(NightPhone.time(expected), p.alarms.next() == null ? "none" : NightPhone.time(p.alarms.next().at), what + ": the next ring");
            }
        }
    }

    /** The clock goes this far ahead, and at that moment of the real day it is put right. */
    private static void aheadUntil(NightPhone p, long ahead, long right) {
        p.setClock(TestClock.now + ahead);
        p.until(right + ahead);
        p.setClock(TestClock.now - ahead);
    }

    // ---- run ----

    static void run(String title, Runnable work) {
        name = title;
        long began = System.nanoTime();
        work.run();
        List<String> failed = FAILED.getOrDefault(title, List.of());
        System.out.printf("%s %s (%.1f s)%n", failed.isEmpty() ? "ok  " : "FAIL:", title, (System.nanoTime() - began) / 1e9);
        for (String f : failed.subList(0, Math.min(3, failed.size()))) System.out.println("        " + f);
        if (failed.size() > 3) System.out.println("        and " + (failed.size() - 3) + " more");
        if (stopAtFirst && !failed.isEmpty()) System.exit(1);
    }

    public static void main(String[] args) {
        stopAtFirst = args.length > 0;
        TimeZone.setDefault(TimeZone.getTimeZone("Europe/Madrid"));
        AskNightSelfTest.cases();
        run("an answer after midnight", NightDosesSelfTest::lateAnswer);
        run("the family is told late", NightDosesSelfTest::toldLate);
        run("a medicine uploaded late", NightDosesSelfTest::uploadedLate);
        run("another phone of hers", NightDosesSelfTest::anotherPhone);
        run("updated in the middle of it", NightDosesSelfTest::updatedInTheMiddle);
        run("the morning after", NightDosesSelfTest::theMorningAfter);
        run("yesterday's screen", NightDosesSelfTest::yesterdaysScreen);
        run("calls", NightDosesSelfTest::calls);
        run("offered after a call", NightDosesSelfTest::offeredAfterACall);
        run("two medicines", NightDosesSelfTest::twoMedicines);
        run("another hour", NightDosesSelfTest::anotherHour);
        run("the same screen", NightDosesSelfTest::sameScreen);
        run("midnight between two readings of the clock", NightDosesSelfTest::midnightInBetween);
        run("the clock was ahead", NightDosesSelfTest::clockWasAhead);
        run("fasting alerts", NightDosesSelfTest::fasting);
        run("fasting alerts with the clock ahead", NightDosesSelfTest::fastingWithTheClockAhead);
        run("another person", NightDosesSelfTest::anotherPerson);
        run("asked by voice at any minute of the night", AskNightSelfTest::toldAllNight);
        run("something else happens at each step", () -> atEachStep(10, List.of("22:00", "23:00", "23:30", "23:45", "23:55", "00:10")));
        run("every hour from 20:00 to 02:00", NightDosesSelfTest::everyHour);
        run("a month of nights", NightDosesSelfTest::aMonth);
        if (!FAILED.isEmpty()) {
            System.out.println("FAIL: " + FAILED.size() + " of the cases above");
            System.exit(1);
        }
        System.out.println("night doses: " + checks + " checks passed");
    }
}
