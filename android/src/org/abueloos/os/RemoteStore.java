package org.abueloos.os;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Remote-control state of the phone (own prefs file, device-protected storage so it also works
 * before the first unlock): pairing code, executed order ids, approved and hidden packages,
 * custom home buttons, inventory fingerprints, the family's volume levels and the last orders.
 */
final class RemoteStore {
    /** Stored name; changing it unpairs phones already in use. */
    private static final String PREFS = "remote_v1";
    /** Storage bound only: 48 h of orders is far below this. */
    static final int MAX_EXECUTED_IDS = 2000;
    private static final long EXECUTED_MARGIN_MS = 60L * 60 * 1000;
    static final int MAX_BUTTONS = 4;
    static final int MAX_RECENT_ORDERS = 3;
    private static final Object LOCK = new Object();

    /** A home button added by the family: an app (item id = package) or a web link (web:uuid). */
    static final class CustomButton {
        final String itemId;
        final String kind;
        final String label;
        final String emoji;
        final String packageName;
        final String url;

        CustomButton(String itemId, String kind, String label, String emoji, String packageName, String url) {
            this.itemId = itemId;
            this.kind = kind;
            this.label = label == null ? "" : label;
            this.emoji = emoji == null ? "" : emoji;
            this.packageName = packageName == null ? "" : packageName;
            this.url = url == null ? "" : url;
        }

        boolean isWeb() {
            return "web".equals(kind);
        }

        JSONObject toJson() throws JSONException {
            return new JSONObject().put("item_id", itemId).put("kind", kind).put("label", label)
                    .put("emoji", emoji).put("package", packageName).put("url", url);
        }

        static CustomButton fromJson(JSONObject o) {
            return new CustomButton(o.optString("item_id"), o.optString("kind", "app"), o.optString("label"),
                    o.optString("emoji"), o.optString("package"), o.optString("url"));
        }
    }

    /** One line of the Panel Técnico order history. */
    static final class RecentOrder {
        final String kind;
        final String target;
        final String status;
        final String result;
        final long atMs;

        RecentOrder(String kind, String target, String status, String result, long atMs) {
            this.kind = kind;
            this.target = target;
            this.status = status;
            this.result = result;
            this.atMs = atMs;
        }
    }

    private RemoteStore() {}

    static SharedPreferences prefs(Context c) {
        Context storage = c.isDeviceProtectedStorage() ? c : c.createDeviceProtectedStorageContext();
        return storage.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    // ---- Pairing code ----

    /** The normalized 16-character code, or "" when the phone is not linked yet. */
    static String pairingCode(Context c) {
        return prefs(c).getString("pairing_code", "");
    }

    /** Saves a code; returns false (and keeps the old one) when it is not a valid code. */
    static boolean setPairingCode(Context c, String code) {
        String norm = RemoteSigning.normalizeCode(code);
        if (norm == null) return false;
        prefs(c).edit().putString("pairing_code", norm).commit();
        EventScheduler.rescheduleAll(c); // her agenda is signed with the code: drop what no longer verifies
        return true;
    }

    /** Replaces the code with a fresh random one; orders signed with the old code stop working. */
    static String regeneratePairingCode(Context c) {
        String code = RemoteSigning.newCode();
        prefs(c).edit().putString("pairing_code", code).commit();
        EventScheduler.rescheduleAll(c); // events signed with the old code leave her cards and alarms now
        return code;
    }

    // ---- Executed order ids (replay guard) ----

    static boolean wasExecuted(Context c, String id) {
        synchronized (LOCK) {
            return executed(c).has(id);
        }
    }

    /**
     * Remembers an id with its issued_at. An id is kept while its order could still pass the
     * freshness check (RemoteSigning.MAX_AGE_MS, plus a margin), so a row moved back to pending
     * can never run twice; MAX_EXECUTED_IDS only bounds storage, oldest first.
     */
    static void markExecuted(Context c, String id, long issuedAtMs) {
        synchronized (LOCK) {
            JSONObject all = executed(c);
            long now = System.currentTimeMillis();
            long forgetBefore = now - RemoteSigning.MAX_AGE_MS - EXECUTED_MARGIN_MS;
            List<String> keep = new ArrayList<>();
            java.util.Iterator<String> it = all.keys();
            while (it.hasNext()) {
                String k = it.next();
                if (all.optLong(k, now) >= forgetBefore) keep.add(k);
            }
            Collections.sort(keep, (a, b) -> Long.compare(all.optLong(a, now), all.optLong(b, now)));
            while (keep.size() >= MAX_EXECUTED_IDS) keep.remove(0);
            JSONObject out = new JSONObject();
            try {
                for (String k : keep) out.put(k, all.optLong(k, now));
                // A future issued_at (allowed clock skew) is simply kept longer.
                out.put(id, Math.max(issuedAtMs, forgetBefore + 1));
            } catch (JSONException e) {
                return;
            }
            prefs(c).edit().putString("executed_at", out.toString()).commit();
        }
    }

    /** id -> issued_at (ms). The old list format (ids only) counts each id as issued now. */
    private static JSONObject executed(Context c) {
        JSONObject out = new JSONObject();
        try {
            out = new JSONObject(prefs(c).getString("executed_at", "{}"));
        } catch (JSONException ignored) {
            // corrupted map: start again (ids are also fresh-checked by issued_at)
        }
        String legacy = prefs(c).getString("executed_ids", "");
        if (!legacy.isEmpty()) {
            long now = System.currentTimeMillis();
            try {
                JSONArray arr = new JSONArray(legacy);
                for (int i = 0; i < arr.length(); i++) if (!out.has(arr.optString(i))) out.put(arr.optString(i), now);
                prefs(c).edit().putString("executed_at", out.toString()).remove("executed_ids").commit();
            } catch (JSONException ignored) {
                prefs(c).edit().remove("executed_ids").commit();
            }
        }
        return out;
    }

    // ---- Cloud order being run (so a crash, reboot or failed report still gets an answer) ----

    /** {"id", "status", "result"} of the cloud order in progress; status "" while it is still running. */
    static JSONObject inFlightOrder(Context c) {
        try {
            return new JSONObject(prefs(c).getString("in_flight", "{}"));
        } catch (JSONException e) {
            return new JSONObject();
        }
    }

    static void setInFlightOrder(Context c, String id, String status, String result) {
        String v = "{}";
        try {
            if (id != null && !id.isEmpty()) {
                v = new JSONObject().put("id", id).put("status", status).put("result", result).toString();
            }
        } catch (JSONException ignored) {
            // keys are constants
        }
        prefs(c).edit().putString("in_flight", v).commit();
    }

    // ---- Approved and hidden packages ----

    static Set<String> approvedPackages(Context c) {
        return new HashSet<>(prefs(c).getStringSet("approved", Collections.emptySet()));
    }

    static void setApproved(Context c, String pkg, boolean approved) {
        if (approved && RemoteApps.neverInKiosk(c, pkg)) return; // would open a way out of the kiosk
        updateSet(c, "approved", pkg, approved);
    }

    static Set<String> hiddenPackages(Context c) {
        return new HashSet<>(prefs(c).getStringSet("hidden", Collections.emptySet()));
    }

    static void setHidden(Context c, String pkg, boolean hidden) {
        updateSet(c, "hidden", pkg, hidden);
    }

    private static void updateSet(Context c, String key, String value, boolean present) {
        synchronized (LOCK) {
            Set<String> s = new HashSet<>(prefs(c).getStringSet(key, Collections.emptySet()));
            if (present ? s.add(value) : s.remove(value)) {
                prefs(c).edit().putStringSet(key, s).commit();
            }
        }
    }

    // ---- Custom home buttons ----

    static List<CustomButton> buttons(Context c) {
        List<CustomButton> out = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(prefs(c).getString("buttons", "[]"));
            for (int i = 0; i < arr.length(); i++) out.add(CustomButton.fromJson(arr.getJSONObject(i)));
        } catch (JSONException ignored) {
            // unreadable list: show no custom buttons rather than crash the home screen
        }
        return out;
    }

    static CustomButton findButton(Context c, String itemId) {
        for (CustomButton b : buttons(c)) if (b.itemId.equals(itemId)) return b;
        return null;
    }

    /** Adds or replaces (same item id) a button. Returns false when MAX_BUTTONS are already used. */
    static boolean putButton(Context c, CustomButton button) {
        if (!button.isWeb() && RemoteApps.neverInKiosk(c, button.packageName)) return false;
        synchronized (LOCK) {
            List<CustomButton> list = buttons(c);
            int existing = -1;
            for (int i = 0; i < list.size(); i++) if (list.get(i).itemId.equals(button.itemId)) existing = i;
            if (existing >= 0) {
                list.set(existing, button);
            } else {
                if (list.size() >= MAX_BUTTONS) return false;
                list.add(button);
            }
            saveButtons(c, list);
            return true;
        }
    }

    static boolean removeButton(Context c, String itemId) {
        synchronized (LOCK) {
            List<CustomButton> list = buttons(c);
            List<CustomButton> kept = new ArrayList<>();
            for (CustomButton b : list) if (!b.itemId.equals(itemId)) kept.add(b);
            if (kept.size() == list.size()) return false;
            saveButtons(c, kept);
            return true;
        }
    }

    private static void saveButtons(Context c, List<CustomButton> list) {
        JSONArray arr = new JSONArray();
        try {
            for (CustomButton b : list) arr.put(b.toJson());
        } catch (JSONException e) {
            return;
        }
        prefs(c).edit().putString("buttons", arr.toString()).commit();
    }

    static Set<String> buttonPackages(Context c) {
        Set<String> out = new LinkedHashSet<>();
        for (CustomButton b : buttons(c)) if (!b.isWeb() && !b.packageName.isEmpty()) out.add(b.packageName);
        return out;
    }

    // ---- Inventory fingerprints ----

    static String inventoryFingerprint(Context c) {
        return prefs(c).getString("inventory_fp", "");
    }

    /** Per-row hashes of the last upload (item_id -> hash), to send icons only for new or changed rows. */
    static JSONObject inventoryRowHashes(Context c) {
        try {
            return new JSONObject(prefs(c).getString("inventory_rows", "{}"));
        } catch (JSONException e) {
            return new JSONObject();
        }
    }

    static void setInventoryUploaded(Context c, String fingerprint, JSONObject rowHashes) {
        prefs(c).edit().putString("inventory_fp", fingerprint)
                .putString("inventory_rows", rowHashes.toString()).commit();
    }

    // ---- Family volume levels (set_volume) ----

    /**
     * Guards the volume levels and their apply-pending flag: storing new levels and the
     * read-apply-clear in AbueloCoreService.enforceSafeState never interleave.
     */
    static final Object VOLUME_LOCK = new Object();

    /** The family's minimum levels; 100/100/100 when never set or unreadable. */
    static VolumeLevels volumeLevels(Context c) {
        SharedPreferences p = prefs(c);
        VolumeLevels v = VolumeLevels.of(p.getInt("volume_ring", VolumeLevels.MAX_PCT),
                p.getInt("volume_call", VolumeLevels.MAX_PCT), p.getInt("volume_media", VolumeLevels.MAX_PCT));
        return v != null ? v : VolumeLevels.DEFAULTS;
    }

    /** Saves new levels and asks the next volume check to set them exactly (written before any stream changes). */
    static void setVolumeLevels(Context c, VolumeLevels v) {
        synchronized (VOLUME_LOCK) {
            prefs(c).edit().putInt("volume_ring", v.ring).putInt("volume_call", v.call)
                    .putInt("volume_media", v.media).putBoolean("volume_apply_pending", true).commit();
        }
    }

    static boolean volumeApplyPending(Context c) {
        return prefs(c).getBoolean("volume_apply_pending", false);
    }

    static void clearVolumeApplyPending(Context c) {
        prefs(c).edit().putBoolean("volume_apply_pending", false).commit();
    }

    // ---- Recent orders (Panel Técnico) ----

    static void recordOrder(Context c, String kind, String target, String status, String result) {
        synchronized (LOCK) {
            JSONArray old = recentRaw(c);
            JSONArray arr = new JSONArray();
            try {
                arr.put(new JSONObject().put("kind", kind).put("target", target).put("status", status)
                        .put("result", result).put("at", System.currentTimeMillis()));
                for (int i = 0; i < old.length() && arr.length() < MAX_RECENT_ORDERS; i++) arr.put(old.get(i));
            } catch (JSONException e) {
                return;
            }
            prefs(c).edit().putString("recent_orders", arr.toString()).commit();
        }
    }

    static List<RecentOrder> recentOrders(Context c) {
        List<RecentOrder> out = new ArrayList<>();
        JSONArray arr = recentRaw(c);
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            out.add(new RecentOrder(o.optString("kind"), o.optString("target"), o.optString("status"),
                    o.optString("result"), o.optLong("at")));
        }
        return out;
    }

    private static JSONArray recentRaw(Context c) {
        try {
            return new JSONArray(prefs(c).getString("recent_orders", "[]"));
        } catch (JSONException e) {
            return new JSONArray();
        }
    }
}
