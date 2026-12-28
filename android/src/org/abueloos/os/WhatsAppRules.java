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
    private static final int MIN_PHONE_DIGITS = 6;

    /** «Familia (3 mensajes)», «Famiglia (3 messaggi)», «Family (3 messages)»: the count is not the name. */
    private static final Pattern COUNT_SUFFIX = Pattern.compile("\\s*\\(\\d+\\s+\\p{L}+(\\s+\\p{L}+)?\\)\\s*$");
    /** Emoji, symbols and invisible direction marks: the voice would spell them out. */
    private static final Pattern NOT_SPOKEN = Pattern.compile("[\\p{So}\\p{Sk}\\p{Cf}\\p{Cs}\\p{Co}\\uFE0F\\u20E3]");
    /** WhatsApp uses no-break spaces and typographic hyphens, above all inside phone numbers. */
    private static final Pattern ANY_SPACE = Pattern.compile("[\\p{Z}\\s]+");
    private static final Pattern ANY_HYPHEN = Pattern.compile("\\p{Pd}");
    private static final Pattern PHONE = Pattern.compile("\\+?[\\d\\s().-]+");

    private WhatsAppRules() {}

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
        if (title == null) return "";
        String t = ANY_SPACE.matcher(NOT_SPOKEN.matcher(title).replaceAll("")).replaceAll(" ").trim();
        t = COUNT_SUFFIX.matcher(t).replaceFirst("");
        if (t.startsWith("~")) t = t.substring(1);
        return t.trim();
    }

    /** The number when WhatsApp shows one instead of a name (someone not in the phone's contacts), else "". */
    static String phoneIn(String name) {
        if (name == null || !PHONE.matcher(ANY_HYPHEN.matcher(name).replaceAll("-")).matches()) return "";
        String digits = name.replaceAll("\\D", "");
        return digits.length() < MIN_PHONE_DIGITS ? "" : (name.trim().startsWith("+") ? "+" : "") + digits;
    }

    /** WhatsApp writes «~Nombre» for the name a stranger chose, and a bare number when there is none. */
    static boolean isStranger(String title, String name) {
        String t = title == null ? "" : NOT_SPOKEN.matcher(title).replaceAll("").trim();
        return name.isEmpty() || t.startsWith("~") || !phoneIn(name).isEmpty();
    }

    /** lastSpokenMs 0 = this chat was not announced yet. */
    static boolean speaksAgain(long lastSpokenMs, long nowMs) {
        return lastSpokenMs <= 0L || nowMs - lastSpokenMs >= REPEAT_QUIET_MS;
    }
}
