package org.json;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/** The part of Android's org.json that the lists and their sync use. */
public class JSONArray {
    final List<Object> values = new ArrayList<>();

    public JSONArray() {}

    public JSONArray(Collection<?> from) {
        values.addAll(from);
    }

    public JSONArray(String text) throws JSONException {
        Object parsed = new JsonText(text).whole();
        if (!(parsed instanceof JSONArray)) throw new JSONException("not an array");
        values.addAll(((JSONArray) parsed).values);
    }

    public int length() {
        return values.size();
    }

    public boolean isNull(int i) {
        return i >= values.size() || values.get(i) == null || values.get(i) == JSONObject.NULL;
    }

    public JSONArray put(Object value) {
        values.add(value);
        return this;
    }

    public JSONObject getJSONObject(int i) throws JSONException {
        if (i < values.size() && values.get(i) instanceof JSONObject) return (JSONObject) values.get(i);
        throw new JSONException("no object at " + i);
    }

    public JSONObject optJSONObject(int i) {
        return i < values.size() && values.get(i) instanceof JSONObject ? (JSONObject) values.get(i) : null;
    }

    public String getString(int i) throws JSONException {
        if (i >= values.size()) throw new JSONException("no value at " + i);
        return String.valueOf(values.get(i));
    }

    public String optString(int i, String other) {
        return i < values.size() ? String.valueOf(values.get(i)) : other;
    }

    @Override
    public String toString() {
        StringBuilder s = new StringBuilder("[");
        for (Object v : values) s.append(s.length() > 1 ? "," : "").append(JsonText.write(v));
        return s.append(']').toString();
    }
}
