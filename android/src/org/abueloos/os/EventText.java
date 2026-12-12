package org.abueloos.os;

import java.util.regex.Pattern;

/**
 * The text rule of her agenda (docs/AGENDA.md §5), pure Java. It must give the same verdicts as
 * agenda_text_ok / agenda_has_phone in migration 014 (shared samples in EventRulesSelfTest and
 * elder_events_check.sql). It is a second layer under the signature: the phone refuses an event
 * that breaks it instead of cleaning the text, so what she sees is exactly what was signed.
 */
final class EventText {
    static final int TITLE_MAX = 40;
    static final int PLACE_MAX = 40;

    static final String TOO_LONG = "too long";
    static final String EMPTY = "empty";
    static final String ODD_CHAR = "invisible";
    static final String LINK = "link";
    static final String NUMBER = "number";

    /** 011's invisible list, C1 controls, and digits that are not 0-9 (full-width, circled...). */
    private static final Pattern ODD = Pattern.compile(
            "[\\p{Cntrl}\\u0080-\\u009F\\u00AD\\u034F\\u061C\\u115F\\u1160\\u17B4\\u17B5\\u180E\\u200B-\\u200F"
            + "\\u2028\\u2029\\u202A-\\u202E\\u2060-\\u206F\\u2800\\u3164\\uFEFF\\uFFA0\\uFFF9-\\uFFFB"
            + "\\x{E0000}-\\x{E007F}\\u00B2\\u00B3\\u00B9\\u0660-\\u0669\\u06F0-\\u06F9\\u0966-\\u096F"
            + "\\u2070-\\u2079\\u2080-\\u2089\\u2460-\\u249B\\u24EA-\\u24FF\\u2776-\\u2793\\uFF10-\\uFF19"
            + "\\x{1D7CE}-\\x{1D7FF}]");
    /** A gap between the digits of one number: anything but a digit or a Latin letter (º and ª count as letters). */
    private static final String GAP = "[^0-9A-Za-z\\u00AA\\u00BA\\u00C0-\\u00D6\\u00D8-\\u00F6\\u00F8-\\u024F]";
    /** The dot of a domain, also full-width and ideographic. */
    private static final String DOT = "[.\\u3002\\uFF0E\\uFF61]";
    private static final String SPACE = "[ \\u00A0\\u202F]";
    /** Endings that are never Spanish words: a link even with spaces around the dot («caixabank. com»). */
    private static final String STRONG_ENDINGS = "com|net|org|xyz|io|eu|gd|tk|ws|biz|icu|buzz|ru|cn|uk|ly|cf|gq|support"
            + "|help|shop|store|click|bank|secure|services";
    /** Every known ending: a link glued after the dot, or with spaces after it at the end of the text («bbva. es»). */
    private static final String ENDINGS = "com|net|org|es|info|xyz|top|ly|me|io|eu|gd|co|cc|tk|ws|biz|pro|click|link"
            + "|online|site|app|shop|store|live|vip|bank|cat|gal|eus|fr|pt|uk|de|it|ru|cn|us|tv|to|be|ch|nl|ml|ga|cf|gq"
            + "|buzz|icu|fun|club|bit|lat|mx|ar|cl|support|help|page|web|tech|center|services|secure|pay|cash|email|mobi"
            + "|digital|cloud|news|today|space|website";
    /** A scheme, www., a domain with a path, a known ending (docs/AGENDA.md §5). ASCII case-insensitive. */
    private static final Pattern LINK_RX = Pattern.compile("(?i)([a-z]{2,10}://|www" + SPACE + "{0,2}" + DOT
            + "|[a-z0-9-]" + DOT + "[a-z]{2,}/"
            + "|[a-z0-9-]" + SPACE + "{0,2}" + DOT + SPACE + "{0,2}(" + STRONG_ENDINGS + ")(?![a-z0-9])"
            + "|[a-z0-9-]" + SPACE + "{0,2}" + DOT + "(" + ENDINGS + ")(?![a-z0-9])"
            + "|[a-z0-9-]" + SPACE + "{0,2}" + DOT + SPACE + "{1,2}(" + ENDINGS + ")(?![a-z0-9 \\u00A0\\u202F]))");
    /** A date that is not glued to more digits (taken out before the phone check). */
    private static final Pattern DATE = Pattern.compile("(?<![0-9])(?<![0-9]" + GAP + "{1,3})("
            + "(19|20)[0-9]{2}[./-](0?[1-9]|1[0-2])[./-](0?[1-9]|[12][0-9]|3[01])"
            + "|(0?[1-9]|[12][0-9]|3[01])[./-](0?[1-9]|1[0-2])[./-]((19|20)[0-9]{2}|[0-9]{2})"
            + "|(0?[1-9]|[12][0-9]|3[01])/(0?[1-9]|1[0-2]))(?![0-9])(?!" + GAP + "{1,3}[0-9]{3})");
    /** A time (10:30, 10.30, 10h30) that is not glued to more digits. */
    private static final Pattern TIME = Pattern.compile("(?<![0-9])(?<![0-9]" + GAP + "{1,3})"
            + "([01]?[0-9]|2[0-3])[.:hH][0-5][0-9](?![0-9])(?!" + GAP + "{1,3}[0-9]{3})");
    /** 9 or more digits joined by anything but letters (spaces, dots, commas, dashes, brackets, emoji...). */
    private static final Pattern PHONE = Pattern.compile("[0-9](?:" + GAP + "*[0-9]){8,}");

    private EventText() {}

    static boolean hasOddChar(String t) {
        return ODD.matcher(t).find();
    }

    static boolean hasLink(String t) {
        return LINK_RX.matcher(t).find();
    }

    /** A phone-shaped run of digits, once the dates and then the times are taken out. */
    static boolean hasPhone(String t) {
        String s = DATE.matcher(oneUnitPerCharacter(t)).replaceAll(" # ");
        s = TIME.matcher(s).replaceAll(" # ");
        return PHONE.matcher(s).find();
    }

    /** null when the text passes (agenda_text_ok(t, min, max)), else why: TOO_LONG, EMPTY, ODD_CHAR, LINK, NUMBER. */
    static String problem(String t, int min, int max) {
        if (t == null || t.codePointCount(0, t.length()) > max) return TOO_LONG;
        String trimmed = trimSpaces(t);
        if (trimmed.codePointCount(0, trimmed.length()) < min) return EMPTY;
        if (hasOddChar(t)) return ODD_CHAR;
        if (hasLink(t)) return LINK;
        if (hasPhone(t)) return NUMBER;
        return null;
    }

    /** The whole rule for one event: title, place, and a number cut in two between them. */
    static String eventProblem(String title, String place) {
        String p = problem(title, 1, TITLE_MAX);
        if (p != null) return p;
        p = problem(place == null ? "" : place, 0, PLACE_MAX);
        if (p != null) return p;
        return hasPhone(title + " " + (place == null ? "" : place)) ? NUMBER : null;
    }

    /**
     * Postgres counts an emoji as one character, Java as two: the gaps of the phone check
     * ({1,3}) count characters, so each character above U+FFFF becomes one «#» (it is a gap
     * either way: not a digit, not a Latin letter).
     */
    private static String oneUnitPerCharacter(String t) {
        StringBuilder out = new StringBuilder(t.length());
        t.codePoints().forEach(cp -> {
            if (Character.isSupplementaryCodePoint(cp)) out.append('#');
            else out.append((char) cp);
        });
        return out.toString();
    }

    /** Postgres btrim(): spaces only, at both ends. */
    private static String trimSpaces(String t) {
        int a = 0;
        int b = t.length();
        while (a < b && t.charAt(a) == ' ') a++;
        while (b > a && t.charAt(b - 1) == ' ') b--;
        return t.substring(a, b);
    }
}
