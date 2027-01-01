package org.abueloos.os;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.role.RoleManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.telecom.TelecomManager;
import android.util.Log;
import android.provider.CallLog;
import android.telecom.Call;
import android.telecom.DisconnectCause;
import android.telecom.PhoneAccountHandle;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.WeakHashMap;

/** Helper to place direct phone calls without extra confirmation taps and request default Dialer role. */
public final class TelecomHelper {
    private static final String TAG = "AbueloTelecom";

    private TelecomHelper() {}

    @SuppressLint("MissingPermission")
    public static void placeDirectCall(Context c, String rawPhone) {
        if (rawPhone == null || rawPhone.trim().isEmpty()) return;
        String clean = rawPhone.replaceAll("[^0-9+]", "");
        if (clean.isEmpty()) return;
        StatusCenter.callPlaced();
        NoticeCenter.clearMissedCallsForNumber(c, clean);
        Uri uri = Uri.fromParts("tel", clean, null);
        try {
            TelecomManager tm = (TelecomManager) c.getSystemService(Context.TELECOM_SERVICE);
            if (tm != null) {
                tm.placeCall(uri, null);
                return;
            }
        } catch (RuntimeException e) {
            Log.w(TAG, "TelecomManager.placeCall fallback to ACTION_CALL", e);
        }
        try {
            Intent call = new Intent(Intent.ACTION_CALL, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            c.startActivity(call);
        } catch (RuntimeException e) {
            Intent dial = new Intent(Intent.ACTION_DIAL, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            c.startActivity(dial);
        }
    }

    // --- Back to the call -----------------------------------------------------------------------

    /** What backToCall would open now. */
    @SuppressLint("MissingPermission")
    static CallReturn.Way wayBack(Context c) {
        boolean ours = AbueloInCallService.currentCall() != null || InCallActivity.endCardBusy();
        try {
            TelecomManager tm = c.getSystemService(TelecomManager.class);
            boolean inCall = !ours && tm != null && tm.isInCall();
            boolean simCall = inCall && tm.isInManagedCall();
            return CallReturn.way(ours, inCall, simCall, inCall && !simCall ? callApp(c, tm) : null);
        } catch (RuntimeException e) {
            Log.w(TAG, "calls unreadable: " + e.getClass().getSimpleName());
            return CallReturn.Way.OURS;
        }
    }

    /** The app a call that is not a SIM call belongs to, or null when there is more than one it could be. */
    @SuppressLint("MissingPermission")
    private static String callApp(Context c, TelecomManager tm) {
        Set<String> apps = new HashSet<>();
        for (PhoneAccountHandle h : tm.getSelfManagedPhoneAccounts()) {
            String pkg = h.getComponentName().getPackageName();
            if (!pkg.equals(c.getPackageName()) && c.getPackageManager().getLaunchIntentForPackage(pkg) != null) apps.add(pkg);
        }
        return CallReturn.app(apps);
    }

    /** The keys that say she is in a call: they bring back whoever shows it, our screen or not. */
    @SuppressLint("MissingPermission")
    static void backToCall(Context c) {
        CallReturn.Way way = wayBack(c);
        try {
            TelecomManager tm = c.getSystemService(TelecomManager.class);
            if (way == CallReturn.Way.PHONE_APP) {
                tm.showInCallScreen(false);
                return;
            }
            if (way == CallReturn.Way.OTHER_APP) {
                String app = callApp(c, tm);
                Intent open = app == null ? null : c.getPackageManager().getLaunchIntentForPackage(app);
                if (open != null) {
                    c.startActivity(open);
                    return;
                }
            }
        } catch (RuntimeException e) {
            Log.w(TAG, "call could not be brought back: " + e.getClass().getSimpleName());
            way = CallReturn.Way.SAY;
        }
        if (way != CallReturn.Way.OURS) {
            VoiceSpeaker.speak(c, c.getString(R.string.home_call_elsewhere_spoken));
            return;
        }
        c.startActivity(new Intent(c, InCallActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT | Intent.FLAG_ACTIVITY_SINGLE_TOP));
    }

    public static Intent buildDefaultDialerRequestIntent(Context c) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            RoleManager rm = c.getSystemService(RoleManager.class);
            if (rm != null && rm.isRoleAvailable(RoleManager.ROLE_DIALER)
                    && !rm.isRoleHeld(RoleManager.ROLE_DIALER)) {
                return rm.createRequestRoleIntent(RoleManager.ROLE_DIALER);
            }
            return null;
        } else {
            TelecomManager tm = (TelecomManager) c.getSystemService(Context.TELECOM_SERVICE);
            if (tm != null && !c.getPackageName().equals(tm.getDefaultDialerPackage())) {
                return new Intent(TelecomManager.ACTION_CHANGE_DEFAULT_DIALER)
                        .putExtra(TelecomManager.EXTRA_CHANGE_DEFAULT_DIALER_PACKAGE_NAME, c.getPackageName());
            }
            return null;
        }
    }

    // --- Call facts for the call screen (G1) ----------------------------------------------------

    /** How a call ended, as the end card tells it. */
    public enum EndKind { LOCAL, REMOTE, NO_ANSWER, BUSY, FAILED }

    /** Emergency services: the call screen says «EMERGENCIAS» while one is active. */
    private static final Set<String> EMERGENCY = new HashSet<>(Arrays.asList("112", "061", "091"));
    /** Numbers that never get the unknown-caller card. */
    private static final Set<String> WARN_EXEMPT = new HashSet<>(Arrays.asList("112", "061", "091", "062", "016"));
    private static final long DIALLED_LOOKBACK_MS = 90L * 24 * 60 * 60 * 1000;
    private static final int LOCAL_DIGITS = 9;
    private static final int DIALLED_ROWS_MAX = 5;
    /** Below API 29: calls whose first state was RINGING (recorded by AbueloInCallService.onCallAdded). */
    private static final Set<Call> FIRST_RINGING = Collections.newSetFromMap(new WeakHashMap<>());

    /** Records the first state of a call for isIncoming on Android 9 (no getCallDirection there). */
    static void noteCallAdded(Call call) {
        if (call == null) return;
        synchronized (FIRST_RINGING) {
            if (call.getState() == Call.STATE_RINGING) FIRST_RINGING.add(call);
        }
    }

    /** True for a call someone made to her, false for one she placed. */
    public static boolean isIncoming(Call call) {
        if (call == null) return false;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            Call.Details d = call.getDetails();
            return d != null && d.getCallDirection() == Call.Details.DIRECTION_INCOMING;
        }
        synchronized (FIRST_RINGING) {
            return FIRST_RINGING.contains(call);
        }
    }

    public static boolean isEmergencyNumber(String number) {
        return EMERGENCY.contains(digitsOf(number));
    }

    public static boolean isWarnExempt(String number) {
        return WARN_EXEMPT.contains(digitsOf(number));
    }

    /** A number from outside Spain: starts with + or 00 and not with the Spanish 34 prefix. */
    public static boolean isInternational(String number) {
        if (number == null) return false;
        String t = number.trim();
        String d = digitsOf(t);
        if (t.startsWith("+")) return !d.startsWith("34");
        return d.startsWith("00") && !d.startsWith("0034");
    }

    /**
     * True when she called this number herself in the last 90 days (outgoing call log). The query
     * keeps only rows ending in the same 9 digits (this phone logs the digits it dialled, unformatted),
     * at most a few, so it stays short on the main thread; a miss only means the card shows.
     */
    public static boolean dialledBefore(Context c, String number) {
        String tail = lastDigits(number);
        if (tail.length() < LOCAL_DIGITS) return false;
        if (c.checkSelfPermission(Manifest.permission.READ_CALL_LOG) != PackageManager.PERMISSION_GRANTED) {
            return false;
        }
        String[] cols = {CallLog.Calls.NUMBER};
        String where = CallLog.Calls.TYPE + "=? AND " + CallLog.Calls.DATE + ">? AND "
                + CallLog.Calls.NUMBER + " LIKE ?";
        String[] args = {String.valueOf(CallLog.Calls.OUTGOING_TYPE),
                String.valueOf(System.currentTimeMillis() - DIALLED_LOOKBACK_MS), "%" + tail};
        Uri uri = CallLog.Calls.CONTENT_URI.buildUpon()
                .appendQueryParameter(CallLog.Calls.LIMIT_PARAM_KEY, String.valueOf(DIALLED_ROWS_MAX)).build();
        try (Cursor cur = c.getContentResolver().query(uri, cols, where, args, CallLog.Calls.DATE + " DESC")) {
            if (cur == null) return false;
            while (cur.moveToNext()) {
                if (tail.equals(lastDigits(cur.getString(0)))) return true;
            }
        } catch (RuntimeException e) {
            Log.w(TAG, "call log unavailable", e);
        }
        return false;
    }

    /**
     * Dual SIM set to «ask every time»: Telecom waits for the dialler to pick a SIM, and she has no
     * chooser, so the call would stay at «LLAMANDO A» forever. Pick the first SIM Telecom offers.
     */
    @SuppressLint("MissingPermission")
    @SuppressWarnings("deprecation")
    static void chooseAccountIfAsked(Context c, Call call) {
        if (call == null || call.getState() != Call.STATE_SELECT_PHONE_ACCOUNT) return;
        PhoneAccountHandle pick = null;
        Call.Details d = call.getDetails();
        android.os.Bundle extras = d != null ? d.getIntentExtras() : null;
        if (extras != null) {
            ArrayList<PhoneAccountHandle> offered = extras.getParcelableArrayList(Call.AVAILABLE_PHONE_ACCOUNTS);
            if (offered != null && !offered.isEmpty()) pick = offered.get(0);
        }
        if (pick == null) {
            try {
                TelecomManager tm = c.getSystemService(TelecomManager.class);
                List<PhoneAccountHandle> all = tm != null ? tm.getCallCapablePhoneAccounts() : null;
                if (all != null && !all.isEmpty()) pick = all.get(0);
            } catch (RuntimeException e) {
                Log.w(TAG, "no SIM list for account selection", e);
            }
        }
        if (pick == null) {
            Log.w(TAG, "call waits for a SIM and none could be chosen");
            return;
        }
        Log.i(TAG, "SIM chosen for a call that asked for one");
        call.phoneAccountSelected(pick, false);
    }

    /**
     * Which end card a finished call gets, from its DisconnectCause code, its direction and whether
     * it was ever connected. An unanswered incoming call is «ha colgado» (the caller gave up) or
     * «terminada» (she said no); an unanswered outgoing one is «no contesta», «comunica» or «no se
     * ha podido llamar».
     */
    public static EndKind endKind(int causeCode, boolean incoming, boolean connected) {
        boolean byHer = causeCode == DisconnectCause.LOCAL || causeCode == DisconnectCause.CANCELED;
        if (connected) return causeCode == DisconnectCause.REMOTE ? EndKind.REMOTE : EndKind.LOCAL;
        if (incoming) {
            boolean callerGaveUp = causeCode == DisconnectCause.MISSED || causeCode == DisconnectCause.REMOTE;
            return callerGaveUp ? EndKind.REMOTE : EndKind.LOCAL;
        }
        if (byHer) return EndKind.LOCAL;
        switch (causeCode) {
            case DisconnectCause.BUSY:
                return EndKind.BUSY;
            case DisconnectCause.REJECTED:
            case DisconnectCause.REMOTE:
            case DisconnectCause.MISSED:
            case DisconnectCause.OTHER:
                return EndKind.NO_ANSWER;
            case DisconnectCause.ANSWERED_ELSEWHERE:
            case DisconnectCause.CALL_PULLED:
                return EndKind.LOCAL;
            default:
                return EndKind.FAILED;
        }
    }

    /** Talking time as «2:15» or «1:02:15». */
    public static String formatElapsed(long ms) {
        long s = Math.max(0L, ms / 1000L);
        long h = s / 3600L;
        long m = (s % 3600L) / 60L;
        long sec = s % 60L;
        return h > 0 ? String.format(Locale.ROOT, "%d:%02d:%02d", h, m, sec)
                : String.format(Locale.ROOT, "%d:%02d", m, sec);
    }

    private static String digitsOf(String number) {
        return number == null ? "" : number.replaceAll("[^0-9]", "");
    }

    private static String lastDigits(String number) {
        String d = digitsOf(number);
        return d.length() > LOCAL_DIGITS ? d.substring(d.length() - LOCAL_DIGITS) : d;
    }
}
