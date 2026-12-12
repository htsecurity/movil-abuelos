package org.abueloos.familia;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Plain data of the family app. Same fields as the iPhone app (ios/Sources/Models.swift).
 * Every object is mutated on the main thread only (FamilyStore owns them).
 */
final class Models {
    private Models() {}

    static String newId() {
        return UUID.randomUUID().toString().toLowerCase(Locale.ROOT);
    }

    /** Today as "yyyy-MM-dd" in the local time zone (the phone writes morning_checkin_date like this). */
    static String todayString() {
        return new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date());
    }

    /** "HH:mm" of the given epoch ms, local time. */
    static String hourMinute(long ms) {
        return new SimpleDateFormat("HH:mm", Locale.US).format(new Date(ms));
    }

    /** PostgREST timestamptz ("2026-12-07T18:41:19.52+00:00") to epoch ms; 0 when empty or invalid. */
    static long parseTimestamp(String ts) {
        if (ts == null || ts.isEmpty() || "null".equals(ts)) return 0L;
        try {
            return OffsetDateTime.parse(ts).toInstant().toEpochMilli();
        } catch (RuntimeException e) {
            try {
                return OffsetDateTime.parse(ts.replace(' ', 'T')).toInstant().toEpochMilli();
            } catch (RuntimeException e2) {
                return 0L;
            }
        }
    }

    /** Epoch ms to ISO-8601 UTC ("2026-12-07T18:41:19Z"). */
    static String isoUtc(long ms) {
        return java.time.Instant.ofEpochMilli(ms).truncatedTo(java.time.temporal.ChronoUnit.SECONDS).toString();
    }

    // ------------------------------------------------------------------------------------------
    // Grandparent

    static final class Elder {
        String id = "";
        String name = "";
        int age;
        /** Their phone number, only on this device (no column in the cloud). */
        String phone = "";
        /** Free text such as "Móvil de ejemplo", only on this device. */
        String deviceName = "";
        String secretFamilyWord = "";
        boolean showRadioTile = true;
        boolean showBankTile = false;
        boolean showWhatsappTile = true;
        boolean autoSpeakerphone = true;
        boolean blockUnknownCallers = true;
        /** Epoch ms until which unknown callers are let through; 0 = closed. */
        long doctorWindowUntil;

        // Live telemetry written by the phone (elder_telemetry)
        int batteryPercent = 100;
        boolean isCharging;
        boolean inQuietMode;
        String morningCheckinDate = "";
        String locationName = "";
        double latitude;
        double longitude;
        /** Epoch ms of the phone's last report; 0 = never. */
        long telemetryUpdatedAt;
        /** True once the phone has sent a real position (false = it has none from the last 30 min). */
        boolean hasLiveLocation;
        /** True until real telemetry from the phone has been received. */
        boolean telemetryIsSample = true;
        /** Part of the built-in example family; dropped when the cloud lists the real grandparents. */
        boolean isSample;

        /**
         * Cloud columns of the elders table that this class does not model as fields, kept here
         * so a save never drops them.
         * Values are JSON scalars (String / Boolean / Number). Persisted in the snapshot.
         */
        JSONObject extras = new JSONObject();

        boolean morningCheckinDone() {
            return todayString().equals(morningCheckinDate);
        }

        boolean doctorWindowOpen() {
            return doctorWindowUntil > System.currentTimeMillis();
        }

        int tint() {
            return Ui.tintFor(id);
        }

        /** An extra column as text ("" when missing). */
        String extra(String column) {
            Object v = extras.opt(column);
            return (v == null || v == JSONObject.NULL) ? "" : String.valueOf(v);
        }

        JSONObject toJson() throws JSONException {
            JSONObject o = new JSONObject();
            o.put("id", id);
            o.put("name", name);
            o.put("age", age);
            o.put("phone", phone);
            o.put("device_name", deviceName);
            o.put("secret_family_word", secretFamilyWord);
            o.put("show_radio_tile", showRadioTile);
            o.put("show_bank_tile", showBankTile);
            o.put("show_whatsapp_tile", showWhatsappTile);
            o.put("auto_speakerphone", autoSpeakerphone);
            o.put("block_unknown_callers", blockUnknownCallers);
            o.put("doctor_window_until", doctorWindowUntil);
            o.put("battery_percent", batteryPercent);
            o.put("is_charging", isCharging);
            o.put("in_quiet_mode", inQuietMode);
            o.put("morning_checkin_date", morningCheckinDate);
            o.put("location_name", locationName);
            o.put("latitude", latitude);
            o.put("longitude", longitude);
            o.put("telemetry_updated_at", telemetryUpdatedAt);
            o.put("has_live_location", hasLiveLocation);
            o.put("telemetry_is_sample", telemetryIsSample);
            o.put("is_sample", isSample);
            o.put("extras", extras);
            return o;
        }

        static Elder fromJson(JSONObject o) {
            Elder e = new Elder();
            e.id = o.optString("id", "");
            e.name = o.optString("name", "");
            e.age = o.optInt("age", 0);
            e.phone = o.optString("phone", "");
            e.deviceName = o.optString("device_name", "");
            e.secretFamilyWord = o.optString("secret_family_word", "");
            e.showRadioTile = o.optBoolean("show_radio_tile", true);
            e.showBankTile = o.optBoolean("show_bank_tile", false);
            e.showWhatsappTile = o.optBoolean("show_whatsapp_tile", true);
            e.autoSpeakerphone = o.optBoolean("auto_speakerphone", true);
            e.blockUnknownCallers = o.optBoolean("block_unknown_callers", true);
            e.doctorWindowUntil = o.optLong("doctor_window_until", 0);
            e.batteryPercent = o.optInt("battery_percent", 100);
            e.isCharging = o.optBoolean("is_charging", false);
            e.inQuietMode = o.optBoolean("in_quiet_mode", false);
            e.morningCheckinDate = o.optString("morning_checkin_date", "");
            e.locationName = o.optString("location_name", "");
            e.latitude = o.optDouble("latitude", 0);
            e.longitude = o.optDouble("longitude", 0);
            e.telemetryUpdatedAt = o.optLong("telemetry_updated_at", 0);
            e.hasLiveLocation = o.optBoolean("has_live_location", false);
            e.telemetryIsSample = o.optBoolean("telemetry_is_sample", true);
            e.isSample = o.optBoolean("is_sample", false);
            JSONObject x = o.optJSONObject("extras");
            e.extras = x != null ? x : new JSONObject();
            return e;
        }
    }

    // ------------------------------------------------------------------------------------------
    // Contact (elder_contacts)

    /** Something worrying the grandparent told the voice assistant (public.elder_alerts, unseen only). */
    static final class ElderAlert {
        String id = "";
        String elderId = "";
        /** caida, salud, perdido, estafa or otro */
        String kind = "otro";
        String message = "";
        long createdAt;

        String title() {
            switch (kind) {
                case "caida": return "Dice que se ha caído";
                case "salud": return "Dice que no se encuentra bien";
                case "perdido": return "Dice que está perdido";
                case "estafa": return "Posible intento de estafa";
                default: return "Aviso del asistente";
            }
        }
    }

    static final class Contact {
        String id = newId();
        String elderId = "";
        String name = "";
        String relation = "";
        String phone = "";
        boolean isSpeedDial = true;
        boolean autoAnswer;
        int sortOrder;
        /** A face photo stored on this device (FamilyStore.contactPhoto). */
        boolean hasPhoto;
        /** The last cloud object path of the face this device knows ("" = none). Never in payload(). */
        String photoObject = "";
        /** Example row that only exists on this device; dropped when the cloud connects. */
        boolean isSample;
        /** False for a number the grandparent dictated by voice, until the family approves it.
         *  Her phone ignores it until then (no face, no call, not trusted by the call filter). */
        boolean approved = true;
        /** The cloud row had the approved column. Clouds without it (no voice assistant) would
         *  reject the whole save if we sent it, so it only goes back when it came in. */
        boolean approvedKnown;
        /** Colour of her initials circle, 0-4 (avatar_1 … avatar_5 on her phone); -1 = none stored.
         *  Sent only when it came from the cloud or was picked here (clouds before 012 lack it). */
        int avatarIndex = -1;

        Contact copy() {
            Contact c = new Contact();
            c.id = id; c.elderId = elderId; c.name = name; c.relation = relation; c.phone = phone;
            c.isSpeedDial = isSpeedDial; c.autoAnswer = autoAnswer; c.sortOrder = sortOrder;
            c.hasPhoto = hasPhoto; c.isSample = isSample; c.approved = approved;
            c.approvedKnown = approvedKnown;
            c.photoObject = photoObject;
            c.avatarIndex = avatarIndex;
            return c;
        }

        /** Body sent to the cloud (POST elder_contacts?on_conflict=id). */
        JSONObject payload() throws JSONException {
            JSONObject o = new JSONObject();
            o.put("id", id);
            o.put("elder_id", elderId);
            o.put("name", name);
            o.put("relation", relation);
            o.put("phone", phone);
            o.put("is_speed_dial", isSpeedDial);
            o.put("auto_answer", autoAnswer);
            o.put("sort_order", sortOrder);
            if (approvedKnown || !approved) o.put("approved", approved);
            if (avatarIndex >= 0 && avatarIndex <= 4) o.put("avatar_index", avatarIndex);
            return o;
        }

        JSONObject toJson() throws JSONException {
            JSONObject o = payload();
            o.put("has_photo", hasPhoto);
            o.put("photo_object", photoObject);
            o.put("is_sample", isSample);
            return o;
        }

        static Contact fromJson(JSONObject o) {
            Contact c = new Contact();
            c.id = o.optString("id", c.id);
            c.elderId = o.optString("elder_id", "");
            c.name = o.optString("name", "Contacto");
            c.relation = o.optString("relation", "");
            c.phone = o.optString("phone", "");
            c.isSpeedDial = o.optBoolean("is_speed_dial", false);
            c.autoAnswer = o.optBoolean("auto_answer", false);
            c.sortOrder = o.optInt("sort_order", 99);
            c.hasPhoto = o.optBoolean("has_photo", false);
            c.photoObject = o.isNull("photo_object") ? "" : o.optString("photo_object", "");
            c.isSample = o.optBoolean("is_sample", false);
            c.approved = o.optBoolean("approved", true);
            c.approvedKnown = o.has("approved");
            c.avatarIndex = o.isNull("avatar_index") ? -1 : o.optInt("avatar_index", -1);
            return c;
        }
    }

    // ------------------------------------------------------------------------------------------
    // Medicine reminder (elder_reminders)

    static final int STATUS_TAKEN = 0;
    static final int STATUS_LATE = 1;
    static final int STATUS_UPCOMING = 2;

    static final class Reminder {
        String id = newId();
        String elderId = "";
        /** "HH:mm", 24 h. */
        String timeHm = "09:00";
        String title = "";
        boolean isFastingAlert;
        /** A photo of the box stored on this device (FamilyStore.boxPhoto). */
        boolean hasBoxPhoto;
        /** The last cloud object path of the box photo this device knows ("" = none). Never in payload(). */
        String photoObject = "";
        /** "yyyy-MM-dd" of the last time the grandparent tapped SÍ on the phone. */
        String confirmedDate = "";
        boolean isSample;

        /** STATUS_TAKEN (confirmed today), STATUS_LATE (time passed, not confirmed) or STATUS_UPCOMING. */
        int status() {
            if (todayString().equals(confirmedDate)) return STATUS_TAKEN;
            String now = hourMinute(System.currentTimeMillis());
            return timeHm.compareTo(now) < 0 ? STATUS_LATE : STATUS_UPCOMING;
        }

        Reminder copy() {
            Reminder r = new Reminder();
            r.id = id; r.elderId = elderId; r.timeHm = timeHm; r.title = title;
            r.isFastingAlert = isFastingAlert; r.hasBoxPhoto = hasBoxPhoto;
            r.confirmedDate = confirmedDate; r.isSample = isSample;
            r.photoObject = photoObject;
            return r;
        }

        /**
         * A new row for the same medicine at another time (several times a day, «Copiar a otra
         * hora»): new id, not confirmed yet, no box photo of its own until one is set for it.
         */
        Reminder newRowAt(String otherTimeHm) {
            Reminder r = new Reminder();
            r.elderId = elderId; r.timeHm = otherTimeHm; r.title = title;
            r.isFastingAlert = isFastingAlert;
            return r;
        }

        /** Body sent to the cloud (POST elder_reminders?on_conflict=id). */
        JSONObject payload() throws JSONException {
            JSONObject o = new JSONObject();
            o.put("id", id);
            o.put("elder_id", elderId);
            o.put("time_hm", timeHm);
            o.put("title", title);
            o.put("is_fasting_alert", isFastingAlert);
            o.put("active", true);
            return o;
        }

        JSONObject toJson() throws JSONException {
            JSONObject o = payload();
            o.remove("active");
            o.put("has_box_photo", hasBoxPhoto);
            o.put("photo_object", photoObject);
            o.put("confirmed_date", confirmedDate);
            o.put("is_sample", isSample);
            return o;
        }

        static Reminder fromJson(JSONObject o) {
            Reminder r = new Reminder();
            r.id = o.optString("id", r.id);
            r.elderId = o.optString("elder_id", "");
            r.timeHm = o.optString("time_hm", "--:--");
            r.title = o.optString("title", "Medicina");
            r.isFastingAlert = o.optBoolean("is_fasting_alert", false);
            r.hasBoxPhoto = o.optBoolean("has_box_photo", false);
            r.photoObject = o.isNull("photo_object") ? "" : o.optString("photo_object", "");
            r.confirmedDate = o.isNull("confirmed_date") ? "" : o.optString("confirmed_date", "");
            r.isSample = o.optBoolean("is_sample", false);
            return r;
        }
    }

    // ------------------------------------------------------------------------------------------
    // Quiet place (elder_geofences)

    static final class Geofence {
        String id = newId();
        String elderId = "";
        String name = "";
        /** "church" | "clinic" */
        String kind = "church";
        double latitude;
        double longitude;
        double radiusMeters = 90;
        boolean isSample;

        boolean isClinic() {
            return "clinic".equals(kind);
        }

        String kindLabel() {
            return isClinic() ? "Médico" : "Iglesia";
        }

        /** R.drawable icon for the kind. */
        int iconRes() {
            return isClinic() ? R.drawable.ic_clinic : R.drawable.ic_church;
        }

        /** Body sent to the cloud (POST elder_geofences?on_conflict=id). */
        JSONObject payload() throws JSONException {
            JSONObject o = new JSONObject();
            o.put("id", id);
            o.put("elder_id", elderId);
            o.put("name", name);
            o.put("kind", kind);
            o.put("latitude", latitude);
            o.put("longitude", longitude);
            o.put("radius_m", radiusMeters);
            return o;
        }

        JSONObject toJson() throws JSONException {
            JSONObject o = payload();
            o.put("is_sample", isSample);
            return o;
        }

        static Geofence fromJson(JSONObject o) {
            Geofence g = new Geofence();
            g.id = o.optString("id", g.id);
            g.elderId = o.optString("elder_id", "");
            g.name = o.optString("name", "Lugar");
            g.kind = o.optString("kind", "church");
            g.latitude = o.optDouble("latitude", 0);
            g.longitude = o.optDouble("longitude", 0);
            g.radiusMeters = o.optDouble("radius_m", 90);
            g.isSample = o.optBoolean("is_sample", false);
            return g;
        }
    }

    // ------------------------------------------------------------------------------------------
    // Outcome of a change sent (or not) to the cloud

    static final class Outcome {
        static final int LOCAL = 0;   // no cloud configured: stays on this device
        static final int SENT = 1;    // the cloud accepted it
        static final int FAILED = 2;  // the cloud refused it or did not answer
        /** The cloud judged this row and said no (agenda events): sending it again would fail the same way. */
        static final int REFUSED = 3;

        final int kind;
        /** Spanish reason for FAILED, ending with a period. "" otherwise. */
        final String why;

        Outcome(int kind, String why) {
            this.kind = kind;
            this.why = why == null ? "" : why;
        }

        static final Outcome LOCAL_ONLY = new Outcome(LOCAL, "");
        static final Outcome OK = new Outcome(SENT, "");

        static Outcome failed(String why) {
            return new Outcome(FAILED, why);
        }

        static Outcome refused(String why) {
            return new Outcome(REFUSED, why);
        }

        /** FAILED or REFUSED. */
        boolean isFailed() {
            return kind == FAILED || kind == REFUSED;
        }

        boolean isRefused() {
            return kind == REFUSED;
        }
    }

    // ------------------------------------------------------------------------------------------
    // Home screen preview of the grandparent's phone (mirrors abueloos Tile.homeTiles)

    /** Colour of the PREGUNTAR tile (same amber as on the phone). */
    static final int ASK_GOLD = 0xFFB45309;

    static final class HomeTile {
        final String key;
        final String label;
        /** R.drawable art (art_tile_*), or 0 to draw an icon instead (WhatsApp). */
        final int artRes;
        /** R.drawable fallback icon (ic_*) used when artRes is 0. */
        final int iconRes;
        final int color;

        HomeTile(String key, String label, int artRes, int iconRes, int color) {
            this.key = key;
            this.label = label;
            this.artRes = artRes;
            this.iconRes = iconRes;
            this.color = color;
        }
    }

    /**
     * Page 1 of her home as the new phone draws it (spec §6.1): the family's order (HomeV2.order),
     * 6 cells, the last one «MÁS COSAS» when there are more buttons.
     */
    static List<HomeTile> homeTiles(Elder e) {
        List<HomeTile> list = new ArrayList<>();
        for (String key : HomeOrder.firstPage(HomeV2.order(e))) list.add(homeTile(e.id, key));
        return list;
    }

    /** What one button looks like in the previews and in the order list. */
    static HomeTile homeTile(String elderId, String key) {
        switch (key) {
            case HomeOrder.PHONE: return new HomeTile(key, "LLAMAR", R.drawable.art_tile_phone, R.drawable.ic_call, Ui.CALL_GREEN);
            case HomeOrder.ASK: return new HomeTile(key, "PREGUNTAR", R.drawable.art_tile_ask, R.drawable.ic_speaker, ASK_GOLD);
            case HomeOrder.PHOTOS: return new HomeTile(key, "FOTOS", R.drawable.art_tile_photos, R.drawable.ic_smartphone, Ui.PHOTOS_BLUE);
            case HomeOrder.CAMERA: return new HomeTile(key, "CÁMARA", R.drawable.art_tile_camera, R.drawable.ic_smartphone, Ui.CAMERA_SLATE);
            case HomeOrder.LUPA: return new HomeTile(key, "LUPA", R.drawable.art_tile_lupa, R.drawable.ic_search, Ui.CAMERA_SLATE);
            case HomeOrder.RADIO: return new HomeTile(key, "RADIO", R.drawable.art_tile_radio, R.drawable.ic_speaker, Ui.RADIO_WARM);
            case HomeOrder.BANK: return new HomeTile(key, "MI BANCO", R.drawable.art_tile_bank, R.drawable.ic_church, Ui.BANK_NAVY);
            // The phone shows WhatsApp's own installed icon; here a bubble in WhatsApp green.
            case HomeOrder.WHATSAPP: return new HomeTile(key, "WHATSAPP", 0, R.drawable.ic_message, Ui.WHATSAPP_GREEN);
            case HomeOrder.SOS: return new HomeTile(key, "URGENCIA", R.drawable.art_tile_sos, R.drawable.ic_call, Ui.DANGER);
            case HomeOrder.MORE: return new HomeTile(key, "MÁS COSAS", 0, R.drawable.ic_add, Ui.PHOTOS_BLUE);
            default:
                String label = HomeV2.buttonLabel(elderId, key);
                return new HomeTile(key, label.isEmpty() ? "BOTÓN" : label, 0, R.drawable.ic_smartphone, Ui.PHOTOS_BLUE);
        }
    }

    // ------------------------------------------------------------------------------------------
    // Sample family (shown until the cloud sends real data). Same as the public AbueloOS demo.

    static final class Seed {
        private Seed() {}

        static List<Elder> elders() {
            List<Elder> list = new ArrayList<>();
            list.add(elder("carmen", "Carmen", 78, "", 88, false, false, "En casa", 40.4153, -3.7074));
            list.add(elder("paco", "Paco", 81, "", 94, true, false, "En casa", 40.4166, -3.7029));
            list.add(elder("manolo", "Manolo", 83, "Móvil de ejemplo", 100, true, false, "En casa", 40.4161, -3.7046));
            list.add(elder("pilar", "Pilar", 80, "", 79, false, true, "En la parroquia (modo misa)", 40.4180, -3.7061));
            return list;
        }

        static final String SELECTED = "manolo";

        private static Elder elder(String id, String name, int age, String device, int battery,
                                   boolean charging, boolean quiet, String place, double lat, double lon) {
            Elder e = new Elder();
            e.id = id;
            e.name = name;
            e.age = age;
            e.deviceName = device;
            e.showRadioTile = true;
            e.showBankTile = false;
            e.showWhatsappTile = true;
            e.autoSpeakerphone = true;
            e.blockUnknownCallers = true;
            e.batteryPercent = battery;
            e.isCharging = charging;
            e.inQuietMode = quiet;
            e.morningCheckinDate = todayString();
            e.locationName = place;
            e.latitude = lat;
            e.longitude = lon;
            e.telemetryIsSample = true;
            e.isSample = true;
            HomeV2.seed(e);
            return e;
        }

        static List<Contact> contacts() {
            List<Contact> list = new ArrayList<>();
            list.add(contact("manolo", "Hijos", "Hijos", "+34 600 000 001", true, 0));
            list.add(contact("manolo", "Nietos", "Nietos", "+34 600 000 002", false, 1));
            list.add(contact("manolo", "Casa", "Fijo de casa", "+34 600 000 003", false, 2));
            return list;
        }

        private static Contact contact(String elderId, String name, String relation, String phone,
                                       boolean autoAnswer, int order) {
            Contact c = new Contact();
            c.elderId = elderId;
            c.name = name;
            c.relation = relation;
            c.phone = phone;
            c.isSpeedDial = true;
            c.autoAnswer = autoAnswer;
            c.sortOrder = order;
            c.isSample = true;
            return c;
        }

        static List<Reminder> reminders() {
            List<Reminder> list = new ArrayList<>();
            list.add(reminder("manolo", "08:00", "Pastilla del colesterol", false));
            list.add(reminder("manolo", "20:00", "Pastilla de la tensión", false));
            list.add(reminder("carmen", "09:30", "Revisión en el centro de salud", true));
            return list;
        }

        private static Reminder reminder(String elderId, String time, String title, boolean fasting) {
            Reminder r = new Reminder();
            r.elderId = elderId;
            r.timeHm = time;
            r.title = title;
            r.isFastingAlert = fasting;
            r.isSample = true;
            return r;
        }

        static List<Geofence> geofences() {
            List<Geofence> list = new ArrayList<>();
            list.add(geofence("manolo", "Parroquia del barrio", "church", 40.4180, -3.7061, 90));
            list.add(geofence("manolo", "Centro de salud", "clinic", 40.4137, -3.7008, 110));
            return list;
        }

        private static Geofence geofence(String elderId, String name, String kind,
                                         double lat, double lon, double radius) {
            Geofence g = new Geofence();
            g.elderId = elderId;
            g.name = name;
            g.kind = kind;
            g.latitude = lat;
            g.longitude = lon;
            g.radiusMeters = radius;
            g.isSample = true;
            return g;
        }
    }

    // ------------------------------------------------------------------------------------------
    // JSON helpers

    static JSONArray toArray(List<?> items) {
        JSONArray a = new JSONArray();
        try {
            for (Object it : items) {
                if (it instanceof Elder) a.put(((Elder) it).toJson());
                else if (it instanceof Contact) a.put(((Contact) it).toJson());
                else if (it instanceof Reminder) a.put(((Reminder) it).toJson());
                else if (it instanceof Geofence) a.put(((Geofence) it).toJson());
                else a.put(it);
            }
        } catch (JSONException ignored) {
            // put() of plain values never throws in practice.
        }
        return a;
    }
}
