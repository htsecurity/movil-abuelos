package org.abueloos.os;

import android.app.NotificationManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;

/** Only called under RemoteStore.VOLUME_LOCK. Android's Do Not Disturb is never rewritten. */
final class ChurchSound {
    private static final String RESTORE = "restore_speaker";
    private ChurchSound() {}

    static boolean interrupted(Context c) {
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        return nm != null && nm.getCurrentInterruptionFilter() != NotificationManager.INTERRUPTION_FILTER_ALL;
    }

    /** Do not turn up headphones, a hearing aid or a Bluetooth route on departure. */
    static boolean external(AudioManager audio) {
        try {
            for (AudioDeviceInfo d : audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS)) {
                switch (d.getType()) {
                    case AudioDeviceInfo.TYPE_BLUETOOTH_A2DP:
                    case AudioDeviceInfo.TYPE_BLUETOOTH_SCO:
                    case AudioDeviceInfo.TYPE_BLE_HEADSET:
                    case AudioDeviceInfo.TYPE_BLE_SPEAKER:
                    case AudioDeviceInfo.TYPE_BLE_BROADCAST:
                    case AudioDeviceInfo.TYPE_HEARING_AID:
                    case AudioDeviceInfo.TYPE_WIRED_HEADPHONES:
                    case AudioDeviceInfo.TYPE_WIRED_HEADSET:
                    case AudioDeviceInfo.TYPE_USB_HEADSET:
                    case AudioDeviceInfo.TYPE_USB_DEVICE:
                    case AudioDeviceInfo.TYPE_USB_ACCESSORY:
                    case AudioDeviceInfo.TYPE_LINE_ANALOG:
                    case AudioDeviceInfo.TYPE_LINE_DIGITAL:
                    case AudioDeviceInfo.TYPE_AUX_LINE:
                        return true;
                    default: break;
                }
            }
            return false;
        } catch (RuntimeException unavailable) {
            return true;
        }
    }

    private static boolean volume(AudioManager audio, int stream, boolean up) {
        try {
            int target = up ? audio.getStreamMaxVolume(stream) : 0;
            if (audio.getStreamVolume(stream) != target) audio.setStreamVolume(stream, target, 0);
            return audio.getStreamVolume(stream) == target;
        } catch (RuntimeException unavailable) {
            return false;
        }
    }

    private static boolean ringer(AudioManager audio, int mode) {
        try {
            if (audio.getRingerMode() != mode) audio.setRingerMode(mode);
            return audio.getRingerMode() == mode;
        } catch (RuntimeException unavailable) {
            return false;
        }
    }

    /** True when the normal volume guard must wait. A later explicit family volume wins. */
    static boolean handle(Context c, AudioManager audio) {
        SharedPreferences p = ChurchQuiet.prefs(c);
        boolean dnd = interrupted(c);
        if (ChurchQuiet.active(c)) {
            if (!p.getBoolean(RESTORE, false)) p.edit().putBoolean(RESTORE, true).apply();
            // Vibrate suppresses ringing without entering Android's Priority mode. Never
            // promote an existing full silence to vibrate. No change to alarms or call audio.
            if (!dnd && audio.getRingerMode() == AudioManager.RINGER_MODE_NORMAL)
                ringer(audio, AudioManager.RINGER_MODE_VIBRATE);
            if (!external(audio)) volume(audio, AudioManager.STREAM_MUSIC, false);
            return true;
        }
        if (dnd) return true;
        if (!p.getBoolean(RESTORE, false) || AbueloStore.otherQuietActive(c)) return false;
        if (!ringer(audio, AudioManager.RINGER_MODE_NORMAL)) return true;
        if (external(audio) || audio.getMode() != AudioManager.MODE_NORMAL) return true;
        if (RemoteStore.volumeApplyPending(c) || (volume(audio, AudioManager.STREAM_RING, true)
                && volume(audio, AudioManager.STREAM_NOTIFICATION, true)
                && volume(audio, AudioManager.STREAM_MUSIC, true))) {
            p.edit().remove(RESTORE).apply();
        }
        return false;
    }
}
