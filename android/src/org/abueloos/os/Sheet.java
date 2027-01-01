package org.abueloos.os;

import android.app.Activity;
import android.app.Application;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.Space;
import android.widget.TextView;

/**
 * Full-screen sheets over the current screen. They consume every touch and are always spoken.
 * confirm: closes itself (2 s by default). error: stays until a key is pressed. message: at least
 * 4 s and until the voice ends, then any tap closes it (the tap never reaches the screen below).
 * ask: a question with two keys. countdown: «VOY A LLAMAR A», the spoken warning, then 3, 2, 1 with a red «NO LLAMAR» (back = NO LLAMAR).
 */
public final class Sheet {
    private static final String TAG = "AbueloSheet";
    private static final int ICON_DP = 120;
    /** A message closes on tap even if the voice is still busy this long after MESSAGE_MIN_MS. */
    private static final long VOICE_WAIT_MAX_MS = 20_000L;
    private static final String[] NUMBER_WORDS = {"cero", "uno", "dos", "tres", "cuatro", "cinco",
            "seis", "siete", "ocho", "nueve", "diez"};

    private final Activity activity;
    private final GuardedRoot box;
    private final LinearLayout column;
    private boolean showing = false;
    private boolean closable = true;
    private long closableAt = 0L;
    private Runnable afterDismiss;
    /** What back does while this sheet shows; null lets back reach the screen as before. */
    private Runnable backAction;
    private Object backCallback;
    private final Runnable autoClose = this::dismiss;

    private Sheet(Activity a, int bgColorRes) {
        activity = a;
        box = new GuardedRoot(a);
        box.setBackgroundColor(a.getColor(bgColorRes));
        box.setClickable(true);
        box.setOnTouchListener(this::onBackgroundTouch);
        column = new LinearLayout(a);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setGravity(Gravity.CENTER_HORIZONTAL);
        ScreenRules size = Ui.rules(a);
        Ui.applySafeInsets(column, size.side, size.top, size.bottom);
        box.addView(column, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
    }

    // --- the four kinds -------------------------------------------------------------------------

    /** A green confirmation that closes itself after CONFIRM_SHEET_MS. */
    public static Sheet confirm(Activity a, int iconRes, CharSequence title, CharSequence sentence) {
        return confirm(a, iconRes, title, sentence, Ui.CONFIRM_SHEET_MS, null);
    }

    /** confirm with its own duration (800 ms for «AVISO QUITADO») and an action once it has closed. */
    public static Sheet confirm(Activity a, int iconRes, CharSequence title, CharSequence sentence,
                                long showMs, Runnable after) {
        Sheet s = new Sheet(a, R.color.ok_bg);
        s.closable = false;
        s.afterDismiss = after;
        s.addTop(iconRes, null, R.color.ok_ink, title, sentence, R.color.ok_ink);
        s.addFlex();
        s.show(title, sentence);
        s.box.lockFor(showMs);
        s.box.postDelayed(s.autoClose, showMs);
        return s;
    }

    /** A red error that stays until one of its keys is pressed: an optional GO key, then VOLVER AL INICIO. */
    public static Sheet error(Activity a, int iconRes, CharSequence title, CharSequence sentence,
                              CharSequence keyLabel, int keyIcon, Runnable action) {
        Sheet s = new Sheet(a, R.color.danger_soft_bg);
        s.closable = false;
        s.addTop(iconRes, null, R.color.danger_soft_ink, title, sentence, R.color.danger_soft_ink);
        s.addFlex();
        if (keyLabel != null) {
            Key go = Ui.key(a, Key.Kind.GO, Key.Size.SLOT_B, keyIcon, keyLabel, null, () -> {
                s.dismiss();
                if (action != null) action.run();
            });
            s.addKey(go, Key.Size.SLOT_B.heightPx(a));
        }
        s.addKey(Ui.buildHomeButton(a), Ui.navKeyPx(a));
        s.show(title, sentence);
        return s;
    }

    /** A spoken message on the page colour. Taps close it only after MESSAGE_MIN_MS and the voice. */
    public static Sheet message(Activity a, CharSequence text) {
        return message(a, R.drawable.ic_info, null, text);
    }

    public static Sheet message(Activity a, int iconRes, CharSequence title, CharSequence sentence) {
        Sheet s = new Sheet(a, R.color.page);
        s.closable = true;
        s.closableAt = SystemClock.uptimeMillis() + Ui.MESSAGE_MIN_MS;
        s.addTop(iconRes, null, R.color.ink, title, sentence, R.color.ink);
        s.addFlex();
        s.show(title, sentence);
        return s;
    }

    /** A spoken question with two keys: STOP does it; NEUTRAL (or back) leaves everything as it was. */
    static Sheet ask(Activity a, int iconRes, CharSequence title, CharSequence sentence,
                     CharSequence stopLabel, Runnable onStop, CharSequence keepLabel) {
        Sheet s = new Sheet(a, R.color.page);
        s.closable = false;
        s.backAction = s::dismiss;
        s.addTop(iconRes, null, R.color.ink, title, sentence, R.color.ink);
        s.addFlex();
        s.addKey(Ui.key(a, Key.Kind.NEUTRAL, Key.Size.SLOT_B, 0, keepLabel, null, s::dismiss),
                Key.Size.SLOT_B.heightPx(a));
        s.addKey(Ui.key(a, Key.Kind.STOP, Key.Size.SLOT_B, 0, stopLabel, null, () -> {
            s.dismiss();
            onStop.run();
        }), Key.Size.SLOT_B.heightPx(a));
        s.show(title, sentence);
        return s;
    }

    /**
     * «VOY A LLAMAR A» + photo + name + a big 3, 2, 1 and the red «NO LLAMAR». After the count,
     * onGo runs (it places the call); NO LLAMAR runs onCancel and says «Vale, no llamo.». onCut runs
     * instead when something that was not her ended the count: the caller says and shows that the
     * call was not made.
     */
    public static Sheet countdown(Activity a, CharSequence name, Drawable avatar, int seconds,
                                  Runnable onGo, Runnable onCancel, Runnable onCut) {
        return countdown(a, a.getString(R.string.tile_phone), name, avatar, seconds, onGo, onCancel, onCut);
    }

    public static Sheet countdown(Activity a, CharSequence screenTitle, CharSequence name, Drawable avatar,
                                  int seconds, Runnable onGo, Runnable onCancel, Runnable onCut) {
        return countdown(a, screenTitle, a.getString(R.string.kit_countdown_lead), name, avatar,
                a.getString(R.string.kit_countdown_spoken, name), seconds, onGo, onCancel, onCut);
    }

    /** The same count before 112, for a key she may touch by mistake: a phone where the face would be. */
    static Sheet countdownTo112(Activity a, int seconds, Runnable onGo, Runnable onCut) {
        return countdown(a, a.getString(R.string.btn_sos), a.getString(R.string.kit_countdown_112_lead), "112",
                Ui.icon(a, R.drawable.ic_call, R.color.ink, ICON_DP), a.getString(R.string.kit_countdown_112_spoken),
                seconds, onGo, null, onCut);
    }

    private static Sheet countdown(Activity a, CharSequence screenTitle, CharSequence leadText, CharSequence name,
                                   Drawable avatar, String warning, int seconds, Runnable onGo, Runnable onCancel,
                                   Runnable onCut) {
        Sheet s = new Sheet(a, R.color.page);
        s.closable = false;
        TitleBar bar = new TitleBar(a, screenTitle, false);
        // A takeover key here would open another screen in the middle of the count.
        bar.suppressTakeover(StatusCenter.Takeover.NOTICE);
        bar.suppressTakeover(StatusCenter.Takeover.CALL);
        s.column.addView(bar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, TitleBar.heightPx(a)));
        // Every row has its height from ScreenRules, so NO LLAMAR is whole on the shortest screen too.
        ScreenRules size = Ui.rules(a);
        ScreenRules.Count rows = size.countdown();
        String called = name.toString();
        int wide = size.width - 2 * size.side;
        if (Ui.nameNeedsTwoLines(a, called, Ui.Type.HERO, wide, rows.name)) rows = size.countdownWithLongName();
        s.addSpace(Ui.dp(a, size.titleGap));
        TextView lead = Ui.autoText(a, leadText, Ui.Type.TITLE, R.color.ink, 1);
        lead.setGravity(Gravity.CENTER);
        s.addRow(lead, rows.lead);
        s.addSpace(Ui.dp(a, 8));
        ImageView photo = new ImageView(a);
        photo.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        photo.setImageDrawable(avatar);
        int side = Ui.dp(a, rows.photo);
        s.column.addView(photo, new LinearLayout.LayoutParams(side, side));
        TextView who = Ui.nameText(a, called, Ui.Type.HERO, wide, rows.name);
        who.setGravity(Gravity.CENTER);
        s.addRow(who, rows.name);
        TextView digit = Ui.text(a, String.valueOf(seconds), Ui.Type.GIANT, R.color.ink);
        digit.setGravity(Gravity.CENTER);
        digit.setTextSize(TypedValue.COMPLEX_UNIT_PX, Ui.textPx(a, rows.numberSp, false));
        digit.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        s.addRow(digit, rows.number);
        TextView hint = Ui.autoText(a, a.getString(R.string.kit_countdown_hint), Ui.Type.BODY, R.color.ink, 2,
                Ui.Type.CAPTION.floorSp);
        hint.setGravity(Gravity.CENTER);
        s.addRow(hint, rows.hint);
        s.addFlex();

        Countdown count = new Countdown(a, s, digit, seconds, onGo, onCancel, onCut);
        Key stop = Ui.key(a, Key.Kind.STOP, Key.Size.PRIMARY, R.drawable.ic_close,
                a.getString(R.string.kit_countdown_cancel), null, count::cancelByHer);
        stop.setLabelSize(34, 24);
        s.addKey(stop, Ui.dp(a, rows.stop));
        s.backAction = count::cancelByHer;

        s.showSilently();
        s.box.setContentDescription(warning + " " + countWords(seconds));
        count.start(warning);
        return s;
    }

    /**
     * The countdown's timing. The voice first says «Voy a llamar a X. Si no quieres, toca el botón
     * rojo.»; only when it has finished (or after COUNTDOWN_SPEECH_MAX_MS if the voice never
     * reports) do the numbers start, one spoken word per step. From start to finish it is marked in
     * StatusCenter as a call on its way, so nothing of ours opens over it. If the activity pauses
     * all the same, if the window is without the focus for a second, if the screen closes or a call
     * rings or is active, the count ends at once and no call is placed. It is «Vale, no llamo.»
     * only when that was her doing (NO LLAMAR, back, the home or the power key); for anything else
     * onCut tells her that the call was not made.
     */
    private static final class Countdown implements Application.ActivityLifecycleCallbacks,
            ViewTreeObserver.OnWindowFocusChangeListener {
        private final Activity a;
        private final Sheet sheet;
        private final TextView digit;
        private final Runnable onGo;
        private final Runnable onCancel;
        private final Runnable onCut;
        /** Not the sheet's own queue: the sheet is already gone when the reason is settled. */
        private final Handler main = new Handler(Looper.getMainLooper());
        /** Decides every step; this class only tells it what happens and does what it answers. */
        private final CountdownRules.Count rules;
        private final Runnable startTicks = this::startTicks;
        private final Runnable tick = this::tick;
        private final Runnable settle = this::settle;

        Countdown(Activity a, Sheet sheet, TextView digit, int seconds, Runnable onGo, Runnable onCancel,
                  Runnable onCut) {
            this.a = a;
            this.sheet = sheet;
            this.digit = digit;
            this.rules = new CountdownRules.Count(seconds);
            this.onGo = onGo;
            this.onCancel = onCancel;
            this.onCut = onCut;
        }

        void start(String warning) {
            Log.i(TAG, "countdown: warning spoken");
            StatusCenter.countdownStarted(this, rules.markMs(Ui.COUNTDOWN_SPEECH_MAX_MS, Ui.COUNTDOWN_STEP_MS));
            a.getApplication().registerActivityLifecycleCallbacks(this);
            View decor = a.getWindow().getDecorView();
            decor.getViewTreeObserver().addOnWindowFocusChangeListener(this);
            onWindowFocusChanged(decor.hasWindowFocus());
            VoiceSpeaker.speakThen(a, warning, startTicks);
            sheet.box.postDelayed(startTicks, Ui.COUNTDOWN_SPEECH_MAX_MS);
        }

        private void startTicks() {
            sheet.box.removeCallbacks(startTicks);
            obey(rules.startNumbers(isAway(), StatusCenter.isInCall(a), SystemClock.uptimeMillis()));
        }

        private void tick() {
            obey(rules.tick(isAway(), StatusCenter.isInCall(a), SystemClock.uptimeMillis()));
        }

        private void obey(CountdownRules.Step step) {
            switch (step) {
                case SAY_NUMBER:
                    showAndSay(rules.left());
                    sheet.box.postDelayed(tick, Ui.COUNTDOWN_STEP_MS);
                    break;
                case CALL:
                    Log.i(TAG, "countdown: go");
                    StatusCenter.callPlaced(); // before finish(): no gap for a family order on its own thread
                    finish();
                    release();
                    if (onGo != null) onGo.run();
                    break;
                case CUT:
                    finish();
                    settle();
                    break;
                default:
            }
        }

        private void showAndSay(int n) {
            Log.i(TAG, "countdown: " + n);
            digit.setText(String.valueOf(n));
            VoiceSpeaker.speak(a, numberWord(n));
        }

        /** The screen or its sheet is gone; the lost focus is the rules' own. */
        private boolean isAway() {
            return a.isFinishing() || a.isDestroyed() || !sheet.showing;
        }

        /** NO LLAMAR, or back. */
        void cancelByHer() {
            if (!rules.cancelByHer()) return;
            Log.i(TAG, "countdown: cancelled by her");
            finish();
            release();
            sayCancelled();
        }

        private void sayCancelled() {
            VoiceSpeaker.speak(a, a.getString(R.string.kit_countdown_cancel_spoken));
            if (onCancel != null) onCancel.run();
        }

        /** The screen is no longer in front: the count is over now; whose doing it was may take a moment to know. */
        private void endBecauseLeft() {
            if (!rules.leave()) return;
            finish();
            if (a.isChangingConfigurations() || a.isDestroyed()) {
                settle();
            } else {
                // The home key on Home itself pauses and resumes it in one go, so the next turn is enough.
                main.postDelayed(settle, a instanceof HomeActivity ? 0L : CountdownRules.HOME_SETTLE_MS);
            }
        }

        private void settle() {
            release();
            CountdownRules.Cut cut = rules.settle(StatusCenter.isInCall(a), isScreenOn());
            if (cut == null) return;
            Log.i(TAG, "countdown: cut, " + cut);
            if (cut == CountdownRules.Cut.HER) {
                sayCancelled();
            } else if (cut == CountdownRules.Cut.OTHER) {
                onCut.run();
            } else if (onCancel != null) {
                onCancel.run(); // never talk over a ringing or active call
            }
        }

        private boolean isScreenOn() {
            PowerManager pm = a.getSystemService(PowerManager.class);
            return pm == null || pm.isInteractive();
        }

        private void finish() {
            StatusCenter.countdownEnded(this);
            sheet.box.removeCallbacks(tick);
            sheet.box.removeCallbacks(startTicks);
            VoiceSpeaker.stop();
            sheet.dismiss();
        }

        private void release() {
            main.removeCallbacks(settle);
            a.getApplication().unregisterActivityLifecycleCallbacks(this);
            a.getWindow().getDecorView().getViewTreeObserver().removeOnWindowFocusChangeListener(this);
        }

        @Override
        public void onWindowFocusChanged(boolean hasFocus) {
            rules.focus(hasFocus, SystemClock.uptimeMillis());
        }

        @Override
        public void onActivityPaused(Activity paused) {
            if (paused == a) endBecauseLeft();
        }

        @Override
        public void onActivityDestroyed(Activity destroyed) {
            if (destroyed == a) endBecauseLeft();
        }

        @Override
        public void onActivityCreated(Activity act, android.os.Bundle state) {}

        @Override
        public void onActivityStarted(Activity act) {}

        /** Home in front right after the pause: she pressed the home key (nothing else opens Home). */
        @Override
        public void onActivityResumed(Activity act) {
            if (act instanceof HomeActivity && rules.homeInFront()) settle();
        }

        @Override
        public void onActivityStopped(Activity act) {}

        @Override
        public void onActivitySaveInstanceState(Activity act, android.os.Bundle state) {}
    }

    private static String countdownNumber(int n) {
        if (Language.italian()) return ItalianTime.number(n);
        return n >= 0 && n < NUMBER_WORDS.length ? NUMBER_WORDS[n] : String.valueOf(n);
    }

    static String numberWord(int n) {
        String w = countdownNumber(n);
        return w.substring(0, 1).toUpperCase() + w.substring(1) + ".";
    }

    /** «Tres, dos, uno.» */
    static String countWords(int seconds) {
        StringBuilder b = new StringBuilder();
        for (int i = seconds; i >= 1; i--) {
            String w = countdownNumber(i);
            if (b.length() == 0) w = w.substring(0, 1).toUpperCase() + w.substring(1);
            b.append(w).append(i > 1 ? ", " : ".");
        }
        return b.toString();
    }

    // --- state ----------------------------------------------------------------------------------

    public boolean isShowing() {
        return showing;
    }

    public void dismiss() {
        if (!showing) return;
        showing = false;
        box.removeCallbacks(autoClose);
        unregisterBack();
        ViewGroup parent = (ViewGroup) box.getParent();
        if (parent != null) {
            restoreAccessibility(parent);
            parent.removeView(box);
        }
        View decor = activity.getWindow().getDecorView();
        if (decor.getTag(R.id.kit_sheet) == this) decor.setTag(R.id.kit_sheet, null);
        GuardedRoot.lock(activity, Ui.LOCK_AFTER_DISMISS_MS);
        if (afterDismiss != null) afterDismiss.run();
    }

    /** Runs this sheet's back action, if it has one. Returns true when back was used. */
    boolean handleBack() {
        if (!showing || backAction == null) return false;
        backAction.run();
        return true;
    }

    /** The sheet showing on this activity, or null. */
    public static Sheet showing(Activity a) {
        Object tag = a.getWindow().getDecorView().getTag(R.id.kit_sheet);
        return tag instanceof Sheet && ((Sheet) tag).showing ? (Sheet) tag : null;
    }

    // --- building -------------------------------------------------------------------------------

    private void addTop(int iconRes, Drawable photo, int iconColorRes, CharSequence title,
                        CharSequence sentence, int textColorRes) {
        Activity a = activity;
        addSpace(Ui.dp(a, 24));
        ImageView img = new ImageView(a);
        img.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        img.setImageDrawable(photo != null ? photo : (iconRes != 0 ? Ui.icon(a, iconRes, iconColorRes, ICON_DP) : null));
        int px = Ui.dp(a, ICON_DP);
        column.addView(img, new LinearLayout.LayoutParams(px, px));
        if (title != null && title.length() > 0) {
            addSpace(Ui.dp(a, 16));
            TextView t = Ui.autoText(a, title, Ui.Type.TITLE, textColorRes, 2);
            t.setGravity(Gravity.CENTER);
            column.addView(t, matchWrap());
        }
        if (sentence != null && sentence.length() > 0) {
            addSpace(Ui.dp(a, 12));
            TextView s = Ui.text(a, sentence, Ui.Type.BODY, textColorRes);
            s.setGravity(Gravity.CENTER);
            s.setMaxLines(4);
            column.addView(s, matchWrap());
        }
    }

    private void addFlex() {
        column.addView(new Space(activity), new LinearLayout.LayoutParams(1, 0, 1f));
    }

    private void addSpace(int px) {
        column.addView(new Space(activity), new LinearLayout.LayoutParams(1, px));
    }

    private void addRow(View row, int heightDp) {
        column.addView(row, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                Ui.dp(activity, heightDp)));
    }

    private void addKey(View key, int heightPx) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, heightPx);
        lp.topMargin = Ui.gapPx(activity);
        column.addView(key, lp);
    }

    private static LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private void show(CharSequence title, CharSequence sentence) {
        showSilently();
        StringBuilder spoken = new StringBuilder();
        if (title != null && title.length() > 0) spoken.append(sentenceCase(title.toString())).append(". ");
        if (sentence != null) spoken.append(sentence);
        String text = spoken.toString().trim();
        box.setContentDescription(text);
        if (!text.isEmpty()) VoiceSpeaker.speak(activity, text);
    }

    private void showSilently() {
        Sheet old = showing(activity);
        if (old != null) old.dismiss();
        ViewGroup content = activity.findViewById(android.R.id.content);
        hideOthersFromAccessibility(content);
        content.addView(box, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        box.requestApplyInsets();
        showing = true;
        registerBack();
        activity.getWindow().getDecorView().setTag(R.id.kit_sheet, this);
        box.lockFor(Ui.LOCK_AFTER_REBUILD_MS);
        Ui.debugCheckFits(box);
    }

    /** TalkBack must not reach the keys under the sheet: hide them, keeping their own setting. */
    private void hideOthersFromAccessibility(ViewGroup content) {
        for (int i = 0; i < content.getChildCount(); i++) {
            View child = content.getChildAt(i);
            if (child.getTag(R.id.kit_a11y_saved) == null) {
                child.setTag(R.id.kit_a11y_saved, child.getImportantForAccessibility());
            }
            child.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        }
    }

    private void restoreAccessibility(ViewGroup content) {
        for (int i = 0; i < content.getChildCount(); i++) {
            View child = content.getChildAt(i);
            Object saved = child.getTag(R.id.kit_a11y_saved);
            if (child == box || !(saved instanceof Integer)) continue;
            child.setImportantForAccessibility((Integer) saved);
            child.setTag(R.id.kit_a11y_saved, null);
        }
    }

    /**
     * While a sheet with a back action shows, back runs it: as a key event to the focused sheet, and
     * on Android 13+ also through an overlay-priority OnBackInvokedCallback (the only path on
     * Android 16 at targetSdk 36). Ui.dispatchBack checks the sheet first as well.
     */
    private void registerBack() {
        if (backAction == null) return;
        // Without the predictive-back opt-in, back arrives as a key event to the focused view, before
        // the activity's onBackPressed: the sheet takes focus and answers it itself.
        box.setFocusableInTouchMode(true);
        box.requestFocus();
        box.setOnKeyListener((v, code, ev) -> {
            if (code != KeyEvent.KEYCODE_BACK) return false;
            if (ev.getAction() == KeyEvent.ACTION_UP && !ev.isCanceled()) handleBack();
            return true;
        });
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return;
        android.window.OnBackInvokedCallback cb = this::handleBack;
        activity.getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                android.window.OnBackInvokedDispatcher.PRIORITY_OVERLAY, cb);
        backCallback = cb;
    }

    private void unregisterBack() {
        if (backCallback == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return;
        activity.getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(
                (android.window.OnBackInvokedCallback) backCallback);
        backCallback = null;
    }

    private boolean onBackgroundTouch(View v, MotionEvent e) {
        if (e.getActionMasked() != MotionEvent.ACTION_UP || !closable || Press.isTakenBack(e)) return true;
        long now = SystemClock.uptimeMillis();
        if (now < closableAt) return true;
        if (VoiceSpeaker.isSpeaking() && now < closableAt + VOICE_WAIT_MAX_MS) return true;
        GuardedRoot.afterTouch(this::dismiss);
        return true;
    }

    private static String sentenceCase(String upper) {
        String t = upper.trim();
        if (t.isEmpty()) return t;
        java.util.Locale es = new java.util.Locale("es", "ES");
        String lower = t.toLowerCase(es);
        for (int i = 0; i < lower.length(); i++) {
            if (Character.isLetter(lower.charAt(i))) {
                return lower.substring(0, i) + lower.substring(i, i + 1).toUpperCase(es) + lower.substring(i + 1);
            }
        }
        return lower;
    }
}
