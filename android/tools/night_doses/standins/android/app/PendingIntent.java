package android.app;

import android.content.Context;
import android.content.Intent;

public final class PendingIntent {
    /** The number that tells one alarm from another: the app gives each medicine its own. */
    final int request;
    public final Intent intent;

    private PendingIntent(int request, Intent intent) {
        this.request = request;
        this.intent = intent;
    }

    public static PendingIntent getBroadcast(Context c, int request, Intent i, int flags) {
        return new PendingIntent(request, i);
    }

    public static PendingIntent getActivity(Context c, int request, Intent i, int flags) {
        return new PendingIntent(request, i);
    }
}
