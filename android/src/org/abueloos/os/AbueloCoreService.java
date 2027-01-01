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
import android.content.pm.ServiceInfo;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.location.LocationRequest;
import android.media.AudioDeviceCallback;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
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
 * 1. Keeps ringer, call, media & notification volume at or above the family's level (100% unless the
 *    family set another with a set_volume order) and the alarm always at 100% (unless in Church/Clinic
 *    geofence or 1h quiet mode, where it switches to Vibrate and restores those levels once they leave).
 *    Do Not Disturb takes precedence. The optional church map also silences speaker media.
 *    The guard leaves call and media volumes alone while an external route is connected.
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

    /**
     * Medicine reminders (alarm): always at the top, whatever the family's levels.
     * «Timbre y avisos» (ring): follows the family's ring level, never at 0 (0 flips the ringer mode).
     * «Llamadas» (call): what she hears during a phone call.
     * «Radio y voz» (media): the radio, the phone's voice and videos.
     */
    private static final VolumeLevels.Groups VOLUME_GROUPS = new VolumeLevels.Groups(
            new int[] {AudioManager.STREAM_ALARM},
            new int[] {AudioManager.STREAM_RING, AudioManager.STREAM_NOTIFICATION,
                    AudioManager.STREAM_SYSTEM, AudioManager.STREAM_DTMF},
            new int[] {AudioManager.STREAM_VOICE_CALL},
            new int[] {AudioManager.STREAM_MUSIC});

    private static final VolumeLevels.Groups RINGER_AND_ALARM = new VolumeLevels.Groups(
            new int[] {AudioManager.STREAM_ALARM}, new int[] {AudioManager.STREAM_RING,
                    AudioManager.STREAM_NOTIFICATION, AudioManager.STREAM_SYSTEM, AudioManager.STREAM_DTMF},
            new int[0], new int[0]);

    private final Handler handler = new Handler(Looper.getMainLooper());
    /**
     * The service's own volume checks (tick, broadcasts, settings changes, starts) run here, off
     * the main thread: each is ~25 calls into system services, and a slow phone kept the main
     * thread busy long enough for Android to report the launcher as not responding. Created in
     * onCreate right after startInForeground, before the receiver, observer and tick that ask
     * for checks are registered; other classes still call enforceSafeState directly.
     */
    private HandlerThread safeStateThread;
    private CoalescedRunner safeStateRunner;
    /**
     * Process-wide: stream limits are read once (StreamLimitCache), not on every check. The call
     * stream's min is read live: newer Android may move it while a Bluetooth call device comes and
     * goes (AOSP main, not checked on Android 9-15).
     */
    private static final StreamLimitCache STREAM_LIMITS = new StreamLimitCache(AudioManager.STREAM_VOICE_CALL);
    /** Battery voice and the charger photo frame (registered here, not in the manifest). */
    private final PowerWatcher power = new PowerWatcher();
    private long lastCloudSyncAt = 0L;
    /** Newest fix this service asked for itself; last-known locations stay null on a phone
     *  where no other app requests positions, so without this the family never sees one. */
    private volatile Location ownFix;
    /** True once requestLocationUpdates succeeded; until then every tick retries (the yes and
     *  the permission may arrive after the service started). */
    private boolean locationStarted;
    private ChurchMonitor churches;
    private final AudioDeviceCallback outputChanges = new AudioDeviceCallback() {
        @Override public void onAudioDevicesAdded(AudioDeviceInfo[] added) { requestSafeState(); }
        @Override public void onAudioDevicesRemoved(AudioDeviceInfo[] removed) { requestSafeState(); }
    };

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
            ensureLocationUpdates();
            churches.pulse();
            requestSafeState();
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
                    requestSafeState();
                }
            };

    private final BroadcastReceiver instantGuards = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (LocationManager.PROVIDERS_CHANGED_ACTION.equals(intent.getAction())) {
                ensureLocationUpdates();
                churches.pulse();
            }
            if (Intent.ACTION_USER_PRESENT.equals(intent.getAction())
                    || Intent.ACTION_SCREEN_ON.equals(intent.getAction())) {
                String today = new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date());
                AbueloStore.recordMorningActivity(context, today);
            }
            requestSafeState();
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

    /**
     * start(), but only once the main thread is done with what it has in hand and the next frame is
     * drawn. Android gives a foreground service 10 s to answer, on this same thread: on a slow
     * phone that had just booted, Home alone took longer, so Android closed the launcher and it
     * began again from a blank screen (issue #12). then (optional) runs right after the request.
     */
    static void startWhenFree(Context c, Runnable then) {
        final Context app = c.getApplicationContext();
        whenMainThreadFree(() -> {
            start(app);
            if (then != null) then.run();
        });
    }

    /** Two posts: the first runs after an activity launch in progress, the second after its first drawing. */
    static void whenMainThreadFree(Runnable r) {
        final Handler main = new Handler(Looper.getMainLooper());
        main.post(() -> main.post(r));
    }

    @Override
    public void onCreate() {
        super.onCreate();
        startInForeground(); // first: Android's deadline after startForegroundService is strict
        safeStateThread = new HandlerThread("abuelo-safe-state");
        safeStateThread.start();
        final Handler safeStateHandler = new Handler(safeStateThread.getLooper());
        safeStateRunner = new CoalescedRunner(safeStateHandler::post, this::runSafeState);
        // Off the main thread and off the safe-state thread: each setPermissionGrantState waits for
        // the permission controller (up to 20 s a call on Android 13+), which made «executing
        // service» ANRs at start-up. Nothing below needs the grants at once: location is retried
        // every tick, and Home sets the kiosk itself before startLockTask.
        final Context app = getApplicationContext();
        new Thread(() -> AbueloDeviceAdminReceiver.applyPoliciesIfOwner(app), "abuelo-policies").start();

        IntentFilter f = new IntentFilter();
        churches = new ChurchMonitor(this, handler, this::requestSafeState);
        // ACTION_AUDIO_BECOMING_NOISY can arrive before the speaker is actually selected.
        // Re-evaluate the route after the change as well as on the ordinary heartbeat.
        try {
            getSystemService(AudioManager.class).registerAudioDeviceCallback(outputChanges, handler);
        } catch (RuntimeException unavailable) { /* the periodic check still runs */ }
        f.addAction(LocationManager.PROVIDERS_CHANGED_ACTION);
        f.addAction(AudioManager.ACTION_AUDIO_BECOMING_NOISY);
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
        WebCalls.watchFromService(this); // the browser's 2-minute window after any call
    }

    private static final long FIX_INTERVAL_MS = 10 * 60_000L;

    /** The person's yes and Android's permission: both, or no position is used at all. */
    private boolean mayUseLocation() {
        return LocationConsent.allowed(this) && LocationConsent.hasPermission(this);
    }

    /** Starts position updates once they are allowed and stops them when no longer; cheap every tick. */
    private void ensureLocationUpdates() {
        LocationConsent.saveEndIfPending(this);
        if (!mayUseLocation() || !LocationConsent.androidAllows(this)) {
            if (locationStarted) stopLocationUpdates();
            return;
        }
        if (locationStarted) return;
        // Wait until the phone's location is on: before Android 12 the provider is chosen here, and
        // with everything off it would settle for GPS, which gives nothing indoors.
        LocationManager lm = getSystemService(LocationManager.class);
        if (lm == null || !lm.isLocationEnabled()) return;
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

    private void stopLocationUpdates() {
        try {
            LocationManager lm = (LocationManager) getSystemService(Context.LOCATION_SERVICE);
            if (lm != null) lm.removeUpdates(fixListener);
        } catch (RuntimeException e) {
            Log.w(TAG, "Could not stop location updates", e);
        }
        ownFix = null;
        locationStarted = false;
        if (Build.VERSION.SDK_INT >= 34) startInForeground(); // drops the location type
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (ChurchQuiet.configured(this)) ensureLocationUpdates();
        churches.pulse();
        requestSafeState();
        if (intent != null && ACTION_SYNC_NOW.equals(intent.getAction())) {
            startInForeground(); // answers this startForegroundService call even if already running
            lastCloudSyncAt = 0L;
            handler.post(() -> {
                ensureLocationUpdates(); // the yes may have just been given or taken back
                checkGeofencesAndSync();
            });
        }
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        handler.removeCallbacks(periodicTick);
        churches.close();
        try {
            getSystemService(AudioManager.class).unregisterAudioDeviceCallback(outputChanges);
        } catch (RuntimeException ignored) {}
        RemoteOrders.stopPolling();
        WebCalls.stopWatching(this);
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
        safeStateRunner.shutdown(); // later requests are dropped; a check in progress finishes
        safeStateThread.quitSafely();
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
            if (mayUseLocation()) types |= ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION;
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
        // A scheduled or manual Do Not Disturb always takes precedence.
        if (audio != null) enforceSound(c, audio);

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

    /**
     * Quiet mode read, ringer mode and volume levels as one locked step. The service checks on its
     * own thread while the family toggle, calls, reminders and remote orders check on theirs: without
     * the lock a check that read «not quiet» just before the toggle could set the ringer back to
     * normal after the toggle's own check set vibrate. Any check that starts after the toggle is
     * stored now sees it, and an older check always finishes first.
     */
    private static void enforceSound(Context c, AudioManager audio) {
        synchronized (RemoteStore.VOLUME_LOCK) {
            if (ChurchSound.handle(c, audio)) return;
            if (AbueloStore.otherQuietActive(c)) {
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
                enforceVolumeLevels(c, audio);
            }
        }
    }

    /**
     * Asks for one check on the service's own thread; a burst (its own volume sets fire the
     * receiver and the settings observer again) folds into one run, and a request during a run
     * gets exactly one more (CoalescedRunner).
     */
    private void requestSafeState() {
        safeStateRunner.request();
    }

    /** One background check. Caught here: an uncaught throw on this thread would kill the launcher. */
    private void runSafeState() {
        try {
            enforceSafeState(this, "service");
        } catch (RuntimeException e) {
            Log.w(TAG, "Safe state check failed: " + e.getClass().getSimpleName());
        }
    }

    /**
     * Family levels as a minimum (docs/REMOTE_ORDERS.md §3, set_volume): right after a new order
     * each group is set exactly to its level once; otherwise a stream is only raised when it is
     * below its level, so the elder may turn it up but never below the family's level. Runs on
     * the service's own thread, the main thread and the remote-orders worker, so read-apply-clear
     * is one locked step (re-entered from enforceSound, which already holds the lock).
     */
    private static void enforceVolumeLevels(Context c, AudioManager audio) {
        synchronized (RemoteStore.VOLUME_LOCK) {
            VolumeLevels levels = RemoteStore.volumeLevels(c);
            boolean exact = RemoteStore.volumeApplyPending(c);
            // The guardian must not undo headset safety one tick after the visit ended.
            boolean headset = ChurchSound.external(audio);
            VolumeLevels.Groups groups = headset ? RINGER_AND_ALARM : VOLUME_GROUPS;
            VolumeLevels.enforce(STREAM_LIMITS.over(new AndroidStreams(audio)), groups, levels, exact && !headset);
            // A headset defers the call and media groups. Apply the complete request
            // once on the phone itself, never to the connected listener's ears.
            if (exact && !headset) RemoteStore.clearVolumeApplyPending(c);
        }
    }

    /** VolumeLevels.Streams on the real AudioManager; min and max go through STREAM_LIMITS. */
    private static final class AndroidStreams implements VolumeLevels.Streams {
        private final AudioManager audio;

        AndroidStreams(AudioManager audio) {
            this.audio = audio;
        }

        /** Lowest index Android allows for the stream (API 28+). Throws when it cannot say:
         *  StreamLimitCache then uses 0 for this check and does not keep it. */
        @Override public int min(int stream) {
            return audio.getStreamMinVolume(stream);
        }

        @Override public int max(int stream) {
            return audio.getStreamMaxVolume(stream);
        }

        @Override public int get(int stream) {
            return audio.getStreamVolume(stream);
        }

        @Override public void set(int stream, int index) {
            audio.setStreamVolume(stream, index, 0);
        }

        @Override public void failed(int stream, RuntimeException e) {
            Log.w(TAG, "Volume not set for stream " + stream + ": " + e.getClass().getSimpleName());
        }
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
            // No usable position (not accepted, location off, no permission, or hours without a fix):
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
        if (!LocationConsent.allowed(this) || !LocationConsent.androidAllows(this)) return null;
        try {
            LocationManager lm = (LocationManager) getSystemService(Context.LOCATION_SERVICE);
            if (lm == null) return null;
            // The church monitor can update Android's shared GPS cache every few seconds.
            // Keep the family's 10-minute listener as the only source for its map in this mode.
            if (ChurchQuiet.configured(this)) return ownFix;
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
        long at = l.getElapsedRealtimeNanos();
        long age = SystemClock.elapsedRealtimeNanos() - at;
        return at <= 0 || age < 0 ? Long.MAX_VALUE : age / 1_000_000L;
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
