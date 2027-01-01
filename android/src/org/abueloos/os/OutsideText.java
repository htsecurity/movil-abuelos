package org.abueloos.os;

/**
 * Text that somebody else wrote (the sender of a message, the name of a chat, a contact, a medicine), before this
 * phone keeps it, draws it or reads it aloud. Pure Java: StrangerTextSelfTest feeds it strange texts.
 */
final class OutsideText {
    /** WhatsApp allows 100 letters in the name of a group: no name she has is longer. */
    static final int NAME_MAX = 100;
    /** The voice refuses more than 4,000 letters at once and then says nothing: this leaves room for the words around it. */
    static final int BODY_MAX = 3_000;

    /** About a minute of talk without a pause: what she may ask for is long over. The work grows with its square. */
    static final int HEARD_MAX = 600;

    private static final String CUT = "…";
    private static final String NO_NAME = "?";

    private OutsideText() {}

    /** A name on one line, with ordinary spaces and no longer than NAME_MAX: every place that draws it counts on it. */
    static String name(String raw) {
        String s = cut(raw, NAME_MAX);
        if (s == null) return null;
        StringBuilder out = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) out.append(isSpace(s.charAt(i)) ? ' ' : s.charAt(i));
        return out.toString().trim();
    }

    /** The words of a message or of a medicine, no longer than the voice can read. */
    static String body(String raw) {
        return cut(raw, BODY_MAX);
    }

    /** What the recogniser heard. */
    static String heard(String raw) {
        return cut(raw, HEARD_MAX);
    }

    /** At most this many letters, never half an emoji, and an ellipsis where it was cut. */
    static String cut(String s, int most) {
        if (s == null || s.length() <= most) return s;
        int end = most - CUT.length();
        if (Character.isHighSurrogate(s.charAt(end - 1)) && Character.isLowSurrogate(s.charAt(end))) end--;
        return s.substring(0, end) + CUT;
    }

    /** The first letter of the first two words, or the first two of an only word; whole letters, never half an emoji. */
    static String initials(String name) {
        if (name == null) return NO_NAME;
        int first = wordFrom(name, 0);
        if (first == name.length()) return NO_NAME;
        int afterFirst = first + Character.charCount(name.codePointAt(first));
        int second = wordFrom(name, wordEnd(name, first));
        if (second == name.length()) second = afterFirst;
        String letters = name.substring(first, afterFirst);
        if (second < name.length() && !isSpace(name.codePointAt(second))) letters += new String(Character.toChars(name.codePointAt(second)));
        return letters.toUpperCase();
    }

    /** Minutes of the day of «15:00», or -1 when it cannot be read. */
    static int minutes(String hm) {
        String[] parts = hm == null ? new String[0] : hm.split(":");
        if (parts.length < 2) return -1;
        try {
            long hours = Integer.parseInt(parts[0].trim());
            long minutes = Integer.parseInt(parts[1].trim());
            return hours < 0 || minutes < 0 || hours > 24 || minutes > 99 ? -1 : (int) (hours * 60 + minutes);
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private static int wordFrom(String s, int from) {
        int i = from;
        while (i < s.length() && isSpace(s.codePointAt(i))) i += Character.charCount(s.codePointAt(i));
        return i;
    }

    private static int wordEnd(String s, int from) {
        int i = from;
        while (i < s.length() && !isSpace(s.codePointAt(i))) i += Character.charCount(s.codePointAt(i));
        return i;
    }

    /** Every space and line break, the ones that do not break too: String.trim() and the patterns of Android do not agree on them. */
    private static boolean isSpace(int c) {
        return Character.isWhitespace(c) || Character.isSpaceChar(c) || Character.isISOControl(c);
    }
}
