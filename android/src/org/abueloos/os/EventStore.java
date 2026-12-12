package org.abueloos.os;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Her agenda on the phone (docs/AGENDA.md §6), in device-protected storage so the notices work
 * after a reboot nobody unlocked. Everything goes through one lock:
 * - the events whose signature verified (EventHold decides what she keeps), and per event the
 *   newest signed_at accepted or deleted (EventRules.Seen: an older version put back is refused);
 * - when each held event whose row vanished may be put back again (re-publish back-off);
 * - the notices already given (keys of EventRules.Notice, twins included), pruned two days after
 *   their occurrence;
 * - one state per card on her screens: its content, its end, and its voice (how often spoken, cut
 *   short, when to look again);
 * - the acks for the family, one per event and occurrence, with the notice keys behind them, so a
 *   new schedule in the cloud (which removes the acks) can be answered again;
 * - the refusals to tell the family, once per event and signature (again a day after it was sent,
 *   while the row stays refused), and the clear once her phone accepts that event (EventRefusals).
 */
final class EventStore {
    private static final String TAG = "AbueloAgenda";
    private static final String PREFS = "agenda_v1";
    private static final String K_ELDER = "elder_id";
    private static final String K_EVENTS = "events";
    private static final String K_SIGNED = "max_signed_at";
    private static final String K_DELIVERED = "delivered";
    private static final String K_CARDS = "cards";
    private static final String K_ACKS = "acks";
    private static final String K_REFUSED = "refused";
    private static final String K_ACK_BACKOFF = "ack_backoff_until";
    private static final String K_REFUSAL_BACKOFF = "refusal_backoff_until";
    private static final String K_EVENTS_BACKOFF = "events_backoff_until";
    /** Re-publish back-off: event id -> next try (epoch ms), and «*» -> no re-publish before (42501). */
    private static final String K_REPUBLISH = "republish";
    private static final String ALL_IDS = "*";
    /** Notices given are kept until this many days after their occurrence. */
    private static final int DELIVERED_DAYS = 2;
    /** At most this many acks wait for the cloud (the oldest go first). */
    private static final int MAX_ACKS = 200;
    /**
     * Refusal notes kept: 300 refused active rows and up to 300 tombstones of events she holds, with
     * room to spare, so no note of a standing refusal is ever evicted and sent again each sync.
     */
    private static final int MAX_REFUSED = 900;

    static final String DAY_BEFORE_AT = "day_before_at";
    static final String SAME_DAY_AT = "same_day_at";
    static final String SPOKEN_AT = "spoken_at";
    static final String SEEN_AT = "seen_at";
    private static final String[] ACK_FIELDS = {DAY_BEFORE_AT, SAME_DAY_AT, SPOKEN_AT, SEEN_AT};

    private static final Object LOCK = new Object();
    /**
     * Held by EventScheduler.run and rearm, and by applyDownload: a schedule run sees either the
     * agenda before a download or after it, never half of each. Always taken before LOCK.
     */
    static final Object SCHEDULE_LOCK = new Object();

    private EventStore() {}

    private static SharedPreferences prefs(Context c) {
        Context storage = c.isDeviceProtectedStorage() ? c : c.createDeviceProtectedStorageContext();
        return storage.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    // ---- whose agenda ----

    static String elderId(Context c) {
        synchronized (LOCK) {
            return prefs(c).getString(K_ELDER, "");
        }
    }

    /** Another elder on this phone (or none): everything of the previous one goes. */
    static void resetFor(Context c, String elderId) {
        synchronized (LOCK) {
            prefs(c).edit().clear().putString(K_ELDER, elderId == null ? "" : elderId).apply();
        }
        Log.i(TAG, "agenda reset for a new elder");
    }

    // ---- events ----

    static List<EventRules.Event> events(Context c) {
        synchronized (LOCK) {
            List<EventRules.Event> out = new ArrayList<>();
            JSONArray arr = array(prefs(c).getString(K_EVENTS, "[]"));
            for (int i = 0; i < arr.length(); i++) {
                EventRules.Event e = eventFrom(arr.optJSONObject(i));
                if (e != null) out.add(e);
            }
            return out;
        }
    }

    static void setEvents(Context c, List<EventRules.Event> events) {
        JSONArray arr = new JSONArray();
        for (EventRules.Event e : events) {
            JSONObject o = eventJson(e);
            if (o != null) arr.put(o);
        }
        synchronized (LOCK) {
            prefs(c).edit().putString(K_EVENTS, arr.toString()).apply();
        }
    }

    /** What her phone knows per event besides the version it holds (EventRules.Seen). */
    static Map<String, EventRules.Seen> memory(Context c) {
        synchronized (LOCK) {
            return seen(c);
        }
    }

    /** Callers hold LOCK. */
    private static void storeMemory(Context c, Map<String, EventRules.Seen> memory) {
        JSONObject out = new JSONObject();
        try {
            for (Map.Entry<String, EventRules.Seen> en : memory.entrySet()) {
                EventRules.Seen s = en.getValue();
                JSONObject o = new JSONObject().put("s", s.signedAt).put("d", s.deleted).put("t", s.seenMs)
                        .put("c", s.checkedMs);
                if (!s.delSig.isEmpty()) o.put("ds", s.delSig);
                out.put(en.getKey(), o);
            }
        } catch (JSONException e) {
            return;
        }
        prefs(c).edit().putString(K_SIGNED, out.toString()).apply();
    }

    /**
     * Callers hold LOCK. An entry of the first build was a bare number (seen now); one of round 3
     * had «g» (missing from a download), which is not a deletion: it reads as not deleted.
     */
    private static Map<String, EventRules.Seen> seen(Context c) {
        JSONObject o = object(prefs(c).getString(K_SIGNED, "{}"));
        Map<String, EventRules.Seen> out = new LinkedHashMap<>();
        long now = System.currentTimeMillis();
        for (Iterator<String> it = o.keys(); it.hasNext(); ) {
            String id = it.next();
            JSONObject e = o.optJSONObject(id);
            if (e != null) {
                out.put(id, new EventRules.Seen(e.optLong("s", 0L), e.optBoolean("d", false), e.optString("ds", ""),
                        e.optLong("t", now), e.optLong("c", 0L)));
            } else if (o.optLong(id, 0L) > 0) {
                out.put(id, new EventRules.Seen(o.optLong(id, 0L), false, "", now, 0L));
            }
        }
        return out;
    }

    // ---- re-publish back-off (EventHold.republishBatch) ----

    static Map<String, Long> republishNextTry(Context c) {
        synchronized (LOCK) {
            JSONObject o = object(prefs(c).getString(K_REPUBLISH, "{}"));
            Map<String, Long> out = new LinkedHashMap<>();
            for (Iterator<String> it = o.keys(); it.hasNext(); ) {
                String id = it.next();
                if (!ALL_IDS.equals(id)) out.put(id, o.optLong(id, 0L));
            }
            return out;
        }
    }

    static long republishBlockedUntil(Context c) {
        synchronized (LOCK) {
            return object(prefs(c).getString(K_REPUBLISH, "{}")).optLong(ALL_IDS, 0L);
        }
    }

    /** id is not tried again before nextMs (ALL_IDS: nothing is); entries long past are dropped. */
    static void setRepublishNext(Context c, String id, long nextMs) {
        synchronized (LOCK) {
            JSONObject o = object(prefs(c).getString(K_REPUBLISH, "{}"));
            long now = System.currentTimeMillis();
            List<String> old = new ArrayList<>();
            for (Iterator<String> it = o.keys(); it.hasNext(); ) {
                String k = it.next();
                if (o.optLong(k, 0L) < now - EventHold.REPUBLISH_NOT_PILOT_MS) old.add(k);
            }
            for (String k : old) o.remove(k);
            try {
                o.put(id, nextMs);
            } catch (JSONException e) {
                return;
            }
            prefs(c).edit().putString(K_REPUBLISH, o.toString()).apply();
        }
    }

    // ---- notices given ----

    static Set<String> delivered(Context c) {
        synchronized (LOCK) {
            Set<String> out = new LinkedHashSet<>();
            JSONArray arr = array(prefs(c).getString(K_DELIVERED, "[]"));
            for (int i = 0; i < arr.length(); i++) out.add(arr.optString(i, ""));
            out.remove("");
            return out;
        }
    }

    static void addDelivered(Context c, Collection<String> keys, LocalDate today) {
        if (keys.isEmpty() && today == null) return;
        synchronized (LOCK) {
            Set<String> all = delivered(c);
            all.addAll(keys);
            JSONArray arr = new JSONArray();
            for (String k : all) {
                LocalDate occ = EventRules.occOfKey(k);
                if (today != null && occ != null && occ.isBefore(today.minusDays(DELIVERED_DAYS))) continue;
                arr.put(k);
            }
            prefs(c).edit().putString(K_DELIVERED, arr.toString()).apply();
        }
    }

    // ---- cards ----

    /** The state of one card on her screens (immutable: the with… methods return a copy). */
    static final class Card {
        final String id;
        final List<String> twins;
        final LocalDate occ;
        final LocalTime time;
        final EventRules.Kind kind;
        final String title;
        final String place;
        final long untilMs;
        final long startMs;
        final boolean speaksAtNight;
        final int spoken;
        final int cut;
        /** When the voice looks at this card again (0 = never). */
        final long nextVoiceMs;
        /** When the last sentence started (0 = none waiting for its end). */
        final long speakingSinceMs;
        final boolean vibrated;
        final long seenMs;

        Card(String id, List<String> twins, LocalDate occ, LocalTime time, EventRules.Kind kind, String title,
             String place, long untilMs, long startMs, boolean speaksAtNight, int spoken, int cut, long nextVoiceMs,
             long speakingSinceMs, boolean vibrated, long seenMs) {
            this.id = id;
            this.twins = Collections.unmodifiableList(new ArrayList<>(twins));
            this.occ = occ;
            this.time = time;
            this.kind = kind;
            this.title = title;
            this.place = place == null ? "" : place;
            this.untilMs = untilMs;
            this.startMs = startMs;
            this.speaksAtNight = speaksAtNight;
            this.spoken = spoken;
            this.cut = cut;
            this.nextVoiceMs = nextVoiceMs;
            this.speakingSinceMs = speakingSinceMs;
            this.vibrated = vibrated;
            this.seenMs = seenMs;
        }

        boolean timedSameDay() {
            return kind == EventRules.Kind.SAME_DAY && time != null;
        }

        long endMs() {
            return EventRules.cardEndMs(untilMs, seenMs);
        }

        Card withVoice(int spokenN, int cutN, long next, long speakingSince, boolean vib) {
            return new Card(id, twins, occ, time, kind, title, place, untilMs, startMs, speaksAtNight, spokenN, cutN,
                    next, speakingSince, vib, seenMs);
        }

        Card withSeen(long at) {
            return new Card(id, twins, occ, time, kind, title, place, untilMs, startMs, speaksAtNight, spoken, cut,
                    0L, 0L, vibrated, seenMs > 0 ? seenMs : at);
        }

        Card withContent(String t, String p, LocalTime tm, long until, long start) {
            return new Card(id, twins, occ, tm, kind, t, p, until, start, speaksAtNight, spoken, cut, nextVoiceMs,
                    speakingSinceMs, vibrated, seenMs);
        }
    }

    static Map<String, Card> cards(Context c) {
        synchronized (LOCK) {
            Map<String, Card> out = new LinkedHashMap<>();
            JSONObject o = object(prefs(c).getString(K_CARDS, "{}"));
            for (Iterator<String> it = o.keys(); it.hasNext(); ) {
                String id = it.next();
                Card card = cardFrom(id, o.optJSONObject(id));
                if (card != null) out.put(id, card);
            }
            return out;
        }
    }

    static Card card(Context c, String id) {
        return cards(c).get(id);
    }

    static void putCard(Context c, Card card) {
        synchronized (LOCK) {
            JSONObject o = object(prefs(c).getString(K_CARDS, "{}"));
            try {
                o.put(card.id, cardJson(card));
            } catch (JSONException e) {
                Log.w(TAG, "card not saved", e);
                return;
            }
            prefs(c).edit().putString(K_CARDS, o.toString()).apply();
        }
    }

    /**
     * Read-change-write of one card under the lock, so the voice (main thread) and the sync thread
     * never overwrite each other's change. change gets the current card and returns the new one
     * (or null to leave it); nothing happens when the card is gone.
     */
    static Card updateCard(Context c, String id, java.util.function.UnaryOperator<Card> change) {
        synchronized (LOCK) {
            Card now = card(c, id);
            if (now == null) return null;
            Card next = change.apply(now);
            if (next != null) putCard(c, next);
            return next;
        }
    }

    static void removeCards(Context c, Collection<String> ids) {
        if (ids.isEmpty()) return;
        synchronized (LOCK) {
            JSONObject o = object(prefs(c).getString(K_CARDS, "{}"));
            for (String id : ids) o.remove(id);
            prefs(c).edit().putString(K_CARDS, o.toString()).apply();
        }
    }

    /** She opened the card: no more voice, an ack «seen» for every twin, and its end comes closer. */
    static void noteSeen(Context c, String cardId, long nowMs) {
        Card before = card(c, cardId);
        if (before == null || before.seenMs > 0) return;
        Card card = updateCard(c, cardId, k -> k.seenMs > 0 ? null : k.withSeen(nowMs));
        if (card == null) return;
        Map<String, String> versions = versions(c);
        for (String id : card.twins) ack(c, id, card.occ, SEEN_AT, nowMs, versions.get(id), null);
    }

    // ---- acks for the family ----

    static Map<String, String> versions(Context c) {
        Map<String, String> out = new LinkedHashMap<>();
        for (EventRules.Event e : events(c)) out.put(e.id, e.version);
        return out;
    }

    /**
     * Records one time of one occurrence (the first one wins, as in the cloud) and marks the row to
     * be sent. noticeKey: the notice behind a day_before_at or same_day_at, kept for a new schedule.
     */
    static void ack(Context c, String eventId, LocalDate occ, String field, long atMs, String version,
                    String noticeKey) {
        if (eventId == null || occ == null || version == null) return;
        synchronized (LOCK) {
            JSONObject all = object(prefs(c).getString(K_ACKS, "{}"));
            String key = eventId + "|" + occ;
            JSONObject row = all.optJSONObject(key);
            try {
                if (row == null) row = new JSONObject().put("event_id", eventId).put("occ", occ.toString());
                if (!row.has(field)) row.put(field, Instant.ofEpochMilli(atMs).toString());
                if (noticeKey != null) row.put(field + "_key", noticeKey);
                row.put("version", version);
                row.put("pending", true);
                row.put("queued_ms", System.currentTimeMillis());
                all.put(key, row);
            } catch (JSONException e) {
                return;
            }
            prefs(c).edit().putString(K_ACKS, trimAcks(all).toString()).apply();
        }
    }

    /** Rows waiting for the cloud, as PostgREST rows (every key in every row, explicit nulls). */
    static List<JSONObject> pendingAckRows(Context c, String zone) {
        List<JSONObject> out = new ArrayList<>();
        synchronized (LOCK) {
            JSONObject all = object(prefs(c).getString(K_ACKS, "{}"));
            for (Iterator<String> it = all.keys(); it.hasNext(); ) {
                JSONObject row = all.optJSONObject(it.next());
                if (row == null || !row.optBoolean("pending", false)) continue;
                try {
                    JSONObject r = new JSONObject()
                            .put("event_id", row.optString("event_id"))
                            .put("occurrence_date", row.optString("occ"))
                            .put("event_version", row.optString("version"))
                            .put("phone_zone", zone == null ? "" : zone);
                    for (String f : ACK_FIELDS) r.put(f, row.has(f) ? row.optString(f) : JSONObject.NULL);
                    out.add(r);
                } catch (JSONException ignored) {
                    // one odd row is skipped; the others still go
                }
            }
        }
        return out;
    }

    /** The cloud took this row (or refused it for good): not pending any more, unless it changed since. */
    static void ackSettled(Context c, JSONObject sent) {
        synchronized (LOCK) {
            JSONObject all = object(prefs(c).getString(K_ACKS, "{}"));
            String key = sent.optString("event_id") + "|" + sent.optString("occurrence_date");
            JSONObject row = all.optJSONObject(key);
            if (row == null) return;
            for (String f : ACK_FIELDS) {
                boolean had = !sent.isNull(f);
                if (row.has(f) != had) return; // a time was added after it was sent: send it again
            }
            if (!row.optString("version").equals(sent.optString("event_version"))) return;
            try {
                row.put("pending", false);
                all.put(key, row);
            } catch (JSONException e) {
                return;
            }
            prefs(c).edit().putString(K_ACKS, all.toString()).apply();
        }
    }

    /**
     * One sync's decision (EventHold.apply) stored at once, under SCHEDULE_LOCK so EventScheduler.run
     * never sees the new events with the old «given» or the other way round: acks of events with a
     * new schedule (or back in the list), the new list (exactly what EventHold kept: nothing is
     * dropped here), the evening notices that no longer count as given, the memory, and the refusal
     * notes (clears for what verified now, forgotten for rows that vanished, the new refusals).
     */
    static void applyDownload(Context c, EventHold.Result r, LocalDate today) {
        synchronized (SCHEDULE_LOCK) {
            Map<String, EventRules.Event> before = new LinkedHashMap<>();
            for (EventRules.Event e : events(c)) before.put(e.id, e);
            Set<String> delivered = delivered(c);
            List<String> forget = new ArrayList<>();
            for (EventRules.Event e : r.held) {
                EventRules.Event prev = before.get(e.id);
                // Also an event back in the list (a new pairing code, a re-published row): its acks may
                // hold the times of an older schedule (rows of this version are kept).
                if (prev == null || !prev.version.equals(e.version)) forget.addAll(rescheduled(c, e, delivered, today));
            }
            setEvents(c, r.held);
            removeDelivered(c, forget);
            synchronized (LOCK) {
                storeMemory(c, r.memory);
            }
            forgetRefusals(c, r.forgotten);
            accepted(c, r.accepted);
            for (String[] ref : r.refused) {
                if (refuse(c, ref[0], ref[1], ref[2])) Log.w(TAG, "agenda event refused (" + ref[2] + ")");
            }
        }
    }

    /**
     * The cloud has a new schedule for this event (it removed the acks from yesterday on): each ack
     * row of another version is redone by EventRules.reschedule (the notices her phone gave that the
     * new schedule still has go again with the new version; the rest is forgotten). Returns the
     * evening notices that no longer count as given; the caller forgets them after storing the new
     * events (applyDownload).
     */
    static List<String> rescheduled(Context c, EventRules.Event e, Set<String> delivered, LocalDate today) {
        ZoneId zone = ZoneId.systemDefault();
        List<String> forget = new ArrayList<>();
        synchronized (LOCK) {
            JSONObject all = object(prefs(c).getString(K_ACKS, "{}"));
            boolean changed = false;
            for (Iterator<String> it = all.keys(); it.hasNext(); ) {
                String key = it.next();
                JSONObject row = all.optJSONObject(key);
                if (row == null || !e.id.equals(row.optString("event_id"))) continue;
                if (e.version.equals(row.optString("version"))) continue;
                LocalDate occ = parseDate(row.optString("occ"));
                if (occ == null || occ.isBefore(today.minusDays(1))) continue; // the cloud kept older ones
                EventRules.AckChange ch = EventRules.reschedule(e, occ, timesOf(row), zone, delivered);
                forget.addAll(ch.forget);
                changed = true;
                if (ch.kept == null) {
                    it.remove();
                    continue;
                }
                if (ch.kept.dayBefore == null) drop(row, DAY_BEFORE_AT);
                if (ch.kept.sameDay == null) drop(row, SAME_DAY_AT);
                if (ch.kept.spoken == null) drop(row, SPOKEN_AT);
                if (ch.kept.seen == null) drop(row, SEEN_AT);
                try {
                    row.put("version", e.version).put("pending", true);
                } catch (JSONException ex) {
                    it.remove();
                }
            }
            if (changed) prefs(c).edit().putString(K_ACKS, all.toString()).apply();
        }
        return forget;
    }

    /** The times of one stored ack row (EventRules.AckTimes: unreadable notice times first, unreadable «said»/«seen» last). */
    private static EventRules.AckTimes timesOf(JSONObject row) {
        return new EventRules.AckTimes(
                row.has(DAY_BEFORE_AT) ? epochMs(row.optString(DAY_BEFORE_AT), Long.MIN_VALUE) : null,
                row.has(DAY_BEFORE_AT + "_key") ? row.optString(DAY_BEFORE_AT + "_key") : null,
                row.has(SAME_DAY_AT) ? epochMs(row.optString(SAME_DAY_AT), Long.MIN_VALUE) : null,
                row.has(SAME_DAY_AT + "_key") ? row.optString(SAME_DAY_AT + "_key") : null,
                row.has(SPOKEN_AT) ? epochMs(row.optString(SPOKEN_AT), Long.MAX_VALUE) : null,
                row.has(SEEN_AT) ? epochMs(row.optString(SEEN_AT), Long.MAX_VALUE) : null);
    }

    private static void drop(JSONObject row, String field) {
        row.remove(field);
        row.remove(field + "_key");
    }

    /** These notices count as not given any more (an evening notice whose event time changed, E1). */
    private static void removeDelivered(Context c, Collection<String> keys) {
        if (keys.isEmpty()) return;
        synchronized (LOCK) {
            Set<String> all = delivered(c);
            if (!all.removeAll(keys)) return;
            prefs(c).edit().putString(K_DELIVERED, new JSONArray(all).toString()).apply();
        }
    }

    /** Rows the cloud would skip anyway (older than ACK_DAYS_BACK) and settled rows of past days go. */
    static void pruneAcks(Context c, LocalDate today) {
        synchronized (LOCK) {
            JSONObject all = object(prefs(c).getString(K_ACKS, "{}"));
            boolean changed = false;
            for (Iterator<String> it = all.keys(); it.hasNext(); ) {
                JSONObject row = all.optJSONObject(it.next());
                LocalDate occ = row == null ? null : parseDate(row.optString("occ"));
                if (occ == null || occ.isBefore(today.minusDays(EventRules.ACK_DAYS_BACK))) {
                    it.remove();
                    changed = true;
                }
            }
            if (changed) prefs(c).edit().putString(K_ACKS, all.toString()).apply();
        }
    }

    private static JSONObject trimAcks(JSONObject all) {
        if (all.length() <= MAX_ACKS) return all;
        List<String> keys = new ArrayList<>();
        for (Iterator<String> it = all.keys(); it.hasNext(); ) keys.add(it.next());
        keys.sort((a, b) -> Long.compare(all.optJSONObject(a).optLong("queued_ms"), all.optJSONObject(b).optLong("queued_ms")));
        for (int i = 0; i < keys.size() - MAX_ACKS; i++) all.remove(keys.get(i));
        return all;
    }

    // ---- refusals for the family ----

    /**
     * Records a refusal once per (event, signature); true when it is new and must be sent. One already
     * sent is queued again EventRefusals.RESEND_MS after it was sent (the family must see it even if the
     * cloud lost the row), still returning false.
     */
    static boolean refuse(Context c, String eventId, String sig, String reason) {
        synchronized (LOCK) {
            JSONObject all = object(prefs(c).getString(K_REFUSED, "{}"));
            EventRefusals.Note old = note(all.optJSONObject(eventId));
            EventRefusals.Note now = EventRefusals.refused(old, sig, reason, System.currentTimeMillis());
            if (now == old) return false;
            if (!putNote(all, eventId, now)) return false;
            evictOverflow(all);
            prefs(c).edit().putString(K_REFUSED, all.toString()).apply();
            return EventRefusals.isNew(old, now);
        }
    }

    /**
     * These events verified now: a refusal kept for one of them becomes a clear for the family (its
     * row in the cloud loses the sig, so the family apps stop showing it), and a later bad version is
     * new again.
     */
    static void accepted(Context c, Collection<String> eventIds) {
        synchronized (LOCK) {
            JSONObject all = object(prefs(c).getString(K_REFUSED, "{}"));
            boolean changed = false;
            long now = System.currentTimeMillis();
            for (String id : eventIds) {
                EventRefusals.Note old = note(all.optJSONObject(id));
                EventRefusals.Note next = EventRefusals.accepted(old, now);
                if (next != old) changed |= putNote(all, id, next);
            }
            if (changed) prefs(c).edit().putString(K_REFUSED, all.toString()).apply();
        }
    }

    /** The row vanished, and its refusal row with it (FK cascade): nothing of it is sent any more. */
    static void forgetRefusals(Context c, Collection<String> eventIds) {
        if (eventIds.isEmpty()) return;
        synchronized (LOCK) {
            JSONObject all = object(prefs(c).getString(K_REFUSED, "{}"));
            boolean changed = false;
            for (String id : eventIds) changed |= all.remove(id) != null;
            if (changed) prefs(c).edit().putString(K_REFUSED, all.toString()).apply();
        }
    }

    /** Every refusal note, by event id (EventHold.requeueLost reads them). */
    static Map<String, EventRefusals.Note> refusalNotes(Context c) {
        synchronized (LOCK) {
            JSONObject all = object(prefs(c).getString(K_REFUSED, "{}"));
            Map<String, EventRefusals.Note> out = new LinkedHashMap<>();
            for (Iterator<String> it = all.keys(); it.hasNext(); ) {
                String id = it.next();
                EventRefusals.Note n = note(all.optJSONObject(id));
                if (n != null) out.put(id, n);
            }
            return out;
        }
    }

    /** The cloud lost or changed these refusals: their notes go again with the next upload (PH16). */
    static void requeueRefusals(Context c, Collection<String> eventIds) {
        if (eventIds.isEmpty()) return;
        synchronized (LOCK) {
            JSONObject all = object(prefs(c).getString(K_REFUSED, "{}"));
            boolean changed = false;
            for (String id : eventIds) {
                EventRefusals.Note n = note(all.optJSONObject(id));
                if (n == null || n.isClear() || n.pending) continue;
                changed |= putNote(all, id, EventRefusals.requeued(n));
            }
            if (changed) prefs(c).edit().putString(K_REFUSED, all.toString()).apply();
        }
    }

    static List<JSONObject> pendingRefusalRows(Context c, String elderId) {
        List<JSONObject> out = new ArrayList<>();
        synchronized (LOCK) {
            JSONObject all = object(prefs(c).getString(K_REFUSED, "{}"));
            for (Iterator<String> it = all.keys(); it.hasNext(); ) {
                String id = it.next();
                EventRefusals.Note n = note(all.optJSONObject(id));
                if (n == null || !n.pending) continue;
                try {
                    out.add(new JSONObject().put("event_id", id).put("elder_id", elderId).put("sig", n.sig)
                            .put("reason", n.reason));
                } catch (JSONException ignored) {
                    // skipped
                }
            }
        }
        return out;
    }

    /**
     * Refusal rows of the cloud that still hold the sig of an event her phone verified now
     * (EventRefusals.staleInCloud, {event_id, reason}): each gets a clear to send, unless one waits.
     */
    static void clearInCloud(Context c, List<String[]> stale) {
        if (stale.isEmpty()) return;
        synchronized (LOCK) {
            JSONObject all = object(prefs(c).getString(K_REFUSED, "{}"));
            boolean changed = false;
            long now = System.currentTimeMillis();
            for (String[] row : stale) {
                EventRefusals.Note old = note(all.optJSONObject(row[0]));
                EventRefusals.Note next = EventRefusals.clearFor(old, row[1], now);
                if (next != old) changed |= putNote(all, row[0], next);
            }
            if (!changed) return;
            evictOverflow(all);
            prefs(c).edit().putString(K_REFUSED, all.toString()).apply();
        }
    }

    /** Over MAX_REFUSED notes: the oldest one already sent goes first, a note still waiting to go last. */
    private static void evictOverflow(JSONObject all) {
        while (all.length() > MAX_REFUSED) {
            String drop = null;
            for (Iterator<String> it = all.keys(); it.hasNext() && drop == null; ) {
                String id = it.next();
                EventRefusals.Note n = note(all.optJSONObject(id));
                if (n == null || !n.pending) drop = id;
            }
            all.remove(drop != null ? drop : all.keys().next());
        }
    }

    /** The cloud took this row: a refusal is marked sent, a clear is forgotten; a newer note stays queued. */
    static void refusalSettled(Context c, JSONObject sent) {
        synchronized (LOCK) {
            JSONObject all = object(prefs(c).getString(K_REFUSED, "{}"));
            String id = sent.optString("event_id");
            EventRefusals.Note old = note(all.optJSONObject(id));
            EventRefusals.Note next = EventRefusals.settled(old, sent.optString("sig"), sent.optString("reason"),
                    System.currentTimeMillis());
            if (next == old) return;
            if (next == null) {
                all.remove(id);
            } else if (!putNote(all, id, next)) {
                return;
            }
            prefs(c).edit().putString(K_REFUSED, all.toString()).apply();
        }
    }

    /** A stored note (null for none). Notes from before the clears had no «sent»: «at» stands in. */
    private static EventRefusals.Note note(JSONObject o) {
        if (o == null) return null;
        return new EventRefusals.Note(o.optString("sig"), o.optString("reason"), o.optBoolean("pending", false),
                o.optLong("at", 0L), o.optLong("sent", 0L));
    }

    private static boolean putNote(JSONObject all, String id, EventRefusals.Note n) {
        try {
            all.put(id, new JSONObject().put("sig", n.sig).put("reason", n.reason).put("pending", n.pending)
                    .put("at", n.atMs).put("sent", n.sentMs));
            return true;
        } catch (JSONException e) {
            return false;
        }
    }

    // ---- back-off when the cloud has no agenda tables (an older server) ----

    static long backoffUntil(Context c, String what) {
        synchronized (LOCK) {
            return prefs(c).getLong(backoffKey(what), 0L);
        }
    }

    static void setBackoffUntil(Context c, String what, long untilMs) {
        synchronized (LOCK) {
            prefs(c).edit().putLong(backoffKey(what), untilMs).apply();
        }
    }

    private static String backoffKey(String what) {
        switch (what) {
            case "acks": return K_ACK_BACKOFF;
            case "refusals": return K_REFUSAL_BACKOFF;
            default: return K_EVENTS_BACKOFF;
        }
    }

    // ---- JSON ----

    private static JSONObject eventJson(EventRules.Event e) {
        try {
            return new JSONObject().put("id", e.id).put("title", e.title).put("place", e.place)
                    .put("date", e.date.toString()).put("time", EventSigning.timeText(e.time))
                    .put("repeat", e.repeatText()).put("before", e.dayBefore).put("same", e.sameDay)
                    .put("lead", e.leadMin).put("version", e.version).put("sig", e.sig).put("signed_at", e.signedAt);
        } catch (JSONException ex) {
            return null;
        }
    }

    private static EventRules.Event eventFrom(JSONObject o) {
        if (o == null) return null;
        return EventRules.parse(o.optString("id"), o.optString("title"), o.optString("place"), o.optString("date"),
                o.optString("time"), o.optString("repeat"), o.optBoolean("before", true), o.optBoolean("same", true),
                o.optInt("lead", 60), o.optString("version"), o.optString("sig"), o.optLong("signed_at", 0L));
    }

    private static JSONObject cardJson(Card k) throws JSONException {
        JSONArray twins = new JSONArray();
        for (String t : k.twins) twins.put(t);
        return new JSONObject().put("twins", twins).put("occ", k.occ.toString())
                .put("time", EventSigning.timeText(k.time)).put("kind", k.kind.name()).put("title", k.title)
                .put("place", k.place).put("until", k.untilMs).put("start", k.startMs).put("night", k.speaksAtNight)
                .put("spoken", k.spoken).put("cut", k.cut).put("next", k.nextVoiceMs)
                .put("speaking", k.speakingSinceMs).put("vibrated", k.vibrated).put("seen", k.seenMs);
    }

    private static Card cardFrom(String id, JSONObject o) {
        if (o == null) return null;
        LocalDate occ = parseDate(o.optString("occ"));
        if (occ == null) return null;
        List<String> twins = new ArrayList<>();
        JSONArray t = o.optJSONArray("twins");
        for (int i = 0; t != null && i < t.length(); i++) twins.add(t.optString(i));
        LocalTime time = null;
        String tm = o.optString("time");
        try {
            if (!tm.isEmpty()) time = LocalTime.parse(tm);
        } catch (DateTimeParseException e) {
            return null;
        }
        EventRules.Kind kind = "DAY_BEFORE".equals(o.optString("kind")) ? EventRules.Kind.DAY_BEFORE : EventRules.Kind.SAME_DAY;
        return new Card(id, twins, occ, time, kind, o.optString("title"), o.optString("place"), o.optLong("until"),
                o.optLong("start"), o.optBoolean("night"), o.optInt("spoken"), o.optInt("cut"), o.optLong("next"),
                o.optLong("speaking"), o.optBoolean("vibrated"), o.optLong("seen"));
    }

    /** An ack time (ISO instant) in epoch ms, or orElse when it cannot be read. */
    private static long epochMs(String iso, long orElse) {
        try {
            return Instant.parse(iso).toEpochMilli();
        } catch (DateTimeParseException e) {
            return orElse;
        }
    }

    static LocalDate parseDate(String s) {
        try {
            return s == null || s.isEmpty() ? null : LocalDate.parse(s);
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    private static JSONArray array(String raw) {
        try {
            return new JSONArray(raw);
        } catch (JSONException e) {
            Log.w(TAG, "agenda list unreadable, starting empty");
            return new JSONArray();
        }
    }

    private static JSONObject object(String raw) {
        try {
            return new JSONObject(raw);
        } catch (JSONException e) {
            Log.w(TAG, "agenda map unreadable, starting empty");
            return new JSONObject();
        }
    }
}
