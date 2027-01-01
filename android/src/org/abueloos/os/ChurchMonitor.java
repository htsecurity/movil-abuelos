package org.abueloos.os;

import android.annotation.SuppressLint;
import android.content.Context;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.PowerManager;
import android.os.SystemClock;
import java.io.IOException;

/**
 * Lives on the existing foreground service's looper. No new service, receiver, wake lock
 * or remote request for a fix. The short GPS samples never enter the family sync queue.
 */
final class ChurchMonitor {
    private static final long WINDOW = 18000, MINUTE = 60000;
    private final Context c;
    private final Handler handler;
    private final LocationManager lm;
    private final Runnable sound;
    private final Runnable tick = this::pulse;
    private final Runnable timeout = this::stopGps;
    private ChurchMap osm, ign;
    private ChurchVisit visit = new ChurchVisit();
    private Listener balanced, gps;
    private String scope = "";
    private String reported;
    private long started, last, cadence, nextGps, retry;
    private boolean loading, closed;
    private int failures;
    private float speed;

    ChurchMonitor(Context context, Handler h, Runnable checkSound) {
        c = context;
        handler = h;
        sound = checkSound;
        lm = c.getSystemService(LocationManager.class);
    }

    private final class Listener implements LocationListener {
        private boolean current() { return !closed && (this == balanced || this == gps); }
        @Override public void onLocationChanged(Location value) { if (current()) receive(value, this == gps); }
        @Override public void onProviderDisabled(String provider) { if (current()) pulse(); }
        @Override public void onProviderEnabled(String provider) { if (current()) pulse(); }
        @Override public void onStatusChanged(String provider, int status, Bundle extras) {}
    }

    private void load(long now) {
        if (loading || now < retry) return;
        loading = true;
        new Thread(() -> {
            try {
                ChurchMap a = new ChurchMap(c.getAssets().open("iglesias/osm.bin"));
                ChurchMap b = new ChurchMap(c.getAssets().open("iglesias/ign.bin"));
                handler.post(() -> {
                    if (closed) return;
                    osm = a;
                    ign = b;
                    loading = false;
                    pulse();
                });
            } catch (IOException | RuntimeException unavailable) {
                handler.post(() -> {
                    loading = false;
                    retry = SystemClock.elapsedRealtime() + 5 * MINUTE;
                });
            }
        }, "abuelo-map").start();
    }

    private boolean allowed() {
        return !closed && lm != null && LocationConsent.allowed(c)
                && ChurchQuiet.configured(c) && RemoteChurch.ready(c);
    }

    private void receive(Location value, boolean satellite) {
        if (!allowed() || !scope.equals(LocationConsent.currentScope(c))) {
            pulse();
            return;
        }
        long now = SystemClock.elapsedRealtime();
        long at = ChurchVisit.sampleTime(now, System.currentTimeMillis(),
                value.getElapsedRealtimeNanos() / 1000000L, value.getTime());
        float accuracy = value.getAccuracy();
        if (at < started || at <= last || !ChurchVisit.usable(now, at, accuracy)) return;
        double lat = value.getLatitude(), lon = value.getLongitude();
        if (!(Math.abs(lat) <= 90 && Math.abs(lon) <= 180)) return;
        last = at;
        speed = value.hasSpeed() ? value.getSpeed() : 0;
        visit.update(now, at, accuracy, Math.min(osm.nearest(lat, lon), ign.nearest(lat, lon)));
        // An independent network fix can help indoors. It must not cancel the fresh
        // satellite reading we need to detect a departure without mobile data.
        if (satellite) {
            failures = 0;
            stopGps();
            nextGps = at + visit.interval(now, speed);
        }
        pulse();
    }

    @SuppressLint("MissingPermission")
    private boolean listen(String provider, long interval, Listener listener) {
        if (!LocationConsent.allowed(c) || !allowed() || !scope.equals(LocationConsent.currentScope(c))) return false;
        try {
            if (!lm.isProviderEnabled(provider)) return false;
            lm.requestLocationUpdates(provider, interval, 0f, listener, handler.getLooper());
            return true;
        } catch (RuntimeException unavailable) {
            return false;
        }
    }

    private void remove(Listener listener) {
        if (listener == null) return;
        try { lm.removeUpdates(listener); } catch (RuntimeException ignored) {}
    }

    private void stopGps() {
        handler.removeCallbacks(timeout);
        remove(gps);
        gps = null;
    }

    private void stop() {
        stopGps();
        remove(balanced);
        balanced = null;
        cadence = last = nextGps = 0;
        failures = 0;
        speed = 0;
        scope = "";
        visit = new ChurchVisit();
    }

    void close() {
        closed = true;
        handler.removeCallbacks(tick);
        stop();
    }

    /** Provider changes and signed settings are applied immediately, even with the screen off. */
    void pulse() {
        if (closed) return;
        handler.removeCallbacks(tick);
        boolean configured = ChurchQuiet.configured(c);
        boolean ready = configured && allowed();
        String status = ChurchSwitch.state(configured, ready);
        if (reported != null && !reported.equals(status)) RemoteInventory.requestUploadIfChanged(c);
        reported = status;
        if (!ready) {
            if (!scope.isEmpty()) stop();
            if (ChurchQuiet.remember(c, "", 0)) sound.run();
            return;
        }
        long now = SystemClock.elapsedRealtime();
        String who = LocationConsent.currentScope(c);
        if (!scope.equals(who)) {
            stop();
            scope = who;
            started = now;
            visit.resume(ChurchQuiet.resume(c));
            if (visit.lastInside() == 0) ChurchQuiet.remember(c, "", 0);
        }
        if (osm == null) {
            load(now);
            return;
        }
        visit.update(now, 0, 0, Double.NaN);
        if (ChurchQuiet.remember(c, scope, visit.lastInside())) sound.run();
        long interval = visit.interval(now, speed);
        if (balanced == null || cadence != interval) {
            remove(balanced);
            balanced = new Listener();
            cadence = interval;
            // Some fused providers re-stamp an old GPS position every time they are
            // queried. A fresh timestamp alone cannot make that a second observation.
            if (!listen(LocationManager.NETWORK_PROVIDER, interval, balanced)) balanced = null;
        }
        // Try GPS even without a network. Stop on a good fix, otherwise back off indoors.
        if (gps == null && now >= nextGps) {
            gps = new Listener();
            if (listen(LocationManager.GPS_PROVIDER, 5000, gps)) handler.postDelayed(timeout, WINDOW);
            else stopGps();
            PowerManager power = c.getSystemService(PowerManager.class);
            long minutes = power != null && power.isPowerSaveMode() ? 15 : Math.min(15, 1 << failures);
            failures = Math.min(4, failures + 1);
            nextGps = now + WINDOW + minutes * MINUTE;
        }
        handler.postDelayed(tick, Math.max(1000, Math.min(interval, nextGps - now)));
    }
}
