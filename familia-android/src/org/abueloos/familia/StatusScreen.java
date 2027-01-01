package org.abueloos.familia;

import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.LruCache;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Tab "Estado" (iPhone StatusTab.swift): test-mode notice, the grandparent's battery / wake-up /
 * ringer, where the phone is (OpenStreetMap tiles, no map SDK), a call button and the quiet places.
 */
final class StatusScreen {
    private StatusScreen() {}

    /** Builds the whole tab for the selected grandparent. Called again on every store change. */
    static View build(MainActivity a) {
        FamilyStore store = a.store();
        Models.Elder e = store.currentElder();
        LinearLayout page = Ui.page(a);
        if (e == null || store.elders().isEmpty()) {
            LinearLayout card = Ui.card(a);
            card.addView(Ui.emptyState(a, R.drawable.ic_person, "Sin abuelos",
                    "Cuando la nube tenga a alguien dado de alta saldrá aquí.", null, null));
            page.addView(card);
            return Ui.scroll(a, page);
        }
        List<Models.Geofence> zones = store.geofencesFor(e.id);

        if (!store.hasLiveData()) page.addView(demoNotice(a, store));
        for (Models.ElderAlert al : store.alertsFor(e.id)) page.addView(alertCard(a, store, al));
        page.addView(heroCard(a, store, e));
        if (store.isLive(e)) page.addView(ChurchCard.build(a, e));
        page.addView(locationCard(a, store, e, zones));
        page.addView(callCard(a, store, e));
        page.addView(ExpiredNoticesCard.build(a, store, e));
        page.addView(AlbumCard.build(a, store, e));
        page.addView(quietPlacesCard(a, store, e, zones));
        return Ui.scroll(a, page);
    }

    /** Red card for something worrying she told the voice assistant; "Visto" hides it for the whole family. */
    private static View alertCard(MainActivity a, FamilyStore store, Models.ElderAlert al) {
        LinearLayout card = Ui.tintedCard(a, Ui.DANGER);
        TextView title = Ui.text(a, "⚠️ " + al.title(), 17, Ui.DANGER, true);
        card.addView(title);
        String when = al.createdAt > 0
                ? android.text.format.DateUtils.getRelativeTimeSpanString(al.createdAt).toString() : "";
        String body = al.message.isEmpty() ? when : al.message + (when.isEmpty() ? "" : " · " + when);
        if (!body.isEmpty()) {
            TextView t = Ui.body(a, body);
            t.setPadding(0, Ui.dp(a, 6), 0, Ui.dp(a, 10));
            card.addView(t);
        }
        card.addView(Ui.primaryButton(a, "Visto", Ui.DANGER, v -> store.markAlertSeen(al.id)), Ui.wrap());
        LinearLayout.LayoutParams lp = Ui.matchWrap();
        lp.bottomMargin = Ui.dp(a, 12);
        card.setLayoutParams(lp);
        return card;
    }

    // ==========================================================================================
    // Modo prueba

    private static View demoNotice(MainActivity a, FamilyStore store) {
        LinearLayout card = Ui.tintedCard(a, Ui.ORANGE);
        LinearLayout row = Ui.row(a);
        row.setGravity(Gravity.TOP);
        boolean failed = store.cloudState() == FamilyStore.CLOUD_FAILED;
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(Ui.dp(a, 26), Ui.dp(a, 26));
        ilp.rightMargin = Ui.dp(a, 12);
        row.addView(Ui.icon(a, failed ? R.drawable.ic_cloud_off : R.drawable.ic_info, Ui.ORANGE, 26), ilp);

        LinearLayout col = Ui.vertical(a);
        col.addView(Ui.title(a, "Modo prueba"));
        String msg;
        if (failed) {
            String why = store.cloudError() == null ? "" : store.cloudError().trim();
            msg = "La nube no responde bien: " + why + (why.isEmpty() ? "" : " ") + "Lo que cambies se guarda en esta app.";
        } else {
            msg = "Batería, ubicación y medicinas son de ejemplo. Lo que cambies se guarda en esta app y "
                    + "llegará a los móviles cuando conectes la nube.";
        }
        TextView m = Ui.caption(a, msg);
        m.setPadding(0, Ui.dp(a, 4), 0, 0);
        col.addView(m);
        TextView b = Ui.secondaryButton(a, "Conectar la nube", Ui.ORANGE, v -> a.openCloudSettings());
        b.setMinHeight(Ui.dp(a,48));
        LinearLayout.LayoutParams blp = Ui.wrap();
        blp.topMargin = Ui.dp(a, 10);
        col.addView(b, blp);
        row.addView(col, Ui.weight1());
        card.addView(row, Ui.matchWrap());
        return card;
    }

    // ==========================================================================================
    // Hero: name, battery, wake-up, ringer, freshness

    private static View heroCard(MainActivity a, FamilyStore store, Models.Elder e) {
        boolean live = store.isLive(e);
        boolean cloudOK = store.hasLiveData();
        LinearLayout card = Ui.card(a);

        LinearLayout top = Ui.row(a);
        top.addView(Ui.avatar(a, e.name, e.tint(), null, 58));
        LinearLayout names = Ui.vertical(a);
        names.setPadding(Ui.dp(a, 14), 0, 0, 0);
        TextView name = Ui.largeTitle(a, e.name);
        names.addView(name);
        String device = e.deviceName == null ? "" : e.deviceName.trim();
        String subtitle = device.isEmpty() ? e.age + " años" : e.age + " años · " + device;
        names.addView(Ui.text(a, subtitle, 15, Ui.TEXT_SECONDARY, false));
        top.addView(names, Ui.weight1());
        card.addView(top, Ui.matchWrap());

        if (cloudOK && !live) {
            LinearLayout wait = iconLine(a, R.drawable.ic_clock,
                    "Su móvil todavía no ha enviado datos. Cuando lo haga verás aquí su batería, si se ha "
                            + "levantado y dónde está.", 15);
            LinearLayout.LayoutParams lp = Ui.matchWrap();
            lp.topMargin = Ui.dp(a, 14);
            card.addView(wait, lp);
        } else {
            android.content.res.Configuration config=a.getResources().getConfiguration();
            boolean narrow=config.screenWidthDp<400*config.fontScale;
            LinearLayout tiles = narrow?Ui.vertical(a):Ui.row(a);
            tiles.setGravity(Gravity.TOP);
            int pct = Math.max(0, Math.min(100, e.batteryPercent));
            tiles.addView(Ui.statTile(a, R.drawable.ic_battery, pct + " %",
                    e.isCharging ? "Cargando" : "Batería", Ui.batteryTint(pct, e.isCharging)), narrow?Ui.matchWrap():Ui.weight1());
            tiles.addView(narrow?Ui.vspace(a,6):Ui.hspace(a,10));
            boolean awake = e.morningCheckinDone();
            tiles.addView(Ui.statTile(a, awake ? R.drawable.ic_sun : R.drawable.ic_moon,
                    awake ? "Despierto" : "Aún no", "Hoy", awake ? Ui.CALL_GREEN : Ui.ORANGE), narrow?Ui.matchWrap():Ui.weight1());
            tiles.addView(narrow?Ui.vspace(a,6):Ui.hspace(a,10));
            tiles.addView(Ui.statTile(a, e.inQuietMode ? R.drawable.ic_bell_off : R.drawable.ic_bell,
                    e.inQuietMode ? "Vibración" : "Normal", "Zonas y 1 h",
                    e.inQuietMode ? Ui.QUIET : Ui.PHOTOS_BLUE), narrow?Ui.matchWrap():Ui.weight1());
            LinearLayout.LayoutParams lp = Ui.matchWrap();
            lp.topMargin = Ui.dp(a, 14);
            card.addView(tiles, lp);
            tiles.setContentDescription("Batería " + pct + " por ciento" + (e.isCharging ? ", cargando" : "")
                    + ". " + (awake ? "Hoy ya se ha levantado" : "Hoy aún no ha dicho que se ha levantado")
                    + ". " + (e.inQuietMode ? "Vibración por zona marcada o silencio de una hora"
                            : "Sin silencio por zona marcada ni temporizador"));
        }

        // Freshness line (+ "Actualizar" when there is a cloud to ask).
        String fresh;
        if (!live) fresh = "Datos de ejemplo";
        else if (e.telemetryUpdatedAt <= 0) fresh = "Recibido de su móvil";
        else fresh = "Actualizado " + FamilyStore.relative(e.telemetryUpdatedAt);
        LinearLayout foot = Ui.row(a);
        foot.addView(iconLine(a, live ? R.drawable.ic_clock : R.drawable.ic_info, fresh, 13), Ui.weight1());
        if (store.isCloudConfigured()) {
            boolean busy = store.isRefreshing();
            LinearLayout refresh = Ui.linkButton(a, R.drawable.ic_refresh, busy ? "Actualizando…" : "Actualizar",
                    Ui.PHOTOS_BLUE, v -> a.refreshNow());
            refresh.setPadding(Ui.dp(a, 8), Ui.dp(a, 6), Ui.dp(a, 4), Ui.dp(a, 6));
            if (busy) Ui.setEnabled(refresh, false);
            foot.addView(refresh, Ui.wrap());
        }
        LinearLayout.LayoutParams flp = Ui.matchWrap();
        flp.topMargin = Ui.dp(a, 12);
        card.addView(foot, flp);
        return card;
    }

    /** Small grey icon + text line (iOS Label in .secondary). */
    private static LinearLayout iconLine(Context c, int iconRes, String text, float sp) {
        LinearLayout r = Ui.row(c);
        r.setGravity(Gravity.TOP);
        int size = sp >= 15 ? 18 : 15;
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(Ui.dp(c, size), Ui.dp(c, size));
        ilp.rightMargin = Ui.dp(c, 8);
        ilp.topMargin = Ui.dp(c, 2);
        r.addView(Ui.icon(c, iconRes, Ui.TEXT_SECONDARY, size), ilp);
        TextView t = Ui.text(c, text, sp, Ui.TEXT_SECONDARY, false);
        t.setLineSpacing(0, 1.1f);
        r.addView(t, Ui.weight1());
        return r;
    }

    // ==========================================================================================
    // Location

    private static View locationCard(MainActivity a, FamilyStore store, Models.Elder e, List<Models.Geofence> zones) {
        boolean demo = !store.isCloudConfigured() && e.telemetryIsSample;
        boolean show = (e.hasLiveLocation || demo) && validPoint(e.latitude, e.longitude);
        if (!show) {
            LinearLayout card = Ui.card(a);
            card.addView(Ui.cardHeader(a, "Ubicación", e.telemetryIsSample
                    ? "Su móvil todavía no ha enviado dónde está. Solo lo hace si se acepta en su móvil, en FAMILIA › Ubicación."
                    : "No hay una posición reciente. Su móvil solo la envía si se ha aceptado en él, en "
                    + "FAMILIA › Ubicación. Después sale aquí en unos minutos, con wifi o GPS.",
                    R.drawable.ic_location, Ui.TEXT_TERTIARY));
            return card;
        }

        LinearLayout card = Ui.card(a, 0);
        String place = e.locationName == null || e.locationName.trim().isEmpty()
                ? "Posición de su móvil" : e.locationName.trim();

        // Map
        TileMapView map = new TileMapView(a);
        map.setCenter(e.latitude, e.longitude);
        map.setMarker(Ui.initials(e.name), e.tint());
        List<double[]> circles = new ArrayList<>();
        for (Models.Geofence z : zones) {
            if (validPoint(z.latitude, z.longitude)) circles.add(new double[]{z.latitude, z.longitude, z.radiusMeters});
        }
        map.setCircles(circles);
        map.setContentDescription("Mapa con la posición de " + e.name + ": " + place + ". Toca para abrirlo en Mapas.");
        FrameLayout mapFrame = mapWithAttribution(a, map, 210);
        Ui.makePressable(mapFrame, v -> openMaps(a, e.latitude, e.longitude, e.name));
        card.addView(mapFrame, Ui.matchWrap());

        // Place line
        LinearLayout row = Ui.row(a);
        row.setPadding(Ui.dp(a, 14), Ui.dp(a, 12), Ui.dp(a, 14), Ui.dp(a, 14));
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(Ui.dp(a, 22), Ui.dp(a, 22));
        ilp.rightMargin = Ui.dp(a, 12);
        row.addView(Ui.icon(a, R.drawable.ic_location, e.tint(), 22), ilp);
        LinearLayout col = Ui.vertical(a);
        col.addView(Ui.text(a, place, 15, Ui.TEXT, true));
        String caption;
        if (!e.hasLiveLocation) caption = "Ubicación de ejemplo";
        else caption = store.hasLiveData() ? "Posición que envió su móvil" : "Última posición que envió su móvil";
        col.addView(Ui.caption(a, caption));
        Models.Geofence inside = zoneContaining(zones, e.latitude, e.longitude);
        if (inside != null) {
            LinearLayout pill = Ui.pill(a, R.drawable.ic_bell_off, "Dentro de «" + inside.name + "»", Ui.QUIET);
            LinearLayout.LayoutParams plp = Ui.wrap();
            plp.topMargin = Ui.dp(a, 6);
            col.addView(pill, plp);
        }
        row.addView(col, Ui.weight1());
        TextView open = Ui.secondaryButton(a, "Abrir en Mapas", Ui.PHOTOS_BLUE,
                v -> openMaps(a, e.latitude, e.longitude, e.name));
        open.setTextSize(14);
        LinearLayout.LayoutParams olp = Ui.wrap();
        olp.leftMargin = Ui.dp(a, 8);
        row.addView(open, olp);
        card.addView(row, Ui.matchWrap());
        return card;
    }

    /** Map view of fixed height with the "© OpenStreetMap" attribution in the corner. */
    private static FrameLayout mapWithAttribution(MainActivity a, TileMapView map, int heightDp) {
        FrameLayout f = new FrameLayout(a);
        f.addView(map, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(a, heightDp)));
        TextView attr = Ui.text(a, "© OpenStreetMap", 11, 0xFF333333, false);
        attr.setPadding(Ui.dp(a, 6), Ui.dp(a, 2), Ui.dp(a, 6), Ui.dp(a, 2));
        attr.setBackground(Ui.rounded(0xCCFFFFFF, Ui.dp(a, 6)));
        attr.setContentDescription("Datos del mapa de OpenStreetMap. Toca para ver la licencia.");
        attr.setClickable(true);
        attr.setOnClickListener(v -> a.startExternal(new Intent(Intent.ACTION_VIEW,
                Uri.parse("https://www.openstreetmap.org/copyright")), null));
        FrameLayout.LayoutParams alp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.END);
        alp.setMargins(0, 0, Ui.dp(a, 6), Ui.dp(a, 6));
        f.addView(attr, alp);
        f.setLayoutParams(Ui.matchWrap());
        return f;
    }

    /** Opens a maps app at the point (geo: intent); falls back to Google Maps in the browser. */
    private static void openMaps(MainActivity a, double lat, double lon, String label) {
        String ll = String.format(Locale.US, "%.6f,%.6f", lat, lon);
        String name = label == null || label.trim().isEmpty() ? "" : "(" + Uri.encode(label.trim()) + ")";
        Intent geo = new Intent(Intent.ACTION_VIEW, Uri.parse("geo:" + ll + "?q=" + ll + name));
        try {
            a.startActivity(geo);
        } catch (ActivityNotFoundException | SecurityException ex) {
            a.startExternal(new Intent(Intent.ACTION_VIEW,
                    Uri.parse("https://www.google.com/maps/search/?api=1&query=" + ll)),
                    "No hay ninguna app de mapas ni navegador en este móvil.");
        }
    }

    private static boolean validPoint(double lat, double lon) {
        if (Double.isNaN(lat) || Double.isNaN(lon) || Double.isInfinite(lat) || Double.isInfinite(lon)) return false;
        if (lat == 0 && lon == 0) return false;
        return lat >= -85 && lat <= 85 && lon >= -180 && lon <= 180;
    }

    private static Models.Geofence zoneContaining(List<Models.Geofence> zones, double lat, double lon) {
        Models.Geofence best = null;
        double bestD = Double.MAX_VALUE;
        for (Models.Geofence z : zones) {
            double d = distanceMeters(lat, lon, z.latitude, z.longitude);
            if (d <= z.radiusMeters && d < bestD) {
                best = z;
                bestD = d;
            }
        }
        return best;
    }

    private static double distanceMeters(double lat1, double lon1, double lat2, double lon2) {
        double r = 6371000.0;
        double p1 = Math.toRadians(lat1), p2 = Math.toRadians(lat2);
        double dp = Math.toRadians(lat2 - lat1), dl = Math.toRadians(lon2 - lon1);
        double h = Math.sin(dp / 2) * Math.sin(dp / 2) + Math.cos(p1) * Math.cos(p2) * Math.sin(dl / 2) * Math.sin(dl / 2);
        return 2 * r * Math.asin(Math.min(1, Math.sqrt(h)));
    }

    // ==========================================================================================
    // Call

    private static View callCard(MainActivity a, FamilyStore store, Models.Elder e) {
        LinearLayout card = Ui.card(a);
        String phone = e.phone == null ? "" : e.phone.trim();
        StringBuilder digits = new StringBuilder();
        for (int i = 0; i < phone.length(); i++) {
            char ch = phone.charAt(i);
            if (Character.isDigit(ch) || ch == '+') digits.append(ch);
        }
        TextView call = Ui.primaryButton(a, "Llamar a " + e.name, Ui.CALL_GREEN, v -> {
            if (digits.length() == 0) return;
            a.startExternal(new Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", digits.toString(), null)),
                    "No hay ninguna app de teléfono en este móvil.");
        });
        Drawable ic = a.getDrawable(R.drawable.ic_call);
        if (ic != null) {
            ic = ic.mutate();
            int s = Ui.dp(a, 20);
            ic.setBounds(0, 0, s, s);
            ic.setTint(Color.WHITE);
            call.setCompoundDrawablesRelative(ic, null, null, null);
            call.setCompoundDrawablePadding(Ui.dp(a, 8));
        }
        card.addView(call, Ui.matchWrap());
        if (digits.length() == 0) {
            Ui.setEnabled(call, false);
            TextView hint = Ui.caption(a, "Añade su número en «Su móvil» para llamarle desde aquí.");
            hint.setPadding(0, Ui.dp(a, 8), 0, 0);
            card.addView(hint);
        }

        // "Espera al médico" open: say so here too, with a quick way to close it.
        if (e.blockUnknownCallers && e.doctorWindowOpen()) {
            LinearLayout r = Ui.row(a);
            r.setPadding(Ui.dp(a, 12), Ui.dp(a, 10), Ui.dp(a, 8), Ui.dp(a, 10));
            r.setBackground(Ui.rounded(Ui.withAlpha(Ui.PHOTOS_BLUE, 0.10f), Ui.dp(a, 14)));
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(Ui.dp(a, 20), Ui.dp(a, 20));
            ilp.rightMargin = Ui.dp(a, 10);
            r.addView(Ui.icon(a, R.drawable.ic_clinic, Ui.PHOTOS_BLUE, 20), ilp);
            LinearLayout col = Ui.vertical(a);
            col.addView(Ui.text(a, "Espera al médico", 15, Ui.TEXT, true));
            col.addView(Ui.caption(a, "Entran desconocidos hasta las " + Models.hourMinute(e.doctorWindowUntil)));
            r.addView(col, Ui.weight1());
            r.addView(Ui.secondaryButton(a, "Cerrar", Ui.PHOTOS_BLUE, v -> store.closeDoctorWindow(e.id)), Ui.wrap());
            LinearLayout.LayoutParams lp = Ui.matchWrap();
            lp.topMargin = Ui.dp(a, 12);
            card.addView(r, lp);
        }
        return card;
    }

    // ==========================================================================================
    // Quiet places

    private static View quietPlacesCard(MainActivity a, FamilyStore store, Models.Elder e, List<Models.Geofence> zones) {
        LinearLayout card = Ui.card(a);
        card.addView(Ui.cardHeader(a, "Lugares en silencio",
                "Al llegar, su móvil pasa a vibración. Al salir vuelve a sonar como siempre.",
                R.drawable.ic_bell_off, Ui.QUIET));
        if (zones.isEmpty()) {
            TextView t = Ui.text(a, "Ningún lugar todavía. Por ejemplo, su iglesia o su centro de salud.",
                    15, Ui.TEXT_SECONDARY, false);
            t.setPadding(0, Ui.dp(a, 12), 0, Ui.dp(a, 4));
            card.addView(t);
        } else {
            LinearLayout.LayoutParams sp = Ui.matchWrap();
            sp.topMargin = Ui.dp(a, 6);
            LinearLayout list = Ui.vertical(a);
            for (int i = 0; i < zones.size(); i++) {
                Models.Geofence z = zones.get(i);
                if (i > 0) list.addView(Ui.divider(a, 46));
                View badge = Ui.iconBadge(a, z.iconRes(), Ui.QUIET, 34);
                FrameLayout del = new FrameLayout(a);
                del.addView(Ui.icon(a, R.drawable.ic_delete, Ui.TEXT_TERTIARY, 22),
                        new FrameLayout.LayoutParams(Ui.dp(a, 22), Ui.dp(a, 22), Gravity.CENTER));
                del.setLayoutParams(new LinearLayout.LayoutParams(Ui.dp(a, 44), Ui.dp(a, 44)));
                del.setBackground(Ui.pressable(Color.TRANSPARENT, Ui.dp(a, 22)));
                del.setClickable(true);
                del.setFocusable(true);
                del.setContentDescription("Quitar " + z.name);
                final String zoneId = z.id;
                final String zoneName = z.name;
                del.setOnClickListener(v -> Ui.confirm(a, "¿Quitar «" + zoneName + "»?", null,
                        "Quitar este lugar", () -> store.deleteGeofence(zoneId)));
                LinearLayout r = Ui.listRow(a, badge, z.name,
                        z.kindLabel() + " · radio de " + Math.round(z.radiusMeters) + " m", del, null);
                r.setPadding(0, Ui.dp(a, 8), 0, Ui.dp(a, 8));
                list.addView(r);
            }
            card.addView(list, sp);
        }
        LinearLayout add = Ui.linkButton(a, R.drawable.ic_add, "Añadir un lugar", Ui.QUIET,
                v -> showAddPlace(a, e.id));
        LinearLayout.LayoutParams alp = Ui.wrap();
        alp.topMargin = Ui.dp(a, 4);
        card.addView(add, alp);
        return card;
    }

    // ==========================================================================================
    // "Nuevo lugar" sheet (no map SDK: coordinates or a Google Maps link, with a tile preview)

    private static final class PlaceDraft {
        String kind = "church";
        double lat;
        double lon;
        boolean hasPoint;
        int radius = 90;
    }

    private static void showAddPlace(MainActivity a, String elderId) {
        Models.Elder e = a.store().elder(elderId);
        if (e == null) return;
        final String elderName = e.name;
        final boolean canUseHere = e.hasLiveLocation && validPoint(e.latitude, e.longitude);
        final double hereLat = e.latitude, hereLon = e.longitude;
        final PlaceDraft d = new PlaceDraft();

        Ui.Sheet sheet = new Ui.Sheet(a, "Nuevo lugar", "Guardar");
        LinearLayout body = sheet.body();

        // Name + kind
        LinearLayout nameCard = Ui.card(a, 0);
        android.widget.EditText nameField = Ui.textField(a, "Nombre (p. ej. Parroquia San Pedro)", "",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        nameCard.addView(nameField);
        nameCard.addView(Ui.divider(a, 16));
        LinearLayout kinds = Ui.row(a);
        kinds.setPadding(Ui.dp(a, 16), Ui.dp(a, 10), Ui.dp(a, 16), Ui.dp(a, 12));
        nameCard.addView(kinds, Ui.matchWrap());
        body.addView(nameCard);

        // Where
        body.addView(Ui.sectionHeader(a, "Dónde está"));
        LinearLayout whereCard = Ui.card(a, 0);
        android.widget.EditText coords = Ui.textField(a, "Coordenadas o enlace de Google Maps", "",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        if (canUseHere) {
            // Writing the text runs the watcher below, which sets the point.
            LinearLayout here = Ui.linkButton(a, R.drawable.ic_location, "Usar dónde está " + elderName + " ahora",
                    Ui.QUIET, v -> coords.setText(String.format(Locale.US, "%.6f, %.6f", hereLat, hereLon)));
            here.setPadding(Ui.dp(a, 16), Ui.dp(a, 12), Ui.dp(a, 16), Ui.dp(a, 12));
            whereCard.addView(here, Ui.matchWrap());
            whereCard.addView(Ui.divider(a, 16));
        }
        whereCard.addView(coords);
        whereCard.addView(Ui.divider(a, 16));
        TextView pointLabel = Ui.caption(a, "");
        pointLabel.setPadding(Ui.dp(a, 16), Ui.dp(a, 10), Ui.dp(a, 16), Ui.dp(a, 10));
        whereCard.addView(pointLabel, Ui.matchWrap());
        TileMapView preview = new TileMapView(a);
        preview.setMarker(null, Ui.QUIET);
        FrameLayout previewFrame = mapWithAttribution(a, preview, 180);
        whereCard.addView(previewFrame);
        whereCard.addView(Ui.divider(a, 16));
        LinearLayout search = Ui.linkButton(a, R.drawable.ic_location, "Buscar el sitio en Mapas", Ui.PHOTOS_BLUE,
                v -> openMaps(a, validPoint(hereLat, hereLon) ? hereLat : 40.4168,
                        validPoint(hereLat, hereLon) ? hereLon : -3.7038, null));
        search.setPadding(Ui.dp(a, 16), Ui.dp(a, 12), Ui.dp(a, 16), Ui.dp(a, 12));
        whereCard.addView(search, Ui.matchWrap());
        body.addView(whereCard);

        // Radius
        LinearLayout radiusCard = Ui.card(a);
        TextView radiusLabel = Ui.text(a, "", 15, Ui.TEXT, false);
        radiusCard.addView(radiusLabel);
        SeekBar bar = new SeekBar(a);
        bar.setMax((300 - 40) / 10);
        bar.setProgress((d.radius - 40) / 10);
        bar.setProgressTintList(ColorStateList.valueOf(Ui.QUIET));
        bar.setThumbTintList(ColorStateList.valueOf(Ui.QUIET));
        LinearLayout.LayoutParams blp = Ui.matchWrap();
        blp.topMargin = Ui.dp(a, 8);
        radiusCard.addView(bar, blp);
        body.addView(radiusCard);
        TextView footer = Ui.footer(a, "");
        body.addView(footer);

        Runnable[] refresh = new Runnable[1];
        refresh[0] = () -> {
            kinds.removeAllViews();
            String[][] options = {{"church", "Iglesia"}, {"clinic", "Médico"}};
            for (String[] o : options) {
                TextView chip = Ui.chip(a, o[1], o[0].equals(d.kind), v -> {
                    d.kind = o[0];
                    refresh[0].run();
                });
                LinearLayout.LayoutParams lp = Ui.wrap();
                lp.rightMargin = Ui.dp(a, 8);
                kinds.addView(chip, lp);
            }
            radiusLabel.setText("Radio: " + d.radius + " m");
            if (d.hasPoint) {
                pointLabel.setText(String.format(Locale.US, "Punto: %.5f, %.5f", d.lat, d.lon));
                pointLabel.setTextColor(Ui.TEXT);
                previewFrame.setVisibility(View.VISIBLE);
                preview.setCenter(d.lat, d.lon);
                preview.setCircles(Arrays.asList(new double[][]{{d.lat, d.lon, d.radius}}));
                footer.setText("No pongas el círculo encima de su casa: allí el móvil dejaría de sonar.");
            } else {
                String typed = coords.getText().toString().trim();
                pointLabel.setText(typed.isEmpty() ? "Sin punto todavía."
                        : typed.contains("goo.gl") || typed.contains("app.goo")
                        ? "Ese enlace corto no lleva las coordenadas. Abre el sitio en Google Maps, mantén pulsado y copia los números."
                        : "No se entienden esas coordenadas. Ejemplo: 40.41530, -3.70740");
                pointLabel.setTextColor(typed.isEmpty() ? Ui.TEXT_SECONDARY : Ui.ORANGE);
                previewFrame.setVisibility(View.GONE);
                footer.setText("Mantén pulsado el sitio en Google Maps, copia las coordenadas y pégalas aquí.");
            }
            boolean ok = d.hasPoint && !nameField.getText().toString().trim().isEmpty();
            sheet.setConfirmEnabled(ok);
        };

        nameField.addTextChangedListener(new SimpleWatcher(() -> refresh[0].run()));
        coords.addTextChangedListener(new SimpleWatcher(() -> {
            double[] p = parseCoordinates(coords.getText().toString());
            if (p != null) {
                d.lat = p[0];
                d.lon = p[1];
                d.hasPoint = true;
            } else {
                d.hasPoint = false;
            }
            refresh[0].run();
        }));
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar s, int progress, boolean fromUser) {
                d.radius = 40 + progress * 10;
                refresh[0].run();
            }

            @Override
            public void onStartTrackingTouch(SeekBar s) {}

            @Override
            public void onStopTrackingTouch(SeekBar s) {}
        });
        sheet.setOnConfirm(() -> {
            String name = nameField.getText().toString().trim();
            if (name.isEmpty() || !d.hasPoint) return;
            Models.Geofence g = new Models.Geofence();
            g.elderId = elderId;
            g.name = name;
            g.kind = d.kind;
            g.latitude = d.lat;
            g.longitude = d.lon;
            g.radiusMeters = d.radius;
            a.store().addGeofence(g);
            sheet.dismiss();
        });
        refresh[0].run();
        sheet.show();
    }

    private static final class SimpleWatcher implements TextWatcher {
        private final Runnable r;

        SimpleWatcher(Runnable r) {
            this.r = r;
        }

        @Override
        public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

        @Override
        public void onTextChanged(CharSequence s, int start, int before, int count) {}

        @Override
        public void afterTextChanged(Editable s) {
            r.run();
        }
    }

    private static final String NUM = "(-?\\d{1,3}(?:\\.\\d+)?)";
    private static final Pattern[] COORD_PATTERNS = {
            // Google place data: ...!3d40.4153!4d-3.7074
            Pattern.compile("!3d" + NUM + "!4d" + NUM),
            // ...?q=40.41,-3.70 / query= / ll= / center= / destination= (comma may be %2C)
            Pattern.compile("[?&](?:q|query|ll|center|destination|daddr|sll)=(?:loc:)?" + NUM + "\\s*(?:,|%2C|%2c)\\s*" + NUM),
            // .../@40.41,-3.70,17z
            Pattern.compile("@" + NUM + "\\s*,\\s*" + NUM),
            // geo:40.41,-3.70
            Pattern.compile("geo:" + NUM + "\\s*,\\s*" + NUM),
            // plain "40.41530, -3.70740" or "40.41530 -3.70740"
            Pattern.compile("^\\s*" + NUM + "\\s*[,;\\s]\\s*" + NUM + "\\s*$"),
    };

    /** Latitude/longitude from pasted coordinates or a maps link; null when not understood. */
    static double[] parseCoordinates(String s) {
        if (s == null) return null;
        String t = s.trim();
        if (t.isEmpty()) return null;
        for (Pattern p : COORD_PATTERNS) {
            Matcher m = p.matcher(t);
            if (m.find()) {
                try {
                    double lat = Double.parseDouble(m.group(1));
                    double lon = Double.parseDouble(m.group(2));
                    if (validPoint(lat, lon)) return new double[]{lat, lon};
                } catch (NumberFormatException ignored) {
                    // try the next pattern
                }
            }
        }
        return null;
    }

    // ==========================================================================================
    // Static map made of OpenStreetMap tiles (zoom 16), with a marker at the exact pixel.

    private static final int ZOOM = 16;
    private static final int TILE = 256;
    private static final String TILE_URL = "https://tile.openstreetmap.org/%d/%d/%d.png";
    private static final String USER_AGENT = "AbueloOSFamilia-Android/1.0";
    private static final long RETRY_AFTER_MS = 30_000;

    /** Decoded tiles kept in memory (about 48 tiles). */
    private static final LruCache<String, Bitmap> TILES = new LruCache<String, Bitmap>(12 * 1024 * 1024) {
        @Override
        protected int sizeOf(String key, Bitmap value) {
            return value.getByteCount();
        }
    };
    /** Main thread only. */
    private static final Set<String> IN_FLIGHT = new HashSet<>();
    /** Main thread only: tile key -> elapsedRealtime of the last failure. */
    private static final Map<String, Long> FAILED = new HashMap<>();
    /** Map views on screen, redrawn when a tile arrives (main thread only). */
    private static final WeakHashMap<TileMapView, Boolean> ATTACHED = new WeakHashMap<>();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static ExecutorService tileExecutor;

    private static ExecutorService executor() {
        if (tileExecutor == null) {
            tileExecutor = Executors.newFixedThreadPool(2, r -> {
                Thread t = new Thread(r, "map-tiles");
                t.setDaemon(true);
                return t;
            });
        }
        return tileExecutor;
    }

    /** Asks for a tile (main thread). Returns the cached bitmap or null while loading / failed. */
    private static Bitmap tile(int z, int x, int y) {
        String key = z + "/" + x + "/" + y;
        Bitmap b = TILES.get(key);
        if (b != null) return b;
        if (IN_FLIGHT.contains(key)) return null;
        Long failedAt = FAILED.get(key);
        if (failedAt != null && SystemClock.elapsedRealtime() - failedAt < RETRY_AFTER_MS) return null;
        IN_FLIGHT.add(key);
        final String url = String.format(Locale.ROOT, TILE_URL, z, x, y);
        executor().execute(() -> {
            Bitmap got = download(url);
            MAIN.post(() -> {
                IN_FLIGHT.remove(key);
                if (got != null) {
                    TILES.put(key, got);
                    FAILED.remove(key);
                } else {
                    FAILED.put(key, SystemClock.elapsedRealtime());
                }
                for (TileMapView v : new ArrayList<>(ATTACHED.keySet())) {
                    if (v != null) v.invalidate();
                }
            });
        });
        return null;
    }

    private static boolean tileFailed(int z, int x, int y) {
        Long t = FAILED.get(z + "/" + x + "/" + y);
        return t != null && SystemClock.elapsedRealtime() - t < RETRY_AFTER_MS;
    }

    /** Background thread: one tile PNG, or null. */
    private static Bitmap download(String url) {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setRequestProperty("User-Agent", USER_AGENT);
            c.setConnectTimeout(10_000);
            c.setReadTimeout(10_000);
            c.setUseCaches(true);
            if (c.getResponseCode() != 200) return null;
            try (InputStream in = c.getInputStream()) {
                return BitmapFactory.decodeStream(in);
            }
        } catch (Exception | OutOfMemoryError ex) {
            return null;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    /** Non-interactive map centred on a point, with optional circles (quiet places) and a marker. */
    private static final class TileMapView extends View {
        private double lat, lon;
        private boolean hasCenter;
        private String markerLabel;          // initials; null = just a dot
        private int markerTint = Ui.QUIET;
        private List<double[]> circles = new ArrayList<>();

        private final Paint tilePaint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Rect src = new Rect();
        private final RectF dst = new RectF();
        private final Path path = new Path();

        TileMapView(Context c) {
            super(c);
            stroke.setStyle(Paint.Style.STROKE);
            text.setTextAlign(Paint.Align.CENTER);
            text.setTypeface(Typeface.DEFAULT_BOLD);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
        }

        void setCenter(double lat, double lon) {
            this.lat = lat;
            this.lon = lon;
            this.hasCenter = validPoint(lat, lon);
            invalidate();
        }

        void setMarker(String label, int tint) {
            this.markerLabel = label;
            this.markerTint = tint;
            invalidate();
        }

        void setCircles(List<double[]> c) {
            this.circles = c == null ? new ArrayList<>() : c;
            invalidate();
        }

        @Override
        protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            ATTACHED.put(this, Boolean.TRUE);
        }

        @Override
        protected void onDetachedFromWindow() {
            ATTACHED.remove(this);
            super.onDetachedFromWindow();
        }

        private static double worldX(double lon, double scale) {
            return (lon + 180.0) / 360.0 * scale;
        }

        private static double worldY(double lat, double scale) {
            double r = Math.toRadians(lat);
            return (1.0 - Math.log(Math.tan(r) + 1.0 / Math.cos(r)) / Math.PI) / 2.0 * scale;
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            int w = getWidth(), h = getHeight();
            canvas.drawColor(0xFFF2EFE9);   // OSM land colour while tiles load
            if (!hasCenter || w == 0 || h == 0) return;

            float density = getResources().getDisplayMetrics().density;
            float s = density;                         // screen px per tile px (1 tile px = 1 dp)
            int n = 1 << ZOOM;
            double world = (double) TILE * n;
            double cx = worldX(lon, world), cy = worldY(lat, world);
            double left = cx - w / 2.0 / s, top = cy - h / 2.0 / s;
            double right = cx + w / 2.0 / s, bottom = cy + h / 2.0 / s;

            int tx0 = (int) Math.floor(left / TILE), tx1 = (int) Math.floor(right / TILE);
            int ty0 = (int) Math.floor(top / TILE), ty1 = (int) Math.floor(bottom / TILE);
            int needed = 0, failed = 0, drawn = 0;
            for (int ty = ty0; ty <= ty1; ty++) {
                if (ty < 0 || ty >= n) continue;
                for (int tx = tx0; tx <= tx1; tx++) {
                    int wx = ((tx % n) + n) % n;
                    needed++;
                    Bitmap b = tile(ZOOM, wx, ty);
                    if (b == null) {
                        if (tileFailed(ZOOM, wx, ty)) failed++;
                        continue;
                    }
                    float dl = (float) ((tx * (double) TILE - left) * s);
                    float dt = (float) ((ty * (double) TILE - top) * s);
                    src.set(0, 0, b.getWidth(), b.getHeight());
                    dst.set(dl, dt, dl + TILE * s, dt + TILE * s);
                    canvas.drawBitmap(b, src, dst, tilePaint);
                    drawn++;
                }
            }

            // Quiet places
            double metersPerTilePx = 156543.03392 * Math.cos(Math.toRadians(lat)) / n;
            for (double[] z : circles) {
                if (z == null || z.length < 3) continue;
                float zx = (float) ((worldX(z[1], world) - left) * s);
                float zy = (float) ((worldY(z[0], world) - top) * s);
                float zr = (float) (z[2] / metersPerTilePx * s);
                fill.setStyle(Paint.Style.FILL);
                fill.setColor(Ui.withAlpha(Ui.QUIET, 0.18f));
                canvas.drawCircle(zx, zy, zr, fill);
                stroke.setColor(Ui.QUIET);
                stroke.setStrokeWidth(1.5f * density);
                canvas.drawCircle(zx, zy, zr, stroke);
            }

            // Offline / blocked: say so, softly, over the plain background.
            if (drawn == 0 && needed > 0 && failed == needed) {
                text.setColor(Ui.TEXT_SECONDARY);
                text.setTextSize(13 * getResources().getDisplayMetrics().scaledDensity);
                text.setTypeface(Typeface.DEFAULT);
                canvas.drawText("No se pudo cargar el mapa (¿sin conexión?)", w / 2f, h - 30 * density, text);
                text.setTypeface(Typeface.DEFAULT_BOLD);
            }

            // Marker at the exact pixel
            float px = w / 2f, py = h / 2f;
            fill.setStyle(Paint.Style.FILL);
            if (markerLabel == null) {
                fill.setColor(0x33000000);
                canvas.drawCircle(px, py + density, 9 * density, fill);
                fill.setColor(Color.WHITE);
                canvas.drawCircle(px, py, 9 * density, fill);
                fill.setColor(markerTint);
                canvas.drawCircle(px, py, 6.5f * density, fill);
                return;
            }
            float r = 19 * density;
            float ring = 3 * density;
            float by = py - 10 * density - r - ring;     // bubble centre, tip touches the point
            // shadow
            fill.setColor(0x30000000);
            canvas.drawCircle(px, by + 2 * density, r + ring + density, fill);
            // pointer
            path.reset();
            path.moveTo(px - 7 * density, by + r);
            path.lineTo(px + 7 * density, by + r);
            path.lineTo(px, py);
            path.close();
            fill.setColor(Color.WHITE);
            canvas.drawPath(path, fill);
            canvas.drawCircle(px, by, r + ring, fill);
            fill.setColor(markerTint);
            canvas.drawCircle(px, by, r, fill);
            text.setColor(Color.WHITE);
            text.setTextSize(r * 0.8f);
            Paint.FontMetrics fm = text.getFontMetrics();
            canvas.drawText(markerLabel, px, by - (fm.ascent + fm.descent) / 2f, text);
            // exact point
            fill.setColor(Color.WHITE);
            canvas.drawCircle(px, py, 4.5f * density, fill);
            fill.setColor(markerTint);
            canvas.drawCircle(px, py, 3f * density, fill);
        }
    }
}
