package org.abueloos.familia;

import android.app.DatePickerDialog;
import android.app.TimePickerDialog;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.Arrays;
import java.util.List;

/**
 * The editor sheet of one agenda event (design §5 and §7). It checks the text rule of
 * docs/AGENDA.md §5 before saving; AgendaStore signs the row with her pairing code and sends it.
 */
final class AgendaEditor {
    private AgendaEditor() {}

    private static final List<String> SUGGESTIONS = Arrays.asList(
            "Médico de cabecera", "Cumpleaños de Pilar", "Viene Paco a verte", "Peluquería", "Análisis de sangre");
    private static final List<String> REPEAT_LABELS = Arrays.asList("No", "Cada semana", "Cada año");
    private static final List<String> REPEAT_VALUES = Arrays.asList(
            AgendaRules.REPEAT_NONE, AgendaRules.REPEAT_WEEKLY, AgendaRules.REPEAT_YEARLY);
    private static final String DEFAULT_TIME = "10:00";

    /** The editor sheet while it is open, so a double tap does not open two. UI state only. */
    private static Ui.Sheet openSheet;

    static void close() {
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

    static void openNew(MainActivity a, String elderId) {
        // ID2: every new event id is bound to its elder (014's elder_events_id_ok).
        AgendaRules.Row r = new AgendaRules.Row(AgendaRules.bindId(elderId, Models.newId()), elderId, "", "",
                LocalDate.now().toString(), DEFAULT_TIME,
                AgendaRules.REPEAT_NONE, true, true, AgendaRules.DEFAULT_LEAD, "", 0);
        open(a, r, true);
    }

    static void openExisting(MainActivity a, String id) {
        AgendaStore agenda = a.store().agenda();
        if (agenda.tombState(id) != AgendaRules.TOMB_HIDDEN && agenda.cloudRow(id) == null && !agenda.isHeld(id)) {
            openTombstone(a, id);
            return;
        }
        AgendaRules.Row r = agenda.editableRow(id);
        if (r != null) open(a, r, false);
    }

    /**
     * A listed tombstone (F2, F6): never editable. Says what this app knows and offers only «Borrar de
     * su agenda», which signs the deletion again (G9).
     */
    private static void openTombstone(MainActivity a, String id) {
        if (openSheet != null && openSheet.dialog.isShowing()) return;
        AgendaStore agenda = a.store().agenda();
        int state = agenda.tombState(id);
        AgendaRules.Row tomb = agenda.tombRow(id);
        if (tomb == null || !AgendaRules.tombListed(state)) return;
        Ui.Sheet sheet = new Ui.Sheet(a, "Cita quitada", null);
        openSheet = sheet;
        sheet.dialog.setOnDismissListener(x -> {
            if (openSheet == sheet) openSheet = null;
        });
        LinearLayout body = sheet.body();
        String[] words = AgendaRules.tombSheet(state, agenda.tombRefusedHere(id));
        AgendaRules.Pill pill = AgendaRules.tombPill(state);
        LinearLayout card = Ui.tintedCard(a, pill.tone == AgendaRules.TONE_BAD ? Ui.DANGER : Ui.ORANGE);
        card.addView(Ui.cardHeader(a, words[0].isEmpty() ? pill.text : words[0], words[1], R.drawable.ic_warning,
                pill.tone == AgendaRules.TONE_BAD ? Ui.DANGER : Ui.ORANGE));
        body.addView(card);
        Models.Elder elder = a.store().elder(tomb.elderId);
        if (elder != null) {
            for (AgendaStore.Item it : agenda.itemsFor(elder, System.currentTimeMillis())) {
                if (it.row.id.equals(id) && !it.dateLine.isEmpty()) body.addView(Ui.footer(a, it.dateLine), gap(a, 12));
            }
        }
        body.addView(Ui.destructiveRow(a, "Borrar de su agenda", v -> Ui.confirm(a,
                AgendaRules.deleteQuestion("", tomb.title), null, "Borrar", () -> {
                    String why = agenda.delete(id);
                    if (why != null) a.store().showToast(why, FamilyStore.TOAST_WARNING);
                    sheet.dismiss();
                })));
        sheet.show();
    }

    /** The form's state; a Row is built from it only when saving. */
    private static final class Draft {
        String date;
        String time;
        boolean allDay;
        String repeat;
        boolean dayBefore;
        boolean sameDay;
        int lead;
    }

    private static void open(MainActivity a, AgendaRules.Row start, boolean isNew) {
        if (openSheet != null && openSheet.dialog.isShowing()) return;
        AgendaStore agenda = a.store().agenda();
        boolean heldHere = agenda.isHeld(start.id);
        Draft d = new Draft();
        d.date = start.date;
        d.allDay = start.allDay();
        d.time = start.allDay() ? DEFAULT_TIME : start.time;
        d.repeat = REPEAT_VALUES.contains(start.repeat) ? start.repeat : AgendaRules.REPEAT_NONE;
        d.dayBefore = start.dayBefore;
        d.sameDay = start.sameDay;
        d.lead = start.lead;
        try {
            LocalDate.parse(d.date);
        } catch (RuntimeException e) {
            d.date = LocalDate.now().toString();
        }

        Ui.Sheet sheet = new Ui.Sheet(a, isNew ? "Nueva cita" : "Cambiar cita", "Guardar");
        openSheet = sheet;
        sheet.dialog.setOnDismissListener(x -> {
            if (openSheet == sheet) openSheet = null;
        });
        LinearLayout body = sheet.body();

        if (heldHere) body.addView(heldCard(a, sheet, start.id));
        AgendaRules.Row inCloud = isNew ? null : agenda.cloudRow(start.id);
        int trust = isNew ? AgendaRules.TRUST_UNKNOWN : agenda.trust(start.id);
        if (!isNew && !heldHere && trust == AgendaRules.TRUST_TAMPERED) {
            body.addView(tamperedCard(a, AgendaRules.tamperedEditorWords(agenda.hasFamilyVersion(start.id),
                    agenda.oldCodeHere(start.elderId), inCloud, LocalDate.now())));
        } else if (!isNew && !heldHere && trust == AgendaRules.TRUST_OLDER) {
            AgendaRules.Row last = agenda.lastVerified(start.id);
            body.addView(tamperedCard(a, new String[]{AgendaRules.OLDER_TEXT, AgendaRules.OLDER_EDIT_TEXT
                    + (last == null ? "" : " " + AgendaRules.lastKnown(last, LocalDate.now()))}));
        } else if (!isNew && !heldHere && trust == AgendaRules.TRUST_CAME_BACK) {
            body.addView(tamperedCard(a, new String[]{AgendaRules.CAME_BACK_TEXT, AgendaRules.CAME_BACK_EDIT_TEXT}));
        }

        // What and where
        LinearLayout textCard = Ui.card(a, 0);
        EditText title = Ui.textField(a, "Qué es (p. ej. Médico de cabecera)", start.title,
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        title.setFilters(new InputFilter[]{new InputFilter.LengthFilter(AgendaRules.TITLE_MAX * 2)});
        textCard.addView(title);
        // The title's own counter, right under it (it was under «Dónde» and read as the place's).
        TextView counter = Ui.caption(a, "");
        counter.setPadding(Ui.dp(a, 16), 0, Ui.dp(a, 16), Ui.dp(a, 8));
        textCard.addView(counter);
        textCard.addView(Ui.divider(a, 16));
        HorizontalScrollView chips = Ui.chipRow(a, SUGGESTIONS, null, s -> {
            title.setText(s);
            title.setSelection(title.getText().length());
        });
        chips.setPadding(Ui.dp(a, 16), Ui.dp(a, 10), Ui.dp(a, 8), Ui.dp(a, 10));
        chips.setClipToPadding(false);
        textCard.addView(chips);
        textCard.addView(Ui.divider(a, 16));
        EditText place = Ui.textField(a, "Dónde (opcional, p. ej. Centro de salud)", start.place,
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        place.setFilters(new InputFilter[]{new InputFilter.LengthFilter(AgendaRules.PLACE_MAX * 2)});
        textCard.addView(place);
        LinearLayout.LayoutParams tlp = Ui.matchWrap();
        tlp.bottomMargin = 0;
        body.addView(textCard, tlp);
        TextView problem = Ui.text(a, "", 14, Ui.DANGER, false);
        problem.setPadding(Ui.dp(a, 16), Ui.dp(a, 4), Ui.dp(a, 16), 0);
        body.addView(problem, gap(a, 14));

        // When
        LinearLayout whenCard = Ui.card(a, 0);
        TextView dayValue = Ui.text(a, "", 16, Ui.ACCENT, true);
        whenCard.addView(valueRow(a, "Día", dayValue, v -> pickDate(a, d, sheet)));
        whenCard.addView(Ui.divider(a, 16));
        TextView timeValue = Ui.text(a, "", 16, Ui.ACCENT, true);
        View timeRow = valueRow(a, "Hora", timeValue, v -> pickTime(a, d, sheet));
        whenCard.addView(Ui.switchRow(a, 0, 0, "Todo el día", null, d.allDay, (b, on) -> {
            d.allDay = on;
            refresh(sheet);
        }));
        whenCard.addView(Ui.divider(a, 16));
        whenCard.addView(timeRow);
        body.addView(whenCard);

        // Repeats
        body.addView(Ui.sectionHeader(a, "Se repite"));
        LinearLayout repeatBox = Ui.vertical(a);
        body.addView(repeatBox, gap(a, 14));

        // Notices
        body.addView(Ui.sectionHeader(a, "Avisarle"));
        LinearLayout noticeCard = Ui.card(a, 0);
        noticeCard.addView(Ui.switchRow(a, R.drawable.ic_moon, Ui.QUIET, "La tarde antes, a las 20:00", null, d.dayBefore,
                (b, on) -> {
                    d.dayBefore = on;
                    refresh(sheet);
                }));
        noticeCard.addView(Ui.divider(a, 16));
        noticeCard.addView(Ui.switchRow(a, R.drawable.ic_bell, Ui.PHOTOS_BLUE, "El mismo día", null, d.sameDay, (b, on) -> {
            d.sameDay = on;
            refresh(sheet);
        }));
        LinearLayout leadBox = Ui.vertical(a);
        leadBox.setPadding(Ui.dp(a, 16), 0, 0, Ui.dp(a, 12));
        noticeCard.addView(leadBox, Ui.matchWrap());
        LinearLayout.LayoutParams nlp = Ui.matchWrap();
        nlp.bottomMargin = 0;
        body.addView(noticeCard, nlp);
        TextView preview = Ui.footer(a, "");
        body.addView(preview, gap(a, 18));

        if (!isNew) {
            body.addView(Ui.destructiveRow(a, "Borrar de la agenda", v -> Ui.confirm(a,
                    AgendaRules.deleteQuestion(start.title, inCloud == null ? "" : inCloud.title),
                    null, "Borrar", () -> {
                        String why = agenda.delete(start.id);
                        if (why != null) a.store().showToast(why, FamilyStore.TOAST_WARNING);
                        sheet.dismiss();
                    })));
        }

        // Everything that depends on the form's state, redrawn after each change.
        Runnable redraw = () -> {
            dayValue.setText(AgendaRules.dayLabel(LocalDate.parse(d.date), LocalDate.now()));
            timeValue.setText(d.time);
            timeRow.setVisibility(d.allDay ? View.GONE : View.VISIBLE);
            repeatBox.removeAllViews();
            repeatBox.addView(Ui.chipRow(a, REPEAT_LABELS, REPEAT_LABELS.get(REPEAT_VALUES.indexOf(d.repeat)), s -> {
                d.repeat = REPEAT_VALUES.get(REPEAT_LABELS.indexOf(s));
                refresh(sheet);
            }));
            leadBox.removeAllViews();
            if (d.sameDay && d.allDay) {
                leadBox.addView(Ui.caption(a, "Si es de todo el día, a las 10:00."));
            } else if (d.sameDay) {
                List<String> leads = new java.util.ArrayList<>();
                for (int l : AgendaRules.LEADS) leads.add(AgendaRules.leadLabel(l));
                leadBox.addView(Ui.chipRow(a, leads, AgendaRules.leadLabel(d.lead), s -> {
                    d.lead = AgendaRules.LEADS[leads.indexOf(s)];
                    refresh(sheet);
                }));
            }
            preview.setText(previewText(d, isNew ? null : start.sched()));
            String t = AgendaRules.cleanInput(title.getText().toString());
            counter.setText(t.codePointCount(0, t.length()) + " de " + AgendaRules.TITLE_MAX + " letras");
            String[] p = AgendaRules.eventProblem(t, AgendaRules.cleanInput(place.getText().toString()));
            problem.setText(t.isEmpty() || p == null ? "" : AgendaRules.problemText(p));
            problem.setVisibility(problem.getText().length() == 0 ? View.GONE : View.VISIBLE);
            sheet.setConfirmEnabled(!t.isEmpty() && p == null);
        };
        sheet.body().setTag(redraw);
        TextWatcher watcher = new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int st, int c, int af) {}
            @Override public void onTextChanged(CharSequence s, int st, int b, int c) {}
            @Override public void afterTextChanged(Editable s) { redraw.run(); }
        };
        title.addTextChangedListener(watcher);
        place.addTextChangedListener(watcher);
        redraw.run();

        sheet.setOnConfirm(() -> {
            String t = AgendaRules.cleanInput(title.getText().toString());
            String pl = AgendaRules.cleanInput(place.getText().toString());
            String[] p = AgendaRules.eventProblem(t, pl);
            if (p != null) {
                Ui.alert(a, "Revisa el texto", AgendaRules.problemText(p));
                return;
            }
            boolean dateMoved = isNew || !d.date.equals(start.date) || !d.repeat.equals(start.repeat);
            if (dateMoved && AgendaRules.REPEAT_NONE.equals(d.repeat) && LocalDate.parse(d.date).isBefore(LocalDate.now())) {
                Ui.alert(a, "Revisa el día", "Para algo que no se repite, elige hoy o un día que venga.");
                return;
            }
            if (isNew && agenda.activeCount(start.elderId) >= AgendaRules.MAX_ACTIVE) {
                Ui.alert(a, "Su agenda está llena", "Su agenda está llena (300 cosas). Borra alguna.");
                return;
            }
            AgendaRules.Row row = new AgendaRules.Row(start.id, start.elderId, t, pl, d.date, d.allDay ? "" : d.time,
                    d.repeat, d.dayBefore, d.sameDay, d.sameDay && !d.allDay ? d.lead : start.lead, "", 0);
            String why = agenda.save(row);
            if (why != null) {
                Ui.alert(a, "No se pudo guardar", why);
                return;
            }
            sheet.dismiss();
        });
        sheet.show();
    }

    /** Runs the editor's redraw (kept as the body's tag). */
    private static void refresh(Ui.Sheet sheet) {
        Object r = sheet.body().getTag();
        if (r instanceof Runnable) ((Runnable) r).run();
    }

    /** The notices still to come for the form (AgendaPreview), from now on; saved: the version opened. */
    private static String previewText(Draft d, AgendaRules.Sched saved) {
        try {
            return AgendaPreview.text(new AgendaRules.Sched(LocalDate.parse(d.date),
                    d.allDay ? null : LocalTime.parse(d.time), d.repeat, d.dayBefore, d.sameDay, d.lead),
                    saved, java.time.LocalDateTime.now());
        } catch (RuntimeException e) {
            return "";
        }
    }

    /** A change held after the cloud row changed first: what the cloud has now, and the way out. */
    private static View heldCard(MainActivity a, Ui.Sheet sheet, String id) {
        AgendaStore agenda = a.store().agenda();
        LinearLayout card = Ui.tintedCard(a, Ui.ORANGE);
        AgendaRules.Row theirs = agenda.heldTheirs(id);
        String body = theirs == null
                ? "La nube no la aceptó. Debajo tienes tu cambio: revísalo y guárdalo, o descártalo y se queda lo que"
                        + " hay en la nube."
                : "Cambió en la nube antes que tu cambio. En la nube ahora: " + summary(theirs) + ". Si guardas, solo"
                        + " cambia lo que cambiaste tú; lo demás se queda como está en la nube.";
        List<String> both = agenda.heldChangedByBoth(id);
        if (!both.isEmpty()) {
            body += " Tu cambio y la nube cambian " + AgendaRules.columnsText(both) + ": si guardas, se queda lo tuyo.";
        }
        card.addView(Ui.cardHeader(a, "Tu cambio no se ha guardado", body, R.drawable.ic_warning, Ui.ORANGE));
        LinearLayout.LayoutParams lp = Ui.wrap();
        lp.topMargin = Ui.dp(a, 10);
        card.addView(Ui.secondaryButton(a, "Descartar mi cambio", Ui.DANGER, v -> {
            agenda.discardHeld(id);
            sheet.dismiss();
        }), lp);
        return card;
    }

    /**
     * The cloud row's signature is not one this app recognises: the form starts from the family's last
     * version known here, or empty (then the card says what the cloud has, read-only, and to ask the
     * other relatives or pair again before deleting). words: AgendaRules.tamperedEditorWords.
     */
    private static View tamperedCard(MainActivity a, String[] words) {
        LinearLayout card = Ui.tintedCard(a, Ui.DANGER);
        card.addView(Ui.cardHeader(a, words[0], words[1], R.drawable.ic_warning, Ui.DANGER));
        return card;
    }

    /** «Médico · jue 17 a las 10:00 · Centro de salud». */
    private static String summary(AgendaRules.Row r) {
        StringBuilder sb = new StringBuilder("«").append(r.title).append("», ");
        try {
            sb.append(AgendaRules.dayLabel(LocalDate.parse(r.date), LocalDate.now()).toLowerCase(java.util.Locale.ROOT));
        } catch (RuntimeException e) {
            sb.append(r.date);
        }
        sb.append(r.allDay() ? ", todo el día" : " a las " + r.time);
        if (!r.place.isEmpty()) sb.append(", en ").append(r.place);
        return sb.toString();
    }

    private static View valueRow(MainActivity a, String label, TextView value, View.OnClickListener l) {
        LinearLayout r = Ui.row(a);
        r.setPadding(Ui.dp(a, 16), Ui.dp(a, 12), Ui.dp(a, 16), Ui.dp(a, 12));
        r.setMinimumHeight(Ui.dp(a, 52));
        r.addView(Ui.text(a, label, 16, Ui.TEXT, false), Ui.weight1());
        value.setGravity(Gravity.END);
        r.addView(value, Ui.wrap());
        Ui.makePressable(r, l);
        // TalkBack reads the value too («Hora, 10:00, toca para cambiarlo»), kept in step with it.
        Runnable describe = () -> r.setContentDescription(label + ", " + value.getText() + ", toca para cambiarlo");
        describe.run();
        value.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int st, int c, int af) {}
            @Override public void onTextChanged(CharSequence s, int st, int b, int c) {}
            @Override public void afterTextChanged(Editable s) { describe.run(); }
        });
        r.setLayoutParams(Ui.matchWrap());
        return r;
    }

    private static void pickDate(MainActivity a, Draft d, Ui.Sheet sheet) {
        LocalDate cur = LocalDate.parse(d.date);
        DatePickerDialog dp = new DatePickerDialog(a, (picker, y, m, day) -> {
            d.date = LocalDate.of(y, m + 1, day).toString();
            refresh(sheet);
        }, cur.getYear(), cur.getMonthValue() - 1, cur.getDayOfMonth());
        dp.show();
    }

    private static void pickTime(MainActivity a, Draft d, Ui.Sheet sheet) {
        LocalTime cur = LocalTime.parse(d.time);
        new TimePickerDialog(a, (picker, h, m) -> {
            d.time = String.format(java.util.Locale.ROOT, "%02d:%02d", h, m);
            refresh(sheet);
        }, cur.getHour(), cur.getMinute(), true).show();
    }

    private static LinearLayout.LayoutParams gap(android.content.Context c, int dp) {
        LinearLayout.LayoutParams lp = Ui.matchWrap();
        lp.bottomMargin = Ui.dp(c, dp);
        return lp;
    }
}
