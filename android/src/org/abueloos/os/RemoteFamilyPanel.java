package org.abueloos.os;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Family panel section: pairing code («Vincular la app de la familia»), the custom home buttons
 * with «Quitar», and the last 3 remote orders with their result. Same views as FamilyActivity (FamilyPanelViews).
 */
final class RemoteFamilyPanel {
    private RemoteFamilyPanel() {}

    static void add(Activity a, LinearLayout col, Runnable rerender) {
        col.addView(header(a, AppText.get(R.string.remote_family)));
        addPairing(a, col);
        addButtonsList(a, col, rerender);
        addRecentOrders(a, col);
        addCredits(a, col);
    }

    // ---- Data credits (weather and news sources) ----

    private static void addCredits(Activity a, LinearLayout col) {
        col.addView(FamilyPanelViews.paragraph(a, a.getString(R.string.weather_credit)
                + AppText.get(R.string.news_sources)), FamilyPanelViews.params(a, 16));
    }

    // ---- Pairing code ----

    private static void addPairing(Activity a, LinearLayout col) {
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setVisibility(View.GONE);
        int pad = Ui.dp(a, 14);
        box.setPadding(pad, pad, pad, pad);
        box.setBackground(Ui.rounded(a, R.color.attention_bg, 16));

        TextView help = Ui.text(a, AppText.get(R.string.remote_code),
                Ui.Type.CAPTION, R.color.attention_ink);
        box.addView(help);
        // The size comes from the autosize range below (18-34 dp), as before.
        TextView code = Ui.text(a, "", Ui.Type.HERO, R.color.ink);
        code.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
        code.setGravity(Gravity.CENTER);
        code.setMaxLines(1);
        code.setAutoSizeTextTypeUniformWithConfiguration(18, 34, 1, android.util.TypedValue.COMPLEX_UNIT_DIP);
        code.setTextIsSelectable(true);
        code.setPadding(0, Ui.dp(a, 12), 0, Ui.dp(a, 12));
        box.addView(code, matchWrap());
        TextView note = FamilyPanelViews.paragraph(a, AppText.get(R.string.remote_risk)
                + AppText.get(R.string.remote_family_only));
        box.addView(note);
        addBtn(a, box, AppText.get(R.string.new_code), () -> confirmNewCode(a, code));

        addBtn(a, col, AppText.get(R.string.pair_action), () -> {
            if (RemoteStore.pairingCode(a).isEmpty()) RemoteStore.regeneratePairingCode(a);
            code.setText(RemoteSigning.formatCode(RemoteStore.pairingCode(a)));
            box.setVisibility(box.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE);
        });
        LinearLayout.LayoutParams lp = matchWrap();
        lp.topMargin = Ui.dp(a, 8);
        col.addView(box, lp);
    }

    private static void confirmNewCode(Activity a, TextView code) {
        FamilyActivity panel = a instanceof FamilyActivity ? (FamilyActivity) a : null;
        AlertDialog dialog = new GuardedDialog(a)
                .setTitle(AppText.get(R.string.confirm_new_code))
                .setMessage(AppText.get(R.string.remote_stops)
                        + AppText.get(R.string.remote_until))
                .setPositiveButton(AppText.get(R.string.generate_yes), (d, w) -> {
                    if (panel != null && !panel.panelOpen()) return;
                    RemoteStore.regeneratePairingCode(a);
                    code.setText(RemoteSigning.formatCode(RemoteStore.pairingCode(a)));
                })
                .setNegativeButton(AppText.get(R.string.cancel_action), null)
                .create();
        // The panel closes it when it locks again (screen off, a call), so it never sits on the gate.
        if (panel != null) panel.showTracked(dialog);
        else dialog.show();
    }

    // ---- Custom buttons ----

    private static void addButtonsList(Activity a, LinearLayout col, Runnable rerender) {
        List<RemoteStore.CustomButton> buttons = RemoteStore.buttons(a);
        col.addView(subHeader(a, AppText.get(R.string.own_buttons) + buttons.size() + AppText.get(R.string.of_count)
                + RemoteStore.MAX_BUTTONS + "):"));
        if (buttons.isEmpty()) {
            col.addView(FamilyPanelViews.paragraph(a, AppText.get(R.string.none_buttons)));
            return;
        }
        for (RemoteStore.CustomButton b : buttons) {
            String what = b.isWeb() ? b.url : PackageOps.appLabel(a, b.packageName);
            addBtn(a, col, AppText.get(R.string.remove_button) + b.label + "» · " + what, () -> {
                RemoteStore.removeButton(a, b.itemId);
                RemoteState.changed(a);
                RemoteInventory.requestUploadIfChanged(a);
                rerender.run();
            });
        }
    }

    // ---- Last orders ----

    private static void addRecentOrders(Activity a, LinearLayout col) {
        List<RemoteStore.RecentOrder> orders = RemoteStore.recentOrders(a);
        col.addView(subHeader(a, AppText.get(R.string.recent_orders)));
        if (orders.isEmpty()) {
            col.addView(FamilyPanelViews.paragraph(a, AppText.get(R.string.no_orders)));
            return;
        }
        SimpleDateFormat hm = new SimpleDateFormat("dd/MM HH:mm", new Locale("es", "ES"));
        for (RemoteStore.RecentOrder o : orders) {
            String line = statusWord(o.status) + " · " + hm.format(new Date(o.atMs)) + " · " + kindName(o.kind)
                    + (o.target.isEmpty() ? "" : " " + o.target) + "\n" + (Language.italian() ? ItalianReceipt.show(o.result) : o.result);
            TextView t = Ui.text(a, line, Ui.Type.CAPTION, R.color.ink);
            int pad = Ui.dp(a, 12);
            t.setPadding(pad, pad, pad, pad);
            t.setBackground(Ui.rounded(a, R.color.surface, 16));
            LinearLayout.LayoutParams lp = matchWrap();
            lp.topMargin = Ui.dp(a, 6);
            col.addView(t, lp);
        }
    }

    private static String statusWord(String status) {
        switch (status) {
            case RemoteOrder.Outcome.DONE:
                return AppText.get(R.string.done_action);
            case RemoteOrder.Outcome.REJECTED:
                return AppText.get(R.string.rejected_action);
            default:
                return AppText.get(R.string.failed_action);
        }
    }

    static String kindName(String kind) {
        switch (kind) {
            case "hide_app": return AppText.get(R.string.hide_action);
            case "show_app": return AppText.get(R.string.show_action);
            case "open_app": return AppText.get(R.string.open_action);
            case "add_button": return AppText.get(R.string.add_action);
            case "remove_button": return AppText.get(R.string.remove_action);
            case "refresh_apps": return AppText.get(R.string.refresh_action);
            case "set_volume": return AppText.get(R.string.volume_label);
            default: return kind;
        }
    }

    // ---- Small views (same look as FamilyActivity) ----

    private static TextView header(Activity a, String title) {
        return FamilyPanelViews.sectionHeader(a, title);
    }

    private static TextView subHeader(Activity a, String title) {
        TextView t = Ui.text(a, title, Ui.Type.CAPTION, R.color.ink);
        t.setTypeface(Ui.font(a, Ui.WEIGHT_HEAVY));
        t.setPadding(0, Ui.dp(a, 16), 0, Ui.dp(a, 4));
        return t;
    }

    private static void addBtn(Activity a, LinearLayout col, String label, Runnable action) {
        col.addView(FamilyPanelViews.button(a, label, action), FamilyPanelViews.params(a, 10));
    }

    private static LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
    }
}
