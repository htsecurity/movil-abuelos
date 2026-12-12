package org.abueloos.os;

import java.net.IDN;
import java.text.Normalizer;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Look-alikes of the official Spanish bank, payment and administration sites (WebRules.lookalike),
 * pure Java with no android.* (web_rules_selftest.sh). A look-alike is refused for good, with no
 * «continue» key, so every name that counts inside a longer word is either distinctive or needs a
 * scam word next to it («santanderclientes», not «racingdesantander»).
 */
final class WebLookalike {
    /** Names this short only count as a whole piece of the host, never inside a longer word. */
    private static final int MIN_SAME_NAME_LEN = 4;
    /** One letter away from an official name counts only for names at least this long. */
    private static final int MIN_TYPO_LEN = 8;
    /** A piece starting with this is the neobank N26 (matched as written: plainLetters drops digits). */
    private static final String N26 = "n26";
    private static final String PUNYCODE_PREFIX = "xn--";

    /**
     * Official registrable domains of the banks and payment services used in Spain, neobanks and
     * the same banks' sites in other countries included. Checked live on 2026-12-11: each one
     * answered over https as the bank or redirected to it, except bankinter.es, renta4.es and
     * targobank.es, which did not answer over https but are served from the bank's own network
     * (IP owner or reverse name). bankia.es, liberbank.es and ingdirect.es (old names) redirect to
     * CaixaBank, Unicaja and ING. Every name here also makes the same name on another ending a
     * lookalike, so a bank's real sibling domains belong here too. Added 2026-12-11: paypalobjects.com
     * (PayPal's asset server, certificate O=PayPal, Inc.), paypal.me (redirects to paypal.com) and
     * caixabank.cat (CaixaBank's Catalan site, certificate O=CaixaBank SA).
     */
    static final Set<String> OFFICIAL_BANKS = set(
            "caixabank.es", "caixabank.com", "lacaixa.es", "imaginbank.com", "caixabankpc.com", "bankia.es",
            "bbva.es", "bbva.com",
            "bancosantander.es", "bancosantander.com", "santander.com", "santander.co.uk", "santander.de",
            "santander.pt", "santander.com.mx", "santander.com.br", "santander.cl",
            "santanderseguros.es", "santanderconsumer.es",
            "openbank.es", "openbank.com", "openbank.de",
            "bancsabadell.com", "bancsabadell.es", "bancosabadell.com",
            "ing.es", "ing.com", "ingdirect.es", "bankinter.com", "bankinter.es", "evobanco.com", "evobanco.es",
            "ibercaja.es", "ibercaja.com", "ibercajadirecto.com", "kutxabank.es", "kutxabank.com",
            "laboralkutxa.com", "unicajabanco.es", "unicaja.es", "liberbank.es", "cajasur.es", "abanca.com",
            "abanca.es",
            "cajamar.es", "cajamar.com", "ruralvia.com", "ruralvia.es", "cajarural.com", "grupocajarural.es",
            "cajaruraldenavarra.com", "cajaruralgranada.es", "globalcaja.es", "eurocajarural.es",
            "cajasiete.com", "caixaontinyent.es", "caixapopular.es", "colonya.es", "colonya.com", "caixaenginyers.com",
            "bancomediolanum.es", "selfbank.es", "myinvestor.es", "bancamarch.es", "renta4.es",
            "andbank.es", "wizink.es", "bancopichincha.es",
            "deutsche-bank.es", "deutsche-bank.de", "deutsche-bank.com", "db.com",
            "targobank.es", "targobank.de",
            "revolut.com", "revolut.es", "revolut.me", "n26.com", "n26.es", "bunq.com",
            "bizum.es", "bizum.com", "paypal.com", "paypal.es", "paypal.me", "paypalobjects.com", "redsys.es",
            "caixabank.cat");
    /**
     * Brand top-level domains in the root zone whose only registrant is the bank (ICANN .brand,
     * checked 2026-12-11 with dig and IANA whois): .bbva (Banco Bilbao Vizcaya Argentaria) and
     * .lacaixa (Fundación Bancaria «la Caixa», CaixaBank's main shareholder). Every name under them
     * is official and a bank. .santander and .caixa are not in the root zone any more, so nobody
     * vouches for a name under them: those stay look-alikes.
     */
    private static final Set<String> BRAND_TLDS = set("bbva", "lacaixa");
    /**
     * Official registrable domains of Correos, DGT, Agencia Tributaria and Seguridad Social
     * (correosmarket.es redirects to market.correos.es).
     */
    static final Set<String> OFFICIAL_OTHER = set(
            "correos.es", "correos.com", "correosmarket.es", "correosexpress.com", "correosexpress.es", "dgt.es", "dgt.gob.es",
            "agenciatributaria.es", "agenciatributaria.gob.es", "seg-social.es", "seg-social.gob.es");

    /** Real sites whose name matches an official one: never a lookalike (checked live). */
    private static final Set<String> NOT_LOOKALIKES = set(
            "santander.es", "ayto-santander.es", // Ayuntamiento de Santander (the second redirects to it)
            "sabadell.cat", "ajsabadell.cat", // Ajuntament de Sabadell
            "caixa.gov.br", // Caixa Econômica Federal (Brazil)
            "fundacionlacaixa.org", "caixaforum.es", "fundacionbbva.es");

    /** Names that count when they are a whole piece of the host («caixa-seguro.com», «dgt.multas.net»). */
    private static final Map<String, WebRules.Look> PIECE_NAMES = new HashMap<>();
    /** Distinctive names that count anywhere inside a piece («micaixabank-online.com»). */
    private static final Map<String, WebRules.Look> INNER_NAMES = new HashMap<>();
    /**
     * Names that are also places, words or the banks' own other sites («racingdesantander»,
     * «revolution», «bbvaresearch», «fundacionibercaja», «dgtravel»): inside a longer word they
     * count only next to a scam word (CUES) or a bare «mi» / «my».
     */
    private static final Map<String, WebRules.Look> CUED_NAMES = new HashMap<>();
    /** Words a fake bank or office site puts next to the name («santanderclientes», «multasdgt»). */
    private static final String[] CUES = clean("online", "cliente", "segur", "secur", "acceso", "access",
            "login", "verific", "cuenta", "tarjeta", "particular", "banca", "banco", "bank", "movil", "mobile",
            "pago", "soporte", "support", "alerta", "aviso", "bloque", "valida", "confirm", "codigo", "multa",
            "sancion", "devolucion", "reembolso", "notifica", "tramite", "expediente");
    /** The whole rest of the word when it is only a possessive («micaixa.com»). */
    private static final Set<String> CUE_ALONE = set(clean("mi", "my"));

    static {
        // «santander» and «sabadell» are also cities: their councils' sites are in NOT_LOOKALIKES.
        put(PIECE_NAMES, WebRules.Look.BANK, "bbva", "ing", "caixa", "lacaixa", "bizum", "paypal", "cajamar",
                "ibercaja", "unicaja", "abanca", "kutxa", "redsys", "santander", "sabadell", "revolut",
                "bankia", "liberbank", "ingdirect", "bbvanet", "cajarural", "laboralkutxa", "wizink");
        // Not «hacienda»: it is also an everyday word (estates, restaurants).
        put(PIECE_NAMES, WebRules.Look.OTHER, "correos", "dgt", "aeat", "agenciatributaria",
                "segsocial", "seguridadsocial");
        put(INNER_NAMES, WebRules.Look.BANK, "caixabank", "bancosantander", "bankinter", "openbank", "evobanco",
                "kutxabank", "bancsabadell", "bancosabadell", "unicajabanco", "ruralvia", "imaginbank",
                "bizum", "paypal");
        put(INNER_NAMES, WebRules.Look.OTHER, "correos", "agenciatributaria", "seguridadsocial", "segsocial");
        put(CUED_NAMES, WebRules.Look.BANK, "bbva", "caixa", "lacaixa", "santander", "sabadell", "ibercaja",
                "unicaja", "abanca", "kutxa", "cajamar", "revolut", "redsys", "bankia", "liberbank", "ingdirect",
                "laboralkutxa", "wizink");
        put(CUED_NAMES, WebRules.Look.OTHER, "dgt", "aeat");
    }

    private WebLookalike() {}

    private static Set<String> set(String... items) {
        return Collections.unmodifiableSet(new HashSet<>(Arrays.asList(items)));
    }

    /** The names are cleaned like the host is (plainLetters), so «i» and «l» compare the same. */
    private static void put(Map<String, WebRules.Look> map, WebRules.Look look, String... names) {
        for (String n : names) map.put(plainLetters(n), look);
    }

    private static String[] clean(String... words) {
        String[] out = new String[words.length];
        for (int i = 0; i < words.length; i++) out[i] = plainLetters(words[i]);
        return out;
    }

    static boolean isOfficial(String registrable) {
        return isOfficialBank(registrable) || (registrable != null && OFFICIAL_OTHER.contains(registrable));
    }

    static boolean isOfficialBank(String registrable) {
        return registrable != null && (OFFICIAL_BANKS.contains(registrable) || isBrandTld(registrable));
    }

    /** A name under a bank's own top-level domain («www.bbva»); a bare «bbva» is not one. */
    private static boolean isBrandTld(String registrable) {
        int dot = registrable.lastIndexOf('.');
        return dot > 0 && BRAND_TLDS.contains(registrable.substring(dot + 1));
    }

    /**
     * Which official site this host imitates (registrable: its eTLD+1; curated: one of the curated
     * sites, never a lookalike). NONE for the official sites themselves.
     */
    static WebRules.Look of(String host, String registrable, boolean curated) {
        if (host == null) return WebRules.Look.NONE;
        if (isOfficial(registrable) || curated || NOT_LOOKALIKES.contains(registrable)) return WebRules.Look.NONE;
        for (String label : host.split("\\.")) {
            WebRules.Look l = inLabel(label);
            if (l != WebRules.Look.NONE) return l;
        }
        return typoOfOfficial(nameLabel(registrable));
    }

    private static WebRules.Look inLabel(String label) {
        String plain = plainLetters(label);
        WebRules.Look l = inner(plain);
        if (l != WebRules.Look.NONE) return l;
        // Pieces of the label as she sees it: «іng-es» in punycode is «xn--ng-es-…».
        String shown = label.startsWith(PUNYCODE_PREFIX) ? unicode(label) : label;
        for (String piece : shown.split("-")) {
            WebRules.Look p = PIECE_NAMES.get(plainLetters(piece));
            if (p != null) return p;
            if (piece.startsWith(N26)) return WebRules.Look.BANK;
        }
        return cued(plain);
    }

    private static WebRules.Look inner(String plain) {
        for (Map.Entry<String, WebRules.Look> e : INNER_NAMES.entrySet()) {
            if (plain.contains(e.getKey())) return e.getValue();
        }
        return WebRules.Look.NONE;
    }

    /** A cued name inside the word, with a scam word (or a bare «mi») in the rest of it. */
    private static WebRules.Look cued(String plain) {
        for (Map.Entry<String, WebRules.Look> e : CUED_NAMES.entrySet()) {
            int at = plain.indexOf(e.getKey());
            if (at < 0) continue;
            String rest = plain.substring(0, at) + plain.substring(at + e.getKey().length());
            if (CUE_ALONE.contains(rest)) return e.getValue();
            for (String cue : CUES) {
                if (rest.contains(cue)) return e.getValue();
            }
        }
        return WebRules.Look.NONE;
    }

    /** The registrable domain without its public suffix («caixabank» for www.caixabank.es). */
    private static String nameLabel(String registrable) {
        if (registrable == null) return "";
        int dot = registrable.indexOf('.');
        return dot < 0 ? registrable : registrable.substring(0, dot);
    }

    /**
     * The same name on another ending (caixabank.net), one letter away from a long name
     * (caixabamk.es), or one letter of a name doubled (bbvva.com).
     */
    private static WebRules.Look typoOfOfficial(String name) {
        String plain = plainLetters(name);
        String written = letters(name);
        if (written.length() < MIN_SAME_NAME_LEN) return WebRules.Look.NONE;
        WebRules.Look found = typoIn(plain, written, OFFICIAL_BANKS, WebRules.Look.BANK);
        return found != WebRules.Look.NONE ? found : typoIn(plain, written, OFFICIAL_OTHER, WebRules.Look.OTHER);
    }

    private static WebRules.Look typoIn(String plain, String written, Set<String> official, WebRules.Look kind) {
        for (String domain : official) {
            String name = nameLabel(domain);
            String officialPlain = plainLetters(name);
            if (officialPlain.length() < MIN_SAME_NAME_LEN) continue;
            if (plain.equals(officialPlain)) return kind;
            if (officialPlain.length() >= MIN_TYPO_LEN && editDistance(plain, officialPlain) == 1) return kind;
            if (isDoubledLetter(written, letters(name))) return kind;
        }
        return WebRules.Look.NONE;
    }

    /** written is name with one of its letters typed twice («bbvva» for «bbva»). */
    static boolean isDoubledLetter(String written, String name) {
        if (written.length() != name.length() + 1) return false;
        for (int i = 0; i + 1 < written.length(); i++) {
            if (written.charAt(i) != written.charAt(i + 1)) continue;
            if ((written.substring(0, i) + written.substring(i + 1)).equals(name)) return true;
        }
        return false;
    }

    /**
     * Letters only, for matching names: as letters(), then «rn» read as «m» and «vv» as «w».
     */
    static String plainLetters(String label) {
        return letters(label).replace("rn", "m").replace("vv", "w");
    }

    /**
     * Letters only: punycode decoded, accents dropped, look-alike letters of other alphabets and
     * digits mapped to Latin («c0rreos» → «correos»; i, l, 1, Cyrillic і and dotless ı are one
     * letter), hyphens and other signs removed.
     */
    private static String letters(String label) {
        if (label == null) return "";
        String s = unicode(label.toLowerCase(Locale.ROOT));
        s = Normalizer.normalize(s.toLowerCase(Locale.ROOT), Normalizer.Form.NFD).replaceAll("\\p{M}", "");
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char ch = confusable(s.charAt(i));
            if (ch >= 'a' && ch <= 'z') sb.append(ch);
        }
        return sb.toString();
    }

    /** A punycode label decoded; anything else, or invalid punycode, as written. */
    private static String unicode(String label) {
        try {
            return IDN.toUnicode(label, IDN.ALLOW_UNASSIGNED);
        } catch (IllegalArgumentException e) {
            return label;
        }
    }

    private static char confusable(char ch) {
        switch (ch) {
            case '0': case 'о': case 'ο': return 'o';
            // One letter for everything that reads as a thin upright stroke.
            case 'i': case '1': case 'і': case 'ı': case 'ι': case 'l': case 'ӏ': return 'l';
            case '3': case 'е': case 'ε': return 'e';
            case '4': case 'а': case 'α': return 'a';
            case '5': case 'ѕ': return 's';
            case 'с': return 'c';
            case 'р': case 'ρ': return 'p';
            case 'х': case 'χ': return 'x';
            case 'у': return 'y';
            case 'ј': return 'j';
            case 'ԁ': return 'd';
            case 'ս': return 'u';
            case 'ν': return 'v';
            case 'к': case 'κ': return 'k';
            case 'т': case 'τ': return 't';
            case 'в': return 'b';
            case 'м': return 'm';
            case 'н': return 'h';
            default: return ch;
        }
    }

    static int editDistance(String a, String b) {
        int[] prev = new int[b.length() + 1];
        int[] cur = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) prev[j] = j;
        for (int i = 1; i <= a.length(); i++) {
            cur[0] = i;
            for (int j = 1; j <= b.length(); j++) {
                int cost = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                cur[j] = Math.min(Math.min(cur[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost);
            }
            int[] t = prev;
            prev = cur;
            cur = t;
        }
        return prev[b.length()];
    }
}
