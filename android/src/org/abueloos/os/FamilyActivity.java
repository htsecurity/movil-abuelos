package org.abueloos.os;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.AlertDialog;
import android.app.Dialog;
import android.app.KeyguardManager;
import android.content.ActivityNotFoundException;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.telephony.TelephonyManager;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.text.Collator;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;

/**
 * Panel de la familia. A 4 s hold on the right of Home's band opens it. During a call it refuses
 * to open. With a secret number set, a gate asks for it first (4 digits, never spoken; 3 wrong
 * numbers lock it for 5 minutes, each later lock twice as long up to 24 hours); without one it
 * opens as before and offers to set one. The panel
 * itself is family-only (it scrolls): profile of this phone from the family's cloud, functions,
 * tests, the remote-control section and every installed app. Leaving it re-protects the phone.
 */
public class FamilyActivity extends Activity {
    private static final String TAG = "AbueloFamilyAdmin";
    private static final String STATE_UNLOCKED = "family_unlocked";
    private static final int DIALER_ROLE_REQUEST = 101;
    private static final int BROWSER_ROLE_REQUEST = 102;

    private static final float DIGIT_SP_REGULAR = 40f;
    private static final float DIGIT_SP_COMPACT = 36f;
    private static final float DIGIT_FLOOR_SP = 28f;
    private static final int DIGIT_PAD_VERTICAL_DP = 4;
    /** BORRAR and ENTRAR at display size Large (tiny): the label needs about 91 dp of a 105 dp key. */
    private static final int SIDE_KEY_TINY_PAD_DP = 4;
    /** The family types the number quickly («1122»): a shorter guard than the elder keys' 350 ms. */
    private static final long PIN_KEY_REPEAT_GUARD_MS = 200L;
    /** Bottom row: BORRAR and ENTRAR need about 115 dp at 360 (22 sp + padding); «0» keeps over 64. */
    private static final float SIDE_KEY_WEIGHT = 3f;
    private static final float ZERO_KEY_WEIGHT = 2f;
    private static final float INSTRUCTION_FLOOR_SP = 22f;
    private static final int DOT_DP = 28;
    private static final int DOT_GAP_DP = 24;
    private static final int DOT_ROW_REGULAR_DP = 48;
    private static final int DOT_ROW_COMPACT_DP = 44;
    /** While the gate is locked it redraws at least this often, so the minutes count down. */
    private static final long LOCK_TICK_MS = 15_000L;
    /** A screen the panel opened (test reminder, dialer role) kept away longer than this: ask again. */
    private static final long IN_APP_TRIP_MAX_MS = 2 * 60_000L;

    private static final int PANEL_GAP_DP = FamilyPanelViews.GAP_DP;
    private static final int APP_ICON_DP = 40;

    private static final String DEMO_MISSED_CALL_NUMBER = "600000001";

    private enum Mode { ENTER, CREATE, CONFIRM }

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final StringBuilder typed = new StringBuilder();
    private final Runnable lockTick = this::refreshGate;
    private Mode mode = Mode.ENTER;
    private String firstPin = "";
    private boolean unlocked = false;
    /** The panel was shown: leaving the screen for good re-protects the phone. */
    private boolean panelShown = false;
    private boolean shielded = false;
    /** Something the panel opened will come back here (a test screen, a dialog, an external app). */
    private boolean expectingReturn = false;
    private boolean openedExternal = false;
    /** elapsedRealtime when the panel opened one of its own screens (0 = none on the way). */
    private long inAppTripSinceMs = 0L;
    /** The phone's own lock screen was up when the trip began (the panel shown over it). */
    private boolean keyguardAtDeparture = false;

    private TextView instruction;
    private LinearLayout dots;
    private final List<Key> pinKeys = new ArrayList<>();

    /** Every dialog the panel opened: closed when the panel locks again, so none survives the gate. */
    private final List<Dialog> dialogs = new ArrayList<>();
    private boolean resumed = false;
    private boolean guardRegistered = false;
    /** Screen off or a call (also while a screen the panel opened is in front): lock again. */
    private final BroadcastReceiver guard = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            String action = intent == null ? null : intent.getAction();
            if (TelephonyManager.ACTION_PHONE_STATE_CHANGED.equals(action)
                    && TelephonyManager.EXTRA_STATE_IDLE.equals(intent.getStringExtra(TelephonyManager.EXTRA_STATE))) {
                return;
            }
            relock();
            dismissDialogs();
            if (resumed && !unlocked && !isFinishing()) render();
        }
    };

    private List<FamilySyncClient.Profile> profiles;
    private boolean showAllProfiles = false;
    private int profileRequest = 0;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (StatusCenter.isInCall(this)) {
            // A direct answer to her own hold: plain speak(), never held for after the call (D22).
            VoiceSpeaker.speak(this, getString(R.string.family_in_call));
            finish();
            return;
        }
        // A recreation (Display size changed in Settings) keeps the panel open only inside the
        // 15-minute window the panel itself opened; otherwise the gate asks again.
        unlocked = !AbueloStore.hasFamilyPin(this) || (state != null && state.getBoolean(STATE_UNLOCKED, false)
                && AbueloStore.isMaintenanceModeActive(this));
        Ui.onBack(this, this::onBackAction);
        registerGuard();
        render();
    }

    private void registerGuard() {
        IntentFilter f = new IntentFilter(Intent.ACTION_SCREEN_OFF);
        f.addAction(TelephonyManager.ACTION_PHONE_STATE_CHANGED);
        try {
            // System broadcasts still arrive with NOT_EXPORTED; other apps cannot fake them.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(guard, f, Context.RECEIVER_NOT_EXPORTED);
            } else {
                registerReceiver(guard, f);
            }
            guardRegistered = true;
        } catch (RuntimeException e) {
            Log.w(TAG, "could not watch screen and call state", e);
        }
    }

    /** Shows a dialog of the panel and keeps it until it closes (FamilyActivity and RemoteFamilyPanel). */
    void showTracked(Dialog d) {
        dialogs.add(d);
        d.setOnDismissListener(x -> dialogs.remove(d));
        d.show();
    }

    /** A dialog's confirm button acts only while the panel is open (never through the gate). */
    boolean panelOpen() {
        return unlocked && !gateShowing() && !isFinishing() && !isDestroyed();
    }

    private void dismissDialogs() {
        for (Dialog d : new ArrayList<>(dialogs)) {
            try {
                d.dismiss();
            } catch (RuntimeException e) {
                Log.w(TAG, "dialog already gone", e);
            }
        }
        dialogs.clear();
    }

    /** During a call the panel closes at once and says why (also when it comes back after a screen it opened). */
    private boolean refuseInCall() {
        if (!StatusCenter.isInCall(this)) return false;
        relock();
        dismissDialogs();
        VoiceSpeaker.speak(this, getString(R.string.family_in_call));
        Ui.goHome(this);
        return true;
    }

    @Override
    public void onBackPressed() {
        Ui.dispatchBack(this);
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putBoolean(STATE_UNLOCKED, unlocked);
    }

    @Override
    protected void onRestart() {
        super.onRestart();
        if (refuseInCall()) return;
        // Back from Settings or another app after the 15-minute window closed: ask again.
        if (openedExternal && !AbueloStore.isMaintenanceModeActive(this)) relock();
        relockAfterTrip();
        openedExternal = false;
        expectingReturn = false;
        render();
    }

    /** Opens one of the panel's own screens; coming back within IN_APP_TRIP_MAX_MS keeps the panel open. */
    private void beginInAppTrip() {
        expectingReturn = true;
        inAppTripSinceMs = SystemClock.elapsedRealtime();
        keyguardAtDeparture = keyguardLocked();
    }

    private boolean keyguardLocked() {
        KeyguardManager km = getSystemService(KeyguardManager.class);
        return km != null && km.isKeyguardLocked();
    }

    /**
     * Back in front after a trip: ask for the number again when a screen of the panel kept it away
     * too long (someone may have walked off with the phone in her hands), or when the phone's own
     * lock screen came up while away. Screen off and calls already locked it while away (guard).
     */
    private void relockAfterTrip() {
        boolean tooLong = inAppTripSinceMs > 0L
                && SystemClock.elapsedRealtime() - inAppTripSinceMs > IN_APP_TRIP_MAX_MS;
        inAppTripSinceMs = 0L;
        boolean keyguard = keyguardLocked();
        boolean atDeparture = keyguardAtDeparture;
        keyguardAtDeparture = false;
        if (!FamilyRules.relockOnReturn(tooLong, keyguard, atDeparture)) return;
        if (unlocked) Log.i(TAG, "panel locked again on return: " + (tooLong ? "trip too long" : "keyguard"));
        relock();
        dismissDialogs();
    }

    @Override
    protected void onStop() {
        super.onStop();
        // Screen off, Home key, a call: nobody may find the panel open afterwards.
        if (!expectingReturn && !isFinishing()) {
            relock();
            dismissDialogs();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        // Locked again while paused (screen off) during «new number»: back to the normal gate.
        if (!unlocked && gateShowing() && mode != Mode.ENTER) renderGate(Mode.ENTER);
        // The lock countdown stops in onPause: start it again (and redraw the minutes left).
        if (gateShowing()) refreshGate();
    }

    @Override
    protected void onPause() {
        super.onPause();
        resumed = false;
        handler.removeCallbacks(lockTick);
        // Opening Settings or an app re-applies the kiosk policy, and the system then brings Home
        // back over this panel (it finishes): that is the family's 15-minute window starting, not
        // the family leaving. Home's shield bar, screen off and the timer close that window.
        if (isFinishing() && panelShown && !openedExternal) shieldPhone();
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        profileRequest++;
        dismissDialogs();
        if (guardRegistered) {
            try {
                unregisterReceiver(guard);
            } catch (IllegalArgumentException ignored) {
                // Already unregistered.
            }
            guardRegistered = false;
        }
        super.onDestroy();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        expectingReturn = false;
        // The dialer-role dialog may only pause the panel (no onRestart): check the trip here too.
        relockAfterTrip();
        if (!unlocked) {
            render();
        } else if (requestCode == DIALER_ROLE_REQUEST || requestCode == BROWSER_ROLE_REQUEST) {
            renderPanel();
        }
    }

    private void relock() {
        if (AbueloStore.hasFamilyPin(this)) unlocked = false;
    }

    private void render() {
        if (unlocked) {
            renderPanel();
        } else {
            renderGate(Mode.ENTER);
        }
    }

    /** Back on the gate leaves; while choosing a new number it returns to the panel. */
    private void onBackAction() {
        if (gateShowing() && unlocked && (mode == Mode.CREATE || mode == Mode.CONFIRM)) {
            renderPanel();
            return;
        }
        Ui.goHome(this);
    }

    private boolean gateShowing() {
        return instruction != null;
    }

    // =============================================================================================
    // Gate: the secret number
    // =============================================================================================

    private void renderGate(Mode m) {
        mode = m;
        typed.setLength(0);
        if (m != Mode.CONFIRM) firstPin = "";
        pinKeys.clear();
        LinearLayout content = Ui.screen(this, getString(R.string.family_screen_title), false);
        int gap = Ui.gapPx(this);

        instruction = Ui.autoText(this, "", Ui.Type.BODY, R.color.ink, 1, INSTRUCTION_FLOOR_SP);
        instruction.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        instruction.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        content.addView(instruction, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                Ui.dp(this, DOT_ROW_REGULAR_DP, DOT_ROW_COMPACT_DP)));

        dots = buildDots();
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                Ui.dp(this, DOT_ROW_REGULAR_DP, DOT_ROW_COMPACT_DP));
        dlp.topMargin = gap;
        content.addView(dots, dlp);

        LinearLayout.LayoutParams klp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
        klp.topMargin = gap;
        content.addView(buildPinPad(gap), klp);

        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        hlp.topMargin = gap;
        content.addView(Ui.buildHomeButton(this), hlp);
        refreshGate();
    }

    private LinearLayout buildDots() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER);
        row.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        int size = Ui.dp(this, DOT_DP);
        for (int i = 0; i < FamilyRules.PIN_LENGTH; i++) {
            View dot = new View(this);
            dot.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(size, size);
            if (i > 0) lp.setMarginStart(Ui.dp(this, DOT_GAP_DP));
            row.addView(dot, lp);
        }
        return row;
    }

    /** 1-9 in three rows, then BORRAR, 0 and ENTRAR. Digits are never spoken: the number is secret. */
    private LinearLayout buildPinPad(int gap) {
        LinearLayout pad = new LinearLayout(this);
        pad.setOrientation(LinearLayout.VERTICAL);
        float digitSp = Ui.isTiny(this) ? DIGIT_FLOOR_SP : Ui.isCompact(this) ? DIGIT_SP_COMPACT : DIGIT_SP_REGULAR;
        for (int r = 0; r < 3; r++) {
            LinearLayout row = newPadRow(pad, r > 0 ? gap : 0);
            for (int col = 0; col < 3; col++) {
                addPadKey(row, digitKey(String.valueOf(r * 3 + col + 1), digitSp), 1f, col > 0 ? gap : 0);
            }
        }
        LinearLayout last = newPadRow(pad, gap);
        Key delete = Ui.key(this, Key.Kind.NEUTRAL, Key.Size.HALF, 0, getString(R.string.family_pin_delete), null,
                this::deleteLast);
        delete.setRepeatGuardMs(PIN_KEY_REPEAT_GUARD_MS);
        delete.setLabelSize(26, 18);
        delete.setTyped();
        narrowSidePadding(delete);
        addPadKey(last, delete, SIDE_KEY_WEIGHT, 0);
        addPadKey(last, digitKey("0", digitSp), ZERO_KEY_WEIGHT, gap);
        Key ok = Ui.key(this, Key.Kind.GO, Key.Size.HALF, 0, getString(R.string.family_pin_ok), null, this::submit);
        narrowSidePadding(ok);
        addPadKey(last, ok, SIDE_KEY_WEIGHT, gap);
        return pad;
    }

    /** At display size Large BORRAR and ENTRAR fit at 22 sp only with narrower side padding. */
    private void narrowSidePadding(Key k) {
        if (!Ui.isTiny(this)) return;
        int side = Ui.dp(this, SIDE_KEY_TINY_PAD_DP);
        k.setPadding(side, k.getPaddingTop(), side, k.getPaddingBottom());
    }

    private LinearLayout newPadRow(LinearLayout pad, int topMargin) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
        rlp.topMargin = topMargin;
        pad.addView(row, rlp);
        return row;
    }

    private void addPadKey(LinearLayout row, Key k, float weight, int startMargin) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, weight);
        lp.setMarginStart(startMargin);
        row.addView(k, lp);
        pinKeys.add(k);
    }

    private Key digitKey(String digit, float digitSp) {
        Key k = Ui.key(this, Key.Kind.NEUTRAL, Key.Size.HALF, 0, digit, null, () -> pressDigit(digit));
        k.setLabelSize(digitSp, DIGIT_FLOOR_SP);
        int v = Ui.dp(this, DIGIT_PAD_VERTICAL_DP);
        k.setPadding(k.getPaddingLeft(), v, k.getPaddingRight(), v + Ui.dp(this, Ui.LIP_DP));
        k.setRepeatGuardMs(PIN_KEY_REPEAT_GUARD_MS);
        k.setTyped();
        return k;
    }

    private void pressDigit(String digit) {
        if (typed.length() >= FamilyRules.PIN_LENGTH) return;
        typed.append(digit);
        refreshDots();
    }

    private void deleteLast() {
        if (typed.length() == 0) return;
        typed.deleteCharAt(typed.length() - 1);
        refreshDots();
    }

    /** What is left of the gate's lock now (0 when it is open). */
    private long lockLeftMs() {
        return AbueloStore.familyPinLock(this).leftMs(SystemClock.elapsedRealtime());
    }

    /** «Espera 20 minutos», «Espera 1 hora», «Espera 1 hora y 20 minutos»: the real time left, rounded up. */
    private String waitText(long leftMs) {
        FamilyRules.Wait w = FamilyRules.waitFor(leftMs);
        android.content.res.Resources r = getResources();
        if (w.hours == 0) return r.getQuantityString(R.plurals.family_pin_locked_wait, w.minutes, w.minutes);
        if (w.minutes == 0) return r.getQuantityString(R.plurals.family_pin_locked_wait_hours, w.hours, w.hours);
        return getString(R.string.family_pin_locked_wait_hours_minutes,
                r.getQuantityString(R.plurals.family_pin_hours, w.hours, w.hours),
                r.getQuantityString(R.plurals.family_pin_minutes, w.minutes, w.minutes));
    }

    private void refreshGate() {
        handler.removeCallbacks(lockTick);
        if (instruction == null) return;
        long left = lockLeftMs();
        boolean locked = mode == Mode.ENTER && left > 0;
        if (locked) {
            String wait = waitText(left);
            instruction.setText(wait);
            String why = getString(R.string.family_pin_locked_keys, wait);
            for (Key k : pinKeys) k.setUnavailable(why);
            handler.postDelayed(lockTick, Math.min(LOCK_TICK_MS, left + 1L));
        } else {
            instruction.setText(mode == Mode.CREATE ? R.string.family_pin_new
                    : mode == Mode.CONFIRM ? R.string.family_pin_repeat : R.string.family_pin_enter);
            for (Key k : pinKeys) if (k.isUnavailable()) k.setAvailable();
        }
        refreshDots();
    }

    private void refreshDots() {
        if (dots == null) return;
        int ink = getColor(R.color.ink);
        for (int i = 0; i < dots.getChildCount(); i++) {
            GradientDrawable d = new GradientDrawable();
            d.setShape(GradientDrawable.OVAL);
            d.setColor(i < typed.length() ? ink : getColor(R.color.surface));
            d.setStroke(Ui.dp(this, Ui.EDGE_DP), ink);
            dots.getChildAt(i).setBackground(d);
        }
        Ui.setDescription(dots, getString(R.string.family_pin_dots_description, typed.length()));
    }

    private void submit() {
        if (typed.length() < FamilyRules.PIN_LENGTH) {
            VoiceSpeaker.speak(this, getString(R.string.family_pin_missing));
            return;
        }
        String pin = typed.toString();
        typed.setLength(0);
        switch (mode) {
            case CREATE:
                firstPin = pin;
                mode = Mode.CONFIRM;
                refreshGate();
                return;
            case CONFIRM:
                confirmNewPin(pin);
                return;
            default:
                checkPin(pin);
        }
    }

    private void checkPin(String pin) {
        // The keys are greyed out while locked; a number that still arrives is not even checked.
        if (lockLeftMs() > 0) {
            refreshGate();
            return;
        }
        if (AbueloStore.familyPinMatches(this, pin)) {
            AbueloStore.recordRightFamilyPin(this);
            unlocked = true;
            renderPanel();
            return;
        }
        FamilyRules.WrongPin w = AbueloStore.recordWrongFamilyPin(this);
        refreshGate();
        if (w.locked()) {
            Log.w(TAG, "family gate locked after " + FamilyRules.MAX_WRONG_PINS + " wrong numbers, round "
                    + w.rounds + ", " + (w.lock.durationMs / 60_000L) + " min");
            Sheet.message(this, R.drawable.ic_lock, null,
                    getString(R.string.family_pin_locked_spoken, waitText(w.lock.durationMs)));
        } else {
            Sheet.message(this, R.drawable.ic_error, null, getString(R.string.family_pin_wrong));
        }
    }

    private void confirmNewPin(String pin) {
        // Only an open panel (or a phone with no number yet) may set a new one.
        if (!unlocked && AbueloStore.hasFamilyPin(this)) {
            renderGate(Mode.ENTER);
            return;
        }
        if (!pin.equals(firstPin) || !AbueloStore.setFamilyPin(this, pin)) {
            firstPin = "";
            mode = Mode.CREATE;
            refreshGate();
            Sheet.message(this, R.drawable.ic_error, null, getString(R.string.family_pin_mismatch));
            return;
        }
        firstPin = "";
        unlocked = true;
        Sheet.confirm(this, R.drawable.ic_check, getString(R.string.family_pin_saved_title),
                getString(R.string.family_pin_saved_sentence), Ui.CONFIRM_SHEET_MS, this::render);
    }

    // =============================================================================================
    // Panel (family-only, scrolls)
    // =============================================================================================

    private void renderPanel() {
        instruction = null;
        dots = null;
        pinKeys.clear();
        handler.removeCallbacks(lockTick);
        panelShown = true;
        LinearLayout content = Ui.screen(this, getString(R.string.family_screen_title), false);

        ScrollView scroll = new ScrollView(this);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(col, new ScrollView.LayoutParams(ScrollView.LayoutParams.MATCH_PARENT,
                ScrollView.LayoutParams.WRAP_CONTENT));
        content.addView(scroll, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        addStatus(col);
        addSecretNumber(col);
        if(AbueloDeviceAdminReceiver.isDeviceOwner(this))addWakeOption(col);
        addProfiles(col);
        LocationPanel.add(this, col);
        LocationPanel.addChurches(this, col);
        addFunctions(col);
        RemoteFamilyPanel.add(this, col, this::renderPanel);
        col.addView(FamilyPanelViews.sectionHeader(this, getString(R.string.family_all_apps)));
        for (ResolveInfo app : launchableApps()) addAppRow(col, app);

        // The standard home key, outside the scroll; leaving this way re-protects the phone (onPause).
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        hlp.topMargin = Ui.gapPx(this);
        content.addView(Ui.buildHomeButton(this), hlp);
    }

    /** For LocationPanel: draws the panel again, unless the gate came back meanwhile. */
    void refreshPanel() {
        if (panelOpen()) renderPanel();
    }

    /** For LocationPanel: opens a page of Android Settings under the panel's own guards. */
    void openSettings(Intent i) {
        open(i);
    }

    /** For LocationPanel: Android's own permission question, which counts as a trip away from the panel. */
    void askPermission(int request, String... permissions) {
        beginInAppTrip();
        requestPermissions(permissions, request);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        expectingReturn = false;
        relockAfterTrip();
        AbueloCoreService.requestSyncNow(this);
        render();
    }

    private void addStatus(LinearLayout col) {
        boolean owner = AbueloDeviceAdminReceiver.isDeviceOwner(this);
        boolean maint = AbueloStore.isMaintenanceModeActive(this);
        StringBuilder s = new StringBuilder(getString(!owner ? R.string.family_status_unprotected
                : maint ? R.string.family_status_maintenance : R.string.family_status_protected));
        s.append('\n').append(getString(R.string.family_status_profile, AbueloStore.elderName(this)));
        if (AbueloStore.isDemoProfile(this)) s.append('\n').append(getString(R.string.family_status_demo));
        col.addView(card(s, R.color.info_bg, R.color.info_ink), panelParams(0));
        if (Ui.isTiny(this)) {
            col.addView(card(getString(R.string.family_tiny_warning), R.color.attention_bg, R.color.attention_ink),
                    panelParams(PANEL_GAP_DP));
        }
    }

    private void addWakeOption(LinearLayout col) {
        if(!AbueloDeviceAdminReceiver.canWakeDirectly(this)){
            col.addView(FamilyPanelViews.paragraph(this,AppText.get(R.string.direct_locked)));
            return;
        }
        if(!AbueloStore.hasFamilyPin(this)){
            col.addView(FamilyPanelViews.paragraph(this,AppText.get(R.string.direct_needs_pin)));
            return;
        }
        boolean on=AbueloStore.directWake(this);
        addButton(col,on?AppText.get(R.string.direct_on):AppText.get(R.string.direct_off),()->{
            if(!panelOpen())return;
            LinearLayout body=HelpDesk.layout(this,on?AppText.get(R.string.direct_use_android):AppText.get(R.string.direct_enable));
            android.app.AlertDialog dialog=HelpDesk.dialog(this,body);
            body.addView(Lines.text(this,on?
                AppText.get(R.string.direct_swipe):
                AppText.get(R.string.direct_warning),18,0xff10263e));
            body.addView(Lines.button(this,AppText.get(R.string.cancel_action),0xff184b73,dialog::dismiss));
            body.addView(Lines.button(this,on?AppText.get(R.string.use_system_screen):AppText.get(R.string.direct_action),0xff006557,()->{
                if(!panelOpen()||!dialog.isShowing())return;
                dialog.dismiss();
                if(!AbueloDeviceAdminReceiver.applyWake(this,true,!on))toast(AppText.get(R.string.direct_failed));
                renderPanel();
            }));
            showTracked(dialog);
        });
    }

    private void addSecretNumber(LinearLayout col) {
        if (!AbueloStore.hasFamilyPin(this)) {
            col.addView(card(getString(R.string.family_no_pin_warning), R.color.attention_bg, R.color.attention_ink),
                    panelParams(PANEL_GAP_DP));
            addButton(col, getString(R.string.family_pin_set), () -> renderGate(Mode.CREATE));
            return;
        }
        addButton(col, getString(R.string.family_pin_change), () -> renderGate(Mode.CREATE));
        long last = AbueloStore.familyPinLastLockout(this);
        if (last > 0) {
            String when = new SimpleDateFormat("dd/MM HH:mm", Language.locale()).format(new Date(last));
            col.addView(FamilyPanelViews.paragraph(this, getString(R.string.family_pin_last_lockout, when)), panelParams(PANEL_GAP_DP));
        }
    }

    // ---- Profile of this phone, loaded from the family's cloud ----

    private void addProfiles(LinearLayout col) {
        col.addView(FamilyPanelViews.sectionHeader(this, getString(R.string.family_section_profile)));
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        col.addView(box, panelParams(0));
        if (AbueloStore.supabaseUrl(this).isEmpty() || AbueloStore.supabaseAnonKey(this).isEmpty()) {
            box.addView(FamilyPanelViews.paragraph(this, getString(R.string.family_status_no_cloud)));
            return;
        }
        if (profiles != null) {
            fillProfiles(box);
            return;
        }
        box.addView(FamilyPanelViews.paragraph(this, getString(R.string.family_profiles_loading)));
        final int request = ++profileRequest;
        final Context app = getApplicationContext();
        new Thread(() -> {
            List<FamilySyncClient.Profile> list = FamilySyncClient.listProfiles(app);
            runOnUiThread(() -> {
                // A fast answer can arrive before the window is attached: fill the box anyway (it is
                // still this panel's box unless a newer request started).
                if (request != profileRequest || isDestroyed()) return;
                profiles = list;
                fillProfiles(box);
            });
        }, "family-profiles").start();
    }

    private void fillProfiles(LinearLayout box) {
        box.removeAllViews();
        List<FamilySyncClient.Profile> list = profiles;
        if (list == null) {
            box.addView(FamilyPanelViews.paragraph(this, getString(R.string.family_profiles_error)));
            profiles = null; // try again on the next render
            return;
        }
        boolean demoOnly = AbueloStore.isDemoProfile(this) && !showAllProfiles;
        String current = AbueloStore.elderId(this);
        int hidden = 0;
        int shown = 0;
        for (FamilySyncClient.Profile p : list) {
            if (demoOnly && !p.demo) {
                hidden++;
                continue;
            }
            String label = p.id.equals(current) ? getString(R.string.family_profile_current, p.name) : p.name;
            addButton(box, label, () -> confirmProfile(p));
            shown++;
        }
        if (shown == 0) box.addView(FamilyPanelViews.paragraph(this, getString(R.string.family_profiles_none)));
        if (hidden > 0) {
            box.addView(FamilyPanelViews.paragraph(this, getString(R.string.family_profiles_demo_only)), panelParams(PANEL_GAP_DP));
            addButton(box, getString(R.string.family_profiles_show_all), () -> {
                showAllProfiles = true;
                fillProfiles(box);
            });
        }
    }

    private void confirmProfile(FamilySyncClient.Profile p) {
        if (p.id.equals(AbueloStore.elderId(this))) return;
        showTracked(new GuardedDialog(this)
                .setTitle(getString(R.string.family_profile_confirm_title, p.name))
                .setMessage(R.string.family_profile_confirm_body)
                .setPositiveButton(R.string.family_profile_confirm_yes, (d, w) -> {
                    if (!panelOpen()) return;
                    AbueloStore.chooseElder(this, p.id, p.name, p.demo);
                    AbueloCoreService.requestSyncNow(this);
                    toast(getString(R.string.family_profile_done, p.name));
                    renderPanel();
                })
                .setNegativeButton(R.string.family_cancel, null)
                .create());
    }

    // ---- Functions and tests ----

    private void addFunctions(LinearLayout col) {
        col.addView(FamilyPanelViews.sectionHeader(this, getString(R.string.family_section_functions)));
        addButton(col, getString(R.string.family_default_dialer), () -> {
            Intent req = TelecomHelper.buildDefaultDialerRequestIntent(this);
            if (req == null) {
                toast(getString(R.string.family_default_dialer_done));
                return;
            }
            beginInAppTrip();
            startActivityForResult(req, DIALER_ROLE_REQUEST);
        });

        boolean simple = AbueloStore.isTileEnabled(this, "plain_labels", false);
        addToggle(col, R.string.family_plain_labels, simple,
                () -> AbueloStore.setTileEnabled(this, "plain_labels", !simple));
        boolean bankOn = AbueloStore.isTileEnabled(this, "bank", false);
        addToggle(col, R.string.family_toggle_bank, bankOn, () -> AbueloStore.setTileEnabled(this, "bank", !bankOn));
        boolean radioOn = AbueloStore.isTileEnabled(this, "radio", true);
        addToggle(col, R.string.family_toggle_radio, radioOn, () -> AbueloStore.setTileEnabled(this, "radio", !radioOn));
        boolean internetOn = Tile.internetTileOn(this);
        TextView internet = addToggle(col, R.string.family_toggle_internet, internetOn,
                () -> AbueloStore.setTileEnabled(this, Tile.KEY_INTERNET, !internetOn));
        if (internetOn && !Tile.internetShown(this)) {
            // On, but the home grid is full of the family's own buttons: say so, never «sí» alone.
            internet.setText(getString(R.string.family_toggle_state, getString(R.string.family_toggle_internet),
                    getString(R.string.family_internet_no_room)));
        }
        addBrowserRole(col);
        addWhatsAppNotices(col);
        addButton(col, AppText.get(R.string.check_voice), () -> VoiceCheck.show(this));
        java.util.List<Tile> visible = Tile.homeTiles(this);
        for (Tile app : Tile.OPTIONAL_APPS) {
            if ((app.launchIntent(this) == null && !"youtube".equals(app.key))
                    || RemoteStore.hiddenPackages(this).contains(app.externalPackages[0])
                    || RemoteStore.buttonPackages(this).contains(app.externalPackages[0])) continue;
            boolean enabled = AbueloStore.isTileEnabled(this, app.key, true);
            int title = app.labelRes == R.string.tile_youtube ? R.string.family_toggle_youtube : R.string.family_toggle_maps;
            TextView toggle = addToggle(col, title, enabled,
                    () -> AbueloStore.setTileEnabled(this, app.key, !enabled));
            if (enabled && visible.stream().noneMatch(tile -> tile.key.equals(app.key))) {
                toggle.setText(getString(R.string.family_toggle_state, getString(title),
                        getString(R.string.family_internet_no_room)));
            }
        }
        boolean quietOn = AbueloStore.quietTimerActive(this);
        addToggle(col, R.string.family_toggle_quiet, quietOn, () -> {
            AbueloStore.setTemporaryQuietMinutes(this, quietOn ? 0 : 60);
            AbueloCoreService.enforceSafeState(this, "family_toggle");
        });

        addButton(col, getString(R.string.family_test_reminder), () -> {
            // Shows the screen with a sample medicine; it is not saved, armed or sent to the family.
            beginInAppTrip();
            startActivity(new Intent(this, ReminderActivity.class)
                    .putExtra(SystemEventReceiver.EXTRA_REMINDER_ID, "demo"));
        });
        addButton(col, getString(R.string.family_test_missed_call), () -> {
            List<AbueloStore.ContactItem> faces = AbueloStore.faceContacts(this);
            String phone = faces.isEmpty() ? DEMO_MISSED_CALL_NUMBER : faces.get(0).phone;
            long now = System.currentTimeMillis();
            AbueloStore.addFamilyTestNoticeTime(this, now);
            NoticeCenter.recordMissedCall(this, phone, now);
            lockAndExitForElder();
        });
        addButton(col, getString(R.string.family_test_sms), () -> {
            long now = System.currentTimeMillis();
            AbueloStore.addFamilyTestNoticeTime(this, now);
            NoticeCenter.onIncomingSms(this, getString(R.string.family_test_sms_sender),
                    getString(R.string.family_test_sms_body), now);
            lockAndExitForElder();
        });

        addButton(col, getString(R.string.family_open_settings), () -> open(new Intent(Settings.ACTION_SETTINGS)));
        addButton(col, getString(R.string.family_change_launcher), () -> open(new Intent(Settings.ACTION_HOME_SETTINGS)));
        if (AbueloDeviceAdminReceiver.isDeviceOwner(this)) {
            addButton(col, getString(R.string.family_release), this::confirmRelease);
        }
    }

    /**
     * «Abrir los enlaces en su navegador sencillo»: asks Android to make INTERNET the browser
     * (the BROWSER role, Android 10+) and shows whether it already is.
     */
    private void addBrowserRole(LinearLayout col) {
        boolean held = false;
        android.app.role.RoleManager rm = null;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            rm = getSystemService(android.app.role.RoleManager.class);
            held = rm != null && rm.isRoleHeld(android.app.role.RoleManager.ROLE_BROWSER);
        }
        final android.app.role.RoleManager roles = rm;
        final boolean isHeld = held;
        String label = getString(R.string.family_browser_role);
        TextView b = addButton(col, getString(R.string.family_toggle_state, label,
                getString(held ? R.string.family_yes : R.string.family_no)), () -> {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || roles == null
                    || !roles.isRoleAvailable(android.app.role.RoleManager.ROLE_BROWSER)) {
                toast(getString(R.string.family_browser_role_old));
                return;
            }
            if (isHeld) {
                toast(getString(R.string.family_browser_role_done));
                return;
            }
            try {
                beginInAppTrip();
                startActivityForResult(roles.createRequestRoleIntent(android.app.role.RoleManager.ROLE_BROWSER),
                        BROWSER_ROLE_REQUEST);
            } catch (ActivityNotFoundException | SecurityException e) {
                Log.w(TAG, "browser role request failed: " + e.getClass().getSimpleName());
                toast(getString(R.string.family_browser_role_old));
            }
        });
        Ui.setDescription(b, label);
        Ui.setState(b, getString(held ? R.string.kit_state_on : R.string.kit_state_off));
    }

    /**
     * «Avisar de los WhatsApp»: «sí» only when both the family's switch and Android's notification
     * access are on. Without the access it explains what to press and opens Android's screen for it.
     */
    private void addWhatsAppNotices(LinearLayout col) {
        if (!Tile.isInstalled(this, WhatsAppRules.PERSONAL) && !Tile.isInstalled(this, WhatsAppRules.BUSINESS)) return;
        boolean on = AbueloStore.whatsAppNotices(this) && WhatsAppListener.hasAccess(this);
        addToggle(col, R.string.family_toggle_whatsapp, on, () -> {
            AbueloStore.setWhatsAppNotices(this, !on);
            if (on || WhatsAppListener.hasAccess(this)) return;
            showTracked(new GuardedDialog(this)
                    .setTitle(R.string.family_whatsapp_access_title)
                    .setMessage(R.string.family_whatsapp_access_body)
                    .setPositiveButton(R.string.family_whatsapp_access_open, (d, w) -> {
                        if (panelOpen()) open(WhatsAppListener.settingsIntent(this));
                    })
                    .setNegativeButton(R.string.family_cancel, null)
                    .create());
        });
    }

    private TextView addToggle(LinearLayout col, int labelRes, boolean on, Runnable flip) {
        String label = getString(labelRes);
        TextView b = addButton(col, getString(R.string.family_toggle_state, label,
                getString(on ? R.string.family_yes : R.string.family_no)), () -> {
            flip.run();
            renderPanel();
        });
        Ui.setDescription(b, label);
        Ui.setState(b, getString(on ? R.string.kit_state_on : R.string.kit_state_off));
        return b;
    }

    /** «Liberar Device Owner» only after the family types LIBERAR. */
    private void confirmRelease() {
        EditText word = new EditText(this);
        word.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS);
        word.setSingleLine(true);
        word.setTypeface(Ui.font(this, Ui.WEIGHT_BOLD));
        word.setMinHeight(Ui.dp(this, Ui.MIN_TOUCH_DP));
        AlertDialog dialog = new GuardedDialog(this)
                .setTitle(R.string.family_release_prompt)
                .setView(word)
                .setPositiveButton(R.string.family_release_confirm, (d, w) -> {
                    if (panelOpen()) releaseOwner();
                })
                .setNegativeButton(R.string.family_cancel, null)
                .create();
        dialog.setOnShowListener(d -> {
            Button go = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
            go.setEnabled(false);
            word.addTextChangedListener(new TextWatcher() {
                @Override
                public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

                @Override
                public void onTextChanged(CharSequence s, int start, int before, int count) {}

                @Override
                public void afterTextChanged(Editable s) {
                    go.setEnabled(getString(R.string.family_release_word)
                            .equalsIgnoreCase(s.toString().trim()));
                }
            });
        });
        showTracked(dialog);
    }

    private void releaseOwner() {
        boolean ok = AbueloDeviceAdminReceiver.releaseDeviceOwner(this);
        toast(getString(ok ? R.string.family_release_done : R.string.family_release_failed));
        renderPanel();
    }

    private void lockAndExitForElder() {
        shieldPhone();
        toast(getString(R.string.family_shielded, AbueloStore.elderName(this)));
        Intent home = new Intent(this, HomeActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        startActivity(home);
        finish();
    }

    /** Ends the family's maintenance window and puts the kiosk back (once per exit). */
    private void shieldPhone() {
        if (shielded) return;
        shielded = true;
        AbueloDeviceAdminReceiver.setFamilyMaintenanceMode(this, false);
    }

    // ---- Every installed app ----

    private List<ResolveInfo> launchableApps() {
        PackageManager pm = getPackageManager();
        Intent main = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> apps = new ArrayList<>(pm.queryIntentActivities(main, 0));
        Collator byName = Collator.getInstance(Language.locale());
        apps.sort((a, b) -> byName.compare(a.loadLabel(pm).toString(), b.loadLabel(pm).toString()));
        return apps;
    }

    private void addAppRow(LinearLayout col, ResolveInfo app) {
        PackageManager pm = getPackageManager();
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(Ui.dp(this, Ui.MIN_TOUCH_DP));
        int pad = Ui.dp(this, FamilyPanelViews.PAD_DP);
        row.setPadding(pad, Ui.dp(this, 8), pad, Ui.dp(this, 8) + Ui.dp(this, Ui.LIP_DP));
        String label = app.loadLabel(pm).toString();

        ImageView icon = new ImageView(this);
        icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        icon.setImageDrawable(app.loadIcon(pm));
        row.addView(icon, new LinearLayout.LayoutParams(Ui.dp(this, APP_ICON_DP), Ui.dp(this, APP_ICON_DP)));
        TextView name = Ui.text(this, label, Ui.Type.CAPTION, R.color.ink);
        name.setPadding(Ui.dp(this, 12), 0, 0, 0);
        row.addView(name, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        row.setContentDescription(label);

        Intent launch = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                .setClassName(app.activityInfo.packageName, app.activityInfo.name);
        FamilyPanelViews.bindKey(row, () -> open(launch));
        col.addView(row, panelParams(PANEL_GAP_DP));
    }

    private void open(Intent i) {
        // Never leave the kiosk during a call (bank apps, Settings): a caller may be guiding her.
        if (refuseInCall()) return;
        AbueloDeviceAdminReceiver.setFamilyMaintenanceMode(this, true);
        expectingReturn = true;
        openedExternal = true;
        keyguardAtDeparture = keyguardLocked();
        try {
            ActivityManager am = getSystemService(ActivityManager.class);
            if (am != null && am.getLockTaskModeState() != ActivityManager.LOCK_TASK_MODE_NONE) {
                stopLockTask();
            }
        } catch (RuntimeException e) {
            Log.w(TAG, "could not leave lock task mode", e);
        }

        KeyguardManager km = getSystemService(KeyguardManager.class);
        if (km != null && km.isKeyguardLocked()) {
            km.requestDismissKeyguard(this, new KeyguardManager.KeyguardDismissCallback() {
                @Override
                public void onDismissSucceeded() {
                    launchExternalNow(i);
                }

                @Override
                public void onDismissCancelled() {
                    cancelExternal();
                }

                @Override
                public void onDismissError() {
                    cancelExternal();
                }
            });
            return;
        }
        launchExternalNow(i);
    }

    private void cancelExternal() {
        expectingReturn = false;
        openedExternal = false;
        AbueloDeviceAdminReceiver.setFamilyMaintenanceMode(this, false);
        renderPanel();
    }

    private void launchExternalNow(Intent i) {
        try {
            startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (ActivityNotFoundException | SecurityException e) {
            Log.w(TAG, "cannot open " + i, e);
            cancelExternal();
        }
    }

    private void toast(String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
    }

    // ---- Panel views (FamilyPanelViews) ----

    private TextView addButton(LinearLayout col, CharSequence label, Runnable action) {
        TextView b = FamilyPanelViews.button(this, label, action);
        col.addView(b, panelParams(PANEL_GAP_DP));
        return b;
    }

    private LinearLayout.LayoutParams panelParams(int topDp) {
        return FamilyPanelViews.params(this, topDp);
    }

    private TextView card(CharSequence text, int bgRes, int inkRes) {
        return FamilyPanelViews.card(this, text, bgRes, inkRes);
    }
}
