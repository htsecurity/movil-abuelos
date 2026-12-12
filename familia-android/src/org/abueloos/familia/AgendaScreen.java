package org.abueloos.familia;

import android.content.Context;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/**
 * Tab «Agenda» (docs/AGENDA.md §4): what the family has written in her agenda, by day («Hoy»,
 * «Mañana», «Esta semana», «Más adelante», «Pasadas (7 días)»), each row with what her phone did
 * with it. Adding and changing need the cloud and her pairing code (every event is signed with
 * it); without them the tab says how to get them.
 */
final class AgendaScreen {
    private AgendaScreen() {}

    static final String MISSING_MIGRATION = "La agenda necesita la migración 014 en la nube: ejecuta las migraciones"
            + " de backend/supabase/migrations.";

    /** Called when the activity goes away: closes an open editor. */
    static void closeEditor() {
        AgendaEditor.close();
    }

    /** Builds the whole tab for the selected grandparent. Called again on every store change. */
    static View build(MainActivity a) {
        FamilyStore store = a.store();
        LinearLayout page = Ui.page(a);
        if (store.elders().isEmpty()) {
            LinearLayout card = Ui.card(a);
            card.addView(Ui.emptyState(a, R.drawable.ic_agenda, "Sin abuelos",
                    "Cuando la nube tenga a algún abuelo, aquí podrás apuntarle citas.", null, null));
            page.addView(card);
            return Ui.scroll(a, page);
        }
        Models.Elder e = store.currentElder();
        if (!store.isCloudConfigured() || e.isSample) {
            LinearLayout card = Ui.card(a);
            card.addView(Ui.emptyState(a, R.drawable.ic_cloud, "Conecta la nube",
                    "La agenda se guarda en la nube y su móvil la recoge de allí. Conéctala para apuntarle citas,"
                            + " cumpleaños y visitas.", "Conectar la nube", v -> a.openCloudSettings()));
            page.addView(card);
            return Ui.scroll(a, page);
        }
        AgendaStore agenda = store.agenda();
        boolean paired = RemotePairing.isPaired(a, e.id);
        boolean missing = agenda.missingMigration();

        if (missing) {
            LinearLayout card = Ui.tintedCard(a, Ui.ORANGE);
            card.addView(Ui.cardHeader(a, "Falta preparar la nube", MISSING_MIGRATION, R.drawable.ic_warning, Ui.ORANGE));
            page.addView(card);
        } else if (!agenda.loadError().isEmpty()) {
            LinearLayout card = Ui.tintedCard(a, Ui.DANGER);
            card.addView(Ui.cardHeader(a, "No se pudo leer la agenda", agenda.loadError(), R.drawable.ic_warning, Ui.DANGER));
            page.addView(card);
        }
        if (!paired) page.addView(pairingCard(a, e));

        List<AgendaStore.Item> items = agenda.itemsFor(e, System.currentTimeMillis());
        if (items.isEmpty()) {
            LinearLayout card = Ui.card(a);
            card.addView(Ui.emptyState(a, R.drawable.ic_agenda, "Aún no hay nada en su agenda.",
                    "Apunta una cita, un cumpleaños o una visita. Su móvil se lo dirá la tarde antes y el mismo día.",
                    null, null));
            page.addView(card);
        } else {
            for (int sec : AgendaRules.SECTION_ORDER) addSection(a, page, items, sec, paired);
            TextView foot = Ui.footer(a, paired ? "Toca una cita para cambiarla o borrarla." : "Vincula su móvil para cambiarlas.");
            page.addView(foot, gapBelow(a));
        }
        page.addView(Ui.footer(a, "Lo que apuntas aquí lo puede leer quien tenga la app de la familia de esta nube. Si algo"
                + " es delicado, escribe algo neutro («Cita de las 10»)."), gapBelow(a));

        ScrollView scroll = Ui.scroll(a, page);
        if (!paired || missing) return scroll;
        final String elderId = e.id;
        return Ui.withFloatingButton(a, scroll, "Añadir a la agenda", v -> {
            if (agenda.activeCount(elderId) >= AgendaRules.MAX_ACTIVE) {
                Ui.alert(a, "Su agenda está llena", "Su agenda está llena (300 cosas). Borra alguna.");
                return;
            }
            AgendaEditor.openNew(a, elderId);
        });
    }

    /** Without her pairing code nothing can be signed: how to pair, with the existing pairing sheet. */
    private static View pairingCard(MainActivity a, Models.Elder e) {
        LinearLayout card = Ui.tintedCard(a, Ui.ORANGE);
        card.addView(Ui.cardHeader(a, "Vincula su móvil para usar la agenda",
                "Su móvil solo enseña lo que lleva la firma de su código. En su móvil: mantén pulsada 4 segundos la"
                        + " fecha de arriba para abrir la pantalla FAMILIA, toca «Vincular la app de la familia» y"
                        + " escribe aquí el código que sale.", R.drawable.ic_smartphone, Ui.ORANGE));
        LinearLayout.LayoutParams lp = Ui.matchWrap();
        lp.topMargin = Ui.dp(a, 12);
        final String elderId = e.id;
        card.addView(Ui.primaryButton(a, "Vincular su móvil", Ui.CALL_GREEN, v -> RemoteAppsSheet.show(a, elderId)), lp);
        return card;
    }

    private static void addSection(MainActivity a, LinearLayout page, List<AgendaStore.Item> items, int sec, boolean editable) {
        List<AgendaStore.Item> in = new ArrayList<>();
        for (AgendaStore.Item it : items) if (it.section == sec) in.add(it);
        if (in.isEmpty()) return;
        page.addView(Ui.sectionHeader(a, AgendaRules.SECTION_TITLES[sec]));
        LinearLayout card = Ui.card(a, 0);
        for (int i = 0; i < in.size(); i++) {
            if (i > 0) card.addView(Ui.divider(a, 16));
            card.addView(itemRow(a, in.get(i), editable));
        }
        page.addView(card);
    }

    private static View itemRow(MainActivity a, AgendaStore.Item it, boolean editable) {
        java.time.LocalDate today = java.time.LocalDate.now();
        LinearLayout row = Ui.vertical(a);
        row.setPadding(Ui.dp(a, 16), Ui.dp(a, 12), Ui.dp(a, 16), Ui.dp(a, 12));
        row.setMinimumHeight(Ui.dp(a, 56));
        TextView title = Ui.text(a, AgendaRules.itemTitle(it.row, it.occ, it.section, today), 16, Ui.TEXT, true);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        row.addView(title, Ui.matchWrap());
        String sub = it.dateLine.isEmpty() ? AgendaRules.rowSubtitle(it.row) : it.dateLine;
        if (!sub.isEmpty()) {
            TextView s = Ui.caption(a, sub);
            s.setPadding(0, Ui.dp(a, 2), 0, 0);
            row.addView(s, Ui.matchWrap());
        }
        LinearLayout.LayoutParams plp = Ui.wrap();
        plp.topMargin = Ui.dp(a, 6);
        row.addView(pill(a, it.pill), plp);
        row.setContentDescription(title.getText() + (sub.isEmpty() ? "" : ", " + sub) + ". " + it.pill.text);
        if (editable) {
            final String id = it.row.id;
            Ui.makePressable(row, v -> AgendaEditor.openExisting(a, id));
        }
        row.setLayoutParams(Ui.matchWrap());
        return row;
    }

    /** Like Ui.pill, but the text may wrap: the refusal and conflict texts are long. */
    private static View pill(Context c, AgendaRules.Pill p) {
        int tint;
        int icon;
        switch (p.tone) {
            case AgendaRules.TONE_GOOD: tint = Ui.CALL_GREEN; icon = R.drawable.ic_check; break;
            case AgendaRules.TONE_INFO: tint = Ui.PHOTOS_BLUE; icon = R.drawable.ic_bell; break;
            case AgendaRules.TONE_WARN: tint = Ui.ORANGE; icon = R.drawable.ic_warning; break;
            case AgendaRules.TONE_BAD: tint = Ui.DANGER; icon = R.drawable.ic_warning; break;
            default: tint = Ui.TEXT_SECONDARY; icon = R.drawable.ic_clock; break;
        }
        LinearLayout r = Ui.row(c);
        r.setGravity(Gravity.TOP);
        r.setPadding(Ui.dp(c, 8), Ui.dp(c, 3), Ui.dp(c, 9), Ui.dp(c, 3));
        r.setBackground(Ui.rounded(Ui.withAlpha(tint, 0.14f), Ui.dp(c, 12)));
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(Ui.dp(c, 13), Ui.dp(c, 13));
        ilp.rightMargin = Ui.dp(c, 4);
        ilp.topMargin = Ui.dp(c, 2);
        r.addView(Ui.icon(c, icon, tint, 13), ilp);
        TextView t = Ui.text(c, p.text, 12, tint, true);
        t.setMaxLines(3);
        r.addView(t);
        return r;
    }

    private static LinearLayout.LayoutParams gapBelow(Context c) {
        LinearLayout.LayoutParams lp = Ui.matchWrap();
        lp.bottomMargin = Ui.dp(c, 12);
        return lp;
    }
}
