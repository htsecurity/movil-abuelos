package org.abueloos.os;

import android.app.Activity;
import android.app.KeyguardManager;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.media.Ringtone;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.File;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;

/**
 * Tu medicina (spec §6.16): the photo of the box the family took (or the 3D pill organiser), the
 * medicine's name, and two keys: SÍ («ya me la he tomado») and AVÍSAME LUEGO («dentro de 15
 * minutos»). No home key, on purpose: back and the system home key both mean AVÍSAME LUEGO, so
 * today's dose is never lost silently. The fasting variant (D18) has one key, ENTENDIDO.
 * Sound: the chime, then the family's recording (or the voice). Only vibration in a church or
 * doctor quiet zone; nothing at all during a call (the screen waits and shows afterwards).
 */
public final class ReminderActivity extends Activity {
    public static final String EXTRA_POST_CALL = "post_call";
    public static final String EXTRA_LOUD_ALARM = "loud_alarm";
    /** The day of the dose it asks about ("2026-12-07"): after midnight, still the evening's. */
    static final String EXTRA_DOSE_DAY = "dose_day";
    /** The family menu's sample screens: never saved, armed or sent. */
    static final String DEMO_ID = "demo";
    static final String DEMO_FASTING_ID = "demo_fasting";

    /** A second showing of the same reminder within this time makes no sound (post-call hook + resume). */
    private static final long ANNOUNCE_GAP_MS = 30_000L;
    /** The chime plays this long before the voice starts. */
    private static final long CHIME_MS = 2500L;
    private static final long[] QUIET_VIBRATION = {0, 700, 400, 700, 400, 700};
    /** Reminder screens created and not yet destroyed (main thread only). */
    private static int alive = 0;
    /** Reminder screens she can see now (read by the family's orders on their own thread). */
    private static volatile int onScreen = 0;
    private static final int PHOTO_MAX_PX = 1280;
    private static final int CARD_PADDING_DP = 12;
    private static final float NAME_MAX_SP = 28f;
    private static final float NAME_FASTING_SP = 24f;
    private static final float NAME_FLOOR_SP = 24f;
    /** A newcomer alarm waits this long while another reminder's alarm round is on screen. */
    private static final int BUSY_RETRY_MIN = 2;
    /** While the screen is stopped (power key, asleep), how often it checks for a call covering it. */
    private static final long STOPPED_CALL_POLL_MS = 1500L;
    private static final String STATE_DONE = "done";
    private static final String STATE_ID = "item_id";
    private static final String STATE_ALARM_ROUND = "alarm_round";
    private static final String STATE_ANNOUNCED_AT = "announced_at";

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable afterChime = this::playVoice;
    private final Runnable watchForCall = this::checkCallWhileStopped;

    private AbueloStore.ReminderItem item;
    /** The day of the dose on screen; her yes is for that one until the hour of the next one (dayAnswered). */
    private String doseDay;
    /** The screen's job is over: answered, snoozed, or put off until a call ends. */
    private boolean done;
    /** This reminder came from an alarm (first ring or repeat), not from a post-call or screen-on show. */
    private boolean alarmRound;
    private long lastAnnounceAt;
    /** The reminder this screen showed before the system recreated it (night mode, font size). */
    private String restoredId;
    private MediaPlayer voicePlayer;
    private Ringtone chime;
    /** This screen's own focus for the chime and the family recording (never shared with speech). */
    private android.media.AudioFocusRequest alarmFocus;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        alive++;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            KeyguardManager km = getSystemService(KeyguardManager.class);
            setShowWhenLocked(km!=null && !km.isKeyguardSecure());
            setTurnScreenOn(true);
            if (km != null&&!km.isDeviceSecure()) km.requestDismissKeyguard(this, null);
        }
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        Ui.onBack(this, this::onLater);
        if (savedInstanceState != null) {
            if (savedInstanceState.getBoolean(STATE_DONE)) {
                // Recreated during the closing sheet: the job is done, the sheet is gone.
                finishQuietly();
                return;
            }
            restoredId = savedInstanceState.getString(STATE_ID);
            alarmRound = savedInstanceState.getBoolean(STATE_ALARM_ROUND);
            lastAnnounceAt = savedInstanceState.getLong(STATE_ANNOUNCED_AT);
        }
        present(getIntent());
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putBoolean(STATE_DONE, done);
        if (item != null) out.putString(STATE_ID, item.id);
        out.putBoolean(STATE_ALARM_ROUND, alarmRound);
        out.putLong(STATE_ANNOUNCED_AT, lastAnnounceAt);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (!done) present(intent); // present() keeps the intent only if it takes the screen
    }

    /** Shows (or rings again for) the reminder the intent names. */
    private void present(Intent intent) {
        String id = intent != null ? intent.getStringExtra(SystemEventReceiver.EXTRA_REMINDER_ID) : null;
        boolean loud = intent != null && intent.getBooleanExtra(EXTRA_LOUD_ALARM, false);
        boolean afterCall = intent != null && intent.getBooleanExtra(EXTRA_POST_CALL, false);
        AbueloStore.ReminderItem found = findById(id);
        if (found == null) {
            // Deleted by the family, or nothing due: never show a reminder for nothing.
            if (item == null) finishQuietly();
            return;
        }
        String day = intent != null ? intent.getStringExtra(EXTRA_DOSE_DAY) : null;
        if (day == null) day = ReminderScheduler.doseDay(found); // from a version that did not say it
        if (StatusCenter.callOnItsWay(this)) {
            // Never over a call or its countdown: no sound, no screen. It shows when the call ends.
            if (!isDemo(found)) ReminderScheduler.deferForCall(this, found, loud, day);
            if (item == null || item.id.equals(found.id)) finishQuietly();
            return;
        }
        if (isStale(found, loud, day)) {
            if (item == null || item.id.equals(found.id)) finishQuietly();
            return;
        }
        if (item != null && !done && !item.id.equals(found.id) && !yieldScreenTo(found, loud, day)) return;
        setIntent(intent); // a recreated screen shows this reminder again
        boolean sameItem = item != null && item.id.equals(found.id);
        boolean restored = item == null && found.id.equals(restoredId);
        restoredId = null;
        item = found;
        doseDay = day;
        if (!sameItem) {
            if (!restored) {
                lastAnnounceAt = 0L;
                alarmRound = false;
            }
            build();
        }
        if (loud) {
            alarmRound = true;
            AbueloCoreService.enforceSafeState(this, "medication_alarm");
        }
        // Only the scheduler's own show after a call of an alarm round sends both extras; the
        // in-call service's post-call hook sends EXTRA_POST_CALL alone, for a dose that may not be due yet.
        if (afterCall && loud && !isDemo(item)) ReminderScheduler.startRepeats(this, item, day);
        announce(loud);
        refreshKeepScreenOn();
    }

    /**
     * Nothing to show: that day's dose is already taken (a recreated screen, a late post-call show), or a
     * fasting alarm or repeat arrives after the test. Home's fasting banner (not loud) still opens it.
     */
    private boolean isStale(AbueloStore.ReminderItem found, boolean loud, String day) {
        if (isDemo(found)) return false;
        if (!found.fastingAlert) return ReminderScheduler.isTaken(found, day);
        if (!loud || ReminderScheduler.fastingAhead(found, Calendar.getInstance())) return false;
        ReminderScheduler.skipToNextDay(this, found, day);
        return true;
    }

    /**
     * A second reminder arrives while one is on screen. The one she is looking at stays while its
     * alarm round lasts, and a newcomer alarm comes back in BUSY_RETRY_MIN. A newcomer that is not an
     * alarm (post-call, screen-on) is dropped: its own alarm comes later. Once the shown reminder has
     * given up (or was never an alarm), a newcomer alarm takes the screen. A given-up reminder is not
     * snoozed again: it is already recorded as unanswered, and two of them would ring all day.
     */
    private boolean yieldScreenTo(AbueloStore.ReminderItem found, boolean loud, String day) {
        if (!loud) return false;
        boolean shownStillRinging = alarmRound && (isDemo(item) || !ReminderScheduler.hasGivenUp(this, item.id, doseDay));
        if (shownStillRinging) {
            if (!isDemo(found)) ReminderScheduler.snoozeMinutes(this, found.id, BUSY_RETRY_MIN, day);
            return false;
        }
        stopAudio();
        return true;
    }

    // =============================================================================================
    // Layout (§6.16, appendix A «medicina»)
    // =============================================================================================

    private void build() {
        boolean fasting = item.fastingAlert;
        LinearLayout content = Ui.screen(this,
                getString(fasting ? R.string.reminder_title_fasting : R.string.reminder_title), false);

        ScreenRules.Medicine size = Ui.rules(this).medicine(fasting);

        content.addView(buildPhotoCard(fasting), new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        CharSequence nameText = fasting ? getString(R.string.reminder_fasting_name) : item.title.toUpperCase(Language.locale());
        TextView name = Ui.text(this, nameText, Ui.Type.TITLE, R.color.ink);
        float nameMax = fasting ? NAME_FASTING_SP : NAME_MAX_SP;
        name.setTextSize(TypedValue.COMPLEX_UNIT_PX, Ui.textPx(this, nameMax, false));
        if (nameMax > NAME_FLOOR_SP) {
            name.setAutoSizeTextTypeUniformWithConfiguration(Math.round(Ui.textPx(this, NAME_FLOOR_SP, false)),
                    Math.round(Ui.textPx(this, nameMax, false)), 1, TypedValue.COMPLEX_UNIT_PX);
        }
        name.setMaxLines(2);
        name.setEllipsize(TextUtils.TruncateAt.END);
        name.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(this, size.name));
        nlp.topMargin = Ui.gapPx(this);
        content.addView(name, nlp);

        TextView howto = Ui.autoText(this, howtoText(), Ui.Type.CAPTION, R.color.ink_soft, size.hourLines);
        howto.setEllipsize(TextUtils.TruncateAt.END);
        howto.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        content.addView(howto, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(this, size.hour)));

        Key yes = fasting
                ? Ui.key(this, Key.Kind.GO, Key.Size.PRIMARY_2LINE, R.drawable.ic_check,
                        getString(R.string.reminder_fasting_ok), getString(R.string.reminder_fasting_ok_sub), this::onYes)
                : Ui.key(this, Key.Kind.GO, Key.Size.PRIMARY_2LINE, R.drawable.ic_check,
                        getString(R.string.reminder_yes), getString(R.string.reminder_yes_sub), this::onYes);
        LinearLayout.LayoutParams ylp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(this, size.yes));
        ylp.topMargin = Ui.gapPx(this);
        content.addView(yes, ylp);

        if (!fasting) {
            Key later = Ui.key(this, Key.Kind.NEUTRAL, Key.Size.SECONDARY_2LINE, R.drawable.ic_schedule,
                    getString(R.string.reminder_later), getString(R.string.reminder_later_sub), this::onLater);
            LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(this, size.later));
            llp.topMargin = Ui.dp(this, size.apart);
            content.addView(later, llp);
        }
    }

    /** White card with the ink edge: the family's photo of the box, else the 3D art. */
    private View buildPhotoCard(boolean fasting) {
        FrameLayout card = new FrameLayout(this);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(getColor(R.color.surface));
        bg.setStroke(Ui.dp(this, Ui.EDGE_DP), getColor(R.color.ink));
        bg.setCornerRadius(Ui.dp(this, Ui.RADIUS_KEY_DP));
        card.setBackground(bg);
        int pad = Ui.dp(this, CARD_PADDING_DP);
        card.setPadding(pad, pad, pad, pad);

        ImageView img = new ImageView(this);
        img.setScaleType(ImageView.ScaleType.FIT_CENTER);
        Bitmap photo = fasting ? null : loadBoxPhoto(item.boxPhotoPath);
        if (photo != null) {
            img.setImageBitmap(photo);
            img.setContentDescription(getString(R.string.reminder_photo_described));
        } else {
            img.setImageResource(fasting ? R.drawable.nb_reminder_ayunas : R.drawable.nb_reminder_pills);
            img.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        }
        card.addView(img, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        return card;
    }

    /** «Agua sí. Comida no.», the sample's «Una con el desayuno», else the dose time in words. */
    private CharSequence howtoText() {
        if (item.fastingAlert) return getString(R.string.reminder_fasting_howto);
        if (DEMO_ID.equals(item.id)) return getString(R.string.reminder_demo_howto);
        Calendar dose = doseTime(item);
        // Without the part of the day: «A las nueve menos cuarto de la mañana» does not fit 360 dp.
        return dose == null ? "" : capitalize(getString(R.string.reminder_at_time, clockWords(dose)));
    }

    // =============================================================================================
    // Keys and back
    // =============================================================================================

    /** SÍ / ENTENDIDO: apuntado, then «¡MUY BIEN, CARMEN!» for 2 s. */
    private void onYes() {
        if (done || item == null) return;
        done = true;
        stopAudio();
        final AbueloStore.ReminderItem target = item;
        if (!isDemo(target)) {
            final String day = ReminderScheduler.dayAnswered(target, doseDay);
            ReminderScheduler.confirm(this, target, day);
            new Thread(() -> FamilySyncClient.reportReminderConfirmed(getApplicationContext(), target.id, day),
                    "confirm-med").start();
        }
        String elder = AbueloStore.greetingName(this).toUpperCase(Language.locale());
        Sheet.confirm(this, R.drawable.ic_check, elder.isEmpty() ? getString(R.string.reminder_done_short) : getString(R.string.reminder_done_title, elder),
                getString(R.string.reminder_done_sentence), Ui.CONFIRM_SHEET_MS, this::finish);
        speakInsteadOfSheet(R.string.reminder_spoken_done);
    }

    /**
     * AVÍSAME LUEGO and back: rings again in 15 min, then «TE AVISO A LAS NUEVE Y CUARTO» for 2 s.
     * A fasting alert is never snoozed past its test: back then just closes it.
     */
    private void onLater() {
        if (done || item == null) return;
        done = true;
        stopAudio();
        boolean snoozed = isDemo(item) || ReminderScheduler.snoozeOrSkip(this, item, ReminderScheduler.SNOOZE_MIN, doseDay);
        if (!snoozed) {
            VoiceSpeaker.stop();
            finish();
            return;
        }
        Calendar when = Calendar.getInstance();
        when.add(Calendar.MINUTE, ReminderScheduler.SNOOZE_MIN);
        String title = getString(R.string.reminder_later_title, clockWords(when).toUpperCase(Language.locale()));
        Sheet.confirm(this, R.drawable.ic_schedule, title, null, Ui.CONFIRM_SHEET_MS, this::finish);
        speakInsteadOfSheet(R.string.reminder_spoken_later);
    }

    /**
     * The sheet speaks its own text; the spec's shorter line replaces it, and in a church or doctor
     * quiet zone nothing is said. (A silent Sheet.confirm is a kit request.)
     */
    private void speakInsteadOfSheet(int spokenRes) {
        VoiceSpeaker.stop();
        if (!AbueloStore.otherQuietActive(this)) VoiceSpeaker.speak(this, getString(spokenRes));
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        Ui.dispatchBack(this);
    }

    /** The system home key (kiosk): she went away, so it counts as AVÍSAME LUEGO, without the sheet. */
    @Override
    protected void onUserLeaveHint() {
        super.onUserLeaveHint();
        // The call screen is launched without NO_USER_ACTION, so a call also lands here: onStop handles it.
        if (done || item == null || StatusCenter.isInCall(this)) return;
        done = true;
        stopAudio();
        VoiceSpeaker.stop();
        if (!isDemo(item)) ReminderScheduler.snoozeOrSkip(this, item, ReminderScheduler.SNOOZE_MIN, doseDay);
        finish();
    }

    // =============================================================================================
    // Lifecycle: calls cover the screen; the screen must never vanish unanswered
    // =============================================================================================

    /**
     * A call covered the screen. It never stays under the call: an alarm arriving for it later would
     * clear the call screen (same task, CLEAR_TOP). The scheduler shows it again once the call ends.
     */
    @Override
    protected void onStart() {
        super.onStart();
        onScreen++;
        main.removeCallbacks(watchForCall);
    }

    @Override
    protected void onStop() {
        super.onStop();
        onScreen = Math.max(0, onScreen - 1);
        if (done || item == null || isFinishing()) return;
        if (StatusCenter.isInCall(this)) {
            leaveForCall();
        } else {
            // Stopped without a call (power key, asleep): a call coming later gives no callback.
            main.postDelayed(watchForCall, STOPPED_CALL_POLL_MS);
        }
    }

    private void checkCallWhileStopped() {
        if (done || item == null || isFinishing()) return;
        if (StatusCenter.isInCall(this)) {
            leaveForCall();
        } else {
            main.postDelayed(watchForCall, STOPPED_CALL_POLL_MS);
        }
    }

    private void leaveForCall() {
        stopAudio();
        if (!isDemo(item)) ReminderScheduler.deferForCall(this, item, alarmRound, doseDay);
        finishQuietly();
    }

    @Override
    protected void onDestroy() {
        stopAudio();
        main.removeCallbacksAndMessages(null);
        if (!done && item != null && !isDemo(item) && !isChangingConfigurations()) {
            // Closed by something else (the home screen after a call, the system): keep today's dose.
            if (StatusCenter.isInCall(this)) {
                ReminderScheduler.deferForCall(this, item, alarmRound, doseDay);
            } else {
                ReminderScheduler.snoozeOrSkip(this, item, ReminderScheduler.SNOOZE_MIN, doseDay);
            }
        }
        alive = Math.max(0, alive - 1);
        super.onDestroy();
    }

    /** True while a medicine reminder is on screen: her agenda's voice waits for it (docs/AGENDA.md). */
    static boolean isShowing() {
        return alive > 0;
    }

    /** True while she can see one; not with the screen asleep on a reminder that has given up. */
    static boolean isOnScreen() {
        return onScreen > 0;
    }

    private void finishQuietly() {
        done = true;
        finish();
    }

    /** After the last repeat the screen may sleep; it is still there when she turns it on. */
    private void refreshKeepScreenOn() {
        if (item != null && !isDemo(item) && ReminderScheduler.hasGivenUp(this, item.id, doseDay)) {
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        } else {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
    }

    // =============================================================================================
    // Sound: chime, then the family's recording (or the voice); vibration only in a quiet zone
    // =============================================================================================

    private void announce(boolean loud) {
        long now = SystemClock.uptimeMillis();
        if (lastAnnounceAt != 0L && now - lastAnnounceAt < ANNOUNCE_GAP_MS) return;
        lastAnnounceAt = now;
        if (item.fastingAlert) ReminderScheduler.markFastingShown(this, item.id);
        stopAudio();
        if (AbueloStore.otherQuietActive(this)) {
            vibrate();
            return;
        }
        if (loud && playChime()) {
            main.postDelayed(afterChime, CHIME_MS);
        } else {
            playVoice();
        }
    }

    private boolean playChime() {
        try {
            Uri uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM);
            if (uri == null) uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION);
            chime = RingtoneManager.getRingtone(this, uri);
            if (chime == null) return false;
            chime.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .build());
            takeFocus();
            chime.play();
            return true;
        } catch (RuntimeException e) {
            android.util.Log.w("AbueloReminders", "chime unavailable", e);
            return false;
        }
    }

    private void playVoice() {
        stopChime();
        if (item == null || done) return;
        if (StatusCenter.callOnItsWay(this)) return;
        if(StatusCenter.privateLock(this)){
            releaseFocus();
            VoiceSpeaker.speakAmbientOnAlarm(this,AppText.get(R.string.reminder_unlock));
            return;
        }
        if (playFamilyRecording(item)) return;
        releaseFocus(); // the voice takes its own
        VoiceSpeaker.speakAmbientOnAlarm(this, spokenText(item)); // alarm stream: always at the top
    }

    private boolean playFamilyRecording(AbueloStore.ReminderItem r) {
        if (r.voicePath == null || r.voicePath.isEmpty() || !new File(r.voicePath).exists()) return false;
        try {
            MediaPlayer player = new MediaPlayer();
            voicePlayer = player;
            player.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build());
            player.setDataSource(r.voicePath);
            player.setOnCompletionListener(mp -> stopAudio());
            player.prepare();
            takeFocus();
            player.start();
            return true;
        } catch (IOException | RuntimeException e) {
            android.util.Log.w("AbueloReminders", "family recording unavailable, using the voice", e);
            stopPlayer();
            return false;
        }
    }

    private String spokenText(AbueloStore.ReminderItem r) {
        String elder = AbueloStore.greetingName(this);
        if (elder.isEmpty()) {
            if (r.fastingAlert) return getString(R.string.reminder_fasting_short);
            return getString(R.string.reminder_dose_short, SpokenTime.timeSentence(Calendar.getInstance()), doseObject(r.title));
        }
        if (r.fastingAlert) return getString(R.string.reminder_spoken_fasting, elder);
        String now = SpokenTime.timeSentence(Calendar.getInstance());
        return getString(R.string.reminder_spoken_dose, elder, lowerFirst(now), doseObject(r.title));
    }

    /** «la pastilla de la tensión», «tu medicina: sintrom». */
    private String doseObject(String title) {
        String t = title == null ? "" : title.trim().toLowerCase(Language.locale());
        if (t.isEmpty()) return getString(R.string.reminder_dose_default);
        for (String a : getResources().getStringArray(R.array.reminder_dose_articles)) {
            if (t.startsWith(a + " ")) return t;
        }
        for (String f : getResources().getStringArray(R.array.reminder_dose_feminine_words)) {
            if (t.startsWith(f)) return getString(R.string.reminder_dose_feminine, t);
        }
        return getString(R.string.reminder_dose_named, t);
    }

    private void vibrate() {
        try {
            Vibrator v = getSystemService(Vibrator.class);
            if (v == null || !v.hasVibrator()) return;
            // As an alarm, so it follows the alarm vibration setting, not the media one.
            v.vibrate(VibrationEffect.createWaveform(QUIET_VIBRATION, -1),
                    new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build());
        } catch (RuntimeException e) {
            android.util.Log.w("AbueloReminders", "vibration unavailable", e);
        }
    }

    private void stopAudio() {
        main.removeCallbacks(afterChime);
        stopChime();
        stopPlayer();
        releaseFocus();
    }

    private void stopChime() {
        try {
            if (chime != null && chime.isPlaying()) chime.stop();
        } catch (RuntimeException ignored) {
            // the ringtone was already released
        }
        chime = null;
    }

    private void stopPlayer() {
        MediaPlayer player = voicePlayer;
        voicePlayer = null;
        if (player == null) return;
        try {
            player.stop();
        } catch (RuntimeException ignored) {
            // never started
        }
        player.release();
    }

    private void takeFocus() {
        if (alarmFocus == null) alarmFocus = AudioFocus.requestAlarm(this);
    }

    private void releaseFocus() {
        if (alarmFocus == null) return;
        AudioFocus.abandon(this, alarmFocus);
        alarmFocus = null;
    }

    // =============================================================================================
    // Data
    // =============================================================================================

    private AbueloStore.ReminderItem findById(String id) {
        if (DEMO_ID.equals(id)) {
            return new AbueloStore.ReminderItem(DEMO_ID, "09:00", getString(R.string.reminder_demo_name),
                    "", "", false, "");
        }
        if (DEMO_FASTING_ID.equals(id)) {
            String today = new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date());
            return new AbueloStore.ReminderItem(DEMO_FASTING_ID, "09:00", "", "", "", true, "", today);
        }
        if (id != null) {
            AbueloStore.ReminderItem r = AbueloStore.findReminder(this, id);
            if (r != null) return r;
        }
        return ReminderScheduler.findContextualDueReminder(this);
    }

    private static boolean isDemo(AbueloStore.ReminderItem r) {
        return DEMO_ID.equals(r.id) || DEMO_FASTING_ID.equals(r.id);
    }

    private static Calendar doseTime(AbueloStore.ReminderItem r) {
        int mins = ReminderScheduler.parseHmToMinutes(r.timeHm);
        if (mins < 0) return null;
        Calendar cal = Calendar.getInstance();
        cal.set(Calendar.HOUR_OF_DAY, (mins / 60) % 24);
        cal.set(Calendar.MINUTE, mins % 60);
        return cal;
    }

    /** «las nueve y cuarto», without the part of the day (the title-bar takeover wording is shorter). */
    static String clockWords(Calendar when) {
        if (Language.italian()) return "alle " + new java.text.SimpleDateFormat("HH:mm", Language.locale()).format(when.getTime());
        String t = SpokenTime.time(when);
        int cut = t.indexOf(" de la ");
        if (cut < 0) cut = t.indexOf(" del ");
        return cut > 0 ? t.substring(0, cut) : t;
    }

    /** A photo of the box, decoded no larger than the screen needs. */
    private static Bitmap loadBoxPhoto(String path) {
        if (path == null || path.isEmpty() || !new File(path).exists()) return null;
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(path, bounds);
        int sample = 1;
        while (bounds.outWidth / sample > PHOTO_MAX_PX || bounds.outHeight / sample > PHOTO_MAX_PX) {
            sample *= 2;
        }
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inSampleSize = sample;
        return BitmapFactory.decodeFile(path, opts);
    }

    private static String capitalize(String s) {
        return s.isEmpty() ? s : s.substring(0, 1).toUpperCase(Language.locale()) + s.substring(1);
    }

    private static String lowerFirst(String s) {
        return s.isEmpty() ? s : s.substring(0, 1).toLowerCase(Language.locale()) + s.substring(1);
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        return Ui.blockVolumeKeys(this, event) || super.dispatchKeyEvent(event);
    }
}
