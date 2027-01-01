package org.abueloos.familia;

import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONObject;

/** One signed, idempotent choice in Estado. The phone owns the setting.
 * Never infer that a command worked from a successful HTTP POST. */
final class ChurchCard {
    private final MainActivity a;
    private final String elder;
    private final RemoteCloud.Creds cloud;
    private final LinearLayout card;
    private final TextView state, action;
    private int generation, attempt;
    private String sent;
    private ChurchSetting previous;
    private final Runnable refresh = this::load;

    static View build(MainActivity a, Models.Elder person) {
        return new ChurchCard(a, person.id).card;
    }

    private ChurchCard(MainActivity a, String id) {
        this.a = a;
        elder = id;
        cloud = RemoteCloud.Creds.of(a.store());
        card = Ui.card(a);
        card.addView(Ui.cardHeader(a, "Silencio en iglesias",
                "A 300 m de una iglesia del mapa de España, silencia el timbre, los avisos y los vídeos. "
                + "Al salir, el timbre y el altavoz vuelven al 100 % si no hay otro silencio activo.", R.drawable.ic_bell_off, Ui.QUIET));
        state = Ui.text(a, "Consultando el móvil…", 16, Ui.ACCENT, true);
        state.setPadding(0, Ui.dp(a, 14), 0, Ui.dp(a, 10));
        state.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        card.addView(state, Ui.matchWrap());
        action = Ui.primaryButton(a, "", Ui.QUIET, null);
        card.addView(action, Ui.matchWrap());
        action.setVisibility(View.GONE);
        TextView foot = Ui.caption(a, "Necesita ubicación precisa autorizada en su móvil. "
                + "También puede silenciarlo cerca de casa. Las alarmas siguen sonando.");
        foot.setPadding(0, Ui.dp(a, 10), 0, 0);
        card.addView(foot);
        card.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View v) { load(); }
            @Override public void onViewDetachedFromWindow(View v) { ++generation; card.removeCallbacks(refresh); }
        });
    }

    private boolean current() {
        Models.Elder selected = a.store().currentElder();
        return card.isAttachedToWindow() && !a.isFinishing() && !a.isDestroyed() && selected != null
                && elder.equals(selected.id) && a.store().isLive(selected) && cloud != null
                && cloud.url.equals(a.store().supabaseUrl()) && cloud.key.equals(a.store().supabaseKey());
    }

    private void display(String text, String button, Runnable tap) {
        state.setText(text);
        action.setEnabled(tap != null);
        action.setText(button);
        action.setContentDescription(button + " · Silencio en iglesias");
        action.setOnClickListener(tap == null ? null : v -> tap.run());
        action.setVisibility(tap == null ? View.GONE : View.VISIBLE);
    }

    private void retry(String why) {
        display(why, "Comprobar de nuevo", () -> { attempt = 0; load(); });
    }

    private void follow(String why) {
        if (attempt >= 6) { retry(why); return; }
        display(why, "", null);
        card.postDelayed(refresh, Math.min(15000, 1800L << attempt++));
    }

    private void load() {
        card.removeCallbacks(refresh);
        if (!current()) { display("Conecta la nube de Familia para consultar el ajuste.", "", null); return; }
        final int request = ++generation;
        final String eid = CloudClient.enc(elder);
        final String id = sent;
        RemoteCloud.NET.execute(() -> {
            String query = "elder_commands?elder_id=eq." + eid + "&kind=eq." + ChurchSetting.KIND
                    + "&target=eq." + CloudClient.enc(ChurchSetting.TARGET)
                    + (id == null ? "" : "&id=eq." + CloudClient.enc(id))
                    + "&select=status,issued_at&order=created_at.desc&limit=1";
            CloudClient.Response order = RemoteCloud.get(cloud, query);
            CloudClient.Response item = RemoteCloud.get(cloud, "elder_apps?elder_id=eq." + eid
                    + "&item_id=eq." + CloudClient.enc(ChurchSetting.ITEM) + "&select=version_name&limit=1");
            JSONObject o = order.ok() ? order.rows().optJSONObject(0) : null;
            JSONObject row = item.ok() ? item.rows().optJSONObject(0) : null;
            String status = o == null ? "" : o.optString("status");
            long issued = o == null ? 0 : o.optLong("issued_at");
            ChurchSetting setting = row == null ? null : ChurchSetting.read(row.optString("version_name"));
            RemoteCloud.MAIN.post(() -> {
                if (request != generation || !current()) return;
                if (!item.ok() || !order.ok()) { retry("No se pudo consultar el ajuste."); return; }
                if (ChurchSetting.pending(status, issued, System.currentTimeMillis())) {
                    follow("Cambio enviado. Falta la confirmación del móvil.");
                    return;
                }
                if (id != null && (status.isEmpty() || "done".equals(status) && (setting == null || setting.enabled() == previous.enabled()))) {
                    follow("Esperando que el móvil confirme el nuevo ajuste.");
                    return;
                }
                boolean failed = id != null && !"done".equals(status);
                sent = null;
                if (setting == null) {
                    retry("El móvil aún no informa de este ajuste. Comprueba que esté actualizado y conectado.");
                } else if (!RemotePairing.isPaired(a, elder)) {
                    display(setting.status + " · Falta vincular el móvil.", "Vincular móvil",
                            () -> { if (current()) RemoteAppsSheet.show(a, elder); });
                } else {
                    display((failed ? "El cambio no se aplicó. " : "") + setting.status, setting.action(),
                            () -> change(setting));
                }
            });
        });
    }

    private void change(ChurchSetting from) {
        if (!current() || !action.isEnabled()) return;
        String code = RemotePairing.code(a, elder);
        if (code == null) { load(); return; }
        final int request = ++generation;
        previous = from;
        attempt = 0;
        display("Enviando el cambio…", "", null);
        RemoteCloud.sendOrder(cloud, elder, code, ChurchSetting.KIND, ChurchSetting.TARGET, "",
                from.nextArgs(), (id, error) -> {
                    if (request != generation || !current()) return;
                    if (error != null) { retry("No se pudo confirmar el envío."); return; }
                    sent = id;
                    follow("Cambio enviado. Falta la confirmación del móvil.");
                });
    }
}
