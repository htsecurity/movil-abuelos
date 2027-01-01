package org.abueloos.os;

import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;
import java.text.Normalizer;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The browser's rules (InternetActivity, WebShield), pure Java with no android.* so they run in
 * the JVM self-test (abueloos/tools/web_rules_selftest.sh): which addresses may load, which are
 * refused and why, the block list match, lookalikes of official Spanish sites, what she says or
 * types that is an address, the search address and the WhatsApp links handed to WhatsApp.
 */
final class WebRules {
    /** What happens to an address the page, a link or she asked for. */
    enum Verdict {
        /** Load it here. */
        LOAD,
        /** Plain http: load the https address instead (toHttps). */
        UPGRADE,
        /** A wa.me / api.whatsapp.com link: only for a number among her contacts. */
        WHATSAPP,
        /** tel:, intent:, market:, mailto: and every other scheme: nothing is opened. */
        OTHER_APP,
        /** A host on the block list. */
        AD,
        /** An .apk file. */
        DOWNLOAD,
        /** Looks like her bank, a payment service or Bizum, but is not. */
        LOOKALIKE_BANK,
        /** Looks like Correos, DGT, Hacienda or Seguridad Social, but is not. */
        LOOKALIKE_OTHER,
        /** A bank or payment site during a call. */
        IN_CALL,
        /** A bank or payment site less than CALL_COOLDOWN_MS after a call ended. */
        AFTER_CALL,
        /** No usable https address. */
        NOT_SECURE
    }

    /** Which kind of official site an address imitates. */
    enum Look { NONE, BANK, OTHER }

    /** The phone right now: no call, in a call, or less than CALL_COOLDOWN_MS after one. */
    enum Call { NONE, NOW, JUST_ENDED }

    /** Bank and payment sites stay closed this long after a call ends. */
    static final long CALL_COOLDOWN_MS = 2 * 60_000L;

    private static final Locale ES = new Locale("es", "ES");
    private static final String SEARCH_BASE = "https://html.duckduckgo.com/html/?q=";
    /** Spanish results, strict safe search. The ads switch is left alone, as DuckDuckGo asks. */
    private static final String SEARCH_PARAMS = "&kl=es-es&kp=1";
    /** The longest name a site can have. */
    static final int HOST_MAX = 253;
    /** What she says or types as an address; anything longer is a search. */
    private static final int ADDRESS_MAX = 2_000;
    private static final int SPANISH_NATIONAL_DIGITS = 9;
    private static final String SPAIN_PREFIX = "34";
    private static final String SPAIN_EXIT_PREFIX = "0034";

    /** Public suffixes with two labels: the registrable domain then has three. */
    private static final Set<String> TWO_LABEL_SUFFIXES = set(
            "gob.es", "com.es", "org.es", "nom.es", "edu.es",
            "co.uk", "org.uk", "com.br", "gov.br", "com.mx", "com.ar", "com.co", "com.pe", "com.au", "co.jp");

    /** Dev builds only: plain http to the emulator host alias and loopback (like build.sh's DEV_LOCAL). */
    private static final Set<String> DEV_HOSTS = set("10.0.2.2", "127.0.0.1", "localhost");

    /** A well-known Spanish site: the title she sees, the address it opens and what she may say. */
    static final class Site {
        final String domain;
        final String title;
        final String url;
        final String[] spoken;

        Site(String domain, String title, String url, String... spoken) {
            this.domain = domain;
            this.title = title;
            this.url = url;
            this.spoken = spoken;
        }
    }

    /** The curated sites, by registrable domain (each answered over https when checked). */
    private static final Map<String, Site> SITES = new LinkedHashMap<>();
    private static final Map<String, Site> SPOKEN = new HashMap<>();
    static {
        add(new Site("elpais.com", "EL PAÍS", "https://elpais.com/", "el pais", "diario el pais", "periodico el pais"));
        add(new Site("elmundo.es", "EL MUNDO", "https://www.elmundo.es/", "el mundo", "diario el mundo", "periodico el mundo"));
        add(new Site("abc.es", "ABC", "https://www.abc.es/", "abc", "el abc", "diario abc", "periodico abc"));
        add(new Site("lavanguardia.com", "LA VANGUARDIA", "https://www.lavanguardia.com/", "la vanguardia"));
        add(new Site("20minutos.es", "20 MINUTOS", "https://www.20minutos.es/", "20 minutos", "veinte minutos"));
        add(new Site("rtve.es", "RTVE", "https://www.rtve.es/", "rtve", "la uno", "television espanola"));
        add(new Site("marca.com", "MARCA", "https://www.marca.com/", "marca", "diario marca", "el marca"));
        add(new Site("as.com", "AS", "https://as.com/", "diario as", "el as"));
        add(new Site("cope.es", "COPE", "https://www.cope.es/", "cope", "la cope", "cadena cope"));
        add(new Site("cadenaser.com", "CADENA SER", "https://cadenaser.com/", "cadena ser", "la ser"));
        add(new Site("europapress.es", "EUROPA PRESS", "https://www.europapress.es/", "europa press"));
        add(new Site("aemet.es", "AEMET", "https://www.aemet.es/", "aemet", "la aemet"));
        add(new Site("wikipedia.org", "WIKIPEDIA", "https://es.wikipedia.org/", "wikipedia", "la wikipedia"));
        add(new Site("correos.es", "CORREOS", "https://www.correos.es/", "correos"));
        add(new Site("dgt.es", "DGT", "https://www.dgt.es/", "dgt", "trafico", "la dgt"));
        add(new Site("agenciatributaria.gob.es", "HACIENDA", "https://sede.agenciatributaria.gob.es/",
                "hacienda", "agencia tributaria", "la agencia tributaria"));
        add(new Site("seg-social.es", "SEGURIDAD SOCIAL", "https://www.seg-social.es/", "seguridad social",
                "la seguridad social"));
    }

    private WebRules() {}

    private static void add(Site s) {
        SITES.put(s.domain, s);
        SPOKEN.put(squash(s.domain), s);
        for (String words : s.spoken) SPOKEN.put(squash(words), s);
    }

    private static Set<String> set(String... items) {
        return Collections.unmodifiableSet(new HashSet<>(Arrays.asList(items)));
    }

    // ---- Addresses ----

    /** The scheme in lower case, or "" when there is none. */
    static String scheme(String url) {
        if (url == null) return "";
        int colon = url.indexOf(':');
        if (colon <= 0) return "";
        String s = url.substring(0, colon).trim().toLowerCase(Locale.ROOT);
        return s.matches("[a-z][a-z0-9+.-]*") ? s : "";
    }

    /** The part between «//» and the path: [userinfo@]host[:port], or null. */
    private static String authority(String url) {
        if (url == null) return null;
        String u = url.trim();
        int start = u.indexOf("://");
        if (start <= 0) return null;
        start += 3;
        int end = u.length();
        for (char stop : new char[]{'/', '?', '#', '\\'}) {
            int i = u.indexOf(stop, start);
            if (i >= 0 && i < end) end = i;
        }
        return u.substring(start, end);
    }

    /** The path and query after the authority (without the #fragment), "" when there is none. */
    private static String pathAndQuery(String url) {
        String a = authority(url);
        if (a == null) return "";
        String u = url.trim();
        String rest = u.substring(u.indexOf("://") + 3 + a.length());
        int hash = rest.indexOf('#');
        return hash >= 0 ? rest.substring(0, hash) : rest;
    }

    /** The host in lower case without a trailing dot, or null. */
    static String host(String url) {
        String a = authority(url);
        if (a == null) return null;
        String h = a.substring(a.lastIndexOf('@') + 1);
        if (h.startsWith("[")) {
            int close = h.indexOf(']');
            h = close > 0 ? h.substring(0, close + 1) : "";
        } else {
            int colon = h.indexOf(':');
            if (colon >= 0) h = h.substring(0, colon);
        }
        if (h.length() > HOST_MAX) return null;
        h = h.toLowerCase(Locale.ROOT);
        while (h.endsWith(".")) h = h.substring(0, h.length() - 1);
        return h.isEmpty() || !h.matches("[a-z0-9.\\[\\]:_-]+") ? null : h;
    }

    /** True when the address hides something before an @ («https://caixabank.es@otra.com»). */
    static boolean hasUserInfo(String url) {
        String a = authority(url);
        return a != null && a.indexOf('@') >= 0;
    }

    /** The same address over https (only for http). */
    static String toHttps(String url) {
        if (!"http".equals(scheme(url))) return url;
        return "https" + url.trim().substring("http".length());
    }

    static boolean isDevHost(String host) {
        return host != null && DEV_HOSTS.contains(host);
    }

    /** eTLD+1, with gob.es, com.es, org.es, nom.es and edu.es as public suffixes. */
    static String registrable(String host) {
        if (host == null) return null;
        String h = host.toLowerCase(Locale.ROOT);
        while (h.endsWith(".")) h = h.substring(0, h.length() - 1);
        if (h.matches("[0-9.]+") || h.contains(":")) return h; // IP address
        String[] labels = h.split("\\.");
        if (labels.length <= 2) return h;
        String lastTwo = labels[labels.length - 2] + "." + labels[labels.length - 1];
        int keep = TWO_LABEL_SUFFIXES.contains(lastTwo) ? 3 : 2;
        StringBuilder sb = new StringBuilder();
        for (int i = labels.length - keep; i < labels.length; i++) {
            if (sb.length() > 0) sb.append('.');
            sb.append(labels[i]);
        }
        return sb.toString();
    }

    /** An .apk file. */
    static boolean isApk(String url) {
        String path = pathAndQuery(url);
        int q = path.indexOf('?');
        if (q >= 0) path = path.substring(0, q);
        return path.regionMatches(true, path.length() - ".apk".length(), ".apk", 0, ".apk".length());
    }

    // ---- Block list ----

    /** One registrable domain per line; # starts a comment. */
    static Set<String> parseBlockList(String text) {
        Set<String> out = new HashSet<>();
        if (text == null) return Collections.unmodifiableSet(out);
        for (String raw : text.split("\n")) {
            int hash = raw.indexOf('#');
            String line = (hash >= 0 ? raw.substring(0, hash) : raw).trim().toLowerCase(Locale.ROOT);
            if (!line.isEmpty() && line.matches("[a-z0-9.-]+")) out.add(line);
        }
        return Collections.unmodifiableSet(out);
    }

    /** The host or any parent domain of it is on the list (a.b.doubleclick.net, not notdoubleclick.net). */
    static boolean isBlocked(String host, Set<String> blocked) {
        if (host == null || blocked == null || blocked.isEmpty()) return false;
        String h = host.toLowerCase(Locale.ROOT).replaceFirst("[.]+$", "");
        while (true) {
            if (blocked.contains(h)) return true;
            int dot = h.indexOf('.');
            if (dot < 0) return false;
            h = h.substring(dot + 1);
        }
    }

    // ---- Official sites and lookalikes ----

    static boolean isOfficial(String host) {
        return WebLookalike.isOfficial(registrable(host));
    }

    /** Her bank, a payment service, or anything that looks like one: closed during a call. */
    static boolean isBankOrPayment(String host) {
        String r = registrable(host);
        if (r == null) return false;
        return WebLookalike.isOfficialBank(r) || lookalike(host) == Look.BANK;
    }

    /** Which official site this host imitates (WebLookalike); NONE for the official and curated sites. */
    static Look lookalike(String host) {
        if (host == null) return Look.NONE;
        String reg = registrable(host);
        return WebLookalike.of(host, reg, SITES.containsKey(reg));
    }

    // ---- Curated sites, speech and search ----

    /** The title-bar name of a curated site, or null (the title then says INTERNET). */
    static String siteTitle(String host) {
        Site s = SITES.get(registrable(host));
        return s == null ? null : s.title;
    }

    /** Every curated site's title (the width self-check measures them). */
    static String[] siteTitles() {
        String[] out = new String[SITES.size()];
        int i = 0;
        for (Site s : SITES.values()) out[i++] = s.title;
        return out;
    }

    /**
     * What she said or typed, as an address of a curated site («el país punto com», «elpais.com»,
     * «Marca», «https://www.marca.com/futbol»), or null: everything else is a search.
     */
    static String addressFor(String said) {
        if (said == null || said.trim().isEmpty() || said.length() > ADDRESS_MAX) return null;
        String spoken = said.trim().replaceAll("\\s+", " ").toLowerCase(ES) // one space: the ends below look back over them
                .replace(" punto ", ".").replace(" barra ", "/")
                .replaceAll("^(abre|abreme|abrir|ir a|ve a|pon|ponme|busca|buscame)\\s+", "");
        if (Language.italian()) spoken = spoken.replaceAll("^(apri|cerca|vai a|vai su)\\s+", "")
                .replaceAll("\\s+punto\\s*it$", ".it");
        spoken = stripAccents(spoken).replaceAll("\\s+punto\\s*(com|es|org)$", ".$1");
        if (spoken.matches("[a-z0-9.:/_?=&%#-]+") && spoken.contains(".")) {
            String url = spoken.startsWith("https://") ? spoken
                    : spoken.startsWith("http://") ? toHttps(spoken) : "https://" + spoken;
            String h = host(url);
            Site s = h == null ? null : SITES.get(registrable(h));
            if (s != null && !hasUserInfo(url)) return url.equals("https://" + h) ? s.url : url;
        }
        Site s = SPOKEN.get(squash(spoken));
        return s == null ? null : s.url;
    }

    private static String squash(String text) {
        String t = stripAccents(text.toLowerCase(ES)).replace("www.", "");
        return t.replaceAll("[^a-z0-9.]", "");
    }

    private static String stripAccents(String s) {
        return Normalizer.normalize(s, Normalizer.Form.NFD).replaceAll("\\p{M}", "");
    }

    /** The DuckDuckGo results page (Spanish, strict safe search). */
    static String searchUrl(String query) {
        String q = query == null ? "" : query.trim().replaceAll("\\s+", " ");
        try {
            // The Charset overload needs Android 13; minSdk is 28.
            return SEARCH_BASE + URLEncoder.encode(q, "UTF-8") + Language.pick(SEARCH_PARAMS, "&kl=it-it&kp=1");
        } catch (UnsupportedEncodingException e) {
            throw new IllegalStateException(e); // UTF-8 always exists
        }
    }

    // ---- WhatsApp links ----

    /** WhatsApp's own web hosts: their links are never loaded here, only handed over or refused. */
    private static final Set<String> WHATSAPP_HOSTS = set(
            "wa.me", "www.wa.me", "api.whatsapp.com", "whatsapp.com", "www.whatsapp.com", "chat.whatsapp.com");

    /**
     * The number of a chat link to one person, digits only: «https://wa.me/<number>» or
     * «https://api.whatsapp.com/send?phone=<number>» with exactly one phone. "" for any other
     * WhatsApp link (a group invite, a channel, a business or message link, two phones), null for
     * anything that is not WhatsApp.
     */
    static String whatsAppNumber(String url) {
        if (!"https".equals(scheme(url))) return null;
        String h = host(url);
        if (h == null || !WHATSAPP_HOSTS.contains(h)) return null;
        if (hasUserInfo(url)) return "";
        String rest = pathAndQuery(url);
        int q = rest.indexOf('?');
        String path = q >= 0 ? rest.substring(0, q) : rest;
        String query = q >= 0 ? rest.substring(q + 1) : "";
        if (h.equals("wa.me") || h.equals("www.wa.me")) {
            String digits = path.replaceFirst("^/", "").replaceFirst("/$", "").replace("%2B", "+").replace("%2b", "+");
            return digits.matches("\\+?[0-9]+") ? digits.replace("+", "") : "";
        }
        if (!h.equals("api.whatsapp.com") || !(path.equals("/send") || path.equals("/send/"))) return "";
        String phone = null;
        for (String pair : query.split("&")) {
            if (!pair.startsWith("phone=")) continue;
            if (phone != null) return ""; // two phones: which chat would open is not ours to guess
            phone = pair.substring("phone=".length()).replaceAll("%2[bB]|\\+|%20", "");
        }
        return phone != null && phone.matches("[0-9]+") ? phone : "";
    }

    /** The only address handed to WhatsApp: a chat with the checked number, nothing else from the link. */
    static String whatsAppChatUrl(String digits) {
        return "https://wa.me/" + digits.replaceAll("[^0-9]", "");
    }

    /**
     * Same phone: both as Spanish national numbers (9 digits; a 34 or 0034 prefix is dropped), or
     * else the same full international digits. Never by a few trailing digits alone.
     */
    static boolean samePhone(String a, String b) {
        String x = national(a);
        String y = national(b);
        return x.length() >= SPANISH_NATIONAL_DIGITS && x.equals(y);
    }

    private static String national(String phone) {
        String d = phone == null ? "" : phone.replaceAll("[^0-9]", "");
        if (d.startsWith(SPAIN_EXIT_PREFIX) && d.length() == SPAIN_EXIT_PREFIX.length() + SPANISH_NATIONAL_DIGITS) {
            return d.substring(SPAIN_EXIT_PREFIX.length());
        }
        if (d.startsWith(SPAIN_PREFIX) && d.length() == SPAIN_PREFIX.length() + SPANISH_NATIONAL_DIGITS) {
            return d.substring(SPAIN_PREFIX.length());
        }
        return d;
    }

    // ---- The one verdict ----

    /**
     * The verdict for an address about to load in the main frame (a tapped link, a redirect, a
     * form, her search, a link from another app). call: the phone now (WebCalls.state).
     */
    static Verdict judge(String url, Call call, Set<String> blocked, boolean devBuild) {
        String s = scheme(url);
        if ("about".equals(s) && url.trim().equalsIgnoreCase("about:blank")) return Verdict.LOAD;
        String h = host(url);
        if ("http".equals(s)) {
            if (devBuild && isDevHost(h)) return Verdict.LOAD;
            return h == null ? Verdict.NOT_SECURE : Verdict.UPGRADE;
        }
        if (!"https".equals(s)) return Verdict.OTHER_APP;
        if (h == null) return Verdict.NOT_SECURE;
        if (hasUserInfo(url)) return Verdict.LOOKALIKE_OTHER;
        if (whatsAppNumber(url) != null) return Verdict.WHATSAPP;
        if (isBlocked(h, blocked)) return Verdict.AD;
        if (isApk(url)) return Verdict.DOWNLOAD;
        Look look = lookalike(h);
        if (look == Look.BANK) return Verdict.LOOKALIKE_BANK;
        if (look == Look.OTHER) return Verdict.LOOKALIKE_OTHER;
        if (call != Call.NONE && isBankOrPayment(h)) {
            return call == Call.NOW ? Verdict.IN_CALL : Verdict.AFTER_CALL;
        }
        return Verdict.LOAD;
    }

    /** A page resource (image, script, frame): true when it must get an empty answer. */
    static boolean blocksResource(String url, Set<String> blocked) {
        String s = scheme(url);
        if (!"https".equals(s) && !"http".equals(s)) return false;
        return isBlocked(host(url), blocked) || isApk(url);
    }

    /** A frame inside the page may only navigate to the web; other schemes are dropped silently. */
    static boolean frameMayNavigate(String url) {
        String s = scheme(url);
        return "https".equals(s) || "about".equals(s) || "data".equals(s) || "blob".equals(s);
    }

    /** The Sec-Fetch-Dest values of a document loaded inside the page. */
    private static final Set<String> FRAME_DESTINATIONS = set("iframe", "frame", "object", "embed", "document");

    /**
     * A request that is not the main page asks for a document (an iframe, a frame, an object),
     * not an image, a script, a style sheet or a fetch. WebView fills the navigation's Accept
     * header («text/html,application/xhtml+xml,…») before shouldInterceptRequest sees it, while a
     * page's resources ask for image/…, text/css or any type. Sec-Fetch-Dest counts when present.
     * Fails toward a document: no header map or no Accept at all counts as one, and so does a fetch
     * that asks for HTML (its look-alike check then refuses the whole page).
     */
    static boolean isDocumentRequest(Map<String, String> headers) {
        if (headers == null) return true;
        String accept = header(headers, "accept");
        String dest = header(headers, "sec-fetch-dest");
        if (dest != null && FRAME_DESTINATIONS.contains(dest.trim().toLowerCase(Locale.ROOT))) return true;
        if (accept == null) return true;
        accept = accept.toLowerCase(Locale.ROOT);
        return accept.contains("text/html") || accept.contains("application/xhtml+xml");
    }

    /** A request header's value, the name matched in any case; null when absent. */
    static String header(Map<String, String> headers, String name) {
        if (headers == null || name == null) return null;
        for (Map.Entry<String, String> e : headers.entrySet()) {
            String key = e.getKey();
            if (key != null && key.trim().equalsIgnoreCase(name)) return e.getValue() == null ? "" : e.getValue();
        }
        return null;
    }

    /**
     * What asked for a request inside the page, by its Referer (WebView sets it from the request's
     * referrer before shouldInterceptRequest). It catches a frame that redirected (WebView asks the
     * app only about a request's first hop): the page it landed on still names itself in the Referer
     * of what it fetches. LOOKALIKE_BANK / LOOKALIKE_OTHER when that is a look-alike, at any time;
     * IN_CALL / AFTER_CALL when it is a real bank or payment site and call says a call is on or just
     * ended; else LOAD. No exemption: a Referer is not always a page (a style sheet names itself as
     * its fonts' Referer), so the hosts the look-alike rule over-matched («www.paypalobjects.com»)
     * are official sites in WebLookalike instead. call: the phone now, or NONE when refererNeedsCall
     * said it is not needed. Not caught: a missing Referer (no-referrer pages, a page that fetches
     * nothing) and HTML a page fetches and inlines itself. Pure string work.
     */
    static Verdict refererVerdict(String referer, Call call) {
        String s = scheme(referer);
        if (!"https".equals(s) && !"http".equals(s)) return Verdict.LOAD;
        String h = host(referer);
        if (h == null) return Verdict.LOAD;
        Look look = lookalike(h);
        if (look == Look.BANK) return Verdict.LOOKALIKE_BANK;
        if (look == Look.OTHER) return Verdict.LOOKALIKE_OTHER;
        if (call != null && call != Call.NONE && isBankOrPayment(h)) {
            return call == Call.NOW ? Verdict.IN_CALL : Verdict.AFTER_CALL;
        }
        return Verdict.LOAD;
    }

    /**
     * Whether refererVerdict needs the call state: only a Referer on a real bank or payment site
     * (a look-alike is refused anyway). Every other request is decided without asking the phone.
     */
    static boolean refererNeedsCall(String referer) {
        return isRealBankAddress(referer);
    }

    /**
     * Whether frameVerdict needs the call state for this request: only a document on a bank or
     * payment host. Every other request is decided without asking the phone (no binder call for
     * each image or script).
     */
    static boolean frameNeedsCall(String url, boolean isDocument) {
        return isDocument && isRealBankAddress(url);
    }

    /** An http(s) address on a real bank or payment site (not a look-alike of one). */
    private static boolean isRealBankAddress(String url) {
        String s = scheme(url);
        if (!"https".equals(s) && !"http".equals(s)) return false;
        String h = host(url);
        return h != null && lookalike(h) == Look.NONE && isBankOrPayment(h);
    }

    /**
     * The verdict for a request that is not the main page. Ads and .apk files get AD / DOWNLOAD
     * (an empty answer, no card), as for every resource. A document inside the page (an iframe or
     * a frame navigation) then gets the main page's look-alike and call verdicts: LOOKALIKE_BANK,
     * LOOKALIKE_OTHER, IN_CALL, AFTER_CALL (the caller refuses the whole page with that card).
     * Images, scripts, styles and fetches keep the block list only, so an ordinary page never loses
     * a CDN piece to a look-alike false positive. Everything else, and every scheme other than http
     * and https, is LOAD. call: the phone now, or NONE when frameNeedsCall said it is not needed.
     */
    static Verdict frameVerdict(String url, boolean isDocument, Call call, Set<String> blocked) {
        String s = scheme(url);
        if (!"https".equals(s) && !"http".equals(s)) return Verdict.LOAD;
        String h = host(url);
        if (isBlocked(h, blocked)) return Verdict.AD;
        if (isApk(url)) return Verdict.DOWNLOAD;
        if (!isDocument || h == null) return Verdict.LOAD;
        Look look = lookalike(h);
        if (look == Look.BANK) return Verdict.LOOKALIKE_BANK;
        if (look == Look.OTHER) return Verdict.LOOKALIKE_OTHER;
        if (call != null && call != Call.NONE && isBankOrPayment(h)) {
            return call == Call.NOW ? Verdict.IN_CALL : Verdict.AFTER_CALL;
        }
        return Verdict.LOAD;
    }

    /** A frame verdict that refuses the whole page with its card (AD and DOWNLOAD stay silent). */
    static boolean refusesPage(Verdict frame) {
        return frame == Verdict.LOOKALIKE_BANK || frame == Verdict.LOOKALIKE_OTHER
                || frame == Verdict.IN_CALL || frame == Verdict.AFTER_CALL;
    }

    /** In a call now, or the last call ended less than CALL_COOLDOWN_MS ago (times on one clock). */
    static Call callState(boolean inCallNow, long lastCallAtMs, long nowMs) {
        if (inCallNow) return Call.NOW;
        if (lastCallAtMs <= 0 || nowMs < lastCallAtMs) return Call.NONE;
        return nowMs - lastCallAtMs < CALL_COOLDOWN_MS ? Call.JUST_ENDED : Call.NONE;
    }

    /**
     * The call card follows the phone: with a call card on screen (shown: NOW or JUST_ENDED), the
     * card to show instead, or null to keep it. A new call over «ACABAS DE COLGAR» turns it back
     * into «ESTÁS EN UNA LLAMADA»; the end of the window leaves the card as it is.
     */
    static Call callCardChange(Call shown, Call now) {
        if (shown == null || now == null || now == Call.NONE || now == shown) return null;
        return now;
    }

    // =============================================================================================
    // Is there a call now (WebCalls reads the phone, this decides)
    // =============================================================================================

    /** AudioManager's mode values (android.media.AudioManager, kept here without android.*). */
    static final int AUDIO_MODE_NORMAL = 0;
    static final int AUDIO_MODE_RINGTONE = 1;
    static final int AUDIO_MODE_IN_CALL = 2;
    static final int AUDIO_MODE_IN_COMMUNICATION = 3;
    static final int AUDIO_MODE_CALL_SCREENING = 4;
    /** A phone call whose sound goes to another device (Android 14+). */
    static final int AUDIO_MODE_CALL_REDIRECT = 5;
    /** A call in another app (VoIP) whose sound goes to another device (Android 14+). */
    static final int AUDIO_MODE_COMMUNICATION_REDIRECT = 6;

    /** What Telecom answered: a call, no call, the question threw, or it was not asked. */
    enum Telecom { CALL, NO_CALL, ERROR, NOT_ASKED }

    /** What decided the answer: Telecom, Telecom's error (fail closed), the audio mode, or nothing. */
    enum CallSource { TELECOM, TELECOM_ERROR, AUDIO_MODE, NONE }

    /** The answer of one call check and what it rests on (logged by WebCalls when it changes). */
    static final class CallCheck {
        final boolean call;
        final CallSource source;
        /** No phone-state permission: Telecom was left out and only the audio mode counted. */
        final boolean audioOnly;

        CallCheck(boolean call, CallSource source, boolean audioOnly) {
            this.call = call;
            this.source = source;
            this.audioOnly = audioOnly;
        }

        @Override
        public boolean equals(Object o) {
            if (!(o instanceof CallCheck)) return false;
            CallCheck other = (CallCheck) o;
            return call == other.call && source == other.source && audioOnly == other.audioOnly;
        }

        @Override
        public int hashCode() {
            return (call ? 1 : 0) + 2 * source.ordinal() + (audioOnly ? 64 : 0);
        }

        @Override
        public String toString() {
            return (call ? "call" : "no call") + " (" + source
                    + (audioOnly ? ", audio mode only: no phone-state permission" : ", Telecom and audio mode") + ")";
        }
    }

    /**
     * A ringing phone, a phone call, a call in another app (WhatsApp), a call being screened, or
     * either kind of call with its sound sent to another device.
     */
    static boolean isCallAudioMode(int mode) {
        return mode == AUDIO_MODE_RINGTONE || mode == AUDIO_MODE_IN_CALL
                || mode == AUDIO_MODE_IN_COMMUNICATION || mode == AUDIO_MODE_CALL_SCREENING
                || mode == AUDIO_MODE_CALL_REDIRECT || mode == AUDIO_MODE_COMMUNICATION_REDIRECT;
    }

    /**
     * When a call was last seen, after one more look (times on one clock; 0 = never): now while a
     * call is on, and also at the first look that finds it over (it lasted until then), so the
     * 2-minute window starts at the end of a long call and not at the last look during it. A call
     * remembered from before this process (trusted false) moves the time only if it was seen
     * less than CALL_COOLDOWN_MS ago: an older one ended at an unknown time and is left as it was.
     */
    static long callSeenAt(boolean callNow, boolean wasCall, boolean trusted, long lastSeenAt, long nowMs) {
        if (callNow) return nowMs;
        if (!wasCall || lastSeenAt <= 0 || nowMs < lastSeenAt) return lastSeenAt;
        return trusted || nowMs - lastSeenAt < CALL_COOLDOWN_MS ? nowMs : lastSeenAt;
    }

    /**
     * A call now? With the phone-state permission Telecom is asked first, and an error asking it
     * counts as a call (fail closed). Without the permission (a public install holding only the
     * browser role) Telecom cannot answer, so it is ignored and the audio mode alone decides: a
     * check that always said «call» would keep links and banks closed for good.
     */
    static CallCheck callNow(boolean hasPhoneState, Telecom telecom, int audioMode) {
        boolean audioOnly = !hasPhoneState;
        if (hasPhoneState && telecom == Telecom.ERROR) return new CallCheck(true, CallSource.TELECOM_ERROR, false);
        if (hasPhoneState && telecom == Telecom.CALL) return new CallCheck(true, CallSource.TELECOM, false);
        if (isCallAudioMode(audioMode)) return new CallCheck(true, CallSource.AUDIO_MODE, audioOnly);
        return new CallCheck(false, CallSource.NONE, audioOnly);
    }

    // =============================================================================================
    // ATRÁS (InternetActivity)
    // =============================================================================================

    /** The browser's three states: the search card, the typing field, the page (or a card over it). */
    enum Screen { SEARCH, TYPING, BROWSE }

    /** What ATRÁS does. */
    enum Back {
        /** To the search card. */
        TO_SEARCH,
        /** From the search card back to the open page. */
        TO_PAGE,
        /** The browser closes: back to the app that sent the link, or home. */
        CLOSE,
        /** The card goes and the page under it shows again. */
        UNCOVER_PAGE,
        /** One step back in the page's own history. */
        HISTORY
    }

    /**
     * ATRÁS in the browser. Page history first; with none, a link from another app closes the
     * browser (every link starts with an empty history, so ATRÁS on its first page goes back to
     * the app that sent it) and her own search goes to the search card. A card over no page closes
     * a link from another app too.
     */
    static Back back(Screen screen, boolean cardShown, boolean webExists, boolean pageOpen, boolean canGoBack,
                     boolean fromOtherApp) {
        if (screen == Screen.TYPING) return Back.TO_SEARCH;
        if (screen == Screen.SEARCH) return pageOpen && webExists ? Back.TO_PAGE : Back.CLOSE;
        if (cardShown) {
            if (webExists && pageOpen) return Back.UNCOVER_PAGE;
            return fromOtherApp || !webExists ? Back.CLOSE : Back.TO_SEARCH;
        }
        if (webExists && canGoBack) return Back.HISTORY;
        return fromOtherApp ? Back.CLOSE : Back.TO_SEARCH;
    }
}
