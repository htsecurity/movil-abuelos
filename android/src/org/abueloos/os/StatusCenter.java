package org.abueloos.os;

import android.app.admin.DevicePolicyManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.BatteryManager;
import android.os.SystemClock;
import android.telecom.TelecomManager;

/**
 * One answer to "what must she see first right now?", shared by the home status slot and the
 * title-bar takeover. Battery thresholds live only here.
 */
public final class StatusCenter {
    static boolean privateLock(Context c) {
        android.app.KeyguardManager k=c.getSystemService(android.app.KeyguardManager.class);
        return k==null || (k.isKeyguardSecure() && (k.isKeyguardLocked() || k.isDeviceLocked()));
    }

    /** Broadcast (package-local) whenever a call, notice or maintenance state changes. */
    public static final String ACTION_CHANGED = "org.abueloos.os.STATUS_CHANGED";

    public static final int BATTERY_LOW = 20;
    public static final int BATTERY_CRITICAL = 10;

    /** What the home status slot shows. */
    public enum Slot { CALL, NOTICE, MAINTENANCE, CALM }

    /** What the title bar of a sub-screen turns into. */
    public enum Takeover { CALL, NOTICE, BATTERY10, NONE }

    /** The call a countdown is about to place, or has just placed. */
    private static final CountdownRules.Mark CALL_AHEAD = new CountdownRules.Mark();
    /** The key of 112 is in front of her in PREGUNTAR. */
    private static final CountdownRules.Mark HELP_KEYS = new CountdownRules.Mark();
    /** «No he llamado»: written by the countdown that was cut, shown by Home. */
    static final CountdownRules.NotCalled NOT_CALLED = new CountdownRules.NotCalled();

    private StatusCenter() {}

    public static Slot current(Context c) {
        if (isInCall(c)) return Slot.CALL;
        if (hasPendingNotice(c)) return Slot.NOTICE;
        if (isFamilyMaintenance(c)) return Slot.MAINTENANCE;
        return Slot.CALM;
    }

    public static Takeover titleTakeover(Context c) {
        if (isInCall(c)) return Takeover.CALL;
        if (hasPendingNotice(c)) return Takeover.NOTICE;
        int pct = batteryPercent(c);
        if (pct >= 0 && pct <= BATTERY_CRITICAL && !isCharging(c)) return Takeover.BATTERY10;
        return Takeover.NONE;
    }

    @SuppressWarnings("MissingPermission")
    public static boolean isInCall(Context c) {
        try {
            TelecomManager tm = (TelecomManager) c.getSystemService(Context.TELECOM_SERVICE);
            return tm != null && tm.isInCall();
        } catch (RuntimeException e) {
            return false;
        }
    }

    /**
     * A call that is on or about to be: what opens or speaks by itself (a medicine alarm, a family
     * order, a video ring, the photo frame) asks this and not isInCall, or it would cancel URGENCIA
     * in the middle of its 3, 2, 1. What she touches herself, and what only shows a call, asks isInCall.
     * It leaves the mark alone: a call that waited for a SIM is in isInCall and out of it again.
     */
    static boolean callOnItsWay(Context c) {
        return isInCall(c) || callStarting();
    }

    /** Only the part Telecom may not know yet: a countdown is running, or its call was just placed. */
    static boolean callStarting() {
        return CALL_AHEAD.on(SystemClock.elapsedRealtime()) || AbueloInCallService.isConnecting();
    }

    /** maxMs: longer than this countdown can last, so its mark ends even if nothing else ends it. */
    static void countdownStarted(Object countdown, long maxMs) {
        NOT_CALLED.answered();
        CALL_AHEAD.countdownStarted(countdown, SystemClock.elapsedRealtime(), maxMs);
    }

    static void countdownEnded(Object countdown) {
        CALL_AHEAD.countdownEnded(countdown);
    }

    static void callPlaced() {
        NOT_CALLED.answered();
        CALL_AHEAD.placed(SystemClock.elapsedRealtime());
    }

    /**
     * The call has come and gone: a short one leaves no mark behind. Never while it is there: the
     * call screen gets it still CONNECTING, which isInCall does not count.
     */
    static void callArrived() {
        CALL_AHEAD.arrived();
    }

    /** PREGUNTAR has just put the key of 112 in front of her, or is back with it. */
    static void helpKeysShown(Object screen) {
        HELP_KEYS.countdownStarted(screen, SystemClock.elapsedRealtime(), CountdownRules.HELP_KEYS_MS);
    }

    static void helpKeysGone(Object screen) {
        HELP_KEYS.countdownEnded(screen);
    }

    /**
     * She may be on the floor, reaching for 112: a medicine that opened now would take the key from under
     * her finger, and leave SÍ there, and so would an app that the family opens. Only those ask this: a video
     * ring of the family may be the help.
     */
    static boolean helpKeysUp() {
        return HELP_KEYS.on(SystemClock.elapsedRealtime());
    }

    public static boolean hasPendingNotice(Context c) {
        try {
            return !NoticeCenter.pendingNotices(c).isEmpty();
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** The family has the phone in maintenance (same rule as the home banner: device owner only). */
    public static boolean isFamilyMaintenance(Context c) {
        if (!AbueloStore.isMaintenanceModeActive(c)) return false;
        DevicePolicyManager dpm = (DevicePolicyManager) c.getSystemService(Context.DEVICE_POLICY_SERVICE);
        return dpm != null && dpm.isDeviceOwnerApp(c.getPackageName());
    }

    /**
     * True while the call screen still has her attention: a call (or one on its way), its end card still owed or on
     * screen (3 s, or 8 s while PROBAR OTRA VEZ is offered), or the voice still talking (the
     * card's own sentence). Speech held during a call, the reminders that waited for the call and
     * the post-call reminder all wait for this, so none of them cuts the end card or its sentence.
     */
    public static boolean callScreenBusy(Context c) {
        return callOnItsWay(c) || InCallActivity.endCardBusy() || VoiceSpeaker.isSpeaking();
    }

    /** Battery level 0-100 from the sticky intent, or -1 when unknown. */
    public static int batteryPercent(Context c) {
        return batteryPercent(stickyBattery(c));
    }

    public static int batteryPercent(Intent status) {
        if (status == null) return -1;
        int level = status.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
        int scale = status.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
        if (level < 0 || scale <= 0) return -1;
        return Math.round(level * 100f / scale);
    }

    public static boolean isCharging(Context c) {
        return isCharging(stickyBattery(c));
    }

    public static boolean isCharging(Intent status) {
        return status != null && status.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0;
    }

    public static Intent stickyBattery(Context c) {
        try {
            return c.getApplicationContext().registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** Tells every open screen (title bars, home slot) to re-read the status. */
    public static void notifyChanged(Context c) {
        c.sendBroadcast(new Intent(ACTION_CHANGED).setPackage(c.getPackageName()));
    }
}
