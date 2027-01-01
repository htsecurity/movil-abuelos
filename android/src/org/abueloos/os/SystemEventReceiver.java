package org.abueloos.os;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * Starts AbueloCoreService on boot and after an update, triggers exact medication alarms and her
 * agenda's alarm, and re-arms both when the time or the time zone changes (a new zone, the
 * family setting the clock): their alarms are absolute instants for wall-clock times.
 * The charger photo frame is started by AbueloCoreService (PowerWatcher): since Android 8 a
 * manifest receiver no longer gets ACTION_POWER_CONNECTED.
 */
public final class SystemEventReceiver extends BroadcastReceiver {
    public static final String ACTION_MEDICATION_ALARM = "org.abueloos.os.ACTION_MEDICATION_ALARM";
    public static final String EXTRA_REMINDER_ID = "reminder_id";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || intent.getAction() == null) return;
        String action = intent.getAction();

        if (Intent.ACTION_BOOT_COMPLETED.equals(action)
                || Intent.ACTION_LOCKED_BOOT_COMPLETED.equals(action)
                || Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)) {
            // At boot her home screen may be opening on this same thread: the service waits for it.
            AbueloCoreService.startWhenFree(context, goAsync()::finish);
            ReminderScheduler.rescheduleAll(context);
            EventScheduler.rescheduleAll(context);
            if (Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)) backHome(context);
        } else if (Intent.ACTION_TIME_CHANGED.equals(action) || Intent.ACTION_TIMEZONE_CHANGED.equals(action)) {
            onClockChanged(context);
        } else if (EventScheduler.ACTION_EVENT_ALARM.equals(action)) {
            EventScheduler.onAlarm(context);
        } else if (ACTION_MEDICATION_ALARM.equals(action)) {
            String id = intent.getStringExtra(EXTRA_REMINDER_ID);
            AbueloStore.ReminderItem r = AbueloStore.findReminder(context, id);
            if (r == null) {
                // Deleted in AbueloOS Familia (or armed by an older build): never ring for it again.
                if (id != null) ReminderScheduler.cancel(context, id);
                return;
            }
            String day = ReminderScheduler.onAlarmFired(context, r);
            if (StatusCenter.callOnItsWay(context) || StatusCenter.helpKeysUp()) {
                // Never over a call or the countdown before one, not even for a moment: it rings once
                // the call screen is done, or once she has said NO LLAMAR. Nor over the key of 112, for a while.
                ReminderScheduler.deferForCall(context, r, true, day);
                return;
            }
            Intent ui = new Intent(context, ReminderActivity.class)
                    .putExtra(EXTRA_REMINDER_ID, id)
                    .putExtra(ReminderActivity.EXTRA_LOUD_ALARM, true)
                    .putExtra(ReminderActivity.EXTRA_DOSE_DAY, day)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            context.startActivity(ui);
        }
    }

    /** A new time or zone: the default zone is read again, then every alarm is armed again. */
    static void onClockChanged(Context context) {
        java.util.TimeZone.setDefault(null);
        ReminderScheduler.rescheduleAll(context);
        EventScheduler.rescheduleAll(context);
    }

    /**
     * An update kills the app, which ends the kiosk, so the PIN screen would come back. Bring
     * her home screen (showWhenLocked, it re-enters the kiosk) back at once. Allowed from the
     * background because the app is the Device Owner.
     */
    private static void backHome(Context context) {
        try {
            context.startActivity(new Intent(context, HomeActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP));
        } catch (RuntimeException ignored) {
            // not Device Owner (a test phone): the HOME key still brings it back
        }
    }
}
