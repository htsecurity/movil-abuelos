package org.abueloos.os;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Picks up the family's signed orders (docs/REMOTE_ORDERS.md §2 and §4): polls elder_commands,
 * claims each pending row atomically, verifies it in the documented order, runs it and reports
 * the result. Every order, from the cloud or from TEST_ORDER over ADB, runs on one single worker
 * thread, so two orders (or two polls) never overlap.
 */
final class RemoteOrders {
    private static final String TAG = CloudApi.TAG;
    static final long POLL_SCREEN_ON_MS = 15_000L;
    static final long POLL_SCREEN_OFF_MS = 60_000L;
    private static final int POLL_LIMIT = 10;
    /** A cloud without the elder_commands table (404 PGRST205): ask again only after this pause. */
    static final long MISSING_TABLE_PAUSE_MS = 30 * 60_000L;

    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "remote-orders");
        t.setDaemon(true);
        return t;
    });
    /** True while a poll is queued or running, so ticks and syncs never stack polls up. */
    private static final AtomicBoolean POLL_QUEUED = new AtomicBoolean(false);
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static Runnable pollTick;
    private static volatile long missingTableUntil;
    /** The cloud without the table: pointing the phone at another cloud ends the pause at once. */
    private static volatile String missingTableBase = "";

    private RemoteOrders() {}

    // ---- Scheduling ----

    /** Starts the 15 s (screen on) / 60 s (screen off) poll loop. Main thread; idempotent. */
    static void startPolling(Context context) {
        final Context app = context.getApplicationContext();
        if (pollTick != null) return;
        pollTick = new Runnable() {
            @Override
            public void run() {
                requestPoll(app);
                MAIN.postDelayed(this, isScreenOn(app) ? POLL_SCREEN_ON_MS : POLL_SCREEN_OFF_MS);
            }
        };
        MAIN.postDelayed(pollTick, 2_000L);
    }

    static void stopPolling() {
        if (pollTick != null) MAIN.removeCallbacks(pollTick);
        pollTick = null;
    }

    /** Queues one poll unless one is already waiting or running. Safe from any thread. */
    static void requestPoll(Context context) {
        final Context app = context.getApplicationContext();
        if (!CloudApi.isConfigured(app) || !POLL_QUEUED.compareAndSet(false, true)) return;
        WORKER.execute(() -> {
            try {
                pollOnce(app);
            } catch (RuntimeException e) {
                Log.w(TAG, "poll crashed: " + e.getClass().getSimpleName());
            } finally {
                POLL_QUEUED.set(false);
            }
        });
    }

    /** Runs a task on the single worker (used by the inventory after a sync). */
    static void runOnWorker(Runnable task) {
        WORKER.execute(task);
    }

    /** True while the missing-table pause runs and the phone still points at the cloud that gave it. */
    private static boolean tablePaused(Context c) {
        return System.currentTimeMillis() < missingTableUntil && AbueloStore.supabaseUrl(c).equals(missingTableBase);
    }

    private static boolean isScreenOn(Context c) {
        PowerManager pm = c.getSystemService(PowerManager.class);
        return pm != null && pm.isInteractive();
    }

    // ---- Cloud orders ----

    private static void pollOnce(Context c) {
        if (tablePaused(c)) return;
        if (!retryUnreportedOrder(c)) return; // cloud unreachable: try again next poll
        String q = "elder_commands?elder_id=eq." + CloudApi.enc(AbueloStore.elderId(c))
                + "&status=eq.pending&order=created_at.asc&limit=" + POLL_LIMIT;
        CloudApi.Response r = CloudApi.rest(c, "GET", q, null, null);
        if (r.missingTable()) {
            missingTableBase = AbueloStore.supabaseUrl(c);
            missingTableUntil = System.currentTimeMillis() + MISSING_TABLE_PAUSE_MS;
            Log.i(TAG, "elder_commands not in this cloud: orders paused for 30 minutes");
            return;
        }
        if (!r.ok()) return;
        JSONArray rows;
        try {
            rows = new JSONArray(r.body);
        } catch (JSONException e) {
            Log.w(TAG, "poll: unreadable answer");
            return;
        }
        boolean ranAny = false;
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.optJSONObject(i);
            if (row == null) continue;
            JSONObject claimed = claim(c, row.optString("id"));
            if (claimed == null) continue; // another worker or the family (cancel) got there first
            RemoteOrder cmd = RemoteOrder.fromJson(claimed);
            RemoteStore.setInFlightOrder(c, cmd.id, "", "");
            RemoteOrder.Outcome out = verifyAndRun(c, cmd);
            RemoteStore.setInFlightOrder(c, cmd.id, out.status, out.result);
            ranAny = true;
            // unreported: keep it in the slot and claim nothing else, or the next order would
            // overwrite it and leave this one «running» for ever; the next poll reports it first
            if (!report(c, cmd.id, out)) break;
            RemoteStore.setInFlightOrder(c, "", "", "");
        }
        if (ranAny) RemoteInventory.uploadIfChanged(c, false);
    }

    /**
     * Answers the last claimed order if its report never reached the cloud: the stored outcome
     * when it finished, or "interrupted" when the phone died while running it. False while the
     * cloud still does not take the answer.
     */
    private static boolean retryUnreportedOrder(Context c) {
        JSONObject f = RemoteStore.inFlightOrder(c);
        String id = f.optString("id", "");
        if (id.isEmpty()) return true;
        String status = f.optString("status", "");
        RemoteOrder.Outcome out = status.isEmpty()
                ? RemoteOrder.Outcome.failed("El móvil se reinició mientras lo hacía. "
                        + "Comprueba cómo quedó y envíala otra vez si hace falta.")
                : RemoteOrder.Outcome.of(status, f.optString("result", ""));
        if (!report(c, id, out)) return false;
        RemoteStore.setInFlightOrder(c, "", "", "");
        return true;
    }

    /** pending -> running; only the caller that gets exactly one row back may run it. */
    private static JSONObject claim(Context c, String id) {
        if (id == null || id.isEmpty()) return null;
        CloudApi.Response r = CloudApi.rest(c, "PATCH",
                "elder_commands?elder_id=eq." + CloudApi.enc(AbueloStore.elderId(c)) + "&id=eq." + CloudApi.enc(id) + "&status=eq.pending",
                "{\"status\":\"running\"}", "return=representation");
        if (!r.ok()) return null;
        try {
            JSONArray arr = new JSONArray(r.body);
            return arr.length() == 1 ? arr.getJSONObject(0) : null;
        } catch (JSONException e) {
            return null;
        }
    }

    /** Stores the answer; false when the cloud did not take it (the next poll then reports it as interrupted). */
    private static boolean report(Context c, String id, RemoteOrder.Outcome out) {
        try {
            JSONObject body = new JSONObject().put("status", out.status).put("result", out.result);
            CloudApi.Response r = CloudApi.rest(c, "PATCH", "elder_commands?elder_id=eq." + CloudApi.enc(AbueloStore.elderId(c)) + "&id=eq." + CloudApi.enc(id)
                    + "&status=eq.running", body.toString(), "return=minimal");
            if (!r.ok()) Log.w(TAG, "report not stored for an order (HTTP " + r.code + ")");
            return r.ok();
        } catch (JSONException e) {
            Log.w(TAG, "report not built");
            return false;
        }
    }

    // ---- ADB test orders (TEST_ORDER): same checks, same execution, no cloud claim ----

    static Future<RemoteOrder.Outcome> submitTestOrder(Context context, JSONObject row) {
        final Context app = context.getApplicationContext();
        return WORKER.submit(() -> {
            RemoteOrder.Outcome out = verifyAndRun(app, RemoteOrder.fromJson(row));
            RemoteInventory.uploadIfChanged(app, false);
            return out;
        });
    }

    // ---- Verification (docs/REMOTE_ORDERS.md §2, in this order) and dispatch ----

    static RemoteOrder.Outcome verifyAndRun(Context c, RemoteOrder cmd) {
        RemoteOrder.Outcome out = verify(c, cmd, System.currentTimeMillis());
        if (out == null) {
            if (!RemoteStore.markExecuted(c, cmd.id, cmd.issuedAt))
                return RemoteOrder.Outcome.rejected("Orden repetida o sin espacio para verificarla.");
            try {
                out = dispatch(c, cmd);
            } catch (RuntimeException e) {
                Log.w(TAG, cmd.kind + " crashed: " + e.getClass().getSimpleName());
                out = RemoteOrder.Outcome.failed("No se pudo: el móvil tuvo un error inesperado.");
            }
        }
        Log.i(TAG, "order " + cmd.kind + " -> " + out.status);
        RemoteStore.recordOrder(c, cmd.kind, cmd.target.isEmpty() ? cmd.label : cmd.target,
                out.status, out.result);
        return out;
    }

    /** Null when the order may run; otherwise the rejection to report. */
    static RemoteOrder.Outcome verify(Context c, RemoteOrder cmd, long nowMs) {
        String code = RemoteStore.pairingCode(c);
        if (code.isEmpty()) {
            return RemoteOrder.Outcome.rejected("Este móvil aún no está vinculado con la app de la familia.");
        }
        if (!cmd.elderId.equals(AbueloStore.elderId(c))) {
            return RemoteOrder.Outcome.rejected("Esta orden es para otro móvil.");
        }
        String expected = RemoteSigning.sign(code, cmd.id, cmd.elderId, cmd.kind, cmd.target, cmd.label,
                cmd.args, cmd.issuedAt);
        if (!RemoteSigning.signatureMatches(expected, cmd.sig)) {
            return RemoteOrder.Outcome.rejected(
                    "La firma no coincide. Vuelve a vincular la app con el código del móvil.");
        }
        if (!RemoteSigning.isFresh(cmd.issuedAt, nowMs)) {
            return RemoteOrder.Outcome.rejected(
                    "La orden está caducada o tiene la hora mal. Envíala otra vez.");
        }
        if (cmd.id.isEmpty() || RemoteStore.wasExecuted(c, cmd.id)) {
            return RemoteOrder.Outcome.rejected("Esta orden ya se hizo antes; no se repite.");
        }
        return null; // kind rules and protected packages are checked by each kind (step 6)
    }

    private static RemoteOrder.Outcome dispatch(Context c, RemoteOrder cmd) {
        switch (cmd.kind) {
            case "hide_app":
                return RemoteApps.hide(c, cmd);
            case "show_app":
                return RemoteApps.show(c, cmd);
            case "open_app":
                return RemoteApps.open(c, cmd);
            case "add_button":
                return RemoteApps.addButton(c, cmd);
            case "remove_button":
                return RemoteApps.removeButton(c, cmd);
            case "refresh_apps":
                if (ChurchSwitch.TARGET.equals(cmd.target)) return RemoteChurch.set(c, cmd);
                if (!cmd.target.isEmpty()) return RemoteLayout.change(c,cmd);
                return RemoteInventory.uploadIfChanged(c, true)
                        ? RemoteOrder.Outcome.done("Lista de apps actualizada")
                        : RemoteOrder.Outcome.failed("No se pudo subir la lista de apps; se reintentará.");
            case "set_volume":
                return RemoteVolume.set(c, cmd);
            default:
                return RemoteOrder.Outcome.rejected("Orden desconocida: este móvil no sabe hacer eso.");
        }
    }
}
