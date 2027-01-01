package org.abueloos.os;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** Plain-JVM checks for the home grid: tile order (default and family) and the two pages. */
public final class HomeSelfTest {
    private static int failures = 0;

    public static void main(String[] args) {
        defaultOrderWithWhatsApp();
        noWhatsAppMovesCameraUp();
        sixOrFewerHaveNoMore();
        urgentAfterBankOnPage2();
        Language.select("it");
        eq(Sheet.countWords(3), "Tre, due, uno.");
        eq(Sheet.numberWord(3), "Tre.");
        eq(Sheet.numberWord(2), "Due.");
        Language.select("es");
        eq(Sheet.countWords(3), "Tres, dos, uno.");
        eq(Sheet.numberWord(3), "Tres.");
        familyOrderWins();
        tenAtMost();
        internetAfterLupa();
        internetWithoutWhatsApp();
        internetNeverPushesOutAFamilyButton();
        internetOffIsTodaysHome();
        eq(Tile.useWebVideo(false, false, true), true);
        eq(Tile.useWebVideo(true, false, true), false);
        eq(Tile.useWebVideo(false, true, true), false);
        eq(Tile.useWebVideo(false, false, false), false);
        Tile youtube = Tile.OPTIONAL_APPS[0];
        Tile maps = Tile.OPTIONAL_APPS[1];
        List<Tile> grid = new ArrayList<>(Collections.nCopies(8, Tile.more()));
        eq(Tile.fitsApp(grid, youtube), true);
        grid.add(Tile.custom("custom:video", "Vídeos", "", null, "com.google.android.youtube"));
        eq(Tile.fitsApp(grid, youtube), false);
        eq(Tile.fitsApp(grid, maps), true);
        grid.add(Tile.more());
        eq(Tile.fitsApp(grid, maps), true);
        grid.addAll(Collections.nCopies(3, Tile.more()));
        eq(Tile.fitsApp(grid, maps), false);
        if (failures > 0) {
            System.out.println("HOME SELFTEST FAILED: " + failures);
            System.exit(1);
        }
        System.out.println("HOME SELFTEST OK");
    }

    /** D15: LLAMAR, WHATSAPP, FOTOS, PREGUNTAR, RADIO, MÁS COSAS; then CÁMARA, LUPA. */
    private static void defaultOrderWithWhatsApp() {
        List<List<String>> p = pagesOf(list("phone", "whatsapp", "photos", "ask", "radio", "camera", "lupa"), null);
        eq(p.get(0), list("phone", "whatsapp", "photos", "ask", "radio", "more"));
        eq(p.get(1), list("camera", "lupa"));
    }

    /** Without WhatsApp, CÁMARA moves up to page 1 (6 tiles: no MÁS COSAS). */
    private static void noWhatsAppMovesCameraUp() {
        List<List<String>> p = pagesOf(list("phone", "photos", "ask", "radio", "camera", "lupa"), null);
        eq(p.size(), 1);
        eq(p.get(0), list("phone", "photos", "ask", "radio", "camera", "lupa"));
        p = pagesOf(list("phone", "photos", "ask", "radio", "camera", "lupa", "bank"), null);
        eq(p.get(0), list("phone", "photos", "ask", "radio", "camera", "more"));
        eq(p.get(1), list("lupa", "bank"));
    }

    /** Fewer than 6: no MÁS COSAS and nothing added to fill a cell (no parity filler). */
    private static void sixOrFewerHaveNoMore() {
        List<List<String>> p = pagesOf(list("phone", "photos", "ask", "camera", "lupa"), null);
        eq(p.size(), 1);
        eq(p.get(0), list("phone", "photos", "ask", "camera", "lupa"));
    }

    /** URGENCIA (when on) goes on page 2 after MI BANCO; family buttons follow. */
    private static void urgentAfterBankOnPage2() {
        List<List<String>> p = pagesOf(list("phone", "whatsapp", "photos", "ask", "radio", "camera", "lupa",
                "bank", "sos", "custom:tv1"), null);
        eq(p.get(0), list("phone", "whatsapp", "photos", "ask", "radio", "more"));
        eq(p.get(1), list("camera", "lupa", "bank", "sos", "custom:tv1"));
    }

    /** The family's order wins; unknown keys and «more» in it are ignored; the rest keep the default. */
    private static void familyOrderWins() {
        List<String> present = list("phone", "whatsapp", "photos", "ask", "radio", "camera", "lupa");
        List<List<String>> p = pagesOf(present, list("camera", "phone", "gone", "more", "lupa"));
        eq(p.get(0), list("camera", "phone", "lupa", "whatsapp", "photos", "more"));
        eq(p.get(1), list("ask", "radio"));
    }

    /** At most 10 content tiles: 5 + MÁS COSAS, then 5. */
    private static void tenAtMost() {
        List<String> present = new ArrayList<>(list("phone", "whatsapp", "photos", "ask", "radio", "camera",
                "lupa", "bank", "sos", "custom:a", "custom:b"));
        List<String> ordered = Tile.orderKeys(present, null);
        eq(ordered.size(), Tile.MAX_TILES);
        List<List<String>> p = Tile.pages(ordered);
        eq(p.get(0).size(), Tile.PAGE_CELLS);
        eq(p.get(1).size(), Tile.PAGE_CELLS - 1);
        eq(p.get(0).get(Tile.PAGE_CELLS - 1), Tile.KEY_MORE);
    }

    /** INTERNET on (default): page 1 unchanged (D15); page 2 is CÁMARA, LUPA, INTERNET. */
    private static void internetAfterLupa() {
        List<String> present = withInternet(list("phone", "whatsapp", "photos", "ask", "radio", "camera", "lupa"), true);
        List<List<String>> p = pagesOf(present, null);
        eq(p.get(0), list("phone", "whatsapp", "photos", "ask", "radio", "more"));
        eq(p.get(1), list("camera", "lupa", "internet"));
    }

    /** No WhatsApp: 7 tiles, so MÁS COSAS appears and LUPA moves to page 2 with INTERNET. */
    private static void internetWithoutWhatsApp() {
        List<String> present = withInternet(list("phone", "photos", "ask", "radio", "camera", "lupa"), true);
        List<List<String>> p = pagesOf(present, null);
        eq(p.get(0), list("phone", "photos", "ask", "radio", "camera", "more"));
        eq(p.get(1), list("lupa", "internet"));
    }

    /** With 10 tiles (family buttons included) INTERNET stays available and every family button stays. */
    private static void internetNeverPushesOutAFamilyButton() {
        List<String> ten = list("phone", "whatsapp", "photos", "ask", "radio", "camera", "lupa",
                "custom:a", "custom:b", "custom:c");
        List<String> present = withInternet(ten, true);
        eq(present.size(), 11);
        List<String> shown = Tile.orderKeys(present, null);
        eq(shown.containsAll(list("custom:a", "custom:b", "custom:c")), true);
        eq(shown.contains(Tile.KEY_INTERNET), true);
        shown.add("youtube");
        shown.add("maps");
        List<List<String>> full = pagesOf(shown, null);
        eq(full.size(), 3);
        eq(full.get(1), list("camera", "lupa", "custom:a", "custom:b", "custom:c", "more"));
        eq(full.get(2), list("internet", "youtube", "maps"));
        // The family's order never lists it: it still comes after their buttons.
        List<String> nine = withInternet(list("phone", "whatsapp", "photos", "ask", "radio", "camera", "lupa",
                "custom:a", "custom:b"), true);
        List<String> ordered = Tile.orderKeys(nine, list("custom:b", "phone"));
        eq(ordered.get(ordered.size() - 1), Tile.KEY_INTERNET);
    }

    /** Switched off: exactly today's home. */
    private static void internetOffIsTodaysHome() {
        List<String> today = list("phone", "whatsapp", "photos", "ask", "radio", "camera", "lupa");
        eq(withInternet(today, false), today);
        eq(pagesOf(withInternet(today, false), null), pagesOf(today, null));
    }

    /** On for a new phone; off for a phone updated from an older version that was already set up. */
    private static List<String> withInternet(List<String> present, boolean on) {
        List<String> out = new ArrayList<>(present);
        if (Tile.addsInternet(present.size(), on)) out.add(Tile.KEY_INTERNET);
        return out;
    }

    private static List<List<String>> pagesOf(List<String> present, List<String> family) {
        return Tile.pages(Tile.orderKeys(present, family == null ? Collections.emptyList() : family));
    }

    private static List<String> list(String... s) {
        return Arrays.asList(s);
    }

    private static void eq(Object got, Object want) {
        if (!got.equals(want)) {
            failures++;
            System.out.println("FAIL: got " + got + ", want " + want);
        }
    }
}
