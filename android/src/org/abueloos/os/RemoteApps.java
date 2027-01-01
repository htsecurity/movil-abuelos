package org.abueloos.os;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.PowerManager;
import android.telecom.TelecomManager;
import android.util.Log;

import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/** Runs the app and button orders of docs/REMOTE_ORDERS.md §3 (Device Owner). Worker thread only. */
final class RemoteApps {
    private static final String TAG = CloudApi.TAG;
    private static final Pattern PACKAGE = Pattern.compile("^[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z0-9_]+)+$");
    private static final int MAX_PACKAGE_LENGTH = 150;
    static final int MAX_LABEL = 18;
    private static final int MAX_EMOJI_CHARS = 8;
    private static final long WAKE_MS = 10_000L;
    private static final Locale ES = new Locale("es", "ES");

    /** Never hidden (docs/REMOTE_ORDERS.md §3), plus every dialer and the factory home screen. */
    private static final Set<String> PROTECTED = new HashSet<>(Arrays.asList(
            "org.abueloos.os", "com.android.vending", "com.google.android.gms",
            "com.google.android.gsf", "com.android.phone", "com.android.server.telecom",
            "com.google.android.dialer", "com.android.dialer", "com.android.settings",
            "com.android.systemui", "com.google.android.permissioncontroller",
            "com.android.permissioncontroller", "com.google.android.tts"));
    private static final String[] PROTECTED_PREFIXES = {"com.android.providers.", "com.google.android.providers."};
    /** Would let her out of the kiosk if approved: never opened, approved or put on a button remotely. */
    private static final Set<String> NEVER_IN_KIOSK = new HashSet<>(Arrays.asList(
            "com.android.settings", "com.android.vending", "com.android.systemui"));

    private RemoteApps() {}

    // ---- Rules ----

    static boolean isValidPackage(String pkg) {
        return pkg != null && pkg.length() <= MAX_PACKAGE_LENGTH && PACKAGE.matcher(pkg).matches();
    }

    static boolean isProtected(Context c, String pkg) {
        if (PROTECTED.contains(pkg) || pkg.equals(c.getPackageName())) return true;
        for (String p : PROTECTED_PREFIXES) if (pkg.startsWith(p)) return true;
        return factoryHomes(c).contains(pkg)
                || PackageOps.handlersOf(c, new Intent(Intent.ACTION_DIAL)).contains(pkg);
    }

    /** Settings, Play Store, SystemUI or a factory home screen: never approved or on a button. */
    static boolean neverInKiosk(Context c, String pkg) {
        return NEVER_IN_KIOSK.contains(pkg) || factoryHomes(c).contains(pkg);
    }

    /** Same check for many packages, with the home screens looked up once. */
    static boolean neverInKiosk(String pkg, List<String> factoryHomes) {
        return NEVER_IN_KIOSK.contains(pkg) || factoryHomes.contains(pkg);
    }

    static List<String> factoryHomes(Context c) {
        return PackageOps.handlersOf(c, new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME));
    }

    static RemoteOrder.Outcome invalidPackage() {
        return RemoteOrder.Outcome.rejected("El nombre de la app no es válido.");
    }

    static RemoteOrder.Outcome protectedPackage(String pkg) {
        return RemoteOrder.Outcome.rejected("No se puede: " + pkg + " es imprescindible para el móvil.");
    }

    static RemoteOrder.Outcome notOwner() {
        return RemoteOrder.Outcome.failed("No se pudo: AbueloOS no es el administrador de este móvil.");
    }

    // ---- hide_app / show_app ----

    static RemoteOrder.Outcome hide(Context c, RemoteOrder cmd) {
        String pkg = cmd.target;
        if (!isValidPackage(pkg)) return invalidPackage();
        if (isProtected(c, pkg)) return protectedPackage(pkg);
        if (!PackageOps.isDeviceOwner(c)) return notOwner();
        if (!PackageOps.existsOnPhone(c, pkg)) return RemoteOrder.Outcome.failed("No está instalada en su móvil.");
        String name = PackageOps.appLabel(c, pkg);
        forget(c, pkg);
        if (!PackageOps.setHidden(c, pkg, true) && !PackageOps.isHidden(c, pkg)) {
            RemoteState.changed(c);
            return RemoteOrder.Outcome.failed("No se pudo ocultar " + name + ".");
        }
        RemoteStore.setHidden(c, pkg, true);
        RemoteState.changed(c);
        return RemoteOrder.Outcome.done("Ocultada " + name);
    }

    static RemoteOrder.Outcome show(Context c, RemoteOrder cmd) {
        String pkg = cmd.target;
        if (!isValidPackage(pkg)) return invalidPackage();
        if (neverInKiosk(c, pkg)) return kioskEscape();
        if (!PackageOps.isDeviceOwner(c)) return notOwner();
        if (PackageOps.isHidden(c, pkg)) PackageOps.setHidden(c, pkg, false);
        if (!PackageOps.isInstalled(c, pkg)
                && !(PackageOps.existsOnPhone(c, pkg) && PackageOps.installExisting(c, pkg))) {
            String msg = "Esa app no está en su móvil.";
            return RemoteOrder.Outcome.failed(msg);
        }
        RemoteStore.setHidden(c, pkg, false);
        approve(c, pkg);
        RemoteState.changed(c);
        return RemoteOrder.Outcome.done("Visible y permitida " + PackageOps.appLabel(c, pkg));
    }

    static RemoteOrder.Outcome kioskEscape() {
        return RemoteOrder.Outcome.rejected("Por seguridad, esa app no se abre ni se permite a distancia.");
    }

    // ---- open_app ----

    static RemoteOrder.Outcome open(Context c, RemoteOrder cmd) {
        return open(c, cmd.target, true);
    }

    /** Launches an allowed app; approve=false opens it without adding it to the approved list. */
    static RemoteOrder.Outcome open(Context c, String pkg, boolean approve) {
        if (!isValidPackage(pkg)) return invalidPackage();
        if (neverInKiosk(c, pkg)) return kioskEscape();
        RemoteOrder.Outcome busy = busy(c);
        if (busy != null) return busy;
        Intent launch = PackageOps.isInstalled(c, pkg) ? PackageOps.launchIntent(c, pkg) : null;
        if (launch == null) return RemoteOrder.Outcome.failed("No está instalada en su móvil (o no se puede abrir).");
        if (approve) {
            approve(c, pkg); // in the lock-task list before the launch, or the kiosk blocks it
            RemoteState.changed(c);
        }
        String name = PackageOps.appLabel(c, pkg);
        // The approval above takes a moment, and URGENCIA or an alarm may have begun meanwhile.
        busy = busy(c);
        if (busy != null) return busy;
        wakeScreen(c);
        try {
            c.startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED));
        } catch (RuntimeException e) {
            Log.w(TAG, "open_app launch refused: " + e.getClass().getSimpleName());
            return RemoteOrder.Outcome.failed("No se pudo abrir " + name + ".");
        }
        return RemoteOrder.Outcome.done("Abierta " + name + " en su móvil");
    }

    /** Why nothing may open over what she is doing now, or null: a call, its countdown, the key of 112, a medicine, an appointment. */
    private static RemoteOrder.Outcome busy(Context c) {
        if (isInCall(c)) {
            return RemoteOrder.Outcome.failed("Está hablando por teléfono; no se abre nada durante una llamada.");
        }
        if (StatusCenter.callStarting() || StatusCenter.helpKeysUp() || ReminderActivity.isOnScreen() || EventVoice.isTelling()
                || NoticeActivity.isTellingEvent()) {
            return RemoteOrder.Outcome.failed("Ahora está atendiendo un aviso. Prueba en un minuto.");
        }
        return null;
    }

    @SuppressWarnings("MissingPermission")
    static boolean isInCall(Context c) {
        try {
            TelecomManager tm = c.getSystemService(TelecomManager.class);
            return tm != null && tm.isInCall();
        } catch (RuntimeException e) {
            return false; // no READ_PHONE_STATE yet: same as HomeActivity, do not block
        }
    }

    @SuppressWarnings("deprecation")
    static void wakeScreen(Context c) {
        PowerManager pm = c.getSystemService(PowerManager.class);
        if (pm == null || pm.isInteractive()) return;
        try {
            PowerManager.WakeLock wl = pm.newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK
                    | PowerManager.ACQUIRE_CAUSES_WAKEUP, "abuelo:remote-open");
            wl.acquire(WAKE_MS);
        } catch (RuntimeException e) {
            Log.w(TAG, "could not wake the screen");
        }
    }

    // ---- add_button / remove_button ----

    static RemoteOrder.Outcome addButton(Context c, RemoteOrder cmd) {
        String target = cmd.target.trim();
        String emoji = cleanEmoji(cmd.argsJson().optString("emoji", ""));
        RemoteStore.CustomButton button;
        if (target.toLowerCase(Locale.ROOT).startsWith("https://")) {
            Uri u = Uri.parse(target);
            if (u.getHost() == null || u.getHost().isEmpty() || target.length() > 2048) {
                return RemoteOrder.Outcome.rejected("El enlace no es válido.");
            }
            String label = cmd.label.trim().isEmpty() ? "INTERNET" : cmd.label;
            String itemId = existingWebId(c, target);
            button = new RemoteStore.CustomButton(itemId, "web", trimLabel(label), emoji, "", target);
        } else if (target.contains("://")) {
            return RemoteOrder.Outcome.rejected("Los enlaces tienen que empezar por https://");
        } else {
            if (!isValidPackage(target)) return invalidPackage();
            if (neverInKiosk(c, target)) return kioskEscape();
            if (PackageOps.launchIntent(c, target) == null) {
                return RemoteOrder.Outcome.failed("No está instalada en su móvil (o no se puede abrir).");
            }
            String label = cmd.label.trim().isEmpty() ? PackageOps.appLabel(c, target) : cmd.label;
            button = new RemoteStore.CustomButton(target, "app", trimLabel(label), emoji, target, "");
        }
        RemoteStore.CustomButton previous = RemoteStore.findButton(c, button.itemId);
        if (!RemoteStore.putButton(c, button)) {
            return RemoteOrder.Outcome.rejected("Ya tiene " + RemoteStore.MAX_BUTTONS
                    + " botones propios. Quita uno antes de poner otro.");
        }
        if (previous == null && !isOnHomeGrid(c, button.itemId)) {
            RemoteStore.removeButton(c, button.itemId);
            return RemoteOrder.Outcome.rejected("Su pantalla de inicio ya está llena ("
                    + Tile.MAX_TILES + " botones). Quita un botón propio antes de poner otro.");
        }
        if (!button.isWeb()) approve(c, button.packageName);
        RemoteState.changed(c);
        return RemoteOrder.Outcome.done("Botón «" + button.label + "» puesto en inicio");
    }

    /** Whether the home grid (capped at Tile.MAX_TILES) really draws this button. */
    static boolean isOnHomeGrid(Context c, String itemId) {
        for (Tile t : Tile.homeTiles(c)) if (t.key.equals("custom:" + itemId)) return true;
        return false;
    }

    private static String existingWebId(Context c, String url) {
        for (RemoteStore.CustomButton b : RemoteStore.buttons(c)) {
            if (b.isWeb() && b.url.equals(url)) return b.itemId;
        }
        return "web:" + UUID.randomUUID();
    }

    static RemoteOrder.Outcome removeButton(Context c, RemoteOrder cmd) {
        RemoteStore.CustomButton b = RemoteStore.findButton(c, cmd.target.trim());
        if (b == null || !RemoteStore.removeButton(c, b.itemId)) {
            return RemoteOrder.Outcome.failed("Ese botón ya no está en su móvil.");
        }
        RemoteState.changed(c);
        return RemoteOrder.Outcome.done("Quitado el botón «" + b.label + "»");
    }

    // ---- Kiosk list and home buttons ----

    /** The kiosk's base list plus approved apps and app buttons (never a way out of the kiosk). */
    static String[] kioskPackages(Context c, String[] base) {
        Set<String> all = new LinkedHashSet<>(Arrays.asList(base));
        Set<String> remote = new LinkedHashSet<>(RemoteStore.approvedPackages(c));
        remote.addAll(RemoteStore.buttonPackages(c));
        // Avoid rebuilding the entire home grid during the device-owner policy pass.
        Set<String> hidden = RemoteStore.hiddenPackages(c);
        for (Tile app : Tile.OPTIONAL_APPS) {
            String pkg = app.externalPackages[0];
            if (AbueloStore.isTileEnabled(c, app.key, true) && !hidden.contains(pkg)
                    && app.launchIntent(c) != null) remote.add(pkg);
        }
        // also drops kiosk escapes stored by an older build (the store refuses new ones)
        List<String> homes = factoryHomes(c);
        for (String pkg : remote) if (!neverInKiosk(pkg, homes)) all.add(pkg);
        return all.toArray(new String[0]);
    }

    /** Tile.homeTiles, before the SOS padding: the family's own buttons while there is room. */
    static void addCustomTiles(Context c, List<Tile> list, int maxTiles) {
        for (RemoteStore.CustomButton b : RemoteStore.buttons(c)) {
            if (list.size() >= maxTiles) return;
            String label = b.label.toUpperCase(ES);
            if (b.isWeb()) {
                Intent web = new Intent(c, WebButtonActivity.class)
                        .putExtra(WebButtonActivity.EXTRA_URL, b.url)
                        .putExtra(WebButtonActivity.EXTRA_TITLE, b.label);
                list.add(Tile.custom("custom:" + b.itemId, label, b.emoji, web, null));
            } else if (PackageOps.isInstalled(c, b.packageName)) {
                list.add(Tile.custom("custom:" + b.itemId, label, b.emoji, null, b.packageName));
            }
        }
    }

    // ---- Helpers ----

    static void approve(Context c, String pkg) {
        RemoteStore.setApproved(c, pkg, true);
    }

    /** Removes the package's button and approval (when the app is hidden or removed). */
    static void forget(Context c, String pkg) {
        RemoteStore.removeButton(c, pkg);
        RemoteStore.setApproved(c, pkg, false);
    }

    static String trimLabel(String label) {
        String t = label == null ? "" : label.trim().replaceAll("\\s+", " ");
        return FamilyRules.clip(t, MAX_LABEL).trim();
    }

    static String cleanEmoji(String emoji) {
        String e = emoji == null ? "" : emoji.trim();
        return e.length() <= MAX_EMOJI_CHARS ? e : "";
    }
}
