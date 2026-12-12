package org.abueloos.os;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.media.AudioManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

/**
 * When the browser looks at calls again (InternetActivity): on every status change and audio-mode
 * change while the screen exists, hidden or not (so a call that starts while she is in another app
 * is seen), and once a second while it is on screen. Each look also records the call in WebCalls,
 * which keeps the 2-minute window right for calls that Telecom does not list (WhatsApp).
 * While on screen it also re-reads the title bar when Telecom's «in a call» flips: the bar itself
 * re-reads only on the status broadcast, the minute tick and focus, so when Telecom flips at
 * another moment its «VOLVER A LA LLAMADA» key came late, lingered or did not come.
 */
final class WebCallWatch {
    private static final long POLL_MS = 1000L;

    private final Activity a;
    private final Runnable onLook;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable poll = this::look;
    private final BroadcastReceiver statusChanged = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
            onLook.run();
        }
    };
    private boolean registered;
    private boolean polling;
    /** AudioManager.OnModeChangedListener on Android 12+ (Object: the type is missing before). */
    private Object modeListener;
    /** Telecom's answer at the last look on screen (null: not looked yet). */
    private Boolean telecomCall;

    WebCallWatch(Activity a, Runnable onLook) {
        this.a = a;
        this.onLook = onLook;
    }

    /** From creation: status changes and the audio mode. */
    void start() {
        if (registered) return;
        IntentFilter f = new IntentFilter(StatusCenter.ACTION_CHANGED);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            a.registerReceiver(statusChanged, f, Context.RECEIVER_NOT_EXPORTED);
        } else {
            a.registerReceiver(statusChanged, f);
        }
        registered = true;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            AudioManager audio = a.getSystemService(AudioManager.class);
            if (audio != null) {
                AudioManager.OnModeChangedListener l = mode -> onLook.run();
                audio.addOnModeChangedListener(a.getMainExecutor(), l);
                modeListener = l;
            }
        }
    }

    /** On screen (true): looks now and then every second; hidden (false): only on changes. */
    void setPolling(boolean on) {
        polling = on;
        handler.removeCallbacks(poll);
        if (on) look();
    }

    /** At destruction. */
    void stop() {
        setPolling(false);
        if (registered) {
            try {
                a.unregisterReceiver(statusChanged);
            } catch (IllegalArgumentException ignored) {
                // Not registered.
            }
            registered = false;
        }
        if (modeListener != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            AudioManager audio = a.getSystemService(AudioManager.class);
            if (audio != null) audio.removeOnModeChangedListener((AudioManager.OnModeChangedListener) modeListener);
            modeListener = null;
        }
    }

    private void look() {
        handler.removeCallbacks(poll);
        onLook.run();
        if (!polling) return;
        refreshTitleOnCallChange();
        handler.postDelayed(poll, POLL_MS);
    }

    private void refreshTitleOnCallChange() {
        boolean call = StatusCenter.isInCall(a);
        if (telecomCall != null && telecomCall == call) return;
        telecomCall = call;
        TitleBar bar = TitleBar.find(a);
        if (bar != null) bar.refresh(null);
    }
}
