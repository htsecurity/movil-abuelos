package android.content;

import java.util.HashMap;
import java.util.Map;

/** Keeps what the listener asks for. */
public final class Intent {
    public final Map<String, Object> extras = new HashMap<>();

    public Intent(String action) {}

    public Intent putExtra(String name, String value) {
        extras.put(name, value);
        return this;
    }

    public Intent putExtra(String name, boolean value) {
        extras.put(name, value);
        return this;
    }

    public Intent putExtra(String name, int value) {
        extras.put(name, value);
        return this;
    }

    public Intent putExtra(String name, long value) {
        extras.put(name, value);
        return this;
    }
}
