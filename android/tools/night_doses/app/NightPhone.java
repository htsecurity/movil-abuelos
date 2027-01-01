package org.abueloos.os;

import android.app.AlarmManager;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Consumer;

/**
 * Her phone, with the app's real alarms, store, sync and reminder screen, and what a person looking on
 * would write down: which dose it asked her for, and which one she said yes to.
 */
final class NightPhone extends Context {
    static final String HER = "carmen";
    static final long MIN = 60_000L;
    private static final int GRACE_MIN = 20;
    private static final int EARLY_MIN = 30;

    /** One time the phone asked her, and the day of that dose. */
    static final class Ask {
        final String id;
        final String day;
        final long at;

        Ask(String id, String day, long at) {
            this.id = id;
            this.day = day;
            this.at = at;
        }

        String dose() {
            return id + " " + day;
        }

        @Override
        public String toString() {
            return dose() + " at " + time(at);
        }
    }

    final FakeCloud cloud;
    ReminderScreen screen;
    /** PREGUNTAR, in front or under the reminder or a call; null when she has not opened it. */
    AskPanel ask;
    /** How long PREGUNTAR takes to answer. */
    long thinksMs = 0L;
    /** What PREGUNTAR has said aloud. */
    final List<String> said = new ArrayList<>();
    /** What she does each time she is asked. */
    Consumer<NightPhone> habit = p -> {};
    /** How long her yes takes to reach the cloud. */
    long slowMs = 0L;

    final List<Ask> asks = new ArrayList<>();
    final Set<String> yeses = new HashSet<>();
    final List<String> faults = new ArrayList<>();
    /** The dose each medicine was last asked for, and the one on screen. */
    private final Map<String, Ask> last = new HashMap<>();
    private Ask shown;
    private boolean alarmRings;
    private final TreeMap<Long, List<Runnable>> plan = new TreeMap<>();

    /** A phone with these medicines («23:45 Gotas»: m1, m2...), at this moment. */
    NightPhone(String now, boolean withCloud, String... medicines) {
        super(null);
        TestClock.now = at(now);
        TestClock.moved = 0L;
        Handler.forgetAll();
        StatusCenter.call = false;
        StatusCenter.counting = false;
        StatusCenter.forgetHelpKeys();
        cloud = withCloud ? new FakeCloud() : null;
        FakeCloud.current = cloud;
        List<AbueloStore.ReminderItem> list = new ArrayList<>();
        for (int i = 0; i < medicines.length; i++) {
            String id = "m" + (i + 1);
            String hm = medicines[i].substring(0, 5);
            String title = medicines[i].substring(6);
            if (withCloud) cloud.family(HER, id, hm, title);
            else list.add(new AbueloStore.ReminderItem(id, hm, title, "", "", false, ""));
        }
        if (withCloud) {
            AbueloStore.setSupabaseConfig(this, FakeCloud.URL, "key");
            AbueloStore.setElderId(this, HER);
            sync();
        } else {
            save(list);
        }
    }

    /** Another phone, or a newer app, with what this one keeps. */
    void save(List<AbueloStore.ReminderItem> list) {
        AbueloStore.saveReminders(this, list);
        ReminderScheduler.rescheduleAll(this);
    }

    static long at(String when) {
        return at(LocalDateTime.parse(when.replace(' ', 'T')));
    }

    static long at(LocalDateTime when) {
        return when.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
    }

    static LocalDateTime local(long at) {
        return LocalDateTime.ofInstant(Instant.ofEpochMilli(at), ZoneId.systemDefault());
    }

    static String time(long at) {
        return local(at).toString().replace('T', ' ');
    }

    AbueloStore.ReminderItem row(String id) {
        return AbueloStore.findReminder(this, id);
    }

    // ---- time passes ----

    void in(long ms, Runnable work) {
        at(TestClock.now + ms, work);
    }

    void at(long when, Runnable work) {
        plan.computeIfAbsent(when, w -> new ArrayList<>()).add(work);
    }

    void later(long ms, Runnable work) {
        if (ms == 0L) work.run();
        else in(ms, work);
    }

    void until(String when) {
        until(at(when));
    }

    /** Everything that falls due until then, in order: the alarms first, then the app's own waits, then people. */
    void until(long end) {
        while (true) {
            AlarmManager.Alarm alarm = alarms.next();
            long rings = alarm == null ? Long.MAX_VALUE : alarm.at;
            long waits = Handler.next();
            long planned = plan.isEmpty() ? Long.MAX_VALUE : plan.firstKey();
            long next = Math.min(rings, Math.min(waits, planned));
            if (next > end) break;
            TestClock.now = Math.max(TestClock.now, next);
            if (rings == next) {
                alarms.rang(alarm);
                new SystemEventReceiver().onReceive(this, alarm.what.intent);
            } else if (waits == next) {
                Handler.runDue();
            } else {
                for (Runnable work : plan.pollFirstEntry().getValue()) work.run();
            }
            closeFinished();
        }
        TestClock.now = Math.max(TestClock.now, end);
    }

    // ---- the reminder screen ----

    @Override
    public void startActivity(Intent i) {
        if (i.target != ReminderActivity.class) return;
        alarmRings = i.getBooleanExtra(ReminderActivity.EXTRA_LOUD_ALARM, false);
        closeFinished();
        if (screen == null) {
            if (ask != null && ask.visible) ask.onPause();
            screen = new ReminderScreen(this);
            screen.setIntent(i);
            screen.present(i);
        } else {
            screen.onNewIntent(i);
        }
        closeFinished();
    }

    private void closeFinished() {
        if (screen == null || !screen.isFinishing()) return;
        closeScreen();
        askInFront();
    }

    // ---- PREGUNTAR ----

    void opensAsk() {
        ask = new AskPanel(this);
        ask.onResume();
    }

    /** What was over it is gone. */
    private void askInFront() {
        if (ask != null && !ask.visible && screen == null && !StatusCenter.call) ask.onResume();
    }

    /** Home takes PREGUNTAR away. */
    void leavesAsk() {
        if (ask.visible) ask.onPause();
        ask = null;
    }

    void heard(String text) {
        if (screen != null) faults.add("PREGUNTAR talks over the medicine at " + time(TestClock.now) + ": " + text);
        said.add(text);
    }

    // ---- the end of the screen ----

    /** Android ends the screen. */
    void closeScreen() {
        ReminderScreen s = screen;
        screen = null;
        if (s != null) s.onDestroy();
    }

    /** Android ends the screen and makes it again, as for another font size. */
    void screenMadeAgain() {
        Intent kept = screen.getIntent();
        screen = new ReminderScreen(this);
        screen.setIntent(kept);
        screen.present(kept);
        closeFinished();
    }

    /**
     * The screen asks her now. A dose is of the day of its hour; what is asked again is still the same
     * dose until the next one has its own ring, or is offered after a call.
     */
    void asked(AbueloStore.ReminderItem r) {
        LocalDateTime now = local(TestClock.now);
        int mins = ReminderScheduler.parseHmToMinutes(r.timeHm);
        LocalDate day = now.toLocalDate();
        if (day.atStartOfDay().plusMinutes(mins - EARLY_MIN).isAfter(now)) day = day.minusDays(1);
        Ask before = last.get(r.id);
        boolean itsOwn = !alarmRings || !day.atStartOfDay().plusMinutes(mins + GRACE_MIN).isAfter(now);
        String dose = before != null && !yeses.contains(before.dose()) && (before.day.compareTo(day.toString()) > 0 || !itsOwn)
                ? before.day : day.toString();
        shown = new Ask(r.id, dose, TestClock.now);
        last.put(r.id, shown);
        if (yeses.contains(shown.dose())) faults.add("asked again after her yes: " + shown);
        asks.add(shown);
        habit.accept(this);
    }

    /**
     * SÍ, for the dose on screen. The screen says the medicine and its hour, never the day: on one left
     * from the day before, once the hour of the new dose has come, her yes is for the new one.
     */
    void yes() {
        if (screen == null) return;
        LocalDateTime now = local(TestClock.now);
        LocalDate due = now.toLocalDate();
        if (due.atStartOfDay().plusMinutes(ReminderScheduler.parseHmToMinutes(screen.item.timeHm)).isAfter(now)) due = due.minusDays(1);
        if (!screen.item.fastingAlert && due.toString().compareTo(shown.day) > 0) {
            shown = new Ask(shown.id, due.toString(), shown.at);
            last.put(shown.id, shown);
        }
        Ask answered = shown;
        yeses.add(answered.dose());
        screen.onYes();
        closeFinished();
        AbueloStore.ReminderItem r = row(answered.id);
        if (r != null && !r.confirmedDate.equals(answered.day)) {
            faults.add("her yes at " + time(TestClock.now) + " to the dose of " + answered.dose() + " is noted for «" + r.confirmedDate + "»");
        }
    }

    /** AVÍSAME LUEGO. */
    void askLater() {
        if (screen == null) return;
        screen.onLater();
        closeFinished();
    }

    /** The system's home key. */
    void home() {
        if (screen == null) return;
        screen.onUserLeaveHint();
        closeFinished();
    }

    /** How many times she has been asked for the dose on screen. */
    int times() {
        return asked(shown.dose());
    }

    int asked(String dose) {
        return (int) asks.stream().filter(a -> a.dose().equals(dose)).count();
    }

    // ---- what else happens to a phone ----

    void sync() {
        FakeCloud.current = cloud;
        FamilySyncClient.syncAll(this, null);
    }

    /** Off and on again: only what it keeps is left. */
    void restart() {
        alarms = new AlarmManager();
        Handler.forgetAll();
        screen = null;
        send(Intent.ACTION_BOOT_COMPLETED);
    }

    /** A new version of the app: the alarms stay, the app does not. */
    void updated() {
        Handler.forgetAll();
        screen = null;
        send(Intent.ACTION_MY_PACKAGE_REPLACED);
    }

    void send(String action) {
        new SystemEventReceiver().onReceive(this, new Intent(action));
    }

    /** Somebody sets the date and the hour, wrong or right. */
    void setClock(long to) {
        TestClock.moved += to - TestClock.now;
        TestClock.now = to;
        send(Intent.ACTION_TIME_CHANGED);
    }

    void callBegins() {
        StatusCenter.call = true;
        if (ask != null && ask.visible) ask.onPause();
        if (screen != null) screen.onStop();
        closeFinished();
    }

    void callEnds() {
        StatusCenter.call = false;
        ReminderScheduler.afterCall(this);
        askInFront();
    }
}
