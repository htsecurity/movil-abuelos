package android.app;

import android.content.Context;
import android.content.Intent;

public class Activity extends Context {
    private Intent intent;
    protected boolean finishing;

    public Activity() {
        super(null);
    }

    protected Activity(Context phone) {
        super(phone);
    }

    public Intent getIntent() {
        return intent;
    }

    public void setIntent(Intent i) {
        intent = i;
    }

    public void finish() {
        finishing = true;
    }

    public boolean isFinishing() {
        return finishing;
    }

    public boolean isChangingConfigurations() {
        return false;
    }

    protected void onNewIntent(Intent i) {}

    protected void onUserLeaveHint() {}

    protected void onResume() {}

    protected void onPause() {}

    protected void onStop() {}

    protected void onDestroy() {}
}
