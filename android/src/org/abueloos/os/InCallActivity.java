package org.abueloos.os;

import android.app.Activity;
import android.app.KeyguardManager;
import android.content.Intent;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.LayerDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.telecom.Call;
import android.telecom.DisconnectCause;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.Space;
import android.widget.TextView;

import java.lang.ref.WeakReference;
import java.util.Locale;

/**
 * The call screen (dark): ringing, calling, talking, on hold, the NÚMEROS keypad and the end card.
 * Two fixed slots for the whole call: slot A is CONTESTAR, then the inert CONECTANDO…, then the
 * harmless ALTAVOZ | NÚMEROS halves; slot B is NO CONTESTAR, then COLGAR. Answer and hang-up never
 * share a position, so a tremor's second tap on the answer area can never hang up.
 * Back does nothing while a call is live. An unknown incoming caller gets the «NO LO CONOCES»
 * card; the family's secret word itself is never printed.
 */
public final class InCallActivity extends Activity {
    private enum Phase { RINGING, ANSWERING, DIALING, ACTIVE, HOLDING, ENDED }

    private static final float STATUS_SP = 26f;
    private static final float STATUS_COMPACT_SP = 24f;
    private static final float STATUS_FLOOR_SP = 20f;
    private static final float NAME_NUMBER_SP = 36f;
    private static final float NAME_NUMBER_COMPACT_SP = 32f;
    private static final float END_TITLE_SP = 36f;
    private static final float END_TITLE_COMPACT_SP = 30f;
    private static final float END_TITLE_FLOOR_SP = 24f;
    private static final float ANSWER_SP = 34f;
    private static final float STOP_SP = 30f;
    private static final float KEY_FLOOR_SP = 24f;
    private static final float CONNECTING_SP = 30f;
    private static final float DIGITS_SP = 32f;
    private static final float DIGIT_KEY_FLOOR_SP = 28f;
    private static final int DIGITS_SHOWN = 8;
    private static final long TICK_MS = 1000L;
    private static final long ANSWER_STUCK_MS = 4000L;
    private static final int WARN_ICON_DP = 32;
    private static final int WARN_LINE_DP = 32;
    private static final String[] DIGIT_KEYS = {"1", "2", "3", "4", "5", "6", "7", "8", "9", "*", "0", "#"};

    private static volatile boolean onScreen = false;
    /** The ended call whose card was already shown: it is never shown twice (weak: the call is not kept alive). */
    private static volatile WeakReference<Call> endShownFor = new WeakReference<>(null);
    /** Uptime until which the end card stays up (0 when none): StatusCenter.callScreenBusy reads it. */
    private static volatile long endCardUntil = 0L;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable refreshListener = () -> runOnUiThread(this::render);
    private final Runnable tick = this::onTick;
    private final Runnable endTimeout = this::onEndTimeout;
    private final Runnable answerStuck = this::onAnswerStuck;
    private final KeypadTones tones = new KeypadTones(new KeypadTones.Line() {
        @Override
        public void start(char digit) {
            if (toneCall.getState() != Call.STATE_DISCONNECTED) toneCall.playDtmfTone(digit);
        }

        @Override
        public void stop() {
            try {
                toneCall.stopDtmfTone();
            } catch (RuntimeException e) {
                android.util.Log.w("InCallActivity", "DTMF stop failed", e);
            }
        }
    }, new KeypadTones.Clock() {
        @Override
        public void after(long ms, Runnable next) {
            handler.postDelayed(next, ms);
        }

        @Override
        public void forget(Runnable next) {
            handler.removeCallbacks(next);
        }
    });

    private GuardedRoot root;
    private LinearLayout column;
    private Call shownCall;
    private Phase phase;
    private String builtKey;
    private boolean answerTapped;
    private boolean keypadOn;
    /** The call the digits were typed for: no other one ever hears them. */
    private Call toneCall;
    private final StringBuilder dtmfDigits = new StringBuilder();
    private long activeSinceWall;
    private Call spokenEndFor;
    private Call warnCheckedFor;
    private boolean warnForCall;
    private TextView timerView;
    private TextView digitsView;
    private Key speakerKey;

    /** True while the call screen is in front (AbueloInCallService brings it back otherwise). */
    static boolean isOnScreen() {
        return onScreen;
    }

    /**
     * True while an end card is on screen, or still owed: from the hang-up until the card is built,
     * at most CALL_NO_ANSWER_MS (the same rule render() uses to show it).
     */
    static boolean endCardBusy() {
        long now = SystemClock.uptimeMillis();
        if (now < endCardUntil) return true;
        Call last = AbueloInCallService.lastEndedCall();
        return last != null && !endCardShown(last)
                && now - AbueloInCallService.lastEndedAtUptime() < Ui.CALL_NO_ANSWER_MS;
    }

    /** True once this ended call's card has been shown (so the service does not bring it back). */
    static boolean endCardShown(Call call) {
        return call != null && call == endShownFor.get();
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true);
            setTurnScreenOn(true);
            KeyguardManager km = getSystemService(KeyguardManager.class);
            if (km != null&&!km.isDeviceSecure()) km.requestDismissKeyguard(this, null);
        }
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        root = new GuardedRoot(this);
        root.setNight(true);
        root.setBackgroundColor(getColor(R.color.night));
        column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        boolean compact = Ui.isCompact(this);
        Ui.applySafeInsets(column, compact ? 12 : 16, compact ? 6 : 10, compact ? 8 : 10);
        root.addView(column, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        setContentView(root);
        Ui.systemBars(this, true);
        root.lockFor(Ui.LOCK_AFTER_REBUILD_MS);
        Ui.debugCheckFits(root);
        // Back does nothing during a call; on the end card it just closes it.
        Ui.onBack(this, () -> {
            if (phase == Phase.ENDED) finish();
        });
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
    }

    @Override
    protected void onResume() {
        super.onResume();
        onScreen = true;
        AbueloInCallService.addListener(refreshListener);
        render();
    }

    @Override
    protected void onPause() {
        onScreen = false;
        AbueloInCallService.removeListener(refreshListener);
        handler.removeCallbacks(tick);
        tones.clear();
        super.onPause();
    }

    @Override
    public void finish() {
        endCardUntil = 0L; // the card, if any, is gone
        super.finish();
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        Ui.dispatchBack(this);
    }

    @Override
    public boolean dispatchKeyEvent(android.view.KeyEvent event) {
        return Ui.blockVolumeKeys(this, event) || super.dispatchKeyEvent(event);
    }

    // --- Which call, which phase ----------------------------------------------------------------

    private void render() {
        if (isFinishing()) return;
        Call live = AbueloInCallService.currentCall();
        if (live != null) {
            show(live);
            return;
        }
        if (shownCall != null) {
            // The call left without a DISCONNECTED callback reaching us: show its end card.
            show(shownCall);
            return;
        }
        Call last = AbueloInCallService.lastEndedCall();
        long age = SystemClock.uptimeMillis() - AbueloInCallService.lastEndedAtUptime();
        if (last != null && !endCardShown(last) && age < Ui.CALL_NO_ANSWER_MS) {
            show(last);
        } else {
            finish();
        }
    }

    private void show(Call call) {
        if (call != shownCall) {
            shownCall = call;
            answerTapped = false;
            keypadOn = false;
            dtmfDigits.setLength(0);
            tones.clear();
            activeSinceWall = 0L;
            handler.removeCallbacks(endTimeout);
            handler.removeCallbacks(answerStuck);
        }
        Phase next = phaseOf(call);
        if (next == Phase.ENDED) {
            tones.clear();
        } else {
            handler.removeCallbacks(endTimeout);
            endCardUntil = 0L; // a call again (PROBAR OTRA VEZ): isInCall covers it now
        }
        boolean phaseChanged = phase != null && next != phase;
        phase = next;
        if (next == Phase.ACTIVE && activeSinceWall == 0L) activeSinceWall = connectTime(call);
        if (next != Phase.ACTIVE && next != Phase.HOLDING && next != Phase.DIALING) keypadOn = false;

        String key = StatusCenter.privateLock(this)+"|"+ next + "|" + keypadOn + "|" + System.identityHashCode(call);
        if (!key.equals(builtKey)) {
            builtKey = key;
            if (phaseChanged) root.lockFor(Ui.LOCK_AFTER_CALL_STATE_MS);
            build(call, next);
            if (next == Phase.ENDED) onEnded(call);
        }
        if (next != Phase.ANSWERING) handler.removeCallbacks(answerStuck);
        refreshSpeaker();
        handler.removeCallbacks(tick);
        if (timerView != null) {
            if (activeSinceWall == 0L) activeSinceWall = connectTime(call);
            timerView.setText(TelecomHelper.formatElapsed(System.currentTimeMillis() - activeSinceWall));
        }
        if (next == Phase.ACTIVE) onTick();
    }

    private Phase phaseOf(Call call) {
        int state = call.getState();
        switch (state) {
            case Call.STATE_RINGING:
            case Call.STATE_SIMULATED_RINGING:
                return answerTapped ? Phase.ANSWERING : Phase.RINGING;
            case Call.STATE_ACTIVE:
                return Phase.ACTIVE;
            case Call.STATE_HOLDING:
                return Phase.HOLDING;
            case Call.STATE_DISCONNECTED:
                return Phase.ENDED;
            case Call.STATE_DISCONNECTING:
                if (phase != null && phase != Phase.ENDED) return phase;
                // A fresh screen on a call that is ending: show what it was, never «LLAMANDO A» for her caller.
                if (call.getDetails() != null && call.getDetails().getConnectTimeMillis() > 0) return Phase.ACTIVE;
                return TelecomHelper.isIncoming(call) ? Phase.RINGING : Phase.DIALING;
            default:
                // NEW, DIALING, CONNECTING, SELECT_PHONE_ACCOUNT, PULLING_CALL, AUDIO_PROCESSING
                return answerTapped ? Phase.ANSWERING : Phase.DIALING;
        }
    }

    private static long connectTime(Call call) {
        Call.Details d = call.getDetails();
        long t = d != null ? d.getConnectTimeMillis() : 0L;
        return t > 0 ? t : System.currentTimeMillis();
    }

    // --- Layout ---------------------------------------------------------------------------------

    private void build(Call call, Phase p) {
        column.removeAllViews();
        timerView = null;
        digitsView = null;
        speakerKey = null;
        String number = AbueloInCallService.callerNumber(call);
        AbueloStore.ContactItem contact = AbueloStore.findContactByNumber(this, number);
        if (StatusCenter.privateLock(this)) {
            if(p!=Phase.ENDED)showWarn(call,number,contact);
            number="";
            contact=null;
        }
        if (p == Phase.ENDED) {
            buildEnded(call, number, contact);
            return;
        }
        if (keypadOn) {
            buildKeypadTop(call, p, number, contact);
        } else {
            buildTop(call, p, number, contact);
        }
        ScreenRules size = Ui.rules(this);
        ScreenRules.CallPad during = size.callPad();
        boolean ringing = p == Phase.RINGING || p == Phase.ANSWERING;
        addRow(buildSlotA(p), Ui.dp(this, ringing ? size.answerKey() : during.pair));
        addGap(Ui.dp(this, during.apart));
        addRow(buildSlotB(p), Ui.dp(this, ringing ? size.hangUpKey() : during.hangUp));
    }

    /** Status, photo, name, relation or timer, then the warning card or the hint line. */
    private void buildTop(Call call, Phase p, String number, AbueloStore.ContactItem contact) {
        addRow(statusLine(call, p, number), Ui.dp(this, 42, 38));
        addGap(Ui.dp(this, 8, 6));
        ImageView avatar = new ImageView(this);
        avatar.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        avatar.setScaleType(ImageView.ScaleType.FIT_CENTER);
        int avatarDp = Ui.usableSizeDp(this)[1]<620 ? 56 : Ui.isCompact(this) ? 98 : 126;
        avatar.setImageDrawable(avatarFor(contact, avatarDp));
        if(Ui.usableSizeDp(this)[1]>=560)addRow(avatar, Ui.dp(this, avatarDp));
        addGap(Ui.dp(this, 8, 6));
        addRow(nameLine(number, contact), Ui.dp(this, 56, 52));

        TextView second;
        if (p == Phase.ACTIVE || p == Phase.HOLDING) {
            second = fixedText("", 22f, 22f, 0f, Ui.WEIGHT_BOLD, R.color.night_ok, 1);
            timerView = second;
        } else {
            String rel = contact != null && contact.relation != null ? contact.relation : "";
            second = fixedText(rel, 22f, 22f, 20f, Ui.WEIGHT_BOLD, R.color.night_ok, 1);
        }
        if(Ui.usableSizeDp(this)[1]>=560||timerView!=null)addRow(second,Ui.dp(this,32));
        addGap(Ui.dp(this, 8, 6));

        View info;
        int infoH = Ui.dp(this, 96, 88);
        if (showWarn(call, number, contact)) {
            info = warnCard(number);
            if (Ui.isTiny(this)) infoH += Ui.dp(this, WARN_LINE_DP); // line 2 may wrap there
        } else {
            info = hintLine(p, number);
        }
        if(info instanceof android.widget.Button)((TextView)info).setAutoSizeTextTypeUniformWithConfiguration(16,21,1,1);
        addRow(info,infoH);
        addFlex();
    }

    /**
     * NÚMEROS on: the 12-key pad replaces the photo; the status and the name stay. On a small screen
     * the status line goes, and the digits have the size of ScreenRules.callPad; the name, who she is
     * talking to, stays.
     */
    private void buildKeypadTop(Call call, Phase p, String number, AbueloStore.ContactItem contact) {
        ScreenRules.CallPad size = Ui.rules(this).callPad();
        if (!Ui.isTiny(this)) {
            addRow(statusLine(call, p, number), Ui.dp(this, 42, 38));
            addGap(Ui.dp(this, 8, 6));
        }
        addRow(nameLine(number, contact), Ui.dp(this, size.name));
        addGap(Ui.dp(this, size.air));
        digitsView = fixedText(spacedDigits(), DIGITS_SP, DIGITS_SP, KEY_FLOOR_SP, Ui.WEIGHT_HEAVY, R.color.on_night, 1);
        digitsView.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        addRow(digitsView, Ui.dp(this, size.typed));
        addGap(Ui.dp(this, size.air));

        LinearLayout pad = new LinearLayout(this);
        pad.setOrientation(LinearLayout.VERTICAL);
        int gap = Ui.dp(this, size.gap);
        for (int row = 0; row < 4; row++) {
            LinearLayout line = new LinearLayout(this);
            line.setOrientation(LinearLayout.HORIZONTAL);
            for (int col = 0; col < 3; col++) {
                String d = DIGIT_KEYS[row * 3 + col];
                Key k = Ui.key(this, Key.Kind.NEUTRAL, Key.Size.HALF, 0, d, null, () -> sendDigit(d.charAt(0)));
                k.setTyped();
                k.setLabelSize(size.digitSp, DIGIT_KEY_FLOOR_SP);
                k.liftLabel(Ui.dp(this, size.lift));
                if (Ui.isTiny(this)) k.setPadding(k.getPaddingLeft(), 0, k.getPaddingRight(), Ui.dp(this, Ui.LIP_DP));
                if ("*".equals(d)) Ui.setDescription(k, getString(R.string.dialer_star_spoken));
                if ("#".equals(d)) Ui.setDescription(k, getString(R.string.dialer_hash_spoken));
                LinearLayout.LayoutParams klp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
                if (col > 0) klp.setMarginStart(gap);
                line.addView(k, klp);
            }
            LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
            if (row > 0) llp.topMargin = gap;
            pad.addView(line, llp);
        }
        column.addView(pad, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        addGap(gap);
    }

    private View buildSlotA(Phase p) {
        AbueloInCallService svc = AbueloInCallService.currentService();
        switch (p) {
            case RINGING: {
                Key answer = Ui.key(this, Key.Kind.GO, Key.Size.PRIMARY, R.drawable.ic_call,
                        getString(R.string.call_answer), null, this::onAnswer);
                answer.setLabelSize(ANSWER_SP, KEY_FLOOR_SP);
                return answer;
            }
            case ANSWERING:
                return connectingFace();
            default: {
                LinearLayout halves = new LinearLayout(this);
                halves.setOrientation(LinearLayout.HORIZONTAL);
                speakerKey = Ui.key(this, Key.Kind.NEUTRAL, Key.Size.SLOT_A, R.drawable.ic_volume_up,
                        getString(R.string.call_speaker), null, () -> {
                            AbueloInCallService s = AbueloInCallService.currentService();
                            if (s != null) s.setSpeakerphone(!s.isSpeakerOn());
                        });
                speakerKey.setSelected(svc != null && svc.isSpeakerOn());
                Key keypad = Ui.key(this, Key.Kind.NEUTRAL, Key.Size.SLOT_A, R.drawable.ic_dialpad,
                        getString(R.string.call_keypad), null, this::toggleKeypad);
                keypad.setSelected(keypadOn);
                halves.addView(speakerKey, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
                LinearLayout.LayoutParams klp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
                klp.setMarginStart(Ui.gapPx(this));
                halves.addView(keypad, klp);
                return halves;
            }
        }
    }

    private View buildSlotB(Phase p) {
        int label = p == Phase.RINGING ? R.string.call_decline : R.string.call_hangup;
        Key stop = Ui.key(this, Key.Kind.STOP, Key.Size.SLOT_B, R.drawable.ic_call_end, getString(label), null, () -> {
            AbueloInCallService s = AbueloInCallService.currentService();
            tones.clear();
            if (s != null) s.hangupCurrentCall();
        });
        stop.setLabelSize(STOP_SP, KEY_FLOOR_SP);
        return stop;
    }

    /** «CONECTANDO…»: same place and size as CONTESTAR, inert, on the grey face with a light edge. */
    private View connectingFace() {
        TextView t = fixedText(getString(R.string.call_connecting), CONNECTING_SP, CONNECTING_SP, KEY_FLOOR_SP,
                Ui.WEIGHT_HEAVY, R.color.on_night, 1);
        t.setBackground(Ui.keyDrawable(this, getColor(R.color.connecting_face), getColor(R.color.ring_on_night),
                Ui.EDGE_DP, getColor(R.color.night), Ui.RADIUS_KEY_DP, false, false));
        t.setPadding(Ui.dp(this, 16), 0, Ui.dp(this, 16), Ui.dp(this, Ui.LIP_DP));
        t.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        return t;
    }

    private TextView statusLine(Call call, Phase p, String number) {
        int res;
        switch (p) {
            case RINGING:
            case ANSWERING:
                res = R.string.call_ringing;
                break;
            case ACTIVE:
                res = TelecomHelper.isEmergencyNumber(number) ? R.string.call_emergency : R.string.call_active;
                break;
            case HOLDING:
                res = R.string.call_holding;
                break;
            default:
                res = R.string.call_dialing;
                break;
        }
        TextView t = fixedText(getString(res), STATUS_SP, STATUS_COMPACT_SP, STATUS_FLOOR_SP, Ui.WEIGHT_HEAVY,
                R.color.night_accent, 1);
        t.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        return t;
    }

    /** A saved name as written («Paco»); otherwise the number grouped by PhoneFormat, or «NÚMERO OCULTO». */
    private TextView nameLine(String number, AbueloStore.ContactItem contact) {
        if(StatusCenter.privateLock(this))
            return fixedText(AppText.get(R.string.phone_label), NAME_NUMBER_SP, NAME_NUMBER_COMPACT_SP, Ui.Type.HERO.floorSp, Ui.WEIGHT_HEAVY, R.color.on_night, 1);
        if (contact != null) {
            Ui.Type hero = Ui.Type.HERO;
            return fixedText(contact.name, hero.regularSp, hero.compactSp, hero.floorSp, hero.weight, R.color.on_night, 1);
        }
        String shown = number.isEmpty() ? getString(R.string.call_hidden_number) : PhoneFormat.display(number);
        return fixedText(shown, NAME_NUMBER_SP, NAME_NUMBER_COMPACT_SP, Ui.Type.HERO.floorSp, Ui.WEIGHT_HEAVY,
                R.color.on_night, 1);
    }

    /** The line under the name while calling out: «Espera a que conteste…», or «Di dónde estás.» for emergencies. */
    private View hintLine(Phase p, String number) {
        boolean emergency = TelecomHelper.isEmergencyNumber(number);
        String hint = "";
        if (p == Phase.ACTIVE && emergency) hint = getString(R.string.call_emergency_hint);
        if (p == Phase.DIALING) hint = getString(R.string.call_dialing_hint);
        Ui.Type body = Ui.Type.BODY;
        return fixedText(hint, body.regularSp, body.compactSp, 20f, body.weight, R.color.night_accent, 2);
    }

    private boolean showWarn(Call call, String number, AbueloStore.ContactItem contact) {
        if (warnCheckedFor != call) {
            warnCheckedFor = call;
            warnForCall = contact == null
                    && TelecomHelper.isIncoming(call)
                    && !TelecomHelper.isWarnExempt(number)
                    && !TelecomHelper.dialledBefore(this, number);
        }
        return warnForCall;
    }

    /**
     * «NO LO CONOCES» / «Pídele la palabra secreta.»: amber card, never the word itself.
     * Line 1 is the shield and the title; line 2 uses the card's full width (316 dp of text at 360).
     */
    private View warnCard(String number) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        GradientDrawable bg = Ui.rounded(this, R.color.attention_bg, Ui.RADIUS_KEY_DP);
        bg.setStroke(Ui.dp(this, Ui.EDGE_DP), getColor(R.color.attention_edge));
        card.setBackground(bg);
        int pad = Ui.dp(this, 10);
        card.setPadding(pad, 0, pad, 0);

        String line2;
        if (TelecomHelper.isInternational(number)) {
            line2 = getString(R.string.call_warn_abroad);
        } else if (!AbueloStore.secretFamilyWord(this).trim().isEmpty()) {
            line2 = getString(R.string.call_warn_secret);
        } else {
            line2 = getString(R.string.call_warn_bank);
        }
        int lineH = Ui.dp(this, WARN_LINE_DP);
        LinearLayout first = new LinearLayout(this);
        first.setOrientation(LinearLayout.HORIZONTAL);
        first.setGravity(Gravity.CENTER_VERTICAL);
        ImageView icon = new ImageView(this);
        icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        icon.setImageDrawable(Ui.icon(this, R.drawable.ic_shield, R.color.attention_ink, WARN_ICON_DP));
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(Ui.dp(this, WARN_ICON_DP), Ui.dp(this, WARN_ICON_DP));
        ilp.setMarginEnd(Ui.dp(this, 8));
        first.addView(icon, ilp);
        TextView t1 = fixedText(getString(R.string.call_warn_title), 22f, 22f, 20f, Ui.WEIGHT_HEAVY, R.color.attention_ink, 1);
        t1.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        first.addView(t1, new LinearLayout.LayoutParams(0, lineH, 1f));
        card.addView(first, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, lineH));

        // Tiny mode (Display size "Large"): line 2 does not fit one line even at the 20 sp floor,
        // so it may wrap to a second line; buildTop gives the card one line more there.
        int line2Lines = Ui.isTiny(this) ? 2 : 1;
        TextView t2 = fixedText(line2, 22f, 22f, 20f, Ui.WEIGHT_BOLD, R.color.attention_ink, line2Lines);
        t2.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams t2lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                lineH * line2Lines);
        t2lp.topMargin = Ui.dp(this, 4);
        card.addView(t2, t2lp);
        card.setContentDescription(getString(R.string.call_warn_title) + ". " + line2);
        card.setFocusable(true);
        return card;
    }

    private Drawable avatarFor(AbueloStore.ContactItem contact, int sizeDp) {
        if (contact != null) {
            return Ui.avatarDrawableForName(this, contact.name, contact.photoPath, contact.initials(),
                    contact.colorHex, sizeDp);
        }
        GradientDrawable circle = new GradientDrawable();
        circle.setShape(GradientDrawable.OVAL);
        circle.setColor(getColor(R.color.avatar_5));
        int px = Ui.dp(this, sizeDp);
        circle.setSize(px, px);
        Drawable person = Ui.icon(this, R.drawable.ic_person, R.color.on_night, sizeDp);
        int inset = px / 5;
        LayerDrawable d = new LayerDrawable(new Drawable[]{circle, new InsetDrawable(person, inset)});
        return d;
    }

    // --- End card -------------------------------------------------------------------------------

    private void buildEnded(Call call, String number, AbueloStore.ContactItem contact) {
        TelecomHelper.EndKind kind = endKindOf(call);
        String who = contact != null ? contact.name.toUpperCase(new Locale("es", "ES")) : "";
        boolean named = !who.isEmpty();
        String title;
        switch (kind) {
            case REMOTE:
                title = named ? getString(R.string.call_end_remote_named, who) : getString(R.string.call_end_remote);
                break;
            case NO_ANSWER:
                title = named ? getString(R.string.call_end_no_answer_named, who) : getString(R.string.call_end_no_answer);
                break;
            case BUSY:
                title = named ? getString(R.string.call_end_busy_named, who) : getString(R.string.call_end_busy);
                break;
            case FAILED:
                title = getString(R.string.call_end_failed);
                break;
            default:
                title = getString(R.string.call_end_local);
                break;
        }
        addFlexSmall();
        ImageView avatar = new ImageView(this);
        avatar.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        int avatarDp = Ui.isCompact(this) ? 104 : 140;
        avatar.setImageDrawable(avatarFor(contact, avatarDp));
        addRow(avatar, Ui.dp(this, avatarDp));
        addGap(Ui.dp(this, 8, 6));
        TextView titleView = fixedText(title, END_TITLE_SP, END_TITLE_COMPACT_SP, END_TITLE_FLOOR_SP, Ui.WEIGHT_HEAVY,
                R.color.on_night, 2);
        titleView.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        addRow(titleView, Ui.dp(this, 100, 84));
        addRow(nameLine(number, contact), Ui.dp(this, 56, 52));
        addFlex();

        boolean retry = !TelecomHelper.isIncoming(call) && !number.isEmpty()
                && (kind == TelecomHelper.EndKind.NO_ANSWER || kind == TelecomHelper.EndKind.BUSY
                || kind == TelecomHelper.EndKind.FAILED);
        View slotA;
        if (retry) {
            Key again = Ui.key(this, Key.Kind.GO, Key.Size.PRIMARY, R.drawable.ic_call,
                    getString(R.string.kit_retry), null, null);
            again.setOnPress(() -> retryCall(again, number));
            slotA = again;
        } else {
            slotA = new Space(this);
        }
        addRow(slotA, Ui.dp(this, 152, 124));
        addGap(Ui.oppositeGapPx(this, true));
        addRow(Ui.buildHomeButton(this), Ui.dp(this, 96, 88));
    }

    private static TelecomHelper.EndKind endKindOf(Call call) {
        Call.Details d = call.getDetails();
        DisconnectCause cause = d != null ? d.getDisconnectCause() : null;
        int code = cause != null ? cause.getCode() : DisconnectCause.UNKNOWN;
        boolean connected = d != null && d.getConnectTimeMillis() > 0;
        return TelecomHelper.endKind(code, TelecomHelper.isIncoming(call), connected);
    }

    /** Spoken once per ended call; the card closes itself after 3 s, or 8 s when she may want to retry. */
    private void onEnded(Call call) {
        TelecomHelper.EndKind kind = endKindOf(call);
        handler.removeCallbacks(endTimeout);
        boolean slow = kind == TelecomHelper.EndKind.NO_ANSWER || kind == TelecomHelper.EndKind.BUSY
                || kind == TelecomHelper.EndKind.FAILED;
        long showFor = slow ? Ui.CALL_NO_ANSWER_MS : Ui.CALL_ENDED_MS;
        handler.postDelayed(endTimeout, showFor);
        endCardUntil = SystemClock.uptimeMillis() + showFor;
        endShownFor = new WeakReference<>(call);
        if (spokenEndFor == call) return;
        spokenEndFor = call;
        AbueloStore.ContactItem contact = AbueloStore.findContactByNumber(this, AbueloInCallService.callerNumber(call));
        String name = contact != null ? contact.name : "";
        boolean named = !name.isEmpty();
        String said;
        switch (kind) {
            case REMOTE:
                said = named ? getString(R.string.call_said_remote_named, name) : getString(R.string.call_said_remote);
                break;
            case NO_ANSWER:
                said = named ? getString(R.string.call_said_no_answer_named, name) : getString(R.string.call_said_no_answer);
                break;
            case BUSY:
                said = named ? getString(R.string.call_said_busy_named, name) : getString(R.string.call_said_busy);
                break;
            case FAILED:
                said = getString(R.string.call_said_failed);
                break;
            default:
                said = getString(R.string.call_said_local);
                break;
        }
        if (!AbueloStore.isTemporaryQuietActive(this)) VoiceSpeaker.speak(this, said); // quiet: the card only
    }

    private void retryCall(Key key, String number) {
        Ui.setInert(key, true); // one tap, one call
        handler.removeCallbacks(endTimeout);
        handler.postDelayed(endTimeout, Ui.CALL_NO_ANSWER_MS); // closes even if the call never starts
        endCardUntil = SystemClock.uptimeMillis() + Ui.CALL_NO_ANSWER_MS;
        TelecomHelper.placeDirectCall(this, number);
    }

    private void onEndTimeout() {
        Call live = AbueloInCallService.currentCall();
        if (live != null && live.getState() != Call.STATE_DISCONNECTED) {
            render();
            return;
        }
        if (phase == Phase.ENDED) finish();
    }

    // --- Taps -----------------------------------------------------------------------------------

    private void onAnswer() {
        answerTapped = true;
        GuardedRoot.lock(this, Ui.LOCK_AFTER_ANSWER_MS);
        AbueloInCallService svc = AbueloInCallService.currentService();
        if (svc != null) svc.answerCurrentCall();
        handler.removeCallbacks(answerStuck);
        handler.postDelayed(answerStuck, ANSWER_STUCK_MS);
        render();
    }

    /** The network never took the answer: give CONTESTAR back instead of a CONECTANDO… that never ends. */
    private void onAnswerStuck() {
        Call call = AbueloInCallService.currentCall();
        if (call == null || call != shownCall || phaseOf(call) != Phase.ANSWERING) return;
        answerTapped = false;
        render();
    }

    private void toggleKeypad() {
        keypadOn = !keypadOn;
        root.lockFor(Ui.LOCK_AFTER_REBUILD_MS);
        render();
    }

    /** DTMF for phone menus («pulse 1»): a short tone per key, shown on the digits row, never spoken. */
    private void sendDigit(char d) {
        Call call = AbueloInCallService.currentCall();
        if (call == null || call.getState() == Call.STATE_DISCONNECTED) return;
        if (call != toneCall) tones.clear();
        toneCall = call;
        tones.add(d);
        dtmfDigits.append(d);
        if (digitsView != null) digitsView.setText(spacedDigits());
    }

    private String spacedDigits() {
        int from = Math.max(0, dtmfDigits.length() - DIGITS_SHOWN);
        StringBuilder out = new StringBuilder();
        for (int i = from; i < dtmfDigits.length(); i++) {
            if (out.length() > 0) out.append(' ');
            out.append(dtmfDigits.charAt(i));
        }
        return out.toString();
    }

    private void refreshSpeaker() {
        AbueloInCallService svc = AbueloInCallService.currentService();
        if (speakerKey != null && svc != null) speakerKey.setSelected(svc.isSpeakerOn());
    }

    private void onTick() {
        if (timerView == null || phase != Phase.ACTIVE) return;
        timerView.setText(TelecomHelper.formatElapsed(System.currentTimeMillis() - activeSinceWall));
        if (onScreen) handler.postDelayed(tick, TICK_MS);
    }

    // --- Small builders -------------------------------------------------------------------------

    /** Fixed chrome text (never font-scaled), centred, with uniform autosize down to floorSp. */
    private TextView fixedText(CharSequence s, float regularSp, float compactSp, float floorSp, int weight,
                               int colorRes, int maxLines) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTypeface(Ui.font(this, weight));
        t.setTextColor(getColor(colorRes));
        t.setIncludeFontPadding(false);
        t.setLetterSpacing(0f);
        t.setGravity(Gravity.CENTER);
        t.setMaxLines(maxLines);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        float max = Ui.textPx(this, Ui.isCompact(this) ? compactSp : regularSp, false);
        t.setTextSize(TypedValue.COMPLEX_UNIT_PX, max);
        if (floorSp > 0) {
            float floor = Ui.textPx(this, floorSp, false);
            if (floor < max) {
                t.setAutoSizeTextTypeUniformWithConfiguration(Math.round(floor), Math.round(max), 1,
                        TypedValue.COMPLEX_UNIT_PX);
            }
        }
        return t;
    }

    private void addRow(View v, int heightPx) {
        column.addView(v, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, heightPx));
    }

    private void addGap(int px) {
        column.addView(new Space(this), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px));
    }

    private void addFlex() {
        column.addView(new Space(this), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
    }

    /** A smaller flexible gap above the end card's photo, so the card sits a little above centre. */
    private void addFlexSmall() {
        column.addView(new Space(this), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 0.5f));
    }
}
