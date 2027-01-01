package org.abueloos.os;

import android.app.Activity;
import android.content.Intent;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.WindowManager;

import java.util.Collections;
import java.util.List;

/**
 * PREGUNTAR (spec §6.14): the phone listens with its own recognizer and answers from what it
 * already knows or from free public data. Layout in AskScreen. Calls the answer starts go through
 * the 3 s countdown (§6.6); call keys an answer offers call at once (never during a call). When it
 * does not understand her twice in a row, it offers somebody to call (AskMisses).
 */
public final class AskActivity extends Activity {
    /** DEV_LOCAL build only: text fed to the same pipeline as speech (tests without a microphone). */
    static final String EXTRA_DEV_TEXT = "ask_text";
    private static final long TORCH_AUTO_OFF_MS = 10 * 60_000L;
    /** Opens Radio after its sentence; this long at most if the voice never reports the end. */
    private static final long RADIO_OPEN_MAX_MS = 8_000L;
    private static final int AVATAR_DP = 140;
    /** Kept when she leaves and comes back: asking again from Inicio is still the second time. Main thread only. */
    private static final AskMisses MISSES = new AskMisses();
    private static final String STATE_NOT_CALLED = "not_called";
    private static final String STATE_OFFERS_112 = "offers_112";
    /** From the note of Home: the count of 112 was cut, and its key goes back on the screen. */
    static final String EXTRA_OFFER_112 = "offer_112";

    private final Handler handler = new Handler(Looper.getMainLooper());
    private AskScreen screen;
    private AskListener listener;
    private String lastReply = "";
    /** Bumped by every new question, so a slow answer to an older one is dropped. */
    private int turn;
    private boolean visible = false;
    /** What it had to say while another screen (a medicine, a call) was over this one: once she is back. */
    private Runnable onReturn;
    /** The last answer was about her medicines: she may take one before she looks at it again. */
    private boolean aboutPills = false;
    /** The last countdown was cut by something that was not her: still said if this screen is made again. */
    private boolean notCalled = false;
    /** And it was the one before 112: this screen made again has that key too. */
    private boolean offers112 = false;
    /** The key of 112 is on the screen: a medicine waits a little, and nothing but her changes the keys. */
    private boolean helpUp = false;
    private final Runnable torchAutoOff = () -> {
        AskDevice.setTorch(getApplicationContext(), false);
        if (!helpUp) screen.showQuestions();
    };
    private final Runnable openRadio = this::openRadioNow;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        Ui.onBack(this, this::finish);
        screen = new AskScreen(this, new AskScreen.Host() {
            @Override
            public void onTalk() {
                onTalkPressed();
            }

            @Override
            public void onQuestion(String question) {
                VoiceSpeaker.stop();
                ask(Collections.singletonList(question));
            }
        });
        listener = new AskListener(this, new Heard());
        notCalled = savedInstanceState != null && savedInstanceState.getBoolean(STATE_NOT_CALLED);
        offers112 = savedInstanceState != null ? savedInstanceState.getBoolean(STATE_OFFERS_112)
                : getIntent().getBooleanExtra(EXTRA_OFFER_112, false);
        screen.showMessage(notCalled ? getString(R.string.ask_not_called) : greeting());
        if (offers112) offerSomebodyAnd112(getString(R.string.ask_112_not_called));
        screen.read();
        handleDevText(getIntent());
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putBoolean(STATE_NOT_CALLED, notCalled);
        out.putBoolean(STATE_OFFERS_112, offers112);
    }

    @Override
    protected void onResume() {
        super.onResume();
        visible = true;
        if (helpUp) StatusCenter.helpKeysShown(this);
        boolean changed = pillsChanged();
        Runnable owed = onReturn;
        onReturn = null;
        if (owed != null) owed.run();
        else if (changed) screen.read();
    }

    /** Her yes on the reminder, over this screen: the card must not go on saying that she has not taken it. */
    private boolean pillsChanged() {
        if (!aboutPills || !screen.text().equals(lastReply)) return false;
        String now = AskBrain.medicines(this);
        if (now.equals(lastReply)) return false;
        lastReply = now;
        screen.showAnswer(now, null, false);
        return true;
    }

    /** Never over another screen: its voice would cut that of the medicine that has just rung. */
    private void whenSheLooks(Runnable say) {
        if (visible) say.run();
        else onReturn = say;
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        handleDevText(intent);
    }

    @Override
    protected void onPause() {
        visible = false;
        StatusCenter.helpKeysGone(this);
        handler.removeCallbacks(openRadio);
        boolean cut = listener.isListening();
        listener.destroy();
        screen.stopReading();
        screen.setListening(false);
        if (cut) screen.showMessage(greeting()); // or she would come back to «Te escucho…», and nobody listens
        // A call that just started speaks its own sentence: never cut it (D22).
        if (!StatusCenter.isInCall(this) || !VoiceSpeaker.isSpeaking()) VoiceSpeaker.stop();
        AskDevice.stopSlow();
        if (AskDevice.isTorchOn()) {
            handler.removeCallbacks(torchAutoOff);
            AskDevice.setTorch(getApplicationContext(), false);
            if (!helpUp) screen.showQuestions();
        }
        super.onPause();
    }

    /** Whether the keys under the card are now those of help. */
    private void helpKeys(boolean up) {
        helpUp = up;
        if (up && visible) StatusCenter.helpKeysShown(this);
        else StatusCenter.helpKeysGone(this);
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

    private void handleDevText(Intent i) {
        String text = i == null ? null : i.getStringExtra(EXTRA_DEV_TEXT);
        if (text == null || text.trim().isEmpty() || !CloudConfigReceiver.isDevLocalBuild(this)) return;
        i.removeExtra(EXTRA_DEV_TEXT);
        ask(Collections.singletonList(text.trim()));
    }

    private String greeting() {
        String name = AbueloStore.greetingName(this);
        if (!AskListener.isAvailable(this)) return getString(R.string.ask_no_mic);
        return name.isEmpty() ? getString(R.string.ask_greeting_no_name) : getString(R.string.ask_greeting, name);
    }

    // ---- Listening ----

    private void onTalkPressed() {
        if (listener.isListening()) {
            listener.finish();
            return;
        }
        VoiceSpeaker.stop(); // never listen to ourselves
        AskDevice.stopSlow();
        screen.stopReading();
        if(checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)!=0){
            requestPermissions(new String[]{android.Manifest.permission.RECORD_AUDIO},37);return;
        }
        if (!listener.start()) {
            sayMessage(getString(R.string.ask_no_mic));
            return;
        }
        turn++;
        if (!AskDevice.isTorchOn()) {
            helpKeys(false);
            screen.showQuestions();
        }
        screen.setListening(true);
        screen.showMessage(AppText.get(R.string.mic_loading));
    }

    @Override public void onRequestPermissionsResult(int code,String[] p,int[] result){
        super.onRequestPermissionsResult(code,p,result);
        if(code==37){
            if(result.length>0&&result[0]==0)handler.postDelayed(()->{if(visible)onTalkPressed();},300);
            else sayMessage(AppText.get(R.string.mic_denied));
        }
    }
    private final class Heard implements AskListener.Callback {
        public void ready(){screen.showMessage(AppText.get(R.string.mic_ready));}
        public void processing(){screen.showMessage(AppText.get(R.string.mic_wait));}
        @Override
        public void onPartial(String text) {
            screen.showMessage("«" + text + "»");
        }

        @Override
        public void onHeard(List<String> guesses) {
            ask(guesses);
        }

        @Override
        public void onNotHeard() {
            screen.setListening(false);
            if (!missedAgain(R.string.ask_missed_twice)) sayMessage(getString(R.string.ask_not_heard));
        }

        @Override
        public void onUnavailable() {
            screen.setListening(false);
            if (!missedAgain(R.string.ask_no_mic_twice)) sayMessage(getString(R.string.ask_no_mic));
        }
    }

    // ---- Answering ----

    /** Same pipeline for speech, question keys and the DEV text. */
    private void ask(List<String> guesses) {
        notCalled = false;
        offers112 = false;
        StatusCenter.NOT_CALLED.answered();
        listener.destroy();
        screen.setListening(false);
        screen.setThinking(true);
        final int myTurn = ++turn;
        screen.showMessage(getString(R.string.ask_thinking));
        final android.content.Context app = getApplicationContext();
        final AskChoices.Room room = screen.room();
        new Thread(() -> {
            AskBrain.Answer a;
            try {
                a = AskBrain.answer(app, guesses, room);
            } catch (RuntimeException e) {
                android.util.Log.w(AskWeb.TAG, "answer failed: " + e.getClass().getSimpleName());
                a = AskBrain.Answer.missed(app.getString(R.string.ask_confused));
            }
            final AskBrain.Answer answer = a;
            runOnUiThread(() -> {
                if (myTurn == turn && !isFinishing()) apply(answer);
            });
        }, "ask-answer").start();
    }

    private void apply(AskBrain.Answer a) {
        screen.setThinking(false);
        if (a.action != AskBrain.Action.MISSED) MISSES.understood();
        else if (missedAgain(R.string.ask_missed_twice)) return;
        if (a.action == AskBrain.Action.REPEAT) {
            String again = lastReply.isEmpty() ? getString(R.string.ask_greeting_no_name) : lastReply;
            screen.showAnswer(again, null, false);
            whenSheLooks(() -> AskDevice.speakSlowly(this, screen.text()));
            return;
        }
        lastReply = a.text;
        aboutPills = a.action == AskBrain.Action.MEDS;
        helpKeys(false);
        screen.showAnswer(a.text, a.weather, a.tomorrow);
        switch (a.action) {
            case CALL:
                if (!canCountDown()) {
                    offerCallKeys(a.people);
                    return;
                }
                // The countdown says «Voy a llamar a Paco…» itself: the answer is shown, not spoken.
                startCountdown(a.people);
                return;
            case HELP_BUTTONS:
                offerHelp(a.people, a.choices);
                break;
            case WHERE_BUTTONS:
                offerCalls(a.people, false);
                break;
            case PICK_CONTACT:
                offerChoices(a.people, a.choices);
                break;
            case TORCH_ON:
                handler.removeCallbacks(torchAutoOff);
                handler.postDelayed(torchAutoOff, TORCH_AUTO_OFF_MS);
                screen.showLightOff(this::torchOff);
                break;
            case OPEN_RADIO:
                whenSheLooks(() -> {
                    VoiceSpeaker.speakThen(this, a.text, openRadio);
                    handler.postDelayed(openRadio, RADIO_OPEN_MAX_MS);
                });
                return;
            case TORCH_OFF:
            default:
                handler.removeCallbacks(torchAutoOff);
                if (AskDevice.isTorchOn()) screen.showLightOff(this::torchOff);
                else screen.showQuestions();
        }
        whenSheLooks(screen::read);
    }

    /**
     * Counts a miss. From the second in a row on, the questions give way to two keys: the first of the
     * family's order, as for help, and 112. She may need help with the internet down, so not being able to
     * listen counts too.
     */
    private boolean missedAgain(int text) {
        if (!MISSES.missed(SystemClock.elapsedRealtime())) return false;
        offerSomebodyAnd112(getString(text));
        whenSheLooks(screen::read);
        return true;
    }

    private void offerSomebodyAnd112(String text) {
        lastReply = text;
        screen.showAnswer(lastReply, null, false);
        Key sos = screen.offerKey(Key.Kind.GO, R.drawable.ic_call, getString(R.string.ask_call_112), this::countDownTo112);
        List<AbueloStore.ContactItem> people = AskBrain.callable(this);
        if (people.isEmpty()) {
            screen.showOffer(sos, null);
        } else {
            AbueloStore.ContactItem who = people.get(0);
            screen.showOffer(screen.callKey(who, () -> AskScreen.callNow(this, who.phone)), sos);
        }
        helpKeys(true);
    }

    void sayMessage(String text) {
        screen.showMessage(text);
        VoiceSpeaker.speak(this, text); // the answer to her own tap
    }

    private void openRadioNow() {
        handler.removeCallbacks(openRadio);
        if (!visible || isFinishing() || StatusCenter.callOnItsWay(this)) return; // she asked for a call meanwhile
        startActivity(new Intent(this, RadioActivity.class));
    }

    // ---- Calls ----

    /**
     * The countdown needs her eyes on this screen and no call: the kit cancels it otherwise, and its
     * warning would talk over a call or another screen.
     */
    private boolean canCountDown() {
        return visible && !isFinishing() && !AskScreen.inCallOrEndCard(this);
    }

    /**
     * A call she asked for while she cannot see the countdown (another screen, a call, its end
     * card): no call; the card says to tap the green key. Spoken only on this screen (after the call
     * when one is on).
     */
    private void offerCallKeys(List<AbueloStore.ContactItem> people) {
        lastReply = getString(R.string.ask_call_tap);
        screen.showAnswer(lastReply, null, false);
        offerCalls(people, false);
        whenSheLooks(screen::read);
    }

    /**
     * «VOY A LLAMAR A» + 3, 2, 1 with the red NO LLAMAR (spec §6.6). Cancelled without her NO
     * LLAMAR (she left, a call came): the call key stays offered instead.
     */
    private void startCountdown(List<AbueloStore.ContactItem> people) {
        AbueloStore.ContactItem who = people.get(0);
        Drawable avatar = Ui.avatarDrawableForName(this, who.name, who.photoPath, who.initials(), who.colorHex,
                AVATAR_DP);
        Sheet.countdown(this, NoticeCenter.titleCase(who.name), avatar, Ui.COUNTDOWN_STEPS, () -> {
            if (StatusCenter.isInCall(this)) return; // never a second call on top
            TelecomHelper.placeDirectCall(this, who.phone);
        }, () -> {
            if (canCountDown()) {
                screen.showAnswer(getString(R.string.kit_countdown_cancel_spoken), null, false);
                screen.showQuestions();
            } else {
                offerCallKeys(people);
            }
        }, () -> tellNotCalled(people));
    }

    /**
     * Something that was not her ended the count: she hears it at once, and the call key stays
     * offered here. If she goes to Home instead, Home shows it.
     */
    private void tellNotCalled(List<AbueloStore.ContactItem> people) {
        notCalled = true;
        StatusCenter.NOT_CALLED.write(CountdownRules.From.ASK, SystemClock.elapsedRealtime());
        lastReply = getString(R.string.ask_not_called);
        screen.showAnswer(lastReply, null, false);
        offerCalls(people, false);
        VoiceSpeaker.speak(this, lastReply);
    }

    /**
     * She has not said it is an emergency, so a touch by mistake must not reach 112: the same 3, 2, 1
     * as URGENCIA, with the same rules. After NO LLAMAR both keys are still there.
     */
    private void countDownTo112() {
        if (StatusCenter.isInCall(this)) {
            VoiceSpeaker.speak(this, getString(R.string.ask_in_call));
            return;
        }
        offers112 = false;
        Sheet.countdownTo112(this, Ui.COUNTDOWN_STEPS, () -> {
            if (StatusCenter.isInCall(this)) return; // never a second call on top
            TelecomHelper.placeDirectCall(this, "112");
        }, this::tell112NotCalled);
    }

    /** As {@link #tellNotCalled}, with both keys here again. If she goes to Home, its note brings her back to them. */
    private void tell112NotCalled() {
        notCalled = true;
        offers112 = true;
        StatusCenter.NOT_CALLED.write(CountdownRules.From.ASK_112, SystemClock.elapsedRealtime());
        offerSomebodyAnd112(getString(R.string.ask_112_not_called));
        VoiceSpeaker.speak(this, lastReply);
    }

    /** Up to two green «LLAMAR A …» keys; with an emergency, the second row is «LLAMAR AL 112». */
    private void offerCalls(List<AbueloStore.ContactItem> people, boolean emergency) {
        Key first = null;
        Key second = null;
        for (AbueloStore.ContactItem p : people) {
            Key k = screen.callKey(p, () -> AskScreen.callNow(this, p.phone));
            if (first == null) first = k;
            else if (second == null && !emergency) second = k;
        }
        if (emergency) {
            // Her own tap on 112: no countdown, no in-call guard (placeDirectCall stays unguarded).
            Key sos = screen.emergencyKey();
            if (first == null) first = sos;
            else second = sos;
        }
        if (first == null) {
            screen.showQuestions();
        } else {
            screen.showOffer(first, second);
        }
    }

    /** 112 and whoever she asked for; when it is not clear who is hurt, somebody else shares the row with them. */
    private void offerHelp(List<AbueloStore.ContactItem> people, AskChoices choices) {
        if (choices.rows.isEmpty()) offerCalls(people, true);
        else screen.showChoices(choices.rows, who -> AskScreen.callNow(this, people.get(who).phone), screen.emergencyKey());
        helpKeys(true);
    }

    /** «¿A quién llamo?»: a key for each one who fits, and one for LLAMAR when it may be somebody else. */
    private void offerChoices(List<AbueloStore.ContactItem> people, AskChoices choices) {
        Key list = choices.listKey ? screen.offerKey(Key.Kind.NEUTRAL, R.drawable.ic_person, getString(R.string.ask_see_all),
                () -> startActivity(new Intent(this, DialerActivity.class))) : null;
        screen.showChoices(choices.rows, who -> AskScreen.callNow(this, people.get(who).phone), list);
    }

    // ---- Torch ----

    private void torchOff() {
        handler.removeCallbacks(torchAutoOff);
        AskDevice.setTorch(getApplicationContext(), false);
        screen.showQuestions();
        screen.showAnswer(getString(R.string.ask_light_is_off), null, false);
        VoiceSpeaker.speak(this, getString(R.string.ask_light_is_off));
    }
}
