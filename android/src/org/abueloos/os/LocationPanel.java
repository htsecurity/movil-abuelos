package org.abueloos.os;

import android.Manifest;
import android.content.Intent;
import android.net.Uri;
import android.provider.Settings;
import android.widget.LinearLayout;
import android.widget.Toast;

/**
 * FAMILIA › Ubicación: the only place where the location consent can be given (LocationConsent).
 * It lives inside the guarded panel, so the gate, the call and the keyguard rules apply to it.
 */
final class LocationPanel {
    static final int PERMISSION_REQUEST = 104;

    private LocationPanel() {}

    static void add(FamilyActivity a, LinearLayout col) {
        col.addView(FamilyPanelViews.sectionHeader(a, a.getString(R.string.location_section)));
        if (!LocationConsent.allowed(a)) {
            col.addView(FamilyPanelViews.paragraph(a, a.getString(R.string.location_off)));
            button(a, col, LocationConsent.cloudReady(a) ? R.string.location_share : R.string.location_use,
                    () -> ask(a));
            return;
        }
        boolean cloud = LocationConsent.cloudReady(a);
        if (LocationConsent.androidAllows(a)) {
            col.addView(FamilyPanelViews.paragraph(a,
                    a.getString(cloud ? R.string.location_on : R.string.location_on_no_cloud)));
        } else {
            col.addView(FamilyPanelViews.card(a, a.getString(R.string.location_blocked),
                    R.color.attention_bg, R.color.attention_ink), FamilyPanelViews.params(a, FamilyPanelViews.GAP_DP));
            button(a, col, R.string.location_fix, () -> fix(a));
        }
        button(a, col, cloud ? R.string.location_stop : R.string.location_stop_use, () -> stop(a));
    }

    /** This preference and the permission above it are independent. Never accept on a tap here. */
    static void addChurches(FamilyActivity a, LinearLayout col) {
        if (!ChurchQuiet.eligible(a)) return;
        String scope = LocationConsent.currentScope(a);
        boolean on = ChurchQuiet.configured(a);
        col.addView(FamilyPanelViews.sectionHeader(a, a.getString(R.string.church_title)));
        col.addView(FamilyPanelViews.paragraph(a, a.getString(R.string.church_detail)));
        if (!RemoteChurch.ready(a)) {
            col.addView(FamilyPanelViews.paragraph(a,
                    a.getString(on ? R.string.church_paused : R.string.church_needs)));
            if (LocationConsent.allowed(a) && !LocationConsent.precise(a)) {
                button(a, col, R.string.church_settings, () -> a.openSettings(
                        new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                Uri.fromParts("package", a.getPackageName(), null))));
            }
        }
        button(a, col, on ? R.string.church_disable : R.string.church_enable, () -> {
            boolean saved = ChurchQuiet.enable(a, !on, scope);
            toast(a, !saved ? R.string.location_save_failed : on ? R.string.church_off
                    : RemoteChurch.ready(a) ? R.string.church_on : R.string.church_paused);
            a.refreshPanel();
        });
        button(a, col, R.string.church_sources, () -> a.showTracked(new GuardedDialog(a)
                .setTitle(R.string.church_sources).setMessage(R.string.church_map)
                .setPositiveButton(android.R.string.ok, null).create()));
    }

    private static void ask(FamilyActivity a) {
        boolean cloud = LocationConsent.cloudReady(a);
        String asked = LocationConsent.currentScope(a);
        a.showTracked(new GuardedDialog(a)
                .setTitle(cloud ? R.string.location_ask_title : R.string.location_ask_title_no_cloud)
                .setMessage(cloud ? R.string.location_ask_body : R.string.location_ask_body_no_cloud)
                .setPositiveButton(R.string.location_ask_yes, (d, w) -> {
                    if (a.panelOpen()) accept(a, asked);
                })
                .setNegativeButton(R.string.family_cancel, null)
                .create());
    }

    private static void accept(FamilyActivity a, String asked) {
        if (!LocationConsent.accept(a, asked)) {
            toast(a, R.string.location_save_failed);
            a.refreshPanel();
            return;
        }
        openAndroidSide(a);
    }

    private static void fix(FamilyActivity a) {
        boolean asksNoMore = !AbueloDeviceAdminReceiver.isDeviceOwner(a) && !LocationConsent.hasPermission(a)
                && !a.shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_FINE_LOCATION);
        if (asksNoMore) {
            // Android already asked and no longer shows its question: only its settings page can change it.
            a.openSettings(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", a.getPackageName(), null)));
            return;
        }
        LocationConsent.giveAgain(a);
        openAndroidSide(a);
    }

    /** After a yes: full protection gives Android's permission itself; otherwise Android asks. */
    private static void openAndroidSide(FamilyActivity a) {
        if (AbueloDeviceAdminReceiver.isDeviceOwner(a)) {
            applyAsOwner(a);
        } else if (!LocationConsent.hasPermission(a)) {
            a.askPermission(PERMISSION_REQUEST, Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION);
        } else if (!LocationConsent.androidAllows(a)) {
            a.openSettings(new Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS));
        } else {
            AbueloCoreService.requestSyncNow(a);
            a.refreshPanel();
        }
    }

    private static void applyAsOwner(FamilyActivity a) {
        new Thread(() -> {
            LocationConsent.applyPolicy(a.getApplicationContext());
            AbueloCoreService.requestSyncNow(a.getApplicationContext());
            a.runOnUiThread(() -> {
                if (!a.panelOpen()) return;
                a.refreshPanel();
                // Before Android 11 the owner cannot switch the phone's location on.
                if (LocationConsent.allowed(a) && LocationConsent.hasPermission(a)
                        && !LocationConsent.androidAllows(a)) {
                    a.openSettings(new Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS));
                }
            });
        }, "abuelo-location").start();
    }

    private static void stop(FamilyActivity a) {
        boolean saved = LocationConsent.stop(a);
        AbueloCoreService.requestSyncNow(a);
        toast(a, saved ? R.string.location_stopped : R.string.location_save_failed);
        a.refreshPanel();
    }

    private static void button(FamilyActivity a, LinearLayout col, int label, Runnable action) {
        col.addView(FamilyPanelViews.button(a, a.getString(label), () -> {
            if (a.panelOpen()) action.run();
        }), FamilyPanelViews.params(a, FamilyPanelViews.GAP_DP));
    }

    private static void toast(FamilyActivity a, int text) {
        Toast.makeText(a, text, Toast.LENGTH_LONG).show();
    }
}
