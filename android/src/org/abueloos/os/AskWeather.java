package org.abueloos.os;

import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * PREGUNTAR: weather from MET Norway (api.met.no locationforecast 2.0 compact). Free, also
 * for commercial use, no key; their terms ask for a User-Agent with a contact, at most 4 decimals
 * in the position, caching, and credit («Datos del tiempo: MET Norway», shown in Panel Técnico).
 * The position is rounded to 2 decimals (about 1 km) and the forecast is kept 30 minutes.
 */
final class AskWeather {
    private static final String URL = "https://api.met.no/weatherapi/locationforecast/2.0/compact?lat=%.2f&lon=%.2f";
    private static final long CACHE_MS = 30 * 60_000L;
    private static final int MAX_BYTES = 512 * 1024;

    private static List<AskForecast.Point> cached;
    private static String cachedKey = "";
    private static long cachedAt;

    private AskWeather() {}

    /** Today or tomorrow at that place, or null without data. Network; never on the main thread. */
    static AskForecast.Day day(double lat, double lon, boolean tomorrow) {
        List<AskForecast.Point> pts = points(lat, lon);
        if (pts == null) return null;
        return AskForecast.day(pts, tomorrow, System.currentTimeMillis());
    }

    private static synchronized List<AskForecast.Point> points(double lat, double lon) {
        String url = String.format(Locale.US, URL, lat, lon);
        long now = System.currentTimeMillis();
        if (cached != null && url.equals(cachedKey) && now - cachedAt < CACHE_MS) return cached;
        String body = AskWeb.get(url, MAX_BYTES);
        if (body == null) return cached != null && url.equals(cachedKey) ? cached : null; // old beats nothing
        try {
            List<AskForecast.Point> pts = parse(body);
            cached = pts;
            cachedKey = url;
            cachedAt = now;
            Log.i(AskWeb.TAG, "weather: " + pts.size() + " hours from MET Norway");
            return pts;
        } catch (JSONException | RuntimeException e) {
            Log.w(AskWeb.TAG, "weather unreadable: " + e.getClass().getSimpleName());
            return null;
        }
    }

    /** Hourly points: temperature, rain of the next hour (or a sixth of the next 6 h) and the sky symbol. */
    static List<AskForecast.Point> parse(String body) throws JSONException {
        JSONArray series = new JSONObject(body).getJSONObject("properties").getJSONArray("timeseries");
        List<AskForecast.Point> out = new ArrayList<>();
        for (int i = 0; i < series.length(); i++) {
            JSONObject t = series.getJSONObject(i);
            JSONObject data = t.getJSONObject("data");
            double temp = data.getJSONObject("instant").getJSONObject("details").optDouble("air_temperature", Double.NaN);
            if (Double.isNaN(temp)) continue;
            JSONObject next = data.optJSONObject("next_1_hours");
            double divisor = 1.0;
            if (next == null) {
                next = data.optJSONObject("next_6_hours");
                divisor = 6.0;
            }
            String symbol = "";
            double rain = 0;
            if (next != null) {
                JSONObject summary = next.optJSONObject("summary");
                JSONObject details = next.optJSONObject("details");
                symbol = summary == null ? "" : summary.optString("symbol_code", "");
                rain = details == null ? 0 : details.optDouble("precipitation_amount", 0) / divisor;
            }
            long ms = parseIsoMs(t.getString("time").replace("Z", "+00:00"));
            out.add(new AskForecast.Point(ms, temp, rain, symbol));
        }
        return out;
    }

    /** ISO-8601 time with offset (e.g. 2026-12-08T12:00:00+00:00) as epoch ms; 0 for "". */
    static long parseIsoMs(String iso) {
        if (iso.isEmpty()) return 0L;
        return OffsetDateTime.parse(iso).toInstant().toEpochMilli();
    }
}
