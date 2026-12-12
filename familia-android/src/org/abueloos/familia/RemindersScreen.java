package org.abueloos.familia;

import android.app.TimePickerDialog;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** Tab "Medicinas" (iPhone RemindersTab.swift): daily reminders of the selected grandparent. */
final class RemindersScreen {
    private RemindersScreen() {}

    /** Same quick suggestions as the iPhone editor. */
    private static final List<String> SUGGESTIONS = Arrays.asList(
            "Pastilla de la tensión", "Pastilla del azúcar", "Sintrom", "Gotas de los ojos", "Análisis de sangre");

    /** The editor sheet while it is open, so a double tap does not open two. UI state only. */
    private static Ui.Sheet openSheet;

    /** Called when the activity goes away: closes an open editor and frees its guard. */
    static void closeEditor() {
        Ui.Sheet sheet = openSheet;
        openSheet = null;
        if (sheet != null) {
            try {
                sheet.dialog.dismiss();
            } catch (RuntimeException ignored) {
                // the window is already gone
            }
        }
    }

    /** Builds the whole tab for the selected grandparent. Called again on every store change. */
    static View build(MainActivity a) {
        FamilyStore store = a.store();
        Models.Elder e = store.currentElder();
        if (store.elders().isEmpty()) {
            LinearLayout empty = Ui.page(a);
            LinearLayout card = Ui.card(a);
            card.addView(Ui.emptyState(a, R.drawable.ic_pill, "Sin abuelos",
                    "Cuando la nube tenga a algún abuelo, aquí podrás ponerle sus medicinas.", null, null));
            empty.addView(card);
            return Ui.scroll(a, empty);
        }
        boolean live = store.isLive(e);
        List<Models.Reminder> list = store.remindersFor(e.id);
        int taken = 0;
        for (Models.Reminder r : list) if (r.status() == Models.STATUS_TAKEN) taken++;

        LinearLayout page = Ui.page(a);

        // 1. Summary
        if (!list.isEmpty()) {
            LinearLayout card = Ui.card(a);
            LinearLayout row = Ui.row(a);
            View lead;
            if (live) {
                lead = new ProgressRing(a, taken, list.size());
            } else {
                lead = pillBadge(a);
            }
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Ui.dp(a, 52), Ui.dp(a, 52));
            lp.rightMargin = Ui.dp(a, 14);
            row.addView(lead, lp);
            LinearLayout col = Ui.vertical(a);
            col.addView(Ui.title(a, list.size() == 1 ? "1 aviso al día" : list.size() + " avisos al día"));
            TextView sub = Ui.caption(a, live
                    ? taken + " de " + list.size() + " tomas confirmadas en su móvil"
                    : "Cuando su móvil esté conectado verás aquí si las confirma");
            sub.setPadding(0, Ui.dp(a, 2), 0, 0);
            col.addView(sub);
            row.addView(col, Ui.weight1());
            card.addView(row, Ui.matchWrap());
            page.addView(card);
        }

        // 2. List
        if (list.isEmpty()) {
            LinearLayout card = Ui.card(a);
            card.addView(Ui.emptyState(a, R.drawable.ic_pill, "Sin avisos",
                    "Su móvil le avisará a pantalla completa y en voz alta a la hora de cada medicina.", null, null));
            page.addView(card);
        } else {
            page.addView(Ui.sectionHeader(a, "Avisos de " + e.name));
            LinearLayout card = Ui.card(a, 0);
            List<MedTimes.Row> rows = medRows(list);
            for (int i = 0; i < list.size(); i++) {
                if (i > 0) card.addView(Ui.divider(a, 90));
                Models.Reminder r = list.get(i);
                String also = MedTimes.alsoAtCaption(MedTimes.otherTimes(rows, medRow(r)));
                card.addView(reminderRow(a, r, live && !r.isSample, also));
            }
            page.addView(card);
            TextView foot = Ui.footer(a, "Toca un aviso para cambiarlo. Mantén pulsado para quitarlo.");
            LinearLayout.LayoutParams flp = Ui.matchWrap();
            flp.bottomMargin = Ui.dp(a, 12);
            page.addView(foot, flp);
        }

        ScrollView scroll = Ui.scroll(a, page);
        return Ui.withFloatingButton(a, scroll, "Añadir medicina", v -> {
            Models.Reminder r = new Models.Reminder();
            r.elderId = e.id;
            r.timeHm = MedTimes.DEFAULT_TIME;
            r.title = "";
            r.isFastingAlert = false;
            openEditor(a, r, true);
        });
    }

    // ---- Rows --------------------------------------------------------------------------------

    /** The rules' view of reminders (MedTimes). */
    private static List<MedTimes.Row> medRows(List<Models.Reminder> list) {
        List<MedTimes.Row> rows = new ArrayList<>();
        for (Models.Reminder r : list) rows.add(medRow(r));
        return rows;
    }

    private static MedTimes.Row medRow(Models.Reminder r) {
        return new MedTimes.Row(r.id, r.title, r.timeHm);
    }

    /** also: "También a las 14:00 y 21:00" when the same medicine rings at other times, or "". */
    private static View reminderRow(MainActivity a, Models.Reminder r, boolean showStatus, String also) {
        LinearLayout row = Ui.row(a);
        row.setGravity(Gravity.TOP);
        row.setPadding(Ui.dp(a, 16), Ui.dp(a, 12), Ui.dp(a, 16), Ui.dp(a, 12));
        row.setMinimumHeight(Ui.dp(a, 56));

        TextView time = Ui.text(a, r.timeHm, 20, Ui.TEXT, true);
        time.setTypeface(Typeface.DEFAULT_BOLD);
        time.setFontFeatureSettings("tnum");
        row.addView(time, new LinearLayout.LayoutParams(Ui.dp(a, 74), LinearLayout.LayoutParams.WRAP_CONTENT));

        LinearLayout col = Ui.vertical(a);
        TextView title = Ui.text(a, r.title.isEmpty() ? "Sin nombre" : r.title, 16, Ui.TEXT, true);
        col.addView(title);
        if (!also.isEmpty()) {
            TextView alsoView = Ui.caption(a, also);
            alsoView.setPadding(0, Ui.dp(a, 2), 0, 0);
            col.addView(alsoView);
        }
        LinearLayout pills = Ui.row(a);
        int count = 0;
        if (r.isFastingAlert) {
            addPill(a, pills, Ui.pill(a, 0, "En ayunas", Ui.ORANGE), count++);
        }
        if (showStatus) {
            switch (r.status()) {
                case Models.STATUS_TAKEN:
                    addPill(a, pills, Ui.pill(a, R.drawable.ic_check, "Tomada", Ui.CALL_GREEN), count++);
                    break;
                case Models.STATUS_LATE:
                    addPill(a, pills, Ui.pill(a, R.drawable.ic_warning, "Sin confirmar", Ui.DANGER), count++);
                    break;
                default:
                    addPill(a, pills, Ui.pill(a, R.drawable.ic_clock, "Pendiente", Ui.TEXT_SECONDARY), count++);
                    break;
            }
        }
        if (count > 0) {
            LinearLayout.LayoutParams plp = Ui.matchWrap();
            plp.topMargin = Ui.dp(a, 6);
            col.addView(pills, plp);
        }
        row.addView(col, Ui.weight1());

        Bitmap box = a.store().boxPhoto(r);
        if (box != null) {
            ImageView iv = new ImageView(a);
            iv.setImageBitmap(box);
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            iv.setContentDescription("Foto de la caja");
            final float radius = Ui.dp(a, 10);
            iv.setOutlineProvider(new ViewOutlineProvider() {
                @Override
                public void getOutline(View view, Outline outline) {
                    outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), radius);
                }
            });
            iv.setClipToOutline(true);
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(Ui.dp(a, 48), Ui.dp(a, 48));
            ilp.leftMargin = Ui.dp(a, 10);
            row.addView(iv, ilp);
        }

        final String id = r.id;
        final String timeHm = r.timeHm;
        Ui.makePressable(row, v -> {
            Models.Reminder current = a.store().reminder(id);
            if (current != null) openEditor(a, current.copy(), false);
        });
        row.setOnLongClickListener(v -> {
            Ui.confirm(a, "¿Quitar el aviso " + MedTimes.ofTimes(Collections.singletonList(timeHm)) + "?", null, "Quitar",
                    () -> a.store().deleteReminders(Collections.singletonList(id)));
            return true;
        });
        row.setContentDescription(r.timeHm + ", " + r.title + (r.isFastingAlert ? ", en ayunas" : "")
                + (also.isEmpty() ? "" : ", " + also));
        row.setLayoutParams(Ui.matchWrap());
        return row;
    }

    private static void addPill(Context c, LinearLayout pills, View pill, int index) {
        LinearLayout.LayoutParams lp = Ui.wrap();
        if (index > 0) lp.leftMargin = Ui.dp(c, 6);
        pills.addView(pill, lp);
    }

    /** Round green badge with the pill icon (summary when the phone is not connected). */
    private static View pillBadge(Context c) {
        android.widget.FrameLayout f = new android.widget.FrameLayout(c);
        f.setBackground(Ui.oval(Ui.CALL_GREEN));
        ImageView iv = Ui.icon(c, R.drawable.ic_pill, Color.WHITE, 26);
        f.addView(iv, new android.widget.FrameLayout.LayoutParams(Ui.dp(c, 26), Ui.dp(c, 26), Gravity.CENTER));
        return f;
    }

    /** Circular gauge "taken/total" in green (iOS Gauge accessoryCircularCapacity). */
    private static final class ProgressRing extends View {
        private final int done;
        private final int total;
        private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint arc = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint label = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF box = new RectF();

        ProgressRing(Context c, int done, int total) {
            super(c);
            this.done = done;
            this.total = Math.max(total, 1);
            float stroke = Ui.dp(c, 5);
            track.setStyle(Paint.Style.STROKE);
            track.setStrokeWidth(stroke);
            track.setColor(Ui.withAlpha(Ui.CALL_GREEN, 0.18f));
            arc.setStyle(Paint.Style.STROKE);
            arc.setStrokeWidth(stroke);
            arc.setStrokeCap(Paint.Cap.ROUND);
            arc.setColor(Ui.CALL_GREEN);
            label.setColor(Ui.TEXT);
            label.setTypeface(Typeface.DEFAULT_BOLD);
            label.setTextAlign(Paint.Align.CENTER);
            label.setTextSize(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 12,
                    c.getResources().getDisplayMetrics()));
            setContentDescription(done + " de " + total + " tomas confirmadas");
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float half = arc.getStrokeWidth() / 2f;
            box.set(half, half, getWidth() - half, getHeight() - half);
            canvas.drawArc(box, 0, 360, false, track);
            float sweep = 360f * Math.min(done, total) / total;
            if (sweep > 0) canvas.drawArc(box, -90, sweep, false, arc);
            Paint.FontMetrics fm = label.getFontMetrics();
            float y = getHeight() / 2f - (fm.ascent + fm.descent) / 2f;
            canvas.drawText(done + "/" + total, getWidth() / 2f, y, label);
        }
    }

    // ---- Editor ------------------------------------------------------------------------------

    /** Opens the editor on r (already a copy, or a new reminder). Saves through the store. */
    private static void openEditor(MainActivity a, Models.Reminder r, boolean isNew) {
        if (openSheet != null && openSheet.dialog.isShowing()) return;
        FamilyStore store = a.store();
        final String originalTime = r.timeHm;
        // Same as the iPhone, which always saves the picker's "HH:mm": a cloud "--:--" or "9:00"
        // becomes a valid, sortable time.
        r.timeHm = MedTimes.normalize(r.timeHm);

        Ui.Sheet sheet = new Ui.Sheet(a, isNew ? "Nueva medicina" : "Cambiar medicina", "Guardar");
        openSheet = sheet;
        final FamilyStore.Listener[] storeListener = {null};
        sheet.dialog.setOnDismissListener(d -> {
            if (openSheet == sheet) openSheet = null;
            if (storeListener[0] != null) store.removeListener(storeListener[0]);
        });
        LinearLayout body = sheet.body();
        final Bitmap[] picked = {null};

        // Time: a new medicine can take several at once (one row each), an existing one has its own.
        final TimesPicker times = isNew ? new TimesPicker(a, r.isFastingAlert) : null;
        if (times != null) {
            body.addView(Ui.sectionHeader(a, "¿A qué horas?"));
            LinearLayout.LayoutParams tclp = Ui.matchWrap();
            tclp.bottomMargin = 0;
            body.addView(times.card, tclp);
            LinearLayout.LayoutParams tflp = Ui.matchWrap();
            tflp.bottomMargin = Ui.dp(a, 18);
            body.addView(times.footer, tflp);
        } else {
            body.addView(singleTimeCard(a, r));
        }

        // What to take
        LinearLayout titleCard = Ui.card(a, 0);
        EditText field = Ui.textField(a, "¿Qué tiene que tomar?", r.title,
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        field.setSingleLine(false);
        field.setMinLines(1);
        field.setMaxLines(4);
        field.setGravity(Gravity.TOP | Gravity.START);
        titleCard.addView(field);
        titleCard.addView(Ui.divider(a, 16));
        android.widget.HorizontalScrollView chips = Ui.chipRow(a, SUGGESTIONS, null, s -> {
            field.setText(s);
            field.setSelection(field.getText().length());
        });
        chips.setPadding(Ui.dp(a, 16), Ui.dp(a, 10), Ui.dp(a, 8), Ui.dp(a, 10));
        chips.setClipToPadding(false);
        titleCard.addView(chips);
        LinearLayout.LayoutParams tlp = Ui.matchWrap();
        tlp.bottomMargin = 0;
        body.addView(titleCard, tlp);
        body.addView(footerWithGap(a, "Escríbelo como se lo dirías tú: «la pastilla de la caja azul». Su móvil se lo leerá en voz alta."));

        // Fasting
        LinearLayout fastCard = Ui.card(a, 0);
        TextView fastFooter = Ui.footer(a, fastingFooter(r.isFastingAlert));
        fastCard.addView(Ui.switchRow(a, 0, Ui.ORANGE, "Es en ayunas", null, r.isFastingAlert, (btn, on) -> {
            r.isFastingAlert = on;
            fastFooter.setText(fastingFooter(on));
            if (times != null) times.setFasting(on);
        }));
        LinearLayout.LayoutParams flp = Ui.matchWrap();
        flp.bottomMargin = 0;
        body.addView(fastCard, flp);
        LinearLayout.LayoutParams fflp = Ui.matchWrap();
        fflp.bottomMargin = Ui.dp(a, 18);
        body.addView(fastFooter, fflp);

        // Aids (optional): photo of the box. No voice note on Android (no microphone permission).
        body.addView(Ui.sectionHeader(a, "Ayudas (opcional)"));
        LinearLayout aidsCard = Ui.card(a, 0);
        LinearLayout photoRow = Ui.row(a);
        photoRow.setPadding(Ui.dp(a, 16), Ui.dp(a, 10), Ui.dp(a, 16), Ui.dp(a, 10));
        photoRow.setMinimumHeight(Ui.dp(a, 52));
        LinearLayout.LayoutParams pilp = new LinearLayout.LayoutParams(Ui.dp(a, 22), Ui.dp(a, 22));
        pilp.rightMargin = Ui.dp(a, 12);
        photoRow.addView(Ui.icon(a, R.drawable.ic_pill, Ui.ACCENT, 22), pilp);
        TextView photoLabel = Ui.text(a, "", 16, Ui.ACCENT, false);
        photoRow.addView(photoLabel, Ui.weight1());
        ImageView thumb = new ImageView(a);
        thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
        final float thumbRadius = Ui.dp(a, 8);
        thumb.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), thumbRadius);
            }
        });
        thumb.setClipToOutline(true);
        LinearLayout.LayoutParams thlp = new LinearLayout.LayoutParams(Ui.dp(a, 40), Ui.dp(a, 40));
        thlp.leftMargin = Ui.dp(a, 10);
        photoRow.addView(thumb, thlp);
        // Where the box photo is (sent, sending, only here) and what can be done with it.
        LinearLayout photoStatus = Ui.vertical(a);
        photoStatus.setPadding(Ui.dp(a, 16), 0, Ui.dp(a, 16), Ui.dp(a, 12));
        TextView photoNote = Ui.caption(a, "");
        photoStatus.addView(photoNote, Ui.matchWrap());
        LinearLayout photoButtons = Ui.row(a);
        PhotoOutbox outbox = PhotoOutbox.get(a);
        TextView sendButton = Ui.secondaryButton(a, "Mandarla a su móvil", Ui.PHOTOS_BLUE,
                v -> outbox.sendLocalOne(store, PhotoRules.KIND_REMINDERS, r.id, r.elderId));
        TextView retryButton = Ui.secondaryButton(a, "Reintentar", Ui.PHOTOS_BLUE,
                v -> outbox.retryRow(store, PhotoRules.KIND_REMINDERS, r.id));
        TextView removePhotoButton = Ui.secondaryButton(a, "Quitar foto", Ui.DANGER, null);
        for (TextView b : new TextView[]{sendButton, retryButton, removePhotoButton}) {
            LinearLayout.LayoutParams pblp = Ui.wrap();
            pblp.rightMargin = Ui.dp(a, 8);
            photoButtons.addView(b, pblp);
        }
        LinearLayout.LayoutParams pbrlp = Ui.matchWrap();
        pbrlp.topMargin = Ui.dp(a, 8);
        photoStatus.addView(photoButtons, pbrlp);
        Runnable refreshPhoto = () -> {
            Models.Reminder live = store.reminder(r.id);
            Models.Reminder shown = live != null ? live : r;
            Bitmap img = picked[0] != null ? picked[0] : store.boxPhoto(shown);
            boolean has = img != null || shown.hasBoxPhoto;
            photoLabel.setText(has ? "Cambiar foto de la caja" : "Foto de la caja");
            photoRow.setContentDescription(has ? "Cambiar foto de la caja" : "Elegir foto de la caja");
            thumb.setImageBitmap(img);
            thumb.setVisibility(img != null ? View.VISIBLE : View.GONE);
            PhotoOutbox.Note note = outbox.note(store, PhotoRules.KIND_REMINDERS, r.id, r.elderId,
                    shown.hasBoxPhoto, shown.photoObject, picked[0] != null);
            boolean anyPhoto = picked[0] != null || shown.hasBoxPhoto || !shown.photoObject.isEmpty();
            photoStatus.setVisibility(anyPhoto && note != null ? View.VISIBLE : View.GONE);
            photoNote.setText(note == null ? "" : note.text);
            sendButton.setVisibility(note != null && note.offerSend ? View.VISIBLE : View.GONE);
            retryButton.setVisibility(note != null && note.offerRetry ? View.VISIBLE : View.GONE);
        };
        Ui.makePressable(photoRow, v -> a.pickImage(img -> {
            if (!sheet.dialog.isShowing() || img == null) return;
            if (PhotoEncoder.isBlank(img)) {
                a.onToast("Esta foto está casi negra. Su móvil no la enseñaría.", FamilyStore.TOAST_WARNING);
                return;
            }
            picked[0] = img;
            refreshPhoto.run();
        }));
        removePhotoButton.setOnClickListener(v -> Ui.confirm(a, "¿Quitar la foto de la caja?",
                "Su móvil dejará de enseñarla.", "Quitar", () -> {
                    if (store.reminder(r.id) != null) store.removePhoto(PhotoRules.KIND_REMINDERS, r.id);
                    // The editor's copy too, or saving would bring the old photo back here.
                    picked[0] = null;
                    r.hasBoxPhoto = false;
                    r.photoObject = "";
                    refreshPhoto.run();
                }));
        refreshPhoto.run();
        storeListener[0] = refreshPhoto::run;
        store.addListener(storeListener[0]);
        aidsCard.addView(photoRow, Ui.matchWrap());
        aidsCard.addView(photoStatus, Ui.matchWrap());
        LinearLayout.LayoutParams alp = Ui.matchWrap();
        alp.bottomMargin = 0;
        body.addView(aidsCard, alp);
        body.addView(footerWithGap(a, "La foto de la caja se envía a su móvil y sale cuando toca tomarla."));

        // Copy (the same medicine at one more time of the day)
        if (!isNew) {
            LinearLayout copyCard = Ui.card(a, 0);
            copyCard.addView(Ui.listRow(a, Ui.icon(a, R.drawable.ic_add, Ui.ACCENT, 22), "Copiar a otra hora", null,
                    Ui.chevron(a), v -> copyToOtherTime(a, sheet, r, field.getText().toString().trim(), picked[0])));
            LinearLayout.LayoutParams cclp = Ui.matchWrap();
            cclp.bottomMargin = 0;
            body.addView(copyCard, cclp);
            body.addView(footerWithGap(a, "Crea otro aviso igual (nombre y foto de la caja) a la hora que elijas, "
                    + "para que suene varias veces al día."));
        }

        // Delete
        if (!isNew) {
            body.addView(Ui.destructiveRow(a, "Quitar este aviso", v ->
                    Ui.confirm(a, "¿Quitar el aviso " + MedTimes.ofTimes(Collections.singletonList(originalTime)) + "?",
                            null, "Quitar", () -> {
                        store.deleteReminders(Collections.singletonList(r.id));
                        sheet.dismiss();
                    })));
        }

        Runnable validate = () -> sheet.setConfirmEnabled(!field.getText().toString().trim().isEmpty());
        field.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int st, int c, int af) {}
            @Override public void onTextChanged(CharSequence s, int st, int b, int c) {}
            @Override public void afterTextChanged(Editable s) { validate.run(); }
        });
        validate.run();

        sheet.setOnConfirm(() -> {
            String title = field.getText().toString().trim();
            if (title.isEmpty()) return;
            List<MedTimes.Row> rows = medRows(store.remindersFor(r.elderId));
            if (times != null) {
                List<String> chosen = times.chosen();
                String problem = MedTimes.saveProblem(rows, title, chosen, r.isFastingAlert, null);
                if (problem != null) {
                    Ui.alert(a, "No se puede guardar", problem);
                    return;
                }
                r.title = title;
                List<Models.Reminder> fresh = new ArrayList<>();
                for (String t : MedTimes.sortedUnique(chosen)) fresh.add(r.newRowAt(t));
                store.addReminders(fresh, picked[0]);
            } else {
                r.timeHm = MedTimes.normalize(r.timeHm);
                String problem = MedTimes.editProblem(rows, r.id, title, r.timeHm, r.isFastingAlert);
                if (problem != null) {
                    Ui.alert(a, "No se puede guardar", problem);
                    return;
                }
                r.title = title;
                store.saveReminder(r, picked[0]);
            }
            sheet.dismiss();
        });
        sheet.show();
    }

    private static String fastingFooter(boolean on) {
        return on
                ? "Su móvil le dirá «HOY NO DESAYUNES» todas las mañanas mientras este aviso exista. Quítalo después del análisis."
                : "Para análisis: su móvil le dirá «No desayunes».";
    }

    private static TextView footerWithGap(Context c, String s) {
        TextView t = Ui.footer(c, s);
        LinearLayout.LayoutParams lp = Ui.matchWrap();
        lp.bottomMargin = Ui.dp(c, 18);
        t.setLayoutParams(lp);
        return t;
    }

    /** The time of an existing reminder: big, tappable, with «Cambiar la hora». */
    private static View singleTimeCard(MainActivity a, Models.Reminder r) {
        LinearLayout timeCard = Ui.card(a);
        timeCard.setGravity(Gravity.CENTER_HORIZONTAL);
        TextView timeLabel = Ui.caption(a, "Hora del aviso");
        timeLabel.setGravity(Gravity.CENTER);
        timeCard.addView(timeLabel, Ui.matchWrap());
        TextView timeView = Ui.text(a, r.timeHm, 44, Ui.TEXT, true);
        timeView.setTypeface(Typeface.DEFAULT_BOLD);
        timeView.setFontFeatureSettings("tnum");
        timeView.setGravity(Gravity.CENTER);
        timeView.setPadding(Ui.dp(a, 16), Ui.dp(a, 4), Ui.dp(a, 16), Ui.dp(a, 4));
        View.OnClickListener pickTime = v -> {
            int[] hm = MedTimes.parse(r.timeHm);
            TimePickerDialog tp = new TimePickerDialog(a, (picker, h, m) -> {
                r.timeHm = MedTimes.format(h, m);
                timeView.setText(r.timeHm);
            }, hm[0], hm[1], true);
            tp.show();
        };
        Ui.makePressable(timeView, pickTime);
        timeView.setContentDescription("Hora del aviso, toca para cambiarla");
        timeCard.addView(timeView, Ui.wrap());
        LinearLayout.LayoutParams blp = Ui.wrap();
        blp.topMargin = Ui.dp(a, 6);
        timeCard.addView(Ui.secondaryButton(a, "Cambiar la hora", Ui.ACCENT, pickTime), blp);
        return timeCard;
    }

    /**
     * «Copiar a otra hora»: saves the editor's changes to this reminder (when there are any), then
     * adds the same medicine at the picked time as a new row with its own copy of the box photo.
     */
    private static void copyToOtherTime(MainActivity a, Ui.Sheet sheet, Models.Reminder r, String title,
                                        Bitmap picked) {
        FamilyStore store = a.store();
        r.timeHm = MedTimes.normalize(r.timeHm);
        List<MedTimes.Row> rows = medRows(store.remindersFor(r.elderId));
        String problem = MedTimes.editProblem(rows, r.id, title, r.timeHm, r.isFastingAlert);
        if (problem == null && r.isFastingAlert) problem = MedTimes.copyProblem(rows, title, r.timeHm, true);
        if (problem != null) {
            Ui.alert(a, "No se puede copiar", problem);
            return;
        }
        List<MedTimes.Row> after = MedTimes.withRow(rows, new MedTimes.Row(r.id, title, r.timeHm));
        List<String> taken = new ArrayList<>();
        for (MedTimes.Row row : after) if (MedTimes.sameMedicine(row.title, title)) taken.add(row.timeHm);
        int[] hm = MedTimes.parse(MedTimes.suggestedExtraTime(taken));
        new TimePickerDialog(a, (picker, h, m) -> {
            if (!sheet.dialog.isShowing()) return;
            String time = MedTimes.format(h, m);
            // Again here, on the list as it is now (a refresh may have changed it while the picker
            // was open): the editor's own fields are what gets saved with the copy.
            List<MedTimes.Row> now = medRows(store.remindersFor(r.elderId));
            String clash = MedTimes.editProblem(now, r.id, title, MedTimes.normalize(r.timeHm), r.isFastingAlert);
            if (clash == null) {
                List<MedTimes.Row> withEdit = MedTimes.withRow(now, new MedTimes.Row(r.id, title, r.timeHm));
                clash = MedTimes.copyProblem(withEdit, title, time, r.isFastingAlert);
            }
            if (clash != null) {
                Ui.alert(a, "No se puede copiar", clash);
                return;
            }
            r.title = title;
            Models.Reminder stored = store.reminder(r.id);
            if (stored == null || picked != null || !sameFields(stored, r)) store.saveReminder(r, picked);
            Models.Reminder source = store.reminder(r.id) != null ? store.reminder(r.id) : r;
            Bitmap photo = picked != null ? picked : store.boxPhoto(source);
            store.addReminders(Collections.singletonList(source.newRowAt(time)), photo);
            sheet.dismiss();
            if (photo == null && (source.hasBoxPhoto || !source.photoObject.isEmpty())) {
                Ui.alert(a, "Copiado sin la foto de la caja",
                        "La foto aún no ha llegado a este móvil. Ponla en el aviso "
                                + MedTimes.ofTimes(Collections.singletonList(time)) + " si quieres.");
            }
        }, hm[0], hm[1], true).show();
    }

    private static boolean sameFields(Models.Reminder a, Models.Reminder b) {
        return a.title.equals(b.title) && MedTimes.normalize(a.timeHm).equals(MedTimes.normalize(b.timeHm))
                && a.isFastingAlert == b.isFastingAlert;
    }

    /**
     * «¿A qué horas?» of a new medicine: the meals of MedTimes.MEALS (tap to choose, «Cambiar» for
     * another time) and up to MedTimes.MAX_TIMES in all with «Añadir otra hora». UI state only.
     */
    private static final class TimesPicker {
        private static final class Choice {
            final String label;
            final boolean extra;
            String timeHm;
            boolean selected;

            Choice(String label, String timeHm, boolean selected, boolean extra) {
                this.label = label;
                this.timeHm = timeHm;
                this.selected = selected;
                this.extra = extra;
            }
        }

        /** The first meal (Desayuno) starts chosen, like the single 09:00 of before. */
        private static final int PRESELECTED_MEAL = 0;
        private static final int ROW_MIN_HEIGHT_DP = 60;
        private static final int MARK_DP = 28;

        final LinearLayout card;
        final TextView footer;
        private final MainActivity a;
        private final List<Choice> choices = new ArrayList<>();
        private boolean fasting;

        TimesPicker(MainActivity a, boolean fasting) {
            this.a = a;
            this.fasting = fasting;
            for (int i = 0; i < MedTimes.MEALS.size(); i++) {
                MedTimes.Meal m = MedTimes.MEALS.get(i);
                choices.add(new Choice(m.label, m.timeHm, i == PRESELECTED_MEAL, false));
            }
            card = Ui.card(a, 0);
            footer = Ui.footer(a, "");
            render();
        }

        /** The chosen times, as the family set them (repeats included: saveProblem tells them). */
        List<String> chosen() {
            List<String> out = new ArrayList<>();
            for (Choice c : choices) if (c.selected) out.add(c.timeHm);
            return out;
        }

        void setFasting(boolean on) {
            fasting = on;
            render();
        }

        private void render() {
            card.removeAllViews();
            for (int i = 0; i < choices.size(); i++) {
                if (i > 0) card.addView(Ui.divider(a, 58));
                card.addView(choiceRow(choices.get(i)), Ui.matchWrap());
            }
            card.addView(Ui.divider(a, 16));
            LinearLayout add = Ui.linkButton(a, R.drawable.ic_add, "Añadir otra hora", Ui.ACCENT, v -> addExtra());
            add.setPadding(Ui.dp(a, 16), Ui.dp(a, 12), Ui.dp(a, 16), Ui.dp(a, 12));
            add.setMinimumHeight(Ui.dp(a, ROW_MIN_HEIGHT_DP));
            Ui.setEnabled(add, MedTimes.canAddTime(chosen().size(), fasting));
            card.addView(add, Ui.matchWrap());
            footer.setText(footerText());
        }

        private String footerText() {
            List<String> chosen = chosen();
            if (fasting) return "En ayunas: elige una sola hora, la del análisis.";
            if (chosen.isEmpty()) return "Elige al menos una hora.";
            String when = "Su móvil le avisará " + MedTimes.atTimes(chosen) + ".";
            if (chosen.size() == 1) return when;
            String each = " Se crea un aviso por cada hora y cada toma se confirma por separado.";
            return chosen.size() >= MedTimes.MAX_TIMES
                    ? when + each + " Como mucho " + MedTimes.MAX_TIMES + " horas."
                    : when + each;
        }

        private View choiceRow(Choice c) {
            LinearLayout row = Ui.row(a);
            row.setPadding(Ui.dp(a, 16), Ui.dp(a, 10), Ui.dp(a, 12), Ui.dp(a, 10));
            row.setMinimumHeight(Ui.dp(a, ROW_MIN_HEIGHT_DP));

            android.widget.FrameLayout mark = new android.widget.FrameLayout(a);
            if (c.selected) {
                mark.setBackground(Ui.oval(Ui.CALL_GREEN));
                mark.addView(Ui.icon(a, R.drawable.ic_check, Color.WHITE, 18),
                        new android.widget.FrameLayout.LayoutParams(Ui.dp(a, 18), Ui.dp(a, 18), Gravity.CENTER));
            } else {
                mark.setBackground(Ui.roundedStroke(Ui.CARD_BG, Ui.TEXT_TERTIARY, Ui.dp(a, 2), Ui.dp(a, MARK_DP / 2f)));
            }
            LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(Ui.dp(a, MARK_DP), Ui.dp(a, MARK_DP));
            mlp.rightMargin = Ui.dp(a, 14);
            row.addView(mark, mlp);

            row.addView(Ui.text(a, c.label, 16, Ui.TEXT, true), Ui.weight1());
            TextView time = Ui.text(a, c.timeHm, 22, c.selected ? Ui.TEXT : Ui.TEXT_TERTIARY, true);
            time.setTypeface(Typeface.DEFAULT_BOLD);
            time.setFontFeatureSettings("tnum");
            LinearLayout.LayoutParams tlp = Ui.wrap();
            tlp.rightMargin = Ui.dp(a, 10);
            row.addView(time, tlp);
            TextView change = Ui.secondaryButton(a, "Cambiar", Ui.ACCENT, v -> pickTime(c));
            change.setContentDescription("Cambiar la hora de " + c.label + ", " + c.timeHm);
            row.addView(change, Ui.wrap());
            if (c.extra) {
                ImageView remove = Ui.icon(a, R.drawable.ic_close, Ui.DANGER, 22);
                remove.setScaleType(ImageView.ScaleType.CENTER);
                remove.setContentDescription("Quitar la hora " + c.timeHm);
                Ui.makePressable(remove, v -> {
                    choices.remove(c);
                    render();
                });
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(Ui.dp(a, 44), Ui.dp(a, 44));
                rlp.leftMargin = Ui.dp(a, 4);
                row.addView(remove, rlp);
                Ui.makePressable(row, v -> pickTime(c));
            } else {
                Ui.makePressable(row, v -> toggle(c));
            }
            row.setContentDescription(c.label + ", " + c.timeHm + (c.selected ? ", elegida" : ", sin elegir"));
            return row;
        }

        private void toggle(Choice c) {
            if (!c.selected && !MedTimes.canAddTime(chosen().size(), fasting)) {
                Ui.alert(a, "No caben más horas", limitText());
                return;
            }
            c.selected = !c.selected;
            render();
        }

        private void pickTime(Choice c) {
            int[] hm = MedTimes.parse(c.timeHm);
            new TimePickerDialog(a, (picker, h, m) -> {
                c.timeHm = MedTimes.format(h, m);
                if (!c.selected && MedTimes.canAddTime(chosen().size(), fasting)) c.selected = true;
                render();
            }, hm[0], hm[1], true).show();
        }

        private void addExtra() {
            if (!MedTimes.canAddTime(chosen().size(), fasting)) {
                Ui.alert(a, "No caben más horas", limitText());
                return;
            }
            int[] hm = MedTimes.parse(MedTimes.suggestedExtraTime(chosen()));
            new TimePickerDialog(a, (picker, h, m) -> {
                String t = MedTimes.format(h, m);
                if (MedTimes.sortedUnique(chosen()).contains(t)) {
                    Ui.alert(a, "Esa hora ya está", "Ya avisa " + MedTimes.atTimes(Collections.singletonList(t)) + ".");
                    return;
                }
                if (!MedTimes.canAddTime(chosen().size(), fasting)) return;
                choices.add(new Choice("Otra hora", t, true, true));
                render();
            }, hm[0], hm[1], true).show();
        }

        private String limitText() {
            return fasting
                    ? "Un aviso en ayunas lleva una sola hora: la del análisis."
                    : "Como mucho " + MedTimes.MAX_TIMES + " horas por medicina.";
        }
    }
}
