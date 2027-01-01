package org.abueloos.os;

import android.content.Context;
import android.content.Intent;
import android.location.Location;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Lightweight zero-dependency HTTPS client connecting the elder's phone with the Multi-Tenant
 * Supabase backend (shared with the AbueloOS Familia iPhone app).
 */
public final class FamilySyncClient {
    private static final String TAG = "AbueloSync";
    /** Sent only to this app after each sync, so an open home screen shows the family's changes. */
    static final String ACTION_SYNCED = "org.abueloos.os.SYNCED";

    private FamilySyncClient() {}

    private static final Object SYNC_LOCK = new Object();

    /**
     * Periodic background sync: pushes GPS/battery/check-in and anything created on the phone,
     * then pulls the elder profile, call firewall, contacts, reminders and quiet places.
     * Returns a one-line outcome (also logged under the AbueloSync tag) for provisioning checks.
     */
    public static String syncAll(Context c, Location loc) {
        synchronized (SYNC_LOCK) {
            String outcome = syncAllLocked(c, loc);
            Log.i(TAG, outcome);
            LocationCleanup.run(c); // also without a cloud now: the one it left still has to be cleared
            return outcome;
        }
    }

    /**
     * Removes the last position of a person this phone no longer shares; true once the cloud did it.
     * A row without a position is left alone: any change would make that person look just seen. If
     * another phone of hers shares meanwhile, its next sync (3 minutes) puts the position back.
     */
    static boolean clearPosition(LocationCleanup.Cloud cloud) {
        try {
            JSONObject none = new JSONObject().put("latitude", JSONObject.NULL)
                    .put("longitude", JSONObject.NULL).put("accuracy_m", JSONObject.NULL);
            return httpJson(cloud.url + "/rest/v1/elder_telemetry?latitude=not.is.null&elder_id=eq." + enc(cloud.elderId), "PATCH",
                    cloud.key, none.toString(), "return=minimal") != null;
        } catch (Exception e) {
            Log.w(TAG, "could not clear an old position yet: " + e.getClass().getSimpleName());
            return false;
        }
    }

    private static String syncAllLocked(Context c, Location loc) {
        String base = AbueloStore.supabaseUrl(c);
        String key = AbueloStore.supabaseAnonKey(c);
        String elderId = AbueloStore.elderId(c);
        if (base.isEmpty() || key.isEmpty() || elderId.isEmpty()) {
            return "sync skipped: cloud not configured (url/key/elder_id)";
        }
        String eid = enc(elderId);
        // A new elder on this phone: the previous one's pending rows and notices stay behind.
        AbueloStore.stampElderProfile(c);
        // Her agenda's notices are due by the clock, not by the network: given before any call below.
        EventScheduler.rescheduleAll(c);

        try {
            // 1. Push live telemetry (Battery, Charging, GPS, Morning Check-in). updated_at is
            //    sent too (the 002 trigger also sets it) so "last seen" moves on every sync.
            JSONObject tele = new JSONObject();
            tele.put("elder_id", elderId);
            tele.put("battery_percent", AbueloCoreService.currentBatteryPercent(c));
            tele.put("is_charging", AbueloCoreService.isCharging(c));
            tele.put("in_quiet_mode", AbueloStore.otherQuietActive(c));
            tele.put("morning_checkin_date", AbueloStore.lastMorningCheckin(c));
            tele.put("updated_at", nowIsoUtc());
            // Asked again here: the yes may have been taken back since the position was read.
            if (loc != null && LocationConsent.allowed(c)) {
                tele.put("latitude", loc.getLatitude());
                tele.put("longitude", loc.getLongitude());
                tele.put("accuracy_m", loc.getAccuracy());
            } else {
                // Not accepted, or no recent position: clear it, so the family map never shows an old one as current.
                tele.put("latitude", JSONObject.NULL);
                tele.put("longitude", JSONObject.NULL);
                tele.put("accuracy_m", JSONObject.NULL);
            }
            boolean teleOk = httpJson(base + "/rest/v1/elder_telemetry?on_conflict=elder_id", "POST", key,
                    tele.toString(), "resolution=merge-duplicates,return=minimal") != null;

            // 2. Upload what was created on the phone and the cloud has not accepted yet.
            uploadPendingContacts(c);
            uploadPendingReminders(c);

            // 3. Pull elder profile, modular screen flags and call firewall
            String elderRaw = httpJson(base + "/rest/v1/elders?id=eq." + eid + "&select=*",
                    "GET", key, null, null);
            if (elderRaw == null) return "sync failed: could not read elders (see HTTP log above)";
            JSONArray elders = new JSONArray(elderRaw);
            if (elders.length() == 0) {
                return "sync failed: elder_id '" + elderId + "' not visible (wrong id or RLS policies missing)";
            }
            if (profileChanged(c, elderId)) return PROFILE_CHANGED;
            JSONObject e = elders.getJSONObject(0);
            AbueloStore.setElderProfile(c, elderId,
                    e.optString("name", AbueloStore.elderName(c)),
                    e.optString("secret_family_word", ""));
            AbueloStore.setTileEnabled(c, "radio", e.optBoolean("show_radio_tile", true));
            AbueloStore.setTileEnabled(c, "bank", e.optBoolean("show_bank_tile", false));
            AbueloStore.setTileEnabled(c, "whatsapp", e.optBoolean("show_whatsapp_tile", true));
            AbueloStore.setAutoSpeakerOnCall(c, e.optBoolean("auto_speakerphone", true));
            AbueloStore.setCallFirewall(c,
                    e.optBoolean("block_unknown_callers", false),
                    parseTimestampMs(e.isNull("doctor_window_until") ? "" : e.optString("doctor_window_until", "")));
            applyHomeSettings(c, e, elderId);

            // 4. Pull remote contacts. An empty answer keeps the phone's list while the cloud has
            //    never had any (a brand-new cloud must not wipe her phonebook); once it has, an
            //    empty answer means the family removed them all. Contacts waiting to upload stay.
            int contactCount = -1;
            String contactsRaw = httpJson(
                    base + "/rest/v1/elder_contacts?elder_id=eq." + eid + "&order=sort_order.asc,created_at.asc",
                    "GET", key, null, null);
            if (contactsRaw != null) {
                JSONArray arr = new JSONArray(contactsRaw);
                String elderKey = AbueloStore.elderId(c);
                if (arr.length() > 0) AbueloStore.setCloudContactsSeen(c, elderKey);
                if (arr.length() > 0 || AbueloStore.cloudContactsSeen(c, elderKey)) {
                    List<AbueloStore.ContactItem> list = new ArrayList<>();
                    Set<String> seen = new HashSet<>();
                    for (int i = 0; i < arr.length(); i++) {
                        JSONObject o = arr.getJSONObject(i);
                        seen.add(o.optString("id"));
                        // A number dictated by voice waits for the family's approval: until
                        // then the phone does not show it, call it or let it past the call filter.
                        if (!o.optBoolean("approved", true)) continue;
                        list.add(new AbueloStore.ContactItem(
                                c, o.optString("id"),
                                o.optString("name"),
                                o.optString("relation", AppText.get(R.string.group_family)),
                                o.optString("phone"),
                                FamilyPhotos.contactFace(c, o),
                                FamilyRules.avatarIndex(avatarIndexOf(o), i),
                                o.optBoolean("is_speed_dial", i < 3),
                                o.optBoolean("auto_answer", false)
                        ));
                    }
                    Set<String> pending = AbueloStore.pendingUploads(c, "elder_contacts");
                    for (AbueloStore.ContactItem local : AbueloStore.contacts(c)) {
                        if (pending.contains(local.id) && !seen.contains(local.id)) list.add(local);
                    }
                    if (profileChanged(c, elderId)) return PROFILE_CHANGED;
                    AbueloStore.saveContacts(c, list);
                    contactCount = list.size();
                }
            }

            // 5. Pull active reminders. The cloud list is the truth, empty included: a reminder
            //    deleted in AbueloOS Familia (active=false) disappears here and its alarm is cancelled.
            //    Reminders still waiting to upload are kept.
            int reminderCount = -1;
            String remRaw = httpJson(
                    base + "/rest/v1/elder_reminders?elder_id=eq." + eid + "&active=eq.true&order=time_hm.asc",
                    "GET", key, null, null);
            if (remRaw != null) {
                JSONArray arr = new JSONArray(remRaw);
                Map<String, AbueloStore.ReminderItem> local = new HashMap<>();
                for (AbueloStore.ReminderItem r : AbueloStore.reminders(c)) local.put(r.id, r);
                List<AbueloStore.ReminderItem> list = new ArrayList<>();
                Set<String> seen = new HashSet<>();
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject o = arr.getJSONObject(i);
                    String id = o.optString("id");
                    seen.add(id);
                    String timeHm = o.optString("time_hm", "15:00");
                    boolean fasting = o.optBoolean("is_fasting_alert", false);
                    String confirmed = o.optString("confirmed_date", "");
                    AbueloStore.ReminderItem mine = local.get(id);
                    // A confirmation whose upload failed must not be undone by an older cloud value.
                    if (mine != null && mine.confirmedDate.compareTo(confirmed) > 0) confirmed = mine.confirmedDate;
                    list.add(new AbueloStore.ReminderItem(
                            id, timeHm,
                            o.optString("title", AppText.get(R.string.dose_default)),
                            FamilyPhotos.boxPhoto(c, o),
                            mine != null ? mine.voicePath : "",
                            fasting, confirmed,
                            fasting ? fastingDay(o, timeHm) : ""
                    ));
                }
                Set<String> pending = AbueloStore.pendingUploads(c, "elder_reminders");
                for (AbueloStore.ReminderItem r : local.values()) {
                    if (pending.contains(r.id) && !seen.contains(r.id)) list.add(r);
                }
                if (profileChanged(c, elderId)) return PROFILE_CHANGED;
                AbueloStore.saveReminders(c, list);
                // Always re-arm: cancels alarms of removed reminders, keeps snoozes.
                ReminderScheduler.rescheduleAll(c);
                reminderCount = list.size();
            }

            // 6. Pull church/clinic quiet geofences
            int zoneCount = -1;
            String geoRaw = httpJson(
                    base + "/rest/v1/elder_geofences?elder_id=eq." + eid,
                    "GET", key, null, null);
            if (geoRaw != null) {
                JSONArray arr = new JSONArray(geoRaw);
                List<AbueloStore.GeofenceZone> zones = new ArrayList<>();
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject o = arr.getJSONObject(i);
                    zones.add(new AbueloStore.GeofenceZone(
                            o.optString("name", AppText.get(R.string.church)),
                            o.optString("kind", "church"),
                            o.optDouble("latitude", 0),
                            o.optDouble("longitude", 0),
                            (float) o.optDouble("radius_m", 90.0)
                    ));
                }
                AbueloStore.saveGeofences(c, zones);
                zoneCount = zones.size();
            }
            c.sendBroadcast(new Intent(ACTION_SYNCED).setPackage(c.getPackageName()));
            FamilyPhotos.afterSync(c);
            RemoteOrders.requestPoll(c);
            RemoteInventory.requestUploadIfChanged(c);
            // Last, so a slow or refused upload never delays Home's refresh or the hooks above.
            try {
                uploadExpiredNotices(c, elderId);
            } catch (RuntimeException ex) {
                Log.w(TAG, "expired notices upload skipped: " + ex.getClass().getSimpleName());
            }
            EventSync.syncSafely(c, elderId);
            return "sync ok: elder=" + elderId + " telemetry=" + (teleOk ? "sent" : "FAILED")
                    + " contacts=" + contactCount + " reminders=" + reminderCount + " places=" + zoneCount
                    + " pendingUploads=" + (AbueloStore.pendingUploads(c, "elder_contacts").size()
                    + AbueloStore.pendingUploads(c, "elder_reminders").size());
        } catch (Exception e) {
            return "sync failed: " + e.getClass().getSimpleName() + ": " + e.getMessage();
        }
    }

    // ---- New home settings, demo profile and expired notices (backend migration 012) ----
    // Every field is read only when the column exists, so an older backend never clears a value.

    private static void applyHomeSettings(Context c, JSONObject e, String elderId) {
        if (e.has("tile_order")) AbueloStore.setTileOrder(c, stringList(e.opt("tile_order")));
        if (e.has("show_sos_tile")) AbueloStore.setTileEnabled(c, "sos", e.optBoolean("show_sos_tile", false));
        if (e.has("urgent_contact_id")) {
            AbueloStore.setUrgentContactId(c, e.isNull("urgent_contact_id") ? "" : e.optString("urgent_contact_id", ""));
        }
        AbueloStore.setDemoProfile(c, isDemo(e, elderId));
    }

    /** elders.is_demo; before that column exists, the development stack's "_demo" ids. */
    private static boolean isDemo(JSONObject elder, String elderId) {
        if (elder.has("is_demo") && !elder.isNull("is_demo")) return elder.optBoolean("is_demo", false);
        return elderId != null && elderId.endsWith(DEMO_ID_SUFFIX);
    }

    private static final String DEMO_ID_SUFFIX = "_demo";

    /** elder_contacts.avatar_index, or null when the column or the value is missing. */
    private static Integer avatarIndexOf(JSONObject contact) {
        if (!contact.has("avatar_index") || contact.isNull("avatar_index")) return null;
        return contact.optInt("avatar_index", -1);
    }

    /** A JSON array (text[] in PostgREST) or a comma list as strings; anything else is empty. */
    private static List<String> stringList(Object v) {
        List<String> out = new ArrayList<>();
        if (v instanceof JSONArray) {
            JSONArray a = (JSONArray) v;
            for (int i = 0; i < a.length(); i++) {
                if (!a.isNull(i)) out.add(a.optString(i, ""));
            }
        } else if (v instanceof String) {
            for (String part : ((String) v).split(",")) out.add(part);
        }
        return out;
    }

    private static final String PROFILE_CHANGED = "sync skipped: the panel chose another profile during this sync";

    /** The family chose another elder while this sync ran: its answers belong to the previous one. */
    private static boolean profileChanged(Context c, String elderId) {
        return !elderId.equals(AbueloStore.elderId(c));
    }

    private static final String EXPIRED_NOTICES_PATH = "elder_expired_notices?on_conflict=elder_id,id";
    private static final String EXPIRED_NOTICES_PREFER = "resolution=merge-duplicates,return=minimal";

    /**
     * Sends the notices that left her screens in the last 7 days (D27) to elder_expired_notices,
     * each once. Left out: notices from before the last profile switch (the previous elder's) and
     * the panel's test notices. A refused batch is retried row by row when the server judged the
     * rows; a row it refuses for good is not sent again. Anything else (an older backend without
     * the table, no connection) waits NOTICE_RETRY_MS and never fails the sync.
     */
    private static void uploadExpiredNotices(Context c, String elderId) {
        if (profileChanged(c, elderId)) return;
        long now = System.currentTimeMillis();
        List<NoticeCenter.NoticeItem> history = NoticeCenter.expiredHistory(c);
        Set<String> sent = AbueloStore.expiredNoticesSent(c);
        Set<String> current = new HashSet<>();
        for (NoticeCenter.NoticeItem it : history) current.add(it.id);
        boolean pruned = sent.retainAll(current);
        if (pruned) AbueloStore.setExpiredNoticesSent(c, sent);
        if (now < AbueloStore.expiredNoticesRetryAt(c)) return;

        long profileSince = AbueloStore.profileSinceMs(c);
        Set<Long> tests = AbueloStore.familyTestNoticeTimes(c);
        List<String> ids = new ArrayList<>();
        List<JSONObject> rows = new ArrayList<>();
        for (NoticeCenter.NoticeItem it : history) {
            if (sent.contains(it.id) || !FamilyRules.uploadableNoticeId(it.id)
                    || !FamilyRules.insideUploadWindow(it.expiredAtMs, now)
                    || !FamilyRules.belongsToProfile(it.arrivedAtMs, profileSince)
                    || tests.contains(it.timestampMs)) continue;
            try {
                rows.add(expiredNoticeRow(c, elderId, it));
                ids.add(it.id);
            } catch (org.json.JSONException ex) {
                Log.w(TAG, "expired notice row skipped: " + ex.getMessage());
            }
        }
        if (rows.isEmpty()) return;
        CloudApi.Response batch = CloudApi.rest(c, "POST", EXPIRED_NOTICES_PATH,
                new JSONArray(rows).toString(), EXPIRED_NOTICES_PREFER);
        if (batch.ok()) {
            sent.addAll(ids);
        } else if (FamilyRules.retryRowByRow(batch.code)) {
            sent.addAll(uploadRowByRow(c, ids, rows));
        }
        AbueloStore.setExpiredNoticesSent(c, sent);
        boolean allSent = sent.containsAll(ids);
        AbueloStore.setExpiredNoticesRetryAt(c, allSent ? 0L : now + FamilyRules.NOTICE_RETRY_MS);
    }

    /** One POST per row (at most NOTICE_ROW_RETRY_MAX): the ids that need no more tries. */
    private static Set<String> uploadRowByRow(Context c, List<String> ids, List<JSONObject> rows) {
        int n = Math.min(rows.size(), FamilyRules.NOTICE_ROW_RETRY_MAX);
        int[] codes = new int[n];
        boolean anyPassed = false;
        for (int i = 0; i < n; i++) {
            codes[i] = CloudApi.rest(c, "POST", EXPIRED_NOTICES_PATH,
                    new JSONArray().put(rows.get(i)).toString(), EXPIRED_NOTICES_PREFER).code;
            anyPassed |= codes[i] >= 200 && codes[i] < 300;
        }
        Set<String> done = new HashSet<>();
        for (int i = 0; i < n; i++) {
            if (FamilyRules.rowDone(codes[i], anyPassed)) done.add(ids.get(i));
        }
        Log.i(TAG, "expired notices one by one: " + done.size() + " of " + n + " settled");
        return done;
    }

    private static JSONObject expiredNoticeRow(Context c, String elderId, NoticeCenter.NoticeItem it)
            throws org.json.JSONException {
        boolean call = it.isMissedCall();
        JSONObject o = new JSONObject();
        o.put("elder_id", elderId);
        o.put("id", it.id);
        o.put("kind", call ? "call" : "sms");
        // Who, as the family may see it: a name only when the sender is in her contacts now;
        // anyone else is «número desconocido», with no number (privacy text, 2026-12-09).
        String label = NoticeCenter.senderLabel(c, it);
        boolean known = FamilyRules.uploadKnown(AbueloStore.findContactByNumber(c, it.phone) != null, label);
        o.put("sender", FamilyRules.uploadSender(known, label));
        o.put("phone", FamilyRules.uploadPhone(known, it.phone));
        // Never the message text (decision 2026-12-09): SMS bodies hold bank codes and health
        // appointments, and the pilot's anon-key rules let anyone with the key read these rows.
        // The column keeps its default ''.
        o.put("known", known);
        o.put("call_count", FamilyRules.clampCount(it.count));
        o.put("happened_at", Instant.ofEpochMilli(
                FamilyRules.happenedAtForUpload(it.timestampMs, it.expiredAtMs)).toString());
        o.put("seen_at", it.seenAtMs > 0 ? Instant.ofEpochMilli(it.seenAtMs).toString() : JSONObject.NULL);
        o.put("expired_at", Instant.ofEpochMilli(it.expiredAtMs).toString());
        return o;
    }

    /** One elder profile the family's cloud holds (for the panel's «Perfil de este móvil»). */
    public static final class Profile {
        public final String id;
        public final String name;
        public final boolean demo;

        Profile(String id, String name, boolean demo) {
            this.id = id;
            this.name = name;
            this.demo = demo;
        }
    }

    /**
     * The profiles the family's cloud holds, by name, or null when the cloud is not set up or did
     * not answer. Network: call it off the main thread.
     */
    public static List<Profile> listProfiles(Context c) {
        String base = AbueloStore.supabaseUrl(c);
        String key = AbueloStore.supabaseAnonKey(c);
        if (base.isEmpty() || key.isEmpty()) return null;
        try {
            String raw = httpJson(base + "/rest/v1/elders?select=id,name,is_demo&order=name.asc", "GET", key, null, null);
            // A backend without migration 012 has no is_demo column and refuses that select.
            if (raw == null) raw = httpJson(base + "/rest/v1/elders?select=id,name&order=name.asc", "GET", key, null, null);
            if (raw == null) return null;
            JSONArray arr = new JSONArray(raw);
            List<Profile> out = new ArrayList<>();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                String id = o.optString("id", "");
                if (id.isEmpty()) continue;
                out.add(new Profile(id, o.optString("name", id), isDemo(o, id)));
            }
            return out;
        } catch (Exception e) {
            Log.w(TAG, "profile list failed: " + e.getClass().getSimpleName());
            return null;
        }
    }

    /** Tells the family that the dose of that day is taken: not always today's, and never over the yes of a later one. */
    public static void reportReminderConfirmed(Context c, String reminderId, String day) {
        String base = AbueloStore.supabaseUrl(c);
        String key = AbueloStore.supabaseAnonKey(c);
        if (base.isEmpty() || key.isEmpty() || reminderId == null || "demo".equals(reminderId)) return;
        try {
            String notLater = day.equals(ReminderScheduler.today()) ? "" : "&confirmed_date=lt." + enc(day);
            JSONObject body = new JSONObject();
            body.put("confirmed_date", day);
            httpJson(base + "/rest/v1/elder_reminders?id=eq." + enc(reminderId) + notLater, "PATCH", key,
                    body.toString(), "return=minimal");
        } catch (Exception ignored) {}
    }

    private static void uploadPendingContacts(Context c) {
        String base = AbueloStore.supabaseUrl(c);
        String key = AbueloStore.supabaseAnonKey(c);
        String elderId = AbueloStore.elderId(c);
        Set<String> pending = AbueloStore.pendingUploads(c, "elder_contacts");
        if (base.isEmpty() || key.isEmpty() || elderId.isEmpty() || pending.isEmpty()) return;
        List<AbueloStore.ContactItem> all = AbueloStore.contacts(c);
        for (AbueloStore.ContactItem it : all) {
            if (!pending.contains(it.id)) continue;
            try {
                JSONObject body = new JSONObject();
                body.put("id", it.id);
                body.put("elder_id", elderId);
                body.put("name", it.name);
                body.put("phone", it.phone);
                body.put("relation", it.relation);
                body.put("is_speed_dial", it.speedDial);
                body.put("auto_answer", it.autoAnswer);
                body.put("sort_order", nextContactSortOrder(base, key, elderId, all.indexOf(it)));
                if (httpJson(base + "/rest/v1/elder_contacts?on_conflict=id", "POST", key, body.toString(),
                        "resolution=merge-duplicates,return=minimal") != null) {
                    AbueloStore.setPendingUpload(c, "elder_contacts", it.id, false);
                }
            } catch (Exception e) {
                Log.w(TAG, "contact upload failed, will retry: " + e.getMessage());
            }
        }
        // A pending id whose contact no longer exists locally has nothing left to send.
        Set<String> ids = new HashSet<>();
        for (AbueloStore.ContactItem it : all) ids.add(it.id);
        for (String id : pending) if (!ids.contains(id)) AbueloStore.setPendingUpload(c, "elder_contacts", id, false);
    }

    private static void uploadPendingReminders(Context c) {
        String base = AbueloStore.supabaseUrl(c);
        String key = AbueloStore.supabaseAnonKey(c);
        String elderId = AbueloStore.elderId(c);
        Set<String> pending = AbueloStore.pendingUploads(c, "elder_reminders");
        if (base.isEmpty() || key.isEmpty() || elderId.isEmpty() || pending.isEmpty()) return;
        Set<String> ids = new HashSet<>();
        for (AbueloStore.ReminderItem r : AbueloStore.reminders(c)) {
            ids.add(r.id);
            if (!pending.contains(r.id)) continue;
            try {
                JSONObject body = new JSONObject();
                body.put("id", r.id);
                body.put("elder_id", elderId);
                body.put("time_hm", r.timeHm);
                body.put("title", r.title);
                body.put("is_fasting_alert", r.fastingAlert);
                body.put("confirmed_date", r.confirmedDate);
                body.put("active", true);
                if (r.isOneDayOnly()) body.put("fasting_date", r.dateIso);
                if (httpJson(base + "/rest/v1/elder_reminders?on_conflict=id", "POST", key, body.toString(),
                        "resolution=merge-duplicates,return=minimal") != null) {
                    AbueloStore.setPendingUpload(c, "elder_reminders", r.id, false);
                }
            } catch (Exception e) {
                Log.w(TAG, "reminder upload failed, will retry: " + e.getMessage());
            }
        }
        for (String id : pending) if (!ids.contains(id)) AbueloStore.setPendingUpload(c, "elder_reminders", id, false);
    }

    /** Puts a contact added on the phone after the family's own list instead of at sort_order 0. */
    private static int nextContactSortOrder(String base, String key, String elderId, int localIndex) {
        try {
            String raw = httpJson(base + "/rest/v1/elder_contacts?elder_id=eq." + enc(elderId)
                    + "&select=sort_order&order=sort_order.desc&limit=1", "GET", key, null, null);
            if (raw != null) {
                JSONArray arr = new JSONArray(raw);
                return arr.length() == 0 ? 1 : arr.getJSONObject(0).optInt("sort_order", 0) + 1;
            }
        } catch (Exception ignored) {}
        return Math.max(1, localIndex + 1);
    }

    /**
     * The single day a fasting alert is for: fasting_date when the family set it, otherwise the
     * first time_hm after the reminder was created (created at 20:00 for 08:00 = tomorrow).
     */
    static String fastingDay(JSONObject o, String timeHm) {
        String explicit = o.isNull("fasting_date") ? "" : o.optString("fasting_date", "");
        if (explicit.length() >= 10) return explicit.substring(0, 10);
        long created = parseTimestampMs(o.isNull("created_at") ? "" : o.optString("created_at", ""));
        if (created <= 0) created = System.currentTimeMillis();
        LocalDateTime createdLocal = LocalDateTime.ofInstant(Instant.ofEpochMilli(created), ZoneId.systemDefault());
        LocalTime at;
        try {
            String[] p = timeHm.trim().split(":");
            at = LocalTime.of(Integer.parseInt(p[0]), Integer.parseInt(p[1]));
        } catch (RuntimeException e) {
            at = LocalTime.of(8, 0);
        }
        LocalDate day = createdLocal.toLocalTime().isBefore(at)
                ? createdLocal.toLocalDate() : createdLocal.toLocalDate().plusDays(1);
        return day.toString();
    }

    /** PostgREST timestamptz ("2026-12-07T18:41:19.52+00:00") to epoch ms; 0 when empty or invalid. */
    static long parseTimestampMs(String ts) {
        if (ts == null || ts.isEmpty()) return 0L;
        try {
            return OffsetDateTime.parse(ts).toInstant().toEpochMilli();
        } catch (DateTimeParseException e) {
            try {
                return OffsetDateTime.parse(ts.replace(' ', 'T')).toInstant().toEpochMilli();
            } catch (DateTimeParseException e2) {
                Log.w(TAG, "unreadable timestamp: " + ts);
                return 0L;
            }
        }
    }

    private static String nowIsoUtc() {
        return Instant.now().toString();
    }

    private static String enc(String v) {
        try {
            return URLEncoder.encode(v, "UTF-8");
        } catch (java.io.UnsupportedEncodingException e) {
            return v;
        }
    }

    private static String httpJson(String urlStr, String method, String apiKey, String jsonBody, String prefer)
            throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        conn.setConnectTimeout(8000);
        conn.setReadTimeout(18000);
        conn.setRequestMethod(method);
        conn.setRequestProperty("apikey", apiKey);
        // Legacy anon keys are JWTs and go in both headers. New publishable keys
        // (sb_publishable_...) are not JWTs: Supabase wants them in apikey only.
        if (apiKey.startsWith("eyJ")) conn.setRequestProperty("Authorization", "Bearer " + apiKey);
        conn.setRequestProperty("Content-Type", "application/json");
        if (prefer != null) conn.setRequestProperty("Prefer", prefer);

        if (jsonBody != null) {
            conn.setDoOutput(true);
            try (OutputStream os = conn.getOutputStream()) {
                os.write(jsonBody.getBytes(StandardCharsets.UTF_8));
            }
        }
        int code = conn.getResponseCode();
        if (code < 200 || code >= 300) {
            // Log the table path only: never the key, the host or the filter values.
            String path = new URL(urlStr).getPath();
            Log.w(TAG, method + " " + path + " -> HTTP " + code);
        }
        InputStream is = (code >= 200 && code < 300) ? conn.getInputStream() : conn.getErrorStream();
        if (is == null) return null;
        StringBuilder sb = new StringBuilder();
        try (BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) sb.append(line);
        }
        return (code >= 200 && code < 300) ? sb.toString() : null;
    }
}
