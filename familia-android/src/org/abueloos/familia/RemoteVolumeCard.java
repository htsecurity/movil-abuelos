package org.abueloos.familia;

import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * "Volumen de su móvil" card of the "Su móvil" tab (PhoneScreen), right under "Apps de su móvil":
 * the minimum level of three groups of sounds of his phone, sent as a signed "set_volume" order
 * (docs/REMOTE_ORDERS.md). Shows the args of the newest done order as the last level put, never
 * as live. Redraws itself in place, only when what it shows changed; while its order waits it
 * re-reads that row every 3 s, only while the card is on screen, the app is in front, and for at
 * most 2 minutes.
 */
final class RemoteVolumeCard {
    private RemoteVolumeCard() {}

    private static final long POLL_MS = 3_000;
    private static final long WATCH_MS = VolumeArgs.WATCH_MS;
    private static final long READ_TTL_MS = 15_000;
    /** How long «Hecho en su móvil» stays after his phone answered. */
    private static final long DONE_SHOWN_MS = 10 * 60_000;
    private static final int SEGMENTS = VolumeArgs.MAX / VolumeArgs.STEP;

    private static final String[] TITLES = {"Timbre y avisos", "Llamadas", "Radio y voz"};
    private static final String[] SUBTITLES = {"Llamadas que entran y avisos", "Lo que oye al hablar",
            "La radio, la voz del móvil y vídeos"};
    private static final String[] SPOKEN = {"timbre y avisos", "llamadas", "radio y voz"};
    private static final int[] ICONS = {R.drawable.ic_bell, R.drawable.ic_call, R.drawable.ic_speaker};
    private static final int[] TINTS = {Ui.ORANGE, Ui.CALL_GREEN, Ui.RADIO_WARM};

    /** Per grandparent, main thread only: survives the rebuilds of the tab (it holds no views). */
    private static final Map<String, State> STATES = new HashMap<>();
    /** The card of the latest build of the tab, tagged with its elder id. */
    private static WeakReference<LinearLayout> live = new WeakReference<>(null);
    /** What each card box shows now (Look.key), so a poll tick that changes nothing redraws nothing. */
    private static final Map<LinearLayout, String> RENDERED = new WeakHashMap<>();
    /** The app is in the background (MainActivity.onPause): no polling. */
    private static boolean paused;

    private static final class State {
        final String elderId;
        final Runnable poll = () -> pollOnce(this);
        /** Newest set_volume orders, newest first; null until the first read answered. */
        List<RemoteCloud.Order> rows;
        String readError;
        long readAt;
        boolean reading;
        boolean polling;
        boolean sending;
        String sendError;
        /** Levels chosen here and not sent yet; null = show what his phone has or is getting. */
        VolumeArgs.Levels draft;
        /** The waiting order this card follows, and until when. */
        String watchedId;
        long watchUntil;
        /** The last order this card sent itself (its age is told by the local clock only). */
        String sentId;

        State(String elderId) {
            this.elderId = elderId;
        }
    }

    private static State state(String elderId) {
        State s = STATES.get(elderId);
        if (s == null) {
            s = new State(elderId);
            STATES.put(elderId, s);
        }
        return s;
    }

    static View build(MainActivity a) {
        String elderId = a.store().currentElder().id;
        dropDraftsOnNewVisit(elderId);
        State s = state(elderId);
        LinearLayout box = Ui.vertical(a);
        box.setTag(s.elderId);
        live = new WeakReference<>(box);
        box.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View v) {
                if (liveBox(s.elderId) != v) return;
                fill(a, s, box);
                schedulePoll(s);
            }

            @Override public void onViewDetachedFromWindow(View v) {
                // v still counts as attached here, so it is compared directly.
                LinearLayout now = live.get();
                boolean newerOnScreen = now != null && now != v && now.isAttachedToWindow()
                        && s.elderId.equals(now.getTag());
                if (!newerOnScreen) RemoteCloud.MAIN.removeCallbacks(s.poll);
            }
        });
        fill(a, s, box);
        readIfStale(a, s);
        return box;
    }

    /**
     * A choice not sent yet lives through the rebuilds of the tab (the old card is still on screen
     * while the new one is built), but not past leaving the tab or switching grandparent.
     */
    private static void dropDraftsOnNewVisit(String elderId) {
        LinearLayout prev = live.get();
        boolean sameVisit = prev != null && prev.isAttachedToWindow() && elderId.equals(prev.getTag());
        if (sameVisit) return;
        for (State st : STATES.values()) st.draft = null;
    }

    /** MainActivity.onPause: stop every poll while the app is in the background. */
    static void pause() {
        paused = true;
        for (State st : STATES.values()) RemoteCloud.MAIN.removeCallbacks(st.poll);
    }

    /** MainActivity.onResume: poll again where an order still waits, and redraw what aged. */
    static void resume() {
        paused = false;
        for (State st : STATES.values()) {
            schedulePoll(st);
            refresh(st);
        }
    }

    /** The live card when it is on screen and shows this grandparent, else null. */
    private static LinearLayout liveBox(String elderId) {
        LinearLayout box = live.get();
        if (box == null || !box.isAttachedToWindow() || !elderId.equals(box.getTag())) return null;
        return box;
    }

    private static void refresh(State s) {
        LinearLayout box = liveBox(s.elderId);
        if (box == null || !(box.getContext() instanceof MainActivity)) return;
        fill((MainActivity) box.getContext(), s, box);
    }

    // ------------------------------------------------------------------------------------------
    // What the card shows

    private static List<VolumeArgs.Row> asRows(List<RemoteCloud.Order> orders) {
        List<VolumeArgs.Row> out = new ArrayList<>();
        for (RemoteCloud.Order o : orders) out.add(new VolumeArgs.Row(o.status, o.args));
        return out;
    }

    /** Newest done order with valid args, or null (then his phone is at 100/100/100). */
    private static RemoteCloud.Order currentOrder(State s) {
        if (s.rows == null) return null;
        int i = VolumeArgs.currentIndex(asRows(s.rows));
        return i < 0 ? null : s.rows.get(i);
    }

    /** The newest order when it is still pending or running, else null. */
    private static RemoteCloud.Order waitingOrder(List<RemoteCloud.Order> rows) {
        if (rows == null) return null;
        int i = VolumeArgs.waitingIndex(asRows(rows));
        return i < 0 ? null : rows.get(i);
    }

    private static VolumeArgs.Levels current(State s) {
        RemoteCloud.Order o = currentOrder(s);
        return o == null ? VolumeArgs.DEFAULT : VolumeArgs.parse(o.args);
    }

    /** What his phone has, or is about to get when an order waits. null until the first read. */
    private static VolumeArgs.Levels target(State s) {
        if (s.rows == null) return null;
        RemoteCloud.Order w = waitingOrder(s.rows);
        VolumeArgs.Levels pending = w == null ? null : VolumeArgs.parse(w.args);
        return pending != null ? pending : current(s);
    }

    private static VolumeArgs.Levels shown(State s) {
        return s.draft != null ? s.draft : target(s);
    }

    // ------------------------------------------------------------------------------------------
    // Layout

    /** A short coloured state label. */
    private static final class Pill {
        final int icon;
        final String text;
        final int tint;

        Pill(int icon, String text, int tint) {
            this.icon = icon;
            this.text = text;
            this.tint = tint;
        }
    }

    /** Everything the card shows, worked out once per redraw; key() says whether it changed. */
    private static final class Look {
        boolean cloud;
        boolean paired;
        boolean canEdit;
        VolumeArgs.Levels shown;
        Pill pill;
        String draftLine;
        String detail;
        String lastPut;
        String sendLabel;
        boolean canSend;
        boolean canDiscard;
        boolean canMax;

        String key() {
            return cloud + "|" + paired + "|" + canEdit + "|" + shown + "|" + (pill == null ? "" : pill.text)
                    + "|" + draftLine + "|" + detail + "|" + lastPut + "|" + sendLabel + "|" + canSend
                    + "|" + canDiscard + "|" + canMax;
        }
    }

    private static Look look(MainActivity a, State s) {
        Look l = new Look();
        l.cloud = a.store().isCloudConfigured();
        l.paired = RemotePairing.isPaired(a, s.elderId);
        l.shown = shown(s);
        l.canEdit = l.cloud && l.paired && l.shown != null && !s.sending;
        l.pill = progressPill(s);
        l.draftLine = s.draft != null && !s.sending
                ? "Aún no se ha enviado: pulsa «Poner este volumen» para que se ponga en su móvil." : null;
        l.detail = progressDetail(s);
        l.lastPut = lastPutLine(s);
        l.sendLabel = sendLabel(s);
        l.canSend = l.canEdit && (s.draft != null || !waitingActive(s));
        l.canDiscard = s.draft != null && !s.sending;
        l.canMax = l.canEdit && !l.shown.isAllMax();
        return l;
    }

    private static void fill(MainActivity a, State s, LinearLayout box) {
        Look l = look(a, s);
        String key = l.key();
        if (key.equals(RENDERED.get(box))) return;
        RENDERED.put(box, key);
        box.removeAllViews();

        box.addView(Ui.sectionHeader(a, "Volumen de su móvil"));
        LinearLayout card = Ui.card(a, 0);
        for (int g = 0; g < VolumeArgs.GROUPS; g++) {
            if (g > 0) card.addView(Ui.divider(a, 50));
            card.addView(groupRow(a, s, g, l.shown, l.canEdit));
        }
        card.addView(Ui.divider(a, 16));
        card.addView(statusBox(a, l), Ui.matchWrap());
        card.addView(buttons(a, s, l), Ui.matchWrap());
        LinearLayout.LayoutParams clp = (LinearLayout.LayoutParams) card.getLayoutParams();
        clp.bottomMargin = 0;
        box.addView(card, clp);
        box.addView(Ui.footer(a, "Su móvil mantiene como mínimo este volumen: puede subirlo con el botón de"
                + " subir del lateral (también en una llamada o con la radio), pero nunca baja de aquí. Los"
                + " recordatorios de medicinas suenan siempre al máximo. Hay un mínimo para que nunca deje de"
                + " oír las llamadas; para silenciarlo del todo, usa «Lugares en silencio»."), Ui.matchWrap());
        LinearLayout.LayoutParams lp = Ui.matchWrap();
        lp.bottomMargin = Ui.dp(a, 20);
        box.setLayoutParams(lp);
    }

    /** Icon, name, value and the − / + buttons with a 10-step bar between them. */
    private static View groupRow(MainActivity a, State s, int group, VolumeArgs.Levels shown, boolean canEdit) {
        int value = shown == null ? -1 : shown.get(group);
        LinearLayout r = Ui.vertical(a);
        r.setPadding(Ui.dp(a, 16), Ui.dp(a, 12), Ui.dp(a, 16), Ui.dp(a, 12));

        LinearLayout top = Ui.row(a);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(Ui.dp(a, 22), Ui.dp(a, 22));
        ilp.rightMargin = Ui.dp(a, 12);
        top.addView(Ui.icon(a, ICONS[group], TINTS[group], 22), ilp);
        LinearLayout col = Ui.vertical(a);
        col.addView(Ui.text(a, TITLES[group], 16, Ui.TEXT, true));
        TextView sub = Ui.caption(a, SUBTITLES[group] + " · mínimo\u00A0" + VolumeArgs.floor(group) + "\u00A0%");
        sub.setPadding(0, Ui.dp(a, 2), 0, 0);
        col.addView(sub);
        top.addView(col, Ui.weight1());
        top.addView(Ui.text(a, value < 0 ? "…" : value + " %", 20, Ui.TEXT, true));
        r.addView(top, Ui.matchWrap());

        LinearLayout controls = Ui.row(a);
        controls.addView(stepButton(a, "−", "Bajar " + SPOKEN[group],
                canEdit && VolumeArgs.canLower(group, value), () -> choose(s, group, -1)));
        LinearLayout.LayoutParams blp = Ui.weight1();
        blp.leftMargin = Ui.dp(a, 12);
        blp.rightMargin = Ui.dp(a, 12);
        controls.addView(levelBar(a, value, TINTS[group]), blp);
        controls.addView(stepButton(a, "+", "Subir " + SPOKEN[group],
                canEdit && VolumeArgs.canRaise(value), () -> choose(s, group, 1)));
        LinearLayout.LayoutParams clp = Ui.matchWrap();
        clp.topMargin = Ui.dp(a, 8);
        r.addView(controls, clp);
        r.setContentDescription(TITLES[group] + ", " + (value < 0 ? "comprobando" : value + " por ciento"));
        return r;
    }

    private static View stepButton(Context c, String glyph, String description, boolean enabled, Runnable action) {
        TextView b = Ui.text(c, glyph, 24, Ui.ACCENT, true);
        b.setGravity(Gravity.CENTER);
        b.setIncludeFontPadding(false);
        b.setBackground(Ui.pressable(Ui.withAlpha(Ui.ACCENT, 0.08f), Ui.dp(c, 24)));
        b.setContentDescription(description);
        b.setOnClickListener(v -> action.run());
        b.setLayoutParams(new LinearLayout.LayoutParams(Ui.dp(c, 48), Ui.dp(c, 48)));
        Ui.setEnabled(b, enabled);
        if (!enabled) b.setAlpha(0.25f);
        return b;
    }

    /** Ten small blocks, filled up to the value (value -1 = unknown, all empty). */
    private static View levelBar(Context c, int value, int tint) {
        LinearLayout bar = Ui.row(c);
        int filled = value < 0 ? 0 : value / VolumeArgs.STEP;
        for (int i = 0; i < SEGMENTS; i++) {
            View seg = new View(c);
            seg.setBackground(Ui.rounded(i < filled ? tint : Ui.FILL, Ui.dp(c, 3)));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, Ui.dp(c, 12), 1f);
            lp.leftMargin = i == 0 ? 0 : Ui.dp(c, 3);
            bar.addView(seg, lp);
        }
        bar.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        return bar;
    }

    private static View buttons(MainActivity a, State s, Look l) {
        LinearLayout col = Ui.vertical(a);
        col.setPadding(Ui.dp(a, 16), Ui.dp(a, 8), Ui.dp(a, 16), Ui.dp(a, 16));
        TextView put = Ui.primaryButton(a, l.sendLabel, Ui.PHOTOS_BLUE, v -> send(a, s));
        Ui.setEnabled(put, l.canSend);
        col.addView(put, Ui.matchWrap());
        if (l.canDiscard) {
            col.addView(secondary(a, "Descartar cambios", true, v -> discard(s)), secondaryParams(a));
        }
        col.addView(secondary(a, "Elegir todo al máximo", l.canMax, v -> choose(s, VolumeArgs.DEFAULT)),
                secondaryParams(a));
        return col;
    }

    private static TextView secondary(Context c, String label, boolean enabled, View.OnClickListener l) {
        TextView b = Ui.secondaryButton(c, label, Ui.PHOTOS_BLUE, l);
        b.setMinHeight(Ui.dp(c, 48));
        b.setMinimumHeight(Ui.dp(c, 48));
        Ui.setEnabled(b, enabled);
        return b;
    }

    private static LinearLayout.LayoutParams secondaryParams(Context c) {
        LinearLayout.LayoutParams lp = Ui.matchWrap();
        lp.topMargin = Ui.dp(c, 8);
        return lp;
    }

    /** What the main button says: a new choice, sending an old order again, or the same level again. */
    private static String sendLabel(State s) {
        if (s.sending) return "Enviando…";
        if (s.draft != null) return "Poner este volumen";
        if (waitingOrder(s.rows) != null) return waitingActive(s) ? "Poner este volumen" : "Enviar otra vez";
        return currentOrder(s) != null ? "Volver a poner este volumen" : "Poner este volumen";
    }

    private static void choose(State s, int group, int delta) {
        VolumeArgs.Levels shown = shown(s);
        if (shown == null) return;
        choose(s, shown.with(group, VolumeArgs.step(group, shown.get(group), delta)));
    }

    /** A choice equal to what his phone has (or is getting) is no longer a draft. */
    private static void choose(State s, VolumeArgs.Levels levels) {
        s.draft = levels.equals(target(s)) ? null : levels;
        s.sendError = null;
        refresh(s);
    }

    private static void discard(State s) {
        s.draft = null;
        s.sendError = null;
        refresh(s);
    }

    // ------------------------------------------------------------------------------------------
    // Status lines

    private static View statusBox(MainActivity a, Look l) {
        LinearLayout col = Ui.vertical(a);
        col.setPadding(Ui.dp(a, 16), Ui.dp(a, 12), Ui.dp(a, 16), Ui.dp(a, 4));
        if (!l.cloud) {
            col.addView(Ui.caption(a, "Conecta la nube para cambiar su volumen."));
            return col;
        }
        if (!l.paired) {
            col.addView(Ui.pill(a, R.drawable.ic_warning, "Sin vincular", Ui.ORANGE));
            col.addView(line(a, "Primero vincula su móvil en «Apps de su móvil», justo encima. Después podrás"
                    + " cambiar su volumen desde aquí."));
        }
        if (l.pill != null) col.addView(Ui.pill(a, l.pill.icon, l.pill.text, l.pill.tint));
        if (l.draftLine != null) col.addView(line(a, l.draftLine));
        if (l.detail != null) col.addView(line(a, l.detail));
        if (l.lastPut != null) col.addView(line(a, l.lastPut));
        return col;
    }

    private static TextView line(Context c, String text) {
        TextView t = Ui.caption(c, text);
        t.setPadding(0, Ui.dp(c, 6), 0, 0);
        return t;
    }

    /** Short state of the choice or order in flight or of the newest one, or null when nothing is new. */
    private static Pill progressPill(State s) {
        if (s.sendError != null) return new Pill(R.drawable.ic_warning, "No se pudo enviar", Ui.DANGER);
        if (s.sending) return new Pill(R.drawable.ic_clock, "Enviando a su móvil…", Ui.PHOTOS_BLUE);
        if (s.draft != null) return new Pill(R.drawable.ic_info, "Sin enviar", Ui.ORANGE);
        if (s.rows == null || s.rows.isEmpty()) return null;
        RemoteCloud.Order newest = s.rows.get(0);
        if (VolumeArgs.isWaiting(newest.status)) {
            if (tooOld(newest)) return new Pill(R.drawable.ic_warning, "Caducado", Ui.ORANGE);
            return isLate(s, newest) ? new Pill(R.drawable.ic_clock, "Aún sin recoger", Ui.ORANGE)
                    : new Pill(R.drawable.ic_clock, "Enviando a su móvil…", Ui.PHOTOS_BLUE);
        }
        if ("failed".equals(newest.status) || "rejected".equals(newest.status)) {
            return new Pill(R.drawable.ic_warning, "No se pudo", Ui.DANGER);
        }
        if (justDone(s, newest)) return new Pill(R.drawable.ic_check, "Hecho en su móvil", Ui.CALL_GREEN);
        return null;
    }

    private static String progressDetail(State s) {
        if (s.sendError != null) return s.sendError;
        if (s.sending) return null;
        if (s.rows == null) return s.readError != null ? s.readError : "Comprobando…";
        if (s.readError != null) return s.readError;
        if (s.rows.isEmpty()) return null;
        RemoteCloud.Order newest = s.rows.get(0);
        if (VolumeArgs.isWaiting(newest.status)) {
            if (tooOld(newest)) {
                return "Su móvil lleva más de 2 días sin recogerlo y ya no lo pondrá. Envíalo otra vez con el"
                        + " botón azul cuando su móvil tenga internet.";
            }
            return isLate(s, newest) ? "Su móvil aún no lo ha recogido. Se pondrá en cuanto tenga internet."
                    : "Lo recoge en menos de un minuto.";
        }
        boolean failed = "failed".equals(newest.status) || "rejected".equals(newest.status);
        if (failed) return VolumeArgs.failedText(newest.result);
        if (justDone(s, newest) && !newest.result.isEmpty()) return newest.result;
        return null;
    }

    /** "Último volumen puesto: timbre 70 %, llamadas 100 %, radio y voz 60 % (hace 5 minutos)." */
    private static String lastPutLine(State s) {
        if (s.rows == null) return null;
        RemoteCloud.Order o = currentOrder(s);
        if (o == null) return "Último volumen puesto: todo al máximo (nunca se ha cambiado).";
        long at = o.updatedAt > 0 ? o.updatedAt : o.createdAt;
        String when = at > 0 ? " (" + FamilyStore.relative(at) + ")" : "";
        return "Último volumen puesto: " + VolumeArgs.describe(current(s)) + when + ".";
    }

    /** The order this card followed, answered done a few minutes ago. */
    private static boolean justDone(State s, RemoteCloud.Order newest) {
        long at = newest.updatedAt > 0 ? newest.updatedAt : newest.createdAt;
        return "done".equals(newest.status) && newest.id.equals(s.watchedId)
                && System.currentTimeMillis() - at < DONE_SHOWN_MS;
    }

    /** Waiting longer than the card follows it: the phone is probably off or without internet. */
    private static boolean isLate(State s, RemoteCloud.Order waiting) {
        long now = System.currentTimeMillis();
        boolean watchOver = waiting.id.equals(s.watchedId) && now >= s.watchUntil;
        return VolumeArgs.isLate(waiting.createdAt, now, watchOver, waiting.id.equals(s.sentId));
    }

    /** Older than his phone accepts: it will be refused, so it has to be sent again. */
    private static boolean tooOld(RemoteCloud.Order waiting) {
        return VolumeArgs.tooOld(waiting.createdAt, System.currentTimeMillis());
    }

    /** An order is on its way and can still be put: then the same levels are not sent twice. */
    private static boolean waitingActive(State s) {
        RemoteCloud.Order w = waitingOrder(s.rows);
        return w != null && !tooOld(w);
    }

    // ------------------------------------------------------------------------------------------
    // Reads and polling

    private static void readIfStale(MainActivity a, State s) {
        RemoteCloud.Creds creds = RemoteCloud.Creds.of(a.store());
        if (creds == null || s.reading || s.sending) return;
        if (s.rows != null && System.currentTimeMillis() - s.readAt < READ_TTL_MS) return;
        s.reading = true;
        RemoteCloud.loadVolumeOrders(creds, s.elderId, (rows, error) -> {
            s.reading = false;
            s.readAt = System.currentTimeMillis();
            s.readError = error;
            if (error == null) s.rows = rows;
            RemoteCloud.Order w = waitingOrder(s.rows);
            if (w != null) watch(s, w.id);
            refresh(s);
        });
    }

    /** Follows a waiting order for 2 minutes from the first time this card sees it. */
    private static void watch(State s, String orderId) {
        if (orderId.equals(s.watchedId)) return;
        s.watchedId = orderId;
        s.watchUntil = System.currentTimeMillis() + WATCH_MS;
        schedulePoll(s);
    }

    private static void schedulePoll(State s) {
        RemoteCloud.MAIN.removeCallbacks(s.poll);
        RemoteCloud.Order w = waitingOrder(s.rows);
        boolean follow = w != null && w.id.equals(s.watchedId) && System.currentTimeMillis() < s.watchUntil;
        if (follow && !paused && liveBox(s.elderId) != null) RemoteCloud.MAIN.postDelayed(s.poll, POLL_MS);
    }

    /** One 3 s tick: re-reads the followed order. The next tick is planned only after the answer. */
    private static void pollOnce(State s) {
        LinearLayout box = liveBox(s.elderId);
        if (box == null || paused || s.polling || s.watchedId == null) return;
        if (System.currentTimeMillis() >= s.watchUntil) {
            refresh(s);
            return;
        }
        RemoteCloud.Creds creds = RemoteCloud.Creds.of(((MainActivity) box.getContext()).store());
        if (creds == null) return;
        s.polling = true;
        String id = s.watchedId;
        RemoteCloud.loadOrder(creds, id, (o, error) -> {
            s.polling = false;
            s.readError = error;
            if (o != null) s.rows = replaced(s.rows, o);
            else if (error == null && id.equals(s.watchedId)) s.watchUntil = 0;
            refresh(s);
            schedulePoll(s);
        });
    }

    /** A copy of rows with o in place of the row with its id, or first when it is not there. */
    private static List<RemoteCloud.Order> replaced(List<RemoteCloud.Order> rows, RemoteCloud.Order o) {
        List<RemoteCloud.Order> out = new ArrayList<>();
        boolean found = false;
        for (RemoteCloud.Order r : rows == null ? new ArrayList<RemoteCloud.Order>() : rows) {
            boolean same = r.id.equals(o.id);
            found |= same;
            out.add(same ? o : r);
        }
        if (!found) out.add(0, o);
        return out;
    }

    // ------------------------------------------------------------------------------------------
    // Sending: cancel any earlier set_volume still pending, then sign and queue the new one

    private static void send(MainActivity a, State s) {
        RemoteCloud.Creds creds = RemoteCloud.Creds.of(a.store());
        String code = RemotePairing.code(a, s.elderId);
        VolumeArgs.Levels levels = shown(s);
        if (creds == null || code == null || s.sending || !VolumeArgs.valid(levels)) return;
        String args = VolumeArgs.format(levels);
        s.sending = true;
        s.sendError = null;
        refresh(s);
        RemoteCloud.loadVolumeOrders(creds, s.elderId, (rows, error) -> {
            if (error != null) {
                finishSend(s, error);
                return;
            }
            s.rows = rows;
            s.readAt = System.currentTimeMillis();
            List<String> pending = new ArrayList<>();
            for (RemoteCloud.Order o : rows) if ("pending".equals(o.status)) pending.add(o.id);
            cancelThenSend(creds, s, code, args, pending, 0, new ArrayList<>());
        });
    }

    /** withdrawn collects the earlier orders really cancelled, to say so if the new one then fails. */
    private static void cancelThenSend(RemoteCloud.Creds creds, State s, String code, String args,
                                       List<String> pending, int index, List<String> withdrawn) {
        if (index >= pending.size()) {
            queue(creds, s, code, args, withdrawn);
            return;
        }
        String id = pending.get(index);
        // false = his phone took it meanwhile: the new order still goes after it and wins.
        RemoteCloud.cancelOrder(creds, id, (cancelled, error) -> {
            if (error != null) {
                finishSend(s, failedAfterWithdraw(s, error, withdrawn));
                return;
            }
            List<String> nowWithdrawn = new ArrayList<>(withdrawn);
            if (Boolean.TRUE.equals(cancelled)) nowWithdrawn.add(id);
            cancelThenSend(creds, s, code, args, pending, index + 1, nowWithdrawn);
        });
    }

    private static void queue(RemoteCloud.Creds creds, State s, String code, String args, List<String> withdrawn) {
        RemoteCloud.sendOrder(creds, s.elderId, code, VolumeArgs.KIND, "", "", args, (id, error) -> {
            if (error != null) {
                finishSend(s, failedAfterWithdraw(s, error, withdrawn));
                return;
            }
            RemoteCloud.Order o = new RemoteCloud.Order();
            o.id = id;
            o.kind = VolumeArgs.KIND;
            o.target = "";
            o.label = "";
            o.status = "pending";
            o.result = "";
            o.args = args;
            o.createdAt = System.currentTimeMillis();
            s.rows = replaced(s.rows, o);
            s.draft = null;
            s.sentId = id;
            finishSend(s, null);
            watch(s, id);
        });
    }

    /**
     * The new order did not go out after earlier ones were cancelled: the card shows them as
     * cancelled (and re-reads at the next build), and the family is told nothing is on its way.
     */
    private static String failedAfterWithdraw(State s, String error, List<String> withdrawn) {
        if (withdrawn.isEmpty()) return error;
        s.rows = cancelledCopy(s.rows, withdrawn);
        s.readAt = 0;
        return error + " El cambio anterior que esperaba también se ha retirado: envíalo otra vez con el botón"
                + " azul.";
    }

    /** A copy of rows where the orders with these ids read as cancelled. */
    private static List<RemoteCloud.Order> cancelledCopy(List<RemoteCloud.Order> rows, List<String> ids) {
        List<RemoteCloud.Order> out = new ArrayList<>();
        if (rows == null) return out;
        for (RemoteCloud.Order r : rows) {
            if (!ids.contains(r.id)) {
                out.add(r);
                continue;
            }
            RemoteCloud.Order c = new RemoteCloud.Order();
            c.id = r.id;
            c.kind = r.kind;
            c.target = r.target;
            c.label = r.label;
            c.status = "cancelled";
            c.result = r.result;
            c.args = r.args;
            c.createdAt = r.createdAt;
            c.updatedAt = r.updatedAt;
            out.add(c);
        }
        return out;
    }

    private static void finishSend(State s, String error) {
        s.sending = false;
        s.sendError = error;
        refresh(s);
    }
}
