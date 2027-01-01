package org.abueloos.os;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.LayerDrawable;
import android.os.Build;
import android.text.format.DateFormat;
import android.view.Gravity;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import java.util.Calendar;

/**
 * The bar on top of every sub-screen: the title on the left; the battery, the time and the part of
 * the day always on the right (a fixed 140 dp block). A call, a notice or a battery at 10 % or less
 * turns the left side into a key («VOLVER A LA» / «LLAMADA»...), and the right block never moves.
 */
public final class TitleBar extends LinearLayout {
    private static final int RIGHT_BLOCK_DP = 140;
    private static final int RULE_DP = 2;

    private final Activity activity;
    private final boolean night;
    private final TextView title;
    private final TextView subtitle;
    private final LinearLayout titleColumn;
    private Key takeoverKey;
    private final ImageView batteryIcon;
    private final TextView time;
    private final TextView dayPart;
    private final LinearLayout right;
    private CharSequence titleText;
    private StatusCenter.Takeover shown = null;
    private boolean receiverOn = false;
    private boolean suppressNotice;
    private boolean suppressCall;

    private final BroadcastReceiver updates = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            refresh(Intent.ACTION_BATTERY_CHANGED.equals(intent.getAction()) ? intent : null);
        }
    };

    public TitleBar(Activity a, CharSequence titleText, boolean night) {
        super(a);
        this.activity = a;
        this.night = night;
        this.titleText = titleText;
        suppressNotice = a instanceof NoticeActivity;
        suppressCall = a instanceof InCallActivity;
        setOrientation(HORIZONTAL);
        setGravity(Gravity.CENTER_VERTICAL);
        setBackground(background(a));
        setPadding(0, 0, 0, Ui.dp(a, RULE_DP));

        FrameLayout left = new FrameLayout(a);
        titleColumn = new LinearLayout(a);
        titleColumn.setOrientation(VERTICAL);
        titleColumn.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        int ink = night ? R.color.on_night : R.color.ink;
        title = Ui.autoText(a, titleText, Ui.Type.TITLE, ink, 1);
        title.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        if(Ui.isTiny(a))title.setAutoSizeTextTypeUniformWithConfiguration(16,26,1,1);
        subtitle = Ui.text(a, "", Ui.Type.MICRO, night ? R.color.night_accent : R.color.ink_soft);
        subtitle.setMaxLines(1);
        subtitle.setVisibility(GONE);
        titleColumn.addView(title, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
        titleColumn.addView(subtitle, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
        left.addView(titleColumn, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));

        takeoverKey = Ui.key(a, Key.Kind.GO, Key.Size.SECONDARY_2LINE, R.drawable.ic_call, "", "", null);
        takeoverKey.setLabelSize(22, 20);
        int side = Ui.dp(a, 10);
        int pad = Ui.dp(a, 3);
        takeoverKey.setPadding(side, pad, side, pad + Ui.dp(a, Ui.LIP_DP));
        takeoverKey.setVisibility(INVISIBLE);
        left.addView(takeoverKey, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        LayoutParams llp = new LayoutParams(0, LayoutParams.MATCH_PARENT, 1f);
        llp.setMarginEnd(Ui.dp(a, 8));
        addView(left, llp);

        right = new LinearLayout(a);
        right.setOrientation(HORIZONTAL);
        right.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
        batteryIcon = new ImageView(a);
        batteryIcon.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        LayoutParams blp = new LayoutParams(Ui.dp(a, 24), Ui.dp(a, 24));
        blp.setMarginEnd(Ui.dp(a, 6));
        right.addView(batteryIcon, blp);
        LinearLayout clockColumn = new LinearLayout(a);
        clockColumn.setOrientation(VERTICAL);
        clockColumn.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        time = Ui.text(a, "", Ui.Type.TITLE, ink);
        time.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, Ui.textPx(a, Ui.isCompact(a) ? 24 : 26, false));
        time.setMaxLines(1);
        dayPart = Ui.text(a, "", Ui.Type.MICRO, night ? R.color.night_accent : R.color.ink_soft);
        dayPart.setMaxLines(1);
        // Long, single-word day parts (e.g. POMERIGGIO) need the whole width next to the battery.
        dayPart.setAutoSizeTextTypeUniformWithConfiguration(Ui.dp(a, 13),
                Math.max(Ui.dp(a, 14), Math.round(dayPart.getTextSize())), 1,
                android.util.TypedValue.COMPLEX_UNIT_PX);
        if (Ui.isTiny(a)) dayPart.setVisibility(GONE);
        clockColumn.addView(time, new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));
        clockColumn.addView(dayPart, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
        right.addView(clockColumn, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
        Ui.onRakuTap(right, this::speakWhereAndWhen);
        addView(right, new LayoutParams(Ui.dp(a,Ui.isTiny(a)?116:RIGHT_BLOCK_DP), LayoutParams.MATCH_PARENT));

        refresh(null);
    }

    /** Height of the bar: 80 | 72 dp. */
    public static int heightPx(Context c) {
        return Ui.dp(c, Ui.rules(c).title);
    }

    /** The bar of an activity built with Ui.screen, or null. */
    public static TitleBar find(Activity a) {
        GuardedRoot root = GuardedRoot.find(a);
        return root == null ? null : findIn(root);
    }

    private static TitleBar findIn(android.view.View v) {
        if (v instanceof TitleBar) return (TitleBar) v;
        if (v instanceof android.view.ViewGroup) {
            android.view.ViewGroup g = (android.view.ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                TitleBar t = findIn(g.getChildAt(i));
                if (t != null) return t;
            }
        }
        return null;
    }

    public void setTitle(CharSequence text) {
        titleText = text;
        title.setText(text);
    }

    /** A count under the title («PÁGINA 2 DE 3», «1 DE 3»); the title shrinks to 24 sp. Null removes it. */
    public void setSubtitle(CharSequence text) {
        boolean has = text != null && text.length() > 0;
        subtitle.setText(has ? text : "");
        subtitle.setVisibility(has ? VISIBLE : GONE);
        float sp = has ? 24f : Ui.Type.TITLE.sp(getContext());
        int minPx = Math.round(Ui.textPx(getContext(), Ui.Type.TITLE.floorSp, false));
        int maxPx = Math.round(Ui.textPx(getContext(), Math.max(sp, Ui.Type.TITLE.floorSp), false));
        if (maxPx > minPx) {
            title.setAutoSizeTextTypeUniformWithConfiguration(minPx, maxPx, 1,
                    android.util.TypedValue.COMPLEX_UNIT_PX);
        } else {
            // With a subtitle the title is already at its 24 sp floor: Android refuses an autosize
            // range whose top equals its bottom, so the size is simply fixed there.
            title.setAutoSizeTextTypeWithDefaults(TextView.AUTO_SIZE_TEXT_TYPE_NONE);
            title.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, minPx);
        }
    }

    /** Hides one takeover on screens that already are its destination (NoticeActivity, InCallActivity). */
    public void suppressTakeover(StatusCenter.Takeover which) {
        if (which == StatusCenter.Takeover.NOTICE) suppressNotice = true;
        if (which == StatusCenter.Takeover.CALL) suppressCall = true;
        refresh(null);
    }

    /** Re-reads time, battery and status. Call it after a state change the bar cannot hear. */
    public void refresh(Intent battery) {
        Context c = getContext();
        Calendar now = Calendar.getInstance();
        String pattern = DateFormat.is24HourFormat(c) ? "HH:mm" : "h:mm";
        time.setText(new SimpleDateFormat(pattern, Language.locale()).format(now.getTime()));

        Intent status = battery != null ? battery : StatusCenter.stickyBattery(c);
        int pct = StatusCenter.batteryPercent(status);
        boolean charging = StatusCenter.isCharging(status);
        boolean low = pct >= 0 && pct <= StatusCenter.BATTERY_LOW && !charging;
        int normal = night ? R.color.on_night : R.color.ink;
        int lowColor = night ? R.color.battery_low_on_night : R.color.action_stop;
        batteryIcon.setImageDrawable(Ui.icon(c, batteryIconRes(pct, charging), low ? lowColor : normal, 24));
        if (low) {
            dayPart.setText(c.getString(R.string.kit_battery_pct, pct));
            dayPart.setTextColor(c.getColor(lowColor));
        } else {
            dayPart.setText(SpokenTime.dayPartWord(now));
            dayPart.setTextColor(c.getColor(night ? R.color.night_accent : R.color.ink_soft));
        }
        right.setContentDescription(spokenWhereAndWhen());
        applyTakeover(currentTakeover());
    }

    static int batteryIconRes(int pct, boolean charging) {
        if (charging) return pct >= 100 ? R.drawable.ic_battery_full : R.drawable.ic_battery_charging_full;
        if (pct < 0) return R.drawable.ic_battery_3_bar;
        if (pct <= StatusCenter.BATTERY_LOW) return R.drawable.ic_battery_alert;
        if (pct >= 95) return R.drawable.ic_battery_full;
        if (pct > 60) return R.drawable.ic_battery_5_bar;
        if (pct > 35) return R.drawable.ic_battery_3_bar;
        return R.drawable.ic_battery_1_bar;
    }

    private StatusCenter.Takeover currentTakeover() {
        StatusCenter.Takeover t = StatusCenter.titleTakeover(getContext());
        if (t == StatusCenter.Takeover.CALL && suppressCall) return StatusCenter.Takeover.NONE;
        if (t == StatusCenter.Takeover.NOTICE && suppressNotice) return StatusCenter.Takeover.NONE;
        return t;
    }

    private void applyTakeover(StatusCenter.Takeover t) {
        if (t == shown) return;
        boolean first = shown == null;
        shown = t;
        Context c = getContext();
        switch (t) {
            case CALL:
                showKey(Key.Kind.GO, R.drawable.ic_call, R.string.kit_takeover_call_1, R.string.kit_takeover_call_2,
                        () -> TelecomHelper.backToCall(activity));
                break;
            case NOTICE:
                showKey(Key.Kind.ATTENTION, R.drawable.ic_warning, R.string.kit_takeover_notice_1,
                        R.string.kit_takeover_notice_2, this::openNotice);
                break;
            case BATTERY10:
                // Only her tap speaks here: PowerWatcher says the warning once, and it keeps quiet
                // mode, the screen-off state and calls in mind.
                showKey(Key.Kind.ENERGY, R.drawable.ic_power, R.string.kit_takeover_battery_1,
                        R.string.kit_takeover_battery_2,
                        () -> VoiceSpeaker.speak(c, c.getString(R.string.kit_battery_spoken)));
                break;
            default:
                takeoverKey.setVisibility(INVISIBLE);
                titleColumn.setVisibility(VISIBLE);
                break;
        }
        if (first) return;
        Ui.crossfadeIn(t == StatusCenter.Takeover.NONE ? titleColumn : takeoverKey);
        // Only the screen she is looking at locks and chimes; screens behind it change silently.
        // A notice already chimes from NoticeCenter, and the battery key never chimes.
        if (!activity.hasWindowFocus()) return;
        GuardedRoot.lock(activity, Ui.LOCK_AFTER_REBUILD_MS);
        if (t != StatusCenter.Takeover.BATTERY10 && t != StatusCenter.Takeover.NOTICE) Ui.softChime(c);
    }

    private void showKey(Key.Kind kind, int iconRes, int line1, int line2, Runnable onPress) {
        Context c = getContext();
        // The kind is fixed per key, so a new key replaces the old one in the same slot.
        Key fresh = Ui.key(activity, kind, Key.Size.SECONDARY_2LINE, iconRes,
                c.getString(line1), c.getString(line2), onPress);
        fresh.setLabelSize(22, 20);
        fresh.setPadding(takeoverKey.getPaddingLeft(), takeoverKey.getPaddingTop(),
                takeoverKey.getPaddingRight(), takeoverKey.getPaddingBottom());
        FrameLayout parent = (FrameLayout) takeoverKey.getParent();
        int index = parent.indexOfChild(takeoverKey);
        parent.removeViewAt(index);
        parent.addView(fresh, index, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        takeoverKey = fresh;
        titleColumn.setVisibility(INVISIBLE);
    }

    private void openNotice() {
        activity.startActivity(new Intent(activity, NoticeActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP));
    }

    private String spokenWhereAndWhen() {
        String t = titleText == null ? "" : titleText.toString().trim();
        String place = t.isEmpty() ? t : t.substring(0, 1).toUpperCase(Language.locale()) + t.substring(1).toLowerCase(Language.locale());
        return getContext().getString(R.string.kit_you_are_in, place, SpokenTime.timeSentence(Calendar.getInstance()));
    }

    private void speakWhereAndWhen() {
        VoiceSpeaker.speak(getContext(), spokenWhereAndWhen());
    }

    private Drawable background(Context c) {
        ColorDrawable bg = new ColorDrawable(c.getColor(night ? R.color.night : R.color.page));
        ColorDrawable rule = new ColorDrawable(c.getColor(night ? R.color.rule_on_night : R.color.ink));
        LayerDrawable d = new LayerDrawable(new Drawable[]{bg, rule});
        d.setLayerGravity(1, Gravity.BOTTOM | Gravity.FILL_HORIZONTAL);
        d.setLayerHeight(1, Ui.dp(c, RULE_DP));
        return d;
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        IntentFilter f = new IntentFilter();
        f.addAction(Intent.ACTION_TIME_TICK);
        f.addAction(Intent.ACTION_TIME_CHANGED);
        f.addAction(Intent.ACTION_TIMEZONE_CHANGED);
        f.addAction(Intent.ACTION_BATTERY_CHANGED);
        f.addAction(StatusCenter.ACTION_CHANGED);
        f.addAction(NoticeCenter.ACTION_NOTICES_CHANGED);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            getContext().registerReceiver(updates, f, Context.RECEIVER_NOT_EXPORTED);
        } else {
            getContext().registerReceiver(updates, f);
        }
        receiverOn = true;
        refresh(null);
    }

    @Override
    protected void onDetachedFromWindow() {
        if (receiverOn) {
            try {
                getContext().unregisterReceiver(updates);
            } catch (RuntimeException ignored) {}
            receiverOn = false;
        }
        super.onDetachedFromWindow();
    }

    @Override
    public void onWindowFocusChanged(boolean hasWindowFocus) {
        super.onWindowFocusChanged(hasWindowFocus);
        if (hasWindowFocus) refresh(null);
    }
}
