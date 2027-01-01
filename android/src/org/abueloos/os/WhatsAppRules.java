package org.abueloos.os;

import java.util.regex.Pattern;

/**
 * Which WhatsApp notifications become a notice for her, and what name it shows. Pure: no Android
 * types, so tools/WhatsAppSelfTest.java checks it on a plain JVM. The text of a message never
 * reaches this class.
 */
final class WhatsAppRules {
    static final String PERSONAL = "com.whatsapp";
    static final String BUSINESS = "com.whatsapp.w4b";
    private static final String CATEGORY_MESSAGE = "msg";
    /** NotificationManager.IMPORTANCE_DEFAULT: below it the chat is muted in WhatsApp. */
    private static final int AUDIBLE_IMPORTANCE = 3;
    /** Several messages in a row from one chat are announced once; the card counts the rest. */
    static final long REPEAT_QUIET_MS = 2 * 60_000L;
    /** A family group can go on all day: it is announced at most this often. */
    static final long GROUP_QUIET_MS = 30 * 60_000L;
    private static final int MIN_PHONE_DIGITS = 6;
    // Allow room for emoji, formatting and unread counts. Reject pathological titles
    // before normalisation. Truncating one could turn its prefix into a phone number.
    private static final int MAX_TITLE_UNITS = 4_096;
    /** WhatsApp's own id of a chat with one person: the number, without «+». */
    private static final Pattern PERSON_ID = Pattern.compile("(\\d{6,15})@s\\.whatsapp\\.net");

    /** «Familia (3 mensajes)», «Famiglia (3 messaggi)», «Family (3 messages)»: the count is not the name. */
    private static final Pattern COUNT_SUFFIX = Pattern.compile("\\s*\\(\\d+\\s+\\p{L}+(\\s+\\p{L}+)?\\)\\s*$");
    /** Emoji, symbols and invisible direction marks: the voice would spell them out. */
    private static final Pattern NOT_SPOKEN = Pattern.compile("[\\p{So}\\p{Sk}\\p{Cf}\\p{Cs}\\p{Co}\\uFE0F\\u20E3]");
    /** WhatsApp uses no-break spaces and typographic hyphens, above all inside phone numbers. */
    private static final Pattern ANY_SPACE = Pattern.compile("[\\p{Z}\\s]+");
    private static final Pattern ANY_HYPHEN = Pattern.compile("\\p{Pd}");
    private static final Pattern PHONE = Pattern.compile("\\+?[\\d\\s().-]+");

    private WhatsAppRules() {}

    static boolean usableTitle(CharSequence title) {
        return title != null && title.length() > 0 && title.length() <= MAX_TITLE_UNITS;
    }

    static boolean isWhatsApp(String pkg) {
        return PERSONAL.equals(pkg) || BUSINESS.equals(pkg);
    }

    /**
     * True for a message of one chat. Left out: the summary of several chats (each chat has its own),
     * calls (they ring by themselves), ongoing work («Buscando mensajes nuevos») and muted chats.
     */
    static boolean isChatMessage(String pkg, String category, boolean hasMessages, boolean groupSummary,
                                 boolean ongoing, int importance) {
        return isWhatsApp(pkg) && !groupSummary && !ongoing && importance >= AUDIBLE_IMPORTANCE
                && (hasMessages || CATEGORY_MESSAGE.equals(category));
    }

    /** The chat's name as it can be shown and said: no count, no emoji, no «~»; "" when nothing is left. */
    static String displayName(String title) {
        String t = COUNT_SUFFIX.matcher(clean(title)).replaceFirst("");
        if (t.startsWith("~")) t = t.substring(1);
        return t.trim();
    }

    private static String clean(String title) {
        if (!usableTitle(title)) return "";
        return ANY_SPACE.matcher(NOT_SPOKEN.matcher(title).replaceAll("")).replaceAll(" ").trim();
    }

    /**
     * The number of a chat with one person: the one in its id, or the one WhatsApp shows as the title of
     * someone without a name. Never one after «~»: a stranger can call himself her daughter's number.
     */
    static String phoneOf(String title, String chatId) {
        String own = phoneInId(chatId);
        if (!own.isEmpty()) return own;
        return clean(title).startsWith("~") ? "" : phoneIn(displayName(title));
    }

    /** The number when WhatsApp shows one instead of a name (someone not in the phone's contacts), else "". */
    static String phoneIn(String name) {
        if (!usableTitle(name) || !PHONE.matcher(ANY_HYPHEN.matcher(name).replaceAll("-")).matches()) return "";
        String digits = name.replaceAll("\\D", "");
        return digits.length() < MIN_PHONE_DIGITS ? "" : (name.trim().startsWith("+") ? "+" : "") + digits;
    }

    /** The number in a chat's id, so a contact of hers is known even if WhatsApp only shows «~Ana»; else "". */
    static String phoneInId(String chatId) {
        java.util.regex.Matcher m = PERSON_ID.matcher(chatId == null ? "" : chatId);
        return m.matches() ? "+" + m.group(1) : "";
    }

    /** Android's own flag decides; only a notification without it is judged by having a chat title. */
    static boolean isGroup(boolean hasFlag, boolean flag, boolean hasChatTitle) {
        return hasFlag ? flag : hasChatTitle;
    }

    /** WhatsApp writes «~Nombre» for the name a stranger chose, and a bare number when there is none. */
    static boolean isStranger(String title, String name) {
        return !usableTitle(title) || !usableTitle(name) || clean(title).startsWith("~") || !phoneIn(name).isEmpty();
    }

    /** lastSpokenMs 0 = this chat was not announced yet. */
    static boolean speaksAgain(long lastSpokenMs, long nowMs, boolean group) {
        return lastSpokenMs <= 0L || nowMs - lastSpokenMs >= (group ? GROUP_QUIET_MS : REPEAT_QUIET_MS);
    }
}
