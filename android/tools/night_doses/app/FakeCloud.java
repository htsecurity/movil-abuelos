package org.abueloos.os;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLConnection;
import java.net.URLStreamHandler;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The family's cloud in memory: it answers as PostgREST does for the people and their medicines. */
final class FakeCloud extends URLStreamHandler {
    static final String URL = "https://cloud.test";
    private static final String MEDICINES = "elder_reminders";

    final Map<String, JSONObject> medicines = new LinkedHashMap<>();
    boolean online = true;

    /** The cloud every https address of the app leads to. */
    static FakeCloud current;

    static {
        java.net.URL.setURLStreamHandlerFactory(protocol -> protocol.equals("https") ? new FakeCloud() : null);
    }

    /** What the family's app writes: it never sends the day of a yes. */
    void family(String person, String id, String hm, String title) {
        JSONObject row = medicines.computeIfAbsent(id, n -> new JSONObject());
        row.map().putAll(Map.of("id", id, "elder_id", person, "time_hm", hm, "title", title, "active", true,
                "is_fasting_alert", false));
        row.map().putIfAbsent("confirmed_date", "");
    }

    String confirmed(String id) {
        return medicines.get(id).optString("confirmed_date");
    }

    private List<JSONObject> select(String query) {
        List<JSONObject> rows = new ArrayList<>(medicines.values());
        for (String part : query.split("&")) {
            String[] kv = part.split("=", 2);
            if (kv[1].startsWith("eq.")) rows.removeIf(o -> !kv[1].substring(3).equals(o.optString(kv[0])));
            else if (kv[1].startsWith("lt.")) rows.removeIf(o -> o.optString(kv[0]).compareTo(kv[1].substring(3)) >= 0);
            else if (!kv[0].equals("order") && !kv[0].equals("on_conflict")) throw new AssertionError("a filter this cloud does not know: " + part);
        }
        return rows;
    }

    private String answer(String method, String path, String query, String body) throws IOException, JSONException {
        if (!online) throw new IOException("no internet");
        if (path.endsWith("/elders")) return "[{\"id\":\"" + query.replaceAll(".*id=eq\\.([^&]*).*", "$1") + "\",\"name\":\"\"}]";
        if (!path.endsWith("/" + MEDICINES)) return "[]";
        if (method.equals("GET")) return new JSONArray(select(query)).toString();
        JSONObject sent = new JSONObject(body);
        if (method.equals("POST")) medicines.computeIfAbsent(sent.optString("id"), n -> new JSONObject()).map().putAll(sent.map());
        else for (JSONObject o : select(query)) o.map().putAll(sent.map());
        return "";
    }

    @Override
    protected URLConnection openConnection(URL url) {
        return new HttpURLConnection(url) {
            private final ByteArrayOutputStream sent = new ByteArrayOutputStream();
            private String answer;

            @Override
            public void setRequestMethod(String m) {
                method = m; // the JDK's own refuses PATCH, which Android accepts
            }

            @Override
            public OutputStream getOutputStream() {
                return sent;
            }

            @Override
            public int getResponseCode() throws IOException {
                try {
                    answer = current.answer(method, url.getPath(), String.valueOf(url.getQuery()), sent.toString(StandardCharsets.UTF_8));
                } catch (JSONException e) {
                    throw new IOException(e);
                }
                return 200;
            }

            @Override
            public InputStream getInputStream() {
                return new ByteArrayInputStream(answer.getBytes(StandardCharsets.UTF_8));
            }

            @Override
            public void connect() {}

            @Override
            public void disconnect() {}

            @Override
            public boolean usingProxy() {
                return false;
            }
        };
    }
}
