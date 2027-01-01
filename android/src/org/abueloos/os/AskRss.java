package org.abueloos.os;

import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * PREGUNTAR: headlines from a free Spanish RSS feed, titles only (no links, no bodies), cleaned
 * up to be read aloud slowly. Pure Java so it is unit-tested on the JVM.
 *
 * Headlines about killings, shootings and the like are skipped while there are enough others:
 * this is someone of 85 asking what is new before breakfast, not a newsroom.
 */
final class AskRss {
    private static final Pattern ITEM_START = Pattern.compile("<item[\\s>]");
    private static final String ITEM_END = "</item>";
    private static final String TITLE_START = "<title";
    private static final String TITLE_END = "</title>";
    private static final Pattern PUB_DATE = Pattern.compile("<pubDate>([^<]*+)</pubDate>");
    private static final Pattern NUMERIC_ENTITY = Pattern.compile("&#(x?)([0-9a-fA-F]+);");
    private static final String[] GRIM = {"muert", "asesin", "acuchill", "apuñal", "tiroteo", "cadaver", "cadáver",
            "violac", "violad", "matan", "mata a", "degoll", "decapit", "suicid", "atentado", "masacre", "crimen"};
    /** Longest headline read out; longer ones are cut at a word boundary. */
    static final int MAX_TITLE_CHARS = 140;

    private AskRss() {}

    /**
     * True when the newest item is at most maxAgeMs old (a feed can stop updating and keep
     * serving years-old news: RTVE's temas_noticias.xml was frozen in June 2022 on 2026-12-08).
     * A feed without readable dates counts as fresh.
     */
    static boolean isFresh(String xml, long nowMs, long maxAgeMs) {
        long newest = newestMs(xml);
        return newest < 0 || nowMs - newest <= maxAgeMs;
    }

    /** Newest RSS pubDate (RFC 1123, e.g. "Tue, 08 Dec 2026 08:59:49 GMT") in epoch ms, or -1. */
    static long newestMs(String xml) {
        if (xml == null) return -1;
        long newest = -1;
        Matcher m = PUB_DATE.matcher(xml);
        while (m.find()) {
            try {
                long t = ZonedDateTime.parse(m.group(1).trim(), DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli();
                newest = Math.max(newest, t);
            } catch (DateTimeParseException ignored) {
                // an odd date on one item: the others decide
            }
        }
        return newest;
    }

    /** Up to {@code max} clean titles, calm ones first, in feed order. */
    static List<String> headlines(String xml, int max) {
        List<String> calm = new ArrayList<>();
        List<String> grim = new ArrayList<>();
        if (xml == null) return calm;
        // Searched by hand: a pattern with two ends goes over the whole feed again for every item that is not closed.
        Matcher start = ITEM_START.matcher(xml);
        int from = 0;
        while (calm.size() < max && start.find(from)) {
            int end = xml.indexOf(ITEM_END, start.end() - 1);
            if (end < 0) break;
            from = end + ITEM_END.length();
            String raw = titleIn(xml.substring(start.start(), end));
            if (raw == null) continue;
            String title = clean(raw);
            if (title.length() < 12 || isLiveBlog(title) || calm.contains(title) || grim.contains(title)) continue;
            (isGrim(title) ? grim : calm).add(title);
        }
        List<String> out = new ArrayList<>(calm);
        for (String g : grim) {
            if (out.size() >= max) break;
            out.add(g);
        }
        return out.size() > max ? out.subList(0, max) : out;
    }

    private static String titleIn(String item) {
        int open = item.indexOf(TITLE_START);
        int from = open < 0 ? -1 : item.indexOf('>', open);
        int to = from < 0 ? -1 : item.indexOf(TITLE_END, from);
        return to < 0 ? null : item.substring(from + 1, to);
    }

    /** CDATA, tags and entities out; " | Section" and " - Source" tails cut; long titles shortened. */
    static String clean(String raw) {
        String s = raw.replace("<![CDATA[", "").replace("]]>", "");
        s = s.replaceAll("<[^<>]+>", " ");
        s = unescape(s).replaceAll("\\s+", " ").trim();
        int bar = s.indexOf(" | ");
        if (bar > 20) s = s.substring(0, bar);
        if (s.length() > MAX_TITLE_CHARS) {
            int cut = s.lastIndexOf(' ', MAX_TITLE_CHARS);
            s = cut > 40 ? s.substring(0, cut) : FamilyRules.clip(s, MAX_TITLE_CHARS);
        }
        while (s.endsWith(".") || s.endsWith(":") || s.endsWith(",")) s = s.substring(0, s.length() - 1);
        return s.trim();
    }

    static String unescape(String s) {
        String out = s.replace("&quot;", "\"").replace("&apos;", "'").replace("&#039;", "'")
                .replace("&lt;", "<").replace("&gt;", ">").replace("&nbsp;", " ")
                .replace("&laquo;", "«").replace("&raquo;", "»").replace("&ldquo;", "“").replace("&rdquo;", "”");
        Matcher m = NUMERIC_ENTITY.matcher(out);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            int code;
            try {
                code = Integer.parseInt(m.group(2), m.group(1).isEmpty() ? 10 : 16);
            } catch (NumberFormatException e) {
                code = ' ';
            }
            if (!Character.isValidCodePoint(code)) code = ' ';
            m.appendReplacement(sb, Matcher.quoteReplacement(new String(Character.toChars(code))));
        }
        m.appendTail(sb);
        return sb.toString().replace("&amp;", "&");
    }

    private static boolean isLiveBlog(String t) {
        String low = t.toLowerCase(Locale.ROOT);
        return low.contains("última hora") || low.contains("ultima hora") || low.contains("en directo")
                || low.startsWith("directo");
    }

    static boolean isGrim(String t) {
        String low = t.toLowerCase(Language.locale());
        if (Language.italian()) {
            for (String word : new String[]{"uccis","morto","morti","morta","morte","omicid","strage","attentat",
                    "accoltell","cadaver","suicid","violent","violenz","stupro","massacr","sparatoria","bombard"})
                if (low.contains(word)) return true;
        }
        for (String g : GRIM) if (low.contains(g)) return true;
        return false;
    }

    /** The headlines as one slow reading: numbered, with a pause between them. */
    static String spoken(List<String> titles, String source) {
        if (Language.italian()) {
            if (titles.isEmpty()) return "Non riesco a leggere le notizie. Riprova tra poco.";
            StringBuilder headlines = new StringBuilder("Le notizie di ").append(source).append(". ");
            for (String title : titles) headlines.append(title).append(". ");
            return headlines.append("Per ascoltarle di nuovo, di’ «ripeti».").toString();
        }
        if (titles.isEmpty()) return "Ahora mismo no puedo traer las noticias. Prueba dentro de un rato.";
        StringBuilder sb = new StringBuilder("Las noticias de ").append(source).append(". ");
        String[] ordinals = {"Primera", "Segunda", "Tercera", "Cuarta", "Quinta"};
        for (int i = 0; i < titles.size(); i++) {
            sb.append(i < ordinals.length ? ordinals[i] : "Otra").append(": ").append(titles.get(i)).append(". ");
        }
        return sb.append("Si quieres que te las repita, dime «repite».").toString();
    }
}
