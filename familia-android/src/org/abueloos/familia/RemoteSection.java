package org.abueloos.familia;

import android.view.View;
import android.widget.LinearLayout;

import java.lang.ref.WeakReference;

/**
 * "Apps de su móvil" card of the "Su móvil" tab (PhoneScreen), which opens RemoteAppsSheet, and the
 * MainActivity lifecycle calls that keep that sheet and RemoteVolumeCard polling only while the app
 * is in front.
 */
final class RemoteSection {
    private RemoteSection() {}

    /** The "Apps de su móvil" info lines of the latest build of the tab (tagged with its elder id). */
    private static WeakReference<LinearLayout> liveAppsInfo = new WeakReference<>(null);

    /**
     * Card with the state of the remote apps of the selected grandparent: paired or not, number of
     * apps and last order. Its lines are refreshed in place at most every 15 s, so the screen is
     * never rebuilt from here.
     */
    static View buildAppsCard(MainActivity a) {
        Models.Elder e = a.store().currentElder();
        final String elderId = e.id;
        LinearLayout box = Ui.vertical(a);
        box.addView(Ui.sectionHeader(a, "Apps de su móvil"));
        LinearLayout card = Ui.card(a, 0);
        LinearLayout info = Ui.vertical(a);
        info.setTag(elderId);
        liveAppsInfo = new WeakReference<>(info);
        info.setPadding(Ui.dp(a, 68), 0, Ui.dp(a, 16), Ui.dp(a, 14));
        card.addView(Ui.listRow(a, Ui.iconBadge(a, R.drawable.ic_smartphone, Ui.PHOTOS_BLUE, 40),
                "Apps de su móvil", "Ábrele apps y ponle botones desde aquí", Ui.chevron(a),
                v -> RemoteAppsSheet.show(a, elderId)));
        card.addView(info, Ui.matchWrap());
        box.addView(card);
        String footer = "Ábrele apps, ponle botones y oculta lo que le lía, sin tocar su móvil.";
        box.addView(Ui.footer(a, footer));
        LinearLayout.LayoutParams lp = Ui.matchWrap();
        lp.bottomMargin = Ui.dp(a, 16);
        box.setLayoutParams(lp);
        fillAppsInfo(a, elderId, info);
        RemoteCloud.refreshSummary(a, RemoteCloud.Creds.of(a.store()), elderId, () -> refreshAppsCard(elderId));
        return box;
    }

    /**
     * New summary: redraws the card of the tab on screen now (which may be a newer build than the
     * one that asked). Off screen it does nothing: the next build of the tab reads the new summary.
     */
    private static void refreshAppsCard(String elderId) {
        LinearLayout info = liveAppsInfo.get();
        if (info == null || !info.isAttachedToWindow() || !elderId.equals(info.getTag())) return;
        if (!(info.getContext() instanceof MainActivity)) return;
        MainActivity a = (MainActivity) info.getContext();
        fillAppsInfo(a, elderId, info);
    }

    private static void fillAppsInfo(MainActivity a, String elderId, LinearLayout info) {
        info.removeAllViews();
        boolean paired = RemotePairing.isPaired(a, elderId);
        RemoteCloud.Summary sum = RemoteCloud.summary(elderId);
        LinearLayout pills = Ui.row(a);
        pills.addView(Ui.pill(a, paired ? R.drawable.ic_check : R.drawable.ic_warning,
                paired ? "Vinculado" : "Sin vincular", paired ? Ui.CALL_GREEN : Ui.ORANGE));
        info.addView(pills, Ui.matchWrap());
        String line;
        if (!a.store().isCloudConfigured()) line = "Conecta la nube para manejar sus apps.";
        else if (sum == null) line = "Comprobando…";
        else if (sum.error != null) line = sum.error;
        else {
            line = (sum.apps >= 0 ? sum.apps + " apps" : "") + (sum.lastOrder == null ? " · Ninguna orden todavía"
                    : " · Última orden: " + RemoteAppsList.describe(sum.lastOrder, null) + " ("
                    + RemoteAppsList.statusText(sum.lastOrder.status).toLowerCase(java.util.Locale.ROOT) + ", "
                    + FamilyStore.relative(sum.lastOrder.createdAt) + ")");
        }
        android.widget.TextView t = Ui.caption(a, line);
        t.setPadding(0, Ui.dp(a, 6), 0, 0);
        info.addView(t, Ui.matchWrap());
    }

    // ------------------------------------------------------------------------------------------
    // MainActivity lifecycle: the "Apps de su móvil" sheet polls only while the app is in front

    static void pauseSheets() {
        RemoteAppsSheet.pauseOpen();
        RemoteVolumeCard.pause();
    }

    static void resumeSheets() {
        RemoteAppsSheet.resumeOpen();
        RemoteVolumeCard.resume();
    }

    static void closeSheets() {
        RemoteAppsSheet.closeOpen();
    }
}
