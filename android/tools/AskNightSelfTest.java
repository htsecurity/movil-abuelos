package org.abueloos.os;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * PREGUNTAR and the medicines of the night on the same phone (tools/night_doses): what it says of a dose is
 * what the reminder screen would ask, and neither takes the other's place. Part of NightDosesSelfTest.
 */
final class AskNightSelfTest {
    private static final long SEC = NightDosesSelfTest.SEC;
    private static final long MIN = NightDosesSelfTest.MIN;
    private static final String EVENING = NightDosesSelfTest.EVENING;
    private static final String MORNING = NightDosesSelfTest.MORNING;
    private static final String CALL_112 = "ask_call_112";
    private static final String TAKEN = "ya me dijiste que te la tomaste";
    private static final String NOT_TAKEN = "no me consta que te la hayas tomado";
    private static final String NOT_YET = "todavía no te toca";
    /** The scheduler looks every 5 s whether what it waited for is over. */
    private static final long SOON = 7 * SEC;
    /** How long a medicine lets her reach for 112. */
    private static final long HELP_WAIT = 2 * MIN;

    private AskNightSelfTest() {}

    static void cases() {
        NightDosesSelfTest.run("asked by voice whether she took it", AskNightSelfTest::told);
        NightDosesSelfTest.run("PREGUNTAR is open when it rings", AskNightSelfTest::ringsOverAsk);
        NightDosesSelfTest.run("the keys of help are on the screen when it rings", AskNightSelfTest::ringsOverHelp);
        NightDosesSelfTest.run("a call from PREGUNTAR when it rings", AskNightSelfTest::ringsInACount);
    }

    // ---- what it says of each dose ----

    private static String says(NightPhone p, String question) {
        return AskBrain.answer(p, List.of(question), null).text;
    }

    /** «A las once y media, Gotas: …», in the words of its state. */
    private static void says(NightPhone p, String title, String state, String what) {
        for (String question : List.of("¿me he tomado la pastilla?", "¿qué pastilla me toca?")) {
            String said = says(p, question);
            NightDosesSelfTest.check(said.contains(", " + title + ": " + state),
                    what + ", at " + NightPhone.time(TestClock.now) + " to «" + question + "» it says: " + said);
        }
    }

    private static void told() {
        for (boolean cloud : new boolean[]{true, false}) {
            NightPhone p = new NightPhone(EVENING + " 22:00", cloud, "09:00 Jarabe", "23:30 Gotas");
            says(p, "Gotas", NOT_YET, "before its hour");
            p.until(EVENING + " 23:49");
            says(p, "Gotas", NOT_TAKEN, "after its hour");
            p.until(EVENING + " 23:51");
            p.askLater();
            p.until(MORNING + " 00:05");
            says(p, "Gotas", NOT_TAKEN, "put off until 00:06");
            says(p, "Jarabe", NOT_YET, "the morning's");
            NightDosesSelfTest.check(says(p, "¿me he tomado la pastilla?").contains("Si tienes dudas, no tomes otra"), "last night's not taken: no word of care");
            String said = says(p, "¿me he tomado la pastilla?");
            NightDosesSelfTest.check(said.indexOf("Gotas") < said.indexOf("Jarabe"), "last night's goes before the morning's: " + said);
            p.until(MORNING + " 00:07");
            p.yes();
            p.until(MORNING + " 00:10");
            says(p, "Gotas", TAKEN, "taken at 00:07");
            says(p, "Jarabe", NOT_YET, "the morning's, after last night's yes");
            NightDosesSelfTest.check(!says(p, "¿me he tomado la pastilla?").contains("Si tienes dudas"), "all taken, and it speaks of doubts");
            p.until(MORNING + " 04:30");
            says(p, "Gotas", TAKEN, "taken last night");
            // In the morning it is another day: yesterday's yes is never said of today's.
            for (String at : List.of("05:31", "08:00", "08:45", "20:59", "23:29")) {
                p.until(MORNING + " " + at);
                says(p, "Gotas", NOT_YET, "tonight's");
                if (at.compareTo("09:00") < 0) says(p, "Jarabe", NOT_YET, "this morning's, taken yesterday or not");
            }
            NightDosesSelfTest.noFaults(p, "asked by voice");
        }
        // Yesterday's yes of a morning dose, asked at night and before its hour.
        NightPhone p = new NightPhone(EVENING + " 08:00", true, "09:00 Jarabe");
        p.habit = NightDosesSelfTest.yesAfter(10 * SEC);
        p.until(EVENING + " 23:59");
        says(p, "Jarabe", TAKEN, "the same day");
        for (String at : List.of("00:00", "00:10", "08:29", "08:59")) {
            p.until(MORNING + " " + at);
            says(p, "Jarabe", NOT_YET, "taken the day before");
        }
        // Yesterday's, still being put off when the morning's is near: the screen asks for yesterday's.
        p = new NightPhone(EVENING + " 08:00", false, "09:00 Jarabe");
        p.habit = q -> q.in(20 * SEC, q::askLater);
        p.until(MORNING + " 08:20");
        says(p, "Jarabe", NOT_TAKEN, "yesterday's put off until the morning");
        // One just after midnight belongs to the new day, and at 23:55 to the day that ends.
        p = new NightPhone(EVENING + " 00:00", true, "00:10 Gotas");
        p.habit = NightDosesSelfTest.yesAfter(10 * SEC);
        p.until(EVENING + " 23:55");
        says(p, "Gotas", TAKEN, "of 00:10, asked at 23:55");
        p.until(MORNING + " 00:05");
        says(p, "Gotas", NOT_YET, "of 00:10, asked at 00:05");
        p.until(MORNING + " 00:12");
        says(p, "Gotas", NOT_TAKEN, "of 00:10, asked at 00:12");
        p.until(MORNING + " 00:40");
        says(p, "Gotas", TAKEN, "of 00:10, asked at 00:40");
        // In Italian, the same day.
        Language.select("it");
        try {
            p = new NightPhone(EVENING + " 22:00", true, "23:30 Gocce");
            p.until(MORNING + " 00:10");
            String said = says(p, "ho preso la pastiglia?");
            NightDosesSelfTest.check(said.contains("Gocce, non ho ricevuto la conferma"), "in Italian, not taken: " + said);
            p.yes();
            said = says(p, "ho preso la pastiglia?");
            NightDosesSelfTest.check(said.contains("Gocce, hai già confermato"), "in Italian, taken: " + said);
        } finally {
            Language.select("es");
        }
    }

    /** Whenever she leaves the reminder to ask, or has just said yes, both speak of the same dose; also when the hour changes. */
    static void toldAllNight() {
        for (String night : List.of(EVENING, "2027-03-27", "2027-10-30")) {
            LocalDate day = LocalDate.parse(night);
            for (String hm : NightDosesSelfTest.hours("20:00", 16, 15)) {
                for (int m = 20; m <= 300; m += 23) {
                    NightPhone p = new NightPhone(night + " 19:00", m % 2 == 0, hm + " Gotas");
                    p.until(NightPhone.at(day.atTime(LocalTime.parse(hm))) + m * MIN + 30 * SEC);
                    String what = night + " " + hm;
                    p.askLater();
                    says(p, "Gotas", NOT_TAKEN, what + ", put off");
                    p.until(TestClock.now + 16 * MIN);
                    p.yes();
                    if (NightPhone.local(TestClock.now).toLocalDate().equals(day) || hm.compareTo("21:00") >= 0
                            && NightPhone.local(TestClock.now).toLocalTime().isBefore(LocalTime.of(5, 31))) {
                        says(p, "Gotas", TAKEN, what + ", taken");
                    }
                    NightDosesSelfTest.noFaults(p, what);
                }
            }
        }
    }

    // ---- it rings while she is in PREGUNTAR ----

    private static NightPhone inAsk(String hm, String... names) {
        NightPhone p = new NightPhone(EVENING + " 20:00", false, hm + " Gotas");
        List<AbueloStore.ContactItem> family = new ArrayList<>();
        for (String n : names) family.add(new AbueloStore.ContactItem(p, n, n, "", "60000000" + family.size(), "", 0, false, false));
        AbueloStore.saveContacts(p, family);
        return p;
    }

    private static void ringsOverAsk() {
        // She is speaking: the phone stops listening, and afterwards the card does not say that it listens.
        NightPhone p = inAsk("23:45");
        p.until(MORNING + " 00:04");
        p.opensAsk();
        p.ask.onTalkPressed();
        p.ask.screen.showMessage("«me he tomado…»");
        p.until(MORNING + " 00:05");
        NightDosesSelfTest.check(p.screen != null && !p.ask.listener.isListening(), "it rings while PREGUNTAR listens: one of the two is missing");
        p.until(MORNING + " 00:06");
        p.yes();
        NightDosesSelfTest.same(EVENING, p.row("m1").confirmedDate, "her yes over PREGUNTAR");
        NightDosesSelfTest.check(p.ask.visible && !p.ask.screen.listening, "after the medicine PREGUNTAR is back, and does not listen");
        NightDosesSelfTest.same("ask_greeting_no_name", p.ask.screen.card, "after the medicine, the card of a question that was cut");
        NightDosesSelfTest.noFaults(p, "it rings while PREGUNTAR listens");

        // The answer comes with the medicine already on the screen: it waits, and is said once she is back.
        for (Consumer<NightPhone> leaves : Arrays.<Consumer<NightPhone>>asList(NightPhone::yes, NightPhone::askLater)) {
            p = inAsk("23:45");
            p.thinksMs = 20 * SEC;
            p.until(MORNING + " 00:04");
            p.opensAsk();
            p.until(NightPhone.at(MORNING + " 00:05") - 5 * SEC);
            p.ask.ask(List.of("qué hora es"));
            p.until(MORNING + " 00:06");
            NightDosesSelfTest.same(List.of(), p.said, "said with the medicine on the screen");
            leaves.accept(p);
            NightDosesSelfTest.same(List.of("Son las doce y cinco de la noche."), p.said, "said once she is back");
            NightDosesSelfTest.noFaults(p, "an answer that comes late");
        }

        // She asked whether she had taken it, it rang, and she said yes: the card does not go on saying no.
        for (long thinks : new long[]{0L, 20 * SEC}) {
            p = inAsk("23:45");
            p.thinksMs = thinks;
            p.until(MORNING + " 00:04");
            p.opensAsk();
            p.until(NightPhone.at(MORNING + " 00:05") - 5 * SEC);
            p.ask.ask(List.of("¿me he tomado la pastilla?"));
            p.until(MORNING + " 00:06");
            if (thinks == 0L) NightDosesSelfTest.check(p.ask.screen.card.contains(NOT_TAKEN), "asked at 00:04: " + p.ask.screen.card);
            p.yes();
            NightDosesSelfTest.check(p.ask.screen.card.contains(TAKEN), "her yes, and PREGUNTAR's card: " + p.ask.screen.card);
            NightDosesSelfTest.check(p.said.size() == (thinks == 0L ? 2 : 1) && p.said.get(p.said.size() - 1).contains(TAKEN), "her yes, and PREGUNTAR says: " + p.said);
            NightDosesSelfTest.noFaults(p, "asked about it when it rang");
        }
        // An answer that is still true is not said again.
        p = inAsk("23:45");
        p.until(MORNING + " 00:04");
        p.opensAsk();
        p.ask.ask(List.of("¿me he tomado la pastilla?"));
        p.until(MORNING + " 00:06");
        p.askLater();
        NightDosesSelfTest.same(1, p.said.size(), "times it says what has not changed");

        // The call she asked for is not placed behind the medicine: its key is there when she is back.
        p = inAsk("23:45", "Paco");
        p.thinksMs = 20 * SEC;
        p.until(MORNING + " 00:04");
        p.opensAsk();
        p.until(NightPhone.at(MORNING + " 00:05") - 5 * SEC);
        p.ask.ask(List.of("llama a Paco"));
        p.until(MORNING + " 00:06");
        NightDosesSelfTest.check(!StatusCenter.counting && p.said.isEmpty(), "a count or a voice under the medicine: " + p.said);
        p.yes();
        NightDosesSelfTest.check(!StatusCenter.counting && p.ask.keys().contains("Paco"), "after the medicine, no key for the call she asked for: " + p.ask.keys());
        NightDosesSelfTest.same(List.of("ask_call_tap"), p.said, "said of the call she asked for");
        NightDosesSelfTest.noFaults(p, "a call asked for when it rang");
    }

    /** What she did to have the key of 112 in front of her. */
    private static Map<String, Consumer<NightPhone>> waysToHelp() {
        Map<String, Consumer<NightPhone>> out = new LinkedHashMap<>();
        out.put("she asked for help", p -> p.ask.ask(List.of("socorro, me he caído")));
        out.put("not understood twice", p -> {
            p.ask.ask(List.of("brumba"));
            p.ask.ask(List.of("brumba"));
        });
        out.put("the count of 112 was cut", p -> p.ask.tell112NotCalled());
        return out;
    }

    private static void ringsOverHelp() {
        for (Map.Entry<String, Consumer<NightPhone>> way : waysToHelp().entrySet()) {
            for (String hm : List.of("23:30", "23:45")) {
                long ring = NightPhone.at(LocalDate.parse(EVENING).atTime(LocalTime.parse(hm)).plusMinutes(20));
                String what = hm + ", " + way.getKey();
                // She calls: it rings when the call is over, and only then.
                NightPhone p = askedForHelp(hm, ring - 30 * SEC, way.getValue());
                p.until(ring + MIN);
                NightDosesSelfTest.check(p.screen == null && p.ask.visible && p.ask.keys().contains(CALL_112), what + ": the medicine takes 112 away");
                p.ask.touch("Paco");
                p.until(ring + 11 * MIN);
                NightDosesSelfTest.same(0, p.asks.size(), what + ": times asked during the call");
                p.callEnds();
                NightDosesSelfTest.check(p.ask.keys().contains(CALL_112), what + ": 112 is not there after the call");
                p.until(ring + 11 * MIN + HELP_WAIT + SOON);
                asksForLastNights(p, what + ", after her call");

                // She leaves: it rings then.
                p = askedForHelp(hm, ring - 30 * SEC, way.getValue());
                p.until(ring + 20 * SEC);
                p.leavesAsk();
                p.until(ring + 20 * SEC + SOON);
                asksForLastNights(p, what + ", once she leaves");

                // Another question takes the keys away, and the wait with them.
                p = askedForHelp(hm, ring - 30 * SEC, way.getValue());
                p.until(ring + 20 * SEC);
                p.ask.ask(List.of("qué hora es"));
                p.until(ring + 20 * SEC + SOON);
                asksForLastNights(p, what + ", after another question");

                // She does nothing: two minutes, no more, and the keys are still there when she has answered.
                p = askedForHelp(hm, ring - 30 * SEC, way.getValue());
                p.until(ring - 30 * SEC + HELP_WAIT - SEC);
                NightDosesSelfTest.same(0, p.asks.size(), what + ": times asked before the two minutes");
                p.until(ring - 30 * SEC + HELP_WAIT + SOON);
                asksForLastNights(p, what + ", after two minutes");
                NightDosesSelfTest.check(p.ask.visible && p.ask.keys().contains(CALL_112), what + ": 112 is not there after the medicine");

                // The keys have been there for a while: it rings at its hour.
                p = askedForHelp(hm, ring - 10 * MIN, way.getValue());
                p.until(ring);
                asksForLastNights(p, what + ", ten minutes later");
            }
        }
        // With the light on, after the medicine there are still the keys of help, not the questions.
        NightPhone p = askedForHelp("23:45", NightPhone.at(EVENING + " 23:55"), q -> {
            AskPanelParts.AskDevice.torch = true;
            q.ask.ask(List.of("socorro, me he caído"));
        });
        p.until(MORNING + " 00:06");
        p.yes();
        NightDosesSelfTest.check(p.ask.keys().contains(CALL_112), "the light was on, and the medicine left her without 112: " + p.ask.keys());
        NightDosesSelfTest.check(!AskPanelParts.AskDevice.torch, "the light stays on under the medicine");
    }

    private static NightPhone askedForHelp(String hm, long at, Consumer<NightPhone> way) {
        NightPhone p = inAsk(hm, "Paco");
        p.until(at);
        p.opensAsk();
        way.accept(p);
        NightDosesSelfTest.check(p.ask.keys().contains(CALL_112), "no key of 112: " + p.ask.keys());
        return p;
    }

    /** The reminder is on the screen, and her yes is noted for the evening. */
    private static void asksForLastNights(NightPhone p, String what) {
        NightDosesSelfTest.check(p.screen != null && p.asked("m1 " + EVENING) == 1, what + ": not asked once: " + p.asks);
        p.yes();
        NightDosesSelfTest.same(EVENING, p.row("m1").confirmedDate, what);
        int before = p.asks.size();
        p.until(MORNING + " 12:00");
        NightDosesSelfTest.same(before, p.asks.size(), what + ": times asked after her yes");
        NightDosesSelfTest.noFaults(p, what);
    }

    /** Its first ring, a repeat or what she put off, at each second of the 3, 2, 1, and then a call or NO LLAMAR. */
    private static void ringsInACount() {
        for (String hm : List.of("23:15", "23:30", "23:45")) {
            long ring = NightPhone.at(LocalDate.parse(EVENING).atTime(LocalTime.parse(hm)).plusMinutes(20));
            for (String kind : List.of("its ring", "a repeat", "what she put off")) {
                for (int before = 0; before <= 8; before++) {
                    for (int ends = 0; ends < 3; ends++) {
                        NightPhone p = inAsk(hm, "Paco");
                        long due = ring;
                        if (!kind.equals("its ring")) p.until(ring + 20 * SEC);
                        if (kind.equals("a repeat")) {
                            p.closeScreen(); // closed with nothing said: 15 minutes more
                        } else if (kind.equals("what she put off")) {
                            p.askLater();
                        }
                        if (!kind.equals("its ring")) due = AbueloStore.snoozedUntil(p, "m1");
                        String what = hm + ", " + kind + ", PREGUNTAR counts " + before + " s before" + List.of(", she calls", ", NO LLAMAR", ", 112 and NO LLAMAR").get(ends);
                        int asked = p.asks.size();
                        p.until(due - before * SEC - 500L);
                        p.opensAsk();
                        if (ends == 2) p.ask.countDownTo112();
                        else p.ask.ask(List.of("llama a Paco"));
                        NightDosesSelfTest.check(StatusCenter.counting, what + ": it does not count");
                        if (ends == 0) {
                            p.until(TestClock.now + 5 * MIN);
                            NightDosesSelfTest.check(StatusCenter.call, what + ": the call was not made");
                            NightDosesSelfTest.same(asked, p.asks.size(), what + ": times asked during the call");
                            p.callEnds();
                        } else {
                            p.until(TestClock.now + 6 * SEC);
                            NightDosesSelfTest.same(asked, p.asks.size(), what + ": times asked during the count");
                            p.ask.no.run();
                            NightDosesSelfTest.check(!StatusCenter.call && !StatusCenter.counting, what + ": it goes on");
                        }
                        p.until(Math.max(TestClock.now, due) + SOON);
                        NightDosesSelfTest.check(p.screen != null && p.asks.size() == asked + 1, what + ": not asked again: " + p.asks);
                        p.yes();
                        NightDosesSelfTest.same(EVENING, p.row("m1").confirmedDate, what);
                        NightDosesSelfTest.noFaults(p, what);
                    }
                }
            }
        }
    }
}
