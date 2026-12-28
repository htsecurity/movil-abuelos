package org.abueloos.os;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;
import android.util.Log;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/**
 * The last position must not stay in a cloud after its yes ended. The ordinary sync clears it only
 * for the person and cloud the phone has now, so the ones it left are noted here until the phone
 * reaches them (it may be offline when the profile changes).
 */
final class LocationCleanup {
    private static final String TAG = "AbueloLocation";
    private static final String KEY_PENDING = "clear_pending";
    private static final long RETRY_MS = 10 * 60_000L;
    /** A cloud that no longer exists is not asked for ever. */
    private static final long GIVE_UP_MS = 30L * 24 * 3_600_000L;
    private static final Object LOCK = new Object();
    private static long nextTryAt = 0L;

    /** One person's row in one cloud, with the key that opens it. */
    static final class Cloud {
        final String url;
        final String key;
        final String elderId;

        Cloud(String url, String key, String elderId) {
            this.url = url;
            this.key = key;
            this.elderId = elderId;
        }

        static Cloud now(Context c) {
            return new Cloud(AbueloStore.supabaseUrl(c), AbueloStore.supabaseAnonKey(c), AbueloStore.elderId(c));
        }

        boolean ready() {
            return !url.isEmpty() && !key.isEmpty() && !elderId.isEmpty();
        }
    }

    private LocationCleanup() {}

    static void add(Context c, Cloud cloud) {
        if (!cloud.ready()) return;
        try {
            String row = new JSONObject().put("url", cloud.url).put("key", cloud.key)
                    .put("elder_id", cloud.elderId).put("since_ms", System.currentTimeMillis()).toString();
            synchronized (LOCK) {
                Set<String> rows = pending(c);
                rows.add(row);
                save(c, rows);
                nextTryAt = 0L;
            }
        } catch (JSONException e) {
            Log.w(TAG, "could not note a position to clear", e);
        }
    }

    /** Clears what is pending; called by the sync, off the main thread and after its own work. */
    static void run(Context c) {
        Set<String> rows;
        synchronized (LOCK) {
            rows = pending(c);
            if (rows.isEmpty() || SystemClock.elapsedRealtime() < nextTryAt) return;
            nextTryAt = SystemClock.elapsedRealtime() + RETRY_MS;
        }
        for (String row : rows) {
            if (finished(c, row)) forget(c, row);
        }
    }

    /** True when there is nothing left to do for this row. */
    private static boolean finished(Context c, String row) {
        try {
            JSONObject o = new JSONObject(row);
            Cloud cloud = new Cloud(o.getString("url"), o.getString("key"), o.getString("elder_id"));
            // Accepted again for the same person and cloud: that position is wanted now.
            if (LocationConsent.allowed(c) && LocationRules.scope(cloud.elderId, cloud.url, "")
                    .equals(LocationRules.scope(AbueloStore.elderId(c), AbueloStore.supabaseUrl(c), ""))) return true;
            if (FamilySyncClient.clearPosition(cloud)) {
                Log.i(TAG, "the last position was cleared from the cloud it was shared with");
                return true;
            }
            return System.currentTimeMillis() - o.getLong("since_ms") > GIVE_UP_MS;
        } catch (JSONException e) {
            Log.w(TAG, "damaged note of a position to clear, dropped", e);
            return true;
        }
    }

    private static void forget(Context c, String row) {
        synchronized (LOCK) {
            Set<String> rows = pending(c);
            if (rows.remove(row)) save(c, rows);
        }
    }

    private static Set<String> pending(Context c) {
        return new HashSet<>(LocationConsent.prefs(c).getStringSet(KEY_PENDING, Collections.emptySet()));
    }

    private static void save(Context c, Set<String> rows) {
        SharedPreferences.Editor e = LocationConsent.prefs(c).edit();
        (rows.isEmpty() ? e.remove(KEY_PENDING) : e.putStringSet(KEY_PENDING, rows)).apply();
    }
}
