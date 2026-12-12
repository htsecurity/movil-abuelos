package org.abueloos.os;

import android.Manifest;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.media.AudioManager;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;
import android.provider.Settings;
import android.telecom.TelecomManager;
import android.util.Log;

import java.util.concurrent.atomic.AtomicReference;

/**
 * The browser's call check (anti-vishing): a call in any app now, or less than
 * WebRules.CALL_COOLDOWN_MS after one. This class only reads the phone; WebRules.callNow decides.
 * Telecom sees phone calls; the audio mode also catches WhatsApp calls, which Telecom may not
 * list, and needs no permission. With the phone-state permission (Device Owner grant or the phone
 * role) an error reading Telecom counts as a call (fail closed); without it Telecom is not asked
 * and only the audio mode decides. The source of the answer is logged whenever it changes.
 * When a call was last seen is kept on disk (so a restart of the app keeps the 2-minute window)
 * and is watched for the whole app by the core service (watchFromService), not only while a
 * browser screen exists, on a thread of its own (the looks ask Telecom and the audio service, so
 * never on the main thread). Thread-safe (the page's network thread asks too).
 */
final class WebCalls {
    private static final String PREFS = "web_calls";
    private static final String KEY_SEEN_AT = "seen_at_elapsed";
    private static final String KEY_WAS_CALL = "was_call";
    private static final String KEY_BOOT = "boot_count";
    /** While a call goes on its time is written at most this often (the check runs every second). */
    private static final long SAVE_EVERY_MS = 10_000L;
    /** The core service also looks this often: phones before Android 12 have no mode listener. */
    private static final long WATCH_MS = 30_000L;

    private static final Object LOCK = new Object();
    /**
     * Last time a call was seen (elapsedRealtime ms, which keeps counting while the phone sleeps:
     * a phone put down after a call is not «just after» it 15 minutes later; 0 = never on this boot).
     */
    private static long lastSeenAt;
    /** The last look found a call. */
    private static boolean wasCall;
    /** wasCall comes from a look in this process (else from disk: a process that may have died mid-call). */
    private static boolean trusted;
    private static boolean loaded;
    private static long savedAt;
    /** The last answer logged, so the once-a-second check logs only changes. */
    private static final AtomicReference<WebRules.CallCheck> LAST_LOGGED = new AtomicReference<>();

    /**
     * The watcher's own thread, started the first time the core service watches and kept for the
     * life of the process (the service may be created again). Start and stop are posted to this one
     * handler, so they run in order and watchTick / watchListener are only touched on it.
     */
    private static final class Watch {
        static final Handler HANDLER;

        static {
            HandlerThread thread = new HandlerThread("abuelo-web-calls");
            thread.start();
            HANDLER = new Handler(thread.getLooper());
        }

        private Watch() {}
    }

    private static Runnable watchTick;
    /** AudioManager.OnModeChangedListener on Android 12+ (Object: the type is missing before). */
    private static Object watchListener;

    private WebCalls() {}

    /** A call now: Telecom (with the permission), or the audio mode of a call. Records it. */
    static boolean now(Context c) {
        boolean permitted = hasPhoneState(c);
        WebRules.Telecom telecom = permitted ? askTelecom(c) : WebRules.Telecom.NOT_ASKED;
        WebRules.CallCheck check = WebRules.callNow(permitted, telecom, audioMode(c));
        WebRules.CallCheck before = LAST_LOGGED.getAndSet(check);
        if (!check.equals(before)) Log.i(WebShield.TAG, "call check: " + check);
        record(c, check.call);
        return check.call;
    }

    /**
     * No call, a call now, or the last one ended less than 2 minutes ago: every call by when this
     * check last saw it, and our own calls also by their end time (AbueloInCallService, on its own
     * uptime clock, so each time is judged on the clock it was taken with).
     */
    static WebRules.Call state(Context c) {
        boolean call = now(c);
        long seen;
        synchronized (LOCK) {
            seen = lastSeenAt;
        }
        WebRules.Call byLook = WebRules.callState(call, seen, SystemClock.elapsedRealtime());
        if (byLook != WebRules.Call.NONE) return byLook;
        return WebRules.callState(false, AbueloInCallService.lastEndedAtUptime(), SystemClock.uptimeMillis());
    }

    private static void record(Context c, boolean call) {
        long now = SystemClock.elapsedRealtime();
        synchronized (LOCK) {
            load(c);
            long seen = WebRules.callSeenAt(call, wasCall, trusted, lastSeenAt, now);
            boolean flipped = call != wasCall;
            boolean moved = seen != lastSeenAt;
            lastSeenAt = seen;
            wasCall = call;
            trusted = true;
            if (flipped || (moved && now - savedAt >= SAVE_EVERY_MS)) save(c, now);
        }
    }

    /** Once per process: the last sighting from disk, if it was on this boot. */
    private static void load(Context c) {
        if (loaded) return;
        loaded = true;
        try {
            SharedPreferences p = prefs(c);
            int boot = bootCount(c);
            if (boot < 0 || p.getInt(KEY_BOOT, -1) != boot) return;
            lastSeenAt = p.getLong(KEY_SEEN_AT, 0L);
            wasCall = p.getBoolean(KEY_WAS_CALL, false);
            trusted = false;
        } catch (RuntimeException e) {
            Log.w(WebShield.TAG, "call record not read: " + e.getClass().getSimpleName());
        }
    }

    private static void save(Context c, long now) {
        savedAt = now;
        try {
            prefs(c).edit().putLong(KEY_SEEN_AT, lastSeenAt).putBoolean(KEY_WAS_CALL, wasCall)
                    .putInt(KEY_BOOT, bootCount(c)).apply();
        } catch (RuntimeException e) {
            Log.w(WebShield.TAG, "call record not saved: " + e.getClass().getSimpleName());
        }
    }

    /** Device-protected, like AbueloStore: the core service also runs before the first unlock. */
    private static SharedPreferences prefs(Context c) {
        Context storage = c.isDeviceProtectedStorage() ? c : c.createDeviceProtectedStorageContext();
        return storage.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** The clock starts again at every boot: a time saved on another boot means nothing. */
    private static int bootCount(Context c) {
        try {
            return Settings.Global.getInt(c.getContentResolver(), Settings.Global.BOOT_COUNT, -1);
        } catch (RuntimeException e) {
            return -1;
        }
    }

    /**
     * From the core service (AbueloCoreService.onCreate): calls are watched for the whole app, so a
     * call made while no browser screen exists (a WhatsApp call, then «open the link I sent you»)
     * still starts the 2-minute window. Audio-mode changes on Android 12+, and a look every 30 s,
     * both on the watcher's thread (Watch), off the main thread.
     */
    static void watchFromService(Context service) {
        Context app = service.getApplicationContext();
        final Handler handler = Watch.HANDLER;
        handler.post(() -> {
            if (watchTick != null) return;
            watchTick = new Runnable() {
                @Override
                public void run() {
                    now(app);
                    handler.postDelayed(this, WATCH_MS);
                }
            };
            watchTick.run();
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                AudioManager audio = app.getSystemService(AudioManager.class);
                if (audio == null) return;
                AudioManager.OnModeChangedListener l = mode -> now(app);
                audio.addOnModeChangedListener(handler::post, l);
                watchListener = l;
            }
        });
    }

    /** From the core service's onDestroy. */
    static void stopWatching(Context service) {
        Context app = service.getApplicationContext();
        final Handler handler = Watch.HANDLER;
        handler.post(() -> {
            if (watchTick != null) handler.removeCallbacks(watchTick);
            watchTick = null;
            if (watchListener != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                AudioManager audio = app.getSystemService(AudioManager.class);
                if (audio != null) audio.removeOnModeChangedListener((AudioManager.OnModeChangedListener) watchListener);
            }
            watchListener = null;
        });
    }

    @SuppressWarnings("MissingPermission")
    private static WebRules.Telecom askTelecom(Context c) {
        try {
            TelecomManager tm = c.getSystemService(TelecomManager.class);
            if (tm == null) return WebRules.Telecom.NO_CALL;
            return tm.isInCall() ? WebRules.Telecom.CALL : WebRules.Telecom.NO_CALL;
        } catch (RuntimeException e) {
            return WebRules.Telecom.ERROR;
        }
    }

    private static int audioMode(Context c) {
        AudioManager audio = c.getSystemService(AudioManager.class);
        return audio == null ? WebRules.AUDIO_MODE_NORMAL : audio.getMode();
    }

    private static boolean hasPhoneState(Context c) {
        return c.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED;
    }
}
