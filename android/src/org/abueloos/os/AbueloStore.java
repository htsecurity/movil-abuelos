package org.abueloos.os;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Local persistent state for the elder's phone, synchronized with Supabase & the iOS AbueloOS Familia app.
 * Pre-loaded with sensible defaults so the phone works 100% offline out of the box.
 */
public final class AbueloStore {
    private static final String PREFS = "abuelo_os_v2";

    public static final class ContactItem {
        public final String id;
        public final String name;
        public final String relation;
        public final String phone;
        public final String photoPath;
        /** Initials colour: avatar_1 … avatar_5 (index 0-4). Stored and synced as this index, never ARGB. */
        public final int avatarIndex;
        /** The avatar token's colour, resolved when the contact is loaded (for the screens that draw it). */
        public final int colorHex;
        public final boolean speedDial;
        public final boolean autoAnswer;

        public ContactItem(Context c, String id, String name, String relation, String phone,
                           String photoPath, int avatarIndex, boolean speedDial, boolean autoAnswer) {
            this.id = id;
            this.name = OutsideText.name(name);
            this.relation = OutsideText.name(relation);
            this.phone = phone;
            this.photoPath = photoPath;
            this.avatarIndex = Math.floorMod(avatarIndex, FamilyRules.AVATAR_COUNT);
            this.colorHex = c.getColor(avatarColorRes(this.avatarIndex));
            this.speedDial = speedDial;
            this.autoAnswer = autoAnswer;
        }

        public String initials() {
            return OutsideText.initials(name);
        }
    }

    public static final class ReminderItem {
        public final String id;
        public final String timeHm;      // "15:00"
        public final String title;       // "Pastilla de la tensión"
        public final String boxPhotoPath;// Optional real photo of pharmacy box
        public final String voicePath;   // Optional real voice audio recorded by daughter/grandson
        public final boolean fastingAlert; // "Analítica en ayunas - no desayunar"
        public final String confirmedDate; // "2026-12-07" if already confirmed today
        /** "" = every day; "YYYY-MM-DD" = only that day (fasting lab alerts). */
        public final String dateIso;

        public ReminderItem(String id, String timeHm, String title, String boxPhotoPath,
                            String voicePath, boolean fastingAlert, String confirmedDate) {
            this(id, timeHm, title, boxPhotoPath, voicePath, fastingAlert, confirmedDate, "");
        }

        public ReminderItem(String id, String timeHm, String title, String boxPhotoPath,
                            String voicePath, boolean fastingAlert, String confirmedDate,
                            String dateIso) {
            this.id = id;
            this.timeHm = timeHm;
            this.title = OutsideText.body(title);
            this.boxPhotoPath = boxPhotoPath;
            this.voicePath = voicePath;
            this.fastingAlert = fastingAlert;
            this.confirmedDate = confirmedDate;
            this.dateIso = dateIso == null ? "" : dateIso;
        }

        public boolean isOneDayOnly() {
            return !dateIso.isEmpty();
        }

        ReminderItem withConfirmedDate(String date) {
            return new ReminderItem(id, timeHm, title, boxPhotoPath, voicePath, fastingAlert, date, dateIso);
        }
    }

    public static final class GeofenceZone {
        public final String name;
        public final String kind; // "church", "clinic", "home"
        public final double lat;
        public final double lon;
        public final float radiusMeters;

        public GeofenceZone(String name, String kind, double lat, double lon, float radiusMeters) {
            this.name = name;
            this.kind = kind;
            this.lat = lat;
            this.lon = lon;
            this.radiusMeters = radiusMeters;
        }
    }

    private AbueloStore() {}

    private static SharedPreferences prefs(Context c) {
        Context storage = c.isDeviceProtectedStorage() ? c : c.createDeviceProtectedStorageContext();
        return storage.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static boolean directWake(Context c) {
        return prefs(c).getBoolean("direct_wake",true);
    }

    static boolean saveDirectWake(Context c,boolean on) {
        return prefs(c).edit().putBoolean("direct_wake",on).commit();
    }

    // Avoid inventing a name or gender when no profile has been entered.
    static String greetingName(Context c) {
        return Language.italian() ? prefs(c).getString("elder_name", "") : elderName(c);
    }

    public static String elderName(Context c) {
        return prefs(c).getString("elder_name", AppText.get(R.string.elder_default));
    }

    public static void setElderProfile(Context c, String elderId, String name, String secretWord) {
        prefs(c).edit()
                .putString("elder_id", elderId)
                .putString("elder_name", name)
                .putString("secret_word", secretWord)
                .apply();
    }

    public static String elderId(Context c) {
        return prefs(c).getString("elder_id", "");
    }

    public static String secretFamilyWord(Context c) {
        return prefs(c).getString("secret_word", "");
    }

    public static boolean autoSpeakerOnCall(Context c) {
        return prefs(c).getBoolean("auto_speaker", true);
    }

    public static void setAutoSpeakerOnCall(Context c, boolean enabled) {
        prefs(c).edit().putBoolean("auto_speaker", enabled).apply();
    }

    public static boolean blockUnknownCallers(Context c) {
        if (System.currentTimeMillis() < prefs(c).getLong("doctor_window_until", 0L)) {
            return false; // Temporarily open for an expected call from the doctor or hospital
        }
        return prefs(c).getBoolean("block_unknown_callers", false);
    }

    public static void openDoctorWindowHours(Context c, int hours) {
        long until = System.currentTimeMillis() + hours * 3600_000L;
        prefs(c).edit().putLong("doctor_window_until", until).apply();
    }

    /** From AbueloOS Familia: "Bloquear desconocidos" and the doctor window end (0 = closed). */
    public static void setCallFirewall(Context c, boolean blockUnknown, long doctorWindowUntilMs) {
        prefs(c).edit()
                .putBoolean("block_unknown_callers", blockUnknown)
                .putLong("doctor_window_until", Math.max(0L, doctorWindowUntilMs))
                .apply();
    }

    public static boolean isTemporaryQuietActive(Context c) {
        return otherQuietActive(c) || ChurchQuiet.active(c);
    }

    /** Existing timer and family places only. No local church visit in remote telemetry. */
    static boolean otherQuietActive(Context c) {
        return quietTimerActive(c) || prefs(c).getBoolean("in_church_geofence", false);
    }

    static boolean quietTimerActive(Context c) {
        return System.currentTimeMillis() < prefs(c).getLong("quiet_until_ms", 0L);
    }

    public static void setTemporaryQuietMinutes(Context c, int minutes) {
        long until = minutes <= 0 ? 0L : (System.currentTimeMillis() + minutes * 60_000L);
        prefs(c).edit().putLong("quiet_until_ms", until).apply();
    }

    /** True while a family technician unlocked the phone via the 4-second clock hold (auto-relocks after timeout). */
    public static boolean isMaintenanceModeActive(Context c) {
        return System.currentTimeMillis() < prefs(c).getLong("maintenance_until_ms", 0L);
    }

    public static void setMaintenanceMinutes(Context c, int minutes) {
        long until = minutes <= 0 ? 0L : (System.currentTimeMillis() + minutes * 60_000L);
        prefs(c).edit().putLong("maintenance_until_ms", until).apply();
    }

    public static void setInChurchGeofence(Context c, boolean inside, String placeName) {
        prefs(c).edit()
                .putBoolean("in_church_geofence", inside)
                .putString("quiet_place_name", inside ? placeName : "")
                .apply();
    }

    /** Modular home screen: whether optional tiles (bank, radio, whatsapp) are shown for this elder. */
    public static boolean isTileEnabled(Context c, String key, boolean defaultVal) {
        return prefs(c).getBoolean("tile_" + key, defaultVal);
    }

    public static void setTileEnabled(Context c, String key, boolean enabled) {
        prefs(c).edit().putBoolean("tile_" + key, enabled).apply();
    }

    /** «Avisar de los WhatsApp»: on by default, but nothing arrives without Android's notification access. */
    static boolean whatsAppNotices(Context c) {
        return prefs(c).getBoolean("whatsapp_notices", true);
    }

    static void setWhatsAppNotices(Context c, boolean on) {
        prefs(c).edit().putBoolean("whatsapp_notices", on).apply();
    }

    /** Post time of the last WhatsApp notification handled (0 = never ran). */
    static long whatsAppHandledUntil(Context c) {
        return prefs(c).getLong("whatsapp_handled_until_ms", 0L);
    }

    static void setWhatsAppHandledUntil(Context c, long postTimeMs) {
        prefs(c).edit().putLong("whatsapp_handled_until_ms", postTimeMs).apply();
    }

    public static String supabaseUrl(Context c) {
        return prefs(c).getString("supabase_url", "");
    }

    public static String supabaseAnonKey(Context c) {
        return prefs(c).getString("supabase_anon_key", "");
    }

    public static void setSupabaseConfig(Context c, String url, String anonKey) {
        LocationCleanup.Cloud before = LocationCleanup.Cloud.now(c);
        String u = url == null ? "" : url.trim();
        while (u.endsWith("/")) u = u.substring(0, u.length() - 1);
        prefs(c).edit()
                .putString("supabase_url", u)
                .putString("supabase_anon_key", anonKey == null ? "" : anonKey.trim())
                .apply();
        LocationConsent.forgetIfMoved(c, before);
    }

    /**
     * Whether the cloud has ever sent this elder's contacts. Until it has, an empty cloud list
     * means "nobody set them up yet" and the phone keeps its own; afterwards it means the
     * family removed them all.
     */
    public static boolean cloudContactsSeen(Context c, String elderId) {
        return prefs(c).getBoolean("cloud_contacts_seen_" + elderId, false);
    }

    public static void setCloudContactsSeen(Context c, String elderId) {
        prefs(c).edit().putBoolean("cloud_contacts_seen_" + elderId, true).apply();
    }

    /** Which row of public.elders this phone is. Written by CloudConfigReceiver (ADB). */
    public static void setElderId(Context c, String elderId) {
        LocationCleanup.Cloud before = LocationCleanup.Cloud.now(c);
        prefs(c).edit().putString("elder_id", elderId == null ? "" : elderId.trim()).apply();
        LocationConsent.forgetIfMoved(c, before);
    }

    // ---- Rows created on the phone that the cloud has not accepted yet ----
    // Sync keeps them locally until their upload succeeds, so a pull never erases them.

    public static java.util.Set<String> pendingUploads(Context c, String table) {
        return new java.util.HashSet<>(prefs(c).getStringSet("pending_up_" + table,
                java.util.Collections.emptySet()));
    }

    public static void setPendingUpload(Context c, String table, String id, boolean pending) {
        java.util.Set<String> s = pendingUploads(c, table);
        if (pending ? s.add(id) : s.remove(id)) {
            prefs(c).edit().putStringSet("pending_up_" + table, s).apply();
        }
    }

    // ---- Medication alarms currently armed in AlarmManager (so removed ones can be cancelled) ----

    public static java.util.Set<String> armedAlarmIds(Context c) {
        return new java.util.HashSet<>(prefs(c).getStringSet("armed_alarm_ids",
                java.util.Collections.emptySet()));
    }

    public static void setAlarmArmed(Context c, String id, boolean armed) {
        java.util.Set<String> s = armedAlarmIds(c);
        if (armed ? s.add(id) : s.remove(id)) {
            prefs(c).edit().putStringSet("armed_alarm_ids", s).apply();
        }
    }

    public static long snoozedUntil(Context c, String reminderId) {
        return prefs(c).getLong("snooze_" + reminderId, 0L);
    }

    public static void setSnoozedUntil(Context c, String reminderId, long untilMs) {
        if (untilMs <= 0) {
            prefs(c).edit().remove("snooze_" + reminderId).apply();
        } else {
            prefs(c).edit().putLong("snooze_" + reminderId, untilMs).apply();
        }
    }

    public static void recordMorningActivity(Context c, String todayIso) {
        SharedPreferences p = prefs(c);
        if (!todayIso.equals(p.getString("last_morning_checkin", ""))) {
            p.edit().putString("last_morning_checkin", todayIso).apply();
        }
    }

    public static String lastMorningCheckin(Context c) {
        return prefs(c).getString("last_morning_checkin", "");
    }

    public static List<ContactItem> contacts(Context c) {
        String raw = prefs(c).getString("contacts_json", "");
        List<ContactItem> list = new ArrayList<>();
        if (!raw.isEmpty()) {
            try {
                JSONArray arr = new JSONArray(raw);
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject o = arr.getJSONObject(i);
                    list.add(new ContactItem(c,
                            o.optString("id", String.valueOf(i)),
                            o.optString("name", AppText.get(R.string.contact_default)),
                            o.optString("relation", AppText.get(R.string.group_family)),
                            o.optString("phone", ""),
                            o.optString("photoPath", ""),
                            // Lists saved before the index existed held ARGB: their colour was the position's.
                            FamilyRules.avatarIndex(o.has("avatarIndex") ? o.optInt("avatarIndex", -1) : null, i),
                            o.optBoolean("speedDial", i < 3),
                            o.optBoolean("autoAnswer", false)
                    ));
                }
            } catch (JSONException ignored) {}
        }
        if (list.isEmpty()) {
            list.add(new ContactItem(c, "1", AppText.get(R.string.symbol_children), AppText.get(R.string.group_family), "", "", 0, true, false));
            list.add(new ContactItem(c, "2", AppText.get(R.string.symbol_grandchildren), AppText.get(R.string.group_family), "", "", 1, true, false));
            list.add(new ContactItem(c, "3", AppText.get(R.string.symbol_home), AppText.get(R.string.group_family), "", "", 2, true, false));
        }
        return list;
    }

    public static void saveContacts(Context c, List<ContactItem> items) {
        JSONArray arr = new JSONArray();
        for (ContactItem it : items) {
            try {
                JSONObject o = new JSONObject();
                o.put("id", it.id);
                o.put("name", it.name);
                o.put("relation", it.relation);
                o.put("phone", it.phone);
                o.put("photoPath", it.photoPath);
                o.put("avatarIndex", it.avatarIndex);
                o.put("speedDial", it.speedDial);
                o.put("autoAnswer", it.autoAnswer);
                arr.put(o);
            } catch (JSONException ignored) {}
        }
        prefs(c).edit().putString("contacts_json", arr.toString()).apply();
    }

    /**
     * Adds a contact on the phone. The id is a UUID so the same
     * row can be upserted to elder_contacts; it stays marked as pending until the upload succeeds.
     */
    public static ContactItem addOrUpdateContact(Context c, String name, String phone, String relation) {
        List<ContactItem> cur = new ArrayList<>(contacts(c));
        // Remove empty placeholder slots if real contacts are added
        cur.removeIf(item -> item.phone.isEmpty() && item.name.startsWith("Familia "));
        ContactItem item = new ContactItem(c, java.util.UUID.randomUUID().toString(),
                name, relation, phone, "", FamilyRules.avatarIndex(null, cur.size()), cur.size() < 3, false);
        cur.add(item);
        saveContacts(c, cur);
        setPendingUpload(c, "elder_contacts", item.id, true);
        return item;
    }

    public static ContactItem findContactByNumber(Context c, String number) {
        if (number == null || number.isEmpty()) return null;
        String clean = number.replaceAll("[^0-9]", "");
        if (clean.length() > 9) clean = clean.substring(clean.length() - 9);
        if (clean.isEmpty()) return null;
        for (ContactItem it : contacts(c)) {
            String p = it.phone.replaceAll("[^0-9]", "");
            if (p.length() > 9) p = p.substring(p.length() - 9);
            if (!p.isEmpty() && p.equals(clean)) return it;
        }
        return null;
    }

    public static List<ReminderItem> reminders(Context c) {
        String raw = prefs(c).getString("reminders_json", "");
        List<ReminderItem> list = new ArrayList<>();
        if (!raw.isEmpty()) {
            try {
                JSONArray arr = new JSONArray(raw);
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject o = arr.getJSONObject(i);
                    list.add(new ReminderItem(
                            o.optString("id", String.valueOf(i)),
                            o.optString("timeHm", "15:00"),
                            o.optString("title", AppText.get(R.string.dose_default)),
                            o.optString("boxPhotoPath", ""),
                            o.optString("voicePath", ""),
                            o.optBoolean("fastingAlert", false),
                            o.optString("confirmedDate", ""),
                            o.optString("dateIso", "")
                    ));
                }
            } catch (JSONException ignored) {}
        }
        return list;
    }

    public static ReminderItem findReminder(Context c, String id) {
        if (id == null) return null;
        for (ReminderItem r : reminders(c)) {
            if (r.id.equals(id)) return r;
        }
        return null;
    }

    /** Saves the list and says whether it differs from what was stored. */
    public static boolean saveReminders(Context c, List<ReminderItem> items) {
        JSONArray arr = new JSONArray();
        for (ReminderItem it : items) {
            try {
                JSONObject o = new JSONObject();
                o.put("id", it.id);
                o.put("timeHm", it.timeHm);
                o.put("title", it.title);
                o.put("boxPhotoPath", it.boxPhotoPath);
                o.put("voicePath", it.voicePath);
                o.put("fastingAlert", it.fastingAlert);
                o.put("confirmedDate", it.confirmedDate);
                o.put("dateIso", it.dateIso);
                arr.put(o);
            } catch (JSONException ignored) {}
        }
        String json = arr.toString();
        boolean changed = !json.equals(prefs(c).getString("reminders_json", ""));
        if (changed) prefs(c).edit().putString("reminders_json", json).apply();
        return changed;
    }

    /**
     * Adds a reminder on the phone. The id is a UUID so the same row
     * can be upserted to elder_reminders; it stays marked as pending until the upload succeeds.
     */
    public static ReminderItem addReminder(Context c, String timeHm, String title, boolean fasting) {
        List<ReminderItem> list = new ArrayList<>(reminders(c));
        ReminderItem item = new ReminderItem(
                java.util.UUID.randomUUID().toString(),
                timeHm, title, "", "", fasting, "");
        list.add(item);
        saveReminders(c, list);
        setPendingUpload(c, "elder_reminders", item.id, true);
        return item;
    }

    public static void markReminderConfirmed(Context c, String reminderId, String todayIso) {
        List<ReminderItem> list = reminders(c);
        List<ReminderItem> updated = new ArrayList<>();
        for (ReminderItem r : list) {
            if (r.id.equals(reminderId)) {
                updated.add(r.withConfirmedDate(todayIso));
            } else {
                updated.add(r);
            }
        }
        saveReminders(c, updated);
    }

    public static List<GeofenceZone> geofences(Context c) {
        String raw = prefs(c).getString("geofences_json", "");
        List<GeofenceZone> list = new ArrayList<>();
        if (!raw.isEmpty()) {
            try {
                JSONArray arr = new JSONArray(raw);
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject o = arr.getJSONObject(i);
                    list.add(new GeofenceZone(
                            o.optString("name", AppText.get(R.string.parish)),
                            o.optString("kind", "church"),
                            o.optDouble("lat", 0),
                            o.optDouble("lon", 0),
                            (float) o.optDouble("radius", 90.0)
                    ));
                }
            } catch (JSONException ignored) {}
        }
        return list;
    }

    public static void saveGeofences(Context c, List<GeofenceZone> zones) {
        JSONArray arr = new JSONArray();
        for (GeofenceZone z : zones) {
            try {
                JSONObject o = new JSONObject();
                o.put("name", z.name);
                o.put("kind", z.kind);
                o.put("lat", z.lat);
                o.put("lon", z.lon);
                o.put("radius", z.radiusMeters);
                arr.put(o);
            } catch (JSONException ignored) {}
        }
        prefs(c).edit().putString("geofences_json", arr.toString()).apply();
    }

    // =============================================================================================
    // Family panel and new home settings (UI v2). Kept together at the end of the file.
    // =============================================================================================

    private static final int[] AVATAR_COLORS = {
            R.color.avatar_1, R.color.avatar_2, R.color.avatar_3, R.color.avatar_4, R.color.avatar_5};

    /** The colour token of an avatar index (0-4; anything else wraps). */
    public static int avatarColorRes(int index) {
        return AVATAR_COLORS[Math.floorMod(index, AVATAR_COLORS.length)];
    }

    // ---- Secret number of the family panel (salted hash only, never the number) ----

    public static boolean hasFamilyPin(Context c) {
        return !prefs(c).getString("family_pin_hash", "").isEmpty();
    }

    private static final String PIN_FAILURES = "family_pin_failures";
    private static final String PIN_ROUNDS = "family_pin_lock_rounds";
    private static final String PIN_LOCK_MS = "family_pin_lock_ms";
    private static final String PIN_LOCKED_UNTIL = "family_pin_locked_until";
    private static final String PIN_LOCKED_UNTIL_ELAPSED = "family_pin_locked_until_elapsed";
    private static final String PIN_LOCK_BOOT = "family_pin_lock_boot";
    private static final String PIN_LOCK_LEFT = "family_pin_lock_left_ms";
    /** A lock stored before the boot count was kept: its elapsed deadline belongs to no known boot. */
    private static final int PIN_LOCK_BOOT_MISSING = Integer.MIN_VALUE;

    /** Clears the wrong-number count, the rounds and any lock (right number, new number, USB clear). */
    private static SharedPreferences.Editor resetFamilyPinLock(SharedPreferences.Editor e) {
        return e.putInt(PIN_FAILURES, 0)
                .putInt(PIN_ROUNDS, 0)
                .remove(PIN_LOCK_MS)
                .putLong(PIN_LOCKED_UNTIL, 0L)
                .remove(PIN_LOCKED_UNTIL_ELAPSED)
                .remove(PIN_LOCK_BOOT)
                .remove(PIN_LOCK_LEFT);
    }

    /** Saves a new 4-digit number as a salted hash and clears the wrong numbers and locks. False if not 4 digits. */
    public static boolean setFamilyPin(Context c, String pin) {
        String record = FamilyRules.newPinRecord(pin, new java.security.SecureRandom());
        if (record == null) return false;
        resetFamilyPinLock(prefs(c).edit().putString("family_pin_hash", record)).commit();
        return true;
    }

    /** Removes the number: the panel opens without one again (provisioning over ADB only). */
    public static void clearFamilyPin(Context c) {
        resetFamilyPinLock(prefs(c).edit().remove("family_pin_hash")).commit();
    }

    public static boolean familyPinMatches(Context c, String pin) {
        return FamilyRules.pinMatches(prefs(c).getString("family_pin_hash", ""), pin);
    }

    /** Settings.Global.BOOT_COUNT: tells a reboot (elapsedRealtime back at 0) from the same boot. */
    static int bootCount(Context c) {
        try {
            return android.provider.Settings.Global.getInt(c.getContentResolver(),
                    android.provider.Settings.Global.BOOT_COUNT,
                    FamilyRules.UNKNOWN_BOOT);
        } catch (RuntimeException e) {
            return FamilyRules.UNKNOWN_BOOT;
        }
    }

    private static FamilyRules.PinLock storedFamilyPinLock(SharedPreferences p) {
        long until = p.getLong(PIN_LOCKED_UNTIL, 0L);
        // A lock from before the rounds were kept (5 minutes, wall clock only).
        long duration = p.getLong(PIN_LOCK_MS, until > 0 ? FamilyRules.FIRST_LOCKOUT_MS : 0L);
        if (until <= 0 || duration <= 0) return FamilyRules.PinLock.NONE;
        return new FamilyRules.PinLock(duration, until, p.getLong(PIN_LOCKED_UNTIL_ELAPSED, 0L),
                p.getInt(PIN_LOCK_BOOT, PIN_LOCK_BOOT_MISSING), p.getLong(PIN_LOCK_LEFT, 0L));
    }

    private static SharedPreferences.Editor putFamilyPinLock(SharedPreferences.Editor e, FamilyRules.PinLock lock) {
        if (!lock.active()) {
            return e.remove(PIN_LOCK_MS).putLong(PIN_LOCKED_UNTIL, 0L).remove(PIN_LOCKED_UNTIL_ELAPSED)
                    .remove(PIN_LOCK_BOOT).remove(PIN_LOCK_LEFT);
        }
        return e.putLong(PIN_LOCK_MS, lock.durationMs)
                .putLong(PIN_LOCKED_UNTIL, lock.untilWallMs)
                .putLong(PIN_LOCKED_UNTIL_ELAPSED, lock.untilElapsedMs)
                .putInt(PIN_LOCK_BOOT, lock.bootCount)
                .putLong(PIN_LOCK_LEFT, lock.leftAtWriteMs);
    }

    /**
     * Counts a wrong number; the third in a row locks the gate (5 min, then 10, 20 … up to 24 h).
     * Written with commit(): a lock must survive the app being killed right after it.
     */
    public static synchronized FamilyRules.WrongPin recordWrongFamilyPin(Context c) {
        SharedPreferences p = prefs(c);
        FamilyRules.WrongPin w = FamilyRules.afterWrongPin(p.getInt(PIN_FAILURES, 0), p.getInt(PIN_ROUNDS, 0),
                System.currentTimeMillis(), android.os.SystemClock.elapsedRealtime(), bootCount(c));
        SharedPreferences.Editor e = p.edit().putInt(PIN_FAILURES, w.failures).putInt(PIN_ROUNDS, w.rounds);
        if (w.locked()) {
            putFamilyPinLock(e, w.lock);
            e.putLong("family_pin_last_lockout", System.currentTimeMillis());
        }
        e.commit();
        return w;
    }

    /**
     * The gate's lock as it stands now (FamilyRules.currentLock): measured on the wall clock and
     * elapsedRealtime, re-anchored after a reboot, never stretched past its own length by a clock
     * moved back. A lock that changed (ran out, re-anchored, shortened, a minute less left) is
     * written back.
     */
    public static synchronized FamilyRules.PinLock familyPinLock(Context c) {
        SharedPreferences p = prefs(c);
        FamilyRules.PinLock stored = storedFamilyPinLock(p);
        FamilyRules.PinLock now = FamilyRules.currentLock(stored, System.currentTimeMillis(),
                android.os.SystemClock.elapsedRealtime(), bootCount(c));
        if (FamilyRules.lockChanged(stored, now)) putFamilyPinLock(p.edit(), now).commit();
        return now;
    }

    public static synchronized void recordRightFamilyPin(Context c) {
        resetFamilyPinLock(prefs(c).edit()).commit();
    }

    /** When the gate last locked after 3 wrong numbers (0 = never). Shown in the panel. */
    public static long familyPinLastLockout(Context c) {
        return prefs(c).getLong("family_pin_last_lockout", 0L);
    }

    // ---- Profile chosen in the panel ----

    /** Makes this phone that elder's (from the backend's list); the next sync loads the rest. */
    public static void chooseElder(Context c, String elderId, String name, boolean demo) {
        LocationCleanup.Cloud before = LocationCleanup.Cloud.now(c);
        prefs(c).edit()
                .putString("elder_id", elderId == null ? "" : elderId.trim())
                .putString("elder_name", name == null ? "" : name.trim())
                .putBoolean("demo_profile", demo)
                .apply();
        LocationConsent.forgetIfMoved(c, before);
        stampElderProfile(c);
    }

    /**
     * Notes which elder this phone serves. When it changed since the last note (the panel's
     * profile list, or SET_CLOUD over ADB with another elder_id), the previous elder's rows waiting
     * to upload are dropped and the notice history from before now stays on the phone, so nothing
     * of the previous elder reaches the new profile. The first note ever is not a change.
     */
    public static void stampElderProfile(Context c) {
        String current = elderId(c);
        String stamped = prefs(c).getString("profile_stamp_id", "");
        if (current.isEmpty() || current.equals(stamped)) return;
        SharedPreferences.Editor e = prefs(c).edit().putString("profile_stamp_id", current);
        if (FamilyRules.isProfileSwitch(stamped, current)) {
            e.putLong("profile_since_ms", System.currentTimeMillis())
                    .remove("pending_up_elder_contacts")
                    .remove("pending_up_elder_reminders");
        }
        e.apply();
    }

    /** When this phone last changed elder (0 = never): older notices are not sent to the new one. */
    public static long profileSinceMs(Context c) {
        return prefs(c).getLong("profile_since_ms", 0L);
    }

    /**
     * A demonstration profile (made-up people, no real data): the panel lists only demonstration
     * profiles while it is on, so a recording never shows a real name. Set by the sync from
     * elders.is_demo.
     */
    public static boolean isDemoProfile(Context c) {
        return prefs(c).getBoolean("demo_profile", false);
    }

    public static void setDemoProfile(Context c, boolean demo) {
        prefs(c).edit().putBoolean("demo_profile", demo).apply();
    }

    // ---- Home screen settings from the family ----

    /** The family's tile order as tile keys (phone, whatsapp, photos, ask, ...); empty = the phone's default. */
    public static List<String> tileOrder(Context c) {
        return FamilyRules.splitTileOrder(prefs(c).getString("tile_order", ""));
    }

    public static void setTileOrder(Context c, List<String> keys) {
        prefs(c).edit().putString("tile_order", FamilyRules.joinTileOrder(keys)).apply();
    }

    /** URGENCIA is a family switch (off by default); it is never added to fill a gap. */
    public static boolean urgentTileEnabled(Context c) {
        return isTileEnabled(c, "sos", false);
    }

    public static void setUrgentContactId(Context c, String contactId) {
        prefs(c).edit().putString("urgent_contact_id", contactId == null ? "" : contactId.trim()).apply();
    }

    /**
     * The faces 1, 2, 3: the first three contacts of her list (as the family apps say; is_speed_dial
     * is not used), leaving out any without a number, which is not drawn.
     */
    public static List<ContactItem> faceContacts(Context c) {
        List<ContactItem> all = contacts(c);
        List<ContactItem> faces = new ArrayList<>();
        for (ContactItem it : all.subList(0, Math.min(FACE_COUNT, all.size()))) {
            if (!it.phone.trim().isEmpty()) faces.add(it);
        }
        return faces;
    }

    private static final int FACE_COUNT = 3;

    /**
     * Who URGENCIA calls: the contact the family chose, if it still has a number; otherwise face 1.
     * Null when nobody can be called.
     */
    public static ContactItem urgentContact(Context c) {
        String id = prefs(c).getString("urgent_contact_id", "");
        if (!id.isEmpty()) {
            for (ContactItem it : contacts(c)) {
                if (id.equals(it.id) && !it.phone.trim().isEmpty()) return it;
            }
        }
        List<ContactItem> faces = faceContacts(c);
        return faces.isEmpty() ? null : faces.get(0);
    }

    // ---- Expired notices already sent to the family's cloud ----

    public static java.util.Set<String> expiredNoticesSent(Context c) {
        return new java.util.HashSet<>(prefs(c).getStringSet("expired_notices_sent",
                java.util.Collections.emptySet()));
    }

    public static void setExpiredNoticesSent(Context c, java.util.Set<String> ids) {
        prefs(c).edit().putStringSet("expired_notices_sent", new java.util.HashSet<>(ids)).apply();
    }

    public static long expiredNoticesRetryAt(Context c) {
        return prefs(c).getLong("expired_notices_retry_at", 0L);
    }

    public static void setExpiredNoticesRetryAt(Context c, long atMs) {
        prefs(c).edit().putLong("expired_notices_retry_at", atMs).apply();
    }

    // ---- Notices made by the panel's tests (never sent to the family as real ones) ----

    /** Test notices are forgotten after this long (the cloud keeps 7 days of history). */
    private static final long TEST_NOTICE_KEEP_MS = 8L * 24 * 3_600_000L;

    /** The times of the notices the panel's tests created («Probar el aviso de …»). */
    public static java.util.Set<Long> familyTestNoticeTimes(Context c) {
        java.util.Set<Long> out = new java.util.HashSet<>();
        for (String s : prefs(c).getStringSet("family_test_notice_ms", java.util.Collections.emptySet())) {
            try {
                out.add(Long.parseLong(s));
            } catch (NumberFormatException ignored) {
                // A damaged entry only means one test notice could be sent; skip it.
            }
        }
        return out;
    }

    public static void addFamilyTestNoticeTime(Context c, long whenMs) {
        long oldest = System.currentTimeMillis() - TEST_NOTICE_KEEP_MS;
        java.util.Set<String> keep = new java.util.HashSet<>();
        for (Long t : familyTestNoticeTimes(c)) if (t >= oldest) keep.add(String.valueOf(t));
        keep.add(String.valueOf(whenMs));
        prefs(c).edit().putStringSet("family_test_notice_ms", keep).apply();
    }
}
