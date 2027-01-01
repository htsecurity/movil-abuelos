package org.abueloos.os;

import android.Manifest;
import android.app.admin.DevicePolicyManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.location.LocationManager;
import android.os.Build;
import android.provider.Settings;
import android.util.Log;

/**
 * The one yes for using this phone's position. Off until somebody accepts it on the phone
 * (FAMILIA, LocationPanel): Android's permission, full protection, an update or the family's cloud
 * never stand in for it. Without it the app reads no position and sends none. It is kept on the
 * phone only, and belongs to one person, one cloud and this phone: changing any of them ends it.
 */
final class LocationConsent {
    private static final String TAG = "AbueloLocation";
    private static final String PREFS = "location_consent";
    private static final String KEY_SCOPE = "accepted_scope";
    private static final String KEY_APPLIED = "permission_applied";
    /** The policy pass and a yes in the panel may run at the same time, on different threads. */
    private static final Object POLICY_LOCK = new Object();
    /** The end of a yes that storage refused (full): off in memory, but it would return after a restart. */
    private static volatile boolean endNotSaved = false;

    private LocationConsent() {}

    static SharedPreferences prefs(Context c) {
        Context storage = c.isDeviceProtectedStorage() ? c : c.createDeviceProtectedStorageContext();
        return storage.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** The person and cloud of this phone now; the panel's question keeps it until the answer. */
    static String currentScope(Context c) {
        return LocationRules.scope(AbueloStore.elderId(c), AbueloStore.supabaseUrl(c),
                Settings.Secure.getString(c.getContentResolver(), Settings.Secure.ANDROID_ID));
    }

    /** True only after a yes for this person and cloud. Every read of a position asks this first. */
    static boolean allowed(Context c) {
        return LocationRules.accepted(prefs(c).getString(KEY_SCOPE, ""), currentScope(c));
    }

    /** Accepted, and there is a family cloud that receives it. */
    static boolean sharing(Context c) {
        return cloudReady(c) && allowed(c);
    }

    /** Shared, and Android lets this phone know where it is: only then can the family see it. */
    static boolean reachesFamily(Context c) {
        return sharing(c) && androidAllows(c);
    }

    static boolean cloudReady(Context c) {
        return LocationCleanup.Cloud.now(c).ready();
    }

    /** Android's side: the permission is given and the phone's location is on. */
    static boolean androidAllows(Context c) {
        LocationManager lm = c.getSystemService(LocationManager.class);
        return hasPermission(c) && lm != null && lm.isLocationEnabled();
    }

    static boolean hasPermission(Context c) {
        return granted(c, Manifest.permission.ACCESS_FINE_LOCATION)
                || granted(c, Manifest.permission.ACCESS_COARSE_LOCATION);
    }

    static boolean precise(Context c) {
        return granted(c, Manifest.permission.ACCESS_FINE_LOCATION);
    }

    private static boolean granted(Context c, String permission) {
        return c.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED;
    }

    /**
     * The yes given in the panel, for the person and cloud the question was about; false when they
     * changed meanwhile or it could not be saved. The caller then runs applyPolicy off the main thread.
     */
    static boolean accept(Context c, String askedScope) {
        if (!askedScope.equals(currentScope(c))) return false;
        endNotSaved = false;
        if (prefs(c).edit().putString(KEY_SCOPE, askedScope).putBoolean(KEY_APPLIED, false).commit()) return true;
        prefs(c).edit().remove(KEY_SCOPE).apply(); // not saved, but already true in memory
        return false;
    }

    /** «Activar la ubicación en Android»: the next applyPolicy gives the permission again. Never a yes. */
    static void giveAgain(Context c) {
        prefs(c).edit().putBoolean(KEY_APPLIED, false).commit();
    }

    /**
     * Ends it at once: from here on no position is read or sent. Android's permission is left unused,
     * not taken back, because Android closes the app when it loses a permission, and this app is the
     * home screen and the phone. It is not held fixed, so Android Settings can take it back.
     */
    static boolean stop(Context c) {
        return end(c, LocationCleanup.Cloud.now(c));
    }

    private static boolean end(Context c, LocationCleanup.Cloud sharedWith) {
        if (!prefs(c).getString(KEY_SCOPE, "").isEmpty()) LocationCleanup.add(c, sharedWith);
        return saveEnd(c);
    }

    private static boolean saveEnd(Context c) {
        boolean saved = prefs(c).edit().remove(KEY_SCOPE).remove(KEY_APPLIED).commit();
        endNotSaved = !saved;
        return saved;
    }

    /** Tries again to save an end that storage refused; called by the service on every tick. */
    static void saveEndIfPending(Context c) {
        if (endNotSaved && !allowed(c)) saveEnd(c);
    }

    /**
     * Another person or another cloud on this phone: the old yes is over, even if they come back.
     * before: what the phone had until this change, to clear the last position from there.
     */
    static void forgetIfMoved(Context c, LocationCleanup.Cloud before) {
        ChurchQuiet.forgetIfMoved(c);
        String stored = prefs(c).getString(KEY_SCOPE, "");
        if (stored.isEmpty() || stored.equals(currentScope(c))) return;
        end(c, before);
        Log.i(TAG, "profile or cloud changed: location needs a new yes");
    }

    /**
     * Makes Android's permission follow the yes on a phone with full protection; does nothing on
     * others. Slow (it waits for the permission controller): not from a tap on the main thread.
     */
    static void applyPolicy(Context c) {
        synchronized (POLICY_LOCK) {
            DevicePolicyManager dpm = c.getSystemService(DevicePolicyManager.class);
            if (dpm == null || !dpm.isDeviceOwnerApp(c.getPackageName())) return;
            boolean applied = prefs(c).getBoolean(KEY_APPLIED, false);
            LocationRules.Step step = LocationRules.step(allowed(c), applied, pinned(c, dpm));
            if (step == LocationRules.Step.NONE) return;
            Log.i(TAG, "location permission: " + step);
            if (step == LocationRules.Step.GRANT) grant(c, dpm);
            else setAll(c, dpm, DevicePolicyManager.PERMISSION_GRANT_STATE_DEFAULT);
        }
    }

    private static void grant(Context c, DevicePolicyManager dpm) {
        // Slow, and she may stop it from Home meanwhile: the yes is asked again before each step.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && allowed(c)) {
            try {
                dpm.setLocationEnabled(AbueloDeviceAdminReceiver.component(c), true);
            } catch (RuntimeException e) {
                Log.w(TAG, "could not switch location on", e);
            }
        }
        if (allowed(c)) setAll(c, dpm, DevicePolicyManager.PERMISSION_GRANT_STATE_GRANTED);
        if (hasPermission(c)) {
            // Given once: from here on Android Settings can take it back and it stays taken back.
            prefs(c).edit().putBoolean(KEY_APPLIED, true).commit();
        } else {
            Log.w(TAG, "Android did not give the location permission; tried again at the next start");
        }
        setAll(c, dpm, DevicePolicyManager.PERMISSION_GRANT_STATE_DEFAULT);
    }

    /** Fine and coarse before background: Android refuses background on its own. */
    private static String[] permissions() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            return new String[]{Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION};
        }
        return new String[]{Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION,
                Manifest.permission.ACCESS_BACKGROUND_LOCATION};
    }

    private static boolean pinned(Context c, DevicePolicyManager dpm) {
        ComponentName admin = AbueloDeviceAdminReceiver.component(c);
        for (String p : permissions()) {
            try {
                if (dpm.getPermissionGrantState(admin, c.getPackageName(), p)
                        != DevicePolicyManager.PERMISSION_GRANT_STATE_DEFAULT) return true;
            } catch (RuntimeException e) {
                Log.w(TAG, "could not read the state of " + p, e);
            }
        }
        return false;
    }

    private static void setAll(Context c, DevicePolicyManager dpm, int state) {
        ComponentName admin = AbueloDeviceAdminReceiver.component(c);
        for (String p : permissions()) {
            try {
                dpm.setPermissionGrantState(admin, c.getPackageName(), p, state);
            } catch (RuntimeException e) {
                Log.w(TAG, "could not change " + p, e);
            }
        }
    }
}
