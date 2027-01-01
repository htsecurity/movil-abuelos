package org.abueloos.os;
import android.content.Intent;

import android.app.Activity;
import android.content.Context;
import android.graphics.drawable.Drawable;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.IOException;
import java.lang.ref.WeakReference;
import java.util.Calendar;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Radio (spec §6.13): four Spanish stations on fixed cards, a two-line status, APAGAR LA RADIO and
 * VOLVER AL INICIO. No scroll, no ads; it turns itself off after 60 minutes in case she falls asleep.
 *
 * Built for weak home Wi-Fi: the screen never waits for the network (old players are released
 * on a background thread), tapping the station already tuning or playing does not restart it,
 * a station that does not start is tried once more, and one that drops while playing
 * reconnects on its own.
 *
 * Audio focus (§5.17): the stream holds AUDIOFOCUS_GAIN. It ducks to AudioFocus.DUCK_VOLUME while
 * the voice talks, pauses on a transient loss (a ringing or active call) and resumes afterwards,
 * tuning the live stream again when the pause was long. A permanent loss turns it off.
 */
public final class RadioActivity extends Activity {
    private static final String TAG = "AbueloRadio";
    private static final long AUTO_OFF_MS = 60 * 60_000L; // 60 min sleep timer
    /**
     * A station that has not started after this long counts as failed. On a weak home Wi-Fi a
     * healthy stream sometimes needs 20 s, and cutting it short only starts it over.
     */
    private static final long TUNE_TIMEOUT_MS = 30_000L;
    /** Silent and "loading" for this long while playing counts as a drop. */
    private static final long STALL_TIMEOUT_MS = 30_000L;
    /** Pause before trying again: weak Wi-Fi often recovers in a moment. */
    private static final long RETRY_DELAY_MS = 1_500L;
    /** Extra tries after a tap, and reconnects after a drop while playing. */
    private static final int RETRIES_AFTER_TAP = 1;
    private static final int RECONNECTS_WHILE_PLAYING = 3;
    /** How long to wait for the internet to come back before giving up, and how often to look. */
    private static final long NET_WAIT_TAP_MS = 30_000L;
    private static final long NET_WAIT_PLAYING_MS = 120_000L;
    private static final long NET_POLL_MS = 2_000L;
    /** The CPU is kept awake at most this much past the sleep timer, in case a stop is ever missed. */
    private static final long WAKE_MARGIN_MS = 5 * 60_000L;
    /**
     * A live stream paused longer than this (a call) is tuned again instead of resumed: the old
     * connection is minutes behind the broadcast or already closed by the server.
     */
    private static final long RESUME_FRESH_AFTER_MS = 20_000L;
    /** When the sound was refused because of a call, how often to look whether the call ended. */
    private static final long CALL_POLL_MS = 2_000L;
    /**
     * After a call Telecom can keep the sound for a moment. Polls (CALL_POLL_MS apart) to wait for
     * it before resuming anyway, and to keep asking for it once the radio plays without it.
     */
    private static final int FOCUS_WAIT_POLLS = 5;
    private static final int FOCUS_RETRY_POLLS = 15;
    /** How often to look whether the voice has finished, so a radio started under it can come up. */
    private static final long VOICE_POLL_MS = 250L;

    /**
     * COPE's servers send the stream only in real time, with no head start. Android's player
     * then plays 1-2 s, goes silent ~7 s while it refills, plays a bit and goes silent again:
     * measured on a perfect USB link, so this is not the Wi-Fi. Connecting this long before
     * the sound starts builds the store those servers do not send.
     */
    private static final long NO_HEAD_START_WAIT_MS = 10_000L;

    /**
     * Wi-Fi at or below this signal (dBm) cuts every station, whatever the app does: on a test
     * phone at -80 dBm all four stalled at the same seconds. Saying so is the only fix in
     * their hands.
     */
    private static final int WEAK_WIFI_DBM = -75;

    private static final int NONE = -1;

    /** Tiny mode (Ui.isTiny): smaller logo box and the D20 tiny floor for the station name. */
    private static final float TINY_LOGO_W_DP = 64f;
    private static final float TINY_LOGO_H_DP = 44f;
    private static final float TINY_NAME_FLOOR_SP = 20f;

    /** One card per station: its names, live stream and logo. */
    private static final class Station {
        /** For the log only. */
        final String key;
        final int nameRes;
        /** How a sentence names it: «la Cadena SER», «Radio Nacional». */
        final int phraseRes;
        final String url;
        final int logo;
        /** Wait after connecting before the sound starts; 0 = at once (the server sends a head start). */
        final long startWaitMs;

        Station(String key, int nameRes, int phraseRes, String url, int logo, long startWaitMs) {
            this.key = key;
            this.nameRes = nameRes;
            this.phraseRes = phraseRes;
            this.url = url;
            this.logo = logo;
            this.startWaitMs = startWaitMs;
        }
    }

    private static final Station[] STATIONS = {
            new Station("rne", R.string.radio_station_rne, R.string.radio_phrase_rne,
                    "https://rtvelivestream.rtve.es/rtvesec/rne/rne_r1_main.m3u8", R.drawable.logo_radio_rne, 0L),
            new Station("ser", R.string.radio_station_ser, R.string.radio_phrase_ser,
                    "https://playerservices.streamtheworld.com/api/livestream-redirect/CADENASER.mp3",
                    R.drawable.logo_radio_ser, 0L),
            new Station("cope", R.string.radio_station_cope, R.string.radio_phrase_cope,
                    "https://net1-cope-rrcast.flumotion.com/cope/net1-low.mp3", R.drawable.logo_radio_cope,
                    NO_HEAD_START_WAIT_MS),
            new Station("clasica", R.string.radio_station_clasica, R.string.radio_phrase_clasica,
                    "https://rtvelivestream.rtve.es/rtvesec/rne/rne_r2_main.m3u8", R.drawable.logo_radio_clasica, 0L)
    };

    /** What the status line says. Trouble states give way to the weak Wi-Fi pair when the signal is weak. */
    private enum Status {
        IDLE, TUNING, RETRYING, PLAYING, BUFFERING, RECONNECTING, NO_INTERNET, FAILED, PAUSED;

        /** Also the first tune: on weak Wi-Fi the warning must show before the 30 s timeout. */
        boolean isTrouble() {
            return this == TUNING || this == RETRYING || this == BUFFERING || this == RECONNECTING
                    || this == NO_INTERNET || this == FAILED;
        }
    }

    // Playback state: main thread only. It is static so the radio keeps playing after the
    // grandparent leaves this screen.
    private static MediaPlayer player;
    /** Player still preparing its stream; null when nothing is tuning. */
    private static MediaPlayer pending;
    /** Station of {@code player}, or NONE. */
    private static int playingIndex = NONE;
    /** Station being tuned or reconnected (or waiting for its retry), or NONE. */
    private static int tuningIndex = NONE;
    /** The station being tuned dropped while playing (as opposed to a fresh tap). */
    private static boolean tuningReconnect;
    /** The player in its start wait said "loading" and has not said "loaded" since. */
    private static boolean tuningBuffering;
    /** The playing stream said "loading" and has not said "loaded" since (tracked while paused too). */
    private static boolean playerBuffering;
    private static int retriesLeft;
    /** Bumped by every stop or new tap, so a retry scheduled earlier knows it is stale. */
    private static int generation;
    /** When the sleep timer turns the radio off (wall clock), for «Se apagará sola a…». */
    private static long autoOffAtMillis;

    /** The full focus held while the radio is on; null when not held. */
    private static AudioFocusRequest focusRequest;
    /** Something else has the sound (a call): stay silent until it gives it back. */
    private static boolean pausedByFocus;
    private static long pausedAtElapsed;
    /** The voice is talking over the radio: play at AudioFocus.DUCK_VOLUME. */
    private static boolean ducked;
    /**
     * The radio took the focus while «Poniendo…» was still being said, so no duck event comes:
     * it plays at AudioFocus.DUCK_VOLUME until the voice ends.
     */
    private static boolean duckedUnderStartVoice;
    /** Polls left in callEndPoll (waiting for focus) or focusRetry (asking for it again). */
    private static int focusPollsLeft;

    /** Last status, shown again when the screen is reopened. */
    private static Status status = Status.IDLE;
    private static int statusIndex = NONE;
    private static boolean statusWeakWifi;
    /** isOn() and isSounding() as last announced to the other screens (home's SUENA chip). */
    private static boolean announcedOn;
    private static boolean announcedSounding;

    private static WeakReference<RadioActivity> visible = new WeakReference<>(null);
    /** For the internet check, focus and speech; the application context, so it never leaks a screen. */
    private static Context appContext;
    /**
     * Held from the tap until the radio stops or gives up: with the screen off the phone would
     * otherwise doze and freeze the retry and reconnect timers.
     */
    private static PowerManager.WakeLock wakeLock;

    private static final Handler handler = new Handler(Looper.getMainLooper());
    private static final Runnable autoStop = RadioActivity::stopRadioStatic;
    private static final Runnable tuneTimeout = () -> {
        MediaPlayer stuck = pending;
        if (stuck != null) {
            Log.w(TAG, "Tuning timed out for " + keyOf(tuningIndex));
            // After a tap, 30 s of nothing means the station or the line is down: starting
            // again from zero would only make them wait another 30 s. Reconnects keep trying.
            if (!tuningReconnect) retriesLeft = 0;
            onStreamFailed(stuck);
        }
    };
    /** On weak Wi-Fi a live stream often stalls "loading" forever instead of reporting an error. */
    private static final Runnable stallWatchdog = () -> {
        MediaPlayer stalled = player;
        if (stalled != null && !pausedByFocus) {
            Log.w(TAG, "Stalled while playing " + keyOf(playingIndex));
            onStreamFailed(stalled);
        }
    };
    /**
     * Sound refused during a call: resume once the call is over. It keeps looking while the
     * station is re-tuned (player null), since without focus no GAIN event will ever wake it.
     */
    private static final Runnable callEndPoll = new Runnable() {
        @Override
        public void run() {
            if (!pausedByFocus || focusRequest != null) return;
            if (player == null) { // dropped and being tuned again: startPlaying() keeps it silent
                if (isOn()) handler.postDelayed(this, CALL_POLL_MS);
                return;
            }
            if (appContext != null && StatusCenter.isInCall(appContext)) {
                focusPollsLeft = FOCUS_WAIT_POLLS;
                handler.postDelayed(this, CALL_POLL_MS);
                return;
            }
            if (!holdFocus() && focusPollsLeft-- > 0) { // Telecom may still hold the sound a moment
                handler.postDelayed(this, CALL_POLL_MS);
                return;
            }
            resumeAfterPause();
        }
    };
    /** Playing without focus (it was refused): keep asking, so ducking and the call pause work again. */
    private static final Runnable focusRetry = new Runnable() {
        @Override
        public void run() {
            if (focusRequest != null || player == null || pausedByFocus) return;
            if (holdFocus()) {
                Log.i(TAG, "focus granted after a refusal");
                return;
            }
            if (focusPollsLeft-- > 0) handler.postDelayed(this, CALL_POLL_MS);
            else Log.w(TAG, "focus still refused; playing without it");
        }
    };
    /** Brings a radio started under «Poniendo…» up to full volume once the voice ends. */
    private static final Runnable voiceEndPoll = new Runnable() {
        @Override
        public void run() {
            if (!duckedUnderStartVoice) return;
            if (VoiceSpeaker.isSpeaking()) {
                handler.postDelayed(this, VOICE_POLL_MS);
                return;
            }
            duckedUnderStartVoice = false;
            if (!pausedByFocus) setVolumeQuietly(player, volumeNow());
        }
    };
    private static final AudioManager.OnAudioFocusChangeListener FOCUS_LISTENER =
            change -> handler.post(() -> onFocusChange(change));
    /** Releasing a player that is still connecting can block for as long as the network does. */
    private static final ExecutorService releaser = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "radio-release");
        t.setDaemon(true);
        return t;
    });

    private StatusLine statusLine;
    private Key stopKey;
    private final View[] cards = new View[STATIONS.length];
    private final View[] chips = new View[STATIONS.length];
    private final boolean[] cardSelected = new boolean[STATIONS.length];
    /** What the status line shows now, so an unchanged status is not faded in again. */
    private String shownStatus = "";
    private final Runnable restoreStatus = this::renderStatus;

    // =============================================================================================
    // Screen
    // =============================================================================================

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        appContext = getApplicationContext();
        LinearLayout content = Ui.screen(this, R.string.radio_title, false);
        Ui.onBack(this, this::finish); // D24: the same back on every Android version
        boolean mini=Ui.usableSizeDp(this)[1]<600;
        int gap = Ui.isTiny(this) ? Ui.dp(this, 5) : Ui.gapPx(this);

        statusLine = new StatusLine(this);
        content.addView(statusLine, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, (mini?Ui.dp(this,62):StatusLine.heightPx(this))));

        // The cards share what the fixed rows leave: 120 | 96 dp on the reference sizes.
        LinearLayout stationsBox = new LinearLayout(this);
        stationsBox.setOrientation(LinearLayout.VERTICAL);
        for (int i = 0; i < STATIONS.length; i++) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
            if (i > 0) lp.topMargin = gap;
            stationsBox.addView(buildStationCard(i), lp);
        }
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
        slp.topMargin = gap;
        content.addView(stationsBox, slp);

        stopKey = Ui.key(this, Key.Kind.STOP, Key.Size.SLOT_B, R.drawable.ic_stop,
                getString(R.string.radio_stop), null, this::onStopPressed);
        LinearLayout.LayoutParams klp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, mini?Ui.dp(this,60):Key.Size.SLOT_B.heightPx(this));
        klp.topMargin = gap;
        content.addView(stopKey, klp);

        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        hlp.topMargin = gap;
        if(mini){
            hlp.height=Ui.dp(this,56);
            content.addView(Lines.button(this,AppText.get(R.string.start_name),0xff143c5c,()->startActivity(new Intent(this,HomeActivity.class).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP|Intent.FLAG_ACTIVITY_SINGLE_TOP))),hlp);
        } else {
            hlp.height = Ui.navKeyPx(this);
            content.addView(Ui.buildHomeButton(this), hlp);
        }

        // Nothing playing or on its way: start from the invitation, not an old failure.
        if (!isOn()) {
            status = Status.IDLE;
            statusIndex = NONE;
        }
        visible = new WeakReference<>(this);
        refreshViews();
    }

    /** A white card: logo, name, and the «SONANDO» chip under the name while it plays. */
    private View buildStationCard(int index) {
        Station st = STATIONS[index];
        // Display size "Large" on a small phone leaves about 75 dp per card (D20 tiny mode).
        boolean tiny = Ui.isTiny(this);
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        int side = Ui.dp(this, 12);
        int vert = Ui.dp(this, tiny ? 2 : 6);
        card.setPadding(side, vert, side, vert + Ui.dp(this, Ui.LIP_DP));

        // The logo is what they recognise. The logos are about twice as wide as high, so the box
        // is wider than the spec's square to keep them readable.
        ImageView logo = new ImageView(this);
        logo.setImageResource(st.logo);
        logo.setScaleType(ImageView.ScaleType.FIT_CENTER);
        logo.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams llp = tiny
                ? new LinearLayout.LayoutParams(Ui.dp(this, TINY_LOGO_W_DP), Ui.dp(this, TINY_LOGO_H_DP))
                : new LinearLayout.LayoutParams(Ui.dp(this, 96, 80), Ui.dp(this, 72, 64));
        if(Ui.usableSizeDp(this)[1]<600){llp.width=Ui.dp(this,48);llp.height=Ui.dp(this,36);}
        card.addView(logo,llp);

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        TextView name = tiny
                ? Ui.autoText(this, getString(st.nameRes), Ui.Type.LABEL, R.color.ink, 1, TINY_NAME_FLOOR_SP)
                : Ui.autoText(this, getString(st.nameRes), Ui.Type.LABEL, R.color.ink, 1);
        name.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        texts.addView(name, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        View chip = buildPlayingChip();
        chip.setVisibility(View.GONE);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        clp.topMargin = Ui.dp(this, tiny ? 2 : 4);
        texts.addView(chip, clp);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        tlp.setMarginStart(Ui.dp(this, 12));
        card.addView(texts, tlp);

        Ui.setDescription(card, getString(st.nameRes));
        Ui.bindPress(card, cardDrawable(false, false), cardDrawable(false, true), 0f, () -> onStationTapped(index));
        cards[index] = card;
        chips[index] = chip;
        return card;
    }

    private View buildPlayingChip() {
        LinearLayout chip = new LinearLayout(this);
        chip.setOrientation(LinearLayout.HORIZONTAL);
        chip.setGravity(Gravity.CENTER_VERTICAL);
        chip.setBackground(Ui.rounded(this, R.color.action_go, Ui.RADIUS_PILL_DP));
        chip.setPadding(Ui.dp(this, 10), Ui.dp(this, 2), Ui.dp(this, 12), Ui.dp(this, 2));
        chip.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);

        ImageView eq = new ImageView(this);
        eq.setImageDrawable(Ui.icon(this, R.drawable.ic_equalizer, R.color.on_action, 20));
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(Ui.dp(this, 20), Ui.dp(this, 20));
        ilp.setMarginEnd(Ui.dp(this, 6));
        chip.addView(eq, ilp);

        TextView label = Ui.text(this, getString(R.string.radio_playing_chip), Ui.Type.MICRO, R.color.on_action);
        label.setTypeface(Ui.font(this, Ui.WEIGHT_HEAVY));
        label.setMaxLines(1);
        chip.addView(label, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        return chip;
    }

    /** White key face with the ink edge, or the 5 dp green edge when it is the station playing. */
    private Drawable cardDrawable(boolean selected, boolean pressed) {
        return Ui.keyDrawable(this, getColor(R.color.surface), getColor(selected ? R.color.selected_edge : R.color.ink),
                selected ? Ui.SELECTED_EDGE_DP : Ui.EDGE_DP, getColor(R.color.ink), Ui.RADIUS_KEY_DP, pressed, false);
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshViews(); // «a que cuelgues» depends on the call, which this screen does not hear
    }

    @Override
    protected void onDestroy() {
        if (statusLine != null) statusLine.removeCallbacks(restoreStatus);
        if (visible.get() == this) visible = new WeakReference<>(null);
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

    /** Cards, the APAGAR key and the status, from the static state. */
    private void refreshViews() {
        if (statusLine == null || isDestroyed()) return;
        int sounding = player != null && !pausedByFocus ? playingIndex : NONE;
        for (int i = 0; i < cards.length; i++) {
            boolean sel = i == sounding;
            if (sel == cardSelected[i]) continue;
            cardSelected[i] = sel;
            Ui.updatePressLook(cards[i], cardDrawable(sel, sel), cardDrawable(sel, true),
                    sel ? Ui.pressedTravelPx(this) : 0f);
            chips[i].setVisibility(sel ? View.VISIBLE : View.GONE);
            Ui.setState(cards[i], sel ? getString(R.string.radio_state_playing) : null);
        }
        if (isOn()) {
            if (stopKey.isUnavailable()) stopKey.setAvailable();
        } else if (!stopKey.isUnavailable()) {
            stopKey.setUnavailable(getString(R.string.radio_spoken_already_off));
        }
        renderStatus();
    }

    private void renderStatus() {
        statusLine.removeCallbacks(restoreStatus);
        String phrase = statusIndex == NONE ? "" : getString(STATIONS[statusIndex].phraseRes);
        if (statusWeakWifi && status.isTrouble()) {
            showStatus(status == Status.FAILED ? StatusLine.State.ALERT : StatusLine.State.WARN,
                    R.drawable.ic_signal_wifi_1_bar, getString(R.string.radio_weak_wifi_1),
                    fittingLine(R.string.radio_weak_wifi_2, R.string.radio_weak_wifi_2_tiny));
            return;
        }
        switch (status) {
            case TUNING:
                showStatus(StatusLine.State.INFO, R.drawable.ic_equalizer, getString(R.string.radio_tuning_1),
                        getString(R.string.radio_tuning_2, phrase));
                break;
            case RETRYING:
                showStatus(StatusLine.State.INFO, R.drawable.ic_refresh, getString(R.string.radio_tuning_1),
                        getString(R.string.radio_tuning_2, phrase));
                break;
            case PLAYING:
                showStatus(StatusLine.State.OK, R.drawable.ic_equalizer, getString(R.string.radio_playing_1),
                        getString(R.string.radio_playing_2, phrase));
                break;
            case BUFFERING:
                showStatus(StatusLine.State.WARN, 0, getString(R.string.radio_cut_1),
                        getString(R.string.radio_buffering_2));
                break;
            case RECONNECTING:
                showStatus(StatusLine.State.WARN, R.drawable.ic_refresh, getString(R.string.radio_cut_1),
                        getString(R.string.radio_reconnecting_2));
                break;
            case NO_INTERNET:
                showStatus(StatusLine.State.WARN, R.drawable.ic_wifi_off, getString(R.string.radio_no_internet_1),
                        getString(R.string.radio_no_internet_2));
                break;
            case FAILED:
                showStatus(StatusLine.State.ALERT, 0, getString(R.string.radio_failed_1),
                        getString(R.string.radio_failed_2));
                break;
            case PAUSED:
                showStatus(StatusLine.State.INFO, 0, getString(R.string.radio_paused_1), getString(
                        StatusCenter.isInCall(this) ? R.string.radio_paused_call_2 : R.string.radio_paused_other_2));
                break;
            default:
                showStatus(StatusLine.State.INFO, 0, getString(R.string.radio_idle_1), getString(R.string.radio_idle_2));
                break;
        }
    }

    private void showStatus(StatusLine.State state, int iconRes, String line1, String line2) {
        String key = state + "|" + iconRes + "|" + line1 + "|" + line2;
        if (key.equals(shownStatus)) return;
        shownStatus = key;
        statusLine.set(state, iconRes, line1, line2, false);
    }

    /**
     * The spec line, or its shorter wording in tiny mode (D20), where the status text box is about
     * 220 dp and the StatusLine never wraps. The spoken sentence stays the same.
     */
    private String fittingLine(int normalRes, int tinyRes) {
        return getString(Ui.isTiny(this) ? tinyRes : normalRes);
    }

    /** A reply to her tap that goes back to the real status after RADIO_STATUS_RESET_MS. */
    private void showTransient(StatusLine.State state, int iconRes, String line1, String line2) {
        showStatus(state, iconRes, line1, line2);
        statusLine.removeCallbacks(restoreStatus);
        statusLine.postDelayed(restoreStatus, Ui.RADIO_STATUS_RESET_MS);
    }

    // =============================================================================================
    // Taps
    // =============================================================================================

    /**
     * A second tap on the station already tuning or playing must not start it over (on slow
     * Wi-Fi they tap again thinking the first tap did nothing): it only says again what is happening.
     */
    private void onStationTapped(int index) {
        String phrase = getString(STATIONS[index].phraseRes);
        // First: during a call the radio is silent whatever she taps, and nothing may start.
        if (StatusCenter.isInCall(this)) {
            showTransient(StatusLine.State.WARN, R.drawable.ic_call, getString(R.string.radio_in_call_1),
                    fittingLine(R.string.radio_in_call_2, R.string.radio_in_call_2_tiny));
            VoiceSpeaker.speak(this, getString(R.string.radio_spoken_in_call));
            return;
        }
        if (index == playingIndex && player != null && (pausedByFocus || status != Status.PLAYING)) {
            // Loading again or waiting for the sound: it is not «Ya suena», and it must not restart.
            VoiceSpeaker.speak(this, getString(R.string.radio_spoken_tuning, phrase));
            return;
        }
        if (index == playingIndex && player != null) {
            Calendar off = Calendar.getInstance();
            off.setTimeInMillis(autoOffAtMillis);
            String spokenTime = SpokenTime.time(off);
            String[] clock = Language.italian() ? new String[]{"alle", new java.text.SimpleDateFormat("HH:mm", Language.locale()).format(off.getTime())}
                    : clockForScreen(spokenTime);
            showTransient(StatusLine.State.OK, R.drawable.ic_schedule, getString(R.string.radio_auto_off_1, clock[0]),
                    getString(R.string.radio_auto_off_2, clock[1]));
            VoiceSpeaker.speak(this, getString(R.string.radio_spoken_already_playing, phrase, spokenTime));
            return;
        }
        if (index == tuningIndex) {
            VoiceSpeaker.speak(this, getString(R.string.radio_spoken_tuning, phrase));
            return;
        }
        VoiceSpeaker.speak(this, getString(R.string.radio_spoken_tuning, phrase));
        stopPlayers();
        retriesLeft = RETRIES_AFTER_TAP;
        keepAwake(true);
        tune(index, false, Status.TUNING);
    }

    /** Only reached while the radio is on: the key is unavailable (and says so) when it is off. */
    private void onStopPressed() {
        stopRadioStatic();
        VoiceSpeaker.speak(this, getString(R.string.radio_spoken_stopped));
    }

    /**
     * «las seis y media de la tarde» → {«las», «seis y media»}: the part of the day is dropped on
     * screen (60 minutes ahead it is never in doubt) so the line fits 360 dp; the voice keeps it.
     */
    static String[] clockForScreen(String spokenTime) {
        String clock = spokenTime;
        int cut = clock.indexOf(" de la ");
        if (cut < 0) cut = clock.indexOf(" del ");
        if (cut > 0) clock = clock.substring(0, cut);
        int space = clock.indexOf(' ');
        if (space <= 0) return new String[]{"las", clock};
        return new String[]{clock.substring(0, space), clock.substring(space + 1)};
    }

    // =============================================================================================
    // Playback (static: it outlives the screen)
    // =============================================================================================

    /** True while the radio plays, tunes, waits to retry or waits for a call to end (home's SUENA chip). */
    public static boolean isOn() {
        return player != null || pending != null || tuningIndex != NONE;
    }

    /** True only while a station actually plays (not tuning, not paused for a call). Changes are broadcast too. */
    public static boolean isSounding() {
        return player != null && !pausedByFocus;
    }

    /**
     * Starts preparing a station. Everything runs on the main thread with prepareAsync; the
     * player still tuning is kept in {@code pending}, so a new tap or APAGAR cancels it and two
     * stations can never play at once. {@code reconnect}: it dropped while playing (or comes back
     * after a long pause); {@code shown}: what the status line says meanwhile.
     */
    private static void tune(int index, boolean reconnect, Status shown) {
        Station st = STATIONS[index];
        tuningIndex = index;
        tuningReconnect = reconnect;
        tuningBuffering = false;
        setStatus(shown, index);
        MediaPlayer mp = new MediaPlayer();
        pending = mp;
        try {
            mp.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build());
            mp.setOnPreparedListener(p -> onPrepared(p, index, reconnect));
            mp.setOnErrorListener((p, what, extra) -> {
                Log.w(TAG, "Stream error " + what + "/" + extra + " for " + st.key);
                onStreamFailed(p);
                return true;
            });
            // A live stream only "completes" when the connection drops.
            mp.setOnCompletionListener(RadioActivity::onStreamFailed);
            mp.setOnInfoListener((p, what, extra) -> {
                onBuffering(p, index, what);
                return false;
            });
            mp.setDataSource(st.url);
            mp.prepareAsync();
            handler.removeCallbacks(tuneTimeout);
            handler.postDelayed(tuneTimeout, TUNE_TIMEOUT_MS);
        } catch (IOException | RuntimeException e) {
            Log.w(TAG, "Stream error for " + st.key, e);
            onStreamFailed(mp);
        }
    }

    private static void onPrepared(MediaPlayer p, int index, boolean reconnect) {
        if (pending != p) { // cancelled while tuning
            releaseInBackground(p);
            return;
        }
        handler.removeCallbacks(tuneTimeout);
        long startWait = STATIONS[index].startWaitMs;
        if (startWait <= 0) {
            startPlaying(p, index, reconnect);
            return;
        }
        // Connected but still silent: the player keeps downloading meanwhile. It stays the
        // tuning attempt, so APAGAR, another station or a stream error cancel it as usual.
        int gen = generation;
        handler.postDelayed(() -> {
            if (gen == generation && pending == p) startPlaying(p, index, reconnect);
        }, startWait);
    }

    private static void startPlaying(MediaPlayer p, int index, boolean reconnect) {
        if (!pausedByFocus && !holdFocus() && appContext != null && StatusCenter.isInCall(appContext)) {
            // A call started while it was tuning and keeps the sound: wait for it to end.
            pausedByFocus = true;
            pausedAtElapsed = SystemClock.elapsedRealtime();
        }
        if (pausedByFocus && focusRequest == null) startCallEndPoll(); // silent without focus: only the poll wakes it
        if (!pausedByFocus) {
            if (focusRequest == null) startFocusRetry(); // refused outside a call: keep asking
            // Started while «Poniendo…» is still said: the voice's focus was taken, so no duck
            // event comes. Stay low under it and come up when it ends (§5.17).
            if (VoiceSpeaker.isSpeaking()) {
                duckedUnderStartVoice = true;
                handler.removeCallbacks(voiceEndPoll);
                handler.postDelayed(voiceEndPoll, VOICE_POLL_MS);
            }
            try {
                float volume = volumeNow();
                p.setVolume(volume, volume);
                p.start();
            } catch (IllegalStateException e) { // still a tuning attempt: it counts as a failed try
                Log.w(TAG, "start failed for " + STATIONS[index].key, e);
                onStreamFailed(p);
                return;
            }
        }
        pending = null;
        player = p;
        playerBuffering = tuningBuffering;
        playingIndex = index;
        tuningIndex = NONE;
        retriesLeft = RECONNECTS_WHILE_PLAYING;
        if (!reconnect) { // a reconnect keeps the sleep timer of the original tap
            handler.removeCallbacks(autoStop);
            handler.postDelayed(autoStop, AUTO_OFF_MS);
            autoOffAtMillis = System.currentTimeMillis() + AUTO_OFF_MS;
        }
        if (pausedByFocus) { // prepared, silent until the call gives the sound back
            setStatus(Status.PAUSED, index);
        } else if (tuningBuffering) { // still loading from the start wait: say so and watch it
            onBuffering(p, index, MediaPlayer.MEDIA_INFO_BUFFERING_START);
        } else {
            setStatus(Status.PLAYING, index);
        }
    }

    /** The playing stream ran out of sound and is loading: wait, but not forever. */
    private static void onBuffering(MediaPlayer p, int index, int what) {
        if (p == pending) { // in the start wait: startPlaying() acts on it
            if (what == MediaPlayer.MEDIA_INFO_BUFFERING_START) tuningBuffering = true;
            else if (what == MediaPlayer.MEDIA_INFO_BUFFERING_END) tuningBuffering = false;
            return;
        }
        if (player != p) return;
        if (what == MediaPlayer.MEDIA_INFO_BUFFERING_START) playerBuffering = true;
        else if (what == MediaPlayer.MEDIA_INFO_BUFFERING_END) playerBuffering = false;
        if (pausedByFocus) return; // resumeAfterPause() reads playerBuffering
        if (what == MediaPlayer.MEDIA_INFO_BUFFERING_START) {
            setStatus(Status.BUFFERING, index);
            handler.removeCallbacks(stallWatchdog);
            handler.postDelayed(stallWatchdog, STALL_TIMEOUT_MS);
        } else if (what == MediaPlayer.MEDIA_INFO_BUFFERING_END) {
            handler.removeCallbacks(stallWatchdog);
            setStatus(Status.PLAYING, index);
        }
    }

    /** Tuning failed or timed out, or the stream dropped while playing: try again or give up. */
    private static void onStreamFailed(MediaPlayer p) {
        boolean wasPlaying = player == p;
        if (pending != p && !wasPlaying) { // an old player we already let go
            releaseInBackground(p);
            return;
        }
        handler.removeCallbacks(tuneTimeout);
        handler.removeCallbacks(stallWatchdog);
        int index = wasPlaying ? playingIndex : tuningIndex;
        // A reconnect attempt that fails while tuning is still a reconnect: it keeps the longer
        // internet wait, its remaining tries and the sleep timer of the original tap.
        boolean reconnect = wasPlaying || tuningReconnect;
        if (wasPlaying) {
            player = null;
            playerBuffering = false;
            playingIndex = NONE;
            muteQuietly(p); // a dropped stream can come back on its own while its release is stuck
        } else {
            pending = null;
        }
        releaseInBackground(p);
        if (retriesLeft <= 0 || index == NONE) {
            giveUp();
            return;
        }
        retriesLeft--;
        tuningIndex = index; // a tap on it meanwhile must not start a second attempt
        setStatus(reconnect ? Status.RECONNECTING : Status.RETRYING, index);
        long waitUntil = SystemClock.elapsedRealtime() + (reconnect ? NET_WAIT_PLAYING_MS : NET_WAIT_TAP_MS);
        scheduleRetry(generation, index, reconnect, waitUntil, RETRY_DELAY_MS);
    }

    /**
     * Tries again once the phone has working internet. Without it (after a cut, Wi-Fi with a
     * weak signal can take a minute to come back) it waits without spending a try, until
     * {@code waitUntil}.
     */
    private static void scheduleRetry(int gen, int index, boolean reconnect, long waitUntil, long delayMs) {
        handler.postDelayed(() -> {
            if (gen != generation || pending != null || player != null) return; // stopped or replaced
            if (hasInternet()) {
                tune(index, reconnect, reconnect ? Status.RECONNECTING : Status.RETRYING);
            } else if (SystemClock.elapsedRealtime() < waitUntil) {
                setStatus(Status.NO_INTERNET, index);
                scheduleRetry(gen, index, reconnect, waitUntil, NET_POLL_MS);
            } else {
                giveUp();
            }
        }, delayMs);
    }

    /** No more tries: say so and let the phone sleep again. */
    private static void giveUp() {
        tuningIndex = NONE;
        handler.removeCallbacks(autoStop);
        handler.removeCallbacks(callEndPoll);
        pausedByFocus = false;
        releaseFocus();
        keepAwake(false);
        setStatus(Status.FAILED, NONE);
        RadioActivity a = visible.get();
        if (a != null && !a.isDestroyed() && appContext != null) {
            // Not her tap: held while she is in a call (D22).
            VoiceSpeaker.speakAmbient(appContext, appContext.getString(statusWeakWifi
                    ? R.string.radio_spoken_failed_weak_wifi : R.string.radio_spoken_failed));
        }
    }

    // --- Audio focus --------------------------------------------------------------------------

    /** Takes the full focus once per session. False when it is refused (a call holds the sound). */
    private static boolean holdFocus() {
        if (focusRequest != null) return true;
        if (appContext == null) return false;
        focusRequest = AudioFocus.requestMedia(appContext, FOCUS_LISTENER);
        return focusRequest != null;
    }

    private static void releaseFocus() {
        if (focusRequest != null && appContext != null) AudioFocus.abandon(appContext, focusRequest);
        focusRequest = null;
        ducked = false;
        duckedUnderStartVoice = false;
        handler.removeCallbacks(voiceEndPoll);
        handler.removeCallbacks(focusRetry);
    }

    /** Full volume, or AudioFocus.DUCK_VOLUME while the voice talks over the radio. */
    private static float volumeNow() {
        return ducked || duckedUnderStartVoice ? AudioFocus.DUCK_VOLUME : 1f;
    }

    private static void startCallEndPoll() {
        focusPollsLeft = FOCUS_WAIT_POLLS;
        handler.removeCallbacks(callEndPoll);
        handler.postDelayed(callEndPoll, CALL_POLL_MS);
    }

    private static void startFocusRetry() {
        focusPollsLeft = FOCUS_RETRY_POLLS;
        handler.removeCallbacks(focusRetry);
        handler.postDelayed(focusRetry, CALL_POLL_MS);
    }

    private static void onFocusChange(int change) {
        if (focusRequest == null) return; // given back meanwhile
        switch (change) {
            case AudioManager.AUDIOFOCUS_GAIN:
                ducked = false;
                if (pausedByFocus) {
                    resumeAfterPause();
                } else {
                    setVolumeQuietly(player, volumeNow());
                }
                break;
            case AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK: // the voice talks over it
                ducked = true;
                setVolumeQuietly(player, volumeNow());
                break;
            case AudioManager.AUDIOFOCUS_LOSS_TRANSIENT: // a ringing or active call
                pauseForFocus();
                break;
            case AudioManager.AUDIOFOCUS_LOSS: // another app plays music now: the radio is off
                Log.i(TAG, "Audio focus lost for good: radio off");
                stopRadioStatic();
                break;
            default:
                break;
        }
    }

    private static void pauseForFocus() {
        if (pausedByFocus) return;
        pausedByFocus = true;
        pausedAtElapsed = SystemClock.elapsedRealtime();
        handler.removeCallbacks(stallWatchdog);
        MediaPlayer p = player;
        if (p == null) return; // tuning or reconnecting: startPlaying() keeps it silent
        try {
            p.pause();
        } catch (IllegalStateException e) {
            Log.w(TAG, "pause failed; muting instead", e);
            muteQuietly(p);
        }
        setStatus(Status.PAUSED, playingIndex);
    }

    /** The sound is ours again: resume, or tune again if the pause was long. */
    private static void resumeAfterPause() {
        pausedByFocus = false;
        handler.removeCallbacks(callEndPoll);
        MediaPlayer p = player;
        int index = playingIndex;
        if (p == null || index == NONE) return; // still tuning: startPlaying() starts it
        if (SystemClock.elapsedRealtime() - pausedAtElapsed > RESUME_FRESH_AFTER_MS) {
            player = null;
            playingIndex = NONE;
            muteQuietly(p);
            releaseInBackground(p);
            retriesLeft = RECONNECTS_WHILE_PLAYING;
            tune(index, true, Status.TUNING);
            return;
        }
        if (focusRequest == null) startFocusRetry(); // resumed without focus: keep asking for it
        try {
            float volume = volumeNow();
            p.setVolume(volume, volume);
            p.start();
        } catch (IllegalStateException e) {
            Log.w(TAG, "resume failed for " + keyOf(index), e);
            onStreamFailed(p);
            return;
        }
        if (playerBuffering) { // it was still loading when the call came: say so and watch it again
            setStatus(Status.BUFFERING, index);
            handler.removeCallbacks(stallWatchdog);
            handler.postDelayed(stallWatchdog, STALL_TIMEOUT_MS);
        } else {
            setStatus(Status.PLAYING, index);
        }
    }

    // --- Status, network, wake lock, stop -----------------------------------------------------

    /** Records the status, redraws the open screen and tells home when the radio turns on or off. */
    private static void setStatus(Status s, int index) {
        status = s;
        statusIndex = index;
        statusWeakWifi = s.isTrouble() && wifiIsWeak();
        RadioActivity a = visible.get();
        if (a != null) a.refreshViews();
        boolean on = isOn();
        boolean sounding = isSounding();
        if ((on != announcedOn || sounding != announcedSounding) && appContext != null) {
            announcedOn = on;
            announcedSounding = sounding;
            StatusCenter.notifyChanged(appContext);
        }
    }

    private static String keyOf(int index) {
        return index == NONE ? "-" : STATIONS[index].key;
    }

    /** True when the phone is on Wi-Fi with a signal too weak for live radio. */
    private static boolean wifiIsWeak() {
        Context c = appContext;
        ConnectivityManager cm = c == null ? null : c.getSystemService(ConnectivityManager.class);
        if (cm == null) return false;
        NetworkCapabilities caps = cm.getNetworkCapabilities(cm.getActiveNetwork());
        if (caps == null || !caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return false;
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false; // signal not exposed before Android 10
        int dbm = caps.getSignalStrength();
        return dbm != NetworkCapabilities.SIGNAL_STRENGTH_UNSPECIFIED && dbm <= WEAK_WIFI_DBM;
    }

    private static void keepAwake(boolean on) {
        if (on && wakeLock == null && appContext != null) {
            PowerManager pm = appContext.getSystemService(PowerManager.class);
            if (pm != null) {
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "radio:session");
                wakeLock.setReferenceCounted(false);
            }
        }
        if (wakeLock == null) return;
        if (on) {
            wakeLock.acquire(AUTO_OFF_MS + WAKE_MARGIN_MS);
        } else if (wakeLock.isHeld()) {
            wakeLock.release();
        }
    }

    private static boolean hasInternet() {
        Context c = appContext;
        ConnectivityManager cm = c == null ? null : c.getSystemService(ConnectivityManager.class);
        if (cm == null) return true; // cannot tell: just try
        NetworkCapabilities caps = cm.getNetworkCapabilities(cm.getActiveNetwork());
        return caps != null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED);
    }

    /** Turns the radio off (APAGAR, the sleep timer, another app's music). Main thread only; never blocks. */
    public static void stopRadioStatic() {
        stopPlayers();
        setStatus(Status.IDLE, NONE);
    }

    /** Stops what is playing and cancels a station still tuning, without touching the status. */
    private static void stopPlayers() {
        generation++;
        handler.removeCallbacks(autoStop);
        handler.removeCallbacks(tuneTimeout);
        handler.removeCallbacks(stallWatchdog);
        handler.removeCallbacks(callEndPoll);
        playingIndex = NONE;
        tuningIndex = NONE;
        pausedByFocus = false;
        playerBuffering = false;
        keepAwake(false);
        releaseFocus();
        MediaPlayer tuning = pending;
        MediaPlayer playing = player;
        pending = null;
        player = null;
        muteQuietly(playing); // silent at once, even before the release finishes
        releaseInBackground(tuning);
        releaseInBackground(playing);
    }

    private static void setVolumeQuietly(MediaPlayer mp, float volume) {
        if (mp == null) return;
        try {
            mp.setVolume(volume, volume);
        } catch (RuntimeException ignored) {
            // already in an error state: its error listener takes over
        }
    }

    /** Only for a player that was started; a quick call that does not wait for the network. */
    private static void muteQuietly(MediaPlayer mp) {
        setVolumeQuietly(mp, 0f);
    }

    /** Releases on a background thread: on a stalled network this can take tens of seconds. */
    private static void releaseInBackground(MediaPlayer mp) {
        if (mp == null) return;
        mp.setOnPreparedListener(null);
        mp.setOnErrorListener(null);
        mp.setOnCompletionListener(null);
        mp.setOnInfoListener(null);
        releaser.execute(() -> {
            try {
                mp.release();
            } catch (RuntimeException e) {
                Log.w(TAG, "release failed", e);
            }
        });
    }
}
