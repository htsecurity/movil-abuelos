package org.abueloos.os;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The one phone-number formatter for every screen.
 * Spanish numbers show as 3-3-3 («600 000 001»), also while she types («600 0»); a leading +34
 * or 0034 is dropped. International numbers show in full with their «+» prefix. Short service numbers
 * (112, 061, 016, 4-digit services) and codes with * or # stay as they are.
 */
public final class PhoneFormat {
    private static final int SHORT_NUMBER_MAX_DIGITS = 4;
    private static final int SPANISH_DIGITS = 9;
    private static final int GROUP = 3;

    private static final String[] DIGIT_WORDS = {
            "cero", "uno", "dos", "tres", "cuatro", "cinco", "seis", "siete", "ocho", "nueve"
    };

    private static final Pattern PHONE_IN_SPEECH = Pattern.compile(
            "(?<![0-9:])(?:\\+34[\\s-]*)?([0-9][0-9\\s-]{5,16}[0-9])(?![0-9:])");

    private PhoneFormat() {}

    public static String display(String raw) {
        if (raw == null) return "";
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) return "";
        if (trimmed.indexOf('*') >= 0 || trimmed.indexOf('#') >= 0) return trimmed;

        String digits = trimmed.replaceAll("[^0-9]", "");
        boolean plus = trimmed.startsWith("+");
        if (plus && digits.startsWith("34")) {
            return groupSpanish(digits.substring(2));
        }
        if (!plus && digits.startsWith("0034")) {
            return groupSpanish(digits.substring(4));
        }
        if (plus || digits.startsWith("00")) {
            return international(trimmed, plus ? digits : digits.substring(2));
        }
        return groupSpanish(digits);
    }

    /** The number as the voice reads it: «seis cero cero, cero cero cero, cero cero uno». */
    public static String forSpeech(String raw) {
        return humanized(display(raw));
    }

    /**
     * Converts any 6..13 digit phone number (e.g. "600 000 001") into natural Spanish blocks of three
     * ("seis cero cero, cero cero cero, cero cero uno") so TTS never says "seiscientos millones...".
     */
    static String humanized(String text) {
        if (text == null || text.isEmpty()) return "";
        Matcher m = PHONE_IN_SPEECH.matcher(text);
        StringBuffer out = new StringBuffer();
        while (m.find()) {
            String digits = (Language.italian() ? m.group() : m.group(1)).replaceAll("[^0-9]", "");
            if (!Language.italian() && digits.length() == 11 && digits.startsWith("34")) {
                digits = digits.substring(2);
            }
            if (digits.length() >= 6 && digits.length() <= 13) {
                StringBuilder words = new StringBuilder();
                for (int i = 0; i < digits.length(); i++) {
                    int d = digits.charAt(i) - '0';
                    words.append(Language.italian() ? ItalianTime.number(d) : DIGIT_WORDS[d]);
                    if (i < digits.length() - 1) {
                        words.append(((i + 1) % 3 == 0) ? ", " : " ");
                    }
                }
                m.appendReplacement(out, Matcher.quoteReplacement(words.toString()));
            }
        }
        m.appendTail(out);
        return out.toString();
    }

    private static String groupSpanish(String digits) {
        if (digits.length() > SPANISH_DIGITS) return digits;
        // Service numbers start with 0 or 1 and stay whole; a subscriber number (6, 7, 8 or 9)
        // is grouped from its fourth digit, so «600 0» never jumps from «6000» while she types.
        if (digits.length() <= SHORT_NUMBER_MAX_DIGITS && !startsLikeSubscriber(digits)) return digits;
        StringBuilder out = new StringBuilder(digits.length() + 2);
        for (int i = 0; i < digits.length(); i++) {
            if (i > 0 && i % GROUP == 0) out.append(' ');
            out.append(digits.charAt(i));
        }
        return out.toString();
    }

    private static boolean startsLikeSubscriber(String digits) {
        return !digits.isEmpty() && digits.charAt(0) >= '6' && digits.charAt(0) <= '9';
    }

    /** Keeps the caller's own spacing when there is one («+44 7700 900123»), else «+447700900123». */
    private static String international(String trimmed, String digitsAfterPrefix) {
        String spaced = trimmed.replaceAll("[^0-9 ]", " ").trim().replaceAll(" +", " ");
        if (trimmed.startsWith("00")) spaced = spaced.replaceFirst("^00 ?", "");
        if (spaced.replace(" ", "").equals(digitsAfterPrefix) && spaced.contains(" ")) {
            return "+" + spaced;
        }
        return "+" + digitsAfterPrefix;
    }
}
