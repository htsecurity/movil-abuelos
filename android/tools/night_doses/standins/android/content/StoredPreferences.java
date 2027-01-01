package android.content;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** SharedPreferences and its editor over one map; a change counts at once, as after apply. */
public final class StoredPreferences implements SharedPreferences, SharedPreferences.Editor {
    public final Map<String, Object> values = new HashMap<>();

    @Override
    public Map<String, ?> getAll() {
        return new HashMap<>(values);
    }

    @SuppressWarnings("unchecked")
    private <T> T get(String key, T otherwise) {
        return values.containsKey(key) ? (T) values.get(key) : otherwise;
    }

    private Editor set(String key, Object value) {
        if (value == null) values.remove(key);
        else values.put(key, value);
        return this;
    }

    @Override
    public String getString(String key, String otherwise) {
        return get(key, otherwise);
    }

    @Override
    public Set<String> getStringSet(String key, Set<String> otherwise) {
        return get(key, otherwise);
    }

    @Override
    public int getInt(String key, int otherwise) {
        return get(key, otherwise);
    }

    @Override
    public long getLong(String key, long otherwise) {
        return get(key, otherwise);
    }

    @Override
    public float getFloat(String key, float otherwise) {
        return get(key, otherwise);
    }

    @Override
    public boolean getBoolean(String key, boolean otherwise) {
        return get(key, otherwise);
    }

    @Override
    public boolean contains(String key) {
        return values.containsKey(key);
    }

    @Override
    public Editor edit() {
        return this;
    }

    @Override
    public Editor putString(String key, String value) {
        return set(key, value);
    }

    @Override
    public Editor putStringSet(String key, Set<String> value) {
        return set(key, value == null ? null : new HashSet<>(value));
    }

    @Override
    public Editor putInt(String key, int value) {
        return set(key, value);
    }

    @Override
    public Editor putLong(String key, long value) {
        return set(key, value);
    }

    @Override
    public Editor putFloat(String key, float value) {
        return set(key, value);
    }

    @Override
    public Editor putBoolean(String key, boolean value) {
        return set(key, value);
    }

    @Override
    public Editor remove(String key) {
        return set(key, null);
    }

    @Override
    public Editor clear() {
        values.clear();
        return this;
    }

    @Override
    public boolean commit() {
        return true;
    }

    @Override
    public void apply() {}

    @Override
    public void registerOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener l) {}

    @Override
    public void unregisterOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener l) {}
}
