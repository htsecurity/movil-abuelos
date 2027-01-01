package org.abueloos.familia;

import android.app.AlertDialog;
import android.graphics.Bitmap;
import android.text.InputFilter;
import android.text.InputType;
import android.view.View;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.Locale;

/**
 * The two lists of the "Apps de su móvil" sheet, from elder_apps: the custom buttons on the home
 * screen ("En su pantalla de inicio") and every app of the phone with its actions (open, button,
 * hide/show). Also turns an order into a Spanish line for "Últimas órdenes".
 */
final class RemoteAppsList {
    /** Her home pill fits 10 characters (spec §5.4, graft A5). */
    static final int BUTTON_LABEL_MAX = FamilyLabels.MAX;
    /** Apps the family asks for most, with their package names (also names them in the orders list). */
    static final String[] PICK_NAMES = {"WhatsApp", "YouTube", "Google Fotos", "Google Maps", "Google Meet"};
    static final String[] PICK_PACKAGES = {"com.whatsapp", "com.google.android.youtube",
            "com.google.android.apps.photos", "com.google.android.apps.maps", "com.google.android.apps.tachyon"};
    /**
     * Their home button text, whole words of at most 10 characters (cutting «Google Fotos» gives
     * «GOOGLE FOT»). Not «FOTOS»: her home already has a FOTOS button, her family album.
     */
    static final String[] PICK_LABELS = {"WHATSAPP", "YOUTUBE", "GALERÍA", "MAPAS", "MEET"};

    /** Never hidden (contract §3); the phone refuses them too. */
    private static final String[] PROTECTED = {
            "org.abueloos.os", "com.android.vending", "com.google.android.gms", "com.google.android.gsf",
            "com.android.phone", "com.android.server.telecom", "com.google.android.dialer", "com.android.dialer",
            "com.android.settings", "com.android.systemui", "com.google.android.permissioncontroller",
            "com.android.permissioncontroller", "com.google.android.tts"};
    /** Would take the grandparent out of the kiosk: the phone never opens, shows or buttons them. */
    private static final String[] NEVER_IN_KIOSK = {"com.android.settings", "com.android.vending", "com.android.systemui"};

    private final RemoteAppsSheet s;
    private final MainActivity a;
    /** item_id of the app whose actions are open, or null. */
    private String expanded;

    RemoteAppsList(RemoteAppsSheet sheet) {
        this.s = sheet;
        this.a = sheet.a;
    }

    static String quickPickName(String pkg) {
        for (int i = 0; i < PICK_PACKAGES.length; i++) if (PICK_PACKAGES[i].equals(pkg)) return PICK_NAMES[i];
        return null;
    }

    /** Button text to suggest for an app: the quick pick's own, else its name cleaned and in capitals. */
    static String suggestedLabel(String pkg, String title) {
        for (int i = 0; i < PICK_PACKAGES.length; i++) if (PICK_PACKAGES[i].equals(pkg)) return PICK_LABELS[i];
        return FamilyLabels.clean(title).toUpperCase(Locale.forLanguageTag("es-ES"));
    }

    static boolean isProtected(String pkg) {
        if (pkg.startsWith("com.android.providers.") || pkg.startsWith("com.google.android.providers.")) return true;
        for (String p : PROTECTED) if (p.equals(pkg)) return true;
        return looksLikeDialer(pkg) || looksLikeLauncher(pkg);
    }

    /** Never opened, shown or put on a button from here (the phone refuses them too). */
    static boolean isNeverInKiosk(String pkg) {
        for (String p : NEVER_IN_KIOSK) if (p.equals(pkg)) return true;
        return looksLikeLauncher(pkg);
    }

    // The phone knows its dialers and factory home screen exactly; from here the package name is
    // the best guess (com.samsung.android.dialer, com.motorola.launcher3, …nexuslauncher).
    private static boolean looksLikeDialer(String pkg) {
        return pkg.toLowerCase(Locale.ROOT).contains("dialer");
    }

    private static boolean looksLikeLauncher(String pkg) {
        return pkg.toLowerCase(Locale.ROOT).contains("launcher");
    }

    // ------------------------------------------------------------------------------------------
    // Keys: the sheet redraws a list only when its key changes

    String homeKey() {
        StringBuilder sb = new StringBuilder();
        for (RemoteCloud.AppItem it : s.data.apps) {
            if (it.onHome || it.itemId.startsWith("button:")) {
                sb.append(it.itemId).append(it.buttonLabel).append(it.updatedAt).append(s.icon(it.itemId) != null).append(';');
            }
        }
        return sb.toString();
    }

    String appsKey() {
        StringBuilder sb = new StringBuilder(expanded == null ? "-" : expanded);
        for (RemoteCloud.AppItem it : s.data.apps) {
            if (!it.isWeb()) sb.append(it.itemId).append(it.updatedAt).append(s.icon(it.itemId) != null).append(';');
        }
        return sb.toString();
    }

    // ------------------------------------------------------------------------------------------
    // "En su pantalla de inicio"

    private void builtIns(LinearLayout box) {
        if (s.data==null) return;
        LinearLayout group=Ui.card(a);
        boolean any=false;
        for (RemoteCloud.AppItem it:s.data.apps) {
            if (!it.itemId.startsWith("button:") || ChurchSetting.ITEM.equals(it.itemId)) continue;
            if (any) group.addView(Ui.divider(a,0));
            any=true;
            group.addView(Ui.body(a,it.title()));
            group.addView(Ui.caption(a,it.buttonLabel));
            if (java.util.Arrays.asList("radio","internet","maps","whatsapp","youtube").contains(it.itemId.substring(7))) {
                String action=it.onHome?"Ocultar botón":"Mostrar botón";
                group.addView(Ui.secondaryButton(a,action,Ui.ACCENT,v -> Ui.confirm(a,action+" de "+it.title()+"?",
                    "Solo cambia el acceso en su pantalla. La aplicación se conserva.",action,
                    () -> s.sendFrom((TextView)v,"refresh_apps",it.itemId,"",RemoteSigning.argsJson("visible",!it.onHome),
                        "Cambio solicitado. Comprueba abajo el resultado.",null))));
            }
        }
        if (!any) return;
        box.addView(group);
        box.addView(Ui.sectionHeader(a,"Copia de accesos"));
        box.addView(Ui.caption(a,"Guarda qué botones aparecen y en qué orden. La copia queda en su móvil."));
        for (boolean save:new boolean[]{true,false}) {
            String title=save?"Guardar accesos":"Recuperar accesos";
            box.addView(Ui.secondaryButton(a,title,Ui.ACCENT,v -> Ui.confirm(a,title+"?",
                save?"Sustituirá la copia anterior.":"Recupera la copia. Para deshacer, pulsa Recuperar de nuevo.",title,
                () -> s.sendFrom((TextView)v,"refresh_apps",save?"access:save":"access:restore","","{}",
                    "Solicitud en cola. Comprueba abajo el resultado.",null))));
        }
        box.addView(Ui.sectionHeader(a,"Botones añadidos"));
    }

    void fillHome(LinearLayout box) {
        builtIns(box);
        LinearLayout card = Ui.card(a, 0);
        int n = 0;
        if (s.data != null) {
            for (RemoteCloud.AppItem it : s.data.apps) {
                if (!it.onHome || it.itemId.startsWith("button:")) continue;
                if (n++ > 0) card.addView(Ui.divider(a, 68));
                String title = it.buttonLabel.isEmpty() ? it.title() : FamilyLabels.forDisplay(it.buttonLabel);
                String sub = it.isWeb() ? "Enlace: " + it.url : "Abre " + it.title();
                TextView quitar = Ui.secondaryButton(a, "Quitar", Ui.DANGER, v -> Ui.confirm(a,
                        "¿Quitar el botón «" + title + "»?", "Dejará de salir en su pantalla de inicio.", "Quitar",
                        () -> s.send("remove_button", it.itemId, "", "{}", "Pedido quitar el botón «" + title + "».")));
                card.addView(Ui.listRow(a, leading(it), title, sub, quitar, null));
            }
        }
        if (n == 0) {
            TextView t = Ui.caption(a, s.data == null ? "Cargando…"
                    : "Ningún botón propio todavía. Puedes poner una de sus apps o un enlace web.");
            t.setPadding(Ui.dp(a, 16), Ui.dp(a, 14), Ui.dp(a, 16), Ui.dp(a, 14));
            card.addView(t, Ui.matchWrap());
        }
        box.addView(card);
        box.addView(Ui.footer(a, "Se pueden añadir hasta "
                + RemoteAppsSheet.MAX_HOME_BUTTONS + " botones propios."));
    }

    // ------------------------------------------------------------------------------------------
    // "Sus apps"

    void fillApps(LinearLayout box) {
        LinearLayout card = Ui.card(a, 0);
        int n = 0;
        if (s.data != null) {
            for (RemoteCloud.AppItem it : s.data.apps) {
                if (it.isWeb() || it.itemId.startsWith("button:")) continue;
                if (n++ > 0) card.addView(Ui.divider(a, 68));
                card.addView(appRow(it));
                if (it.itemId.equals(expanded)) card.addView(actions(it));
            }
        }
        if (n == 0) {
            String msg = s.data == null ? "Cargando…" : "Su móvil todavía no ha enviado sus apps. Pulsa"
                    + " «Actualizar lista» abajo (hace falta tenerlo vinculado).";
            TextView t = Ui.caption(a, msg);
            t.setPadding(Ui.dp(a, 16), Ui.dp(a, 14), Ui.dp(a, 16), Ui.dp(a, 14));
            card.addView(t, Ui.matchWrap());
        }
        box.addView(card);
        box.addView(Ui.footer(a, "Toca una app para ver qué puedes hacer con ella. Las que apruebas las puede"
                + " abrir su móvil."));
    }

    private View appRow(RemoteCloud.AppItem it) {
        LinearLayout col = Ui.vertical(a);
        LinearLayout badges = Ui.row(a);
        if (it.approved) badge(badges, Ui.pill(a, R.drawable.ic_check, "Aprobada", Ui.CALL_GREEN));
        if (it.hidden) badge(badges, Ui.pill(a, 0, "Oculta", Ui.TEXT_SECONDARY));
        if (it.onHome) badge(badges, Ui.pill(a, R.drawable.ic_smartphone, "En inicio", Ui.PHOTOS_BLUE));
        LinearLayout row = Ui.listRow(a, leading(it), it.title(), it.packageName,
                it.itemId.equals(expanded) ? Ui.icon(a, R.drawable.ic_expand_less, Ui.TEXT_TERTIARY, 20) : Ui.chevron(a),
                v -> {
                    expanded = it.itemId.equals(expanded) ? null : it.itemId;
                    s.redrawApps();
                });
        col.addView(row);
        if (badges.getChildCount() > 0) {
            badges.setPadding(Ui.dp(a, 68), 0, Ui.dp(a, 16), Ui.dp(a, 10));
            col.addView(badges, Ui.matchWrap());
        }
        return col;
    }

    private void badge(LinearLayout badges, View pill) {
        LinearLayout.LayoutParams lp = Ui.wrap();
        lp.rightMargin = Ui.dp(a, 6);
        badges.addView(pill, lp);
    }

    private View leading(RemoteCloud.AppItem it) {
        int size = Ui.dp(a, 40);
        Bitmap b = s.icon(it.itemId);
        View v;
        if (b != null) {
            ImageView iv = new ImageView(a);
            iv.setImageBitmap(b);
            iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            v = iv;
        } else {
            FrameLayout f = new FrameLayout(a);
            f.setBackground(Ui.rounded(Ui.FILL, Ui.dp(a, 10)));
            int res = it.isWeb() ? R.drawable.ic_cloud : R.drawable.ic_smartphone;
            f.addView(Ui.icon(a, res, Ui.TEXT_SECONDARY, 22), new FrameLayout.LayoutParams(Ui.dp(a, 22),
                    Ui.dp(a, 22), android.view.Gravity.CENTER));
            v = f;
        }
        v.setLayoutParams(new LinearLayout.LayoutParams(size, size));
        return v;
    }

    private View actions(RemoteCloud.AppItem it) {
        String title = it.title();
        String pkg = it.packageName.isEmpty() ? it.itemId : it.packageName;
        boolean locked = isProtected(pkg);
        boolean kiosk = isNeverInKiosk(pkg);
        LinearLayout box = Ui.vertical(a);
        box.setPadding(Ui.dp(a, 68), 0, Ui.dp(a, 16), Ui.dp(a, 12));
        if (!kiosk) {
            TextView open = Ui.secondaryButton(a, "Abrir ahora en su móvil", Ui.CALL_GREEN, v -> s.send("open_app",
                    pkg, "", "{}", "Pedido abrir " + title + " en su móvil."));
            Ui.setEnabled(open, !it.hidden);
            addAction(box, open);
        }
        if (it.onHome) {
            addAction(box, Ui.secondaryButton(a, "Quitar botón de su inicio", Ui.PHOTOS_BLUE, v -> s.send(
                    "remove_button", it.itemId, "", "{}", "Pedido quitar el botón de " + title + ".")));
        } else if (!kiosk) {
            addAction(box, Ui.secondaryButton(a, "Poner botón en su inicio", Ui.PHOTOS_BLUE, v -> askButton(it)));
        }
        if (it.hidden && !kiosk) {
            addAction(box, Ui.secondaryButton(a, "Mostrar", Ui.ACCENT, v -> s.send("show_app", pkg, "", "{}",
                    "Pedido mostrar " + title + " en su móvil.")));
        } else if (!it.hidden && !locked) {
            addAction(box, Ui.secondaryButton(a, "Ocultar", Ui.ACCENT, v -> Ui.confirm(a, "¿Ocultar " + title + "?",
                    "Dejará de verse en su móvil hasta que la vuelvas a mostrar. No se borra nada.", "Ocultar",
                    () -> s.send("hide_app", pkg, "", "{}", "Pedido ocultar " + title + "."))));
        }
        if (locked) {
            TextView t = Ui.caption(a, kiosk ? "Es una app del sistema que le sacaría de su pantalla sencilla: desde"
                    + " aquí no se abre, ni se le pone botón, ni se oculta."
                    : "Es una app del sistema: no se puede ocultar.");
            t.setPadding(0, Ui.dp(a, 6), 0, 0);
            box.addView(t, Ui.matchWrap());
        }
        return box;
    }

    void addAction(LinearLayout box, View button) {
        LinearLayout.LayoutParams lp = Ui.matchWrap();
        lp.topMargin = Ui.dp(a, 6);
        box.addView(button, lp);
    }

    private void askButton(RemoteCloud.AppItem it) {
        if (s.homeButtonCount() >= RemoteAppsSheet.MAX_HOME_BUTTONS) {
            Ui.alert(a, "Ya tiene " + RemoteAppsSheet.MAX_HOME_BUTTONS + " botones propios",
                    "Quita uno en «En su pantalla de inicio» antes de poner otro.");
            return;
        }
        EditText field = labelField(a, suggestedLabel(it.packageName, it.title()));
        new AlertDialog.Builder(a).setTitle("Texto del botón").setView(field)
                .setPositiveButton("Poner botón", (d, w) -> {
                    String label = FamilyLabels.clean(field.getText().toString());
                    if (label.isEmpty()) label = suggestedLabel(it.packageName, it.title());
                    String pkg = it.packageName.isEmpty() ? it.itemId : it.packageName;
                    s.send("add_button", pkg, label, "{}", "Pedido poner el botón «" + label + "» en su inicio.");
                })
                .setNegativeButton("Cancelar", null).show();
    }

    /** Field for a home button text: capitals, at most 10 characters, no emoji. */
    static EditText labelField(MainActivity a, String suggestion) {
        String value = FamilyLabels.clean(suggestion).toUpperCase(Locale.forLanguageTag("es-ES"));
        EditText f = Ui.textField(a, "TEXTO DEL BOTÓN", value, InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS);
        f.setFilters(new InputFilter[]{new InputFilter.LengthFilter(BUTTON_LABEL_MAX), new InputFilter.AllCaps()});
        return f;
    }

    // ------------------------------------------------------------------------------------------
    // Orders as Spanish lines

    String describe(RemoteCloud.Order o) {
        return describe(o, s.data == null ? null : s.data.apps);
    }

    /** "Abrir YouTube", "Poner botón «RADIO»"… apps (may be null) gives the app names. */
    static String describe(RemoteCloud.Order o, java.util.List<RemoteCloud.AppItem> apps) {
        String app = appName(o.target, apps);
        switch (o.kind) {
            case "open_app": return "Abrir " + app;
            case "add_button": return "Poner botón «" + o.label + "»";
            case "remove_button": return "Quitar botón de " + app;
            case "hide_app": return "Ocultar " + app;
            case "show_app": return "Mostrar " + app;
            case "refresh_apps":
                if (ChurchSetting.TARGET.equals(o.target)) return "Silencio en iglesias";
                if ("access:save".equals(o.target)) return "Guardar accesos";
                if ("access:restore".equals(o.target)) return "Recuperar accesos";
                if (o.target.startsWith("button:")) return "Cambiar botón de " + app;
                return "Actualizar la lista de apps";
            case VolumeArgs.KIND: return "Volumen";
            default: break;
        }
        return "Orden: " + o.kind;
    }

    /** Spanish status word of an order. */
    static String statusText(String status) {
        switch (status) {
            case "pending": return "Pendiente";
            case "running": return "En marcha";
            case "done": return "Hecha";
            case "failed": return "Falló";
            case "rejected": return "Rechazada";
            case "cancelled": return "Cancelada";
            default: return status;
        }
    }

    private static String appName(String target, java.util.List<RemoteCloud.AppItem> apps) {
        if (apps != null) {
            for (RemoteCloud.AppItem it : apps) {
                if (target.equals(it.itemId) || target.equals(it.packageName)) return it.title();
            }
        }
        String known = quickPickName(target);
        return known != null ? known : target;
    }
}
