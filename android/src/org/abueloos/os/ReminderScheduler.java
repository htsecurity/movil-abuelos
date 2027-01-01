package org.abueloos.os;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Medication alarms (AlarmManager.setAlarmClock) and the gentler paths around them:
 * - a daily dose rings 20 min after its time, so the post-call window (-30 to +90 min) gets the first chance;
 * - a dose is of the day of its time, whenever it rings or is answered: a 23:45 one rings after midnight,
 *   a 23:30 one may be put off until then, and both are still the evening's. Its alarm, its screen, its
 *   repeats, the unanswered record and her yes go with that day;
 * - an unanswered alarm repeats every Ui.REMINDER_REPEAT_MS, Ui.REMINDER_REPEATS times, then it is
 *   recorded as unanswered for the family (unansweredToday);
 * - during a call, or the countdown before one, nothing rings and no reminder screen stays under the
 *   call: it shows when the call ends, or when the countdown ends without a call. With the key of 112 on
 *   the screen of PREGUNTAR it waits too, two minutes at most (StatusCenter.helpKeysUp);
 * - a fasting alert (D18) rings before the test and shows again on screen-on until the test, at most
 *   every 30 min.
 * Each reminder has one alarm slot (one PendingIntent), and a repeat travels in the snooze time,
 * which every re-arm keeps.
 */
public final class ReminderScheduler {
    private static final String TAG = "AbueloReminders";
    /** Repeat counts, unanswered days and fasting show times. The reminder list itself stays in AbueloStore. */
    private static final String PREFS = "reminder_repeats";

    /** A daily dose rings this long after its time. */
    private static final int GRACE_MIN = 20;
    private static final int MINUTES_PER_DAY = 24 * 60;
    /** The next ring of a daily dose is yesterday's (after midnight), today's or tomorrow's. */
    private static final int DAYS_TO_LOOK = 3;
    /** The post-call window around a daily dose. */
    private static final int CONTEXT_BEFORE_MIN = 30;
    private static final int CONTEXT_AFTER_MIN = 90;
    /** PREGUNTAR, in the small hours: a dose from this hour on is still last night's. The night of her agenda. */
    private static final int NIGHT_FROM_MIN = EventRules.NIGHT_FROM.toSecondOfDay() / 60;
    private static final int SMALL_HOURS_END_MIN = EventRules.SMALL_HOURS_END.toSecondOfDay() / 60;

    /** The fasting alert rings this long before the test, but never before FASTING_EARLIEST_MIN. */
    private static final int FASTING_LEAD_MIN = 90;
    private static final int FASTING_EARLIEST_MIN = 6 * 60 + 30;
    /** When the test is earlier than that, it rings this long before the test. */
    private static final int FASTING_SHORT_LEAD_MIN = 15;
    /** Screen-on and post-call shows of a fasting alert start at this time of the test day. */
    private static final int FASTING_DAY_START_MIN = 5 * 60;
    private static final long FASTING_RESHOW_GAP_MS = 30 * 60_000L;

    /** AVÍSAME LUEGO, back, or leaving with the home key. */
    public static final int SNOOZE_MIN = 15;
    /** No snooze, repeat or backup of a call is this far away: one that is was armed while the clock was ahead. */
    private static final long LONGEST_SNOOZE_MS = 2 * 60 * 60_000L;
    /** While a call lasts, the screen waits in the app; this alarm is the backup if the app is stopped. */
    private static final long CALL_BACKUP_MS = 15 * 60_000L;
    private static final long CALL_POLL_MS = 5_000L;
    /** After the call, how often to look whether its end card and sentence are over. */
    private static final long CALL_SCREEN_POLL_MS = 500L;

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    /** Reminders put off until the call ends, and whether each one was an alarm round (rings loud after). */
    private static final Map<String, Boolean> WAITING_FOR_CALL = new LinkedHashMap<>();
    /** The day of each one's dose (guarded by WAITING_FOR_CALL). */
    private static final Map<String, String> WAITING_DAYS = new LinkedHashMap<>();
    /** A call just ended: look for a due reminder once the call screen is done (guarded by WAITING_FOR_CALL). */
    private static boolean contextualAfterCall;
    /** One poll serves both the waiting reminders and the post-call look (guarded by WAITING_FOR_CALL). */
    private static boolean callPollOn;
    private static BroadcastReceiver screenOnHook;

    private ReminderScheduler() {}

    // =============================================================================================
    // Which reminder is due
    // =============================================================================================

    /** The reminder to show now without an alarm (after a call, on screen-on), or null. */
    public static AbueloStore.ReminderItem findContextualDueReminder(Context c) {
        String today = today();
        int nowMins = minutesOfDay(Calendar.getInstance());

        for (AbueloStore.ReminderItem r : AbueloStore.reminders(c)) {
            if (r.fastingAlert) {
                if (isFastingWindow(r, today, nowMins) && fastingShownLongAgo(c, r.id)) return r;
                continue;
            }
            String day = doseDay(r); // late in the evening, the window ends after midnight
            if (isTaken(r, day)) continue;
            if (r.isOneDayOnly() && !day.equals(r.dateIso)) continue;
            int targetMins = parseHmToMinutes(r.timeHm);
            if (targetMins < 0) continue;
            int diff = nowMins - targetMins + (day.equals(today) ? 0 : MINUTES_PER_DAY); // positive = past target time
            if (diff >= -CONTEXT_BEFORE_MIN && diff <= CONTEXT_AFTER_MIN) {
                return r;
            }
        }
        return null;
    }

    /**
     * The day of the dose this moment belongs to: today's from CONTEXT_BEFORE_MIN before its time, and
     * until then the day before's. A fasting alert is over at its test, so it is always today's.
     */
    static String doseDay(AbueloStore.ReminderItem r) {
        return doseDay(r, System.currentTimeMillis());
    }

    private static String doseDay(AbueloStore.ReminderItem r, long at) {
        Calendar then = Calendar.getInstance();
        then.setTimeInMillis(at);
        boolean stillTheLast = !r.fastingAlert && minutesOfDay(then) < parseHmToMinutes(r.timeHm) - CONTEXT_BEFORE_MIN;
        if (stillTheLast) then.add(Calendar.DAY_OF_YEAR, -1);
        return dayOf(then);
    }

    /**
     * The day a ring or a screen carries; doseDay when it carries none (it is from an older version) or
     * one that is still to come (the clock was put back).
     */
    static String dayAsked(AbueloStore.ReminderItem r, String carried) {
        return carried == null || carried.isEmpty() || carried.compareTo(today()) > 0 ? doseDay(r) : carried;
    }

    /**
     * The day her yes is for: the one the screen carries, or the new dose's once its hour has come. On a
     * screen left from the day before she reads the same medicine and the same hour, never the day.
     */
    static String dayAnswered(AbueloStore.ReminderItem r, String carried) {
        String asked = dayAsked(r, carried);
        if (r.fastingAlert) return asked;
        Calendar last = Calendar.getInstance();
        if (minutesOfDay(last) < parseHmToMinutes(r.timeHm)) last.add(Calendar.DAY_OF_YEAR, -1);
        String due = dayOf(last);
        return due.compareTo(asked) > 0 ? due : asked;
    }

    /**
     * The day of the dose PREGUNTAR speaks of, the same its screen asks about: that of what was put off or
     * repeats and, in the small hours, last night's for a dose of the night. Any other is today's: with
     * doseDay, at eight in the morning she would hear that the one of nine is taken, and it is yesterday's.
     */
    static String dayTold(Context c, AbueloStore.ReminderItem r, long now) {
        Calendar then = Calendar.getInstance();
        then.setTimeInMillis(now);
        String today = dayOf(then);
        if (r.fastingAlert) return today;
        long again = AbueloStore.snoozedUntil(c, r.id);
        if (again > now) {
            String asked = dayRinging(c, r, again);
            return asked.compareTo(today) > 0 ? today : asked;
        }
        if (minutesOfDay(then) >= SMALL_HOURS_END_MIN || parseHmToMinutes(r.timeHm) < NIGHT_FROM_MIN) return today;
        then.add(Calendar.DAY_OF_YEAR, -1);
        return dayOf(then);
    }

    /** Her yes to the dose of that day, or to a later one: each medicine keeps only the last date. */
    static boolean isTaken(AbueloStore.ReminderItem r, String day) {
        return day.compareTo(r.confirmedDate) <= 0 && r.confirmedDate.compareTo(today()) <= 0;
    }

    /**
     * Fasting alerts: timeHm is the time of the test. The alert is shown on its day (every day when
     * the family set no date) from 05:00 until the test, whether or not she already said ENTENDIDO.
     */
    static boolean isFastingWindow(AbueloStore.ReminderItem r, String today, int nowMins) {
        if (!r.fastingAlert) return false;
        if (r.isOneDayOnly() && !today.equals(r.dateIso)) return false;
        int testMins = parseHmToMinutes(r.timeHm);
        return testMins >= 0 && nowMins >= FASTING_DAY_START_MIN && nowMins < testMins;
    }

    /** True while the fasting alert's test is still ahead at this moment (its day, before the test time). */
    static boolean fastingAhead(AbueloStore.ReminderItem r, Calendar at) {
        if (!r.fastingAlert) return false;
        if (r.isOneDayOnly() && !dayOf(at).equals(r.dateIso)) return false;
        int testMins = parseHmToMinutes(r.timeHm);
        return testMins >= 0 && minutesOfDay(at) < testMins;
    }

    // =============================================================================================
    // Alarms
    // =============================================================================================

    /**
     * Arms one alarm per reminder in the list and cancels every alarm armed earlier for a
     * reminder that is no longer there (deleted in AbueloOS Familia, or switched off).
     */
    public static void rescheduleAll(Context c) {
        ensureScreenOnHook(c);
        List<AbueloStore.ReminderItem> list = AbueloStore.reminders(c);
        Set<String> keep = new HashSet<>();
        for (AbueloStore.ReminderItem r : list) {
            keep.add(r.id);
            scheduleNext(c, r, "");
        }
        for (String id : AbueloStore.armedAlarmIds(c)) {
            if (!keep.contains(id)) cancel(c, id);
        }
    }

    /**
     * Arms the next alarm for this reminder: that of the first day whose ring is still ahead, after the
     * day that is over ("" when none is) and not taken yet. Daily reminders ring every day; one-day
     * fasting alerts, only on theirs. A snooze or repeat still in the future wins over the regular
     * time, unless the dose it will ring for has been taken meanwhile (on another phone of hers). One
     * armed while the clock was ahead would keep the medicine silent until that date: it rings soon instead.
     */
    public static void scheduleNext(Context c, AbueloStore.ReminderItem r, String over) {
        if (!over.isEmpty()) AbueloStore.setSnoozedUntil(c, r.id, 0L);
        long now = System.currentTimeMillis();
        long snooze = AbueloStore.snoozedUntil(c, r.id);
        long before = prefs(c).getLong(keyFarSnooze(r.id), 0L);
        if (snooze > now + LONGEST_SNOOZE_MS) {
            snooze = putSnoozeRight(c, r, snooze, now);
        } else if (snooze <= now && before > now && before <= now + LONGEST_SNOOZE_MS) {
            snooze = before; // the clock was only put back by mistake for a while: that one was right
            AbueloStore.setSnoozedUntil(c, r.id, snooze);
        }
        if (snooze > now) {
            if (!isTaken(r, dayRinging(c, r, snooze))) {
                scheduleAtMillis(c, r.id, snooze);
                return;
            }
            AbueloStore.setSnoozedUntil(c, r.id, 0L);
        }
        int mins = parseHmToMinutes(r.timeHm);
        Date only = r.isOneDayOnly() ? parseDay(r.dateIso) : null;
        if (mins < 0 || (r.isOneDayOnly() && only == null)) {
            disarm(c, r.id);
            return;
        }
        Calendar day = Calendar.getInstance();
        // One the family writes just after midnight for 23:40 or later rings that same night, as yesterday's.
        if (only != null) day.setTime(only);
        else day.add(Calendar.DAY_OF_YEAR, -1); // yesterday's may ring after midnight
        for (int left = only != null ? 1 : DAYS_TO_LOOK; left > 0; left--) {
            String iso = dayOf(day);
            long at = ringAt(r, mins, day);
            if (at > now && iso.compareTo(over) > 0 && !isTaken(r, iso)) {
                scheduleAtMillis(c, r.id, at);
                return;
            }
            day.add(Calendar.DAY_OF_YEAR, 1);
        }
        disarm(c, r.id); // its only day is over or already acknowledged
    }

    /** The clock was ahead when this one was put off: when it rings instead, or 0 when only its regular alarm does. */
    private static long putSnoozeRight(Context c, AbueloStore.ReminderItem r, long snooze, long now) {
        // The dose is that of the same hour without the days too many. The day it carries is wrong as well: after
        // midnight tomorrow's would be believed, and tomorrow's dose would count as taken.
        Calendar meant = Calendar.getInstance();
        meant.setTimeInMillis(snooze);
        meant.add(Calendar.DAY_OF_YEAR, -(int) ((snooze - now + LONGEST_SNOOZE_MS) / (MINUTES_PER_DAY * 60_000L)));
        String day = dayAsked(r, doseDay(r, meant.getTimeInMillis()));
        prefs(c).edit().putString(keyAskAgainDay(r.id), day).putLong(keyFarSnooze(r.id), snooze).apply();
        long soon = now + SNOOZE_MIN * 60_000L;
        long right = mayRingAgainAt(c, r, soon, now) ? soon : 0L;
        AbueloStore.setSnoozedUntil(c, r.id, right);
        return right;
    }

    /**
     * Whether what was put off with the clock ahead may ring then: not before the dose's own ring, which
     * is armed as every day, and a fasting alert only on the morning of its test and before it.
     */
    private static boolean mayRingAgainAt(Context c, AbueloStore.ReminderItem r, long at, long now) {
        Calendar day = Calendar.getInstance();
        day.setTime(parseDay(dayRinging(c, r, at)));
        if (ringAt(r, parseHmToMinutes(r.timeHm), day) > now) return false;
        if (!r.fastingAlert) return true;
        Calendar then = Calendar.getInstance();
        then.setTimeInMillis(at);
        return isFastingWindow(r, dayOf(then), minutesOfDay(then));
    }

    /** When the dose of that day rings: after midnight, for one late in the evening. */
    private static long ringAt(AbueloStore.ReminderItem r, int mins, Calendar day) {
        Calendar cal = (Calendar) day.clone();
        // Wall-clock fields (not minutes added to midnight), so daylight-saving days ring on time.
        int ring = r.fastingAlert ? fastingAlarmMinutes(mins) : mins + GRACE_MIN;
        cal.set(Calendar.HOUR_OF_DAY, (ring % MINUTES_PER_DAY) / 60);
        cal.set(Calendar.MINUTE, ring % 60);
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);
        if (ring >= MINUTES_PER_DAY) cal.add(Calendar.DAY_OF_YEAR, 1);
        return cal.getTimeInMillis();
    }

    /** The fasting alarm, in minutes of the day, for a test at testMins. */
    static int fastingAlarmMinutes(int testMins) {
        int at = Math.max(testMins - FASTING_LEAD_MIN, FASTING_EARLIEST_MIN);
        return at < testMins ? at : Math.max(0, testMins - FASTING_SHORT_LEAD_MIN);
    }

    /**
     * AVÍSAME LUEGO, back, the home key: snoozes, except a fasting alert whose test would be over by
     * then, which goes quiet until its next day. Returns whether a snooze was armed.
     */
    public static boolean snoozeOrSkip(Context c, AbueloStore.ReminderItem r, int minutes, String day) {
        if (r.fastingAlert) {
            Calendar later = Calendar.getInstance();
            later.add(Calendar.MINUTE, minutes);
            if (!fastingAhead(r, later)) {
                skipToNextDay(c, r, day);
                return false;
            }
        }
        snoozeMinutes(c, r.id, minutes, day);
        return true;
    }

    /** No more that day: ends the round of repeats and arms the next day (a one-day alert is disarmed). */
    static void skipToNextDay(Context c, AbueloStore.ReminderItem r, String day) {
        endEpisode(c, r.id);
        scheduleNext(c, r, dayAsked(r, day));
    }

    /** AVÍSAME LUEGO: the dose of that day rings again in this many minutes, as a new round of repeats. */
    public static void snoozeMinutes(Context c, String reminderId, int minutes, String day) {
        endEpisode(c, reminderId);
        askAgainAt(c, reminderId, System.currentTimeMillis() + minutes * 60_000L, day);
    }

    /** The dose of that day rings again then: put off, a repeat, or the backup of one that waits for a call. */
    private static void askAgainAt(Context c, String reminderId, long at, String day) {
        prefs(c).edit().putString(keyAskAgainDay(reminderId), day).remove(keyFarSnooze(reminderId)).apply();
        AbueloStore.setSnoozedUntil(c, reminderId, at);
        scheduleAtMillis(c, reminderId, at);
    }

    /**
     * The day of the dose whose alarm rings then. One that was put off, or repeats, is still of its
     * day, until the next dose has its own ring: there is one alarm for both, and it is for the new one.
     */
    private static String dayRinging(Context c, AbueloStore.ReminderItem r, long at) {
        String now = doseDay(r, at);
        if (AbueloStore.snoozedUntil(c, r.id) == 0L) return now;
        String again = dayAsked(r, prefs(c).getString(keyAskAgainDay(r.id), ""));
        if (again.compareTo(now) >= 0) return again;
        Calendar day = Calendar.getInstance();
        day.setTime(parseDay(now));
        boolean nextRang = ringAt(r, parseHmToMinutes(r.timeHm), day) <= at;
        return nextRang ? now : again;
    }

    /**
     * Called when an alarm has just rung: arm the following day's alarm so a missed day never stops
     * it, then the next repeat of this one (or record it as unanswered after the last repeat). Returns
     * the day of the dose that rings, which its screen carries.
     */
    public static String onAlarmFired(Context c, AbueloStore.ReminderItem r) {
        String day = dayRinging(c, r, System.currentTimeMillis());
        scheduleNext(c, r, r.isOneDayOnly() ? "" : day); // seen before its alarm and put off, a one-day alert still has it
        armRepeat(c, r, day);
        return day;
    }

    /** The reminder is gone (deleted or switched off): no alarm and no round of repeats. */
    public static void cancel(Context c, String reminderId) {
        disarm(c, reminderId);
        endEpisode(c, reminderId);
    }

    /** No alarm armed; a round of repeats in progress keeps its count (the last repeat may be ringing). */
    private static void disarm(Context c, String reminderId) {
        AlarmManager am = c.getSystemService(AlarmManager.class);
        if (am != null) am.cancel(alarmIntent(c, reminderId));
        AbueloStore.setSnoozedUntil(c, reminderId, 0L);
        AbueloStore.setAlarmArmed(c, reminderId, false);
    }

    /** SÍ / ENTENDIDO: the dose of that day is taken, so no more repeats of it. */
    public static void confirm(Context c, AbueloStore.ReminderItem r, String day) {
        AbueloStore.markReminderConfirmed(c, r.id, day);
        endEpisode(c, r.id);
        prefs(c).edit().remove(keyUnanswered(r.id)).apply(); // taken late is not unanswered
        scheduleNext(c, r.withConfirmedDate(day), day);
    }

    // =============================================================================================
    // Repeats (every Ui.REMINDER_REPEAT_MS, Ui.REMINDER_REPEATS times) and the unanswered record
    // =============================================================================================

    /**
     * Starts the repeats for a screen this class put off until a call ended, unless one is armed.
     * (The in-call service's own post-call show of a dose that is merely near does not repeat.)
     */
    public static void startRepeats(Context c, AbueloStore.ReminderItem r, String day) {
        if (prefs(c).getLong(keyRepeatAt(r.id), 0L) > System.currentTimeMillis()) return;
        armRepeat(c, r, day);
    }

    private static void armRepeat(Context c, AbueloStore.ReminderItem r, String day) {
        SharedPreferences p = prefs(c);
        int done = day.equals(p.getString(keyEpisodeDay(r.id), "")) ? p.getInt(keyRepeats(r.id), 0) : 0;
        if (done >= Ui.REMINDER_REPEATS) {
            p.edit().remove(keyRepeatAt(r.id)).apply();
            markUnanswered(c, r.id, day);
            return;
        }
        long at = System.currentTimeMillis() + Ui.REMINDER_REPEAT_MS;
        p.edit()
                .putString(keyEpisodeDay(r.id), day)
                .putInt(keyRepeats(r.id), done + 1)
                .putLong(keyRepeatAt(r.id), at)
                .apply();
        askAgainAt(c, r.id, at, day);
    }

    /** The screen was answered, snoozed, or the reminder is gone: the next showing starts a new round. */
    static void endEpisode(Context c, String reminderId) {
        prefs(c).edit()
                .remove(keyRepeats(reminderId))
                .remove(keyEpisodeDay(reminderId))
                .remove(keyRepeatAt(reminderId))
                .remove(keyAskAgainDay(reminderId))
                .remove(keyFarSnooze(reminderId))
                .apply();
    }

    private static void markUnanswered(Context c, String reminderId, String day) {
        SharedPreferences p = prefs(c);
        if (day.equals(p.getString(keyUnanswered(reminderId), ""))) return;
        p.edit().putString(keyUnanswered(reminderId), day).apply();
        Log.w(TAG, "reminder unanswered after " + Ui.REMINDER_REPEATS + " repeats");
    }

    /** True once that day's round of repeats for this reminder is over without an answer. */
    public static boolean hasGivenUp(Context c, String reminderId, String day) {
        SharedPreferences p = prefs(c);
        return day.equals(p.getString(keyUnanswered(reminderId), ""))
                && p.getLong(keyRepeatAt(reminderId), 0L) <= System.currentTimeMillis();
    }

    /**
     * Ids of the reminders still unanswered today after every repeat (recorded when the last
     * repeat rings), for the family's telemetry. A later SÍ removes the id.
     */
    public static List<String> unansweredToday(Context c) {
        String today = today();
        List<String> ids = new ArrayList<>();
        for (AbueloStore.ReminderItem r : AbueloStore.reminders(c)) {
            if (today.equals(prefs(c).getString(keyUnanswered(r.id), ""))) ids.add(r.id);
        }
        return ids;
    }

    // =============================================================================================
    // Calls: nothing rings during a call; the screen waits and shows afterwards
    // =============================================================================================

    /**
     * The reminder was about to show, or was showing, when a call came: it shows from here once the
     * call has ended. For an alarm round, the repeat already armed is given back and replaced by a
     * far backup alarm (an alarm firing soon would put a screen over the call); after the call it
     * rings loud and its repeats go on. A screen that was not an alarm (post-call, screen-on) keeps
     * its regular alarm untouched and comes back quietly.
     */
    public static void deferForCall(Context c, AbueloStore.ReminderItem r, boolean alarmRound, String day) {
        if (alarmRound) {
            SharedPreferences p = prefs(c);
            if (p.getLong(keyRepeatAt(r.id), 0L) > 0L) {
                int done = p.getInt(keyRepeats(r.id), 0);
                SharedPreferences.Editor e = p.edit().remove(keyRepeatAt(r.id));
                if (done > 0) e.putInt(keyRepeats(r.id), done - 1);
                e.apply();
            }
            askAgainAt(c, r.id, System.currentTimeMillis() + CALL_BACKUP_MS, day);
        }
        waitForCallEnd(c, r.id, alarmRound, day);
    }

    private static void waitForCallEnd(Context c, String reminderId, boolean alarmRound, String day) {
        Context app = c.getApplicationContext();
        synchronized (WAITING_FOR_CALL) {
            WAITING_DAYS.put(reminderId, day);
            Boolean before = WAITING_FOR_CALL.get(reminderId);
            WAITING_FOR_CALL.put(reminderId, alarmRound || Boolean.TRUE.equals(before));
            startCallPoll(app, CALL_POLL_MS);
        }
    }

    /**
     * A call just ended (AbueloInCallService): once its end card and sentence are over, show the
     * reminder that waited for the call or, if none did, one that is due now. Calling it again
     * (PROBAR OTRA VEZ, a second call) changes nothing: one look, one screen.
     */
    public static void afterCall(Context c) {
        Context app = c.getApplicationContext();
        synchronized (WAITING_FOR_CALL) {
            contextualAfterCall = true;
            startCallPoll(app, CALL_SCREEN_POLL_MS);
        }
    }

    /** Caller holds WAITING_FOR_CALL. */
    private static void startCallPoll(Context app, long delayMs) {
        if (callPollOn) return;
        callPollOn = true;
        MAIN.postDelayed(() -> checkCallEnded(app), delayMs);
    }

    private static void checkCallEnded(Context app) {
        if (StatusCenter.isInCall(app)) {
            // Another call began: the look after the last one is dropped; this call's end
            // asks again (never after an emergency number).
            synchronized (WAITING_FOR_CALL) {
                contextualAfterCall = false;
            }
            MAIN.postDelayed(() -> checkCallEnded(app), CALL_POLL_MS);
            return;
        }
        // A countdown still running (callScreenBusy) is waited for too: a call or a NO LLAMAR follows.
        // Let the call screen show «terminada» (3 s, 8 s with PROBAR OTRA VEZ) and finish its sentence.
        // A sentence held during the call goes first: the reminder's own voice would cut it.
        if (StatusCenter.callScreenBusy(app) || VoiceSpeaker.hasWaitingAmbient() || StatusCenter.helpKeysUp()) {
            MAIN.postDelayed(() -> checkCallEnded(app), CALL_SCREEN_POLL_MS);
            return;
        }
        showAfterCall(app);
    }

    private static void showAfterCall(Context app) {
        Map<String, Boolean> waiting;
        Map<String, String> days;
        boolean contextual;
        synchronized (WAITING_FOR_CALL) {
            waiting = new LinkedHashMap<>(WAITING_FOR_CALL);
            WAITING_FOR_CALL.clear();
            days = new LinkedHashMap<>(WAITING_DAYS);
            WAITING_DAYS.clear();
            contextual = contextualAfterCall;
            contextualAfterCall = false;
            callPollOn = false;
        }
        // An alarm round first; one screen at a time: the others come back with their own alarm.
        List<String> ids = new ArrayList<>();
        for (Map.Entry<String, Boolean> e : waiting.entrySet()) {
            if (e.getValue()) ids.add(e.getKey());
        }
        for (Map.Entry<String, Boolean> e : waiting.entrySet()) {
            if (!e.getValue()) ids.add(e.getKey());
        }
        for (String id : ids) {
            AbueloStore.ReminderItem r = AbueloStore.findReminder(app, id);
            if (r == null || (!r.fastingAlert && isTaken(r, days.get(id)))) continue;
            if (r.fastingAlert && !fastingAhead(r, Calendar.getInstance())) continue;
            show(app, r.id, true, waiting.get(id), days.get(id));
            return;
        }
        if (!contextual) return;
        // While she still holds the phone, gently remind a dose that is due now.
        AbueloStore.ReminderItem due = findContextualDueReminder(app);
        if (due != null) show(app, due.id, true, false, doseDay(due));
    }

    // =============================================================================================
    // Fasting: shown again on screen-on before the test, at most every 30 min (D18)
    // =============================================================================================

    /** Shows today's fasting alert if the screen just turned on before the test. */
    public static void onScreenOn(Context c) {
        Context app = c.getApplicationContext();
        if (StatusCenter.callOnItsWay(app) || StatusCenter.helpKeysUp() || StatusCenter.isFamilyMaintenance(app)) return;
        String today = today();
        int nowMins = minutesOfDay(Calendar.getInstance());
        for (AbueloStore.ReminderItem r : AbueloStore.reminders(app)) {
            if (isFastingWindow(r, today, nowMins) && fastingShownLongAgo(app, r.id)) {
                markFastingShown(app, r.id);
                show(app, r.id, false, false, today);
                return;
            }
        }
    }

    public static void markFastingShown(Context c, String reminderId) {
        prefs(c).edit().putLong(keyFastingShown(reminderId), System.currentTimeMillis()).apply();
    }

    private static boolean fastingShownLongAgo(Context c, String reminderId) {
        long last = prefs(c).getLong(keyFastingShown(reminderId), 0L);
        long now = System.currentTimeMillis();
        return last > now || now - last >= FASTING_RESHOW_GAP_MS;
    }

    /**
     * Listens for screen-on (and a new time or zone) in this process, once. Registered from rescheduleAll, which runs at boot,
     * after an update and on every family sync.
     */
    public static synchronized void ensureScreenOnHook(Context c) {
        if (screenOnHook != null) return;
        Context app = c.getApplicationContext();
        BroadcastReceiver hook = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                String action = intent.getAction();
                if (Intent.ACTION_SCREEN_ON.equals(action)) {
                    onScreenOn(context);
                    EventScheduler.rescheduleAll(context);
                } else if (Intent.ACTION_TIME_CHANGED.equals(action) || Intent.ACTION_TIMEZONE_CHANGED.equals(action)) {
                    // Also in the manifest; registered here too, which always works while the app runs.
                    SystemEventReceiver.onClockChanged(context);
                }
            }
        };
        IntentFilter filter = new IntentFilter(Intent.ACTION_SCREEN_ON);
        filter.addAction(Intent.ACTION_TIME_CHANGED);
        filter.addAction(Intent.ACTION_TIMEZONE_CHANGED);
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                app.registerReceiver(hook, filter, Context.RECEIVER_NOT_EXPORTED);
            } else {
                app.registerReceiver(hook, filter);
            }
            screenOnHook = hook;
        } catch (RuntimeException e) {
            Log.w(TAG, "screen-on hook unavailable", e);
        }
    }

    private static void show(Context app, String reminderId, boolean afterCall, boolean loud, String day) {
        Intent ui = new Intent(app, ReminderActivity.class)
                .putExtra(SystemEventReceiver.EXTRA_REMINDER_ID, reminderId)
                .putExtra(ReminderActivity.EXTRA_POST_CALL, afterCall)
                .putExtra(ReminderActivity.EXTRA_LOUD_ALARM, loud)
                .putExtra(ReminderActivity.EXTRA_DOSE_DAY, day)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            app.startActivity(ui);
        } catch (RuntimeException e) {
            Log.w(TAG, "could not show the reminder", e);
        }
    }

    // =============================================================================================
    // Internals
    // =============================================================================================

    private static PendingIntent alarmIntent(Context c, String reminderId) {
        Intent intent = new Intent(c, SystemEventReceiver.class)
                .setAction(SystemEventReceiver.ACTION_MEDICATION_ALARM)
                .putExtra(SystemEventReceiver.EXTRA_REMINDER_ID, reminderId);
        return PendingIntent.getBroadcast(c, Math.abs(reminderId.hashCode()), intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private static void scheduleAtMillis(Context c, String reminderId, long triggerAtMs) {
        AlarmManager am = c.getSystemService(AlarmManager.class);
        if (am == null) return;
        PendingIntent pi = alarmIntent(c, reminderId);
        PendingIntent showUi = PendingIntent.getActivity(
                c, Math.abs(reminderId.hashCode()), new Intent(c, HomeActivity.class),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        try {
            am.setAlarmClock(new AlarmManager.AlarmClockInfo(triggerAtMs, showUi), pi);
            AbueloStore.setAlarmArmed(c, reminderId, true);
        } catch (RuntimeException e) {
            Log.w(TAG, "setAlarmClock fallback", e);
        }
    }

    /** Device-protected, like AbueloStore: alarms must work after a reboot with a PIN nobody typed. */
    private static SharedPreferences prefs(Context c) {
        Context storage = c.isDeviceProtectedStorage() ? c : c.createDeviceProtectedStorageContext();
        return storage.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static String keyRepeats(String id) {
        return "repeats_" + id;
    }

    private static String keyEpisodeDay(String id) {
        return "episode_day_" + id;
    }

    private static String keyRepeatAt(String id) {
        return "repeat_at_" + id;
    }

    /** The day of the dose that its snooze (AbueloStore.snoozedUntil) asks for again. */
    private static String keyAskAgainDay(String id) {
        return "ask_again_day_" + id;
    }

    /** The snooze that was too far away to be believed, until it rings again: it was right if the clock comes back to it. */
    private static String keyFarSnooze(String id) {
        return "far_snooze_" + id;
    }

    private static String keyUnanswered(String id) {
        return "unanswered_" + id;
    }

    private static String keyFastingShown(String id) {
        return "fasting_shown_" + id;
    }

    static String today() {
        return dayOf(Calendar.getInstance());
    }

    private static String dayOf(Calendar cal) {
        return new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(cal.getTime());
    }

    private static int minutesOfDay(Calendar cal) {
        return cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE);
    }

    private static Date parseDay(String iso) {
        try {
            SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
            f.setLenient(false);
            return f.parse(iso);
        } catch (ParseException e) {
            return null;
        }
    }

    static int parseHmToMinutes(String hm) {
        return OutsideText.minutes(hm);
    }
}
