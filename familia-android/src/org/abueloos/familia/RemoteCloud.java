package org.abueloos.familia;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Network for the remote apps of the grandparent's phone (docs/REMOTE_ORDERS.md §1-§4): PostgREST
 * through CloudClient.request on one shared single thread, so reads and orders never overlap.
 * Callbacks run on the main thread. Never logs keys, URLs or bodies.
 */
final class RemoteCloud {
    private RemoteCloud() {}

    static final String CREATED_BY = "AbueloOS Familia (Android)";
    private static final long SUMMARY_TTL_MS = 15_000;
    private static final int ORDERS_SHOWN = 15;
    private static final String PREFS = "familia_apps";
    private static final String APP_COLUMNS = "item_id,kind,label,package_name,url,is_system,hidden,approved,"
            + "on_home,button_label,updated_at";

    static final Handler MAIN = new Handler(Looper.getMainLooper());
    /** The one network thread of this feature: every cloud read and write of it runs here, in order. */
    static final ExecutorService NET = Executors.newSingleThreadExecutor(r -> daemon(r, "familia-apps"));
    /** Main thread only, like SUMMARY_ASKED. */
    private static final Map<String, Summary> SUMMARIES = new HashMap<>();
    private static final Map<String, Long> SUMMARY_ASKED = new HashMap<>();

    static Thread daemon(Runnable r, String name) {
        Thread t = new Thread(r, name);
        t.setDaemon(true);
        return t;
    }

    interface Done<T> {
        /** Main thread. error is a friendly Spanish sentence, or null when it worked. */
        void done(T value, String error);
    }

    /** Cloud URL and key, read from the store on the main thread before any work is queued. */
    static final class Creds {
        final String url;
        final String key;

        private Creds(String url, String key) {
            this.url = url;
            this.key = key;
        }

        /** null when the cloud is not configured. */
        static Creds of(FamilyStore store) {
            return store.isCloudConfigured() ? new Creds(store.supabaseUrl(), store.supabaseKey()) : null;
        }
    }

    // ------------------------------------------------------------------------------------------
    // Data

    static final class AppItem {
        String itemId, kind, label, packageName, url, buttonLabel, updatedAt;
        boolean isSystem, hidden, approved, onHome;

        boolean isWeb() {
            return "web".equals(kind);
        }

        /** What the family reads: the button text for web buttons, else the app name. */
        String title() {
            if (isWeb()) return buttonLabel.isEmpty() ? url : buttonLabel;
            return label.isEmpty() ? packageName : label;
        }
    }

    static final class Order {
        String id, kind, target, label, status, result;
        /** Only filled by the volume reads, which select these columns. */
        String args;
        long createdAt, updatedAt;
    }

    static final class SheetData {
        final List<AppItem> apps = new ArrayList<>();
        final List<Order> orders = new ArrayList<>();
        /** item_id -> base64 PNG, only for the items asked for. */
        final Map<String, String> icons = new HashMap<>();
        /** "apps" or "orders" could not be read: friendly reason. */
        String error;
    }

    static final class Summary {
        int apps = -1;
        Order lastOrder;
        String error;
    }

    /** This feature's prefs on this device (allowBackup is off): the pairing code of each grandparent. */
    static SharedPreferences prefs(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    // ------------------------------------------------------------------------------------------
    // Reads

    /** Last summary for the card (may be null). */
    static Summary summary(String elderId) {
        return SUMMARIES.get(elderId);
    }

    /**
     * Refreshes the card's summary at most every 15 s per grandparent. onChanged runs on the main
     * thread only when what the card shows changed.
     */
    static void refreshSummary(Context c, Creds creds, String elderId, Runnable onChanged) {
        long now = System.currentTimeMillis();
        Long asked = SUMMARY_ASKED.get(elderId);
        if (creds == null || (asked != null && now - asked < SUMMARY_TTL_MS)) return;
        SUMMARY_ASKED.put(elderId, now);
        NET.execute(() -> {
            Summary s = new Summary();
            CloudClient.Response apps = get(creds, "elder_apps?elder_id=eq." + CloudClient.enc(elderId)
                    + "&kind=eq.app&select=item_id");
            if (apps.ok()) s.apps = apps.rows().length();
            else s.error = reason(apps);
            CloudClient.Response last = get(creds, ordersPath(elderId, 1));
            if (last.ok() && last.rows().length() > 0) s.lastOrder = parseOrder(CloudClient.Response.row(last.rows(), 0));
            MAIN.post(() -> {
                Summary old = SUMMARIES.put(elderId, s);
                if (old == null || !fingerprint(old).equals(fingerprint(s))) onChanged.run();
            });
        });
    }

    /** Lets the next refreshSummary run at once (after an order). */
    static void invalidateSummary(String elderId) {
        SUMMARY_ASKED.remove(elderId);
    }

    private static String fingerprint(Summary s) {
        Order o = s.lastOrder;
        return s.apps + "|" + s.error + "|" + (o == null ? "" : o.id + o.status);
    }

    /** Everything the sheet shows. Icons are fetched only for the item ids in needIcons. */
    static void loadSheet(Context c, Creds creds, String elderId, List<String> needIcons, Done<SheetData> done) {
        NET.execute(() -> {
            SheetData d = new SheetData();
            CloudClient.Response apps = get(creds, "elder_apps?elder_id=eq." + CloudClient.enc(elderId)
                    + "&select=" + APP_COLUMNS + "&order=label.asc");
            if (apps.ok()) {
                JSONArray rows = apps.rows();
                for (int i = 0; i < rows.length(); i++) d.apps.add(parseApp(CloudClient.Response.row(rows, i)));
            } else {
                d.error = reason(apps);
            }
            CloudClient.Response orders = get(creds, ordersPath(elderId, ORDERS_SHOWN));
            if (orders.ok()) {
                JSONArray rows = orders.rows();
                for (int i = 0; i < rows.length(); i++) d.orders.add(parseOrder(CloudClient.Response.row(rows, i)));
            } else if (d.error == null) {
                d.error = reason(orders);
            }
            if (!needIcons.isEmpty()) readIcons(creds, elderId, needIcons, d.icons);
            MAIN.post(() -> done.done(d, d.error));
        });
    }

    private static void readIcons(Creds creds, String elderId, List<String> ids, Map<String, String> out) {
        StringBuilder in = new StringBuilder();
        for (String id : ids) {
            if (in.length() > 0) in.append(',');
            in.append('"').append(id.replace("\"", "")).append('"');
        }
        CloudClient.Response r = get(creds, "elder_apps?elder_id=eq." + CloudClient.enc(elderId)
                + "&item_id=in." + CloudClient.enc("(" + in + ")") + "&select=item_id,icon_png");
        if (!r.ok()) return;
        JSONArray rows = r.rows();
        for (int i = 0; i < rows.length(); i++) {
            JSONObject o = CloudClient.Response.row(rows, i);
            out.put(o.optString("item_id", ""), o.isNull("icon_png") ? "" : o.optString("icon_png", ""));
        }
    }

    private static String ordersPath(String elderId, int limit) {
        return "elder_commands?elder_id=eq." + CloudClient.enc(elderId)
                + "&select=id,kind,target,label,status,result,created_at&order=created_at.desc&limit=" + limit;
    }

    private static AppItem parseApp(JSONObject o) {
        AppItem a = new AppItem();
        a.itemId = str(o, "item_id");
        a.kind = str(o, "kind");
        a.label = str(o, "label");
        a.packageName = str(o, "package_name");
        a.url = str(o, "url");
        a.buttonLabel = str(o, "button_label");
        a.updatedAt = str(o, "updated_at");
        a.isSystem = o.optBoolean("is_system", false);
        a.hidden = o.optBoolean("hidden", false);
        a.approved = o.optBoolean("approved", false);
        a.onHome = o.optBoolean("on_home", false);
        return a;
    }

    private static Order parseOrder(JSONObject o) {
        Order x = new Order();
        x.id = str(o, "id");
        x.kind = str(o, "kind");
        x.target = str(o, "target");
        x.label = str(o, "label");
        x.status = str(o, "status");
        x.result = str(o, "result");
        x.args = str(o, "args");
        x.createdAt = Models.parseTimestamp(str(o, "created_at"));
        x.updatedAt = Models.parseTimestamp(str(o, "updated_at"));
        return x;
    }

    // ------------------------------------------------------------------------------------------
    // Volume orders (RemoteVolumeCard)

    private static final int VOLUME_ROWS = 5;
    private static final String VOLUME_COLUMNS = "id,status,args,result,created_at,updated_at";

    /**
     * The newest set_volume orders of this grandparent, newest first. When none of them is done,
     * the newest done one is appended too, so the card always knows the last level put.
     */
    static void loadVolumeOrders(Creds creds, String elderId, Done<List<Order>> done) {
        NET.execute(() -> {
            String base = "elder_commands?elder_id=eq." + CloudClient.enc(elderId) + "&kind=eq." + VolumeArgs.KIND;
            CloudClient.Response r = get(creds, base + "&order=created_at.desc&limit=" + VOLUME_ROWS
                    + "&select=" + VOLUME_COLUMNS);
            if (!r.ok()) {
                String error = reason(r);
                MAIN.post(() -> done.done(null, error));
                return;
            }
            List<Order> out = volumeRows(r.rows());
            if (out.size() == VOLUME_ROWS && !hasDone(out)) {
                CloudClient.Response last = get(creds, base + "&status=eq.done&order=created_at.desc&limit=1"
                        + "&select=" + VOLUME_COLUMNS);
                if (!last.ok()) {
                    // Without it the card would claim «nunca se ha cambiado»: report it as not checked.
                    String error = reason(last);
                    MAIN.post(() -> done.done(null, error));
                    return;
                }
                out.addAll(volumeRows(last.rows()));
            }
            MAIN.post(() -> done.done(out, null));
        });
    }

    /** One order by id (the volume card follows the one it sent). done gets null when it is gone. */
    static void loadOrder(Creds creds, String orderId, Done<Order> done) {
        NET.execute(() -> {
            CloudClient.Response r = get(creds, "elder_commands?id=eq." + CloudClient.enc(orderId)
                    + "&select=" + VOLUME_COLUMNS);
            String error = r.ok() ? null : reason(r);
            List<Order> rows = r.ok() ? volumeRows(r.rows()) : new ArrayList<>();
            Order o = rows.isEmpty() ? null : rows.get(0);
            MAIN.post(() -> done.done(o, error));
        });
    }

    private static List<Order> volumeRows(JSONArray rows) {
        List<Order> out = new ArrayList<>();
        for (int i = 0; i < rows.length(); i++) {
            Order o = parseOrder(CloudClient.Response.row(rows, i));
            o.kind = VolumeArgs.KIND;
            out.add(o);
        }
        return out;
    }

    private static boolean hasDone(List<Order> orders) {
        for (Order o : orders) if ("done".equals(o.status)) return true;
        return false;
    }

    private static String str(JSONObject o, String k) {
        return o.isNull(k) ? "" : o.optString(k, "");
    }

    // ------------------------------------------------------------------------------------------
    // Writes

    /**
     * Signs and queues one order (§2): UUID v4, issued_at = now, sig over the exact args text.
     * done gets the new order id.
     */
    static void sendOrder(Creds creds, String elderId, String code, String kind, String target, String label,
                          String args, Done<String> done) {
        final String id = RemoteSigning.newId();
        final long issuedAt = System.currentTimeMillis();
        final String sig = RemoteSigning.sign(code, id, elderId, kind, target, label, args, issuedAt);
        NET.execute(() -> {
            String body;
            try {
                body = new JSONObject().put("id", id).put("elder_id", elderId).put("kind", kind)
                        .put("target", target).put("label", label).put("args", args).put("issued_at", issuedAt)
                        .put("sig", sig).put("status", "pending").put("created_by", CREATED_BY).toString();
            } catch (org.json.JSONException e) {
                MAIN.post(() -> done.done(null, "No se pudo preparar la orden."));
                return;
            }
            CloudClient.Response r = CloudClient.request(creds.url, creds.key, "POST", "elder_commands", body,
                    "return=minimal");
            String error = r.ok() ? null : reason(r);
            MAIN.post(() -> {
                invalidateSummary(elderId);
                done.done(id, error);
            });
        });
    }

    /** Cancels an order only while it is still pending. done gets false when the phone already took it. */
    static void cancelOrder(Creds creds, String orderId, Done<Boolean> done) {
        NET.execute(() -> {
            CloudClient.Response r = CloudClient.request(creds.url, creds.key, "PATCH",
                    "elder_commands?id=eq." + CloudClient.enc(orderId) + "&status=eq.pending",
                    "{\"status\":\"cancelled\"}", "return=representation");
            String error = r.ok() ? null : reason(r);
            boolean cancelled = r.ok() && r.rows().length() == 1;
            MAIN.post(() -> done.done(cancelled, error));
        });
    }

    // ------------------------------------------------------------------------------------------
    // HTTP helpers

    static CloudClient.Response get(Creds creds, String path) {
        return CloudClient.request(creds.url, creds.key, "GET", path, null, null);
    }

    /** The cloud refuses an order kind it does not know yet (CHECK of elder_commands.kind). */
    static final String NEEDS_CLOUD_UPDATE = "La nube de la familia aún no tiene esta función. Hay que actualizarla.";

    /** Friendly Spanish reason for a failed PostgREST call. */
    static String reason(CloudClient.Response r) {
        if (r.error != null) return capitalize(r.error);
        if (r.status == 400 && (r.body.contains("\"23514\"") || r.body.contains("check constraint"))) {
            return NEEDS_CLOUD_UPDATE;
        }
        if (r.status == 401 || r.status == 403) return "Sin permiso en la nube (HTTP " + r.status + ").";
        if (r.status == 404 || r.body.contains("PGRST205")) {
            return "Falta la tabla en la nube: ejecuta las migraciones de backend/supabase/migrations.";
        }
        return "La nube no lo aceptó (HTTP " + r.status + ").";
    }

    static String capitalize(String s) {
        return s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }
}
