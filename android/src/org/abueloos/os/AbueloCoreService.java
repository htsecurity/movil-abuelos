package org.abueloos.os;

import android.annotation.SuppressLint;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.location.LocationRequest;
import android.media.AudioManager;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Log;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Unified background guardian:
 * 1. Keeps ringer, call, notification & alarm at 100% (unless in Church/Clinic geofence or 1h quiet mode,
 *    where it switches to Vibrate and automatically restores 100% once they leave!).
 * 2. Enforces minimum screen brightness >= 45% (115/255) so screen never looks "dead/black".
 * 3. Records invisible "Buenos días" morning check-in when elder first touches the phone.
 * 4. Periodically syncs contacts, reminders, geofences & GPS/battery telemetry with Supabase.
 */
public final class AbueloCoreService extends Service {
    private static final String TAG = "AbueloCore";
    private static final String CHANNEL_ID = "abuelo_guardian";
    private static final int NOTIF_ID = 1001;
    private static final int MIN_BRIGHTNESS = 115; // ~45% of 255
    private static final long TICK_MS = 30_000L;
    private static final long SYNC_INTERVAL_MS = 180_000L; // 3 min

    private static final int[] LOUD_STREAMS = {
            AudioManager.STREAM_RING,
            AudioManager.STREAM_NOTIFICATION,
            AudioManager.STREAM_ALARM,
            AudioManager.STREAM_VOICE_CALL,
            AudioManager.STREAM_MUSIC,
            AudioManager.STREAM_SYSTEM,
            AudioManager.STREAM_DTMF
    };

    private final Handler handler = new Handler(Looper.getMainLooper());
    /** Battery voice and the charger photo frame (registered here, not in the manifest). */
    private final PowerWatcher power = new PowerWatcher();
    private long lastCloudSyncAt = 0L;
    /** Newest fix this service asked for itself; last-known locations stay null on a phone
     *  where no other app requests positions, so without this the family never sees one. */
    private volatile Location ownFix;
    /** True once requestLocationUpdates succeeded; until then every tick retries (the permission
     *  may arrive after the service started, e.g. when device-owner setup grants it). */
    private boolean locationStarted;

    /** A full class, not a lambda: before Android 11 the three provider/status callbacks have
     *  no default body, and a lambda listener crashes the whole launcher (AbstractMethodError)
     *  the first time Android calls one of them, e.g. when location is switched off. */
    private final LocationListener fixListener = new LocationListener() {
        @Override
        public void onLocationChanged(Location loc) {
            ownFix = loc;
        }

        @Override
        public void onProviderEnabled(String provider) {}

        @Override
        public void onProviderDisabled(String provider) {
            ownFix = null; // location switched off: stop trusting the old fix
        }

        @Override
        public void onStatusChanged(String provider, int status, Bundle extras) {}
    };

    /** The family map only gets positions this recent; older ones are sent as "no position". */
    private static final long MAP_FIX_MAX_AGE_MS = 30 * 60_000L;
    /** A church/clinic quiet zone keeps trusting a fix this long (signal is poor indoors);
     *  after that, without a newer fix, the phone goes back to ringing. */
    private static final long QUIET_FIX_MAX_AGE_MS = 3 * 60 * 60_000L;

    private final Runnable periodicTick = new Runnable() {
        @Override
        public void run() {
            enforceSafeState("tick");
            ensureLocationUpdates();
            checkGeofencesAndSync();
            // Keeps the family gate's lock current while nobody looks at the gate: an expired
            // lock is cleared, so a reboot days later cannot bring it back (FamilyRules.currentLock).
            AbueloStore.familyPinLock(AbueloCoreService.this);
            handler.postDelayed(this, TICK_MS);
        }
    };

    private final android.database.ContentObserver settingsVolumeGuard =
            new android.database.ContentObserver(new Handler(Looper.getMainLooper())) {
                @Override
                public void onChange(boolean selfChange) {
                    enforceSafeState("settings_observer");
                }
            };

    private final BroadcastReceiver instantGuards = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (Intent.ACTION_USER_PRESENT.equals(intent.getAction())
                    || Intent.ACTION_SCREEN_ON.equals(intent.getAction())) {
                String today = new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date());
                AbueloStore.recordMorningActivity(context, today);
            }
            enforceSafeState(intent.getAction());
        }
    };

    static final String ACTION_SYNC_NOW = "org.abueloos.os.SYNC_NOW";

    /** Runs a cloud sync right away (e.g. just after the credentials arrive over ADB). */
    public static void requestSyncNow(Context c) {
        try {
            c.startForegroundService(new Intent(c, AbueloCoreService.class).setAction(ACTION_SYNC_NOW));
        } catch (RuntimeException e) {
            Log.w(TAG, "Could not start service for sync, running it here", e);
            final Context app = c.getApplicationContext();
            new Thread(() -> FamilySyncClient.syncAll(app, null), "abuelo-sync-now").start();
        }
    }

    public static void start(Context c) {
        try {
            c.startForegroundService(new Intent(c, AbueloCoreService.class));
        } catch (RuntimeException e) {
            Log.w(TAG, "Could not start foreground service", e);
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        startInForeground();
        // Off the main thread: setPermissionGrantState waits for the system, and a slow call here
        // froze the launcher until Android reported "AbueloOS is not responding" (seen on Android 10).
        final Context policyContext = getApplicationContext();
        new Thread(() -> AbueloDeviceAdminReceiver.applyPoliciesIfOwner(policyContext),
                "abuelo-policies").start();

        IntentFilter f = new IntentFilter();
        f.addAction("android.media.VOLUME_CHANGED_ACTION");
        f.addAction(AudioManager.RINGER_MODE_CHANGED_ACTION);
        f.addAction(NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED);
        f.addAction(Intent.ACTION_SCREEN_ON);
        f.addAction(Intent.ACTION_USER_PRESENT);
        registerReceiver(instantGuards, f, Context.RECEIVER_EXPORTED);
        power.register(this);
        try {
            getContentResolver().registerContentObserver(
                    Settings.System.CONTENT_URI, true, settingsVolumeGuard);
        } catch (RuntimeException ignored) {}

        handler.post(periodicTick); // its first run starts location updates (see ensureLocationUpdates)
        RemoteOrders.startPolling(this);
    }

    private static final long FIX_INTERVAL_MS = 10 * 60_000L;

    private boolean hasLocationPermission() {
        return checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION)
                == PackageManager.PERMISSION_GRANTED
                || checkSelfPermission(android.Manifest.permission.ACCESS_COARSE_LOCATION)
                == PackageManager.PERMISSION_GRANTED;
    }

    /** Starts position updates as soon as there is permission; cheap to call every tick. */
    private void ensureLocationUpdates() {
        if (locationStarted || !hasLocationPermission()) return;
        // Android 14+: the foreground service may have started without the location type
        // (no permission then); claim it now so updates keep coming in the background.
        if (Build.VERSION.SDK_INT >= 34) startInForeground();
        startLocationUpdates();
    }

    /** A position every 10 min at balanced power (Wi-Fi / cell, GPS only if needed): enough for
     *  the family map and the church/clinic quiet zones without keeping GPS on. No minimum
     *  distance, so a fix keeps arriving while they stay at home and the map stays current.
     *  Android 12+ uses the fused provider; older phones the network provider, or GPS. */
    @SuppressLint("MissingPermission")
    private void startLocationUpdates() {
        try {
            LocationManager lm = (LocationManager) getSystemService(Context.LOCATION_SERVICE);
            if (lm == null) return;
            lm.removeUpdates(fixListener); // never registered twice
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                    && lm.hasProvider(LocationManager.FUSED_PROVIDER)) {
                LocationRequest req = new LocationRequest.Builder(FIX_INTERVAL_MS)
                        .setQuality(LocationRequest.QUALITY_BALANCED_POWER_ACCURACY)
                        .build();
                lm.requestLocationUpdates(LocationManager.FUSED_PROVIDER, req,
                        getMainExecutor(), fixListener);
            } else {
                String provider = lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
                        ? LocationManager.NETWORK_PROVIDER : LocationManager.GPS_PROVIDER;
                lm.requestLocationUpdates(provider, FIX_INTERVAL_MS, 0f, fixListener,
                        Looper.getMainLooper());
            }
            locationStarted = true;
        } catch (RuntimeException e) { // no permission yet, or provider missing: retried next tick
            Log.w(TAG, "Location updates unavailable", e);
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        enforceSafeState("start");
        if (intent != null && ACTION_SYNC_NOW.equals(intent.getAction())) {
            startInForeground(); // answers this startForegroundService call even if already running
            lastCloudSyncAt = 0L;
            handler.post(this::checkGeofencesAndSync);
        }
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        handler.removeCallbacks(periodicTick);
        RemoteOrders.stopPolling();
        try {
            LocationManager lm = (LocationManager) getSystemService(Context.LOCATION_SERVICE);
            if (lm != null) lm.removeUpdates(fixListener);
        } catch (RuntimeException ignored) {}
        try {
            unregisterReceiver(instantGuards);
        } catch (RuntimeException ignored) {}
        power.unregister(this);
        try {
            getContentResolver().unregisterContentObserver(settingsVolumeGuard);
        } catch (RuntimeException ignored) {}
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void startInForeground() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm != null) {
            NotificationChannel ch = new NotificationChannel(
                    CHANNEL_ID, getString(R.string.core_channel), NotificationManager.IMPORTANCE_MIN);
            ch.setShowBadge(false);
            nm.createNotificationChannel(ch);
        }
        Notification notif = new Notification.Builder(this, CHANNEL_ID)
                .setContentTitle(getString(R.string.core_active))
                .setContentText(getString(R.string.core_active_text))
                .setSmallIcon(android.R.drawable.ic_lock_idle_lock)
                .setOngoing(true)
                .build();
        if (Build.VERSION.SDK_INT >= 34) {
            // Android 14+ checks every type claimed: asking for "location" without the location
            // permission throws, the service never becomes foreground and Android then kills the
            // whole app (it is the launcher). So claim location only when it is allowed.
            int types = ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE;
            if (hasLocationPermission()) types |= ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION;
            try {
                startForeground(NOTIF_ID, notif, types);
                return;
            } catch (RuntimeException e) {
                Log.w(TAG, "Foreground with types " + types + " refused, retrying special use only", e);
            }
            try {
                startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
            } catch (RuntimeException e) {
                Log.w(TAG, "Foreground start failed", e);
            }
            return;
        }
        try {
            startForeground(NOTIF_ID, notif);
        } catch (RuntimeException e) {
            Log.w(TAG, "Foreground start fallback", e);
        }
    }

    public static void enforceSafeState(Context c, String reason) {
        AudioManager audio = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);

        // 1. Disable Do Not Disturb
        if (nm != null && nm.isNotificationPolicyAccessGranted()
                && nm.getCurrentInterruptionFilter() != NotificationManager.INTERRUPTION_FILTER_ALL) {
            try {
                nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALL);
            } catch (RuntimeException ignored) {}
        }

        // 2. Volume or Automatic Church/Doctor Vibration Mode
        if (audio != null) {
            if (AbueloStore.isTemporaryQuietActive(c)) {
                if (audio.getRingerMode() != AudioManager.RINGER_MODE_VIBRATE) {
                    try {
                        audio.setRingerMode(AudioManager.RINGER_MODE_VIBRATE);
                    } catch (RuntimeException ignored) {}
                }
            } else {
                if (audio.getRingerMode() != AudioManager.RINGER_MODE_NORMAL) {
                    try {
                        audio.setRingerMode(AudioManager.RINGER_MODE_NORMAL);
                    } catch (RuntimeException ignored) {}
                }
                for (int stream : LOUD_STREAMS) {
                    int max = audio.getStreamMaxVolume(stream);
                    if (audio.getStreamVolume(stream) < max) {
                        try {
                            audio.setStreamVolume(stream, max, 0);
                        } catch (RuntimeException ignored) {}
                    }
                }
            }
        }

        // 3. Minimum Screen Brightness Floor (>= 45%) so screen never goes dark
        if (Settings.System.canWrite(c)) {
            try {
                int cur = Settings.System.getInt(c.getContentResolver(),
                        Settings.System.SCREEN_BRIGHTNESS, MIN_BRIGHTNESS);
                if (cur < MIN_BRIGHTNESS) {
                    Settings.System.putInt(c.getContentResolver(),
                            Settings.System.SCREEN_BRIGHTNESS, MIN_BRIGHTNESS);
                }
            } catch (RuntimeException ignored) {}
        }
    }

    private void enforceSafeState(String reason) {
        enforceSafeState(this, reason);
    }

    @SuppressLint("MissingPermission")
    private void checkGeofencesAndSync() {
        Location last = bestLastLocation();
        long lastAge = last == null ? Long.MAX_VALUE : fixAgeMs(last);
        if (last != null && lastAge <= QUIET_FIX_MAX_AGE_MS) {
            List<AbueloStore.GeofenceZone> zones = AbueloStore.geofences(this);
            boolean insideQuietZone = false;
            String zoneName = "";
            for (AbueloStore.GeofenceZone z : zones) {
                if ("church".equals(z.kind) || "clinic".equals(z.kind)) {
                    float[] dist = new float[1];
                    Location.distanceBetween(last.getLatitude(), last.getLongitude(), z.lat, z.lon, dist);
                    // Hysteresis: enter within radius, exit past radius + 40m
                    if (dist[0] <= z.radiusMeters) {
                        insideQuietZone = true;
                        zoneName = z.name;
                        break;
                    }
                }
            }
            AbueloStore.setInChurchGeofence(this, insideQuietZone, zoneName);
        } else {
            // No usable position (location off, no permission, or hours without a fix):
            // never leave the phone stuck on vibrate because of an old church/clinic fix.
            AbueloStore.setInChurchGeofence(this, false, "");
        }

        long now = System.currentTimeMillis();
        if (now - lastCloudSyncAt >= SYNC_INTERVAL_MS) {
            lastCloudSyncAt = now;
            // Only recent positions reach the family map; otherwise the sync clears it.
            final Location locSnapshot = lastAge <= MAP_FIX_MAX_AGE_MS ? last : null;
            new Thread(() -> FamilySyncClient.syncAll(getApplicationContext(), locSnapshot),
                    "abuelo-sync").start();
        }
    }

    @SuppressLint("MissingPermission")
    private Location bestLastLocation() {
        try {
            LocationManager lm = (LocationManager) getSystemService(Context.LOCATION_SERVICE);
            if (lm == null) return null;
            Location gps = lm.getLastKnownLocation(LocationManager.GPS_PROVIDER);
            Location net = lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER);
            Location best = null;
            // Compare boot-time stamps: getTime() is wall-clock and GPS sets it from satellites,
            // so with a wrong phone clock an old GPS fix could beat a fresh one.
            for (Location l : new Location[]{ownFix, gps, net}) {
                if (l != null && (best == null
                        || l.getElapsedRealtimeNanos() > best.getElapsedRealtimeNanos())) best = l;
            }
            return best;
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static long fixAgeMs(Location l) {
        return (SystemClock.elapsedRealtimeNanos() - l.getElapsedRealtimeNanos()) / 1_000_000L;
    }

    public static int currentBatteryPercent(Context c) {
        Intent s = c.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (s == null) return 100;
        int level = s.getIntExtra(BatteryManager.EXTRA_LEVEL, 100);
        int scale = s.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
        return scale > 0 ? Math.round(level * 100f / scale) : 100;
    }

    public static boolean isCharging(Context c) {
        Intent s = c.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        return s != null && s.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0;
    }
}
