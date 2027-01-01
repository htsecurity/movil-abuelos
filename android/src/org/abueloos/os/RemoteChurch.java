package org.abueloos.os;

import android.content.Context;
import java.util.Map;
import org.json.JSONException;
import org.json.JSONObject;

/** The verified family may change a preference. It cannot grant access to location.
 * The row publishes the setting, never whether the phone is currently at a church. */
final class RemoteChurch {
    private RemoteChurch() {}

    static boolean ready(Context c) {
        return LocationConsent.allowed(c) && LocationConsent.precise(c) && LocationConsent.androidAllows(c);
    }

    static void inventory(Context c, Map<String,JSONObject> rows, String elder) {
        if (!ChurchQuiet.eligible(c)) return;
        boolean on = ChurchQuiet.configured(c);
        String state = ChurchSwitch.state(on, on && ready(c));
        try {
            rows.put(ChurchSwitch.ITEM, new JSONObject()
                .put("elder_id", elder).put("item_id", ChurchSwitch.ITEM).put("kind", "app")
                .put("label", "Silencio en iglesias").put("package_name", "").put("url", "")
                .put("version_name", state).put("is_system", true).put("hidden", false)
                .put("approved", false).put("on_home", false).put("button_label", ""));
        } catch (JSONException ignored) { }
    }

    /** Called after signature, owner, age and replay checks on the order worker. */
    static RemoteOrder.Outcome set(Context c, RemoteOrder cmd) {
        Boolean enabled = ChurchSwitch.parse(cmd.target, cmd.label, cmd.args);
        String scope = LocationConsent.currentScope(c);
        if (enabled == null || !ChurchQuiet.eligible(c) || !cmd.elderId.equals(AbueloStore.elderId(c)))
            return RemoteOrder.Outcome.rejected("Este móvil no admite ese ajuste.");
        if (!ChurchQuiet.enable(c, enabled, scope))
            return RemoteOrder.Outcome.failed("No se pudo guardar el ajuste de iglesias.");
        if (!enabled) return RemoteOrder.Outcome.done("Silencio en iglesias desactivado.");
        return RemoteOrder.Outcome.done(ready(c) ? "Silencio en iglesias activado."
                : "Silencio en iglesias en pausa. Hace falta autorizar la ubicación precisa en el móvil.");
    }
}
