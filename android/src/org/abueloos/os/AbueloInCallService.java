package org.abueloos.os;

import android.content.Intent;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.Ringtone;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.telecom.Call;
import android.telecom.CallAudioState;
import android.telecom.DisconnectCause;
import android.telecom.InCallService;
import android.util.Log;

import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Replaces Android's tiny incoming call banner with our giant full-screen InCallActivity.
 * Declares IN_CALL_SERVICE_RINGING=true so accidental volume-button grips do NOT silence ringing.
 * Right after hanging up (onCallRemoved), checks for pending contextual medication reminders.
 */
public final class AbueloInCallService extends InCallService {
    private static final String TAG = "AbueloInCall";
    private static volatile AbueloInCallService instance;
    private static volatile Call activeCall;
    private static final CopyOnWriteArrayList<Runnable> listeners = new CopyOnWriteArrayList<>();

    private final Handler handler = new Handler(Looper.getMainLooper());
    private Ringtone ringtone;
    private Vibrator vibrator;
    private PowerManager.WakeLock proximityLock;
    private boolean currentCallWasIncoming = false;
    private boolean currentCallWasAnswered = false;
    /** The last call that ended, kept for its end card while the call screen comes back. */
    private static volatile Call lastEndedCall;
    private static volatile long lastEndedAtUptime;
    /** The caller's name is said between rings: first after this delay, then every REPEAT. */
    private static final long ANNOUNCE_FIRST_MS = 1500L;
    private static final long ANNOUNCE_REPEAT_MS = 7000L;
    private static final int ANNOUNCE_TIMES = 3;
    /** Time between «Conectando en manos libres» and the automatic answer. */
    private static final long AUTO_ANSWER_DELAY_MS = 4000L;
    /** The ringing call whose name was said; its sentence is cut when she answers or it stops ringing. */
    private Call announcing;

    private final Call.Callback callCallback = new Call.Callback() {
        @Override
        public void onStateChanged(Call call, int state) {
            if (state != Call.STATE_RINGING) {
                stopLoudRinging();
                stopAnnouncing(call);
            }
            if (state == Call.STATE_SELECT_PHONE_ACCOUNT) TelecomHelper.chooseAccountIfAsked(AbueloInCallService.this, call);
            if (state == Call.STATE_ACTIVE) {
                currentCallWasAnswered = true;
                NoticeCenter.clearMissedCallsForNumber(AbueloInCallService.this, callerNumber(call));
                if (AbueloStore.autoSpeakerOnCall(AbueloInCallService.this)) {
                    setSpeakerphone(true);
                } else {
                    updateProximityLock(false);
                }
            }
            notifyUi();
        }
    };

    public static Call currentCall() {
        return activeCall;
    }

    /** The call is here but Telecom does not count it yet: a slow phone can take over ten seconds to dial. */
    static boolean isConnecting() {
        Call call = activeCall;
        if (call == null) return false;
        int state = call.getState();
        return state == Call.STATE_NEW || state == Call.STATE_CONNECTING || state == Call.STATE_SELECT_PHONE_ACCOUNT;
    }

    public static AbueloInCallService currentService() {
        return instance;
    }

    public static void addListener(Runnable r) {
        listeners.add(r);
    }

    public static void removeListener(Runnable r) {
        listeners.remove(r);
    }

    private static void notifyUi() {
        notifyUi(true);
    }

    /** relaunch: false for audio-route changes, which must not pull her back to the call screen. */
    private static void notifyUi(boolean relaunch) {
        for (Runnable r : listeners) {
            r.run();
        }
        AbueloInCallService s = instance;
        if (s != null) s.afterCallChange(relaunch);
    }

    /** The last call that ended, or null; the call screen shows its end card. */
    static Call lastEndedCall() {
        return lastEndedCall;
    }

    static long lastEndedAtUptime() {
        return lastEndedAtUptime;
    }

    /**
     * Every call change: title bars and the home slot re-read the status, and the call screen
     * comes back if she left it (HOME, another screen), so no state change happens unseen.
     */
    private void afterCallChange(boolean relaunch) {
        StatusCenter.notifyChanged(this);
        if (!relaunch || InCallActivity.isOnScreen()) return;
        if (activeCall == null && (lastEndedCall == null || InCallActivity.endCardShown(lastEndedCall))) return;
        try {
            startActivity(new Intent(this, InCallActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP));
        } catch (RuntimeException e) {
            Log.w(TAG, "call screen could not be brought back", e);
        }
    }

    /**
     * «Te llama Paco.» between rings, a few times, only while this call is still ringing.
     * Silent in quiet mode (church, doctor, 1 h silence), checked each time because quiet can start mid-ring.
     */
    private void announceCaller(Call call, String spoken, int round) {
        handler.postDelayed(() -> {
            if (activeCall != call || call.getState() != Call.STATE_RINGING) return;
            if (!AbueloStore.isTemporaryQuietActive(this)) {
                announcing = call;
                VoiceSpeaker.speak(this, StatusCenter.privateLock(this)?AppText.get(R.string.incoming_call):spoken);
            }
            if (round + 1 < ANNOUNCE_TIMES) announceCaller(call, spoken, round + 1);
        }, call, round == 0 ? ANNOUNCE_FIRST_MS : ANNOUNCE_REPEAT_MS);
    }

    /** She answered or hung up, or the call stopped ringing: no more names, and the one being said is cut. */
    private void stopAnnouncing(Call call) {
        if (call == null) return;
        handler.removeCallbacksAndMessages(call);
        if (announcing == call) {
            announcing = null;
            VoiceSpeaker.stop();
        }
    }

    /** True while another call is live (call waiting): nothing is said over the call she is in. */
    private boolean hasOtherLiveCall(Call call) {
        for (Call c : getCalls()) {
            if (c != call && c.getState() != Call.STATE_DISCONNECTED) return true;
        }
        return false;
    }

    /**
     * The other side hung up the call she was in while her first call was on hold. Telecom resumes a
     * held call only after a hang-up from her side, and the call screen has no resume key, so resume it.
     */
    private void resumeHeldCallIfAlone(int endedCause) {
        if (endedCause == DisconnectCause.LOCAL || endedCause == DisconnectCause.CANCELED) return;
        Call held = null;
        for (Call c : getCalls()) {
            int s = c.getState();
            if (s == Call.STATE_HOLDING) {
                if (held == null) held = c;
            } else if (s != Call.STATE_DISCONNECTED && s != Call.STATE_DISCONNECTING) {
                return;
            }
        }
        if (held == null) return;
        activeCall = held;
        held.unhold();
    }

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
    }

    @Override
    public void onDestroy() {
        stopLoudRinging();
        releaseProximityLock();
        if (instance == this) instance = null;
        super.onDestroy();
    }

    @Override
    public void onCallAdded(Call call) {
        super.onCallAdded(call);
        activeCall = call;
        call.registerCallback(callCallback);
        TelecomHelper.noteCallAdded(call);
        TelecomHelper.chooseAccountIfAsked(this, call);
        // Calling out with the phone at her ear: the screen goes dark against her cheek from the start.
        if (!TelecomHelper.isIncoming(call)) updateProximityLock(isSpeakerOn());

        String number = callerNumber(call);
        AbueloStore.ContactItem contact = AbueloStore.findContactByNumber(this, number);

        if (call.getState() == Call.STATE_RINGING) {
            currentCallWasIncoming = true;
            currentCallWasAnswered = false;
            startLoudRinging();
            // Optional Maximiliana-style auto-answer, always after a 4-second spoken notice.
            // Quiet mode (church, doctor, 1 h silence) never auto-answers: the speaker and the
            // microphone are not opened without the notice, so the call only vibrates and she
            // answers with the green button. Checked again at answer time: quiet can start meanwhile.
            if (contact != null && contact.autoAnswer && !StatusCenter.privateLock(this) && !AbueloStore.isTemporaryQuietActive(this)) {
                announcing = call; // cut if the caller hangs up during the notice
                VoiceSpeaker.speak(this, AppText.get(R.string.auto_answer_from) + contact.name + AppText.get(R.string.auto_answer_speaker));
                handler.postDelayed(() -> {
                    if (activeCall == call && call.getState() == Call.STATE_RINGING
                            && !StatusCenter.privateLock(this) && !AbueloStore.isTemporaryQuietActive(this)) {
                        answerCurrentCall();
                        setSpeakerphone(true);
                    }
                }, call, AUTO_ANSWER_DELAY_MS);
            } else if (!hasOtherLiveCall(call)) {
                announceCaller(call, contact != null
                        ? getString(R.string.call_announce_named, contact.name)
                        : getString(R.string.call_announce_unknown), 0);
            }
        }

        Intent ui = new Intent(this, InCallActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        startActivity(ui);
        notifyUi(false); // the call screen was just started above
    }

    @Override
    public void onCallRemoved(Call call) {
        super.onCallRemoved(call);
        StatusCenter.callArrived();
        call.unregisterCallback(callCallback);
        stopLoudRinging();
        releaseProximityLock();

        String number = callerNumber(call);
        DisconnectCause cause = call.getDetails() != null ? call.getDetails().getDisconnectCause() : null;
        int causeCode = cause != null ? cause.getCode() : DisconnectCause.UNKNOWN;
        boolean missed = causeCode == DisconnectCause.MISSED
                || (currentCallWasIncoming && !currentCallWasAnswered && causeCode != DisconnectCause.REJECTED);
        if (missed && !number.isEmpty()) {
            NoticeCenter.recordMissedCall(getApplicationContext(), number, System.currentTimeMillis());
        }
        currentCallWasIncoming = false;
        currentCallWasAnswered = false;

        if (activeCall == call) {
            activeCall = getCalls().isEmpty() ? null : getCalls().get(0);
        }
        lastEndedCall = call;
        lastEndedAtUptime = android.os.SystemClock.uptimeMillis();
        handler.postDelayed(() -> {
            if (lastEndedCall == call) lastEndedCall = null; // its end card is over; do not keep the call alive
        }, Ui.CALL_NO_ANSWER_MS);
        resumeHeldCallIfAlone(causeCode);
        notifyUi();

        // Contextual Post-Call Hook: 1.5s after hanging up a normal call (never after 112),
        // gently remind pending medication while the grandparent already holds the phone!
        if (activeCall == null && !"112".equals(number) && !"061".equals(number) && !"091".equals(number)) {
            handler.postDelayed(() -> {
                ReminderScheduler.afterCall(getApplicationContext()); // waits for the end card
            }, 1500L);
        }
    }

    @Override
    public void onCallAudioStateChanged(CallAudioState audioState) {
        super.onCallAudioStateChanged(audioState);
        notifyUi(false); // the ALTAVOZ key follows the real route, which changes a moment after the tap
    }

    @Override
    public void onSilenceRinger() {
        // Deliberately ignored! Seniors accidentally press volume-down on the side when picking up a ringing phone.
        Log.i(TAG, "Ignored accidental volume-button ringer silence");
    }

    public void answerCurrentCall() {
        Call c = activeCall;
        if (c != null) {
            stopLoudRinging();
            stopAnnouncing(c);
            c.answer(0);
        }
    }

    public void hangupCurrentCall() {
        Call c = activeCall;
        stopLoudRinging();
        if (c != null) {
            stopAnnouncing(c);
            c.disconnect();
        }
    }

    @SuppressWarnings("deprecation")
    public void setSpeakerphone(boolean speaker) {
        setAudioRoute(speaker ? CallAudioState.ROUTE_SPEAKER : CallAudioState.ROUTE_EARPIECE);
        updateProximityLock(speaker);
        notifyUi(false);
    }

    public boolean isSpeakerOn() {
        CallAudioState state = getCallAudioState();
        return state != null && state.getRoute() == CallAudioState.ROUTE_SPEAKER;
    }

    public static String callerNumber(Call call) {
        if (call == null || call.getDetails() == null) return "";
        Uri handle = call.getDetails().getHandle();
        return handle == null ? "" : handle.getSchemeSpecificPart();
    }

    private void startLoudRinging() {
        if (!AbueloStore.isTemporaryQuietActive(this)) {
            AbueloCoreService.enforceSafeState(this, "incoming_call");
            try {
                Uri uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE);
                ringtone = RingtoneManager.getRingtone(getApplicationContext(), uri);
                if (ringtone != null) {
                    ringtone.setAudioAttributes(new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build());
                    ringtone.setLooping(true);
                    ringtone.play();
                }
            } catch (RuntimeException e) {
                Log.w(TAG, "Ringtone play fallback", e);
            }
        }
        try {
            vibrator = getSystemService(Vibrator.class);
            if (vibrator != null && vibrator.hasVibrator()) {
                vibrator.vibrate(VibrationEffect.createWaveform(new long[]{0, 800, 600}, 0));
            }
        } catch (RuntimeException ignored) {}
    }

    private void stopLoudRinging() {
        try {
            if (ringtone != null && ringtone.isPlaying()) {
                ringtone.stop();
            }
        } catch (RuntimeException ignored) {}
        ringtone = null;
        try {
            if (vibrator != null) vibrator.cancel();
        } catch (RuntimeException ignored) {}
    }

    private void updateProximityLock(boolean speakerOn) {
        if (speakerOn) {
            releaseProximityLock();
            return;
        }
        try {
            PowerManager pm = getSystemService(PowerManager.class);
            if (pm != null && pm.isWakeLockLevelSupported(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK)) {
                if (proximityLock == null) {
                    proximityLock = pm.newWakeLock(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK, "abuelo:incall");
                }
                if (!proximityLock.isHeld()) proximityLock.acquire(3600_000L);
            }
        } catch (RuntimeException ignored) {}
    }

    private void releaseProximityLock() {
        try {
            if (proximityLock != null && proximityLock.isHeld()) {
                proximityLock.release();
            }
        } catch (RuntimeException ignored) {}
    }
}
