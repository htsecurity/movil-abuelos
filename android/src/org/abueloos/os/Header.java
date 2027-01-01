package org.abueloos.os;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.Intent;
import android.text.format.DateFormat;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import java.util.Calendar;

/**
 * The home band (§5.5), on night: the big clock with the battery (icon + number, nothing else)
 * under it on the left; the weekday, the date and the part of the day on the right. Tapping the
 * left says the time and the date. While her position is shared, the part of the day gives way to
 * «Dejar de compartir». Holding the right column 4 s asks HomeActivity for the family
 * panel (HomeActivity refuses during a call). The battery is never spoken from here.
 */
final class Header {
    private static final int PAD_SIDE_DP = 12;
    private static final int PAD_VERT_DP = 4;
    /** 8 dp, not 12: at 360 (and 400) a 12 dp gap cuts «30 de septiembre» / «POR LA MAÑANA». */
    private static final int COLUMN_GAP_DP = 8;
    /**
     * The clock on compact screens: 44 sp, not the kit's 50 (departure from §4.2/§5.5). With «H:mm»
     * and the 8 dp gap, the widest clock («20:00», 126.9 dp) leaves 177 dp, so the widest date
     * («30 de septiembre», 167.3 dp at 20 sp) keeps 5.8 % slack every minute of the year. At 50 sp
     * the right column was cut in up to 677 minutes a day (PIL sweep on the bundled TTFs).
     */
    private static final float CLOCK_COMPACT_SP = 44f;
    private static final int BATTERY_ICON_DP = 24;
    private static final float WEEKDAY_SP = 24f;
    private static final float LINE_SP = 22f;
    private static final float LINE_FLOOR_SP = 20f;
    /** «Dejar de compartir»: 48 dp is what the band leaves under the day and the date. */
    private static final int SHARING_DP = 48;
    private static final int SHARING_RADIUS_DP = 10;
    private static final float SHARING_FLOOR_SP = 13f;
    private static final float SHARING_DATE_FLOOR_SP = 14f;

    final LinearLayout view;
    private final Context c;
    private final LinearLayout left;
    private final TextView clock;
    private final ImageView batteryIcon;
    private final TextView batteryText;
    private final TextView weekday;
    private final TextView date;
    private final TextView dayPart;

    @SuppressLint("ClickableViewAccessibility")
    Header(Context c, Runnable onHiddenFamilyHoldStart, Runnable onHiddenFamilyHoldCancel, Runnable onStopSharing,
           Runnable onRingHere) {
        this.c = c;
        view = new LinearLayout(c);
        view.setOrientation(LinearLayout.HORIZONTAL);
        view.setGravity(Gravity.CENTER_VERTICAL);
        view.setBackground(Ui.rounded(c, R.color.night, Ui.RADIUS_KEY_DP));
        int side = Ui.dp(c, PAD_SIDE_DP);
        int vert = Ui.dp(c, PAD_VERT_DP);
        view.setPadding(side, vert, side, vert);

        left = new LinearLayout(c);
        left.setOrientation(LinearLayout.VERTICAL);
        left.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        clock = Ui.text(c, "", Ui.Type.CLOCK, R.color.on_night);
        if (Ui.isCompact(c)) fixed(clock, CLOCK_COMPACT_SP);
        clock.setMaxLines(1);
        clock.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        left.addView(clock, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        LinearLayout batteryRow = new LinearLayout(c);
        batteryRow.setOrientation(LinearLayout.HORIZONTAL);
        batteryRow.setGravity(Gravity.CENTER_VERTICAL);
        batteryIcon = new ImageView(c);
        batteryIcon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(Ui.dp(c, BATTERY_ICON_DP), Ui.dp(c, BATTERY_ICON_DP));
        ilp.setMarginEnd(Ui.dp(c, 6));
        batteryRow.addView(batteryIcon, ilp);
        batteryText = fixed(Ui.text(c, "", Ui.Type.CAPTION, R.color.night_ok), LINE_SP);
        batteryText.setMaxLines(1);
        batteryText.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        batteryRow.addView(batteryText);
        left.addView(batteryRow, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        // The whole left column is the tap target (the clock alone is under 64 dp).
        Ui.onRakuTap(left, this::sayTimeAndDate);
        view.addView(left, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.MATCH_PARENT));

        // Hidden 4-second hold for the family, on the whole column. Not a key: no click, no pressed look.
        LinearLayout right = new LinearLayout(c) {
            private final KeyTouch hold = new KeyTouch(0L);

            @Override
            public boolean dispatchTouchEvent(MotionEvent e) {
                int action = e.getActionMasked();
                if (action == MotionEvent.ACTION_DOWN) {
                    hold.touched(e.getEventTime());
                    onHiddenFamilyHoldStart.run();
                }
                if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                    onHiddenFamilyHoldCancel.run();
                    // The hold opened the panel: letting go is not a tap on «Dejar de compartir».
                    if (hold.stayed(e.getEventTime(), HomeActivity.FAMILY_HOLD_MS)) {
                        e.setAction(MotionEvent.ACTION_CANCEL);
                    }
                }
                super.dispatchTouchEvent(e);
                return true;
            }
        };
        right.setOrientation(LinearLayout.VERTICAL);
        right.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
        weekday = fixed(Ui.text(c, "", Ui.Type.TITLE, R.color.night_accent), WEEKDAY_SP);
        weekday.setMaxLines(1);
        date = shrinking(Ui.text(c, "", Ui.Type.CAPTION, R.color.night_accent));
        dayPart = shrinking(Ui.text(c, "", Ui.Type.CAPTION, R.color.night_accent));
        for (TextView t : new TextView[]{weekday, date, dayPart}) {
            t.setGravity(Gravity.END);
            right.addView(t, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT));
        }
        // HomeActivity builds the band again when this changes (contentKey).
        if (LocationConsent.allowed(c)) addSharing(right, onStopSharing);
        if (ChurchQuiet.active(c)) {
            // Keep the location stop button, clock, family hold and all three favourite faces.
            weekday.setVisibility(View.GONE);
            date.setVisibility(View.GONE);
            dayPart.setVisibility(View.GONE);
            TextView silence = Ui.autoText(c, c.getString(R.string.church_here), Ui.Type.CAPTION,
                    R.color.night, 2, SHARING_FLOOR_SP);
            silence.setGravity(Gravity.CENTER);
            silence.setBackground(Ui.rounded(c, R.color.night_ok, SHARING_RADIUS_DP));
            Ui.setDescription(silence, c.getString(R.string.church_here_description));
            Ui.onRakuTap(silence, onRingHere);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1);
            lp.bottomMargin = Ui.dp(c, 4);
            right.addView(silence, 0, lp);
        }
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f);
        rlp.setMarginStart(Ui.dp(c, COLUMN_GAP_DP));
        view.addView(right, rlp);
    }

    /**
     * While the location is accepted the band says so, and one tap ends it (after a question),
     * without the family's number. It takes the place of the part of the day.
     */
    private void addSharing(LinearLayout right, Runnable onStopSharing) {
        dayPart.setVisibility(View.GONE);
        int line = (heightPx(c) - view.getPaddingTop() - view.getPaddingBottom() - Ui.dp(c, SHARING_DP)) / 2;
        for (TextView t : new TextView[]{weekday, date}) {
            t.getLayoutParams().height = line;
            t.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
            t.setAutoSizeTextTypeUniformWithConfiguration(Math.round(Ui.textPx(c, SHARING_DATE_FLOOR_SP, false)),
                    Math.round(Ui.textPx(c, t == weekday ? WEEKDAY_SP : LINE_SP, false)), 1, TypedValue.COMPLEX_UNIT_PX);
        }
        boolean seen = LocationConsent.reachesFamily(c);
        TextView sharing = Ui.autoText(c, c.getString(seen ? R.string.home_sharing : R.string.home_accepted),
                Ui.Type.MICRO, R.color.attention_ink, 2, SHARING_FLOOR_SP);
        int pad = Ui.dp(c, 4);
        sharing.setPadding(pad, 0, pad, 0);
        sharing.setGravity(Gravity.CENTER);
        sharing.setBackground(Ui.rounded(c, R.color.attention_bg, SHARING_RADIUS_DP));
        Ui.setDescription(sharing, c.getString(seen ? R.string.home_sharing_description : R.string.home_accepted_description));
        Ui.onRakuTap(sharing, onStopSharing);
        right.addView(sharing, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(c, SHARING_DP)));
    }

    /** The band's total height: 120 | 108 dp. */
    static int heightPx(Context c) {
        return Ui.dp(c, 120, 108);
    }

    /** "Son las cinco y cuarto de la tarde. Hoy es martes, 8 de diciembre." */
    static String spokenNow(Calendar now) {
        return SpokenTime.now(now);
    }

    /** The time and date, then today's and tomorrow's agenda (at most 3 each; nothing when empty). */
    private void sayTimeAndDate() {
        java.time.LocalDate today = java.time.LocalDate.now();
        java.time.ZoneId zone = java.time.ZoneId.systemDefault();
        String agenda = EventSayings.clockTail(EventScheduler.eventsOn(c, today),
                EventScheduler.eventsOn(c, today.plusDays(1)), today, zone);
        String said = spokenNow(Calendar.getInstance());
        VoiceSpeaker.speak(c, agenda.isEmpty() ? said : said + " " + agenda);
    }

    void refreshClock() {
        Calendar now = Calendar.getInstance();
        // es-ES writes «8:05», not «08:05»: the leading zero costs 20 dp the right column needs.
        String pattern = DateFormat.is24HourFormat(c) ? "H:mm" : "h:mm";
        clock.setText(new SimpleDateFormat(pattern, Language.locale()).format(now.getTime()));
        String day = new SimpleDateFormat("EEEE", Language.locale()).format(now.getTime());
        weekday.setText(day.substring(0, 1).toUpperCase(Language.locale()) + day.substring(1));
        date.setText(new SimpleDateFormat(Language.italian() ? "d MMMM" : "d 'de' MMMM", Language.locale()).format(now.getTime()));
        dayPart.setText(SpokenTime.dayPartPhrase(now));
        left.setContentDescription(spokenNow(now));
    }

    /** Icon + number only (D25): no «Cargando», no word. At 20 % or less, not charging, both turn battery_low_on_night. */
    void refreshBattery(Intent status) {
        Intent s = status != null ? status : StatusCenter.stickyBattery(c);
        int pct = StatusCenter.batteryPercent(s);
        if (pct < 0) return;
        boolean charging = StatusCenter.isCharging(s);
        boolean low = pct <= StatusCenter.BATTERY_LOW && !charging;
        int color = low ? R.color.battery_low_on_night : R.color.night_ok;
        batteryIcon.setImageDrawable(Ui.icon(c, TitleBar.batteryIconRes(pct, charging), color, BATTERY_ICON_DP));
        batteryText.setText(c.getString(R.string.kit_battery_pct, pct));
        batteryText.setTextColor(c.getColor(color));
    }

    /** Fixed chrome: the band never follows the font scale. */
    private static TextView fixed(TextView t, float sp) {
        t.setTextSize(TypedValue.COMPLEX_UNIT_PX, Ui.textPx(t.getContext(), sp, false));
        return t;
    }

    /** 22 sp, shrinking to 20 sp on one line (date, part of the day). */
    private static TextView shrinking(TextView t) {
        Context c = t.getContext();
        fixed(t, LINE_SP);
        t.setMaxLines(1);
        t.setAutoSizeTextTypeUniformWithConfiguration(Math.round(Ui.textPx(c, LINE_FLOOR_SP, false)),
                Math.round(Ui.textPx(c, LINE_SP, false)), 1, TypedValue.COMPLEX_UNIT_PX);
        return t;
    }
}
