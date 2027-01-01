package org.abueloos.os;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.drawable.Drawable;
import android.media.AudioManager;
import android.os.SystemClock;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.widget.Button;

/**
 * The press machinery behind every key (used through Ui): the Raku-Raku palm filter, the delayed
 * pressed look, the per-view repeat guard, the GuardedRoot lock, click plus haptic, and onClick
 * for TalkBack. State lives in a tag on the view, so it dies with the view.
 */
final class Press {
    private Press() {}

    /** Per-view press state: kept across restyles, so the repeat guard survives a key being redrawn. */
    private static final class State {
        Drawable rest;
        Drawable pressed;
        float restTranslation;
        /** False for an unavailable key: it shows no travel when pressed. */
        boolean sinks = true;
        /** True while the key must not answer at all (a pager waiting for its page): no click, no look. */
        boolean inert;
        final KeyTouch touch = new KeyTouch(Ui.REPEAT_GUARD_MS);
        Runnable onPress;
        boolean down;
        /** The finger that came down on the key. */
        int finger;
        Runnable showPressed;
    }

    private static State state(View v) {
        Object tag = v.getTag(R.id.kit_press);
        if (tag instanceof State) return (State) tag;
        State s = new State();
        v.setTag(R.id.kit_press, s);
        return s;
    }

    static void bind(View v, Drawable rest, Drawable pressed, float restTranslation, Runnable onPress) {
        State s = state(v);
        if (s.showPressed != null) v.removeCallbacks(s.showPressed);
        s.rest = rest;
        s.pressed = pressed;
        s.restTranslation = restTranslation;
        s.onPress = onPress;
        s.down = false;
        showRest(v, s);
        v.setFocusable(true);
        FitCheck.watchOnAttachOnce(v);
        listen(v);
    }

    static void onTap(View v, Runnable onTap) {
        state(v).onPress = onTap;
        listen(v);
    }

    /**
     * A key of Android's own (those of its dialogs) keeps its click, and only a real press gets to it. The click
     * is posted, as Android does, so that a dialog it closes is not taken from under the touch.
     */
    static void onPlainKey(View v) {
        state(v).onPress = () -> v.post(v::callOnClick);
        listenToTouches(v);
    }

    private static void listen(View v) {
        listenToTouches(v);
        // TalkBack, Switch Access and the keyboard "click" through performClick(), not touches,
        // and their synthetic tap is shorter than the 55 ms palm filter: answer them here.
        v.setOnClickListener(view -> fire(view, state(view), SystemClock.uptimeMillis()));
    }

    @SuppressLint("ClickableViewAccessibility")
    private static void listenToTouches(View v) {
        v.setClickable(true);
        final int slop = Ui.dp(v.getContext(), Ui.RELEASE_SLOP_DP);
        v.setOnTouchListener((view, event) -> {
            onTouch(view, state(view), event, slop);
            return true; // the whole gesture is ours, so a finger tap never also reaches onClick
        });
    }

    private static void onTouch(View view, State st, MotionEvent event, int slop) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            if (st.inert || GuardedRoot.isLocked(view)) return;
            st.down = true;
            st.finger = event.getPointerId(0);
            st.touch.touched(event.getEventTime());
            view.drawableHotspotChanged(event.getX(), event.getY());
            showPressedSoon(view, st);
        } else if (action == MotionEvent.ACTION_UP || isOwnFingerOfButton(view, st, event)) {
            boolean press = st.down && !isTakenBack(event) && inside(view, event, slop) && isPress(st, event);
            if (press || action == MotionEvent.ACTION_UP) releaseLook(view, st);
            if (press) fire(view, st, event.getEventTime());
        } else if (action == MotionEvent.ACTION_CANCEL) {
            releaseLook(view, st);
        }
    }

    /**
     * Android gives a key the finger that lands on nothing while another one presses it. Android's own buttons
     * (Videollamadas, the dialogs) must not lose the press for that: their own finger is lifted, the other stays.
     */
    private static boolean isOwnFingerOfButton(View view, State st, MotionEvent event) {
        return view instanceof Button && event.getActionMasked() == MotionEvent.ACTION_POINTER_UP
                && event.getPointerId(event.getActionIndex()) == st.finger;
    }

    /** Android says it was a palm and not a finger, with another finger down (Android 13 and later). */
    static boolean isTakenBack(MotionEvent up) {
        return (up.getFlags() & MotionEvent.FLAG_CANCELED) != 0;
    }

    static void updateLook(View v, Drawable rest, Drawable pressed, float restTranslation, boolean sinks) {
        State s = state(v);
        s.rest = rest;
        s.pressed = pressed;
        s.restTranslation = restTranslation;
        s.sinks = sinks;
        if (!s.down) showRest(v, s);
    }

    static void setRepeatGuardMs(View v, long ms) {
        state(v).touch.setGuardMs(ms);
    }

    static void setTyped(View v) {
        state(v).touch.setTyped();
    }

    static void setInert(View v, boolean inert) {
        State s = state(v);
        s.inert = inert;
        if (inert && s.down) releaseLook(v, s);
    }

    private static boolean inside(View view, MotionEvent event, int slop) {
        float x = event.getX(event.getActionIndex());
        float y = event.getY(event.getActionIndex());
        return x >= -slop && x <= view.getWidth() + slop && y >= -slop && y <= view.getHeight() + slop;
    }

    private static boolean isPress(State st, MotionEvent up) {
        return st.touch.stayed(up.getEventTime(), Ui.RAKU_MIN_PRESS_MS);
    }

    private static void fire(View view, State st, long liftedAt) {
        if (st.inert || GuardedRoot.isLocked(view)) return;
        if (!st.touch.answers(liftedAt, SystemClock.uptimeMillis())) return;
        feedback(view);
        if (st.onPress != null) GuardedRoot.afterTouch(st.onPress);
    }

    static void feedback(View v) {
        v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
        AudioManager am = (AudioManager) v.getContext().getSystemService(Context.AUDIO_SERVICE);
        if (am != null) {
            try {
                am.playSoundEffect(AudioManager.FX_KEY_CLICK, 1.0f);
            } catch (RuntimeException ignored) {
                // no click sound on this device: the vibration still confirms the press
            }
        }
    }

    private static void releaseLook(View view, State st) {
        st.down = false;
        if (st.showPressed != null) view.removeCallbacks(st.showPressed);
        st.showPressed = null;
        showRest(view, st);
    }

    private static void showRest(View v, State s) {
        if (s.rest == null) {
            v.setPressed(false); // a plain tap keeps its own look
            return;
        }
        v.setBackground(s.rest);
        v.setTranslationY(s.restTranslation);
        v.setElevation(Ui.dp(v.getContext(), Ui.KEY_ELEVATION_DP));
    }

    private static void showPressedSoon(View view, State st) {
        st.showPressed = () -> {
            if (st.down) showPressed(view, st);
        };
        view.postDelayed(st.showPressed, Ui.RAKU_MIN_PRESS_MS);
    }

    private static void showPressed(View v, State s) {
        if (s.rest == null) {
            v.setPressed(true);
            return;
        }
        v.setBackground(s.pressed);
        if (s.sinks) {
            v.setTranslationY(Ui.pressedTravelPx(v.getContext()));
            v.setElevation(Ui.dp(v.getContext(), Ui.KEY_ELEVATION_DP * 0.3f));
        }
    }
}
