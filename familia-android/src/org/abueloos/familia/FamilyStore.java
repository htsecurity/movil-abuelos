package org.abueloos.familia;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The family's data and its sync with the cloud. Android twin of FamilyStore in
 * ios/Sources/Models.swift.
 *
 * Threading: every public method must be called on the main thread, every listener and callback
 * runs on the main thread. Network requests run one after another on a single background thread,
 * so writes reach the cloud in the order they were made.
 */
final class FamilyStore {
    /** The phone pulls from the cloud every 3 minutes. */
    static final int PHONE_SYNC_MINUTES = 3;

    static final int CLOUD_NOT_CONFIGURED = 0;
    static final int CLOUD_UNTESTED = 1;
    static final int CLOUD_OK = 2;
    static final int CLOUD_FAILED = 3;

    static final int TOAST_SUCCESS = 0;
    static final int TOAST_INFO = 1;
    static final int TOAST_WARNING = 2;

    interface Listener {
        /** Something changed (data, selection, cloud state, refreshing flag). Main thread. */
        void onStoreChanged();
    }

    interface ToastSink {
        void onToast(String text, int kind);
    }

    private static final String PREFS = "familia";
    private static final String KEY_URL = "supabase_url";
    private static final String KEY_KEY = "supabase_key";
    private static final String KEY_SNAPSHOT = "snapshot";
    private static final int SNAPSHOT_VERSION = 1;

    private static final String T_CONTACTS = "elder_contacts";
    private static final String T_REMINDERS = "elder_reminders";
    private static final String T_GEOFENCES = "elder_geofences";
    private static final String UPSERT_PREFER = "resolution=merge-duplicates,return=minimal";

    /** Columns of the elders table that only live on this device. */
    private static final Set<String> LOCAL_COLUMNS = new HashSet<>(java.util.Arrays.asList("phone", "device_name"));

    private static FamilyStore instance;

    static synchronized FamilyStore get(Context c) {
        if (instance == null) instance = new FamilyStore(c.getApplicationContext());
        return instance;
    }

    private final Context app;
    private final SharedPreferences prefs;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService net = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "familia-cloud");
        t.setDaemon(true);
        return t;
    });
    private final CopyOnWriteArrayList<Listener> listeners = new CopyOnWriteArrayList<>();
    private ToastSink toastSink;

    private final List<Models.Elder> elders = new ArrayList<>();
    private final List<Models.Contact> contacts = new ArrayList<>();
    private final List<Models.Reminder> reminders = new ArrayList<>();
    private final List<Models.Geofence> geofences = new ArrayList<>();
    private String selectedElderId = Models.Seed.SELECTED;
    /** "table|id" deletes that have not reached the cloud yet, so refresh() must not bring them back. */
    private final LinkedHashSet<String> pendingDeletes = new LinkedHashSet<>();
    /** "table|id" rows saved here that the cloud has not accepted yet; refresh() keeps them and retries. */
    private final LinkedHashSet<String> pendingUpserts = new LinkedHashSet<>();
    /** Elder columns edited here and not sent yet, per grandparent. refresh() leaves them alone. */
    private final Map<String, JSONObject> pendingElderFields = new HashMap<>();
    /** Elder columns being sent right now, per grandparent. refresh() leaves them alone too. */
    private final Map<String, JSONObject> inFlightElderFields = new HashMap<>();
    private final Map<String, Runnable> elderPushTasks = new HashMap<>();
    private final Map<String, Bitmap> imageCache = new HashMap<>();
    /** Her agenda (docs/AGENDA.md): its own state, sent and read by refresh(). */
    private final AgendaStore agenda;

    private String supabaseUrl;
    private String supabaseKey;
    private int cloudState;
    private long cloudCheckedAt;
    private String cloudError = "";
    private boolean refreshing;
    private boolean refreshAgain;
    private final List<Runnable> afterRefresh = new ArrayList<>();
    private Models.Outcome lastElderSync;

    /** Bumped whenever what the screens show may have changed (not for the refreshing spinner alone). */
    private int revision;
    private boolean notifyPosted;
    private final Runnable notifyRunnable = () -> {
        notifyPosted = false;
        for (Listener l : listeners) l.onStoreChanged();
    };
    private final Runnable saveRunnable = this::saveSnapshotNow;

    private FamilyStore(Context app) {
        this.app = app;
        this.prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        supabaseUrl = prefs.getString(KEY_URL, "");
        supabaseKey = prefs.getString(KEY_KEY, "");
        cloudState = isCloudConfigured() ? CLOUD_UNTESTED : CLOUD_NOT_CONFIGURED;
        agenda = new AgendaStore(this, app);
        if (!loadSnapshot()) loadSample();
        // Sample telemetry should look like "today", not like the day it was seeded.
        String today = Models.todayString();
        for (Models.Elder e : elders) if (e.telemetryIsSample) e.morningCheckinDate = today;
    }

    // ==========================================================================================
    // Listeners and toasts

    void addListener(Listener l) {
        if (!listeners.contains(l)) listeners.add(l);
    }

    void removeListener(Listener l) {
        listeners.remove(l);
    }

    void setToastSink(ToastSink sink) {
        toastSink = sink;
    }

    void showToast(String text, int kind) {
        if (toastSink != null) toastSink.onToast(text, kind);
    }

    /** Marks the data as changed: saves soon and tells the listeners (coalesced). */
    private void changed() {
        scheduleSave();
        notifyOnly();
    }

    private void scheduleSave() {
        main.removeCallbacks(saveRunnable);
        main.postDelayed(saveRunnable, 400);
    }

    /** Something the screens show changed (cloud state, sync line), without data to save. */
    private void notifyOnly() {
        revision++;
        notifyChrome();
    }

    /** Only the top bar changed (refreshing spinner, "Comprobado hace..."): screens need no rebuild. */
    private void notifyChrome() {
        if (notifyPosted) return;
        notifyPosted = true;
        main.post(notifyRunnable);
    }

    /** Changes every time the content of the screens may differ. Equal value = nothing to redraw. */
    int revision() {
        return revision;
    }

    /** Writes the snapshot now (the app is going to the background and may be killed). */
    void flush() {
        main.removeCallbacks(saveRunnable);
        saveSnapshotNow();
    }

    // ==========================================================================================
    // Reading state

    /** All grandparents, in display order. Do not modify the list or its objects. */
    List<Models.Elder> elders() {
        return Collections.unmodifiableList(elders);
    }

    String selectedElderId() {
        return selectedElderId;
    }

    void selectElder(String elderId) {
        if (elderId == null || elderId.equals(selectedElderId) || elder(elderId) == null) return;
        selectedElderId = elderId;
        changed();
    }

    /** The selected grandparent (never null). */
    Models.Elder currentElder() {
        Models.Elder e = elder(selectedElderId);
        if (e != null) return e;
        if (!elders.isEmpty()) return elders.get(0);
        Models.Elder blank = new Models.Elder();
        blank.id = "?";
        blank.name = "?";
        return blank;
    }

    Models.Elder elder(String elderId) {
        for (Models.Elder e : elders) if (e.id.equals(elderId)) return e;
        return null;
    }

    /** Contacts of one grandparent sorted by sort_order, then id. A new list; the objects are live. */
    List<Models.Contact> contactsFor(String elderId) {
        List<Models.Contact> list = new ArrayList<>();
        for (Models.Contact c : contacts) if (c.elderId.equals(elderId)) list.add(c);
        Collections.sort(list, (a, b) -> a.sortOrder != b.sortOrder
                ? Integer.compare(a.sortOrder, b.sortOrder) : a.id.compareTo(b.id));
        return list;
    }

    /** The phone shows the first three contacts of the list on its home screen. is_speed_dial is unused. */
    List<Models.Contact> speedDialFor(String elderId) {
        // Numbers still waiting for the family's approval are skipped by her phone.
        List<Models.Contact> all = new ArrayList<>();
        for (Models.Contact c : contactsFor(elderId)) if (c.approved) all.add(c);
        return new ArrayList<>(all.subList(0, Math.min(3, all.size())));
    }

    /** Reminders of one grandparent sorted by time (a "9:00" written elsewhere comes before "21:00"). */
    List<Models.Reminder> remindersFor(String elderId) {
        List<Models.Reminder> list = new ArrayList<>();
        for (Models.Reminder r : reminders) if (r.elderId.equals(elderId)) list.add(r);
        Collections.sort(list, (a, b) -> MedTimes.normalize(a.timeHm).compareTo(MedTimes.normalize(b.timeHm)));
        return list;
    }

    List<Models.Geofence> geofencesFor(String elderId) {
        List<Models.Geofence> list = new ArrayList<>();
        for (Models.Geofence g : geofences) if (g.elderId.equals(elderId)) list.add(g);
        return list;
    }

    Models.Contact contact(String id) {
        for (Models.Contact c : contacts) if (c.id.equals(id)) return c;
        return null;
    }

    Models.Reminder reminder(String id) {
        for (Models.Reminder r : reminders) if (r.id.equals(id)) return r;
        return null;
    }

    boolean isCloudConfigured() {
        return !supabaseUrl.isEmpty() && !supabaseKey.isEmpty();
    }

    AgendaStore agenda() {
        return agenda;
    }

    /** An agenda change was queued: save, redraw, and send it now through refresh(). */
    void agendaEdited() {
        changed();
        refresh();
    }

    /** CLOUD_NOT_CONFIGURED, CLOUD_UNTESTED, CLOUD_OK or CLOUD_FAILED. */
    int cloudState() {
        return cloudState;
    }

    /** When the cloud last answered well (epoch ms), for CLOUD_OK. */
    long cloudCheckedAt() {
        return cloudCheckedAt;
    }

    /** Spanish reason for CLOUD_FAILED. */
    String cloudError() {
        return cloudError;
    }

    String supabaseUrl() {
        return supabaseUrl;
    }

    String supabaseKey() {
        return supabaseKey;
    }

    boolean isRefreshing() {
        return refreshing;
    }

    /** The cloud answered at least once this session. */
    boolean hasLiveData() {
        return cloudState == CLOUD_OK;
    }

    /** Battery, GPS and check-in of this grandparent come from their phone, not from the example. */
    boolean isLive(Models.Elder e) {
        return hasLiveData() && !e.telemetryIsSample;
    }

    /** Result of the last push of elder settings (null while waiting / nothing sent yet). */
    Models.Outcome lastElderSync() {
        return lastElderSync;
    }

    // ==========================================================================================
    // Elder settings (debounced, only the changed columns)

    /**
     * Changes one setting of grandparent elderId (the one the screen was built for, never "whoever
     * is selected now", so a stale screen cannot write to another grandparent). Known columns: name, secret_family_word,
     * show_radio_tile, show_bank_tile, show_whatsapp_tile, auto_speakerphone, block_unknown_callers
     * (sent to the cloud), phone, device_name (only on this device). Any other column is kept in
     * Elder.extras and sent to the cloud as is. Sending waits 0.9 s after the last change.
     */
    void setElderField(String elderId, String column, Object value) {
        Models.Elder e = elder(elderId);
        if (e == null) return;
        Object v = value == null ? JSONObject.NULL : value;
        switch (column) {
            case "name": e.name = String.valueOf(value == null ? "" : value); break;
            case "phone": e.phone = String.valueOf(value == null ? "" : value); break;
            case "device_name": e.deviceName = String.valueOf(value == null ? "" : value); break;
            case "secret_family_word": e.secretFamilyWord = String.valueOf(value == null ? "" : value); break;
            case "show_radio_tile": e.showRadioTile = Boolean.TRUE.equals(value); break;
            case "show_bank_tile": e.showBankTile = Boolean.TRUE.equals(value); break;
            case "show_whatsapp_tile": e.showWhatsappTile = Boolean.TRUE.equals(value); break;
            case "auto_speakerphone": e.autoSpeakerphone = Boolean.TRUE.equals(value); break;
            case "block_unknown_callers": e.blockUnknownCallers = Boolean.TRUE.equals(value); break;
            default:
                try {
                    e.extras.put(column, v);
                } catch (JSONException ignored) {
                    // only for NaN numbers
                }
        }
        changed();
        if (LOCAL_COLUMNS.contains(column)) return;
        queueElderField(e.id, column, v);
    }

    private void queueElderField(String elderId, String column, Object value) {
        JSONObject fields = pendingElderFields.get(elderId);
        if (fields == null) {
            fields = new JSONObject();
            pendingElderFields.put(elderId, fields);
        }
        try {
            fields.put(column, value);
        } catch (JSONException ignored) {
            // NaN only
        }
        lastElderSync = null;
        Runnable old = elderPushTasks.remove(elderId);
        if (old != null) main.removeCallbacks(old);
        Runnable task = () -> pushElderFields(elderId);
        elderPushTasks.put(elderId, task);
        main.postDelayed(task, 900);
    }

    private void pushElderFields(String elderId) {
        elderPushTasks.remove(elderId);
        // Taken out before sending so edits made meanwhile are kept for the next push.
        JSONObject fields = pendingElderFields.remove(elderId);
        if (fields == null || fields.length() == 0) return;
        // URGENCIA's contact goes in a PATCH of its own: if the cloud refuses it (the contact was
        // deleted on another device), the other settings must still land.
        if (fields.has(HomeV2.COL_URGENT) && fields.length() > 1) {
            JSONObject rest = new JSONObject();
            JSONObject urgent = new JSONObject();
            Iterator<String> it = fields.keys();
            try {
                while (it.hasNext()) {
                    String k = it.next();
                    (HomeV2.COL_URGENT.equals(k) ? urgent : rest).put(k, fields.opt(k));
                }
            } catch (JSONException ignored) {
                // NaN only
            }
            sendElderFields(elderId, rest);
            sendElderFields(elderId, urgent);
            return;
        }
        sendElderFields(elderId, fields);
    }

    /**
     * True when a refused URGENCIA contact should be dropped instead of sent again: it is no longer
     * one of this grandparent's contacts here (deleted, or moved to another grandparent). A
     * contact still here may be waiting for its own upload, so it is retried.
     */
    private boolean urgentContactGone(String elderId, JSONObject fields) {
        if (fields.length() != 1 || !fields.has(HomeV2.COL_URGENT) || fields.isNull(HomeV2.COL_URGENT)) return false;
        Models.Contact c = contact(fields.optString(HomeV2.COL_URGENT, ""));
        return c == null || !c.elderId.equals(elderId);
    }

    /** URGENCIA goes back to face 1 here when the contact the cloud refused is still the chosen one. */
    private void dropUrgentContact(String elderId, JSONObject fields) {
        Models.Elder e = elder(elderId);
        if (e != null && fields.optString(HomeV2.COL_URGENT, "").equals(HomeV2.urgentContactId(e))) {
            try {
                e.extras.put(HomeV2.COL_URGENT, JSONObject.NULL);
            } catch (JSONException ignored) {
                // never for NULL
            }
        }
        showToast("La persona elegida para Urgencia ya no está en sus contactos. Urgencia llamará a la cara 1.",
                TOAST_WARNING);
    }

    private void sendElderFields(String elderId, JSONObject fields) {
        markInFlight(elderId, fields);
        String url = supabaseUrl, key = supabaseKey;
        String body = fields.toString();
        background(() -> sendBlocking(url, key, "PATCH", "elders?id=eq." + CloudClient.enc(elderId), body, null, true),
                result -> {
                    Models.Outcome outcome = result != null ? result : Models.Outcome.failed("error inesperado.");
                    clearInFlight(elderId, fields);
                    if (outcome.isFailed() && urgentContactGone(elderId, fields)) {
                        dropUrgentContact(elderId, fields);
                        scheduleSave();
                        notifyOnly();
                        return;
                    }
                    if (outcome.isFailed()) {
                        JSONObject again = pendingElderFields.get(elderId);
                        if (again == null) {
                            again = new JSONObject();
                            pendingElderFields.put(elderId, again);
                        }
                        Iterator<String> it = fields.keys();
                        while (it.hasNext()) {
                            String k = it.next();
                            if (!again.has(k)) {
                                try {
                                    again.put(k, fields.opt(k));
                                } catch (JSONException ignored) {
                                    // NaN only
                                }
                            }
                        }
                    }
                    lastElderSync = outcome;
                    // Saved so a failed change is retried after a restart too.
                    scheduleSave();
                    notifyOnly();
                });
    }

    private void markInFlight(String elderId, JSONObject fields) {
        JSONObject f = inFlightElderFields.get(elderId);
        if (f == null) {
            f = new JSONObject();
            inFlightElderFields.put(elderId, f);
        }
        Iterator<String> it = fields.keys();
        while (it.hasNext()) {
            String k = it.next();
            try {
                f.put(k, fields.opt(k));
            } catch (JSONException ignored) {
                // NaN only
            }
        }
    }

    private void clearInFlight(String elderId, JSONObject fields) {
        JSONObject f = inFlightElderFields.get(elderId);
        if (f == null) return;
        Iterator<String> it = fields.keys();
        List<String> keys = new ArrayList<>();
        while (it.hasNext()) keys.add(it.next());
        for (String k : keys) f.remove(k);
        if (f.length() == 0) inFlightElderFields.remove(elderId);
    }

    /** Columns of this grandparent that refresh() must not overwrite. */
    private Set<String> blockedColumns(String elderId) {
        Set<String> set = new HashSet<>();
        for (Map<String, JSONObject> m : java.util.Arrays.asList(pendingElderFields, inFlightElderFields)) {
            JSONObject f = m.get(elderId);
            if (f == null) continue;
            Iterator<String> it = f.keys();
            while (it.hasNext()) set.add(it.next());
        }
        return set;
    }

    /** Lets unknown callers through for some hours ("Espera al médico"). */
    void openDoctorWindow(String elderId, int hours) {
        Models.Elder e = elder(elderId);
        if (e == null) return;
        long until = System.currentTimeMillis() + hours * 3_600_000L;
        e.doctorWindowUntil = until;
        changed();
        sendDoctorWindow(e, Models.isoUtc(until),
                "Ventana para el médico abierta hasta las " + Models.hourMinute(until));
    }

    void closeDoctorWindow(String elderId) {
        Models.Elder e = elder(elderId);
        if (e == null) return;
        e.doctorWindowUntil = 0;
        changed();
        sendDoctorWindow(e, null, "Ventana para el médico cerrada");
    }

    private void sendDoctorWindow(Models.Elder e, String iso, String what) {
        JSONObject fields = new JSONObject();
        try {
            fields.put("doctor_window_until", iso == null ? JSONObject.NULL : iso);
        } catch (JSONException ignored) {
            // never
        }
        String id = e.id, name = e.name, url = supabaseUrl, key = supabaseKey, body = fields.toString();
        markInFlight(id, fields);
        background(() -> sendBlocking(url, key, "PATCH", "elders?id=eq." + CloudClient.enc(id), body, null, true),
                result -> {
                    clearInFlight(id, fields);
                    report(result != null ? result : Models.Outcome.failed("error inesperado."), what, name);
                });
    }

    // ==========================================================================================
    // Contacts

    /**
     * Adds a new contact or replaces the one with the same id. photo (may be null) is kept on this
     * device and, with a connected cloud, sent to her phone. A new contact goes to the end of the list.
     */
    void saveContact(Models.Contact contact, Bitmap photo) {
        Models.Contact c = contact.copy();
        c.isSample = false;
        keepStorePhotoFields(c, contact(c.id));
        if (photo != null) {
            storeImage(photo, "contact-" + c.id);
            c.hasPhoto = true;
            PhotoOutbox.get(app).setPhoto(this, PhotoRules.KIND_CONTACTS, c.id, c.elderId, c.photoObject, photo);
        }
        int i = indexOfContact(c.id);
        if (i >= 0) {
            contacts.set(i, c);
        } else {
            int max = -1;
            for (Models.Contact o : contactsFor(c.elderId)) max = Math.max(max, o.sortOrder);
            c.sortOrder = max + 1;
            contacts.add(c);
        }
        changed();
        upsertRow(T_CONTACTS, c.id, payloadOrNull(c), "Contacto «" + c.name + "» guardado", nameOf(c.elderId), true);
    }

    /** Lets her phone use a number she dictated by voice. */
    void approveContact(String id) {
        Models.Contact c = contact(id);
        if (c == null) return;
        c.approved = true;
        if ("Propuesto por voz".equals(c.relation)) c.relation = "";
        changed();
        upsertRow(T_CONTACTS, c.id, payloadOrNull(c), "Contacto «" + c.name + "» aprobado", nameOf(c.elderId), true);
    }

    // ---- Voice assistant alerts (fall, feeling ill, lost, scam) ----------------------------

    private final List<Models.ElderAlert> alerts = new ArrayList<>();
    /** Marked seen here; kept so a refresh that started before the PATCH does not bring them back. */
    private final Set<String> seenAlerts = new HashSet<>();

    List<Models.ElderAlert> alertsFor(String elderId) {
        List<Models.ElderAlert> out = new ArrayList<>();
        for (Models.ElderAlert al : alerts) if (al.elderId.equals(elderId)) out.add(al);
        return out;
    }

    void markAlertSeen(String alertId) {
        seenAlerts.add(alertId);
        for (Iterator<Models.ElderAlert> it = alerts.iterator(); it.hasNext(); ) {
            if (it.next().id.equals(alertId)) it.remove();
        }
        changed();
        if (!isCloudConfigured()) return;
        String url = supabaseUrl, key = supabaseKey;
        String body = "{\"seen_at\":\"" + java.time.Instant.now().toString() + "\"}";
        background(() -> sendBlocking(url, key, "PATCH", "elder_alerts?id=eq." + CloudClient.enc(alertId),
                body, null, false), outcome -> { });
    }

    void deleteContacts(List<String> ids) {
        List<Models.Contact> removed = new ArrayList<>();
        for (Models.Contact c : contacts) if (ids.contains(c.id)) removed.add(c);
        if (removed.isEmpty()) return;
        String elderId = removed.get(0).elderId;
        contacts.removeAll(removed);
        List<String> remote = new ArrayList<>();
        for (Models.Contact c : removed) {
            removeImage("contact-" + c.id);
            PhotoOutbox.get(app).rowRemoved(this, PhotoRules.KIND_CONTACTS, c.id, c.elderId, c.photoObject);
            pendingUpserts.remove(T_CONTACTS + "|" + c.id);
            if (!c.isSample) remote.add(c.id);
        }
        changed();
        boolean lastOne = contactsFor(elderId).isEmpty();
        deleteRemote(T_CONTACTS, remote,
                removed.size() == 1 ? "Contacto «" + removed.get(0).name + "» quitado" : "Contactos quitados",
                nameOf(elderId),
                lastOne ? "Su móvil conservará sus contactos hasta que añadas otro." : null);
    }

    /** Moves the contact at position `from` of contactsFor(elderId) to position `to` (final index). */
    void moveContact(String elderId, int from, int to) {
        List<Models.Contact> list = contactsFor(elderId);
        if (from < 0 || from >= list.size() || to < 0 || to >= list.size() || from == to) return;
        Models.Contact moving = list.remove(from);
        list.add(to, moving);
        List<Models.Contact> changedRows = new ArrayList<>();
        for (int order = 0; order < list.size(); order++) {
            Models.Contact c = list.get(order);
            if (c.sortOrder != order) {
                c.sortOrder = order;
                changedRows.add(c);
            }
        }
        changed();
        String elderName = nameOf(elderId);
        List<Models.Contact> real = new ArrayList<>();
        for (Models.Contact c : changedRows) if (!c.isSample) real.add(c);
        if (real.isEmpty() || !isCloudConfigured()) return;
        final int[] left = {real.size()};
        final Models.Outcome[] worst = {Models.Outcome.OK};
        for (Models.Contact c : real) {
            upsertRow(T_CONTACTS, c.id, payloadOrNull(c), null, elderName, false, outcome -> {
                if (outcome.isFailed()) worst[0] = outcome;
                if (--left[0] == 0 && worst[0].isFailed()) report(worst[0], "Nuevo orden guardado", elderName);
            });
        }
    }

    private int indexOfContact(String id) {
        for (int i = 0; i < contacts.size(); i++) if (contacts.get(i).id.equals(id)) return i;
        return -1;
    }

    // ==========================================================================================
    // Reminders

    /**
     * Adds a new reminder or replaces the one with the same id. boxPhoto (may be null) is kept here
     * and, with a connected cloud, sent to her phone.
     */
    void saveReminder(Models.Reminder reminder, Bitmap boxPhoto) {
        Models.Reminder r = putReminder(reminder, boxPhoto);
        changed();
        upsertRow(T_REMINDERS, r.id, payloadOrNull(r), MedTimes.savedWhat(r.title, Collections.singletonList(r.timeHm)),
                nameOf(r.elderId), true);
    }

    /**
     * New reminders of one medicine at several times (MedTimes): one row and one upsert each, one
     * message for all. boxPhoto (may be null) is stored and sent for every row: a row owns its
     * box file, which is deleted when that row is removed or gets another photo.
     */
    void addReminders(List<Models.Reminder> rows, Bitmap boxPhoto) {
        if (rows.isEmpty()) return;
        List<Models.Reminder> saved = new ArrayList<>();
        List<String> times = new ArrayList<>();
        for (Models.Reminder row : rows) {
            Models.Reminder r = putReminder(row, boxPhoto);
            saved.add(r);
            times.add(r.timeHm);
        }
        changed();
        Models.Reminder first = saved.get(0);
        String what = MedTimes.savedWhat(first.title, times);
        String elderName = nameOf(first.elderId);
        final int[] left = {saved.size()};
        final Models.Outcome[] worst = {Models.Outcome.OK};
        for (Models.Reminder r : saved) {
            upsertRow(T_REMINDERS, r.id, payloadOrNull(r), null, elderName, false, outcome -> {
                if (outcome.isFailed() || (outcome.kind == Models.Outcome.LOCAL && !worst[0].isFailed())) {
                    worst[0] = outcome;
                }
                if (--left[0] == 0) report(worst[0], what, elderName);
            });
        }
    }

    /** Adds the reminder here or replaces the one with its id; keeps and sends boxPhoto (may be null). */
    private Models.Reminder putReminder(Models.Reminder reminder, Bitmap boxPhoto) {
        Models.Reminder r = reminder.copy();
        r.isSample = false;
        keepStorePhotoFields(r, reminder(r.id));
        if (boxPhoto != null) {
            storeImage(boxPhoto, "box-" + r.id);
            r.hasBoxPhoto = true;
            PhotoOutbox.get(app).setPhoto(this, PhotoRules.KIND_REMINDERS, r.id, r.elderId, r.photoObject, boxPhoto);
        }
        int i = -1;
        for (int k = 0; k < reminders.size(); k++) if (reminders.get(k).id.equals(r.id)) i = k;
        if (i >= 0) reminders.set(i, r); else reminders.add(r);
        return r;
    }

    /** Removes reminders here; in the cloud they are switched off (active=false), the phone drops them. */
    void deleteReminders(List<String> ids) {
        List<Models.Reminder> removed = new ArrayList<>();
        for (Models.Reminder r : reminders) if (ids.contains(r.id)) removed.add(r);
        if (removed.isEmpty()) return;
        String elderId = removed.get(0).elderId;
        reminders.removeAll(removed);
        List<String> remote = new ArrayList<>();
        for (Models.Reminder r : removed) {
            removeImage("box-" + r.id);
            PhotoOutbox.get(app).rowRemoved(this, PhotoRules.KIND_REMINDERS, r.id, r.elderId, r.photoObject);
            pendingUpserts.remove(T_REMINDERS + "|" + r.id);
            if (!r.isSample) remote.add(r.id);
        }
        changed();
        boolean lastOne = remindersFor(elderId).isEmpty();
        deleteRemote(T_REMINDERS, remote,
                removed.size() == 1
                        ? "Aviso " + MedTimes.ofTimes(Collections.singletonList(removed.get(0).timeHm)) + " quitado"
                        : "Avisos quitados",
                nameOf(elderId),
                lastOne ? "Ojo: su móvil seguirá avisando hasta que añadas otra medicina." : null);
    }

    // ==========================================================================================
    // Quiet places

    void addGeofence(Models.Geofence zone) {
        Models.Geofence g = zone;
        g.isSample = false;
        geofences.add(g);
        changed();
        upsertRow(T_GEOFENCES, g.id, payloadOrNull(g), "Lugar «" + g.name + "» guardado", nameOf(g.elderId), true);
    }

    void deleteGeofence(String geofenceId) {
        Models.Geofence zone = null;
        for (Models.Geofence g : geofences) if (g.id.equals(geofenceId)) zone = g;
        if (zone == null) return;
        geofences.remove(zone);
        pendingUpserts.remove(T_GEOFENCES + "|" + zone.id);
        changed();
        List<String> remote = new ArrayList<>();
        if (!zone.isSample) remote.add(zone.id);
        deleteRemote(T_GEOFENCES, remote, "Lugar «" + zone.name + "» quitado", nameOf(zone.elderId), null);
    }

    // ==========================================================================================
    // Writes to the cloud

    private interface Done<T> {
        void done(T result);
    }

    private interface Work<T> {
        T run();
    }

    /** Runs work on the network thread, then done on the main thread. */
    private <T> void background(Work<T> work, Done<T> done) {
        net.execute(() -> {
            T result;
            try {
                result = work.run();
            } catch (RuntimeException e) {
                result = null;
            }
            final T r = result;
            main.post(() -> done.done(r));
        });
    }

    private static JSONObject payloadOrNull(Object row) {
        try {
            if (row instanceof Models.Contact) return ((Models.Contact) row).payload();
            if (row instanceof Models.Reminder) return ((Models.Reminder) row).payload();
            if (row instanceof Models.Geofence) return ((Models.Geofence) row).payload();
        } catch (JSONException ignored) {
            // NaN coordinates only
        }
        return null;
    }

    private void upsertRow(String table, String id, JSONObject payload, String what, String elderName, boolean report) {
        upsertRow(table, id, payload, what, elderName, report, null);
    }

    /** Insert-or-update by id, so rows created offline or edited later always land. */
    private void upsertRow(String table, String id, JSONObject payload, String what, String elderName,
                           boolean report, Done<Models.Outcome> then) {
        if (!isCloudConfigured() || payload == null) {
            Models.Outcome o = payload == null ? Models.Outcome.failed("datos no válidos.") : Models.Outcome.LOCAL_ONLY;
            if (report) report(o, what, elderName);
            if (then != null) then.done(o);
            return;
        }
        String k = table + "|" + id;
        pendingUpserts.add(k);
        changed();
        String url = supabaseUrl, key = supabaseKey, body = payload.toString();
        background(() -> sendBlocking(url, key, "POST", table + "?on_conflict=id", body, UPSERT_PREFER, false),
                outcome -> {
                    if (outcome != null && !outcome.isFailed()) pendingUpserts.remove(k);
                    changed();
                    Models.Outcome o = outcome != null ? outcome : Models.Outcome.failed("error inesperado.");
                    if (report) report(o, what, elderName);
                    if (then != null) then.done(o);
                });
    }

    private void deleteRemote(String table, List<String> rows, String what, String elderName, String lastOneWarning) {
        if (!isCloudConfigured() || rows.isEmpty()) {
            showToast(what + ".", TOAST_SUCCESS);
            return;
        }
        for (String id : rows) pendingDeletes.add(table + "|" + id);
        changed();
        String url = supabaseUrl, key = supabaseKey;
        List<String> keys = new ArrayList<>();
        for (String id : rows) keys.add(table + "|" + id);
        background(() -> {
            Map<String, Models.Outcome> results = new HashMap<>();
            for (String k : keys) results.put(k, deleteBlocking(url, key, k));
            return results;
        }, results -> {
            Models.Outcome worst = Models.Outcome.OK;
            if (results == null) worst = Models.Outcome.failed("error inesperado.");
            else for (Map.Entry<String, Models.Outcome> en : results.entrySet()) {
                if (en.getValue().isFailed()) worst = en.getValue();
                else pendingDeletes.remove(en.getKey());
            }
            changed();
            if (worst.isFailed()) {
                showToast(what + " en esta app, pero la nube no lo aceptó: " + worst.why + " Se reintentará.", TOAST_WARNING);
            } else if (lastOneWarning != null) {
                showToast(what + ". " + lastOneWarning, TOAST_INFO);
            } else {
                report(worst, what, elderName);
            }
        });
    }

    /** Contacts and places are deleted; reminders are switched off (the phone only pulls active ones). */
    private static Models.Outcome deleteBlocking(String url, String key, String pendingKey) {
        int bar = pendingKey.indexOf('|');
        String table = pendingKey.substring(0, bar);
        String id = CloudClient.enc(pendingKey.substring(bar + 1));
        if (T_REMINDERS.equals(table)) {
            return sendBlocking(url, key, "PATCH", T_REMINDERS + "?id=eq." + id, "{\"active\":false}", null, false);
        }
        return sendBlocking(url, key, "DELETE", table + "?id=eq." + id, null, null, false);
    }

    /** mustMatch: a PATCH that touches no row (RLS, wrong id) counts as a failure, not as sent. */
    private static Models.Outcome sendBlocking(String url, String key, String method, String path, String body,
                                               String prefer, boolean mustMatch) {
        if (url.isEmpty() || key.isEmpty()) return Models.Outcome.LOCAL_ONLY;
        CloudClient.Response r = CloudClient.request(url, key, method, path, body,
                mustMatch ? "return=representation" : prefer);
        if (r.error != null) return Models.Outcome.failed(r.error);
        if (r.status == 401 || r.status == 403) return Models.Outcome.failed("sin permiso (HTTP " + r.status + ").");
        if (r.status < 200 || r.status >= 300) return Models.Outcome.failed("HTTP " + r.status + cloudMessage(r) + ".");
        if (mustMatch && r.rows().length() == 0) {
            return Models.Outcome.failed("la nube no encontró a esta persona (¿reglas de acceso?).");
        }
        return Models.Outcome.OK;
    }

    /**
     * ": <message>" from a PostgREST error body (e.g. "Could not find the 'x' column"), shortened,
     * or "" when the body has none. It says what is wrong instead of a bare HTTP code.
     */
    private static String cloudMessage(CloudClient.Response r) {
        String msg = "";
        try {
            String b = r.body.trim();
            if (b.startsWith("{")) msg = str(new JSONObject(b), "message", "").trim();
        } catch (JSONException ignored) {
            // not JSON
        }
        if (msg.endsWith(".")) msg = msg.substring(0, msg.length() - 1);
        if (msg.length() > 80) msg = msg.substring(0, 79) + "…";
        return msg.isEmpty() ? "" : ": " + msg;
    }

    /** Tells the family honestly where a change ended up. */
    private void report(Models.Outcome outcome, String what, String elderName) {
        if (what == null) return;
        String who = elderName == null || elderName.isEmpty() ? "su móvil" : "el móvil de " + elderName;
        String whoCap = elderName == null || elderName.isEmpty() ? "Su móvil" : "El móvil de " + elderName;
        switch (outcome.kind) {
            case Models.Outcome.LOCAL:
                showToast(what + " en esta app. Aún no llega " + (who.startsWith("el ") ? "al " + who.substring(3) : "a " + who) + ": falta conectar la nube.", TOAST_INFO);
                break;
            case Models.Outcome.SENT:
                showToast(what + ". " + whoCap + " lo recoge en unos " + PHONE_SYNC_MINUTES + " minutos.", TOAST_SUCCESS);
                break;
            default:
                showToast(what + " en esta app, pero la nube no lo aceptó: " + outcome.why, TOAST_WARNING);
        }
    }

    private String nameOf(String elderId) {
        Models.Elder e = elder(elderId);
        return e == null ? "" : e.name;
    }

    // ==========================================================================================
    // Cloud connection

    /**
     * Saves the Supabase address and public key, tests them and, when they work, uploads what was
     * added while testing (sample rows are dropped) and refreshes. done (may be null) runs at the end.
     */
    void saveCloudCredentials(String url, String key, Runnable done) {
        String u = url == null ? "" : url.trim();
        while (u.endsWith("/")) u = u.substring(0, u.length() - 1);
        if (u.endsWith("/rest/v1")) u = u.substring(0, u.length() - "/rest/v1".length());
        if (!u.isEmpty() && !u.contains("://")) u = "https://" + u;
        // Another cloud: the old one's agenda (and changes waiting for it) must never go to the new one.
        // The agenda keeps its own cloud's address, so disconnecting and connecting the same cloud
        // again keeps the changes still waiting to be sent.
        String agendaCloud = agenda.cloudUrl().isEmpty() ? supabaseUrl : agenda.cloudUrl();
        if (!u.isEmpty() && !u.equals(agendaCloud)) agenda.clear();
        if (!u.isEmpty()) agenda.setCloudUrl(u);
        supabaseUrl = u;
        supabaseKey = key == null ? "" : key.trim();
        prefs.edit().putString(KEY_URL, supabaseUrl).putString(KEY_KEY, supabaseKey).apply();
        if (!isCloudConfigured()) {
            cloudState = CLOUD_NOT_CONFIGURED;
            notifyOnly();
            if (done != null) done.run();
            return;
        }
        cloudState = CLOUD_UNTESTED;
        notifyOnly();
        testConnection(cloudIds -> {
            if (cloudState != CLOUD_OK) {
                if (done != null) done.run();
                return;
            }
            uploadLocalWork(cloudIds, () -> refresh(done));
        });
    }

    /** Forgets the cloud address and key. The data shown stays as it is. */
    void disconnectCloud() {
        if (agenda.cloudUrl().isEmpty() && !supabaseUrl.isEmpty()) {
            agenda.setCloudUrl(supabaseUrl); // its changes wait for this cloud
            saveSnapshotNow();
        }
        supabaseUrl = "";
        supabaseKey = "";
        prefs.edit().remove(KEY_URL).remove(KEY_KEY).apply();
        cloudState = CLOUD_NOT_CONFIGURED;
        cloudError = "";
        notifyOnly();
    }

    /** Checks address, key and access rules. done (may be null) runs on the main thread afterwards. */
    void testConnection(Runnable done) {
        testConnection(ids -> {
            if (done != null) done.run();
        });
    }

    private void testConnection(Done<Set<String>> done) {
        if (!isCloudConfigured()) {
            cloudState = CLOUD_NOT_CONFIGURED;
            notifyOnly();
            done.done(new HashSet<>());
            return;
        }
        String url = supabaseUrl, key = supabaseKey;
        background(() -> CloudClient.request(url, key, "GET", "elders?select=id", null, null), r -> {
            Set<String> ids = new LinkedHashSet<>();
            if (r == null) {
                setFailed("error inesperado.");
            } else if (r.error != null) {
                setFailed(r.error);
            } else if (r.status == 401 || r.status == 403) {
                setFailed("la clave no es válida (HTTP " + r.status + ").");
            } else if (r.status == 404) {
                setFailed("no existe la tabla «elders»: falta aplicar la migración.");
            } else if (r.status < 200 || r.status >= 300) {
                setFailed("HTTP " + r.status + cloudMessage(r) + ".");
            } else {
                JSONArray rows = r.rows();
                for (int i = 0; i < rows.length(); i++) {
                    String id = str(CloudClient.Response.row(rows, i), "id", "");
                    if (!id.isEmpty()) ids.add(id);
                }
                if (ids.isEmpty()) {
                    setFailed("conecta, pero no ve a ningún abuelo. Faltan las reglas de acceso (RLS) en Supabase.");
                } else {
                    setOk();
                }
            }
            done.done(ids);
        });
    }

    private void setFailed(String why) {
        boolean same = cloudState == CLOUD_FAILED && why.equals(cloudError);
        cloudState = CLOUD_FAILED;
        cloudError = why;
        if (same) notifyChrome(); else notifyOnly();
    }

    private void setOk() {
        boolean same = cloudState == CLOUD_OK;
        cloudState = CLOUD_OK;
        cloudCheckedAt = System.currentTimeMillis();
        cloudError = "";
        if (same) notifyChrome(); else notifyOnly();
    }

    /**
     * On first connection: the example rows never existed in the cloud, so they go away; whatever
     * the family added while testing is uploaded so the phone gets it. Rows that belong to example
     * grandparents the cloud does not have cannot be uploaded and are dropped.
     */
    private void uploadLocalWork(Set<String> cloudIds, Runnable then) {
        int dropped = 0;
        for (Iterator<Models.Contact> it = contacts.iterator(); it.hasNext(); ) {
            Models.Contact c = it.next();
            if (c.isSample) it.remove();
            else if (!cloudIds.contains(c.elderId)) { it.remove(); dropped++; }
        }
        for (Iterator<Models.Reminder> it = reminders.iterator(); it.hasNext(); ) {
            Models.Reminder r = it.next();
            if (r.isSample) it.remove();
            else if (!cloudIds.contains(r.elderId)) { it.remove(); dropped++; }
        }
        for (Iterator<Models.Geofence> it = geofences.iterator(); it.hasNext(); ) {
            Models.Geofence g = it.next();
            if (g.isSample) it.remove();
            else if (!cloudIds.contains(g.elderId)) { it.remove(); dropped++; }
        }
        Map<String, String> bodies = new java.util.LinkedHashMap<>();
        for (Models.Contact c : contacts) putBody(bodies, T_CONTACTS, c.id, payloadOrNull(c));
        for (Models.Reminder r : reminders) putBody(bodies, T_REMINDERS, r.id, payloadOrNull(r));
        for (Models.Geofence g : geofences) putBody(bodies, T_GEOFENCES, g.id, payloadOrNull(g));
        pendingUpserts.addAll(bodies.keySet());
        changed();
        List<String> deletes = new ArrayList<>(pendingDeletes);
        String url = supabaseUrl, key = supabaseKey;
        final int droppedCount = dropped;
        background(() -> {
            Map<String, Models.Outcome> res = new HashMap<>();
            for (Map.Entry<String, String> en : bodies.entrySet()) {
                String table = en.getKey().substring(0, en.getKey().indexOf('|'));
                res.put("U" + en.getKey(), sendBlocking(url, key, "POST", table + "?on_conflict=id",
                        en.getValue(), UPSERT_PREFER, false));
            }
            for (String d : deletes) res.put("D" + d, deleteBlocking(url, key, d));
            return res;
        }, res -> {
            int failures = 0;
            if (res != null) {
                for (Map.Entry<String, Models.Outcome> en : res.entrySet()) {
                    boolean upsert = en.getKey().charAt(0) == 'U';
                    String k = en.getKey().substring(1);
                    if (en.getValue().isFailed()) {
                        if (upsert) failures++;
                    } else if (upsert) {
                        pendingUpserts.remove(k);
                    } else {
                        pendingDeletes.remove(k);
                    }
                }
            }
            changed();
            if (failures > 0) {
                showToast("Conectado, pero " + failures + (failures == 1 ? " cosa no se pudo" : " cosas no se pudieron")
                        + " subir. Revisa las reglas de acceso de Supabase.", TOAST_WARNING);
            } else if (droppedCount > 0) {
                showToast("Conectado. Se quitaron los datos de ejemplo, también lo que añadiste a los abuelos "
                        + "de ejemplo, que no existen en la nube.", TOAST_INFO);
            } else {
                showToast("Conectado. Se quitaron los datos de ejemplo y se subió lo que añadiste.", TOAST_SUCCESS);
            }
            if (then != null) then.run();
        });
    }

    private static void putBody(Map<String, String> bodies, String table, String id, JSONObject payload) {
        if (payload != null) bodies.put(table + "|" + id, payload.toString());
    }

    // ==========================================================================================
    // Refresh

    void refresh() {
        refresh(null);
    }

    /**
     * Pulls what the phones and other family members wrote: the list of grandparents (it replaces
     * the example family), their settings and telemetry, reminders, contacts and quiet places.
     * First retries deletes and saves that did not reach the cloud. Never deletes local data on a
     * failed answer and leaves alone what is still waiting to be sent. done (may be null) runs on
     * the main thread at the end. Asked while another refresh runs, it runs once more afterwards.
     */
    void refresh(Runnable done) {
        if (!isCloudConfigured()) {
            if (cloudState != CLOUD_NOT_CONFIGURED) {
                cloudState = CLOUD_NOT_CONFIGURED;
                notifyOnly();
            }
            if (done != null) done.run();
            return;
        }
        if (refreshing) {
            // Run once more when the current one ends, so nothing asked for now is missed.
            refreshAgain = true;
            if (done != null) afterRefresh.add(done);
            return;
        }
        refreshing = true;
        notifyChrome();

        // Settings that did not reach the cloud (failed push, or saved before a restart) go first:
        // the executor runs them before fetchAll, and they stay blocked until they land.
        for (String elderId : new ArrayList<>(pendingElderFields.keySet())) {
            Models.Elder e = elder(elderId);
            if (e == null || e.isSample) continue;
            Runnable t = elderPushTasks.remove(elderId);
            if (t != null) main.removeCallbacks(t);
            pushElderFields(elderId);
        }

        String url = supabaseUrl, key = supabaseKey;
        String before = fingerprint();
        List<String> deletes = new ArrayList<>(pendingDeletes);
        Map<String, String> upserts = new java.util.LinkedHashMap<>();
        for (String k : new ArrayList<>(pendingUpserts)) {
            String table = k.substring(0, k.indexOf('|'));
            String id = k.substring(k.indexOf('|') + 1);
            JSONObject body = null;
            if (T_CONTACTS.equals(table)) { Models.Contact c = contact(id); if (c != null) body = payloadOrNull(c); }
            else if (T_REMINDERS.equals(table)) { Models.Reminder r = reminder(id); if (r != null) body = payloadOrNull(r); }
            else if (T_GEOFENCES.equals(table)) { Models.Geofence g = geofence(id); if (g != null) body = payloadOrNull(g); }
            if (body != null) upserts.put(k, body.toString());
            else pendingUpserts.remove(k);
        }
        List<AgendaStore.Req> agendaReqs = agenda.prepare();

        final Context appCtx = app;
        background(() -> fetchAll(url, key, deletes, upserts, agendaReqs,
                id -> RemotePairing.isPaired(appCtx, id)), res -> {
            refreshing = false;
            if (url.equals(supabaseUrl) && key.equals(supabaseKey)) {
                boolean wasOk = cloudState == CLOUD_OK;
                if (res != null) applyRefresh(res);
                else setFailed("error inesperado.");
                // Back after a failure (or first answer since start): photos waiting for the network go now.
                if (!wasOk && cloudState == CLOUD_OK) PhotoOutbox.get(app).cloudBack(this);
                else PhotoOutbox.get(app).kick(this);
            }
            // else: the cloud was changed or disconnected meanwhile; this answer is stale.
            if (fingerprint().equals(before)) {
                // Nothing new: only the spinner goes away, the screens stay as they are.
                scheduleSave();
                notifyChrome();
            } else {
                changed();
            }
            if (done != null) done.run();
            if (refreshAgain) {
                refreshAgain = false;
                List<Runnable> waiting = new ArrayList<>(afterRefresh);
                afterRefresh.clear();
                refresh(() -> {
                    for (Runnable r : waiting) r.run();
                });
            }
        });
    }

    /** Everything the screens draw from, to tell whether a refresh brought anything new. */
    private String fingerprint() {
        return Models.toArray(elders).toString() + Models.toArray(contacts) + Models.toArray(reminders)
                + Models.toArray(geofences) + pendingDeletes + pendingUpserts + selectedElderId + agenda.fingerprint();
    }

    private Models.Geofence geofence(String id) {
        for (Models.Geofence g : geofences) if (g.id.equals(id)) return g;
        return null;
    }

    private static final class RefreshResult {
        final Set<String> deletesDone = new HashSet<>();
        final Set<String> upsertsDone = new HashSet<>();
        String error;
        CloudClient.Response elders, telemetry, reminders, contacts, geofences, alerts;
        final List<String> ids = new ArrayList<>();
        List<AgendaStore.Sent> agendaSent;
        AgendaStore.Fetched agenda;
    }

    /** Network thread only. */
    private static RefreshResult fetchAll(String url, String key, List<String> deletes, Map<String, String> upserts,
                                          List<AgendaStore.Req> agendaReqs,
                                          java.util.function.Predicate<String> paired) {
        RefreshResult res = new RefreshResult();
        for (String d : deletes) {
            if (!deleteBlocking(url, key, d).isFailed()) res.deletesDone.add(d);
        }
        for (Map.Entry<String, String> en : upserts.entrySet()) {
            String table = en.getKey().substring(0, en.getKey().indexOf('|'));
            if (!sendBlocking(url, key, "POST", table + "?on_conflict=id", en.getValue(), UPSERT_PREFER, false).isFailed()) {
                res.upsertsDone.add(en.getKey());
            }
        }
        res.agendaSent = AgendaStore.sendBlocking(url, key, agendaReqs);
        res.elders = CloudClient.request(url, key, "GET", "elders?select=*&order=created_at.asc,id.asc", null, null);
        if (res.elders.error != null) {
            res.error = res.elders.error;
            return res;
        }
        if (res.elders.status == 401 || res.elders.status == 403) {
            res.error = "la clave no es válida (HTTP " + res.elders.status + ").";
            return res;
        }
        if (!res.elders.ok()) {
            res.error = "HTTP " + res.elders.status + " al leer los abuelos.";
            return res;
        }
        JSONArray rows = res.elders.rows();
        for (int i = 0; i < rows.length(); i++) {
            String id = str(CloudClient.Response.row(rows, i), "id", "");
            if (!id.isEmpty()) res.ids.add(id);
        }
        if (res.ids.isEmpty()) {
            res.error = "conecta, pero no ve a ningún abuelo. Faltan las reglas de acceso (RLS) en Supabase.";
            return res;
        }
        StringBuilder in = new StringBuilder("in.(");
        for (int i = 0; i < res.ids.size(); i++) {
            if (i > 0) in.append(',');
            in.append(CloudClient.enc(res.ids.get(i)));
        }
        in.append(')');
        String ids = in.toString();
        res.telemetry = CloudClient.request(url, key, "GET", "elder_telemetry?elder_id=" + ids, null, null);
        if (res.telemetry.error != null) {
            res.error = res.telemetry.error;
            return res;
        }
        res.reminders = CloudClient.request(url, key, "GET",
                "elder_reminders?elder_id=" + ids + "&active=eq.true&order=time_hm.asc", null, null);
        res.contacts = CloudClient.request(url, key, "GET",
                "elder_contacts?elder_id=" + ids + "&order=sort_order.asc", null, null);
        res.geofences = CloudClient.request(url, key, "GET", "elder_geofences?elder_id=" + ids, null, null);
        // Voice assistant alerts not yet marked seen (a missing table just means none).
        res.alerts = CloudClient.request(url, key, "GET",
                "elder_alerts?elder_id=" + ids + "&seen_at=is.null&order=created_at.desc&limit=20", null, null);
        // Her agenda: its own errors (or a cloud without migration 014) show in its tab, not here.
        res.agenda = AgendaStore.fetchBlocking(url, key, res.ids, paired, ids, java.time.LocalDate.now());
        if (!res.telemetry.ok()) res.error = "HTTP " + res.telemetry.status + " al leer el estado.";
        else if (!res.reminders.ok()) res.error = listError(res.reminders, "las medicinas");
        else if (!res.contacts.ok()) res.error = listError(res.contacts, "los contactos");
        else if (!res.geofences.ok()) res.error = listError(res.geofences, "los lugares");
        return res;
    }

    /** Reason for a list that could not be read (the lists that did load are still applied). */
    private static String listError(CloudClient.Response r, String what) {
        if (r.error != null) return r.error;
        return "HTTP " + r.status + " al leer " + what + cloudMessage(r) + ".";
    }

    private void applyRefresh(RefreshResult res) {
        pendingDeletes.removeAll(res.deletesDone);
        pendingUpserts.removeAll(res.upsertsDone);
        agenda.apply(res.agendaSent, res.agenda, new HashSet<>(res.ids));
        if (res.elders == null || !res.elders.ok() || res.ids.isEmpty()) {
            setFailed(res.error != null ? res.error : "error inesperado.");
            return;
        }

        // 1. Grandparents: the cloud list replaces the example family.
        Set<String> cloudIds = new LinkedHashSet<>(res.ids);
        JSONArray rows = res.elders.rows();
        List<Models.Elder> ordered = new ArrayList<>();
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = CloudClient.Response.row(rows, i);
            String id = str(row, "id", "");
            if (id.isEmpty()) continue;
            Models.Elder e = elder(id);
            if (e == null) {
                e = new Models.Elder();
                e.id = id;
                e.name = str(row, "name", id);
                e.locationName = "";
                e.telemetryIsSample = true;
            }
            e.isSample = false;
            mergeElderRow(e, row);
            ordered.add(e);
        }
        // Grandparents only known here (not sample, not in the cloud) are kept at the end.
        for (Models.Elder e : elders) if (!cloudIds.contains(e.id) && !e.isSample) ordered.add(e);
        elders.clear();
        elders.addAll(ordered);
        if (elder(selectedElderId) == null && !elders.isEmpty()) selectedElderId = elders.get(0).id;
        pendingElderFields.keySet().retainAll(new HashSet<>(idsOf(elders)));

        // Example rows never belong to a connected cloud.
        removeSampleRows();

        // 2. Telemetry
        if (res.telemetry != null && res.telemetry.ok()) {
            JSONArray tele = res.telemetry.rows();
            for (int i = 0; i < tele.length(); i++) mergeTelemetry(CloudClient.Response.row(tele, i));
        }

        // 3. Reminders (only active ones)
        if (res.reminders != null && res.reminders.ok()) mergeReminders(res.reminders.rows(), cloudIds);
        // 4. Contacts
        if (res.contacts != null && res.contacts.ok()) mergeContacts(res.contacts.rows(), cloudIds);
        // 5. Quiet places
        if (res.geofences != null && res.geofences.ok()) mergeGeofences(res.geofences.rows(), cloudIds);
        // 6. Voice assistant alerts
        if (res.alerts != null && res.alerts.ok()) {
            alerts.clear();
            JSONArray alertRows = res.alerts.rows();
            for (int i = 0; i < alertRows.length(); i++) {
                JSONObject row = CloudClient.Response.row(alertRows, i);
                Models.ElderAlert al = new Models.ElderAlert();
                al.id = str(row, "id", "");
                al.elderId = str(row, "elder_id", "");
                al.kind = str(row, "kind", "otro");
                al.message = str(row, "message", "");
                al.createdAt = Models.parseTimestamp(str(row, "created_at", ""));
                if (!al.id.isEmpty() && !seenAlerts.contains(al.id)) alerts.add(al);
            }
        }

        if (res.error != null) setFailed(res.error);
        else setOk();
    }

    private static List<String> idsOf(List<Models.Elder> list) {
        List<String> ids = new ArrayList<>();
        for (Models.Elder e : list) ids.add(e.id);
        return ids;
    }

    private void removeSampleRows() {
        for (Iterator<Models.Contact> it = contacts.iterator(); it.hasNext(); ) if (it.next().isSample) it.remove();
        for (Iterator<Models.Reminder> it = reminders.iterator(); it.hasNext(); ) if (it.next().isSample) it.remove();
        for (Iterator<Models.Geofence> it = geofences.iterator(); it.hasNext(); ) if (it.next().isSample) it.remove();
        Set<String> ids = new HashSet<>();
        for (Models.Elder e : elders) ids.add(e.id);
        for (Iterator<Models.Contact> it = contacts.iterator(); it.hasNext(); ) if (!ids.contains(it.next().elderId)) it.remove();
        for (Iterator<Models.Reminder> it = reminders.iterator(); it.hasNext(); ) if (!ids.contains(it.next().elderId)) it.remove();
        for (Iterator<Models.Geofence> it = geofences.iterator(); it.hasNext(); ) if (!ids.contains(it.next().elderId)) it.remove();
    }

    private void mergeElderRow(Models.Elder e, JSONObject row) {
        Set<String> blocked = blockedColumns(e.id);
        if (has(row, "name", blocked)) e.name = str(row, "name", e.name);
        if (has(row, "age", blocked)) e.age = row.optInt("age", e.age);
        if (has(row, "secret_family_word", blocked)) e.secretFamilyWord = str(row, "secret_family_word", "");
        if (has(row, "show_radio_tile", blocked)) e.showRadioTile = row.optBoolean("show_radio_tile", e.showRadioTile);
        if (has(row, "show_bank_tile", blocked)) e.showBankTile = row.optBoolean("show_bank_tile", e.showBankTile);
        if (has(row, "show_whatsapp_tile", blocked)) e.showWhatsappTile = row.optBoolean("show_whatsapp_tile", e.showWhatsappTile);
        if (has(row, "auto_speakerphone", blocked)) e.autoSpeakerphone = row.optBoolean("auto_speakerphone", e.autoSpeakerphone);
        if (has(row, "block_unknown_callers", blocked)) e.blockUnknownCallers = row.optBoolean("block_unknown_callers", e.blockUnknownCallers);
        if (!blocked.contains("doctor_window_until")) {
            e.doctorWindowUntil = row.isNull("doctor_window_until") ? 0
                    : Models.parseTimestamp(row.optString("doctor_window_until", ""));
        }
        HomeV2.mergeCloudRow(e, row, blocked);
    }

    /**
     * Text column that may be JSON null. Android's optString(k, def) returns the word "null" for a
     * null value (def is only used when the key is missing), which must never reach the screen.
     */
    static String str(JSONObject o, String k, String def) {
        return o.isNull(k) ? def : o.optString(k, def);
    }

    /** The row has a non-null value for column and nothing local is waiting for it. */
    private static boolean has(JSONObject row, String column, Set<String> blocked) {
        return row.has(column) && !row.isNull(column) && !blocked.contains(column);
    }

    private void mergeTelemetry(JSONObject row) {
        Models.Elder e = elder(str(row, "elder_id", ""));
        if (e == null) return;
        if (!row.isNull("battery_percent")) e.batteryPercent = row.optInt("battery_percent", e.batteryPercent);
        if (!row.isNull("is_charging")) e.isCharging = row.optBoolean("is_charging", e.isCharging);
        if (!row.isNull("in_quiet_mode")) e.inQuietMode = row.optBoolean("in_quiet_mode", e.inQuietMode);
        e.morningCheckinDate = str(row, "morning_checkin_date", "");
        if (!row.isNull("latitude") && !row.isNull("longitude") && row.has("latitude") && row.has("longitude")) {
            e.latitude = row.optDouble("latitude", e.latitude);
            e.longitude = row.optDouble("longitude", e.longitude);
            e.locationName = "Última posición de su móvil";
            e.hasLiveLocation = true;
        } else {
            // The phone clears its position when it has none from the last 30 minutes.
            e.hasLiveLocation = false;
        }
        e.telemetryUpdatedAt = row.isNull("updated_at") ? 0 : Models.parseTimestamp(row.optString("updated_at", ""));
        e.telemetryIsSample = false;
    }

    private boolean isPendingDelete(String table, String id) {
        return pendingDeletes.contains(table + "|" + id);
    }

    private boolean isPendingUpsert(String table, String id) {
        return pendingUpserts.contains(table + "|" + id);
    }

    private void mergeReminders(JSONArray rows, Set<String> cloudIds) {
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = CloudClient.Response.row(rows, i);
            String id = str(row, "id", "");
            String eid = str(row, "elder_id", "");
            if (id.isEmpty() || eid.isEmpty() || isPendingDelete(T_REMINDERS, id)) continue;
            seen.add(id);
            String confirmed = str(row, "confirmed_date", "");
            Models.Reminder r = reminder(id);
            if (r == null) {
                r = new Models.Reminder();
                r.id = id;
                reminders.add(r);
            } else if (isPendingUpsert(T_REMINDERS, id)) {
                r.confirmedDate = confirmed;
                continue;
            }
            r.elderId = eid;
            r.timeHm = str(row, "time_hm", "--:--");
            r.title = str(row, "title", "Medicina");
            r.isFastingAlert = row.optBoolean("is_fasting_alert", false);
            r.confirmedDate = confirmed;
            r.isSample = false;
            PhotoOutbox.get(app).adoptCloud(this, PhotoRules.KIND_REMINDERS, r.id, r.elderId, r.photoObject, str(row, "pillbox_photo_url", ""));
        }
        // Switched off or deleted by another family member (or the phone): gone here too.
        for (Iterator<Models.Reminder> it = reminders.iterator(); it.hasNext(); ) {
            Models.Reminder r = it.next();
            if (cloudIds.contains(r.elderId) && !seen.contains(r.id) && !isPendingUpsert(T_REMINDERS, r.id)) {
                removeImage("box-" + r.id);
                it.remove();
            }
        }
    }

    private void mergeContacts(JSONArray rows, Set<String> cloudIds) {
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = CloudClient.Response.row(rows, i);
            String id = str(row, "id", "");
            String eid = str(row, "elder_id", "");
            if (id.isEmpty() || eid.isEmpty() || isPendingDelete(T_CONTACTS, id)) continue;
            seen.add(id);
            if (isPendingUpsert(T_CONTACTS, id) && contact(id) != null) continue;
            Models.Contact c = contact(id);
            if (c == null) {
                // e.g. a contact the grandparent saved by voice on the phone
                c = new Models.Contact();
                c.id = id;
                contacts.add(c);
            }
            c.elderId = eid;
            c.name = str(row, "name", "Contacto");
            c.relation = str(row, "relation", "");
            c.phone = str(row, "phone", "");
            c.isSpeedDial = row.optBoolean("is_speed_dial", false);
            c.autoAnswer = row.optBoolean("auto_answer", false);
            c.sortOrder = row.optInt("sort_order", 99);
            c.approved = row.optBoolean("approved", true);
            c.approvedKnown = row.has("approved");
            c.avatarIndex = row.isNull("avatar_index") ? -1 : row.optInt("avatar_index", -1);
            c.isSample = false;
            PhotoOutbox.get(app).adoptCloud(this, PhotoRules.KIND_CONTACTS, c.id, c.elderId, c.photoObject, str(row, "photo_url", ""));
        }
        for (Iterator<Models.Contact> it = contacts.iterator(); it.hasNext(); ) {
            Models.Contact c = it.next();
            if (cloudIds.contains(c.elderId) && !seen.contains(c.id) && !isPendingUpsert(T_CONTACTS, c.id)) {
                removeImage("contact-" + c.id);
                it.remove();
            }
        }
    }

    private void mergeGeofences(JSONArray rows, Set<String> cloudIds) {
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = CloudClient.Response.row(rows, i);
            String id = str(row, "id", "");
            String eid = str(row, "elder_id", "");
            if (id.isEmpty() || eid.isEmpty() || isPendingDelete(T_GEOFENCES, id)) continue;
            if (row.isNull("latitude") || row.isNull("longitude") || !row.has("latitude") || !row.has("longitude")) continue;
            seen.add(id);
            if (isPendingUpsert(T_GEOFENCES, id) && geofence(id) != null) continue;
            Models.Geofence g = geofence(id);
            if (g == null) {
                g = new Models.Geofence();
                g.id = id;
                geofences.add(g);
            }
            g.elderId = eid;
            g.name = str(row, "name", "Lugar");
            g.kind = str(row, "kind", "church");
            g.latitude = row.optDouble("latitude", 0);
            g.longitude = row.optDouble("longitude", 0);
            g.radiusMeters = row.optDouble("radius_m", 90);
            g.isSample = false;
        }
        for (Iterator<Models.Geofence> it = geofences.iterator(); it.hasNext(); ) {
            Models.Geofence g = it.next();
            if (cloudIds.contains(g.elderId) && !seen.contains(g.id) && !isPendingUpsert(T_GEOFENCES, g.id)) it.remove();
        }
    }

    // ==========================================================================================
    // Photos kept on this device

    /** Face photo of a contact (only on this device), or null. */
    Bitmap contactPhoto(Models.Contact c) {
        return c != null && c.hasPhoto ? image("contact-" + c.id) : null;
    }

    /** Photo of the medicine box (only on this device), or null. */
    Bitmap boxPhoto(Models.Reminder r) {
        return r != null && r.hasBoxPhoto ? image("box-" + r.id) : null;
    }

    File imageFile(String key) {
        File dir = new File(app.getFilesDir(), "images");
        if (!dir.exists()) dir.mkdirs();
        return new File(dir, key.replaceAll("[^A-Za-z0-9_.-]", "_") + ".jpg");
    }

    private Bitmap image(String key) {
        Bitmap cached = imageCache.get(key);
        if (cached != null) return cached;
        File f = imageFile(key);
        if (!f.exists()) return null;
        Bitmap b = BitmapFactory.decodeFile(f.getAbsolutePath());
        if (b != null) imageCache.put(key, b);
        return b;
    }

    private void storeImage(Bitmap bmp, String key) {
        Bitmap resized = scaleToFit(bmp, 720);
        imageCache.put(key, resized);
        try (FileOutputStream out = new FileOutputStream(imageFile(key))) {
            resized.compress(Bitmap.CompressFormat.JPEG, 85, out);
        } catch (Exception ignored) {
            // the photo stays in memory for this session
        }
    }

    private void removeImage(String key) {
        imageCache.remove(key);
        File f = imageFile(key);
        if (f.exists()) f.delete();
    }

    // ---- Photo sync (PhotoOutbox) ------------------------------------------------------------

    /**
     * An editor's copy brings the photo fields it had when it opened; the store's are newer (a
     * send, an adoption or «Quitar foto» may have happened meanwhile), so they win.
     */
    private static void keepStorePhotoFields(Models.Contact edited, Models.Contact live) {
        if (live == null) return;
        edited.hasPhoto = live.hasPhoto;
        edited.photoObject = live.photoObject;
    }

    private static void keepStorePhotoFields(Models.Reminder edited, Models.Reminder live) {
        if (live == null) return;
        edited.hasBoxPhoto = live.hasBoxPhoto;
        edited.photoObject = live.photoObject;
    }

    private static String imageKey(String kind, String rowId) {
        return (PhotoRules.KIND_CONTACTS.equals(kind) ? "contact-" : "box-") + rowId;
    }

    /** The photo path this device knows for a row; null when the row is gone. */
    String photoObjectOf(String kind, String rowId) {
        if (PhotoRules.KIND_CONTACTS.equals(kind)) {
            Models.Contact c = contact(rowId);
            return c == null ? null : c.photoObject;
        }
        Models.Reminder r = reminder(rowId);
        return r == null ? null : r.photoObject;
    }

    /** The cloud now holds path for this row (linked by this device). */
    void setPhotoObject(String kind, String rowId, String path) {
        String v = path == null ? "" : path;
        if (PhotoRules.KIND_CONTACTS.equals(kind)) {
            Models.Contact c = contact(rowId);
            if (c == null || v.equals(c.photoObject)) return;
            c.photoObject = v;
        } else {
            Models.Reminder r = reminder(rowId);
            if (r == null || v.equals(r.photoObject)) return;
            r.photoObject = v;
        }
        changed();
    }

    /** Another device's photo for this row, downloaded to jpeg: it becomes the local copy. */
    void applyCloudPhoto(String kind, String rowId, String path, File jpeg) {
        String key = imageKey(kind, rowId);
        File target = imageFile(key);
        if (!jpeg.renameTo(target)) {
            jpeg.delete();
            return;
        }
        imageCache.remove(key);
        if (PhotoRules.KIND_CONTACTS.equals(kind)) {
            Models.Contact c = contact(rowId);
            if (c == null) return;
            c.hasPhoto = true;
            c.photoObject = path;
        } else {
            Models.Reminder r = reminder(rowId);
            if (r == null) return;
            r.hasBoxPhoto = true;
            r.photoObject = path;
        }
        changed();
    }

    /** Another device removed this row's photo: the local copy goes too. */
    void clearCloudPhoto(String kind, String rowId) {
        removeImage(imageKey(kind, rowId));
        if (PhotoRules.KIND_CONTACTS.equals(kind)) {
            Models.Contact c = contact(rowId);
            if (c == null) return;
            c.hasPhoto = false;
            c.photoObject = "";
        } else {
            Models.Reminder r = reminder(rowId);
            if (r == null) return;
            r.hasBoxPhoto = false;
            r.photoObject = "";
        }
        changed();
    }

    /** «Quitar foto»: removed here now, and from the cloud and her phone through the outbox. */
    void removePhoto(String kind, String rowId) {
        String elderId;
        String oldPath;
        if (PhotoRules.KIND_CONTACTS.equals(kind)) {
            Models.Contact c = contact(rowId);
            if (c == null) return;
            elderId = c.elderId;
            oldPath = c.photoObject;
            c.hasPhoto = false;
            c.photoObject = "";
        } else {
            Models.Reminder r = reminder(rowId);
            if (r == null) return;
            elderId = r.elderId;
            oldPath = r.photoObject;
            r.hasBoxPhoto = false;
            r.photoObject = "";
        }
        removeImage(imageKey(kind, rowId));
        changed();
        PhotoOutbox.get(app).clearPhoto(this, kind, rowId, elderId, oldPath);
    }

    /** Photo sync state changed (a job, the album list, a thumbnail): the screens redraw. */
    void photosChanged() {
        changed();
    }

    static Bitmap scaleToFit(Bitmap b, int maxSide) {
        int longest = Math.max(b.getWidth(), b.getHeight());
        if (longest <= maxSide) return b;
        float s = maxSide / (float) longest;
        return Bitmap.createScaledBitmap(b, Math.max(1, Math.round(b.getWidth() * s)),
                Math.max(1, Math.round(b.getHeight() * s)), true);
    }

    // ==========================================================================================
    // Persistence

    private void loadSample() {
        elders.clear();
        elders.addAll(Models.Seed.elders());
        contacts.clear();
        contacts.addAll(Models.Seed.contacts());
        reminders.clear();
        reminders.addAll(Models.Seed.reminders());
        geofences.clear();
        geofences.addAll(Models.Seed.geofences());
        selectedElderId = Models.Seed.SELECTED;
        pendingDeletes.clear();
        pendingUpserts.clear();
        agenda.clear();
    }

    private boolean loadSnapshot() {
        String raw = prefs.getString(KEY_SNAPSHOT, null);
        if (raw == null) return false;
        try {
            JSONObject o = new JSONObject(raw);
            if (o.optInt("version", 0) != SNAPSHOT_VERSION) return false;
            JSONArray el = o.optJSONArray("elders");
            if (el == null || el.length() == 0) return false;
            elders.clear();
            for (int i = 0; i < el.length(); i++) {
                JSONObject e = el.optJSONObject(i);
                if (e != null && !e.optString("id", "").isEmpty()) elders.add(Models.Elder.fromJson(e));
            }
            if (elders.isEmpty()) return false;
            contacts.clear();
            JSONArray a = o.optJSONArray("contacts");
            for (int i = 0; a != null && i < a.length(); i++) {
                JSONObject x = a.optJSONObject(i);
                if (x != null) contacts.add(Models.Contact.fromJson(x));
            }
            reminders.clear();
            a = o.optJSONArray("reminders");
            for (int i = 0; a != null && i < a.length(); i++) {
                JSONObject x = a.optJSONObject(i);
                if (x != null) reminders.add(Models.Reminder.fromJson(x));
            }
            geofences.clear();
            a = o.optJSONArray("geofences");
            for (int i = 0; a != null && i < a.length(); i++) {
                JSONObject x = a.optJSONObject(i);
                if (x != null) geofences.add(Models.Geofence.fromJson(x));
            }
            pendingDeletes.clear();
            a = o.optJSONArray("pending_deletes");
            for (int i = 0; a != null && i < a.length(); i++) {
                String s = a.optString(i, "");
                if (s.contains("|")) pendingDeletes.add(s);
            }
            pendingUpserts.clear();
            a = o.optJSONArray("pending_upserts");
            for (int i = 0; a != null && i < a.length(); i++) {
                String s = a.optString(i, "");
                if (s.contains("|")) pendingUpserts.add(s);
            }
            pendingElderFields.clear();
            JSONObject pf = o.optJSONObject("pending_elder_fields");
            if (pf != null) {
                Iterator<String> it = pf.keys();
                while (it.hasNext()) {
                    String id = it.next();
                    JSONObject f = pf.optJSONObject(id);
                    if (f != null && f.length() > 0 && elder(id) != null) pendingElderFields.put(id, f);
                }
            }
            selectedElderId = o.optString("selected_elder_id", elders.get(0).id);
            if (elder(selectedElderId) == null) selectedElderId = elders.get(0).id;
            agenda.load(o.optJSONObject("agenda"));
            return true;
        } catch (JSONException e) {
            return false;
        }
    }

    private void saveSnapshotNow() {
        try {
            JSONObject o = new JSONObject();
            o.put("version", SNAPSHOT_VERSION);
            o.put("selected_elder_id", selectedElderId);
            o.put("elders", Models.toArray(elders));
            o.put("contacts", Models.toArray(contacts));
            o.put("reminders", Models.toArray(reminders));
            o.put("geofences", Models.toArray(geofences));
            o.put("pending_deletes", new JSONArray(pendingDeletes));
            o.put("pending_upserts", new JSONArray(pendingUpserts));
            o.put("pending_elder_fields", unsentElderFields());
            o.put("agenda", agenda.toJson());
            prefs.edit().putString(KEY_SNAPSHOT, o.toString()).apply();
        } catch (JSONException ignored) {
            // keep the previous snapshot
        }
    }

    /** Waiting + being sent right now, per grandparent (waiting wins: it is newer). */
    private JSONObject unsentElderFields() throws JSONException {
        JSONObject all = new JSONObject();
        for (Map<String, JSONObject> m : java.util.Arrays.asList(inFlightElderFields, pendingElderFields)) {
            for (Map.Entry<String, JSONObject> en : m.entrySet()) {
                JSONObject f = all.optJSONObject(en.getKey());
                if (f == null) {
                    f = new JSONObject();
                    all.put(en.getKey(), f);
                }
                Iterator<String> it = en.getValue().keys();
                while (it.hasNext()) {
                    String k = it.next();
                    f.put(k, en.getValue().opt(k));
                }
            }
        }
        return all;
    }

    /** Puts the example family back (keeps the cloud connection; the next refresh loads the cloud). */
    void resetToSample() {
        for (Runnable r : elderPushTasks.values()) main.removeCallbacks(r);
        elderPushTasks.clear();
        pendingElderFields.clear();
        inFlightElderFields.clear();
        File dir = new File(app.getFilesDir(), "images");
        File[] files = dir.listFiles();
        if (files != null) for (File f : files) f.delete();
        imageCache.clear();
        loadSample();
        lastElderSync = null;
        changed();
        showToast("Datos de ejemplo restaurados", TOAST_INFO);
    }

    /** "dentro de / hace" text for an epoch ms, in Spanish ("ahora mismo", "hace 5 minutos"...). */
    static String relative(long ms) {
        long diff = System.currentTimeMillis() - ms;
        if (diff < 45_000) return "ahora mismo";
        long min = diff / 60_000;
        if (min < 1) return "hace menos de un minuto";
        if (min < 60) return min == 1 ? "hace 1 minuto" : String.format(Locale.ROOT, "hace %d minutos", min);
        long h = min / 60;
        if (h < 24) return h == 1 ? "hace 1 hora" : String.format(Locale.ROOT, "hace %d horas", h);
        long d = h / 24;
        return d == 1 ? "hace 1 día" : String.format(Locale.ROOT, "hace %d días", d);
    }
}
