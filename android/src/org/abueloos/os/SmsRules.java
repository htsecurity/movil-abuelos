package org.abueloos.os;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** What a text message keeps before she sees or hears it, without Android types (tools/screen_rules_selftest.sh). */
final class SmsRules {
    /** Endings of the short links and lookalikes of Spanish smishing campaigns (bank, parcel, traffic scams). */
    private static final String ENDING = "com|es|net|org|info|xyz|top|ly|me|io|click|link|online|site"
            + "|it|eu|cat|co|cc|shop|store|app|vip|icu|live|cfd|sbs|cyou|bid|buzz|cloud|website|pw|tk|ru|cn";
    /** Too near a word to be an address alone: these need what follows one («goo.gl/x») or a name that is no word («correos-es.fr»). */
    private static final String PATH_ENDING = "gl|gd|fr|pt|uk|page";
    /** What follows an address: its port, its path, or what it asks for. */
    private static final String BEHIND = "(?=:[0-9]{2,5}\\b|[/?#]++[^\\s/?#])";
    /** A name with a hyphen, or with a figure behind its letters. */
    private static final String NO_WORD = "(?=[A-Za-z0-9]*+-|[A-Za-z]++[0-9])";
    /** Those that are also how a sentence begins («Me llamas», «Es importante», «Io arrivo», «Info en recepción»). */
    private static final String FIRST_WORD = "me|es|io|info";
    /**
     * Anybody can send any text, so a name is read once and never from its middle: a long run of
     * letters must not keep the phone busy.
     */
    private static final String START = "(?<![A-Za-z0-9-])";
    private static final String NAME = "[A-Za-z0-9-]++\\.";
    private static final String WEB = "(?i:https?://|www\\.)";
    private static final String ADDRESS = START + "(?:" + NAME + "(?i:(?:" + ENDING + ")\\b|(?:" + PATH_ENDING + ")" + BEHIND + ")|"
            + NO_WORD + NAME + "(?i:" + PATH_ENDING + ")\\b)";

    // A stranger's message with a link is thrown away whole, and what is not taken for a link reaches
    // her: a full stop without its space has to be a narrow case, so that no address passes for one.
    /** What may stand before the last word of a sentence. Anything else before it may be part of an address. */
    private static final String ALONE = "(?<![^\\s(\\[«\"“‘'¿¡,])";
    /** A number of one or two figures, or an hour («17:30.me llamas»), and a word that begins a sentence. */
    private static final String HOUR = "(?:(?:[01]?[0-9]|2[0-3])[:.][0-5][0-9]|[0-9]{1,2})\\.(?i:" + FIRST_WORD + ")";
    /** A word in small letters («casa.Me llamas»), and that word with its capital: «Correos.Es hoy» is an address. */
    private static final String SENTENCE = "\\p{Ll}\\p{L}++(?<![Ww]{3})\\.(?:Me|Es|Io|Info)";
    /** A full stop without its space, and not an address: another word comes behind, after white space. */
    private static final String FULL_STOP = "(" + ALONE + "(?:" + HOUR + "|" + SENTENCE + ")(?=\\s++\\p{L}))";
    /** Read from left to right: http or www, a full stop without its space (group 1, no link), or a bare address. */
    private static final Pattern STRANGER_LINK = Pattern.compile(WEB + "|" + FULL_STOP + "|" + ADDRESS);

    // One of her contacts is not dangerous: a link goes only because it is no use to her, on the screen
    // or read aloud. What may be a sentence stays, or hers would say something else.
    /** A number, a word, or an hour with its letter («11:00h.Es en la planta 3»): before «.es» it is no name of a page. */
    private static final String SAID = "(?:[0-9]++|[A-Za-z]++|(?:[01]?[0-9]|2[0-3]|(?<=[0-9][:.])[0-5][0-9])[hH])\\.";
    /** An address whatever comes behind: an ending that begins no sentence, or a name like «oferta24.es». */
    private static final Pattern CONTACT_LINK = Pattern.compile(WEB + "|" + START
            + "(?:" + NAME + "(?!(?i:" + FIRST_WORD + ")\\b)(?i:" + ENDING + ")|(?!" + SAID + ")" + NAME + "(?i:es))\\b");
    private static final Pattern BARE = Pattern.compile(ADDRESS);

    private static final Pattern RUN = Pattern.compile("\\S++");
    /** A letter or a figure, and not one that is drawn as an emoji (ℹ️, 1️⃣). */
    private static final Pattern WORDS = Pattern.compile("[\\p{L}\\p{N}](?![\\uFE0F\\u20E3])");

    private SmsRules() {}

    /** Whether withoutLinks takes something out of the message of this sender: a contact of hers, or a stranger. */
    static boolean hasLink(String body, boolean known) {
        if (!known) return nextLink(STRANGER_LINK.matcher(body));
        Matcher run = RUN.matcher(body);
        while (run.find()) if (isContactLink(run.group())) return true;
        return false;
    }

    private static boolean nextLink(Matcher found) {
        while (found.find()) if (found.group(1) == null) return true;
        return false;
    }

    /** In a run without spaces of one of her contacts. An address with its path («casa.es/x») is always one. */
    private static boolean isContactLink(String run) {
        if (CONTACT_LINK.matcher(run).find()) return true;
        Matcher bare = BARE.matcher(run);
        return bare.find() && bare.end() <= run.lastIndexOf('/');
    }

    /**
     * What the notice of a message says, or "" when there is no notice. A stranger's message with a
     * link never reaches her. One of her contacts who sends only a link did write to her: onlyLink
     * says so, also when an emoji or a sign goes with it, and the link itself is neither shown nor read.
     */
    static String noticeText(String body, boolean known, String onlyLink) {
        boolean link = hasLink(body, known);
        if (link && !known) return "";
        String text = withoutLinks(body, known);
        return link && !WORDS.matcher(text).find() ? onlyLink : text;
    }

    /**
     * The message without its links; empty when there was nothing else. The whole run without spaces
     * around a link goes with it: its path and its other names. Those of a stranger are looked for
     * in the whole message, as hasLink() does, because the word behind the space counts too.
     */
    static String withoutLinks(String body, boolean known) {
        StringBuilder kept = new StringBuilder(body.length());
        Matcher run = RUN.matcher(body);
        Matcher link = STRANGER_LINK.matcher(body);
        boolean more = !known && nextLink(link);
        int from = 0;
        while (run.find()) {
            kept.append(body, from, run.start());
            boolean clean = !known || !isContactLink(run.group());
            while (more && link.start() < run.end()) {
                clean = false;
                more = nextLink(link);
            }
            if (clean) kept.append(run.group());
            from = run.end();
        }
        return kept.append(body, from, body.length()).toString().replaceAll("\\s{2,}", " ").trim();
    }
}
