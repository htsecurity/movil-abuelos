package org.abueloos.os;

import android.app.Activity;
import android.app.Application;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.Log;
import android.view.Window;
import android.view.WindowManager;

import java.lang.ref.WeakReference;
import java.util.Calendar;

/**
 * Battery voice and the charger photo frame, registered at runtime by AbueloCoreService (since
 * Android 8 a manifest receiver no longer gets ACTION_POWER_CONNECTED). Everything runs on the
 * main thread: broadcasts, the lifecycle tracker and the delayed checks.
 * <ul>
 *   <li>Crossing 20 % and again 10 % without the charger: «…, al móvil le queda poca batería.
 *       Ponlo a cargar.» once per crossing. With the screen off or the phone in quiet mode it
 *       waits for the next screen-on; during a call, another voice, a sheet, a medicine or a
 *       notice screen it keeps waiting and looks again every few seconds.</li>
 *   <li>Plugging in by day while she rests on the home screen (nothing of ours or of another
 *       app on top, no sheet, no call, notice, medicine or family maintenance): the family photo
 *       frame. Otherwise «Muy bien, ya se está cargando.», unless something else is talking. In
 *       quiet mode neither happens.</li>
 *   <li>Unplugging, or the end of the day window, lets a running frame's screen go to sleep.</li>
 * </ul>
 */
final class PowerWatcher extends BroadcastReceiver {
    private static final String TAG = "PowerWatcher";
    /** The photo frame never starts at night, so it never lights up the bedroom. */
    private static final int FRAME_FROM_HOUR = 9;
    private static final int FRAME_UNTIL_HOUR = 22;
    /** Plugging in wakes the screen; home resumes only after that, so decide a moment later. */
    private static final long PLUG_SETTLE_MS = 1_500L;
    /** After a sentence or a frame for the charger, further plug-ins this soon say nothing
     *  (a loose cable or magnetic connector bouncing in and out). */
    private static final long REPLUG_QUIET_MS = 60_000L;
    /** After the screen comes on, the screen that woke it (a medicine, a notice) speaks first. */
    private static final long SCREEN_ON_SETTLE_MS = 4_000L;
    /** While the warning waits for silence, look again this often (only with the screen on). */
    private static final long WARNING_RETRY_MS = 5_000L;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final BatteryCrossing crossing =
            new BatteryCrossing(StatusCenter.BATTERY_LOW, StatusCenter.BATTERY_CRITICAL);
    private final ResumedTracker screens = new ResumedTracker();
    private final Runnable warningRetry = this::speakWaitingWarning;
    private final Runnable plugDecision = this::decidePlugged;
    private final Runnable frameCurfew = this::releaseFrameScreen;
    private Context app;
    private boolean warningWaiting;
    private boolean registered;
    private long lastPlugAnswerAt = -1L;

    void register(Context c) {
        if (registered) return;
        app = c.getApplicationContext();
        IntentFilter f = new IntentFilter();
        f.addAction(Intent.ACTION_BATTERY_CHANGED);
        f.addAction(Intent.ACTION_POWER_CONNECTED);
        f.addAction(Intent.ACTION_POWER_DISCONNECTED);
        f.addAction(Intent.ACTION_SCREEN_ON);
        try {
            // System broadcasts still arrive with NOT_EXPORTED; other apps cannot fake them.
            c.registerReceiver(this, f, Context.RECEIVER_NOT_EXPORTED);
            registered = true;
        } catch (RuntimeException e) {
            Log.w(TAG, "Could not register power events", e);
            return;
        }
        if (app instanceof Application) ((Application) app).registerActivityLifecycleCallbacks(screens);
    }

    void unregister(Context c) {
        if (!registered) return;
        registered = false;
        main.removeCallbacks(warningRetry);
        main.removeCallbacks(plugDecision);
        main.removeCallbacks(frameCurfew);
        if (app instanceof Application) ((Application) app).unregisterActivityLifecycleCallbacks(screens);
        try {
            c.unregisterReceiver(this);
        } catch (RuntimeException ignored) {
            // already gone with the service
        }
    }

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || intent.getAction() == null || app == null) return;
        switch (intent.getAction()) {
            case Intent.ACTION_BATTERY_CHANGED:
                onBattery(intent);
                break;
            case Intent.ACTION_SCREEN_ON:
                main.postDelayed(()->{
                    Activity a=screens.resumed();
                    if(a==null||!a.hasWindowFocus()||StatusCenter.callOnItsWay(a)||CallBell.busy()||AbueloStore.isMaintenanceModeActive(a))return;
                    android.app.KeyguardManager lock=a.getSystemService(android.app.KeyguardManager.class);
                    if(lock==null||lock.isKeyguardLocked()||lock.isDeviceSecure()||!AbueloDeviceAdminReceiver.isDeviceOwner(a))return;
                    if(AbueloStore.directWake(a)&&a instanceof HomeActivity)((HomeActivity)a).wakeHome();
                },450);
                main.removeCallbacks(warningRetry);
                main.postDelayed(warningRetry, SCREEN_ON_SETTLE_MS);
                break;
            case Intent.ACTION_POWER_CONNECTED:
                onPlugged();
                break;
            case Intent.ACTION_POWER_DISCONNECTED:
                releaseFrameScreen(); // a pending plug decision checks the charger itself
                break;
            default:
                break;
        }
    }

    // --- low battery ----------------------------------------------------------------------------

    private void onBattery(Intent status) {
        int pct = StatusCenter.batteryPercent(status);
        if (pct < 0) return;
        if (crossing.update(pct, StatusCenter.isCharging(status)) > 0) warningWaiting = true;
        if (warningWaiting) speakWaitingWarning();
    }

    private void speakWaitingWarning() {
        main.removeCallbacks(warningRetry);
        if (!warningWaiting || app == null) return;
        int pct = StatusCenter.batteryPercent(app);
        if (StatusCenter.isCharging(app) || pct < 0 || pct > StatusCenter.BATTERY_LOW) {
            warningWaiting = false; // she plugged it in, or it is no longer low
            return;
        }
        // Screen off or quiet mode: the next screen-on or battery change tries again.
        if (!isScreenOn(app) || AbueloStore.isTemporaryQuietActive(app)) return;
        if (!isQuietMoment()) {
            main.postDelayed(warningRetry, WARNING_RETRY_MS);
            return;
        }
        warningWaiting = false;
        VoiceSpeaker.speak(app, lowBatterySentence(app));
    }

    /** Nobody is talking: no call, no voice, no sheet, no medicine or notice screen in front. */
    private boolean isQuietMoment() {
        if (StatusCenter.callOnItsWay(app) || VoiceSpeaker.isSpeaking()) return false;
        Activity a = screens.resumed();
        if (a == null) return true;
        return !(a instanceof ReminderActivity) && !(a instanceof NoticeActivity) && Sheet.showing(a) == null;
    }

    // --- charger --------------------------------------------------------------------------------

    private void onPlugged() {
        warningWaiting = false;
        main.removeCallbacks(warningRetry);
        main.removeCallbacks(plugDecision); // a bounce restarts the wait; the last contact decides
        main.postDelayed(plugDecision, PLUG_SETTLE_MS);
    }

    private void decidePlugged() {
        if (app == null || !StatusCenter.isCharging(app)) return; // the cable came out again
        long now = SystemClock.elapsedRealtime();
        if (lastPlugAnswerAt >= 0 && now - lastPlugAnswerAt < REPLUG_QUIET_MS) return; // loose cable
        // Quiet mode (church, doctor, the 1 h silence): no sentence and no photo frame, whose
        // screen would speak its own sentence and stay lit.
        if (AbueloStore.isTemporaryQuietActive(app)) return;
        if (startFrameIfIdle()) { // the photo screen says its own sentence
            lastPlugAnswerAt = now;
            return;
        }
        if (!isQuietMoment()) return;
        lastPlugAnswerAt = now;
        VoiceSpeaker.speak(app, app.getString(R.string.power_plugged));
    }

    /** Opens the photo frame only when she is resting on the home screen and nothing needs her. */
    private boolean startFrameIfIdle() {
        int hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        if (hour < FRAME_FROM_HOUR || hour >= FRAME_UNTIL_HOUR) return false;
        if (StatusCenter.callOnItsWay(app) || StatusCenter.hasPendingNotice(app) || StatusCenter.isFamilyMaintenance(app)) {
            return false;
        }
        if (ReminderScheduler.findContextualDueReminder(app) != null) return false; // medicine first
        Activity home = screens.resumed();
        // Home resumed means no screen of ours and no other app (WhatsApp, the bank) is in front.
        if (!(home instanceof HomeActivity) || home.isFinishing() || !home.hasWindowFocus()
                || Sheet.showing(home) != null) {
            return false;
        }
        try {
            home.startActivity(new Intent(home, PhotosActivity.class)
                    .putExtra(PhotosActivity.EXTRA_SLIDESHOW, true));
        } catch (RuntimeException e) {
            Log.w(TAG, "Photo frame not started", e);
            return false;
        }
        main.removeCallbacks(frameCurfew);
        main.postDelayed(frameCurfew, millisUntilHour(FRAME_UNTIL_HOUR));
        return true;
    }

    /** Lets a running photo frame's screen sleep as usual (unplugged, or the day window ended). */
    private void releaseFrameScreen() {
        main.removeCallbacks(frameCurfew);
        Activity photos = screens.photos();
        if (photos == null) return;
        Window w = photos.getWindow();
        if (w != null && (w.getAttributes().flags & WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) != 0) {
            w.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
    }

    private static long millisUntilHour(int hour) {
        Calendar now = Calendar.getInstance();
        Calendar end = (Calendar) now.clone();
        end.set(Calendar.HOUR_OF_DAY, hour);
        end.set(Calendar.MINUTE, 0);
        end.set(Calendar.SECOND, 0);
        end.set(Calendar.MILLISECOND, 0);
        return Math.max(0L, end.getTimeInMillis() - now.getTimeInMillis());
    }

    // --- helpers --------------------------------------------------------------------------------

    private static boolean isScreenOn(Context c) {
        PowerManager pm = (PowerManager) c.getSystemService(Context.POWER_SERVICE);
        return pm != null && pm.isInteractive();
    }

    private static String lowBatterySentence(Context c) {
        String name = firstName(AbueloStore.greetingName(c));
        return name.isEmpty() ? c.getString(R.string.power_low) : c.getString(R.string.power_low_named, name);
    }

    /** The first word of the profile name; empty for the placeholder name of an unset profile. */
    static String firstName(String full) {
        if (full == null) return "";
        String t = full.trim();
        int space = t.indexOf(' ');
        String first = space > 0 ? t.substring(0, space) : t;
        return AppText.get(R.string.elder_default).equalsIgnoreCase(first) ? "" : first;
    }

    /**
     * Which of this app's screens is in front (null when none is: screen off, another app, the
     * service started after the last resume) and the last photo screen still alive. The service
     * shares the screens' process, so it sees their lifecycle directly.
     */
    private static final class ResumedTracker implements Application.ActivityLifecycleCallbacks {
        private WeakReference<Activity> resumed = new WeakReference<>(null);
        private WeakReference<Activity> photos = new WeakReference<>(null);

        Activity resumed() {
            Activity a = resumed.get();
            return a == null || a.isFinishing() || a.isDestroyed() ? null : a;
        }

        Activity photos() {
            Activity a = photos.get();
            return a == null || a.isDestroyed() ? null : a;
        }

        @Override
        public void onActivityResumed(Activity a) {
            resumed = new WeakReference<>(a);
            if (a instanceof PhotosActivity) photos = new WeakReference<>(a);
        }

        @Override
        public void onActivityPaused(Activity a) {
            if (resumed.get() == a) resumed = new WeakReference<>(null);
        }

        @Override
        public void onActivityDestroyed(Activity a) {
            if (resumed.get() == a) resumed = new WeakReference<>(null);
            if (photos.get() == a) photos = new WeakReference<>(null);
        }

        @Override
        public void onActivityCreated(Activity a, Bundle saved) {
            // only resume and pause matter
        }

        @Override
        public void onActivityStarted(Activity a) {
            // only resume and pause matter
        }

        @Override
        public void onActivityStopped(Activity a) {
            // only resume and pause matter
        }

        @Override
        public void onActivitySaveInstanceState(Activity a, Bundle out) {
            // nothing to keep
        }
    }

    /**
     * Pure logic (no Android): which battery threshold was just crossed downwards without the
     * charger. Each threshold is announced once per crossing. Going back above it re-arms it: at
     * once while charging, but only after a REARM_MARGIN climb without the charger, so a gauge
     * that wobbles 20-21-20 does not repeat the warning. The first reading only sets the
     * baseline, so a restart of the service never repeats a warning.
     */
    static final class BatteryCrossing {
        static final int REARM_MARGIN = 5;
        private final int low;
        private final int critical;
        private int announcedTier = -1;

        BatteryCrossing(int low, int critical) {
            this.low = low;
            this.critical = critical;
        }

        /** 0 none, 1 low, 2 critical. */
        int tier(int pct) {
            if (pct <= critical) return 2;
            if (pct <= low) return 1;
            return 0;
        }

        /** Returns the tier to announce now (1 or 2), or 0 for nothing. */
        int update(int pct, boolean charging) {
            int tier = tier(pct);
            if (announcedTier < 0) {
                announcedTier = tier;
                return 0;
            }
            int rearm = charging ? tier : tier(pct - REARM_MARGIN);
            if (rearm < announcedTier) announcedTier = rearm;
            if (charging || tier <= announcedTier) return 0;
            announcedTier = tier;
            return tier;
        }
    }
}
