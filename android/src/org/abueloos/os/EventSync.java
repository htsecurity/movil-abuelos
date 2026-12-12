package org.abueloos.os;

import android.content.Context;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Her agenda and the cloud (migration 014, docs/AGENDA.md §6), run by FamilySyncClient on its
 * thread. One sync:
 * 1. reads the active events (no date filter) and, for the held events missing from a complete
 *    download, their rows by id (at most two GETs of 50);
 * 2. EventHold decides what she keeps: a verified newer version or a verified newer deletion are the
 *    only things that change what she holds; anything else is refused and she keeps her version;
 * 3. stores it, then puts back the signed rows she holds whose row vanished (re-publish);
 * 4. reads her refusals in the cloud when needed: clears those of a sig she verified (an event or a
 *    deletion) and those of an event she neither holds nor refused now, and queues again the notes
 *    the cloud lost or changed;
 * 5. sends the refusals and the acks. A refused batch is retried row by row; a row stays queued
 *    unless the cloud took it, or judged it (400/409/422) while another passed.
 * Not paired: refusals ('unpaired') only; her stored agenda stays as it is.
 */
final class EventSync {
    private static final long MISSING_TABLE_BACKOFF_MS = 60 * 60_000L;
    private static final String SELECT = "id,title,place,event_date,event_time,repeat,remind_day_before,"
            + "remind_same_day,lead_minutes,schedule_changed_at,sig,signed_at";
    private static final String UPSERT = "resolution=merge-duplicates,return=minimal";
    /** The re-publish never overwrites a row that is there (it only puts back one that vanished). */
    private static final String PUT_BACK = "resolution=ignore-duplicates,return=minimal";
    private static final int ZONE_MAX = 64;
    /** One refusal row per event: 014's 300 active ones and the deleted ones it still keeps. */
    private static final int REFUSALS_READ_MAX = 1000;

    private EventSync() {}

    static void syncSafely(Context c, String elderId) {
        try {
            sync(c, elderId);
        } catch (JSONException | RuntimeException e) {
            Log.w(EventScheduler.TAG, "agenda sync skipped: " + e.getClass().getSimpleName());
        }
    }

    private static void sync(Context c, String elderId) throws JSONException {
        if (!elderId.equals(EventStore.elderId(c))) EventScheduler.rescheduleAll(c); // a new elder: start clean
        if (!elderId.equals(EventStore.elderId(c))) return;
        long now = System.currentTimeMillis();
        if (EventStore.backoffUntil(c, "events") <= now) fetch(c, elderId);
        upload(c, "refusals", "elder_event_refusals?on_conflict=event_id", EventStore.pendingRefusalRows(c, elderId));
        upload(c, "acks", "elder_event_acks?on_conflict=event_id,occurrence_date",
                EventStore.pendingAckRows(c, zoneText(ZoneId.systemDefault().getId())));
        EventScheduler.afterSync(c);
    }

    private static void fetch(Context c, String elderId) throws JSONException {
        LocalDate today = LocalDate.now(ZoneId.systemDefault());
        // Every active row, with no date filter: nothing the cloud row says about its own date decides
        // what she keeps (EventHold). 014 keeps at most 300 active rows.
        String q = "elder_events?select=" + SELECT + "&elder_id=eq." + CloudApi.enc(elderId)
                + "&active=is.true&order=event_date.asc,id.asc&limit=" + (EventRules.MAX_EVENTS + 1);
        CloudApi.Response r = CloudApi.rest(c, "GET", q, null, null);
        if (r.missingTable()) {
            EventStore.setBackoffUntil(c, "events", System.currentTimeMillis() + MISSING_TABLE_BACKOFF_MS);
            return;
        }
        if (!r.ok()) return; // keep what she has
        JSONArray rows = new JSONArray(r.body);
        List<EventHold.Row> download = new ArrayList<>();
        for (int i = 0; i < rows.length(); i++) {
            JSONObject o = rows.optJSONObject(i);
            if (o != null) download.add(row(o, true));
        }
        boolean complete = rows.length() <= EventRules.MAX_EVENTS;
        String code = RemoteStore.pairingCode(c);
        boolean paired = code != null && !code.isEmpty();
        List<EventRules.Event> held = EventStore.events(c);
        Map<String, EventRules.Seen> memory = EventStore.memory(c);
        Map<String, EventHold.ById> byId = paired
                ? readById(c, elderId, held, memory, download, complete, today) : new HashMap<>();
        long now = System.currentTimeMillis();
        EventHold.Result res = EventHold.apply(elderId, code, held, memory, download, complete, byId, today, now);
        if (!res.paired) {
            for (String[] ref : res.refused) EventStore.refuse(c, ref[0], ref[1], ref[2]);
            Log.i(EventScheduler.TAG, "agenda: phone not linked, " + res.refused.size() + " event(s) not shown");
            return;
        }
        EventStore.applyDownload(c, res, today);
        Log.i(EventScheduler.TAG, "agenda: " + res.held.size() + " event(s), " + res.refused.size() + " refused, "
                + byId.size() + " read by id, " + res.republish.size() + " to put back");
        try {
            republish(c, elderId, res.republish);
        } catch (RuntimeException e) {
            Log.w(EventScheduler.TAG, "agenda put-back skipped: " + e.getClass().getSimpleName());
        }
        try {
            readRefusals(c, elderId, res);
        } catch (RuntimeException e) {
            // Never in the way of the acks and the notices: the next sync reads the refusals again.
            Log.w(EventScheduler.TAG, "agenda refusals read skipped: " + e.getClass().getSimpleName());
        }
    }

    /**
     * The rows of the held events missing from a complete download, read by id (EventHold.byIdBatch):
     * an answered GET gives every id asked its row or NO_ROW; a failed one decides nothing.
     */
    private static Map<String, EventHold.ById> readById(Context c, String elderId, List<EventRules.Event> held,
                                                        Map<String, EventRules.Seen> memory,
                                                        List<EventHold.Row> download, boolean complete,
                                                        LocalDate today) {
        Map<String, EventHold.ById> out = new HashMap<>();
        List<String> ids = new ArrayList<>();
        for (int i = 0; i < Math.min(download.size(), EventRules.MAX_EVENTS); i++) ids.add(download.get(i).id);
        List<String> batch = EventHold.byIdBatch(EventHold.missing(held, ids, complete, today), memory);
        for (List<String> chunk : EventHold.chunks(batch)) {
            String q = "elder_events?select=" + SELECT + ",active&elder_id=eq." + CloudApi.enc(elderId)
                    + "&id=in.(" + String.join(",", chunk) + ")";
            CloudApi.Response r = CloudApi.rest(c, "GET", q, null, null);
            if (!r.ok()) continue; // decides nothing: kept as they are
            Map<String, EventHold.Row> found = new HashMap<>();
            try {
                JSONArray rows = new JSONArray(r.body);
                for (int i = 0; i < rows.length(); i++) {
                    JSONObject o = rows.optJSONObject(i);
                    if (o != null) found.put(text(o, "id"), row(o, false));
                }
            } catch (JSONException e) {
                continue;
            }
            for (String id : chunk) out.put(id, EventHold.ById.of(found.get(id)));
        }
        return out;
    }

    /** One elder_events row as EventHold reads it. activeOnly: the active download (no active column). */
    private static EventHold.Row row(JSONObject o, boolean activeOnly) {
        return new EventHold.Row(text(o, "id"), text(o, "title"), text(o, "place"), text(o, "event_date"),
                o.isNull("event_time") ? null : text(o, "event_time"), text(o, "repeat"),
                o.optBoolean("remind_day_before", true), o.optBoolean("remind_same_day", true),
                o.optInt("lead_minutes", 0), text(o, "schedule_changed_at"), text(o, "sig"),
                o.optLong("signed_at", 0L), activeOnly || o.optBoolean("active", true));
    }

    /**
     * Puts back, as it was signed, each held event whose row vanished (EventHold.republishBatch: at
     * most 5 a sync, each id at most every 10 min). ignore-duplicates: a row that is there is never
     * touched. 42501 (the elder left the pilot family): nothing is tried again for an hour.
     */
    private static void republish(Context c, String elderId, List<EventRules.Event> candidates) {
        long now = System.currentTimeMillis();
        List<EventRules.Event> batch = EventHold.republishBatch(candidates, EventStore.republishNextTry(c),
                EventStore.republishBlockedUntil(c), now);
        for (EventRules.Event e : batch) {
            JSONObject body;
            try {
                body = signedRow(elderId, e);
            } catch (JSONException ex) {
                continue;
            }
            CloudApi.Response r = CloudApi.rest(c, "POST", "elder_events?on_conflict=id",
                    new JSONArray().put(body).toString(), PUT_BACK);
            EventStore.setRepublishNext(c, e.id, now + EventHold.REPUBLISH_EVERY_MS);
            if (r.ok()) {
                Log.i(EventScheduler.TAG, "agenda: an event whose row vanished was put back");
            } else if (r.body.contains("42501")) {
                EventStore.setRepublishNext(c, "*", now + EventHold.REPUBLISH_NOT_PILOT_MS);
                Log.w(EventScheduler.TAG, "agenda put-back refused (42501): not tried for an hour");
                return;
            } else {
                Log.w(EventScheduler.TAG, "agenda put-back failed: HTTP " + r.code);
            }
        }
    }

    /** The signed row she holds, as the family app sent it (docs/AGENDA.md §6.3): no active, no times. */
    static JSONObject signedRow(String elderId, EventRules.Event e) throws JSONException {
        return new JSONObject().put("id", e.id).put("elder_id", elderId).put("title", e.title).put("place", e.place)
                .put("event_date", e.date.toString())
                .put("event_time", e.time == null ? JSONObject.NULL : EventSigning.timeText(e.time))
                .put("repeat", e.repeatText()).put("remind_day_before", e.dayBefore)
                .put("remind_same_day", e.sameDay).put("lead_minutes", e.leadMin).put("sig", e.sig)
                .put("signed_at", e.signedAt);
    }

    /**
     * Reads her refusals in the cloud (when a note stands, a row verified or a deletion is remembered)
     * and queues a clear for every row that still holds a sig her phone verified, an event's or a
     * deletion's (EventRefusals.staleInCloud), and for every row of an event she neither holds nor
     * refused in this complete download (EventHold.noLongerRefused); forgets her notes of such events
     * that have no cloud row; and queues her own notes again where the cloud lost or changed them
     * (EventHold.requeueLost). The upload that follows sends both.
     */
    private static void readRefusals(Context c, String elderId, EventHold.Result res) {
        Map<String, EventRefusals.Note> notes = EventStore.refusalNotes(c);
        if (!EventHold.refusalsReadNeeded(notes, res.verifiedSigs)) return;
        if (EventStore.backoffUntil(c, "refusals") > System.currentTimeMillis()) return;
        String q = "elder_event_refusals?select=event_id,sig,reason&elder_id=eq." + CloudApi.enc(elderId)
                + "&limit=" + REFUSALS_READ_MAX;
        CloudApi.Response r = CloudApi.rest(c, "GET", q, null, null);
        if (r.missingTable()) {
            EventStore.setBackoffUntil(c, "refusals", System.currentTimeMillis() + MISSING_TABLE_BACKOFF_MS);
            return;
        }
        if (!r.ok()) return; // the next sync reads them again
        JSONArray rows;
        try {
            rows = new JSONArray(r.body);
        } catch (JSONException e) {
            return; // the next sync reads them again
        }
        List<String[]> cloud = new ArrayList<>();
        for (int i = 0; i < rows.length(); i++) {
            JSONObject o = rows.optJSONObject(i);
            if (o != null) cloud.add(new String[]{text(o, "event_id"), text(o, "sig"), text(o, "reason")});
        }
        List<String[]> stale = new ArrayList<>(EventRefusals.staleInCloud(res.verifiedSigs, cloud));
        // A refusal of an event she no longer holds and did not refuse now is not true any more.
        Set<String> standing = EventHold.standing(res);
        stale.addAll(EventHold.noLongerRefused(cloud, standing));
        if (!stale.isEmpty()) Log.i(EventScheduler.TAG, "agenda: " + stale.size() + " refusal(s) in the cloud to clear");
        EventStore.clearInCloud(c, stale);
        EventStore.forgetRefusals(c, EventHold.notesNoLongerTrue(notes, cloud, standing));
        List<String> lost = EventHold.requeueLost(notes, cloud, res.withRow);
        if (!lost.isEmpty()) Log.i(EventScheduler.TAG, "agenda: " + lost.size() + " refusal(s) to send again");
        EventStore.requeueRefusals(c, lost);
    }

    /** One upsert of every pending row; on a judged refusal, row by row. Settled rows leave the queue. */
    private static void upload(Context c, String what, String path, List<JSONObject> rows) {
        if (rows.isEmpty() || EventStore.backoffUntil(c, what) > System.currentTimeMillis()) return;
        JSONArray batch = new JSONArray();
        for (JSONObject row : rows) batch.put(row);
        CloudApi.Response r = CloudApi.rest(c, "POST", path, batch.toString(), UPSERT);
        if (r.ok()) {
            for (JSONObject row : rows) settle(c, what, row);
            return;
        }
        if (r.missingTable()) {
            EventStore.setBackoffUntil(c, what, System.currentTimeMillis() + MISSING_TABLE_BACKOFF_MS);
            return;
        }
        if (!EventRules.retryRowByRow(r.code)) return; // 401, 403, 5xx, no network: all stay for the next sync
        int[] codes = new int[rows.size()];
        int passed = 0;
        for (int i = 0; i < rows.size(); i++) {
            codes[i] = CloudApi.rest(c, "POST", path, new JSONArray().put(rows.get(i)).toString(), UPSERT).code;
            if (codes[i] >= 200 && codes[i] < 300) passed++;
        }
        for (int i = 0; i < rows.size(); i++) {
            boolean ok = codes[i] >= 200 && codes[i] < 300;
            boolean anotherPassed = passed - (ok ? 1 : 0) > 0;
            if (EventRules.rowSettled(codes[i], anotherPassed)) {
                settle(c, what, rows.get(i));
                if (!ok) Log.w(EventScheduler.TAG, "agenda " + what + " row dropped: HTTP " + codes[i]);
            }
        }
    }

    private static void settle(Context c, String what, JSONObject row) {
        if ("acks".equals(what)) {
            EventStore.ackSettled(c, row);
        } else {
            EventStore.refusalSettled(c, row);
        }
    }

    /** A JSON string field; "" for a missing or null one (optString would give «null»). */
    private static String text(JSONObject o, String key) {
        return o.isNull(key) ? "" : o.optString(key, "");
    }

    /** The phone's zone as 014 accepts it (letters, digits, _ + / -), «GMT+01:00» → «GMT+0100». */
    static String zoneText(String zone) {
        String z = zone == null ? "" : zone.replaceAll("[^A-Za-z0-9_+/-]", "");
        return z.length() > ZONE_MAX ? z.substring(0, ZONE_MAX) : z;
    }
}
