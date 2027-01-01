package org.abueloos.os;

/** Plain-JVM checks for the WhatsApp notices: which notifications count and what name is said. */
public final class WhatsAppSelfTest {
    private static int failures = 0;

    public static void main(String[] args) {
        String wa = "com.whatsapp";
        eq("a chat message", true, WhatsAppRules.isChatMessage(wa, "msg", true, false, false, 4));
        eq("a chat message on an old WhatsApp without MessagingStyle", true, WhatsAppRules.isChatMessage(wa, "msg", false, false, false, 4));
        eq("WhatsApp Business too", true, WhatsAppRules.isChatMessage("com.whatsapp.w4b", null, true, false, false, 3));
        eq("the summary of several chats is not a message", false, WhatsAppRules.isChatMessage(wa, "msg", true, true, false, 4));
        eq("a call rings by itself", false, WhatsAppRules.isChatMessage(wa, "call", false, false, true, 4));
        eq("looking for new messages is not a message", false, WhatsAppRules.isChatMessage(wa, null, false, false, false, 4));
        eq("a muted chat stays quiet", false, WhatsAppRules.isChatMessage(wa, "msg", true, false, false, 2));
        eq("other apps are never looked at", false, WhatsAppRules.isChatMessage("com.bank", "msg", true, false, false, 4));

        eq("plain name", "Pilar", WhatsAppRules.displayName("Pilar"));
        eq("the count is dropped", "Familia", WhatsAppRules.displayName("Familia (3 mensajes)"));
        eq("the count is dropped, Spanish long form", "Familia", WhatsAppRules.displayName("Familia (3 mensajes nuevos)"));
        eq("a name in brackets stays", "Ana (vecina)", WhatsAppRules.displayName("Ana (vecina)"));
        eq("a year in brackets stays", "Viaje (2026)", WhatsAppRules.displayName("Viaje (2026)"));
        eq("emoji are not read out", "Nietos", WhatsAppRules.displayName("\u200eNietos \uD83D\uDC68\u200D\uD83D\uDC69\u200D\uD83D\uDC67\u2764\uFE0F"));
        eq("accents stay", "Mª José Núñez", WhatsAppRules.displayName(" Mª  José Núñez "));
        eq("only emoji leaves nothing", "", WhatsAppRules.displayName("\u2764\uFE0F"));
        eq("no title", "", WhatsAppRules.displayName(null));

        eq("a number instead of a name", "+34600111222", WhatsAppRules.phoneIn(WhatsAppRules.displayName("\u200e+34 600 11 12 22")));
        // WhatsApp writes numbers between direction marks, with no-break spaces and typographic hyphens.
        String fancy = "\u202a+34\u00a0600\u202f11\u201112\u201122\u202c";
        eq("a number with Unicode spaces and hyphens", "+34600111222", WhatsAppRules.phoneIn(WhatsAppRules.displayName(fancy)));
        eq("which is a stranger too", true, WhatsAppRules.isStranger(fancy, WhatsAppRules.displayName(fancy)));
        eq("the count is dropped after a no-break space", "Familia", WhatsAppRules.displayName("Familia\u00a0(3\u00a0mensajes)"));
        eq("the stranger's sign with a narrow space", "Hijo", WhatsAppRules.displayName("~\u202fHijo"));
        eq("a name is not a number", "", WhatsAppRules.phoneIn("Pilar 2"));
        eq("a short figure is not a number", "", WhatsAppRules.phoneIn("112"));
        eq("a saved contact is not a stranger", false, WhatsAppRules.isStranger("Pilar", "Pilar"));
        eq("a bare number is a stranger", true, WhatsAppRules.isStranger("+34 600 11 12 22", "+34 600 11 12 22"));
        eq("a name the stranger chose is a stranger", true, WhatsAppRules.isStranger("\u200e~Hijo", "Hijo"));
        eq("also behind a no-break space", true, WhatsAppRules.isStranger("\u00a0~\u202fHijo", "Hijo"));
        eq("no name is a stranger", true, WhatsAppRules.isStranger("\u2764\uFE0F", ""));

        eq("Android says it is a group", true, WhatsAppRules.isGroup(true, true, true));
        eq("a titled chat Android says is not a group", false, WhatsAppRules.isGroup(true, false, true));
        eq("without Android's flag the title decides", true, WhatsAppRules.isGroup(false, false, true));
        eq("no flag and no title is one person", false, WhatsAppRules.isGroup(false, false, false));

        eq("the chat's own number", "+34600111222", WhatsAppRules.phoneOf("+34 600 11 12 22", ""));
        eq("the number in the id wins over the title", "+34600999888", WhatsAppRules.phoneOf("+34 600 11 12 22", "34600999888@s.whatsapp.net"));
        eq("a stranger who calls himself her daughter's number", "", WhatsAppRules.phoneOf("~600 111 222", null));
        eq("the same behind invisible marks", "", WhatsAppRules.phoneOf("\u200e\u00a0~\u202f+34 600 11 12 22", ""));
        eq("that name is a stranger", true, WhatsAppRules.isStranger("~600 111 222", "600 111 222"));
        eq("the number inside WhatsApp's chat id", "+34600111222", WhatsAppRules.phoneInId("34600111222@s.whatsapp.net"));
        eq("a group id has no number", "", WhatsAppRules.phoneInId("120363041234567890@g.us"));
        eq("a hidden id has no number", "", WhatsAppRules.phoneInId("123456789012345@lid"));
        eq("no id", "", WhatsAppRules.phoneInId(null));

        String huge = "123456" + "-".repeat(100_000);
        eq("valid title at the input limit", true, WhatsAppRules.usableTitle("a".repeat(4_096)));
        eq("one more character", false, WhatsAppRules.usableTitle("a".repeat(4_097)));
        eq("no title to announce", false, WhatsAppRules.usableTitle(null));
        eq("an oversized title cannot identify a caller", "", WhatsAppRules.phoneOf(huge, ""));
        eq("do not extract the start of an oversized number", "", WhatsAppRules.phoneIn(huge));
        eq("no invented sender from a long title", true, WhatsAppRules.displayName(huge).isEmpty());
        eq("an unreadable title is untrusted", true, WhatsAppRules.isStranger(huge, "Ana"));
        eq("an independent chat id still wins", "+123456", WhatsAppRules.phoneOf(huge, "123456@s.whatsapp.net"));

        eq("the first message is said", true, WhatsAppRules.speaksAgain(0L, 5_000L, false));
        eq("the next one in a row is only counted", false, WhatsAppRules.speaksAgain(5_000L, 65_000L, false));
        eq("later it is said again", true, WhatsAppRules.speaksAgain(5_000L, 5_000L + WhatsAppRules.REPEAT_QUIET_MS, false));
        eq("a busy group stays quiet much longer", false, WhatsAppRules.speaksAgain(5_000L, 5_000L + WhatsAppRules.REPEAT_QUIET_MS, true));
        eq("and then it is said again", true, WhatsAppRules.speaksAgain(5_000L, 5_000L + WhatsAppRules.GROUP_QUIET_MS, true));

        if (failures > 0) {
            System.out.println("WHATSAPP SELFTEST FAILED: " + failures);
            System.exit(1);
        }
        System.out.println("WHATSAPP SELFTEST OK");
    }

    private static void eq(String what, Object expected, Object got) {
        if (expected.equals(got)) return;
        failures++;
        System.out.println("FAIL " + what + ": expected «" + expected + "», got «" + got + "»");
    }
}
