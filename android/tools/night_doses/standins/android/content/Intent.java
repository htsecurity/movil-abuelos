package android.content;

import java.util.HashMap;
import java.util.Map;

public class Intent {
    public static final String ACTION_BOOT_COMPLETED = "android.intent.action.BOOT_COMPLETED";
    public static final String ACTION_MY_PACKAGE_REPLACED = "android.intent.action.MY_PACKAGE_REPLACED";
    public static final String ACTION_TIME_CHANGED = "android.intent.action.TIME_SET";

    /** The screen or receiver it is for; null when it only has an action. */
    public Class<?> target;
    private final Map<String, Object> extras = new HashMap<>();
    private String action;

    public Intent(String action) {
        this.action = action;
    }

    public Intent(Context c, Class<?> target) {
        this.target = target;
    }

    public Intent setAction(String value) {
        action = value;
        return this;
    }

    public String getAction() {
        return action;
    }

    public Intent setPackage(String name) {
        return this;
    }

    public Intent addFlags(int more) {
        return this;
    }

    public Intent putExtra(String key, String value) {
        extras.put(key, value);
        return this;
    }

    public Intent putExtra(String key, boolean value) {
        extras.put(key, value);
        return this;
    }

    public boolean getBooleanExtra(String key, boolean otherwise) {
        return (Boolean) extras.getOrDefault(key, otherwise);
    }

    public String getStringExtra(String key) {
        return (String) extras.get(key);
    }
}
