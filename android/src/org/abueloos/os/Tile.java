package org.abueloos.os;

import android.content.Context;
import android.content.Intent;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * One home tile: its photoreal art, its label and what it opens. The home grid is always 3 rows of
 * 2 (6 cells) on each of its two pages. With more than 6 tiles, cell 6 of page 1 is MÁS COSAS and
 * the rest go to page 2. The order is the family's (AbueloStore.tileOrder), else the order
 * homeTiles adds them in (the built-in tiles, then the family's buttons).
 */
final class Tile {
    /** The MÁS COSAS tile (cell 6 of page 1 when there are more than 6 tiles). Not a content tile. */
    static final String KEY_MORE = "more";
    /** Cells per page: 3 rows x 2 columns. */
    static final int PAGE_CELLS = 6;
    static final int COLUMNS = 2;
    /** Content tiles at most (5 on page 1, 5 on page 2), plus MÁS COSAS. */
    static final int MAX_TILES = 10;
    /** INTERNET, the simple browser: a phone-only key, added last and only when there is room. */
    static final String KEY_INTERNET = "internet";

    final String key;
    final int labelRes;
    /** Text set by the family for their own buttons; null means "use labelRes". */
    final String label;
    final int iconRes;
    /** The family's emoji for their own buttons. Kept for RemoteApps; never drawn (no emoji on a tile). */
    final String emoji;
    final Class<?> internalActivity;
    /** Ready-made intent (a family web page, the Lupa); null for the other tiles. */
    final Intent customIntent;
    final String[] externalPackages;
    /** URGENCIA: the only tile with a red (STOP) pill. */
    final boolean stop;

    private Tile(String key, int labelRes, int iconRes, Class<?> internalActivity, String... externalPackages) {
        this(key, labelRes, null, iconRes, "", internalActivity, null, false, externalPackages);
    }

    private Tile(String key, int labelRes, String label, int iconRes, String emoji, Class<?> internalActivity,
                 Intent customIntent, boolean stop, String... externalPackages) {
        this.key = key;
        this.labelRes = labelRes;
        this.label = label;
        this.iconRes = iconRes;
        this.emoji = emoji == null ? "" : emoji;
        this.internalActivity = internalActivity;
        this.customIntent = customIntent;
        this.stop = stop;
        this.externalPackages = externalPackages;
    }

    /**
     * A button the family added: an installed app (packageName, shows its own icon) or a ready-made
     * intent (a web page, shows the television art). Label is shown as written.
     */
    static Tile custom(String key, String label, String emoji, Intent intent, String packageName) {
        String[] pkgs = packageName == null || packageName.isEmpty() ? new String[0] : new String[]{packageName};
        return new Tile(key, 0, label, 0, emoji, null, intent, false, pkgs);
    }

    /** MÁS COSAS: opens page 2 of the home screen (HomeActivity handles the key). */
    static Tile more() {
        return new Tile(KEY_MORE, R.string.home_tile_more, R.drawable.nb_tile_more, null);
    }

    /** Banking apps never open during a phone call (anti-vishing), whichever button opens them. */
    private static final Set<String> BANK_PACKAGES = new HashSet<>(Arrays.asList(
            "es.lacaixa.mobile.android.newwapicon", "com.bbva.bbvacontigo", "es.bancosantander.apps",
            "com.kutxabank.android", "com.ing.mobile", "es.openbank.mobile", "es.evobanco.bancamovil",
            "com.bankinter.launcher", "es.ibercaja.ibercajaapp",
            "net.inverline.bancosabadell.officelocator.android", "com.grupocajamar.wefferent",
            "com.paypal.android.p2pmobile", "com.google.android.apps.walletnfcrel"));

    boolean isBank() {
        if ("bank".equals(key)) return true;
        for (String pkg : externalPackages) if (BANK_PACKAGES.contains(pkg)) return true;
        return false;
    }

    /** Opens another app (WhatsApp, the bank, a family app button), not one of our own screens. */
    boolean isExternalApp() {
        return internalActivity == null && customIntent == null && externalPackages.length > 0;
    }

    /** The text on the button: the family's own label, or the built-in one. */
    String label(Context c) {
        return label != null ? label : c.getString(labelRes);
    }

    /** What the button opens, so the home screen redraws when the family changes it. */
    String target() {
        if (customIntent != null) return customIntent.toUri(0);
        return String.join(",", externalPackages);
    }

    static final String WHATSAPP = "com.whatsapp";

    static boolean isInstalled(Context c, String pkg) {
        try {
            c.getPackageManager().getPackageInfo(pkg, 0);
            return true;
        } catch (android.content.pm.PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    /**
     * The content tiles in the order they are drawn (at most MAX_TILES, MÁS COSAS not included).
     * Split them into pages with pages().
     */
    static List<Tile> homeTiles(Context c) {
        List<Tile> list = new ArrayList<>();
        list.add(new Tile("phone", R.string.tile_phone, R.drawable.nb_tile_phone, DialerActivity.class));
        // WhatsApp is on by default whenever it is installed; the family can hide it.
        // iconRes 0: TileView shows the icon of the installed app, so it never looks like LLAMAR.
        if (AbueloStore.isTileEnabled(c, "whatsapp", isInstalled(c, WHATSAPP))) {
            list.add(new Tile("whatsapp", R.string.tile_whatsapp, 0, null, WHATSAPP));
        }
        list.add(new Tile("photos", R.string.tile_photos, R.drawable.nb_tile_photos, PhotosActivity.class));
        list.add(new Tile("ask", R.string.tile_ask, R.drawable.nb_tile_ask, AskActivity.class));
        if (AbueloStore.isTileEnabled(c, "radio", true)) {
            list.add(new Tile("radio", R.string.tile_radio, R.drawable.nb_tile_radio, RadioActivity.class));
        }
        list.add(new Tile("camera", R.string.tile_camera, R.drawable.nb_tile_camera, SimpleCameraActivity.class));
        Intent lupa = new Intent(c, SimpleCameraActivity.class)
                .putExtra(SimpleCameraActivity.EXTRA_MODE, SimpleCameraActivity.MODE_LUPA);
        list.add(new Tile("lupa", R.string.home_tile_lupa, null, R.drawable.nb_tile_lupa, "", null, lupa, false));
        if (AbueloStore.isTileEnabled(c, "bank", false)) {
            list.add(new Tile("bank", R.string.tile_bank, R.drawable.nb_tile_bank, null,
                    "es.lacaixa.mobile.android.newwapicon",
                    "com.bbva.bbvacontigo",
                    "es.bancosantander.apps"));
        }
        // URGENCIA is a family switch, never added to fill an odd cell.
        if (AbueloStore.urgentTileEnabled(c)) {
            list.add(new Tile("sos", R.string.btn_sos, null, R.drawable.nb_tile_sos, "", null, null, true));
        }
        RemoteApps.addCustomTiles(c, list, MAX_TILES);
        // After the family's buttons, and only with room: it never pushes one of theirs out.
        if (addsInternet(list.size(), internetTileOn(c))) {
            list.add(new Tile(KEY_INTERNET, R.string.tile_internet, R.drawable.nb_tile_web_news,
                    InternetActivity.class));
        }

        Map<String, Tile> byKey = new LinkedHashMap<>();
        for (Tile t : list) byKey.put(t.key, t);
        List<Tile> ordered = new ArrayList<>();
        for (String k : orderKeys(new ArrayList<>(byKey.keySet()), AbueloStore.tileOrder(c))) {
            ordered.add(byKey.get(k));
        }
        return ordered;
    }

    /**
     * Whether INTERNET is on. The first time this version runs the default is decided once and
     * stored: on for a new phone, off for a phone that was already set up with an older version
     * (so its pages do not change under her). The family switches it in the panel.
     */
    static boolean internetTileOn(Context c) {
        boolean ifOn = AbueloStore.isTileEnabled(c, KEY_INTERNET, true);
        boolean ifOff = AbueloStore.isTileEnabled(c, KEY_INTERNET, false);
        if (ifOn == ifOff) return ifOn; // already decided (or switched by the family)
        boolean on = internetDefault(isUpdate(c), hasSetUp(c));
        AbueloStore.setTileEnabled(c, KEY_INTERNET, on);
        return on;
    }

    /** INTERNET is on the home grid now (it is on and there was room for it). */
    static boolean internetShown(Context c) {
        for (Tile t : homeTiles(c)) {
            if (KEY_INTERNET.equals(t.key)) return true;
        }
        return false;
    }

    /** Pure: a fresh install gets INTERNET; an update of a phone already set up does not. */
    static boolean internetDefault(boolean updatedFromOlder, boolean alreadySetUp) {
        return !(updatedFromOlder && alreadySetUp);
    }

    /** Pure: INTERNET is added only when it is on and there is room for one more content tile. */
    static boolean addsInternet(int contentTiles, boolean on) {
        return on && contentTiles < MAX_TILES;
    }

    /** Installed over an older version (an install never updated has both times equal). */
    private static boolean isUpdate(Context c) {
        try {
            android.content.pm.PackageInfo pi = c.getPackageManager().getPackageInfo(c.getPackageName(), 0);
            return pi.lastUpdateTime > pi.firstInstallTime;
        } catch (android.content.pm.PackageManager.NameNotFoundException e) {
            return true;
        }
    }

    /** The phone already serves an elder: a profile, the cloud, the family's order or PIN, a number. */
    private static boolean hasSetUp(Context c) {
        if (!AbueloStore.elderId(c).isEmpty() || !AbueloStore.supabaseUrl(c).isEmpty()) return true;
        if (!AbueloStore.tileOrder(c).isEmpty() || AbueloStore.hasFamilyPin(c)) return true;
        for (AbueloStore.ContactItem it : AbueloStore.contacts(c)) {
            if (!it.phone.isEmpty()) return true; // the three placeholders have no number
        }
        return false;
    }

    /**
     * Pure (no Android): the keys she sees, in order. Keys the family ordered come first, in their
     * order; every other present key follows in its present (default) order. At most MAX_TILES.
     */
    static List<String> orderKeys(List<String> present, List<String> familyOrder) {
        Set<String> have = new HashSet<>(present);
        List<String> out = new ArrayList<>();
        if (familyOrder != null) {
            for (String k : familyOrder) {
                if (have.contains(k) && !out.contains(k) && !KEY_MORE.equals(k)) out.add(k);
            }
        }
        for (String k : present) {
            if (!out.contains(k) && !KEY_MORE.equals(k)) out.add(k);
        }
        return out.size() > MAX_TILES ? new ArrayList<>(out.subList(0, MAX_TILES)) : out;
    }

    /**
     * Pure: the pages of the grid. Up to 6 keys fit on page 1 alone. With more, page 1 holds the
     * first 5 plus KEY_MORE and page 2 holds the rest.
     */
    static List<List<String>> pages(List<String> ordered) {
        List<List<String>> out = new ArrayList<>();
        if (ordered.size() <= PAGE_CELLS) {
            out.add(new ArrayList<>(ordered));
            return out;
        }
        List<String> first = new ArrayList<>(ordered.subList(0, PAGE_CELLS - 1));
        first.add(KEY_MORE);
        out.add(first);
        out.add(new ArrayList<>(ordered.subList(PAGE_CELLS - 1, ordered.size())));
        return out;
    }

    Intent launchIntent(Context c) {
        if (customIntent != null) {
            return new Intent(customIntent);
        }
        if (internalActivity != null) {
            return new Intent(c, internalActivity);
        }
        for (String pkg : externalPackages) {
            Intent i = c.getPackageManager().getLaunchIntentForPackage(pkg);
            if (i != null) return i;
        }
        return null;
    }
}
