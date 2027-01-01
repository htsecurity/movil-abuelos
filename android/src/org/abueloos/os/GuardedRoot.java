package org.abueloos.os;

import android.app.Activity;
import android.content.Context;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewParent;
import android.widget.FrameLayout;

/**
 * Root of every elder screen. While locked it drops touches, so a tremor's second tap never lands
 * on what was just drawn (after a rebuild, a slot swap, CONTESTAR, a call state change, a dismiss),
 * not even when a busy phone hands it over after the lock has ended.
 * A gesture that is already under way when the lock starts is cancelled, never half delivered.
 */
public class GuardedRoot extends FrameLayout {
    private long lockUntil = 0L;
    private boolean gestureOpen = false;
    private boolean night = false;
    /** One for the app: Android hands out one touch at a time, and a key need not look for its root. */
    private static final AfterTouch AFTER_TOUCH = new AfterTouch();

    public GuardedRoot(Context c) {
        super(c);
    }

    /** Extends the lock to at least ms from now; never shortens it. */
    public void lockFor(long ms) {
        long until = SystemClock.uptimeMillis() + ms;
        if (until > lockUntil) lockUntil = until;
    }

    public boolean isLockedNow() {
        return SystemClock.uptimeMillis() < lockUntil;
    }

    /** True on the dark screens (call, camera, lupa): keys pick their on-night edges and lips. */
    public boolean isNight() {
        return night;
    }

    public void setNight(boolean night) {
        this.night = night;
    }

    /** Runs a key's action once the touch under way has reached every view; at once if there is none. */
    static void afterTouch(Runnable action) {
        AFTER_TOUCH.run(action);
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        return AFTER_TOUCH.handOut(() -> deliver(ev));
    }

    private boolean deliver(MotionEvent ev) {
        int action = ev.getActionMasked();
        if (TouchTimes.isLocked(ev.getEventTime(), SystemClock.uptimeMillis(), lockUntil)) {
            if (gestureOpen && action != MotionEvent.ACTION_DOWN) {
                MotionEvent cancel = MotionEvent.obtain(ev);
                cancel.setAction(MotionEvent.ACTION_CANCEL);
                super.dispatchTouchEvent(cancel);
                cancel.recycle();
            }
            gestureOpen = false;
            return true;
        }
        if (action == MotionEvent.ACTION_DOWN) gestureOpen = true;
        boolean handled = super.dispatchTouchEvent(ev);
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) gestureOpen = false;
        return handled;
    }

    /** Locks the activity's GuardedRoot, if it has one (screens built before the kit have none). */
    public static void lock(Activity a, long ms) {
        GuardedRoot root = find(a);
        if (root != null) root.lockFor(ms);
    }

    /** True when the view sits under a GuardedRoot that is locked right now. */
    public static boolean isLocked(View v) {
        GuardedRoot root = enclosing(v);
        return root != null && root.isLockedNow();
    }

    public static GuardedRoot find(Activity a) {
        if (a == null) return null;
        View content = a.findViewById(android.R.id.content);
        if (content instanceof android.view.ViewGroup) {
            android.view.ViewGroup g = (android.view.ViewGroup) content;
            for (int i = 0; i < g.getChildCount(); i++) {
                if (g.getChildAt(i) instanceof GuardedRoot) return (GuardedRoot) g.getChildAt(i);
            }
        }
        return null;
    }

    public static GuardedRoot enclosing(View v) {
        View cur = v;
        while (cur != null) {
            if (cur instanceof GuardedRoot) return (GuardedRoot) cur;
            ViewParent p = cur.getParent();
            cur = p instanceof View ? (View) p : null;
        }
        return null;
    }
}
