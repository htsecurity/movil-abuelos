package org.json;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

/** The part of Android's org.json that the lists and their sync use, with its handling of null. */
public class JSONObject {
    public static final Object NULL = new Object() {
        @Override
        public String toString() {
            return "null";
        }
    };

    final Map<String, Object> values = new LinkedHashMap<>();

    public JSONObject() {}

    public JSONObject(String text) throws JSONException {
        Object parsed = new JsonText(text).whole();
        if (!(parsed instanceof JSONObject)) throw new JSONException("not an object");
        values.putAll(((JSONObject) parsed).values);
    }

    /** For the pretended cloud: the row as a map that can be changed. */
    public Map<String, Object> map() {
        return values;
    }

    public boolean has(String key) {
        return values.containsKey(key);
    }

    public boolean isNull(String key) {
        return values.get(key) == null || values.get(key) == NULL;
    }

    public Object opt(String key) {
        return values.get(key);
    }

    public JSONObject put(String key, Object value) throws JSONException {
        if (value == null) values.remove(key);
        else values.put(key, value);
        return this;
    }

    public JSONObject put(String key, boolean value) throws JSONException {
        return put(key, (Object) value);
    }

    public JSONObject put(String key, int value) throws JSONException {
        return put(key, (Object) value);
    }

    public JSONObject put(String key, long value) throws JSONException {
        return put(key, (Object) value);
    }

    public JSONObject put(String key, double value) throws JSONException {
        return put(key, (Object) value);
    }

    public String getString(String key) throws JSONException {
        if (!has(key)) throw new JSONException("no value for " + key);
        return String.valueOf(values.get(key));
    }

    public long getLong(String key) throws JSONException {
        if (!(values.get(key) instanceof Number)) throw new JSONException("no number for " + key);
        return ((Number) values.get(key)).longValue();
    }

    public JSONArray getJSONArray(String key) throws JSONException {
        if (values.get(key) instanceof JSONArray) return (JSONArray) values.get(key);
        throw new JSONException("no array for " + key);
    }

    public String optString(String key) {
        return optString(key, "");
    }

    public String optString(String key, String other) {
        return has(key) ? String.valueOf(values.get(key)) : other;
    }

    public boolean optBoolean(String key, boolean other) {
        return values.get(key) instanceof Boolean ? (Boolean) values.get(key) : other;
    }

    public JSONObject optJSONObject(String key) {
        return values.get(key) instanceof JSONObject ? (JSONObject) values.get(key) : null;
    }

    public int length() {
        return values.size();
    }

    public Iterator<String> keys() {
        return values.keySet().iterator();
    }

    public long optLong(String key, long other) {
        return values.get(key) instanceof Number ? ((Number) values.get(key)).longValue() : other;
    }

    public int optInt(String key, int other) {
        return values.get(key) instanceof Number ? ((Number) values.get(key)).intValue() : other;
    }

    public double optDouble(String key, double other) {
        return values.get(key) instanceof Number ? ((Number) values.get(key)).doubleValue() : other;
    }

    @Override
    public String toString() {
        StringBuilder s = new StringBuilder("{");
        for (Map.Entry<String, Object> e : values.entrySet()) {
            s.append(s.length() > 1 ? "," : "").append(JsonText.write(e.getKey())).append(':')
                    .append(JsonText.write(e.getValue()));
        }
        return s.append('}').toString();
    }
}
