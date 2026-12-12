package org.abueloos.os;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.util.Log;

/**
 * Keeps the browser (InternetActivity) at one screen in its own task (owner decision B2). Android
 * puts a singleTask screen that another app starts «for a result» inside that app's task instead,
 * so a second link then made a second browser screen, and ATRÁS on its first page showed the
 * older link instead of the sending app. Such a start is moved: the same address is started again
 * in the browser's own task and the misplaced screen closes at once (its caller gets «cancelled»).
 */
final class WebOwnTask {
    /** Set on the moved start: it is never moved twice, whatever task it lands in. */
    private static final String EXTRA_MOVED = "web_moved_to_own_task";

    private WebOwnTask() {}

    /**
     * True when this screen is not where it belongs and was replaced by a start in its own task:
     * the caller must stop setting up (the screen is already finishing). forResult: started for a
     * result (getCallingActivity, only meaningful at creation).
     */
    static boolean moveIfMisplaced(Activity a, Intent i, boolean forResult, boolean devBuild) {
        if (i != null && i.getBooleanExtra(EXTRA_MOVED, false)) return false;
        if (!forResult && a.isTaskRoot()) return false;
        Log.i(WebShield.TAG, "browser started inside another task" + (forResult ? " for a result" : "")
                + ": moved to its own task");
        Intent fresh = new Intent(a, InternetActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(EXTRA_MOVED, true);
        if (i != null) {
            fresh.setAction(i.getAction());
            fresh.setData(i.getData());
            // Who sent the link (the «toca ATRÁS» hint for WhatsApp); the moved start would say «us».
            Uri referrer = a.getReferrer();
            if (referrer != null) fresh.putExtra(Intent.EXTRA_REFERRER, referrer);
            if (devBuild) copyDevExtras(i, fresh);
        }
        a.setResult(Activity.RESULT_CANCELED);
        // Closed first, so the new start never finds this misplaced screen to reuse.
        a.finish();
        a.startActivity(fresh);
        return true;
    }

    private static void copyDevExtras(Intent from, Intent to) {
        for (String key : new String[]{InternetActivity.EXTRA_DEV_TEXT, InternetActivity.EXTRA_DEV_CALL_CARD}) {
            String v = from.getStringExtra(key);
            if (v != null) to.putExtra(key, v);
        }
    }
}
