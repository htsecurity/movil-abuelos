package org.abueloos.os;

import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.util.Base64;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Uploads elder_apps (docs/REMOTE_ORDERS.md §4): launchable apps, the ones the family hid, approved apps and
 * custom buttons. Upserts every row (icons only for new or changed rows), deletes the cloud rows
 * that no longer exist, and keeps a fingerprint so the 3-minute sync uploads only on change.
 */
final class RemoteInventory {
    private static final String TAG = CloudApi.TAG;
    private static final int ICON_PX = 96;
    private static final String UPSERT = "elder_apps?on_conflict=elder_id,item_id";
    private static final String MERGE = "resolution=merge-duplicates,return=minimal";
    /** Until then the cloud has no elder_apps table (404 PGRST205): uploads wait instead of failing every sync. */
    private static volatile long missingTableUntil;
    /** The cloud without the table: pointing the phone at another cloud ends the pause at once. */
    private static volatile String missingTableBase = "";

    private RemoteInventory() {}

    /** Called after each sync: queues an upload-if-changed on the remote worker. */
    static void requestUploadIfChanged(Context context) {
        final Context app = context.getApplicationContext();
        if (!CloudApi.isConfigured(app)) return;
        RemoteOrders.runOnWorker(() -> uploadIfChanged(app, false));
    }

    /** Uploads when the rows changed since the last upload (or always when forced). Worker thread. */
    static boolean uploadIfChanged(Context c, boolean force) {
        if (!CloudApi.isConfigured(c) || tablePaused(c)) return false;
        Map<String, JSONObject> rows = buildRows(c);
        JSONObject hashes = new JSONObject();
        for (Map.Entry<String, JSONObject> e : rows.entrySet()) put(hashes, e.getKey(), sha256(e.getValue().toString()));
        String fingerprint = sha256(AbueloStore.elderId(c) + "\n" + hashes);
        if (!force && fingerprint.equals(RemoteStore.inventoryFingerprint(c))) return true;
        boolean ok = upload(c, rows, hashes);
        if (ok) RemoteStore.setInventoryUploaded(c, fingerprint, hashes);
        Log.i(TAG, "inventory upload " + (ok ? "ok" : "FAILED") + ": " + rows.size() + " rows");
        return ok;
    }

    private static boolean upload(Context c, Map<String, JSONObject> rows, JSONObject hashes) {
        JSONObject previous = RemoteStore.inventoryRowHashes(c);
        boolean sameElder = AbueloStore.elderId(c).equals(previous.optString("_elder", ""));
        JSONArray withIcon = new JSONArray();
        JSONArray withoutIcon = new JSONArray();
        for (Map.Entry<String, JSONObject> e : rows.entrySet()) {
            JSONObject row = e.getValue();
            boolean changed = !sameElder || !hashes.optString(e.getKey()).equals(previous.optString(e.getKey(), ""));
            if (changed) {
                put(row, "icon_png", !row.optString("package_name").isEmpty() ? iconBase64(c, row.optString("package_name")) : "");
                withIcon.put(row);
            } else {
                withoutIcon.put(row);
            }
        }
        put(hashes, "_elder", AbueloStore.elderId(c));
        // PostgREST bulk upserts need the same keys in every object: one call per shape.
        if (withIcon.length() > 0 && !accepted(c, CloudApi.rest(c, "POST", UPSERT, withIcon.toString(), MERGE))) return false;
        if (withoutIcon.length() > 0 && !accepted(c, CloudApi.rest(c, "POST", UPSERT, withoutIcon.toString(), MERGE))) return false;
        return deleteStale(c, rows.keySet());
    }

    /** True on 2xx. A missing elder_apps table in this cloud: stop asking for 30 minutes. */
    private static boolean accepted(Context c, CloudApi.Response r) {
        if (r.missingTable()) {
            missingTableBase = AbueloStore.supabaseUrl(c);
            missingTableUntil = System.currentTimeMillis() + RemoteOrders.MISSING_TABLE_PAUSE_MS;
            Log.i(TAG, "elder_apps not in this cloud: app list paused for 30 minutes");
        }
        return r.ok();
    }

    /** True while the missing-table pause runs and the phone still points at the cloud that gave it. */
    private static boolean tablePaused(Context c) {
        return System.currentTimeMillis() < missingTableUntil && AbueloStore.supabaseUrl(c).equals(missingTableBase);
    }

    private static boolean deleteStale(Context c, Set<String> keep) {
        String eid = CloudApi.enc(AbueloStore.elderId(c));
        CloudApi.Response r = CloudApi.rest(c, "GET", "elder_apps?elder_id=eq." + eid + "&select=item_id", null, null);
        if (!accepted(c, r)) return false;
        List<String> stale = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(r.body);
            for (int i = 0; i < arr.length(); i++) {
                String id = arr.getJSONObject(i).optString("item_id");
                if (!keep.contains(id)) stale.add(id);
            }
        } catch (JSONException e) {
            return false;
        }
        if (stale.isEmpty()) return true;
        StringBuilder in = new StringBuilder();
        for (String id : stale) {
            if (in.length() > 0) in.append(',');
            in.append('"').append(id.replace("\"", "")).append('"');
        }
        return CloudApi.rest(c, "DELETE", "elder_apps?elder_id=eq." + eid + "&item_id=in."
                + CloudApi.enc("(" + in + ")"), null, "return=minimal").ok();
    }

    // ---- Rows ----

    /** item_id -> row (without icon), sorted so the fingerprint is stable. */
    static Map<String, JSONObject> buildRows(Context c) {
        PackageManager pm = c.getPackageManager();
        String elderId = AbueloStore.elderId(c);
        Set<String> approved = RemoteStore.approvedPackages(c);
        Map<String, RemoteStore.CustomButton> buttons = new LinkedHashMap<>();
        for (RemoteStore.CustomButton b : RemoteStore.buttons(c)) buttons.put(b.itemId, b);
        Map<String, JSONObject> rows = new TreeMap<>();
        Intent main = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        for (ResolveInfo ri : pm.queryIntentActivities(main, 0)) {
            String pkg = ri.activityInfo.packageName;
            if (pkg.equals(c.getPackageName()) || rows.containsKey(pkg)) continue;
            rows.put(pkg, appRow(c, elderId, pkg, false, approved.contains(pkg), buttons.get(pkg)));
        }
        for (String pkg : RemoteStore.hiddenPackages(c)) {
            if (!rows.containsKey(pkg) && PackageOps.existsOnPhone(c, pkg)) {
                rows.put(pkg, appRow(c, elderId, pkg, true, false, null));
            }
        }
        for (RemoteStore.CustomButton b : buttons.values()) {
            if (b.isWeb()) rows.put(b.itemId, webRow(elderId, b));
        }
        RemoteLayout.inventory(c, rows, elderId);
        RemoteChurch.inventory(c, rows, elderId);
        return rows;
    }

    private static JSONObject appRow(Context c, String elderId, String pkg, boolean hidden, boolean approved,
                                     RemoteStore.CustomButton button) {
        JSONObject o = new JSONObject();
        String version = "";
        boolean system = false;
        try {
            PackageInfo pi = c.getPackageManager().getPackageInfo(pkg, PackageManager.MATCH_UNINSTALLED_PACKAGES);
            version = pi.versionName == null ? "" : pi.versionName;
            system = pi.applicationInfo != null && (pi.applicationInfo.flags & ApplicationInfo.FLAG_SYSTEM) != 0;
        } catch (PackageManager.NameNotFoundException ignored) {
            // vanished meanwhile: reported with empty version
        }
        put(o, "elder_id", elderId);
        put(o, "item_id", pkg);
        put(o, "kind", "app");
        put(o, "label", PackageOps.appLabel(c, pkg));
        put(o, "package_name", pkg);
        put(o, "url", "");
        put(o, "version_name", version);
        put(o, "is_system", system);
        put(o, "hidden", hidden || PackageOps.isHidden(c, pkg));
        put(o, "approved", approved);
        put(o, "on_home", button != null);
        put(o, "button_label", button == null ? "" : button.label);
        return o;
    }

    private static JSONObject webRow(String elderId, RemoteStore.CustomButton b) {
        JSONObject o = new JSONObject();
        put(o, "elder_id", elderId);
        put(o, "item_id", b.itemId);
        put(o, "kind", "web");
        put(o, "label", b.label);
        put(o, "package_name", "");
        put(o, "url", b.url);
        put(o, "version_name", "");
        put(o, "is_system", false);
        put(o, "hidden", false);
        put(o, "approved", true);
        put(o, "on_home", true);
        put(o, "button_label", b.label);
        return o;
    }

    /** 96 px PNG of the launcher icon, base64; "" when there is none. */
    private static String iconBase64(Context c, String pkg) {
        try {
            Drawable d = c.getPackageManager().getApplicationIcon(pkg);
            Bitmap bmp = Bitmap.createBitmap(ICON_PX, ICON_PX, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(bmp);
            d.setBounds(0, 0, ICON_PX, ICON_PX);
            d.draw(canvas);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            bmp.compress(Bitmap.CompressFormat.PNG, 100, out);
            bmp.recycle();
            return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP);
        } catch (PackageManager.NameNotFoundException | RuntimeException e) {
            return "";
        }
    }

    private static void put(JSONObject o, String k, Object v) {
        try {
            o.put(k, v);
        } catch (JSONException ignored) {
            // keys are constants; cannot happen
        }
    }

    static String sha256(String s) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder();
            for (byte b : d) hex.append(String.format(Locale.ROOT, "%02x", b));
            return hex.toString();
        } catch (NoSuchAlgorithmException e) {
            return String.valueOf(s.hashCode());
        }
    }
}
