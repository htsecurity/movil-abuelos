package org.abueloos.os;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.SystemClock;
import android.provider.Settings;

/**
 * Opt-in for this person and phone. Only the preference is published by RemoteChurch.
 * A local, expiring latch survives a service restart. No building, position or route is saved.
 */
final class ChurchQuiet {
    private static final String ENABLED = "enabled_for";
    private static final String SINCE = "visit_start", SEEN = "last_fix", BOOT = "boot", SKIP = "skip";
    private ChurchQuiet() {}

    static SharedPreferences prefs(Context c) {
        Context storage = c.isDeviceProtectedStorage() ? c : c.createDeviceProtectedStorageContext();
        return storage.getSharedPreferences("church_sound", Context.MODE_PRIVATE);
    }

    static boolean eligible(Context c) {
        return !AbueloStore.isDemoProfile(c);
    }

    // Keep only a fingerprint of the scope in this file, not another copy of account details.
    private static String key(String scope) {
        return RemoteInventory.sha256(scope);
    }

    static boolean configured(Context c) {
        String who = prefs(c).getString(ENABLED, "");
        return !who.isEmpty() && eligible(c) && who.equals(key(LocationConsent.currentScope(c)));
    }

    private static int boot(Context c) {
        return Settings.Global.getInt(c.getContentResolver(), Settings.Global.BOOT_COUNT, -1);
    }

    static long resume(Context c) {
        SharedPreferences p = prefs(c);
        long now = SystemClock.elapsedRealtime();
        long last = p.getLong(SEEN, 0);
        if (last <= 0 || last > now || now - last >= ChurchVisit.HOLD_MS
                || p.getInt(BOOT, -2) != boot(c) || !configured(c) || !RemoteChurch.ready(c)) return 0;
        return last;
    }

    static boolean active(Context c) {
        SharedPreferences p = prefs(c);
        return p.contains(SEEN) && !p.getBoolean(SKIP, false) && resume(c) > 0;
    }

    private static SharedPreferences.Editor clearVisit(SharedPreferences.Editor edit) {
        return edit.remove(SINCE).remove(SEEN).remove(BOOT).remove(SKIP);
    }

    /** Re-check the recipient of a delayed tap/order. Enabling cannot grant location consent. */
    static synchronized boolean enable(Context c, boolean on, String requestedScope) {
        if (!eligible(c) || !requestedScope.equals(LocationConsent.currentScope(c))) return false;
        SharedPreferences p = prefs(c);
        SharedPreferences.Editor e = p.edit();
        if (on) {
            if (!configured(c)) clearVisit(e);
            e.putString(ENABLED, key(requestedScope));
        } else {
            clearVisit(e).remove(ENABLED);
        }
        if (!e.commit()) {
            clearVisit(p.edit()).remove(ENABLED).apply();
            notifyChange(c);
            AbueloCoreService.start(c);
            return false;
        }
        notifyChange(c);
        AbueloCoreService.start(c);
        RemoteInventory.requestUploadIfChanged(c);
        return true;
    }

    static synchronized void forgetIfMoved(Context c) {
        SharedPreferences p = prefs(c);
        if (p.contains(ENABLED) && !configured(c)) {
            clearVisit(p.edit()).remove(ENABLED).apply();
            notifyChange(c);
        }
    }

    /** Return a token for the current visit. A delayed confirmation cannot override a later visit. */
    static long visit(Context c) {
        return active(c) ? prefs(c).getLong(SINCE, 0) : 0;
    }

    static synchronized void ringHere(Context c, long visit) {
        if (visit <= 0 || visit != visit(c)) return;
        prefs(c).edit().putBoolean(SKIP, true).apply();
        notifyChange(c);
        AbueloCoreService.start(c);
    }

    static synchronized boolean remember(Context c, String who, long seen) {
        SharedPreferences p = prefs(c);
        if (seen <= 0 || !key(who).equals(p.getString(ENABLED, "")) || !configured(c) || !RemoteChurch.ready(c)) {
            if (!p.contains(SEEN)) return false;
            clearVisit(p.edit()).apply();
        } else if (!p.contains(SEEN)) {
            p.edit().putLong(SINCE, seen).putLong(SEEN, seen).putInt(BOOT, boot(c)).remove(SKIP).apply();
        } else {
            if (seen - p.getLong(SEEN, 0) >= 30000) p.edit().putLong(SEEN, seen).apply();
            return false;
        }
        notifyChange(c);
        return true;
    }

    private static void notifyChange(Context c) {
        c.sendBroadcast(new Intent(StatusCenter.ACTION_CHANGED).setPackage(c.getPackageName()));
    }
}
