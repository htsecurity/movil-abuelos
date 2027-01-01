package org.abueloos.os;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Plain-JVM checks for the sizes of her screens. The heights are the usable dp of real phones with
 * and without the three-button bar: 485 and 497 (720x1280, display size "large", with the bar), 545
 * (without), 568 and 616 (720x1280), 728 and 776 (720x1600), 748 and 796 (1080x2340), 816, 842 and
 * 890 (1080x2400).
 */
public final class ScreenRulesSelfTest {
    private static final int[] HEIGHTS = {485, 497, 530, 545, 568, 599, 600, 616, 640, 680, 728, 739, 740, 748,
            776, 796, 816, 819, 820, 842, 866, 890, 1000};
    private static final int[] WIDTHS = {320, 360, 384, 411};
    private static int failures = 0;

    public static void main(String[] args) {
        for (int w : WIDTHS) {
            for (int h : HEIGHTS) {
                ScreenRules r = new ScreenRules(w, h);
                String at = w + "x" + h + " ";
                frame(at, r);
                for (int count = 0; count <= 13; count++) people(at + count + " people: ", r, count);
                appointment(at, r);
                countdown(at, r, r.countdown());
                countdown(at + "long name: ", r, r.countdownWithLongName());
                longName(at, r);
                pad(at, r);
                callPad(at, r);
                preguntar(at, r);
                medicine(at, r, r.medicine(false), false);
                medicine(at + "fasting: ", r, r.medicine(true), true);
                search(at, r);
                sms(at + "relative: ", r, r.sms(false), false);
                sms(at + "stranger: ", r, r.sms(true), true);
            }
        }
        usable();
        classes();
        keypad();
        peoplePerPage();
        shortestScreens();
        largerPhonesAsBefore();
        pagesOfAMessage();
        randomMessages();
        pagesSeenAndHeard();
        warningSize();
        names();
        namesInARow();
        namesOnTheHomeCard();
        links();
        fullStops();
        smishing();
        smishingLikeASentence();
        onlyALink();
        randomTexts();
        if (failures > 0) {
            System.out.println("SCREEN RULES SELFTEST FAILED: " + failures);
            System.exit(1);
        }
        System.out.println("SCREEN RULES SELFTEST OK");
    }

    private static void frame(String at, ScreenRules r) {
        eq(at + "content", r.content() + r.top + r.title + r.titleGap + r.bottom, r.height);
        range(at + "lower key", r.navKey(), 64, 88);
        range(at + "answer key", r.answerKey(), 88, 152);
        range(at + "hang up key", r.hangUpKey(), 88, 96);
    }

    /** An appointment on the shortest phones: icon, three lines of title, two of place, two lower keys. */
    private static void appointment(String at, ScreenRules r) {
        float inside = r.content() - 2 * (r.navKey() + r.gap) - 24;
        float text = 48 + 6 + 3 * 1.3f * r.eventTitleSp() + 6 + 2 * 1.3f * 24;
        yes(at + "an appointment is whole", text <= inside);
        yes(at + "its title", r.eventTitleSp() >= 28f);
    }

    /** 720x1280 at both display sizes, 24 dp of status bar, with the three-button bar and with the gesture line. */
    private static void usable() {
        eq("density 320 with the bar", size(ScreenRules.usableDp(720, 1280, 0, 48, 0, 96, 2f)), "360x568");
        eq("density 320 without it", size(ScreenRules.usableDp(720, 1280, 0, 48, 0, 0, 2f)), "360x616");
        eq("density 360 with the bar", size(ScreenRules.usableDp(720, 1280, 0, 54, 0, 108, 2.25f)), "320x497");
        eq("the bar and the cutout at the sides", size(ScreenRules.usableDp(1280, 720, 96, 48, 48, 0, 2f)), "568x336");
    }

    private static String size(int[] dp) {
        return dp[0] + "x" + dp[1];
    }

    /** The class of each phone decides its card, its letter and its keys: none changes by accident. */
    private static void classes() {
        eq("720x1600 with the bar is small", new ScreenRules(360, 728).tiny, true);
        eq("the last small one", new ScreenRules(360, 739).tiny, true);
        eq("1080x2340 is not", new ScreenRules(384, 748).tiny, false);
        eq("the first that is not", new ScreenRules(360, 740).tiny, false);
        eq("a narrow one is", new ScreenRules(339, 900).tiny, true);
        eq("340 is not", new ScreenRules(340, 900).tiny, false);
        eq("1080x2400 with the bar is short", new ScreenRules(411, 819).compact, true);
        eq("the first roomy one", new ScreenRules(411, 820).compact, false);
        eq("a narrow one is not roomy", new ScreenRules(399, 900).compact, true);
        eq("400 is", new ScreenRules(400, 900).compact, false);
    }

    private static void keypad() {
        StringBuilder keys = new StringBuilder();
        for (String[] row : ScreenRules.KEYPAD) keys.append(String.join("", row)).append(' ');
        eq("the keys of MARCAR as on every phone", keys.toString(), "123 456 789 *0# ");
    }

    // --- LLAMAR ---------------------------------------------------------------------------------

    private static void people(String at, ScreenRules r, int count) {
        ScreenRules.People p = r.people(count);
        int keys = p.pages > 1 ? 3 : 2;
        range(at + "a card", p.card, 64, 1000);
        range(at + "a key", p.key, 64, 88);
        range(at + "gap", p.gap, 3, 10);
        yes(at + "all rows fit", p.perPage * p.card + keys * p.key + (p.perPage - 1 + keys) * p.gap <= r.content());
        yes(at + "the cards are not lower than the keys from 72 on", p.key <= 72 || p.card >= 88);
        // Every person once, in order: the row shows and calls the same place of the list.
        int next = 0;
        for (int page = 0; page < p.pages; page++) {
            eq(at + "page stays", p.page(page), page);
            for (int row = 0; row < p.perPage; row++) {
                int who = p.personAt(page, row);
                if (next < count) eq(at + "page " + page + " row " + row, who, next++);
                else eq(at + "empty row", who, ScreenRules.NOBODY);
            }
        }
        eq(at + "nobody is left out", next, count);
        eq(at + "after the last page", p.personAt(p.pages, 0), ScreenRules.NOBODY);
        eq(at + "row past the page", p.personAt(0, p.perPage), ScreenRules.NOBODY);
        eq(at + "row before the page", p.personAt(0, -1), ScreenRules.NOBODY);
        eq(at + "page before the first", p.page(-3), 0);
        eq(at + "page past the last", p.page(99), p.pages - 1);
        eq(at + "no pages without need", p.pages > 1, count > p.perPage);
    }

    private static void peoplePerPage() {
        for (int w : WIDTHS) {
            for (int h : HEIGHTS) {
                ScreenRules r = new ScreenRules(w, h);
                for (int count = 1; count <= 4; count++) eq(h + ": up to four on one page", r.people(count).pages, 1);
                // Four to a page as always; three only where four cards of 64 dp do not exist.
                for (int count : new int[]{5, 8, 9}) eq(h + ": a longer list", r.people(count).perPage, h < 568 ? 3 : 4);
            }
        }
        ScreenRules.People nine = new ScreenRules(360, 568).people(9);
        eq("nine people", nine.pages, 3);
        eq("the first of page 2", nine.personAt(1, 0), 4);
        eq("the last of page 2", nine.personAt(1, 3), 7);
        eq("the ninth", nine.personAt(2, 0), 8);
        eq("under the ninth", nine.personAt(2, 1), ScreenRules.NOBODY);
        eq("five on a phone of 1080x2340: calling cards first", new ScreenRules(384, 748).people(5).card, 88);
        yes("a very short screen still shows somebody", new ScreenRules(320, 380).people(6).card >= 64);
    }

    // --- The countdown ----------------------------------------------------------------------------

    private static void countdown(String at, ScreenRules r, ScreenRules.Count c) {
        yes(at + "NO LLAMAR whole on the screen", c.total(r.gap) + 3 <= r.content());
        range(at + "NO LLAMAR", c.stop, r.compact ? 104 : 120, 120);
        range(at + "portrait", c.photo, 40, 140);
        yes(at + "the number fits its row", c.numberSp * 1.3f <= c.number + 0.01f);
        range(at + "the number", Math.round(c.numberSp), 60, 120);
        yes(at + "two lines of hint", c.hint >= 2 * 24 * 1.3f);
        yes(at + "two lines of hint with Android's larger text", r.compact || c.hint >= 2 * 24 * 1.15f * 1.3f);
        yes(at + "the lead", c.lead >= 30 * 1.3f);
        yes(at + "the name", c.name >= (r.compact ? 36 : 40) * 1.3f);
        if (r.height >= 616 && c.name < 58) {
            eq(at + "portrait as before", c.photo, r.compact ? 88 : 140);
            eq(at + "number as before", Math.round(c.numberSp), 120);
        }
    }

    /** A long name has its two lines on every phone; only the picture and then the number give way. */
    private static void longName(String at, ScreenRules r) {
        ScreenRules.Count one = r.countdown();
        ScreenRules.Count two = r.countdownWithLongName();
        yes(at + "two lines of name", two.name >= 2 * 22 * 1.3f);
        yes(at + "the other rows stay", two.stop == one.stop && two.hint == one.hint && two.lead == one.lead);
        yes(at + "the picture before the number", two.number == one.number || two.photo == 40);
        yes(at + "nobody grows", two.photo <= one.photo && two.number <= one.number);
    }

    // --- MARCAR -----------------------------------------------------------------------------------

    private static void pad(String at, ScreenRules r) {
        ScreenRules.Pad p = r.pad();
        yes(at + "MARCAR fits", 3 * p.key + p.call + 4 * p.digit + 7 * p.gap <= r.content());
        range(at + "BORRAR, VOLVER, INICIO", p.key, 64, 88);
        range(at + "LLAMAR AHORA", p.call, 64, 104);
        // The figure is whole from its head to its foot (0.984 of its size) over the lip of the key.
        yes(at + "a digit is whole", p.digit - 4 >= p.digitSp * 0.984f);
        if (r.height >= 568) range(at + "a digit has air", p.digit, 45, 200);
        if (r.height >= 728) range(at + "a digit key", p.digit, 65, 200);
        if (p.digit < 64) yes(at + "the digits come before the lower keys", p.key == 64 && p.call <= 88);
        yes(at + "digit size", p.digitSp >= 28f);
        // The figure (from 0.26 to 0.98 of its size) stands between the upper edge and the lip.
        float line = p.digitSp * 1.3f;
        float start = Math.max(0, (p.digit - 4 - line) / 2) - p.lift;
        yes(at + "the head of a figure", start + p.digitSp * 0.26f >= 3);
        yes(at + "the feet of a figure", start + p.digitSp * 0.984f <= p.digit - 4 - 3);
    }

    /** «Pulse 1 para...»: the figures of the keypad of a call are whole on every phone. */
    private static void callPad(String at, ScreenRules r) {
        ScreenRules.CallPad p = r.callPad();
        int frame = r.compact ? 14 : 20;
        int status = r.tiny ? 0 : r.compact ? 44 : 50;
        yes(at + "the keypad of a call fits", frame + status + p.name + p.typed + 2 * p.air + 4 * p.digit + 4 * p.gap + p.pair + p.apart
                + p.hangUp <= r.height);
        range(at + "ALTAVOZ and NÚMEROS", p.pair, 84, 152);
        range(at + "COLGAR", p.hangUp, 66, 96);
        yes(at + "ALTAVOZ and COLGAR stand apart", p.apart >= 24);
        range(at + "a digit during a call", p.digit, r.height >= 740 ? 64 : r.height >= 640 ? 60 : r.height >= 568 ? 64 : 47, 200);
        yes(at + "its size", p.digitSp >= 28f);
        // The whole line of a figure over the lip, and air around it.
        yes(at + "a digit of a call is whole", p.digit - 4 >= p.digitSp * 1.3f && p.lift == 0);
        if ((p.pair > 84 || p.hangUp > 66) && r.height < 620) yes(at + "the digits come first", p.digit >= 64);
        yes(at + "the name of who she talks to", p.name >= 36 * 1.3f);
        yes(at + "the typed digits", p.typed >= 24 * 1.3f);
        // As in 3.4.3 where there was room.
        if (r.height >= 620) {
            eq(at + "ALTAVOZ as before", p.pair, r.answerKey());
            eq(at + "COLGAR as before", p.hangUp, r.hangUpKey());
        }
    }

    // --- PREGUNTAR and MEDICINA ---------------------------------------------------------------------

    /** The card of the answer keeps its lines over keys of 64 dp: TOCA Y HABLA, two rows and INICIO. */
    private static void preguntar(String at, ScreenRules r) {
        int row = r.height < 620 ? 66 : r.compact ? 88 : 96; // as AskChoices.rowDp says
        ScreenRules.Ask a = r.ask(row);
        eq(at + "PREGUNTAR fills the screen", a.card + a.talk + 2 * a.row + a.home + 4 * a.gap, r.content());
        eq(at + "the row is the one asked for", a.row, row);
        range(at + "TOCA Y HABLA", a.talk, 64, 104);
        range(at + "INICIO", a.home, 64, 88);
        range(at + "the gap", a.gap, 3, 10);
        eq(at + "the card scrolls on a short screen", a.scrolls, r.height < 680);
        // «TE RESPONDO» and three lines of 21 dp, or one of 24 with the page and ANTERIOR / VER MÁS.
        float needs = 2 * a.pad + 22 * 1.3f + (a.scrolls ? 3 * 21 * 1.3f : 24 * 1.15f * 1.3f + 6 + 22 * 1.3f + 6 + 64);
        yes(at + "the card of the answer: " + a.card + ", needs " + needs, a.card >= needs);
    }

    /** The name of the medicine and both keys whole; the picture has what is left, and never less than a finger. */
    private static void medicine(String at, ScreenRules r, ScreenRules.Medicine m, boolean fasting) {
        int gaps = 2 * r.gap + m.apart;
        eq(at + "MEDICINA fills the screen", m.photo + m.name + m.hour + m.yes + m.later + gaps, r.content());
        range(at + "SÍ", m.yes, 88, 112);
        yes(at + "AVÍSAME LUEGO", fasting ? m.later == 0 && m.apart == 0 : m.later >= 88 && m.apart >= 12);
        yes(at + "two lines of name", m.name >= 2 * 24 * 1.3f);
        yes(at + "the hour, or what she may drink before a test", m.hour >= m.hourLines * 22 * 1.3f);
        eq(at + "two lines only before a test on a narrow screen", m.hourLines, fasting && r.width < 340 ? 2 : 1);
        yes(at + "the photo of the box: " + m.photo, m.photo >= 64);
    }

    // --- BUSCAR -----------------------------------------------------------------------------------

    private static void search(String at, ScreenRules r) {
        ScreenRules.Search s = r.search();
        eq(at + "BUSCAR adds up", s.card + s.talk + 2 * s.key + 3 * r.gap, r.content());
        range(at + "TOCA Y HABLA", s.talk, 64, 104);
        range(at + "ESCRIBIR and VOLVER", s.key, 64, 88);
        range(at + "the field", s.field, 64, 96);
        float drawn = 2 * s.pad + (s.icon > 0 ? s.icon + 24 : 6) + 2 * 30 * 1.3f + 3 * 24 * 1.3f;
        yes(at + "the whole question and its hint", s.card >= drawn);
        // Typing: what the keyboard leaves (262 dp less) holds the field, BUSCAR ESTO and VOLVER whole.
        range(at + "BUSCAR ESTO and VOLVER while typing", s.typing, 64, 88);
        int typing = s.typingPair ? s.typing + r.gap : 2 * (s.typing + r.gap);
        yes(at + "whole over the keyboard", s.field + typing <= r.content() - 262);
        if (r.height >= 568) yes(at + "one under the other where they fit", !s.typingPair);
    }

    // --- AVISO: a text message --------------------------------------------------------------------

    private static void sms(String at, ScreenRules r, ScreenRules.Sms s, boolean stranger) {
        range(at + "LLAMAR A...", s.call, 64, 96);
        range(at + "YA LO HE VISTO and INICIO", s.key, 64, 88);
        range(at + "ANTERIOR and VER MÁS", s.pager, 64, 88);
        eq(at + "tight card", s.tight, r.tiny);
        yes(at + "the shield stays for a stranger", !stranger || s.kicker);
        if (!s.tight) return;
        int rows = 8 + (s.kicker ? 29 + 1 : 0) + 34 + (stranger ? 0 : 1 + 27) + 1 + s.body + 1 + s.pager;
        eq(at + "the card and its keys fill the screen", rows + s.call + 2 * s.key + 3 * s.gap, r.content());
        yes(at + "two whole lines", s.lines() >= 2 && s.body >= 2 * 22 * 1.3f + 2);
        // The caution is one page of up to three lines, at 16 sp on the shortest screens.
        yes(at + "the caution", !stranger || s.body >= 3 * 16 * 1.3f);
        yes(at + "the call key first", s.call >= s.key);
    }

    /** Under 485 dp there may be no second line, but the first is whole (under 470 the screen scrolls). */
    private static void shortestScreens() {
        for (int h = 470; h < 485; h++) {
            for (boolean stranger : new boolean[]{false, true}) {
                ScreenRules.Sms s = new ScreenRules(320, h).sms(stranger);
                yes(h + ": one whole line", s.lines() >= 1 && s.call >= 64 && s.key >= 64 && s.pager >= 64);
            }
            yes(h + ": NO LLAMAR", new ScreenRules(320, h).countdown().stop >= 88);
        }
    }

    /** Lines of the card of version 3.4.3, that no phone may lose: its keys, rows and 24 sp text. */
    private static void largerPhonesAsBefore() {
        for (int h : HEIGHTS) {
            ScreenRules r = new ScreenRules(360, h);
            for (boolean stranger : new boolean[]{false, true}) {
                ScreenRules.Sms s = r.sms(stranger);
                if (s.tight) {
                    float before = h - 94 - (88 + 72 + 72 + 24) - 24 - (40 + 6 + 47 + 6 + 29) - (6 + 29) - (6 + 64) - 6;
                    yes(h + ": not fewer lines than before", s.lines() >= (int) (before / (24 * 1.3f)));
                } else {
                    yes(h + ": not taller keys than before", s.call + 2 * s.key + s.pager + 3 * s.gap
                            <= (r.compact ? 88 + 72 + 72 + 64 + 24 : 96 + 80 + 80 + 64 + 30));
                }
            }
        }
    }

    private static void pagesOfAMessage() {
        eq("one line", show(ScreenRules.smsPages(ends(29, 1), 60, true, false)), "0-1");
        eq("two lines a page", show(ScreenRules.smsPages(ends(29, 5), 60, false, false)), "0-2 2-4 4-5");
        eq("the last word is not left alone", show(ScreenRules.smsPages(ends(29, 5), 100, true, false)), "0-3 3-5");
        eq("the last word is not left alone", show(ScreenRules.smsPages(ends(29, 4), 100, true, false)), "0-2 2-4");
        eq("a stranger's warning is the last page", show(ScreenRules.smsPages(ends(29, 3), 60, false, true)), "0-2 2-3 warning");
        eq("a short message from a stranger", show(ScreenRules.smsPages(ends(29, 1), 60, true, true)), "0-1 warning");
        eq("a taller line (an emoji) goes to the next page", show(ScreenRules.smsPages(new int[]{29, 63}, 60, false, false)), "0-1 1-2");
        eq("half a line is no line", ScreenRules.onlyAloud(28, 29), true);
        eq("no room", ScreenRules.onlyAloud(-4, 29), true);
        eq("one whole line", ScreenRules.onlyAloud(29, 29), false);
        eq("the warning leaves the card", ScreenRules.warningLeavesCard(57, 29), true);
        eq("the warning stays", ScreenRules.warningLeavesCard(58, 29), false);
    }

    private static void randomMessages() {
        Random random = new Random(344);
        for (int n = 0; n < 4000; n++) {
            int line = 20 + random.nextInt(60);
            int room = line + random.nextInt(line * 9);
            int count = 1 + random.nextInt(40);
            boolean stranger = random.nextBoolean();
            int next = 0;
            int warnings = 0;
            for (ScreenRules.Page p : ScreenRules.smsPages(ends(line, count), room, random.nextBoolean(), stranger)) {
                if (warnings > 0) fail("a page after the warning");
                if (p.isWarning()) {
                    warnings++;
                    continue;
                }
                if (p.first != next || p.end <= p.first) fail("a line is lost or twice: " + p.first + ", expected " + next);
                if ((p.end - p.first) * line > room) fail("half a line on a page");
                next = p.end;
            }
            if (next != count) fail("lines at the end are lost");
            if (warnings != (stranger ? 1 : 0)) fail("the warning of a stranger: " + warnings);
        }
    }

    /** Every page says what it shows; the first says who wrote, the last what to do with a stranger. */
    private static void pagesSeenAndHeard() {
        String text = "Hola mamá, llego mañana a las cinco con los niños";
        int[] starts = {0, 11, 25, 39, text.length()};
        String caution = "No contestes y llama tú a Paco.";
        for (int perPage = 1; perPage <= 4; perPage++) {
            for (boolean stranger : new boolean[]{false, true}) {
                for (boolean onCard : new boolean[]{false, true}) {
                    if (onCard && !stranger) continue;
                    SmsPages p = SmsPages.of(text, starts, ScreenRules.smsPages(ends(29, 4), 29 * perPage, false, stranger && !onCard),
                            part -> "Mensaje de Ana. Dice: " + part, stranger ? caution : "", onCard);
                    int texts = (4 + perPage - 1) / perPage;
                    eq("pages", p.count(), texts + (stranger && !onCard ? 1 : 0));
                    StringBuilder seen = new StringBuilder();
                    for (int i = 0; i < p.count(); i++) {
                        yes("the voice says page " + i, p.spoken(i).contains(p.shown(i)) && !p.shown(i).isEmpty());
                        eq("who wrote, once", p.spoken(i).startsWith("Mensaje de Ana. "), i == 0);
                        for (int other = 0; other < texts; other++) {
                            if (other != i) yes("only its own page", !p.spoken(i).contains(p.shown(other)));
                        }
                        eq("the warning is said last", p.spoken(i).endsWith(caution), stranger && i == p.count() - 1);
                        eq("the page of the warning", p.isWarning(i), stranger && !onCard && i == p.count() - 1);
                        if (!p.isWarning(i)) seen.append(p.shown(i)).append(' ');
                    }
                    eq("the whole message", seen.toString().trim(), text);
                    eq("before the first", p.spoken(-1), p.spoken(0));
                    eq("past the last", p.page(99), p.count() - 1);
                }
            }
        }
        SmsPages gap = SmsPages.of("Hola\n\n\nadiós", new int[]{0, 5, 6, 7, 12}, ScreenRules.smsPages(ends(29, 4), 29, false, false), part -> "De Ana: " + part, "", false);
        eq("an empty line is no page", gap.count() + " " + gap.spoken(0) + " " + gap.spoken(1), "2 De Ana: Hola adiós");
        eq("nothing to show", SmsPages.of("  ", new int[]{0, 2}, ScreenRules.smsPages(ends(29, 1), 29, false, false), part -> part, "", false).count(), 0);
        eq("a full stop between two sentences", SmsPages.sentence("Hola mamá ") + SmsPages.sentence("¿Vienes?"), "Hola mamá.¿Vienes?");
    }

    private static void warningSize() {
        eq("it fits as it is", ScreenRules.warningPx(44, 2f, px -> true), 44);
        eq("the largest that fits", ScreenRules.warningPx(44, 2f, px -> px <= 37), 37);
        eq("never under 16 sp", ScreenRules.warningPx(44, 2f, px -> false), 32);
        eq("never under 16 sp at density 360", ScreenRules.warningPx(50, 2.25f, px -> false), 36);
    }

    private static int[] ends(int line, int count) {
        int[] ends = new int[count];
        for (int i = 0; i < count; i++) ends[i] = (i + 1) * line;
        return ends;
    }

    private static String show(List<ScreenRules.Page> pages) {
        List<String> out = new ArrayList<>();
        for (ScreenRules.Page p : pages) out.add(p.isWarning() ? "warning" : p.first + "-" + p.end);
        return String.join(" ", out);
    }

    // --- Names and links --------------------------------------------------------------------------

    private static void names() {
        eq("Bienaventurada", split("Bienaventurada"), "Bienaven-turada");
        eq("Massimilianina", split("Massimilianina"), "Massimi-lianina");
        eq("Encarnación", split("Encarnación"), "Encar-nación");
        eq("Inmaculada", split("Inmaculada"), "Inma-culada");
        eq("Pierfrancesca", split("Pierfrancesca"), "Pierfran-cesca");
        eq("Ana", split("Ana"), "Ana");
        eq("nothing to split", split("Aeiou"), "Aeiou");
        eq("on two lines", ScreenRules.hyphenated("Bienaventurada"), "Bienaven-\nturada");
        eq("the longest word of a name", ScreenRules.hyphenated("Tía Bienaventurada"), "Tía Bienaven-\nturada");
        eq("one hyphen is enough", ScreenRules.hyphenated("Rodríguez-Villanueva"), "Rodríguez-\nVillanueva");
        eq("no place for a hyphen", ScreenRules.hyphenated("Ana"), "Ana");
        eq("«İ» is one letter, not two", split("İnmaculada"), "İnma-culada");
        eq("a word said twice is broken once", ScreenRules.hyphenated("Bienaventurada Bienaventurada"), "Bienaven-\nturada Bienaventurada");
        eq("no name is longer than a hundred letters", card("Rosa ".repeat(1_000), 400, 60).replaceAll("[^R]", "").length(), 20);
        eq("the two lines of a key", ScreenRules.inTwoLines("LLAMAR A MARÍA DEL CARMEN", String::length), "LLAMAR A MARÍA\nDEL CARMEN");
        eq("one word keeps its line", ScreenRules.inTwoLines("LLAMAR", String::length), "LLAMAR");
    }

    /** Whole on one line, or on two where the row has the height, never under 22 sp; else with an ellipsis. */
    private static void namesInARow() {
        String maria = "María De La Concepción Fernández";
        // Letters half as wide as they are high; 312 dp of row; sizes as on the phone.
        eq("a short name, large", row("Paco", 312, 48), "Paco 36 1 whole");
        eq("a longer one, smaller", row("María De La Concepción", 312, 48), "María De La Concepción 27 1 whole");
        eq("no height for two lines", row(maria, 312, 48), maria + " 22 1 ellipsis");
        eq("two lines", row(maria, 312, 58), "María De La\nConcepción Fernández 22 2 whole");
        eq("two larger lines", row(maria, 312, 94), "María De La\nConcepción Fernández 30 2 whole");
        eq("too long for two", row(maria + " De Los Ángeles García", 200, 58), maria + " De Los Ángeles García 22 2 ellipsis");
        eq("one word has no second line", row("Bienaventuradaconcepciónrosario", 312, 94), "Bienaventuradaconcepciónrosario 22 1 ellipsis");
        eq("a row a little too low", row(maria, 312, 57), maria + " 22 1 ellipsis");
        for (int width = 40; width <= 400; width += 7) {
            for (float height : new float[]{34, 48, 53, 58, 94}) {
                ScreenRules.Name n = ScreenRules.name(maria, width, height, 36, 22, (text, px) -> text.length() * px / 2);
                eq("nothing of the name is lost at " + width, n.text.replace('\n', ' '), maria);
                yes("never under 22 sp", n.px >= 22 && n.px <= 36);
                yes("its lines fit the height", n.lines * n.px * 1.3f <= height || n.px * 1.3f <= 48);
                if (!n.whole) continue;
                for (String line : n.text.split("\n")) yes("whole at " + width, line.length() * n.px / 2 <= width);
                eq("as many lines as it says", n.text.split("\n").length, n.lines);
            }
        }
    }

    private static String row(String name, float width, float height) {
        ScreenRules.Name n = ScreenRules.name(name, width, height, 36, 22, (text, px) -> text.length() * px / 2);
        return n.text + " " + Math.round(n.px) + " " + n.lines + (n.whole ? " whole" : " ellipsis");
    }

    /** The yellow card of Home: 186 dp of row on the phone of 720 px, 67 of height, or 53 under a page with its own button. */
    private static void namesOnTheHomeCard() {
        eq("a short name, large", card("Paco", 186, 67), "Paco 30 1 whole");
        eq("two large lines before a small one", card("María Dolores", 160, 83), "María\nDolores 30 2 whole");
        eq("one line, when two are not larger", card("Ana María", 186, 53), "Ana María 30 1 whole");
        eq("her long name breaks after its hyphen", card("José Luis Rodríguez-Villanueva García", 186, 67),
                "José Luis Rodríguez-\nVillanueva García 18 2 whole");
        eq("her hyphen before the space", card("María-Victoria Paz", 140, 67), "María-\nVictoria Paz 23 2 whole");
        eq("the largest way to break it", card("María De La Concepción", 186, 67), "María De La\nConcepción 26 2 whole");
        eq("a long word breaks with a hyphen", card("Bienaventuradísimaguadalupe", 186, 67), "Bienaventuradí-\nsimaguadalupe 24 2 whole");
        eq("a long word after another", card("Tía Bienaventuradísimaguadalupe", 160, 67), "Tía Bienaventuradí-\nsimaguadalupe 16 2 whole");
        eq("too long for the card", card("José Luis Rodríguez-Villanueva García", 140, 67),
                "José Luis\nRodríguez-Villanueva García 22 2 ellipsis");
        eq("too long, and low", card("José Luis Rodríguez-Villanueva García", 140, 53), "José Luis\nRodríguez-Villanueva García 20 2 ellipsis");
        eq("nowhere to break it", card("Aeiouaeiouaeiouaeiouaeiouaeiou", 140, 67), "Aeiouaeiouaeiouaeiouaeiouaeiou 22 1 ellipsis");
        eq("a hidden number", card("NÚMERO OCULTO", 186, 67), "NÚMERO OCULTO 28 1 whole");
        eq("one word too long, and low", card("Bienaventuradísimaguadalupe", 100, 53), "Bienaventuradísimaguadalupe 20 1 ellipsis");
        eq("the end of a very long word", card("Bienaventuradísimaguadalupe de la Encarnación", 180, 67),
                "Bienaventuradí-\nsimaguadalupe de la Encarnación 22 2 ellipsis");
        eq("a number", card("612 345 678", 186, 67), "612 345 678 30 1 whole");
        for (String name : new String[]{"José Luis Rodríguez-Villanueva García", "Bienaventuradísimaguadalupe", "Mª Ángeles", "Ana", "Tía Bienaventurada",
                "María De La Concepción Fernández", "- Ana -", "Ana-", "-", "", " "}) {
            for (int width = 60; width <= 400; width += 7) {
                for (float height : new float[]{53, 67, 83}) {
                    ScreenRules.Name n = ScreenRules.cardName(name, width, height, 30, 22, 16, HALF);
                    String at = "«" + name + "» at " + width + "x" + height + ": ";
                    String[] lines = n.text.split("\n");
                    eq(at + "nothing is lost", n.text.replaceAll("[-\\s]", ""), name.replaceAll("[-\\s]", ""));
                    yes(at + "between 16 and 30 sp", n.px >= 16 && n.px <= 30);
                    yes(at + "one line is never under 22 sp, unless it is cut", n.lines == 2 || n.px >= 22 || !n.whole);
                    yes(at + "its two lines fit the height", n.lines == 1 || 2 * n.px * 1.3f <= height + 0.01f);
                    yes(at + "it breaks only where it says", lines.length <= n.lines);
                    yes(at + "the first line is never cut in two", lines.length < 2 || HALF.of(lines[0], n.px) <= width);
                    if (n.whole) for (String line : lines) yes(at + "whole", HALF.of(line, n.px) <= width);
                }
            }
        }
    }

    /** Letters half as wide as they are high. */
    private static final ScreenRules.Widths HALF = (text, px) -> text.length() * px / 2;

    private static String card(String name, float width, float height) {
        ScreenRules.Name n = ScreenRules.cardName(name, width, height, 30, 22, 16, HALF);
        return n.text + " " + Math.round(n.px) + " " + n.lines + (n.whole ? " whole" : " ellipsis");
    }

    private static String split(String name) {
        int at = ScreenRules.nameBreak(name);
        return at == 0 ? name : name.substring(0, at) + "-" + name.substring(at);
    }

    private static void links() {
        for (boolean known : new boolean[]{true, false}) {
            eq("a link goes whole", withoutLinks(
                    "Mira las fotos del domingo https://photos.example.com/album/abc123?x=1 son muy bonitas", known),
                    "Mira las fotos del domingo son muy bonitas");
            eq("without https", withoutLinks("Entra en www.example.org/a-b/c.html y mira", known), "Entra en y mira");
            eq("a short one at the end", withoutLinks("Mira bit.ly/3xYz", known), "Mira");
            eq("two links", withoutLinks("a http://x.es/1 b HTTPS://Y.COM/2?q=3 c", known), "a b c");
            eq("only a link", withoutLinks("https://photos.example.com/album/abc123?x=1", known), "");
            eq("on its own line", withoutLinks("Hola\nhttps://maps.example.net/?q=1,2\nbesos", known), "Hola besos");
            eq("no link", withoutLinks("Llego a las 10.30. Besos", known), "Llego a las 10.30. Besos");
            yes("a link is seen", hasLink("Su paquete: correos-es.top/x", known));
            yes("no link is seen", !hasLink("Te llamo luego, mamá. Un beso", known));
        }
        // Anybody can send a long run without spaces: it is read at once, on the main thread.
        String letters = "ja".repeat(1500);
        String dots = "a.".repeat(1500);
        String digits = "-1".repeat(1500);
        String www = "www".repeat(1000);
        soon("3000 letters", letters, letters);
        soon("3000 letters and dots", dots, dots);
        soon("3000 hyphens and digits", digits, digits);
        String hours = "1.".repeat(1500);
        soon("3000 figures and dots", hours, hours);
        String figures = "1".repeat(30_000);
        soon("30000 figures", figures, figures);
        soon("3000 letters that begin like a link", www, www);
        soon("3000 letters with a link at the end", "Hola " + letters + "https://x.example.com/1", "Hola");
        soon("3000 letters that end like a name", "Hola " + letters + ".com", "Hola");
        // The last one has no word behind: for a stranger only that one is an address.
        String sentences = "la.Es ".repeat(3000);
        soon("3000 sentences with no space", sentences, sentences.substring(0, sentences.length() - "la.Es ".length()).trim(), sentences.trim());
        String single = "a.Es ".repeat(3000);
        soon("3000 letters with their full stop", single, "", single.trim());
        String endings = "a.es.".repeat(6000);
        soon("30000 letters, all endings", endings, "", endings);
        soon("30000 letters, all endings, and a path", endings + "/", "", "");
        String slashes = "/1.es".repeat(6000);
        soon("30000 figures and bars", slashes, "", "");
        String hoursAndLetters = "1:11h.".repeat(5000);
        soon("30000 hours", hoursAndLetters, hoursAndLetters);
    }

    /** A full stop without its space is not a link: neither her daughter's hour nor a health centre's message is lost. */
    private static void fullStops() {
        String[] whole = {"Nos vemos a las 17:30.Me llamas si no puedes", "Nos vemos a las 17:30.me llamas si no puedes",
                "Quedamos a las 17.30.me llamas", "Voy a casa.Me llamas", "Su cita es el lunes.Es importante no faltar",
                "Tráigalo el día 12.Es necesario", "Pide la vez en el 3.Info en recepción",
                "Sono a casa.Io arrivo dopo", "Ci vediamo alle 17:30.Io porto il pane", "Ha llegado bien.Me alegro",
                "Es a las 10.30.Es en la planta 2", "Quedamos a las 2.me llamas", "A LAS 9:05.ME LLAMAS", "A las 23:59.es tarde",
                "Estoy en el salón.Me llamas", "Hola,cielo.Me llamas", "(12.Es necesario)", "«casa.Es grande»", "Estoy en casa.Me  \n llamas",
                "Estoy en casa.Es única", "Voy a casa.Es ésta", "Dímelo tú.Es urgente", "el lunes.Es importante", "Su ángel.Es bueno"};
        for (String body : whole) keptWhole(body, false);
        // From a stranger these are lost: before the full stop there may be the name of a bank, or a longer number.
        String[] fromHers = {"Estoy en casa.me llamas cuando puedas", "Madrid.Es precioso", "«Casa.Es grande»", "Vaya a la consulta 204.Es arriba",
                "Mañana a las 11:00h.Es en la planta 3", "Mañana a las 11.00H.Es en la planta 3", "Mañana a las 9h.Es en la planta 3",
                "Tensión 13/8.Es buena, siga igual", "Fue en 2.025.Es verdad", "Ya está reparado.Info: 910 000 001", "Tú y yo.Es", "Voy a casa.me",
                "Estoy en CASA.ME LLAMAS", "Vino mi ex-marido.Me llamas", "Y.Es verdad", "Sono a casa.io arrivo", "Santanderclientes.Es para evitarlo"};
        for (String body : fromHers) keptWhole(body, true);
        // Addresses for anybody, wherever they are: at the end of the message, or with a word behind.
        String[] links = {"http://17.es", "HTTPS://CASA.Me", "www.casa.Me", "WWW.17.Es", "www.Me", "Awww.Me", "awww.Me", "17:30.me/x", "17:30.Me/x", "casa.Me/x",
                "Correos-Es.Top/pago", "correos-es.top", "CORREOS-ES.TOP", "casa.CoM", "24h.es", "correos-es.es", "oferta24.es", "OFERTA24.ES", "correos-es.Es",
                "2-4.es", "correos.123.com", "correos-1.24.com", "correos.Es.top", "17:30.Me.top", "correos-es.es?id=7", "24hs.es", "1:75h.es", "30h.es",
                // The ending does not begin a sentence.
                "correos-es.Top", "correos-es.Com?id=7", "893421.com", "72655.top", "893421.top?id=7", "Casa.Com", "casa.Com", "casa.Net", "casa.Org",
                "casa.Xyz", "casa.Top", "casa.Ly", "casa.Click", "casa.Link", "casa.Online", "casa.Site", "12.com", "12.Top", "17:30.top", "17:30.Com", "204.Top",
                // With its path.
                "correos-es.Top:8080/x", "Correos.Es/x", "Correos.Es?u=a/b", "12.es/x", "17:30.es/x", "correos.es:8080/x", "correos-12.es"};
        // And these only for a stranger: from one of her contacts they stay.
        String[] strange = {"casa.me", "casa.ME", "casa.mE", "casa.INFO", "ana@24.es", "Correos.Es", "Correos.Es?id=7", "Correos.Es:8080", "Correos.Es#a",
                "Correos.Es-pago", "Correos.Es@x", "Correos.Es.", "Correos.Es,", "12.es?id=7", "12.es:8080", "12.es#a", "12.es-pago", "12.es.",
                // The name is not a word, nor a number that a sentence ends with.
                "bbva.es.Me", "x@casa.Me", "x@12.es", "correos-casa.Me", "correos–casa.Me", "correos.casa.Me", "correos_casa.Me", "casa24.Me", "24casa.Me", "/casa.Me", "/12.es",
                "2026.Es", "893421.Es", "204.es", "204.ES", "204.Es", "123.me", "correos-204.Me", "correos.204.Es", "correos.12.es", "pago_24.es",
                "correos.10.30.es", "10.10.30.es", "99.99.es", "24:30.es", "17:60.es", "117:30.es", "17:3.es", "2026:12.es",
                // A capital or a single letter before the full stop: the name of a bank, not the end of a sentence.
                "Santanderclientes.Es", "Correosentrega.Info", "Dgtsancion.Es", "Bancoseguro.Me", "Mercadona.Io", "Renta.Es", "T.Me", "t.Me", "SEUR.Info",
                "Ángel.Es", "bBVA.es", "11:00h.Es", "17:30h.Es"};
        for (String[] some : new String[][]{links, strange}) {
            for (String link : some) {
                for (String body : new String[]{"Hola " + link, "(" + link + ")", link, link + " ", "Hola " + link + " llamas", link + "\nEs hoy"}) {
                    // A path or a bracket behind changes nothing in these; a word behind never saves them.
                    yes("a link: " + body, hasLink(body, false));
                    eq("a stranger's is thrown away: " + body, noticeText(body, false, "-"), "");
                    yes("no address stays: " + body, !withoutLinks(body, false).contains(link));
                    eq("one of her contacts: " + body, hasLink(body, true), some == links);
                    if (some == links) yes("no address stays, from a contact: " + body, !withoutLinks(body, true).contains(link));
                    else keptWhole(body, true);
                }
            }
        }
        // These are sentences with a word behind, and addresses with nothing, or something else, behind.
        for (String open : new String[]{"correos.Es", "pago.Info", "casa.Me", "12.es", "17:30.me", "10.30.Es", "3.Io"}) {
            keptWhole("Hola " + open + " llamas", false);
            for (String behind : new String[]{"", " ", "\n", ".", "…", ")", "/x", " 7 euros", " /x", " (x)", " . a", " ?id=7", " -a", "\u200bllamas"}) {
                yes("a link: " + open + behind, hasLink("Hola " + open + behind, false));
                eq("it goes: " + open + behind, withoutLinks("Hola " + open + behind, false).contains(open), false);
                eq("from a contact only the path: " + open + behind, hasLink("Hola " + open + behind, true), behind.startsWith("/"));
            }
        }
        yes("a letter under a line belongs to the word", !hasLink("casa.Me_llamas", false));
        eq("the hour stays, the link goes", withoutLinks("A las 17:30.Me llamas. Mira www.casa.es/a", false), "A las 17:30.Me llamas. Mira");
        eq("the hour stays, the link goes, from a contact", withoutLinks("A las 17:30.Me llamas. Mira www.casa.es/a", true), "A las 17:30.Me llamas. Mira");
        eq("a sentence, and an address behind it", withoutLinks("Voy a casa.Me llamas.com hoy", false), "Voy a casa.Me hoy");
        eq("a sentence, and an address behind it, from a contact", withoutLinks("Voy a casa.me llamas.com hoy", true), "Voy a casa.me hoy");
        eq("the same address twice", withoutLinks("Es de correos.Es fiable. correos.Es", false), "Es de correos.Es fiable.");
    }

    /** One of her contacts, and a stranger unless it is lost from one. */
    private static void keptWhole(String body, boolean lostFromStranger) {
        String text = body.replaceAll("\\s{2,}", " ").trim();
        yes("no link in «" + body + "»", !hasLink(body, true));
        eq("kept whole", withoutLinks(body, true), text);
        eq("one of a contact gets through", noticeText(body, true, "-"), text);
        eq("a stranger's", noticeText(body, false, "-"), lostFromStranger ? "" : text);
        eq("a link, from a stranger: " + body, hasLink(body, false), lostFromStranger);
    }

    /** No address of a scam gets through, in small letters or capitals, with a path or without. */
    private static void smishing() {
        String[] scams = {
                "Correos: su paquete está retenido, pague 1,79 EUR en %s", "Su paquete no se ha podido entregar. Elija otra hora: %s",
                "SEUR: falta el número de la calle. Complete sus datos en %s", "GLS: último intento de entrega,%s",
                "Aduanas: 2,99 EUR pendientes. %s", "Banco: acceso desde un dispositivo nuevo. Si no ha sido usted: %s",
                "Su tarjeta ha sido bloqueada. Actívela aquí %s", "Cargo de 899 EUR. Para anularlo entre en %s.",
                "BBVA: su cuenta será suspendida hoy, verifique en:%s", "Santander: nueva firma digital (%s)",
                "DGT: tiene una multa sin pagar de 35 EUR. %s", "DGT: evite el recargo antes de las 17:30.%s",
                "Sede de Tráfico: consulte su expediente en %s", "Agencia Tributaria: devolución de 312,40 EUR en %s",
                "Hacienda: su reembolso caduca mañana. Solicítelo: %s", "Seguridad Social: renueve su tarjeta sanitaria en %s",
                "Endesa: factura duplicada, reclame 48 EUR en %s", "Mamá, se me ha roto el móvil, escríbeme por %s",
                "Ha ganado un vale de 500 EUR. Recójalo en \"%s\"", "Netflix: pago rechazado. Actualice sus datos: %s"};
        String[] hosts = {
                "correos-es.top", "envio-paquete.info", "seur.entrega-24h.com", "gls-reparto.online", "aduanas-pago.site",
                "bancoseguro-cliente.com", "activar-tarjeta.xyz", "anular-cargo.click", "bbva.es-verifica.net", "firma-santander.link",
                "multas-dgt.top", "dgt-sede.es", "sede-trafico.24.com", "agenciatributaria-devolucion.es", "reembolso.renta2026.org",
                "tarjeta-sanitaria.io", "reclama-luz.com", "chat-nuevo.me", "bit.ly", "cuenta-netflix.online",
                "correos-es.shop", "poste-pacco.it", "bbva-seguridad.app", "multa-dgt.vip", "paquete-retenido.icu", "inps-rimborso.eu", "caixa-aviso.live",
                "seur-entrega.cc", "santander.co", "envio.store", "tasas-aduana.cfd", "correos.sbs", "tu-paquete.buzz", "sede-dgt.cloud", "salut-cita.cat", "agencia.website"};
        yes("every message has its address", hosts.length >= scams.length);
        for (String said : new String[]{"goo.gl/a1", "is.gd/a1", "GOO.GL/A1", "agence-colis.fr/a1", "correio.pt/a1"}) {
            for (boolean known : new boolean[]{false, true}) eq("a short link: " + said, withoutLinks("Pague en " + said + " hoy", known), "Pague en hoy");
        }
        for (String host : new String[]{"goo.gl", "is.gd", "colis.fr", "correio.pt", "parcel.uk", "correos.page"}) {
            for (String rest : new String[]{"/a1", "//a1", ":443/a1", ":8080", "?id=7", "/?id=7", "#a", ":443?id=7", "/a1?u=b/c"}) {
                yes("a stranger's address gets through: " + host + rest, hasLink("Su paquete: " + host + rest, false) && withoutLinks("Su paquete: " + host + rest, false).equals("Su paquete:"));
            }
            for (String bare : new String[]{"correos-es." + host.substring(host.indexOf('.') + 1), "multa24." + host.substring(host.indexOf('.') + 1)}) {
                yes("a stranger's bare address gets through: " + bare, hasLink("Pague en " + bare + " hoy", false) && hasLink("Pague en " + bare + ".", false));
            }
        }
        for (String said : new String[]{"Sala 12.Fr Juan le espera", "A las 17:30.Page llama", "Vino en el tren.Fr: luego llama", "Coche.Uk (no)", "Pediatra.Pt."}) {
            for (boolean known : new boolean[]{false, true}) yes("no address in: " + said, !hasLink(said, known));
        }
        for (String said : new String[]{"Cita con Dr.Perez/Consulta 3.", "Fact.luz/agua disponible.", "Ctra.Madrid/Toledo cortada.", "Traiga DNI y/o tarjeta.", "Descargue la app.Gracias.",
                "Venga el lunes.Consulta 3", "Recoja en Av.Mayor/Sol", "Vino en el tren.Fr llama luego", "Hable con el Sr.Gil/Sra.Paz"}) {
            for (boolean known : new boolean[]{false, true}) yes("no address in: " + said, !hasLink(said, known));
        }
        for (int i = 0; i < hosts.length; i++) {
            String capitals = hosts[i].toUpperCase(java.util.Locale.ROOT);
            String title = capitals.charAt(0) + hosts[i].substring(1);
            int dot = hosts[i].lastIndexOf('.') + 1;
            String sentence = hosts[i].substring(0, dot) + capitals.charAt(dot) + hosts[i].substring(dot + 1);
            String[] ways = {hosts[i], capitals, title, hosts[i] + "/a1?id=7", capitals + "/A1", "https://" + title, "www." + hosts[i], hosts[i] + "?id=7",
                    sentence, sentence + " hoy mismo", hosts[i] + " hoy mismo", sentence + "?id=7", sentence + ":8080/x", sentence + "/a1"};
            for (String way : ways) {
                String body = String.format(scams[i % scams.length], way);
                yes("a scam gets through: " + body, hasLink(body, false));
                yes("its address stays: " + body, !withoutLinks(body, false).toLowerCase(java.util.Locale.ROOT).contains(hosts[i]));
                // From a contact it is only not to read an address to her: «chat-nuevo.me» may stay, with no http, www nor path.
                boolean goes = !hosts[i].matches(".*\\.(me|io|info)") || way.contains("/") || way.startsWith("www.");
                eq("from a contact: " + body, hasLink(body, true), goes);
                if (goes) yes("its address stays, from a contact: " + body, !withoutLinks(body, true).toLowerCase(java.util.Locale.ROOT).contains(hosts[i]));
            }
        }
    }

    /** The address of a scam written as the end of a sentence and the beginning of another, with a word behind. */
    private static void smishingLikeASentence() {
        for (String name : new String[]{"Santanderclientes", "Correosentrega", "Dgtsancion", "Bancoseguro", "Renta", "Seur", "Santander", "Caixabank",
                "Mercadona", "BBVA", "T", "t", "w", "112", "365", "Álava", "Telefónicaclientes"}) {
            for (String ending : new String[]{".Es", ".Me", ".Info", ".Io", ".es", ".me", ".ES"}) {
                String body = "Banco: su cuenta sera bloqueada hoy. Entre en " + name + ending + " para evitarlo";
                eq("a scam like a sentence: " + body, noticeText(body, false, "-"), "");
            }
        }
    }

    /** Her daughter sends only a link: she is told who wrote. A stranger's link never reaches her. */
    private static void onlyALink() {
        String ours = "Te ha mandado un enlace.";
        for (String body : new String[]{"https://maps.example.net/AbC123", "Fotos:https://photos.example.com/album/abc123",
                " www.example.org \n", "http://a.example.com http://b.example.com", "correos-es.top"}) {
            eq("only a link, from her daughter: " + body, noticeText(body, true, ours), ours);
            eq("only a link, from a stranger: " + body, noticeText(body, false, ours), "");
        }
        // An emoji or a sign beside the link says nothing: without the link there is no message.
        for (String body : new String[]{"👉 https://photos.example.com/a1", "https://photos.example.com/a1 .", "https://photos.example.com/a1 👵🏻❤️ !!", "¿? www.example.org",
                "1️⃣ https://photos.example.com/a1", "ℹ️ https://photos.example.com/a1", "👨‍👩‍👧‍👦\nhttps://photos.example.com/a1 …", "- bit.ly/3xYz -"}) {
            eq("a link and signs, from her daughter: " + body, noticeText(body, true, ours), ours);
            eq("a link and signs, from a stranger: " + body, noticeText(body, false, ours), "");
        }
        eq("an emoji with no link is her message", noticeText("❤️👵🏻", true, ours), "❤️👵🏻");
        eq("signs with no link are her message", noticeText("¿?", true, ours), "¿?");
        eq("signs from a stranger", noticeText("¿?", false, ours), "¿?");
        eq("a link and a word", noticeText("Mira https://photos.example.com/1", true, ours), "Mira");
        eq("a link and a letter", noticeText("Y https://photos.example.com/1 ❤️", true, ours), "Y ❤️");
        eq("a link and an accent", noticeText("È https://photos.example.com/1", true, ours), "È");
        eq("a link and a figure", noticeText("2 https://photos.example.com/1", true, ours), "2");
        eq("a stranger's link with words", noticeText("Pague en correos-es.top hoy", false, ours), "");
        eq("a stranger with no link", noticeText("Su cita es el lunes.Es importante", false, ours), "Su cita es el lunes.Es importante");
        eq("her daughter with no link", noticeText("Llego a las 17:30.Me esperas", true, ours), "Llego a las 17:30.Me esperas");
    }

    // Every text of these tests is asked both ways: hasLink() and withoutLinks() never disagree about the same sender.

    private static boolean hasLink(String body, boolean known) {
        boolean link = SmsRules.hasLink(body, known);
        boolean untouched = SmsRules.withoutLinks(body, known).equals(body.replaceAll("\\s{2,}", " ").trim());
        if (link == untouched) {
            fail((known ? "a contact" : "a stranger") + ": hasLink says " + link + " and withoutLinks "
                    + (untouched ? "keeps all of «" : "takes something out of «") + body + "»");
        }
        return link;
    }

    private static String withoutLinks(String body, boolean known) {
        hasLink(body, known);
        return SmsRules.withoutLinks(body, known);
    }

    private static String noticeText(String body, boolean known, String onlyLink) {
        hasLink(body, known);
        return SmsRules.noticeText(body, known, onlyLink);
    }

    /** Texts nobody thought of: the two never disagree about a sender, and a contact never loses more than a stranger. */
    private static void randomTexts() {
        String[] bits = {"casa", "Casa", "a", "w", "www", "12", "204", "17:30", "24h", "11:00h", "correos-es", "salón", ".", ".", ".", ".", "Me", "me", "Es", "es", "io",
                "info", "Info", "com", "top", " ", " ", " ", "\n", "/", "-", "_", ":", "?", "(", ")", ",", "👉", "é", "\u00a0", "http://", "llamas"};
        Random random = new Random(3440);
        for (int n = 0; n < 60_000; n++) {
            StringBuilder b = new StringBuilder();
            for (int i = 1 + random.nextInt(12); i > 0; i--) b.append(bits[random.nextInt(bits.length)]);
            String body = b.toString();
            if (hasLink(body, true) && !hasLink(body, false)) fail("a link from a contact and not from a stranger: «" + body + "»");
            if (hasLink(body, false) != noticeText(body, false, "-").isEmpty() && !body.trim().isEmpty()) fail("a stranger's notice: «" + body + "»");
        }
    }

    /** A plain JVM needs a few milliseconds; a rule that starts again at every letter, over a minute. */
    private static final long SOON_MS = 2_000L;

    private static void soon(String what, String body, String want) {
        soon(what, body, want, want);
    }

    private static void soon(String what, String body, String fromStranger, String fromContact) {
        soon(what + ", from a stranger", body, false, fromStranger);
        soon(what + ", from a contact", body, true, fromContact);
    }

    private static void soon(String what, String body, boolean known, String want) {
        String[] got = new String[1];
        Thread reading = new Thread(() -> {
            got[0] = withoutLinks(body, known);
            SmsRules.noticeText(body, known, "-");
        });
        reading.setDaemon(true);
        reading.start();
        try {
            reading.join(SOON_MS);
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
        if (reading.isAlive()) fail(what + ": still reading after " + SOON_MS + " ms");
        else eq(what, got[0], want);
    }

    // ---------------------------------------------------------------------------------------------

    private static void range(String what, int v, int min, int max) {
        if (v < min || v > max) fail(what + ": " + v + ", not in " + min + ".." + max);
    }

    private static void yes(String what, boolean ok) {
        if (!ok) fail(what);
    }

    private static void eq(String what, Object got, Object want) {
        if (!got.equals(want)) fail(what + ": got " + got + ", expected " + want);
    }

    private static void fail(String what) {
        failures++;
        if (failures <= 40) System.out.println("FAIL: " + what);
    }
}
