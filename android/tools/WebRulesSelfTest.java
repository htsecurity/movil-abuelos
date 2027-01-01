package org.abueloos.os;

import java.net.IDN;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/** Plain-JVM checks for the browser's rules (WebRules): schemes, hosts, lookalikes, speech, search. */
public final class WebRulesSelfTest {
    private static int failures = 0;
    private static final Set<String> BLOCKED = WebRules.parseBlockList(
            "# comment line\n doubleclick.net \n\ntaboola.com # trailing comment\nBAD HOST\n");

    public static void main(String[] args) {
        schemes();
        httpsUpgrade();
        hosts();
        blockList();
        apk();
        officialAndLookalikes();
        mustNotFlag();
        callWindow();
        callNow();
        backKey();
        speechToAddress();
        searchUrl();
        whatsApp();
        frames();
        frameVerdicts();
        documentRequests();
        refererVerdicts();
        pageMarks();
        if (failures > 0) {
            System.out.println("WEB RULES SELFTEST FAILED: " + failures);
            System.exit(1);
        }
        System.out.println("WEB RULES SELFTEST OK");
    }

    private static WebRules.Verdict judge(String url) {
        return WebRules.judge(url, WebRules.Call.NONE, BLOCKED, false);
    }

    private static void schemes() {
        for (String url : new String[]{"javascript:alert(1)", "file:///sdcard/x.html", "content://media/1",
                "intent://scan/#Intent;scheme=zxing;package=com.x;end", "market://details?id=com.x",
                "tel:600111222", "mailto:a@b.es", "sms:600111222", "geo:40,3", "whatsapp://send?phone=1",
                "chrome://crash", "data:text/html,hola", "ftp://x.es/a", "nothing-at-all"}) {
            eq("scheme refused " + url, judge(url), WebRules.Verdict.OTHER_APP);
        }
        eq("about:blank loads", judge("about:blank"), WebRules.Verdict.LOAD);
        eq("https loads", judge("https://www.rtve.es/noticias/"), WebRules.Verdict.LOAD);
        eq("upper-case scheme", judge("HTTPS://www.rtve.es/"), WebRules.Verdict.LOAD);
    }

    private static void httpsUpgrade() {
        eq("http upgraded", judge("http://example.com/a?b=1"), WebRules.Verdict.UPGRADE);
        eq("https form", WebRules.toHttps("http://example.com/a?b=1"), "https://example.com/a?b=1");
        eq("https untouched", WebRules.toHttps("https://example.com/"), "https://example.com/");
        eq("http without host", judge("http:///x"), WebRules.Verdict.NOT_SECURE);
        eq("dev host on dev build", WebRules.judge("http://10.0.2.2:8000/t.html", WebRules.Call.NONE, BLOCKED, true),
                WebRules.Verdict.LOAD);
        eq("dev host on release build", WebRules.judge("http://10.0.2.2:8000/t.html", WebRules.Call.NONE, BLOCKED, false),
                WebRules.Verdict.UPGRADE);
        eq("other http host on dev build", WebRules.judge("http://example.com/", WebRules.Call.NONE, BLOCKED, true),
                WebRules.Verdict.UPGRADE);
    }

    private static void hosts() {
        eq("host lower case", WebRules.host("https://WWW.Example.COM/x"), "www.example.com");
        eq("trailing dot", WebRules.host("https://caixabank.es./"), "caixabank.es");
        eq("port dropped", WebRules.host("https://example.com:8443/x"), "example.com");
        eq("user info host", WebRules.host("https://caixabank.es@evil.com/"), "evil.com");
        eq("user info flagged", judge("https://caixabank.es@evil.com/"), WebRules.Verdict.LOOKALIKE_OTHER);
        eq("odd query still parses", WebRules.host("https://example.com/s?q=a|b{c}"), "example.com");
        eq("registrable", WebRules.registrable("a.b.example.co.uk"), "example.co.uk");
        eq("registrable gob.es", WebRules.registrable("sede.agenciatributaria.gob.es"), "agenciatributaria.gob.es");
        eq("registrable com.es", WebRules.registrable("www.tienda.com.es"), "tienda.com.es");
        eq("registrable plain", WebRules.registrable("www.elpais.com"), "elpais.com");
        eq("https without host", judge("https:///x"), WebRules.Verdict.NOT_SECURE);
    }

    private static void blockList() {
        eq("list parsed", BLOCKED.size(), 2);
        yes("subdomain blocked", WebRules.isBlocked("a.b.doubleclick.net", BLOCKED));
        yes("domain blocked", WebRules.isBlocked("doubleclick.net", BLOCKED));
        no("lookalike suffix not blocked", WebRules.isBlocked("notdoubleclick.net", BLOCKED));
        no("prefix not blocked", WebRules.isBlocked("doubleclick.net.evil.com", BLOCKED));
        eq("main page on the list", judge("https://cdn.taboola.com/x"), WebRules.Verdict.AD);
        yes("resource blocked", WebRules.blocksResource("https://ad.doubleclick.net/x.js", BLOCKED));
        no("resource allowed", WebRules.blocksResource("https://www.elpais.com/x.js", BLOCKED));
        no("data resource left alone", WebRules.blocksResource("data:image/png;base64,AA", BLOCKED));
    }

    private static void apk() {
        eq("apk refused", judge("https://example.com/files/App.APK"), WebRules.Verdict.DOWNLOAD);
        eq("apk with query", judge("https://example.com/a.apk?v=2"), WebRules.Verdict.DOWNLOAD);
        eq("apk word in query only", judge("https://example.com/a?file=apk"), WebRules.Verdict.LOAD);
        yes("apk resource", WebRules.blocksResource("https://example.com/x.apk", BLOCKED));
    }

    private static void officialAndLookalikes() {
        yes("caixabank official", WebRules.isOfficial("www.caixabank.es"));
        yes("aeat official", WebRules.isOfficial("sede.agenciatributaria.gob.es"));
        eq("official bank loads", judge("https://www.bbva.es/"), WebRules.Verdict.LOAD);
        look("brand piece on another domain", "caixabank.es.evil.com", WebRules.Look.BANK);
        look("brand inside a word", "micaixabank-online.com", WebRules.Look.BANK);
        look("hyphenated brand", "caixa-bank.net", WebRules.Look.BANK);
        look("short name as a piece", "bbva-verificacion.com", WebRules.Look.BANK);
        look("ing as a piece", "ing.es-clientes.info", WebRules.Look.BANK);
        look("same name, other ending", "bizum.net", WebRules.Look.BANK);
        look("one letter off", "caixabamk.es", WebRules.Look.BANK);
        look("digit for a letter", "c0rreos.es", WebRules.Look.OTHER);
        look("correos piece", "correos-envio.com", WebRules.Look.OTHER);
        look("dgt piece", "dgt-multas.com", WebRules.Look.OTHER);
        look("aeat piece", "aeat.devolucion-renta.com", WebRules.Look.OTHER);
        look("seguridad social", "seguridadsocial-cita.es", WebRules.Look.OTHER);
        String cyrillic = IDN.toASCII("сaixabank.es"); // the first letter is Cyrillic
        look("punycode homograph " + cyrillic, cyrillic, WebRules.Look.BANK);
        // Santander and Sabadell are whole pieces too (review 2026-12-11: these loaded with no warning).
        for (String h : new String[]{"santander-seguridad.com", "clientes-santander.es",
                "santander.verificacion-acceso.com", "particulares-santander.net", "sabadell-online.com",
                "revolut-verificacion.com", "santander.es.evil.com"}) {
            look("bank name as a piece: " + h, h, WebRules.Look.BANK);
            yes("lookalike counts as a bank in a call: " + h, WebRules.isBankOrPayment(h));
        }
        // Review 2026-12-11: glued names, more banks, government fakes, short-name typos.
        for (String h : new String[]{"bbvanet-clientes.com", "bbvaonline.es", "clientesbbva.com",
                "santanderclientes.com", "micaixa-online.com", "caixaonline.net", "abancaonline.com",
                "unicajaonline.es", "kutxaonline.com", "ibercajaonline.net", "cajamaronline.com",
                "revolutsecure.com", "sabadellonline.com", "micaixa.com", "ingdirect-seguridad.com",
                "n26-login.com", "n26.verificacion.com", "wizink-tarjeta.com", "cajarural-seguridad.com",
                "laboralkutxa-seguro.com", "bankia-clientes.com", "liberbank-online.com", "bbvva.com",
                "paypai.com", "bankia.net", "ingdirect.com"}) {
            look("bank fake: " + h, h, WebRules.Look.BANK);
            eq("bank fake refused in a call too: " + h, WebRules.judge("https://" + h + "/",
                    WebRules.Call.NOW, BLOCKED, false), WebRules.Verdict.LOOKALIKE_BANK);
        }
        for (String h : new String[]{"dgtmultas.com", "multasdgt.com", "aeatdevolucion.com"}) {
            look("office fake: " + h, h, WebRules.Look.OTHER);
        }
        // Look-alike «i» letters (Cyrillic і, dotless ı, the digit 1) read as i, not as l.
        for (String h : new String[]{"\u0456ng.es", "\u0131ng.es", "b1zum.es", "b\u0456zum.es",
                "ca\u0456xa-seguro.com", "un\u0456caja.es", "1ng.es", "paypa1.com", "ibercaja-seguro.net"}) {
            String ascii = IDN.toASCII(h, IDN.ALLOW_UNASSIGNED);
            look("i look-alike: " + ascii, ascii, WebRules.Look.BANK);
            eq("i look-alike refused: " + ascii, judge("https://" + ascii + "/"), WebRules.Verdict.LOOKALIKE_BANK);
        }
        eq("lookalike bank refused", judge("https://caixabank-seguro.com/login"), WebRules.Verdict.LOOKALIKE_BANK);
        eq("lookalike other refused", judge("https://correos-paquete.top/"), WebRules.Verdict.LOOKALIKE_OTHER);
    }

    /**
     * Real sites that must keep working (a false lookalike has no «continue» key); also checked as
     * a Referer.
     */
    private static final String[] MUST_NOT_FLAG = {"www.santander.es", "www.fundacionlacaixa.org", "caixaforum.es",
                "www.fundacionbbva.es", "www.shopping.com", "www.elcorteingles.es", "www.ingles.com",
                "www.evolution.com", "www.dgtravel.com", "www.correas.es", "www.elpais.com",
                "es.wikipedia.org", "www.20minutos.es", "www.correosexpress.es", "sede.dgt.gob.es",
                "www.laboralkutxa.com", "www.grupocajarural.es", "www.restaurante-la-hacienda.es",
                "www.ing.es", "www.paypal.com", "bizum.com", "html.duckduckgo.com",
                // The cities and the banks' own sites in other countries (all official or excepted).
                "web.sabadell.cat", "ajsabadell.cat", "www.santander.co.uk", "www.santander.pt",
                "www.santander.com.mx", "www.openbank.de", "www.bancsabadell.com", "www.bancsabadell.es",
                "www.deutsche-bank.de", "www.db.com", "www.targobank.de", "revolut.me", "www.cajamar.com",
                "www.kutxabank.com", "www.abanca.es", "www.ibercaja.com", "www.unicaja.es", "colonya.es",
                "www.colonya.com",
                // Ordinary words and names that contain a bank's letters but are not it.
                "www.santanderina.com", "www.sabadellenc.cat", "www.revolution.com",
                // Names inside a word with no scam word next to them: places, clubs, foundations
                // and the banks' own other sites (review 2026-12-11).
                "www.racingdesantander.com", "turismodesantander.com", "www.bbvaresearch.com",
                "www.bbvaopenmind.com", "www.fundacionibercaja.es", "www.fundacionunicaja.com",
                "www.kutxafundazioa.eus", "cajamarca.gob.pe", "www.revolutionradio.es", "www.dgtravel.com",
                "www.caixa.gov.br", "www.bankia.es", "www.liberbank.es", "www.ingdirect.es",
                "www.santanderseguros.es", "www.santanderconsumer.es", "www.wizink.es", "n26.com",
                "www.ingenieros.es", "www.lingotes.com", "www.cajaruraldesoria.com", "www.bunq.com",
                "www.ayto-santander.es", "correosmarket.es",
                // The companies' own sites the look-alike rule used to over-match (repair 2026-12-11):
                // PayPal's asset server and short links, CaixaBank's Catalan site, and the banks' own
                // top-level domains.
                "www.paypalobjects.com", "paypalobjects.com", "www.paypal.me", "paypal.me",
                "www.caixabank.cat", "www.bbva", "group.bbva", "www.lacaixa", "obrasocial.lacaixa"};

    private static void mustNotFlag() {
        for (String h : MUST_NOT_FLAG) {
            look("not a lookalike: " + h, h, WebRules.Look.NONE);
        }
        no("santander city not a bank", WebRules.isBankOrPayment("www.santander.es"));
        officialAdditions();
    }

    /** Repair 2026-12-11 (D1): the over-matched official sites are official, not exempted per page. */
    private static void officialAdditions() {
        for (String h : new String[]{"www.paypalobjects.com", "paypal.me", "www.caixabank.cat"}) {
            yes("official: " + h, WebRules.isOfficial(h));
            yes("official is a bank or payment site: " + h, WebRules.isBankOrPayment(h));
        }
        // A bank's own top-level domain: only the bank registers names under it.
        for (String h : new String[]{"www.bbva", "group.bbva", "a.b.bbva", "www.lacaixa", "www.bbva."}) {
            yes("brand TLD official: " + h, WebRules.isOfficial(h));
            yes("brand TLD is a bank: " + h, WebRules.isBankOrPayment(h));
            eq("brand TLD loads with no call: " + h, judge("https://" + h + "/"), WebRules.Verdict.LOAD);
            eq("brand TLD closed in a call: " + h, WebRules.judge("https://" + h + "/", WebRules.Call.NOW, BLOCKED,
                    false), WebRules.Verdict.IN_CALL);
        }
        // The same names under any other ending, or as a piece of another host, stay fakes. .santander
        // and .caixa are not in the root zone any more: nobody vouches for them, so they stay fakes too.
        for (String h : new String[]{"www.bbva.net", "bbva.bbva-seguro.net", "www.bbva.evil.com", "login.bbva.top",
                "lacaixa.app", "www.lacaixa.es.evil.com", "www.santander", "www.caixa", "paypalobjects.net",
                "paypal.me.evil.com", "caixabank.cat.evil.com", "caixabamk.cat", "paypa1objects.com"}) {
            look("still a fake: " + h, h, WebRules.Look.BANK);
            eq("still refused: " + h, judge("https://" + h + "/"), WebRules.Verdict.LOOKALIKE_BANK);
        }
        no("a bare brand name is no host of the brand", WebRules.isOfficial("bbva"));
        no("an empty label before the brand TLD", WebRules.isOfficial("www..bbva"));
        no("nothing before the brand TLD", WebRules.isOfficial(".bbva"));
    }

    private static void callWindow() {
        yes("bank is bank", WebRules.isBankOrPayment("www.bancosantander.es"));
        yes("payment is bank", WebRules.isBankOrPayment("www.paypal.com"));
        no("news is not bank", WebRules.isBankOrPayment("www.elpais.com"));
        eq("bank in a call", WebRules.judge("https://www.ing.es/", WebRules.Call.NOW, BLOCKED, false),
                WebRules.Verdict.IN_CALL);
        eq("bank just after a call", WebRules.judge("https://www.ing.es/", WebRules.Call.JUST_ENDED, BLOCKED, false),
                WebRules.Verdict.AFTER_CALL);
        eq("bank with no call", WebRules.judge("https://www.ing.es/", WebRules.Call.NONE, BLOCKED, false),
                WebRules.Verdict.LOAD);
        eq("news in a call", WebRules.judge("https://www.marca.com/", WebRules.Call.NOW, BLOCKED, false),
                WebRules.Verdict.LOAD);
        // Banks and neobanks that loaded during a call before the list grew (review 2026-12-11).
        for (String url : new String[]{"https://app.revolut.com/", "https://www.ibercajadirecto.com/",
                "https://n26.com/", "https://www.deutsche-bank.es/", "https://www.targobank.es/",
                "https://www.cajasur.es/", "https://www.bancomediolanum.es/", "https://www.selfbank.es/",
                "https://www.cajaruraldenavarra.com/", "https://www.bancsabadell.com/",
                "https://www.santander.co.uk/", "https://www.myinvestor.es/"}) {
            eq("closed in a call: " + url, WebRules.judge(url, WebRules.Call.NOW, BLOCKED, false),
                    WebRules.Verdict.IN_CALL);
            look("official, not a lookalike: " + url, WebRules.host(url), WebRules.Look.NONE);
        }
        eq("in call now", WebRules.callState(true, 0, 1000), WebRules.Call.NOW);
        eq("in call now after an old one", WebRules.callState(true, 100_000, 160_000), WebRules.Call.NOW);
        eq("1 min after", WebRules.callState(false, 100_000, 160_000), WebRules.Call.JUST_ENDED);
        eq("3 min after", WebRules.callState(false, 100_000, 280_000), WebRules.Call.NONE);
        eq("no call ever", WebRules.callState(false, 0, 50_000), WebRules.Call.NONE);
        eq("clock went back", WebRules.callState(false, 100_000, 50_000), WebRules.Call.NONE);
        // The call card follows the phone (a new call over «ACABAS DE COLGAR» included).
        eq("card: call ends", WebRules.callCardChange(WebRules.Call.NOW, WebRules.Call.JUST_ENDED),
                WebRules.Call.JUST_ENDED);
        eq("card: new call after hanging up", WebRules.callCardChange(WebRules.Call.JUST_ENDED, WebRules.Call.NOW),
                WebRules.Call.NOW);
        eq("card: same call", WebRules.callCardChange(WebRules.Call.NOW, WebRules.Call.NOW), null);
        eq("card: window over, kept", WebRules.callCardChange(WebRules.Call.JUST_ENDED, WebRules.Call.NONE), null);
        eq("card: no call card", WebRules.callCardChange(null, WebRules.Call.NOW), null);
        callStamp();
    }

    /** Review 2026-12-11: the window starts when a call is seen over, not at the last look during it. */
    private static void callStamp() {
        eq("stamp: call now", WebRules.callSeenAt(true, false, true, 0, 5_000), 5_000L);
        eq("stamp: call goes on", WebRules.callSeenAt(true, true, true, 5_000, 9_000), 9_000L);
        eq("stamp: no call, none before", WebRules.callSeenAt(false, false, true, 0, 9_000), 0L);
        eq("stamp: no call, old one kept", WebRules.callSeenAt(false, false, true, 5_000, 900_000), 5_000L);
        // A 10-minute call seen only at its start (mode listener): its end starts the window.
        eq("stamp: long call just ended", WebRules.callSeenAt(false, true, true, 60_000, 660_000), 660_000L);
        eq("stamp: window from the end", WebRules.callState(false,
                WebRules.callSeenAt(false, true, true, 60_000, 660_000), 720_000), WebRules.Call.JUST_ENDED);
        // Remembered from a process that died: trusted only if seen less than 2 minutes ago.
        eq("stamp: restart, call seen 30 s ago", WebRules.callSeenAt(false, true, false, 100_000, 130_000), 130_000L);
        eq("stamp: restart, call seen 1 h ago", WebRules.callSeenAt(false, true, false, 100_000, 3_700_000), 100_000L);
        eq("stamp: clock went back", WebRules.callSeenAt(false, true, true, 100_000, 50_000), 100_000L);
    }

    /** Owner decision B1: fail closed only when the permission is held and Telecom still throws. */
    private static void callNow() {
        final int normal = WebRules.AUDIO_MODE_NORMAL;
        final int[] callModes = {WebRules.AUDIO_MODE_RINGTONE, WebRules.AUDIO_MODE_IN_CALL,
                WebRules.AUDIO_MODE_IN_COMMUNICATION, WebRules.AUDIO_MODE_CALL_SCREENING,
                WebRules.AUDIO_MODE_CALL_REDIRECT, WebRules.AUDIO_MODE_COMMUNICATION_REDIRECT};
        // AudioManager's public values (MODE_RINGTONE 1, MODE_IN_CALL 2, MODE_IN_COMMUNICATION 3,
        // MODE_CALL_SCREENING 4, MODE_CALL_REDIRECT 5, MODE_COMMUNICATION_REDIRECT 6): the copies
        // in WebRules must not drift.
        StringBuilder values = new StringBuilder();
        for (int m : callModes) values.append(m).append(',');
        eq("mode values", values.toString() + normal, "1,2,3,4,5,6,0");
        // No permission (a public install holding only the browser role): the audio mode alone.
        for (WebRules.Telecom t : WebRules.Telecom.values()) {
            eq("no permission, normal mode, Telecom " + t + ": no call",
                    WebRules.callNow(false, t, normal), check(false, WebRules.CallSource.NONE, true));
        }
        for (int m : callModes) {
            eq("no permission, call mode " + m, WebRules.callNow(false, WebRules.Telecom.NOT_ASKED, m),
                    check(true, WebRules.CallSource.AUDIO_MODE, true));
        }
        // With the permission: Telecom first, its error fails closed, else the audio mode decides.
        eq("permission, Telecom threw", WebRules.callNow(true, WebRules.Telecom.ERROR, normal),
                check(true, WebRules.CallSource.TELECOM_ERROR, false));
        eq("permission, Telecom call", WebRules.callNow(true, WebRules.Telecom.CALL, normal),
                check(true, WebRules.CallSource.TELECOM, false));
        eq("permission, Telecom call, call mode", WebRules.callNow(true, WebRules.Telecom.CALL,
                WebRules.AUDIO_MODE_IN_CALL), check(true, WebRules.CallSource.TELECOM, false));
        eq("permission, no Telecom call, normal mode", WebRules.callNow(true, WebRules.Telecom.NO_CALL, normal),
                check(false, WebRules.CallSource.NONE, false));
        for (int m : callModes) {
            eq("permission, no Telecom call, call mode " + m, WebRules.callNow(true, WebRules.Telecom.NO_CALL, m),
                    check(true, WebRules.CallSource.AUDIO_MODE, false));
        }
        // Not a call: invalid or current mode, and values Android has not defined.
        for (int m : new int[]{-2, -1, 7, 99}) {
            no("mode " + m + " is not a call", WebRules.isCallAudioMode(m));
            eq("no permission, mode " + m, WebRules.callNow(false, WebRules.Telecom.NOT_ASKED, m).call, false);
            eq("permission, no Telecom call, mode " + m, WebRules.callNow(true, WebRules.Telecom.NO_CALL, m).call, false);
        }
        yes("log text names the audio-only source",
                WebRules.callNow(false, WebRules.Telecom.NOT_ASKED, normal).toString().contains("audio mode only"));
    }

    private static WebRules.CallCheck check(boolean call, WebRules.CallSource source, boolean audioOnly) {
        return new WebRules.CallCheck(call, source, audioOnly);
    }

    /** Owner decision B2: every link starts with an empty history, so ATRÁS on its first page closes. */
    private static void backKey() {
        WebRules.Screen page = WebRules.Screen.BROWSE;
        // Arguments: screen, card shown, WebView exists, page open, history to go back, link from another app.
        eq("link, first page: back to the sending app", WebRules.back(page, false, true, true, false, true),
                WebRules.Back.CLOSE);
        eq("link, a page further: page history", WebRules.back(page, false, true, true, true, true),
                WebRules.Back.HISTORY);
        eq("link refused or during a call (card, no page): back to the sending app",
                WebRules.back(page, true, true, false, false, true), WebRules.Back.CLOSE);
        eq("card over an open page: the page again", WebRules.back(page, true, true, true, true, true),
                WebRules.Back.UNCOVER_PAGE);
        eq("her search, first page: the search card", WebRules.back(page, false, true, true, false, false),
                WebRules.Back.TO_SEARCH);
        eq("her search, a page further: page history", WebRules.back(page, false, true, true, true, false),
                WebRules.Back.HISTORY);
        eq("her search refused (card, no page): the search card",
                WebRules.back(page, true, true, false, false, false), WebRules.Back.TO_SEARCH);
        eq("card after a crash (no WebView): close", WebRules.back(page, true, false, true, false, false),
                WebRules.Back.CLOSE);
        eq("tile: search card with nothing open closes", WebRules.back(WebRules.Screen.SEARCH, false, false, false,
                false, false), WebRules.Back.CLOSE);
        eq("search card with a page open: the page", WebRules.back(WebRules.Screen.SEARCH, false, true, true, false,
                true), WebRules.Back.TO_PAGE);
        eq("typing: the search card", WebRules.back(WebRules.Screen.TYPING, false, true, true, true, true),
                WebRules.Back.TO_SEARCH);
    }

    private static void speechToAddress() {
        eq("el pais punto com", WebRules.addressFor("el país punto com"), "https://elpais.com/");
        eq("El País", WebRules.addressFor("El País"), "https://elpais.com/");
        eq("typed domain", WebRules.addressFor("marca.com"), "https://www.marca.com/");
        eq("typed www", WebRules.addressFor("www.marca.com"), "https://www.marca.com/");
        eq("typed full address", WebRules.addressFor("https://www.marca.com/futbol"), "https://www.marca.com/futbol");
        eq("http typed upgraded", WebRules.addressFor("http://www.marca.com/futbol"), "https://www.marca.com/futbol");
        eq("abre el mundo", WebRules.addressFor("abre el mundo"), "https://www.elmundo.es/");
        eq("wide gaps", WebRules.addressFor("abre  el   país   punto  com"), "https://elpais.com/");
        long start = System.nanoTime();
        eq("a long gap", WebRules.addressFor("a" + " ".repeat(60_000) + "b"), null);
        eq("a long gap is read at once", (System.nanoTime() - start) / 1_000_000 < 2_000, true);
        eq("veinte minutos", WebRules.addressFor("veinte minutos"), "https://www.20minutos.es/");
        eq("wikipedia", WebRules.addressFor("Wikipedia"), "https://es.wikipedia.org/");
        eq("hacienda", WebRules.addressFor("hacienda"), "https://sede.agenciatributaria.gob.es/");
        eq("bare as is a search", WebRules.addressFor("as"), null);
        eq("unknown domain is a search", WebRules.addressFor("caixabank-seguro.com"), null);
        eq("bank domain is a search", WebRules.addressFor("caixabank.es"), null);
        eq("question is a search", WebRules.addressFor("recetas de cocina"), null);
        eq("typosquat is a search", WebRules.addressFor("elpais.co"), null);
        eq("user info is a search", WebRules.addressFor("elpais.com@evil.com"), null);
        eq("title of a known site", WebRules.siteTitle("www.elpais.com"), "EL PAÍS");
        eq("title of wikipedia", WebRules.siteTitle("es.wikipedia.org"), "WIKIPEDIA");
        eq("no title for others", WebRules.siteTitle("www.example.com"), null);
    }

    private static void searchUrl() {
        String u = WebRules.searchUrl("  tiempo   en Ávila ");
        eq("search url", u, "https://html.duckduckgo.com/html/?q=tiempo+en+%C3%81vila&kl=es-es&kp=1");
        no("no ads switch", u.contains("k1="));
        eq("search url loads", judge(u), WebRules.Verdict.LOAD);
    }

    private static void whatsApp() {
        eq("wa.me number", WebRules.whatsAppNumber("https://wa.me/34600111222?text=hola"), "34600111222");
        eq("wa.me plus", WebRules.whatsAppNumber("https://wa.me/+34600111222"), "34600111222");
        eq("api send", WebRules.whatsAppNumber("https://api.whatsapp.com/send?phone=34600111222&text=x"), "34600111222");
        eq("api send encoded plus", WebRules.whatsAppNumber("https://api.whatsapp.com/send/?phone=%2B34600111222"),
                "34600111222");
        eq("group invite has no number", WebRules.whatsAppNumber("https://chat.whatsapp.com/AbCdEf"), "");
        eq("business link has no number", WebRules.whatsAppNumber("https://wa.me/message/ABC123"), "");
        eq("not whatsapp", WebRules.whatsAppNumber("https://example.com/34600111222"), null);
        eq("lookalike host is not whatsapp", WebRules.whatsAppNumber("https://wa.me.evil.com/34600111222"), null);
        eq("http wa.me is not handed", WebRules.whatsAppNumber("http://wa.me/34600111222"), null);
        eq("wa.me verdict", judge("https://wa.me/34600111222"), WebRules.Verdict.WHATSAPP);
        // Only a one-person chat link carries a number (review 2026-12-11).
        eq("invite with a phone", WebRules.whatsAppNumber("https://chat.whatsapp.com/AbCdEf?phone=34600111222"), "");
        eq("channel with a phone", WebRules.whatsAppNumber("https://www.whatsapp.com/channel/X?phone=34600111222"), "");
        eq("message link with a phone",
                WebRules.whatsAppNumber("https://api.whatsapp.com/message/X?phone=34600111222"), "");
        eq("two phones", WebRules.whatsAppNumber("https://api.whatsapp.com/send?phone=34600111222&phone=34611222333"),
                "");
        eq("wa.me with a deeper path", WebRules.whatsAppNumber("https://wa.me/34600111222/x"), "");
        eq("api with a user part", WebRules.whatsAppNumber("https://x@api.whatsapp.com/send?phone=34600111222"), "");
        eq("whatsapp home is whatsapp", judge("https://www.whatsapp.com/"), WebRules.Verdict.WHATSAPP);
        eq("chat address", WebRules.whatsAppChatUrl("34600111222"), "https://wa.me/34600111222");
        yes("same number with prefix", WebRules.samePhone("34600111222", "+34 600 11 12 22"));
        yes("same number 0034", WebRules.samePhone("0034600111222", "600111222"));
        no("other number", WebRules.samePhone("34600111223", "600111222"));
        no("last digits alone are not enough", WebRules.samePhone("44600111222", "600111222"));
        no("short numbers never match", WebRules.samePhone("1222", "1222"));
        no("empty contact", WebRules.samePhone("34600111222", ""));
        yes("foreign number in full", WebRules.samePhone("447700900123", "+44 7700 900123"));
    }

    private static void frames() {
        yes("frame https", WebRules.frameMayNavigate("https://x.es/"));
        yes("frame about", WebRules.frameMayNavigate("about:blank"));
        no("frame intent", WebRules.frameMayNavigate("intent://x#Intent;end"));
        no("frame tel", WebRules.frameMayNavigate("tel:600111222"));
        no("frame http", WebRules.frameMayNavigate("http://x.es/"));
    }

    /** Review 2026-12-11 (F1): a frame's document gets the main page's look-alike and call verdicts. */
    private static void frameVerdicts() {
        final WebRules.Call none = WebRules.Call.NONE;
        final WebRules.Call now = WebRules.Call.NOW;
        final WebRules.Call after = WebRules.Call.JUST_ENDED;
        frame("look-alike bank frame", "https://bbvaonline.es/login", true, none, WebRules.Verdict.LOOKALIKE_BANK);
        frame("look-alike bank frame in a call", "https://caixabank-seguro.com/", true, now,
                WebRules.Verdict.LOOKALIKE_BANK);
        frame("look-alike office frame", "https://correos-paquete.top/", true, none, WebRules.Verdict.LOOKALIKE_OTHER);
        frame("look-alike over http too", "http://dgt-multas.com/", true, none, WebRules.Verdict.LOOKALIKE_OTHER);
        frame("bank frame in a call", "https://www.ing.es/", true, now, WebRules.Verdict.IN_CALL);
        frame("bank frame just after a call", "https://www.ing.es/", true, after, WebRules.Verdict.AFTER_CALL);
        frame("bank frame with no call", "https://www.ing.es/", true, none, WebRules.Verdict.LOAD);
        frame("payment frame in a call", "https://www.paypal.com/checkout", true, now, WebRules.Verdict.IN_CALL);
        frame("payment frame just after a call", "https://bizum.com/", true, after, WebRules.Verdict.AFTER_CALL);
        frame("ordinary frame", "https://www.youtube.com/embed/abc", true, none, WebRules.Verdict.LOAD);
        frame("ordinary frame in a call", "https://www.youtube.com/embed/abc", true, now, WebRules.Verdict.LOAD);
        frame("ad frame", "https://ad.doubleclick.net/frame.html", true, none, WebRules.Verdict.AD);
        frame("ad resource", "https://ad.doubleclick.net/x.js", false, none, WebRules.Verdict.AD);
        frame("apk frame", "https://example.com/app.apk", true, none, WebRules.Verdict.DOWNLOAD);
        frame("apk resource", "https://example.com/app.apk?v=2", false, none, WebRules.Verdict.DOWNLOAD);
        // Images, scripts, styles and fetches keep today's rule (the block list only).
        frame("look-alike host resource loads", "https://bbvaonline.es/logo.png", false, none, WebRules.Verdict.LOAD);
        frame("bank resource in a call loads", "https://www.ing.es/app.js", false, now, WebRules.Verdict.LOAD);
        frame("ordinary resource", "https://cdn.elpais.com/x.css", false, none, WebRules.Verdict.LOAD);
        frame("srcdoc frame", "about:srcdoc", true, now, WebRules.Verdict.LOAD);
        frame("data frame", "data:text/html,hola", true, none, WebRules.Verdict.LOAD);
        frame("blob frame", "blob:https://x.es/1", true, none, WebRules.Verdict.LOAD);
        frame("null call counts as none", "https://www.ing.es/", true, null, WebRules.Verdict.LOAD);
        // Only the look-alike and call verdicts stop the page; ads and files stay a silent empty answer.
        for (WebRules.Verdict v : WebRules.Verdict.values()) {
            boolean want = v == WebRules.Verdict.LOOKALIKE_BANK || v == WebRules.Verdict.LOOKALIKE_OTHER
                    || v == WebRules.Verdict.IN_CALL || v == WebRules.Verdict.AFTER_CALL;
            eq("frame refuses the page: " + v, WebRules.refusesPage(v), want);
        }
        // The phone is asked about calls only for a bank or payment document.
        yes("call needed: bank frame", WebRules.frameNeedsCall("https://www.ing.es/", true));
        yes("call needed: payment frame", WebRules.frameNeedsCall("https://www.paypal.com/", true));
        no("call not needed: bank resource", WebRules.frameNeedsCall("https://www.ing.es/app.js", false));
        no("call not needed: ordinary frame", WebRules.frameNeedsCall("https://www.youtube.com/embed/abc", true));
        no("call not needed: look-alike frame", WebRules.frameNeedsCall("https://bbvaonline.es/", true));
        no("call not needed: srcdoc", WebRules.frameNeedsCall("about:srcdoc", true));
    }

    /** What WebView sends: a frame's navigation carries Chromium's frame Accept header. */
    private static void documentRequests() {
        String frameAccept = "text/html,application/xhtml+xml,application/xml;q=0.9,image/avif,image/webp,"
                + "image/apng,*/*;q=0.8,application/signed-exchange;v=b3;q=0.7";
        yes("frame navigation", WebRules.isDocumentRequest(headers("Accept", frameAccept)));
        yes("header name in lower case", WebRules.isDocumentRequest(headers("accept", frameAccept)));
        yes("xhtml only", WebRules.isDocumentRequest(headers("Accept", "application/xhtml+xml")));
        no("image", WebRules.isDocumentRequest(headers("Accept",
                "image/avif,image/webp,image/apng,image/svg+xml,image/*,*/*;q=0.8")));
        no("style sheet", WebRules.isDocumentRequest(headers("Accept", "text/css,*/*;q=0.1")));
        no("script or fetch", WebRules.isDocumentRequest(headers("Accept", "*/*")));
        no("json fetch", WebRules.isDocumentRequest(headers("Accept", "application/json, text/plain, */*")));
        yes("fetch asking for html counts (fails toward a document)",
                WebRules.isDocumentRequest(headers("Accept", "text/html, */*; q=0.01")));
        yes("Sec-Fetch-Dest iframe", WebRules.isDocumentRequest(headers2("Accept", "*/*", "Sec-Fetch-Dest", "iframe")));
        yes("Sec-Fetch-Dest frame", WebRules.isDocumentRequest(headers2("Accept", "*/*", "sec-fetch-dest", "Frame")));
        no("Sec-Fetch-Dest image", WebRules.isDocumentRequest(headers2("Accept", "image/*", "Sec-Fetch-Dest", "image")));
        yes("no headers at all (fails toward a document)", WebRules.isDocumentRequest(null));
        yes("no Accept header (fails toward a document)", WebRules.isDocumentRequest(Collections.emptyMap()));
        yes("only a Referer (fails toward a document)", WebRules.isDocumentRequest(headers("Referer", "https://x.es/")));
    }

    /**
     * Repair 2026-12-11 (F1 through a redirect): WebView asks the app only about a frame's first
     * hop, but the page it redirected to still names itself in the Referer of what it fetches.
     */
    private static void refererVerdicts() {
        referer("look-alike bank page", "https://bbvaonline.es/login", WebRules.Verdict.LOOKALIKE_BANK);
        referer("look-alike bank origin only", "https://caixabank-seguro.com/", WebRules.Verdict.LOOKALIKE_BANK);
        referer("look-alike office page", "https://correos-paquete.top/envio?id=1", WebRules.Verdict.LOOKALIKE_OTHER);
        referer("look-alike over http", "http://dgt-multas.com/", WebRules.Verdict.LOOKALIKE_OTHER);
        referer("look-alike with a port", "https://bbvaonline.es:8443/x", WebRules.Verdict.LOOKALIKE_BANK);
        referer("official bank page", "https://www.bbva.es/particulares", WebRules.Verdict.LOAD);
        referer("payment page", "https://www.paypal.com/checkout", WebRules.Verdict.LOAD);
        referer("ordinary page", "https://elpais.com/", WebRules.Verdict.LOAD);
        referer("no Referer", null, WebRules.Verdict.LOAD);
        referer("empty Referer", "", WebRules.Verdict.LOAD);
        referer("garbage Referer", "no es una dirección", WebRules.Verdict.LOAD);
        referer("non-web Referer", "about:blank", WebRules.Verdict.LOAD);
        referer("data Referer", "data:text/html,bbvaonline.es", WebRules.Verdict.LOAD);
        // A page or frame that judge() loads can never trip the Referer rule with its own requests.
        for (String h : MUST_NOT_FLAG) {
            String url = "https://" + h + "/";
            if (judge(url) == WebRules.Verdict.LOAD) referer("own requests of " + h, url, WebRules.Verdict.LOAD);
        }
        // No exemption list any more (review 2026-12-11, R1): a style sheet on PayPal's asset server
        // naming itself as its fonts' Referer loads because that host is official, and a look-alike
        // is refused whatever else the page loaded.
        referer("PayPal's asset server", "https://www.paypalobjects.com/web/res/a.css", WebRules.Verdict.LOAD);
        referer("look-alike, whatever the page fetched", "https://bbvaonline.es/login",
                WebRules.Verdict.LOOKALIKE_BANK);
        refererInCall();
        eq("Referer header in any case", WebRules.header(headers("referer", "https://x.es/"), "Referer"),
                "https://x.es/");
        eq("Referer header as sent", WebRules.header(headers("Referer", "https://x.es/"), "referer"), "https://x.es/");
        eq("no Referer header", WebRules.header(headers("Accept", "*/*"), "Referer"), null);
        eq("no header map", WebRules.header(null, "Referer"), null);
    }

    /**
     * Review 2026-12-11 (R3): a frame that redirects to a real bank or payment page during a call or
     * the 2 minutes after it stops the page; with no call it loads (and is marked as a bank frame).
     */
    private static void refererInCall() {
        final WebRules.Call none = WebRules.Call.NONE;
        final WebRules.Call now = WebRules.Call.NOW;
        final WebRules.Call after = WebRules.Call.JUST_ENDED;
        refererCall("bank in a call", "https://www.ing.es/particulares", now, WebRules.Verdict.IN_CALL);
        refererCall("bank just after a call", "https://www.ing.es/", after, WebRules.Verdict.AFTER_CALL);
        refererCall("bank with no call (a bank main page loads)", "https://www.bbva.es/particulares", none,
                WebRules.Verdict.LOAD);
        refererCall("payment in a call", "https://www.paypal.com/checkout", now, WebRules.Verdict.IN_CALL);
        refererCall("payment just after a call", "https://bizum.com/", after, WebRules.Verdict.AFTER_CALL);
        refererCall("bank origin only in a call", "https://www.caixabank.es", now, WebRules.Verdict.IN_CALL);
        refererCall("bank over http in a call", "http://www.ing.es/", now, WebRules.Verdict.IN_CALL);
        refererCall("brand TLD in a call", "https://www.bbva/", now, WebRules.Verdict.IN_CALL);
        refererCall("PayPal's asset server in a call", "https://www.paypalobjects.com/a.css", now,
                WebRules.Verdict.IN_CALL);
        refererCall("look-alike in a call stays a look-alike", "https://bbvaonline.es/", now,
                WebRules.Verdict.LOOKALIKE_BANK);
        refererCall("ordinary page in a call", "https://elpais.com/", now, WebRules.Verdict.LOAD);
        refererCall("city of Santander in a call", "https://www.santander.es/", now, WebRules.Verdict.LOAD);
        refererCall("non-web Referer in a call", "about:blank", now, WebRules.Verdict.LOAD);
        refererCall("garbage Referer in a call", "no es una dirección", now, WebRules.Verdict.LOAD);
        refererCall("null call counts as none", "https://www.ing.es/", null, WebRules.Verdict.LOAD);
        // The phone is asked about calls only for a Referer on a real bank or payment site.
        yes("referer call needed: bank", WebRules.refererNeedsCall("https://www.ing.es/x.css"));
        yes("referer call needed: payment", WebRules.refererNeedsCall("https://www.paypal.com/"));
        yes("referer call needed: brand TLD", WebRules.refererNeedsCall("https://www.bbva/"));
        no("referer call not needed: ordinary page", WebRules.refererNeedsCall("https://elpais.com/"));
        no("referer call not needed: look-alike", WebRules.refererNeedsCall("https://bbvaonline.es/"));
        no("referer call not needed: city", WebRules.refererNeedsCall("https://www.santander.es/"));
        no("referer call not needed: non-web", WebRules.refererNeedsCall("about:blank"));
        no("referer call not needed: none", WebRules.refererNeedsCall(null));
        // Every verdict the Referer gives with a call is one that stops the page.
        for (WebRules.Call c : new WebRules.Call[]{now, after}) {
            yes("referer bank verdict stops the page: " + c,
                    WebRules.refusesPage(WebRules.refererVerdict("https://www.ing.es/", c)));
        }
    }

    /**
     * Review 2026-12-11 (R2): a page's frame marks survive its own start, whatever order the network
     * thread and the main thread see things in (WebPageMarks).
     */
    private static void pageMarks() {
        String a = "https://a.es/", b = "https://b.es/", y = "https://y.es/vacio", blank = "about:blank";
        // The new page's frame marks a bank before its commit reaches the main thread.
        WebPageMarks m = new WebPageMarks();
        m.mainRequestLoads(a);
        m.markBankFrame();
        eq("marks: the first commit claims number 1", m.pageCommitted(a), 1L);
        yes("marks: early bank frame survives the commit", m.hasBankFrame());
        // A navigation that never commits (a 204, a download) leaves the page on screen its marks.
        m.mainRequestLoads(y);
        yes("marks: a navigation that never commits keeps the page's bank frame", m.hasBankFrame());
        eq("marks: one request left unclaimed", m.unclaimed(), 1L);
        // The next real page claims by counting: the 204's number, older than its own (fail-safe).
        m.mainRequestLoads(b);
        eq("marks: a commit claims the oldest unclaimed number", m.pageCommitted(b), 2L);
        no("marks: the old page's bank frame made before the 204 no longer counts", m.hasBankFrame());
        // A clean page after a clean page drops the old page's bank frame.
        WebPageMarks n = new WebPageMarks();
        n.mainRequestLoads(a);
        n.pageCommitted(a);
        n.markBankFrame();
        n.mainRequestLoads(b);
        n.pageCommitted(b);
        no("marks: a new page drops the old page's bank frame", n.hasBankFrame());
        // A late request of the old page after the new main request marks the new page too.
        n.mainRequestLoads(a);
        n.markBankFrame();
        n.pageCommitted(a);
        yes("marks: late old-page mark counts for the new page (fail-safe)", n.hasBankFrame());
        // about:blank (a card, dropBankPage) claims nothing and keeps every mark.
        eq("marks: about:blank claims nothing", n.pageCommitted(blank), -1L);
        yes("marks: about:blank keeps the marks", n.hasBankFrame());
        // A web commit with every seen request claimed (a service worker answered it) claims nothing.
        eq("marks: an unseen web page claims nothing", n.pageCommitted(b), -1L);
        yes("marks: an unseen web page keeps the marks", n.hasBankFrame());
        no("marks: nothing marked on a fresh page", new WebPageMarks().hasBankFrame());
        no("marks: an about: request takes no number", requestThenCount(blank));
        lateCallbacks();
        unseenCommits();
        refusals();
    }

    private static boolean requestThenCount(String url) {
        WebPageMarks m = new WebPageMarks();
        m.mainRequestLoads(url);
        return m.unclaimed() > 0;
    }

    /** Review 2026-12-11 (MEDIUM-1): a commit callback that comes late must never claim a newer page's number. */
    private static void lateCallbacks() {
        String a = "https://a.es/", b = "https://b.es/", y = "https://y.es/vacio";
        // S4: A's script sends the main frame to B before A paints; A paints; B's bank frame; B (paint
        // held back) navigates to a 204; B paints.
        WebPageMarks s4 = new WebPageMarks();
        s4.mainRequestLoads(a);
        s4.mainRequestLoads(b);
        s4.pageCommitted(a);
        s4.markBankFrame();
        s4.mainRequestLoads(y);
        s4.pageCommitted(b);
        yes("late: B keeps its bank frame after A's late callback and a 204 (S4)", s4.hasBankFrame());
        // The app's own about:blank (a card) plays A's role: its late callback claims nothing.
        WebPageMarks bl = new WebPageMarks();
        bl.mainRequestLoads(a);
        bl.pageCommitted(a);
        bl.mainRequestLoads(b);
        bl.pageCommitted("about:blank");
        bl.markBankFrame();
        bl.mainRequestLoads(y);
        bl.pageCommitted(b);
        yes("late: about:blank's late callback does not take B's number", bl.hasBankFrame());
        // B navigates to its own address and that answers 204.
        WebPageMarks same = new WebPageMarks();
        same.mainRequestLoads(a);
        same.mainRequestLoads(b);
        same.pageCommitted(a);
        same.markBankFrame();
        same.mainRequestLoads(b);
        same.pageCommitted(b);
        yes("late: a 204 at the page's own address keeps its bank frame", same.hasBankFrame());
        // X redirects (302) to P's address, X's script loads that address again (P); X paints;
        // P's bank frame; P navigates to a 204; P paints. The committed address names no request.
        String r = "https://e.es/r", p = "https://e.es/p";
        WebPageMarks red = new WebPageMarks();
        red.mainRequestLoads(r);
        red.mainRequestLoads(p);
        red.pageCommitted(p);
        red.markBankFrame();
        red.mainRequestLoads(y);
        red.pageCommitted(p);
        yes("late: a redirect to a later request's address does not lose P's bank frame", red.hasBankFrame());
        // A navigation that never commits costs one page of lag at most per such navigation.
        WebPageMarks lag = new WebPageMarks();
        lag.mainRequestLoads(a);
        lag.pageCommitted(a);
        lag.mainRequestLoads(y);
        lag.markBankFrame(); // A's bank frame loads after the 204 was asked for
        lag.mainRequestLoads(b);
        lag.pageCommitted(b);
        yes("lag: the page after a 204 inherits the old page's later marks (fail-safe)", lag.hasBankFrame());
        lag.mainRequestLoads(a);
        lag.pageCommitted(a);
        no("lag: one more clean page drops them", lag.hasBankFrame());
    }

    /**
     * Review 2026-12-11 (third pass, MEDIUM-1): a page whose main-frame request WebView never showed
     * the app (a service worker's answer, an error page blocked before its request) commits, and its
     * commit callback comes late. Model traces (MarksSearch): U/u unseen bank/plain page, E unseen
     * error page, S seen bank page; START of a seen page = mainRequestLoads, STARTED = pageStarting
     * (none for an error page), VIS = pageCommitted.
     */
    private static void unseenCommits() {
        String u = "https://sw.es/", s1 = "https://s1.es/", s2 = "https://s2.es/", e = "https://e.es/";
        // USS: START:0 COMMIT:0 STARTED:0 MARK START:1 VIS:0
        WebPageMarks uss = new WebPageMarks();
        uss.pageStarting(u);
        uss.markBankFrame();
        uss.mainRequestLoads(s1);
        eq("unseen USS: the unseen page's late callback claims nothing", uss.pageCommitted(u), -1L);
        yes("unseen USS: the unseen page keeps its bank frame", uss.hasBankFrame());
        // uSS: START:0 COMMIT:0 STARTED:0 START:1 VIS:0 COMMIT:1 STARTED:1 MARK START:2 VIS:1
        WebPageMarks uSs = new WebPageMarks();
        uSs.pageStarting(u);
        uSs.mainRequestLoads(s1);
        eq("unseen uSS: the unseen page's late callback claims nothing", uSs.pageCommitted(u), -1L);
        uSs.pageStarting(s1);
        uSs.markBankFrame();
        uSs.mainRequestLoads(s2);
        eq("unseen uSS: S1 claims its own number", uSs.pageCommitted(s1), 1L);
        yes("unseen uSS: S1 keeps its bank frame", uSs.hasBankFrame());
        // ESS: START:0 COMMIT:0 START:1 VIS:0 COMMIT:1 STARTED:1 MARK START:2 VIS:1 (no onPageStarted
        // for an error page: it takes S1's number, and S1 claims nothing, a fail-safe lag)
        WebPageMarks ess = new WebPageMarks();
        ess.mainRequestLoads(s1);
        ess.pageCommitted(e);
        ess.pageStarting(s1);
        ess.markBankFrame();
        ess.mainRequestLoads(s2);
        ess.pageCommitted(s1);
        yes("unseen ESS: S1 keeps its bank frame after an unseen error page", ess.hasBankFrame());
        // SUS: START:0 COMMIT:0 STARTED:0 REFUSE START:1 COMMIT:1 STARTED:1 REFUSE
        WebPageMarks sus = new WebPageMarks();
        sus.mainRequestLoads(s1);
        sus.pageStarting(s1);
        yes("unseen SUS: S's refused frame gets its card", sus.firstRefusal());
        sus.pageStarting(u);
        yes("unseen SUS: the unseen page's refused frame gets its card too", sus.firstRefusal());
        // UeS with the cap NOT raised by onReceivedError (errcap.log: raising it reopens the hole):
        // START:0 COMMIT:0 STARTED:0 MARK START:1 ERR:1 VIS:0, then e's error page and S2.
        WebPageMarks ues = new WebPageMarks();
        ues.pageStarting(u);
        ues.markBankFrame();
        ues.mainRequestLoads(e); // its onReceivedError touches no mark
        eq("unseen UeS: the unseen page's late callback claims nothing", ues.pageCommitted(u), -1L);
        yes("unseen UeS: the unseen page keeps its bank frame", ues.hasBankFrame());
        eq("unseen UeS: the error page (no onPageStarted) claims nothing", ues.pageCommitted(e), -1L);
        yes("unseen UeS: the bank frame still counts under the error page (fail-safe)", ues.hasBankFrame());
        ues.mainRequestLoads(s2);
        ues.pageStarting(s2);
        eq("unseen UeS: the next page claims the error page's number (one page of lag)", ues.pageCommitted(s2), 1L);
        no("unseen UeS: the old bank frame no longer counts on the clean page", ues.hasBankFrame());
    }

    private static void refusals() {
        // A refused frame's card shows once per page, again on the next page and after an unseen start.
        WebPageMarks r = new WebPageMarks();
        r.mainRequestLoads("https://x.es/");
        yes("refusal: first of the page", r.firstRefusal());
        no("refusal: second of the same page", r.firstRefusal());
        r.pageCommitted("https://x.es/");
        no("refusal: the page's own commit after its refusal keeps it once", r.firstRefusal());
        r.mainRequestLoads("https://y.es/");
        yes("refusal: next page", r.firstRefusal());
        r.pageCommitted("https://y.es/");
        no("refusal: still once for that page", r.firstRefusal());
        r.pageCommitted("about:blank"); // no main-frame request was seen
        yes("refusal: a page whose request was never seen may show a card again", r.firstRefusal());
    }

    private static void referer(String name, String referer, WebRules.Verdict want) {
        eq("referer: " + name, WebRules.refererVerdict(referer, WebRules.Call.NONE), want);
    }

    private static void refererCall(String name, String referer, WebRules.Call call, WebRules.Verdict want) {
        eq("referer: " + name, WebRules.refererVerdict(referer, call), want);
    }

    private static void frame(String name, String url, boolean document, WebRules.Call call, WebRules.Verdict want) {
        eq(name, WebRules.frameVerdict(url, document, call, BLOCKED), want);
    }

    private static Map<String, String> headers(String name, String value) {
        Map<String, String> h = new HashMap<>();
        h.put(name, value);
        return h;
    }

    private static Map<String, String> headers2(String n1, String v1, String n2, String v2) {
        Map<String, String> h = headers(n1, v1);
        h.put(n2, v2);
        return h;
    }

    private static void look(String name, String host, WebRules.Look want) {
        eq(name, WebRules.lookalike(host), want);
    }

    private static void yes(String name, boolean got) {
        eq(name, got, true);
    }

    private static void no(String name, boolean got) {
        eq(name, got, false);
    }

    private static void eq(String name, Object got, Object want) {
        boolean same = got == null ? want == null : got.equals(want);
        if (!same) {
            failures++;
            System.out.println("FAIL " + name + ": got " + got + ", want " + want);
        }
    }
}
