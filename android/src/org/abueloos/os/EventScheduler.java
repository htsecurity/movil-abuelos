package org.abueloos.os;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import java.util.Map;

/**
 * Her agenda on the phone (docs/AGENDA.md §6): which notices are due, their cards, the acks, and
 * one exact alarm for the next notice or voice. rescheduleAll is cheap and safe to call often: on
 * boot, on a change of time or zone, on screen-on, at the alarm, and at every sync before the
 * network. It works only with the events already stored; EventSync brings new ones.
 */
public final class EventScheduler {
    static final String TAG = "AbueloAgenda";
    public static final String ACTION_EVENT_ALARM = "org.abueloos.os.ACTION_EVENT_ALARM";
    private static final int ALARM_REQUEST = 0x41474e44;
    /** The instant armed by this process (0 = none; guarded by EventStore.SCHEDULE_LOCK), so a sync every 10 s does not re-arm the same time. */
    private static long armedAtMs = 0L;

    private EventScheduler() {}

    /** Everything local: check, deliver, tidy the cards, speak what is owed, arm the next alarm. */
    public static void rescheduleAll(Context c) {
        try {
            synchronized (EventStore.SCHEDULE_LOCK) { // never half of a download (EventStore.applyDownload)
                run(c.getApplicationContext());
            }
        } catch (RuntimeException e) {
            Log.w(TAG, "agenda reschedule failed", e);
        }
    }

    private static void run(Context app) {
        if (!sameElder(app)) return;
        ZonedDateTime now = ZonedDateTime.now(ZoneId.systemDefault());
        List<EventRules.Event> events = reverify(app);
        Set<String> delivered = EventStore.delivered(app);
        tidyCards(app, events, now);

        EventRules.Due due = EventRules.due(events, now, delivered);
        EventStore.addDelivered(app, due.skip, now.toLocalDate());
        for (EventRules.Notice n : due.deliver) deliver(app, n, now);
        if (!due.deliver.isEmpty()) Log.i(TAG, due.deliver.size() + " agenda notice(s) delivered");
        EventStore.addDelivered(app, Collections.<String>emptyList(), now.toLocalDate()); // prune old keys
        EventStore.pruneAcks(app, now.toLocalDate());

        EventVoice.runSoon(app);
        arm(app, now);
    }

    /** Called by EventSync after it stored a new list: the same, right away. */
    static void afterSync(Context c) {
        rescheduleAll(c);
    }

    /** The alarm rang: deliver and speak. */
    static void onAlarm(Context c) {
        rescheduleAll(c);
    }

    /** Another elder on this phone (item 15): the old agenda and its cards go. False when there is none. */
    private static boolean sameElder(Context app) {
        String elder = AbueloStore.elderId(app);
        if (elder.equals(EventStore.elderId(app))) return !elder.isEmpty();
        List<String> ids = new ArrayList<>();
        for (NoticeCenter.NoticeItem it : NoticeCenter.eventItems(app)) ids.add(it.id);
        NoticeCenter.removeEvents(app, ids);
        EventStore.resetFor(app, elder);
        cancelAlarm(app);
        return !elder.isEmpty();
    }

    /**
     * The pairing code may have been made again since an event was accepted: every stored event is
     * checked with the code of now, and one that no longer verifies is dropped (its cards go too).
     * Without a code none is used and none is dropped.
     */
    private static List<EventRules.Event> reverify(Context app) {
        String elder = AbueloStore.elderId(app);
        String code = RemoteStore.pairingCode(app);
        List<EventRules.Event> all = EventStore.events(app);
        // Not linked (no code yet): nothing can be verified, so nothing is used, but nothing is
        // wiped either; the same code back brings the same events back.
        if (code == null || code.isEmpty()) return Collections.emptyList();
        List<EventRules.Event> kept = new ArrayList<>();
        for (EventRules.Event e : all) {
            if (EventSigning.verifies(code, e.canonical(elder), e.sig)) kept.add(e);
        }
        if (kept.size() != all.size()) {
            Log.i(TAG, (all.size() - kept.size()) + " stored event(s) no longer verify with this pairing code");
            EventStore.setEvents(app, kept);
        }
        return kept;
    }

    /**
     * Cards whose events are gone (deleted, or that day is no longer one of theirs, or the notice
     * was switched off) are removed; cards whose event was edited show the new title, place and time.
     */
    private static void tidyCards(Context app, List<EventRules.Event> events, ZonedDateTime now) {
        Map<String, EventRules.Event> byId = new LinkedHashMap<>();
        for (EventRules.Event e : events) byId.put(e.id, e);
        Map<String, NoticeCenter.NoticeItem> shown = new LinkedHashMap<>();
        for (NoticeCenter.NoticeItem it : NoticeCenter.eventItems(app)) shown.put(it.id, it);
        List<String> gone = new ArrayList<>();
        List<NoticeCenter.NoticeItem> edited = new ArrayList<>();
        long nowMs = now.toInstant().toEpochMilli();
        for (EventStore.Card card : EventStore.cards(app).values()) {
            EventRules.Notice current = currentNotice(card, byId, now.getZone());
            NoticeCenter.NoticeItem item = shown.get(card.id);
            if (current == null || item == null || nowMs >= card.endMs()) {
                gone.add(card.id);
                continue;
            }
            EventRules.Event e = current.event;
            long until = current.cardUntil.toInstant().toEpochMilli();
            long start = current.startsAt.toInstant().toEpochMilli();
            String time = EventSigning.timeText(e.time);
            if (!e.title.equals(card.title) || !e.place.equals(card.place) || until != card.untilMs
                    || !time.equals(EventSigning.timeText(card.time))) {
                EventStore.updateCard(app, card.id, k -> k.withContent(e.title, e.place, e.time, until, start));
                edited.add(new NoticeCenter.NoticeItem(card.id, NoticeCenter.KIND_EVENT, e.title, "", e.place,
                        item.timestampMs, item.arrivedAtMs, 1, true, item.seenAtMs, 0L, card.occ.toString(), time, until));
            }
        }
        for (String id : shown.keySet()) {
            if (!EventStore.cards(app).containsKey(id)) gone.add(id); // a card without state (cleared storage)
        }
        NoticeCenter.updateEvents(app, edited);
        NoticeCenter.removeEvents(app, gone);
        EventStore.removeCards(app, gone);
    }

    /** The notice of this card's kind for its occurrence, from the first twin still there; or null. */
    private static EventRules.Notice currentNotice(EventStore.Card card, Map<String, EventRules.Event> byId, ZoneId zone) {
        for (String id : card.twins) {
            EventRules.Event e = byId.get(id);
            if (e == null || !EventRules.isOccurrence(e, card.occ)) continue;
            for (EventRules.Notice n : EventRules.notices(e, card.occ, zone)) {
                if (n.kind == card.kind) return n;
            }
        }
        return null; // also when that notice was switched off: the next one, if any, brings its own card
    }

    /** One notice: its card (replacing the evening one of the same day), «given», the acks. */
    private static void deliver(Context app, EventRules.Notice n, ZonedDateTime now) {
        long nowMs = now.toInstant().toEpochMilli();
        long until = n.cardUntil.toInstant().toEpochMilli();
        long start = n.startsAt.toInstant().toEpochMilli();
        EventStore.Card card = new EventStore.Card(n.cardId(), n.twins, n.occ, n.event.time, n.kind, n.event.title,
                n.event.place, until, start, n.speaksAtNight, 0, 0, nowMs, 0L, false, 0L);
        // The card on her screen first: the voice speaks only for a card it finds there unopened, so
        // its state must never be due before the card is posted.
        NoticeCenter.postEvent(app, new NoticeCenter.NoticeItem(n.cardId(), NoticeCenter.KIND_EVENT, n.event.title, "",
                n.event.place, nowMs, nowMs, 1, true, 0L, 0L, n.occ.toString(), EventSigning.timeText(n.event.time), until));
        EventStore.putCard(app, card);
        EventStore.addDelivered(app, n.keysWithTwins(), null);
        Map<String, String> versions = EventStore.versions(app);
        String field = n.kind == EventRules.Kind.DAY_BEFORE ? EventStore.DAY_BEFORE_AT : EventStore.SAME_DAY_AT;
        for (String id : n.twins) EventStore.ack(app, id, n.occ, field, nowMs, versions.get(id), n.keyFor(id));
    }

    // ---- the one alarm ----

    /** After the voice changed its plans: the alarm for the next notice or voice, nothing else. */
    static void rearm(Context c) {
        synchronized (EventStore.SCHEDULE_LOCK) {
            try {
                arm(c.getApplicationContext(), ZonedDateTime.now(ZoneId.systemDefault()));
            } catch (RuntimeException e) {
                Log.w(TAG, "agenda alarm not armed", e);
            }
        }
    }

    private static void arm(Context app, ZonedDateTime now) {
        List<EventRules.Event> events = verified(app);
        ZonedDateTime next = EventRules.nextFire(events, now, EventStore.delivered(app));
        long at = next == null ? Long.MAX_VALUE : next.toInstant().toEpochMilli();
        long voice = EventVoice.nextLookMs(app);
        if (voice > 0) at = Math.min(at, voice);
        if (at == Long.MAX_VALUE) {
            cancelAlarm(app);
            return;
        }
        at = Math.max(at, now.toInstant().toEpochMilli() + 1_000L);
        if (at == armedAtMs) return;
        AlarmManager am = app.getSystemService(AlarmManager.class);
        if (am == null) return;
        PendingIntent pi = alarmIntent(app);
        try {
            PendingIntent show = PendingIntent.getActivity(app, ALARM_REQUEST, new Intent(app, HomeActivity.class),
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            am.setAlarmClock(new AlarmManager.AlarmClockInfo(at, show), pi);
        } catch (RuntimeException e) {
            Log.w(TAG, "setAlarmClock refused, exact alarm instead", e);
            try {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
            } catch (RuntimeException e2) {
                Log.w(TAG, "exact alarm refused, inexact alarm instead", e2);
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
            }
        }
        armedAtMs = at;
        Log.i(TAG, "next agenda alarm " + Instant.ofEpochMilli(at));
    }

    private static void cancelAlarm(Context app) {
        armedAtMs = 0L;
        AlarmManager am = app.getSystemService(AlarmManager.class);
        if (am != null) am.cancel(alarmIntent(app));
    }

    private static PendingIntent alarmIntent(Context app) {
        Intent i = new Intent(app, SystemEventReceiver.class).setAction(ACTION_EVENT_ALARM);
        return PendingIntent.getBroadcast(app, ALARM_REQUEST, i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    // ---- what PREGUNTAR, the clock and the messages answer read ----

    /**
     * The stored events that verify with her pairing code of now (none without a code, or for
     * another elder). Read-only: reverify is the one that drops the others. Everything she sees or
     * hears reads through here, so a code made again silences the old events at once.
     */
    private static List<EventRules.Event> verified(Context c) {
        String elder = AbueloStore.elderId(c);
        String code = RemoteStore.pairingCode(c);
        if (code == null || code.isEmpty() || !elder.equals(EventStore.elderId(c))) return Collections.emptyList();
        List<EventRules.Event> out = new ArrayList<>();
        for (EventRules.Event e : EventStore.events(c)) {
            if (EventSigning.verifies(code, e.canonical(elder), e.sig)) out.add(e);
        }
        return out;
    }

    /** Her verified events on one day (twins once, by time). */
    static List<EventRules.Event> eventsOn(Context c, LocalDate day) {
        try {
            return EventRules.eventsOn(verified(c), day);
        } catch (RuntimeException e) {
            Log.w(TAG, "agenda unreadable", e);
            return Collections.emptyList();
        }
    }

    /** Days from today to today+days-1 that have events, in order. */
    static Map<LocalDate, List<EventRules.Event>> eventsFrom(Context c, LocalDate today, int days) {
        Map<LocalDate, List<EventRules.Event>> out = new LinkedHashMap<>();
        try {
            List<EventRules.Event> events = verified(c);
            for (int i = 0; i < days; i++) {
                List<EventRules.Event> l = EventRules.eventsOn(events, today.plusDays(i));
                if (!l.isEmpty()) out.put(today.plusDays(i), l);
            }
        } catch (RuntimeException e) {
            Log.w(TAG, "agenda unreadable", e);
        }
        return out;
    }

}
