package android.content;

import android.app.AlarmManager;

import java.util.HashMap;
import java.util.Map;

/** One phone: what it keeps and its alarms. A screen (android.app.Activity) is a context over it. */
public class Context {
    public static final int MODE_PRIVATE = 0;
    public static final int RECEIVER_NOT_EXPORTED = 4;

    protected final Context base;
    /** What stays when the phone is turned off, by the name of the file. */
    public final Map<String, StoredPreferences> stores = new HashMap<>();
    public AlarmManager alarms = new AlarmManager();

    public Context(Context base) {
        this.base = base;
    }

    public Context getApplicationContext() {
        return base == null ? this : base;
    }

    public Context createDeviceProtectedStorageContext() {
        return this;
    }

    public boolean isDeviceProtectedStorage() {
        return true;
    }

    public String getPackageName() {
        return "org.abueloos.os";
    }

    public String getString(int id) {
        return "";
    }

    public String getString(int id, Object... args) {
        return "";
    }

    public final int getColor(int id) {
        return 0;
    }

    public final <T> T getSystemService(Class<T> type) {
        if (base != null) return base.getSystemService(type);
        return type == AlarmManager.class ? type.cast(alarms) : null;
    }

    public void sendBroadcast(Intent i) {}

    public void startActivity(Intent i) {
        base.startActivity(i);
    }

    public Intent registerReceiver(BroadcastReceiver r, IntentFilter f) {
        return null;
    }

    public Intent registerReceiver(BroadcastReceiver r, IntentFilter f, int flags) {
        return null;
    }

    public SharedPreferences getSharedPreferences(String name, int mode) {
        if (base != null) return base.getSharedPreferences(name, mode);
        return stores.computeIfAbsent(name, n -> new StoredPreferences());
    }
}
