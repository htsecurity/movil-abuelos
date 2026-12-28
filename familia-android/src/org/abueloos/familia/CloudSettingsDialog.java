package org.abueloos.familia;

import android.content.Context;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * "Conexión con los móviles": the Supabase address and public key (iPhone CloudSettingsView).
 * Status card, URL + key fields, "Guardar y comprobar", "Desconectar" and "Volver a los datos de
 * ejemplo". The key is only ever shown masked and is never logged or put in a toast.
 */
final class CloudSettingsDialog {
    private CloudSettingsDialog() {}

    /** Opens the full-screen settings sheet. */
    static void show(MainActivity a) {
        FamilyStore store = a.store();
        Ui.Sheet s = new Ui.Sheet(a, "Conexión con los móviles", null);
        s.setCancelLabel("Hecho");
        LinearLayout body = s.body();
        final boolean[] busy = {false};

        // ---- Status ------------------------------------------------------------------------
        LinearLayout statusCard = Ui.card(a);
        body.addView(statusCard);
        body.addView(Ui.footer(a, "La nube es el buzón entre esta app y los móviles de los abuelos: aquí "
                + "dejas contactos, medicinas y ajustes, y su móvil los recoge cada "
                + FamilyStore.PHONE_SYNC_MINUTES + " minutos y deja su batería y, si se acepta en su móvil, su ubicación."));

        // ---- Supabase ----------------------------------------------------------------------
        body.addView(Ui.sectionHeader(a, "Supabase"));
        LinearLayout form = Ui.card(a, 0);
        EditText url = Ui.textField(a, "https://xxxx.supabase.co", store.supabaseUrl(),
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        url.setSingleLine(true);
        url.setImeOptions(EditorInfo.IME_ACTION_NEXT);
        url.setContentDescription("Dirección de Supabase");
        form.addView(url);
        form.addView(Ui.divider(a, 16));
        EditText key = Ui.textField(a, "Clave pública (anon)", store.supabaseKey(),
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        key.setSingleLine(true);
        key.setImeOptions(EditorInfo.IME_ACTION_DONE);
        key.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        key.setContentDescription("Clave pública de Supabase");
        form.addView(key);
        form.addView(Ui.divider(a, 0));
        LinearLayout buttonBox = Ui.vertical(a);
        buttonBox.setPadding(Ui.dp(a, 16), Ui.dp(a, 12), Ui.dp(a, 16), Ui.dp(a, 14));
        TextView save = Ui.primaryButton(a, "Guardar y comprobar", Ui.ACCENT, null);
        buttonBox.addView(save, Ui.matchWrap());
        form.addView(buttonBox);
        body.addView(form);
        body.addView(Ui.footer(a, "Están en Supabase, en Project Settings › API. Usa la clave pública "
                + "(anon o publishable), nunca la secreta."));

        Runnable updateSave = () -> {
            boolean ok = !busy[0] && !trimmed(url).isEmpty() && !trimmed(key).isEmpty();
            save.setText(busy[0] ? "Comprobando…" : "Guardar y comprobar");
            Ui.setEnabled(save, ok);
        };
        TextWatcher watcher = new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence t, int st, int c, int af) {}
            @Override public void onTextChanged(CharSequence t, int st, int b, int c) {}
            @Override public void afterTextChanged(Editable e) { updateSave.run(); }
        };
        url.addTextChangedListener(watcher);
        key.addTextChangedListener(watcher);

        Runnable doSave = () -> {
            if (busy[0] || trimmed(url).isEmpty() || trimmed(key).isEmpty()) return;
            hideKeyboard(a, key);
            url.clearFocus();
            key.clearFocus();
            busy[0] = true;
            updateSave.run();
            store.saveCloudCredentials(trimmed(url), trimmed(key), () -> {
                busy[0] = false;
                if (!s.dialog.isShowing()) return;
                fillStatus(a, statusCard, store, false);
                // The store may have normalised the address (https://, no /rest/v1).
                String saved = store.supabaseUrl();
                if (saved != null && !saved.isEmpty() && !saved.equals(url.getText().toString())) url.setText(saved);
                updateSave.run();
            });
        };
        save.setOnClickListener(v -> doSave.run());
        key.setOnEditorActionListener((v, actionId, ev) -> {
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                doSave.run();
                return true;
            }
            return false;
        });

        // ---- Disconnect (only when configured) ---------------------------------------------
        View disconnect = Ui.destructiveRow(a, "Desconectar", v -> {
            store.disconnectCloud();
            url.setText("");
            key.setText("");
        });
        body.addView(disconnect);

        // ---- Back to the sample family -----------------------------------------------------
        body.addView(Ui.destructiveRow(a, "Volver a los datos de ejemplo", v ->
                Ui.confirm(a, "¿Borrar lo añadido en las pruebas?", null, "Borrar y volver al ejemplo",
                        store::resetToSample)));
        body.addView(Ui.footer(a, "Borra de esta app los contactos, medicinas, fotos y lugares que hayas "
                + "añadido en las pruebas."));

        // ---- Live updates while shown ------------------------------------------------------
        Runnable refreshState = () -> {
            fillStatus(a, statusCard, store, busy[0]);
            disconnect.setVisibility(store.isCloudConfigured() ? View.VISIBLE : View.GONE);
            updateSave.run();
        };
        FamilyStore.Listener listener = refreshState::run;
        refreshState.run();
        store.addListener(listener);
        s.dialog.setOnDismissListener(d -> store.removeListener(listener));
        s.show();
    }

    /** Fills the status card for the current cloud state (iPhone statusRow). */
    private static void fillStatus(Context c, LinearLayout card, FamilyStore store, boolean checking) {
        card.removeAllViews();
        String title, subtitle;
        int icon, tint;
        switch (store.cloudState()) {
            case FamilyStore.CLOUD_OK:
                title = "Conectada";
                long at = store.cloudCheckedAt();
                subtitle = at > 0 ? "Comprobado " + FamilyStore.relative(at) : null;
                icon = R.drawable.ic_cloud;
                tint = Ui.CALL_GREEN;
                break;
            case FamilyStore.CLOUD_FAILED:
                title = "No funciona";
                String why = store.cloudError();
                subtitle = why == null || why.isEmpty() ? "No se pudo comprobar la conexión." : capitalize(why);
                icon = R.drawable.ic_warning;
                tint = Ui.DANGER;
                break;
            case FamilyStore.CLOUD_UNTESTED:
                title = "Guardada, sin comprobar";
                subtitle = checking || store.isRefreshing() ? "Comprobando…" : null;
                icon = R.drawable.ic_cloud;
                tint = Ui.TEXT_SECONDARY;
                break;
            default:
                title = "Sin conectar";
                subtitle = "Todo lo que hagas se guarda solo en esta app.";
                icon = R.drawable.ic_cloud_off;
                tint = Ui.ORANGE;
                break;
        }
        card.addView(Ui.cardHeader(c, title, subtitle, icon, tint));
    }

    private static String trimmed(EditText e) {
        return e.getText() == null ? "" : e.getText().toString().trim();
    }

    /** cloudError() is written to follow "No ...: "; as a line of its own it starts in capitals. */
    private static String capitalize(String s) {
        if (s.isEmpty()) return s;
        return s.substring(0, 1).toUpperCase(java.util.Locale.ROOT) + s.substring(1);
    }

    private static void hideKeyboard(Context c, View v) {
        InputMethodManager imm = (InputMethodManager) c.getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) imm.hideSoftInputFromWindow(v.getWindowToken(), 0);
    }
}
