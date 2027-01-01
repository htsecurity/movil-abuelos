package org.abueloos.os;

import android.annotation.SuppressLint;
import android.content.Context;
import android.location.Address;
import android.location.Geocoder;
import android.location.Location;
import android.location.LocationManager;
import android.os.Build;
import android.os.SystemClock;
import android.util.Log;

import java.io.IOException;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * PREGUNTAR: where the phone is. The newest last-known fix of any provider (the core service
 * keeps location updates running); without one, the family's "home" place, so the weather still
 * works at home. «¿Dónde estoy?» answers with a family place when inside one, else the street and
 * town from the phone's Geocoder. Never on the main thread.
 */
final class AskLocation {
    private static final long GEOCODER_WAIT_S = 6;
    /** «¿Dónde estoy?» only trusts a fix this recent: an old one could name a place she already left. */
    private static final long WHERE_MAX_AGE_MS = 15 * 60_000L;

    /** A position and whether it is a real fix (false = the family's home place). */
    static final class Spot {
        final double lat;
        final double lon;
        final boolean real;

        Spot(double lat, double lon, boolean real) {
            this.lat = lat;
            this.lon = lon;
            this.real = real;
        }
    }

    private AskLocation() {}

    /** The newest fix, else the home place (else the first place), else null. */
    static Spot best(Context c) {
        Location fix = lastFix(c);
        if (fix != null) return new Spot(fix.getLatitude(), fix.getLongitude(), true);
        AbueloStore.GeofenceZone home = null;
        for (AbueloStore.GeofenceZone z : AbueloStore.geofences(c)) {
            if (z.lat == 0 && z.lon == 0) continue;
            if (home == null || "home".equals(z.kind)) home = z;
            if ("home".equals(z.kind)) break;
        }
        return home == null ? null : new Spot(home.lat, home.lon, false);
    }

    /** A real fix from the last 15 minutes, else null (for «¿Dónde estoy?»; the weather uses best()). */
    static Spot recent(Context c) {
        Location fix = lastFix(c);
        if (fix == null) return null;
        long ageMs = (SystemClock.elapsedRealtimeNanos() - fix.getElapsedRealtimeNanos()) / 1_000_000L;
        return ageMs >= 0 && ageMs <= WHERE_MAX_AGE_MS && fix.getElapsedRealtimeNanos() > 0
                ? new Spot(fix.getLatitude(), fix.getLongitude(), true) : null;
    }

    @SuppressLint("MissingPermission")
    static Location lastFix(Context c) {
        if (!LocationConsent.allowed(c)) return null;
        try {
            LocationManager lm = c.getSystemService(LocationManager.class);
            if (lm == null) return null;
            Location best = null;
            for (String p : lm.getAllProviders()) {
                Location l;
                try {
                    l = lm.getLastKnownLocation(p);
                } catch (SecurityException | IllegalArgumentException e) {
                    continue;
                }
                if (l != null && (best == null || l.getElapsedRealtimeNanos() > best.getElapsedRealtimeNanos())) best = l;
            }
            return best;
        } catch (RuntimeException e) {
            Log.w(AskWeb.TAG, "no location: " + e.getClass().getSimpleName());
            return null;
        }
    }

    /** "Estás en casa.", "Estás en la calle Mayor, 5, en Madrid." or null when it cannot tell. */
    static String describe(Context c, Spot s) {
        if (s == null || !s.real) return null;
        for (AbueloStore.GeofenceZone z : AbueloStore.geofences(c)) {
            float[] d = new float[1];
            Location.distanceBetween(s.lat, s.lon, z.lat, z.lon, d);
            if (d[0] <= Math.max(z.radiusMeters, 60f)) {
                return "home".equals(z.kind) ? AppText.get(R.string.at_home) : AppText.get(R.string.you_are_at) + z.name + ".";
            }
        }
        Address a = address(c, s);
        if (a == null) return null;
        String street = a.getThoroughfare();
        String number = a.getSubThoroughfare();
        String town = a.getLocality() != null ? a.getLocality() : a.getSubAdminArea();
        if (street == null && town == null) return null;
        StringBuilder sb = new StringBuilder(AppText.get(R.string.you_are));
        if (street != null) sb.append(AppText.get(R.string.place_in)).append(street).append(number != null ? ", " + number : "");
        if (town != null) sb.append(street != null ? AppText.get(R.string.place_city) : AppText.get(R.string.place_town)).append(town);
        return sb.append('.').toString();
    }

    @SuppressWarnings("deprecation")
    private static Address address(Context c, Spot s) {
        if (!Geocoder.isPresent()) return null;
        Geocoder g = new Geocoder(c, Language.locale());
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                AtomicReference<Address> out = new AtomicReference<>();
                CountDownLatch done = new CountDownLatch(1);
                g.getFromLocation(s.lat, s.lon, 1, new Geocoder.GeocodeListener() {
                    @Override
                    public void onGeocode(List<Address> list) {
                        if (!list.isEmpty()) out.set(list.get(0));
                        done.countDown();
                    }

                    @Override
                    public void onError(String message) {
                        done.countDown();
                    }
                });
                done.await(GEOCODER_WAIT_S, TimeUnit.SECONDS);
                return out.get();
            }
            List<Address> list = g.getFromLocation(s.lat, s.lon, 1);
            return list == null || list.isEmpty() ? null : list.get(0);
        } catch (IOException | IllegalArgumentException e) {
            Log.w(AskWeb.TAG, "geocoder failed: " + e.getClass().getSimpleName());
            return null;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        }
    }
}
