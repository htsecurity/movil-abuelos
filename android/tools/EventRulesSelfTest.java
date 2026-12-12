package org.abueloos.os;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * JVM self-test of her agenda (EventText, EventSigning, EventRules, EventSayings, EventRefusals, EventHold):
 * signatures against the vectors of docs/AGENDA.md, the text rule against the samples shared with
 * elder_events_check.sql, the notice times, the night rule, the words, the parts of a day and what
 * her phone tells the family about refused events. Exit 0 = all passed.
 */
public final class EventRulesSelfTest {
    private static final ZoneId MADRID = ZoneId.of("Europe/Madrid");
    private static final ZoneId CANARY = ZoneId.of("Atlantic/Canary");
    private static final String CODE = "ABCD-EFGH-JKLM-NPQR";
    private static final String SIG = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=";
    private static int checks;
    private static int failures;

    public static void main(String[] args) {
        section("signing", EventRulesSelfTest::signing);
        section("checkRows", EventRulesSelfTest::checkRows);
        section("textSamples", EventRulesSelfTest::textSamples);
        section("timed", EventRulesSelfTest::timed);
        section("dst", EventRulesSelfTest::dst);
        section("repeats", EventRulesSelfTest::repeats);
        section("night", EventRulesSelfTest::night);
        section("catchUp", EventRulesSelfTest::catchUp);
        section("voice", EventRulesSelfTest::voice);
        section("zone", EventRulesSelfTest::zone);
        section("many", EventRulesSelfTest::many);
        section("twins", EventRulesSelfTest::twins);
        section("sayings", EventRulesSelfTest::sayings);
        section("uploads", EventRulesSelfTest::uploads);
        section("reviewFixes", EventRulesSelfTest::reviewFixes);
        section("rescheduledAcks", EventRulesSelfTest::rescheduledAcks);
        section("eveningAfterChange", EventRulesSelfTest::eveningAfterChange);
        section("ackRows", EventRulesSelfTest::ackRows);
        section("useWindow", EventRulesSelfTest::useWindow);
        section("partOfDay", EventRulesSelfTest::partOfDay);
        section("refusalNotes", EventRulesSelfTest::refusalNotes);
        section("hold", EventRulesSelfTest::hold);
        System.out.println(checks + " checks, " + failures + " failed");
        if (failures > 0) System.exit(1);
    }

    /** Asked at midday: no small hours of today count for «esta noche». */
    private static final LocalTime NOON = LocalTime.of(12, 0);

    /** One group of checks; a crash inside it (a list shorter than expected) is one failure, not the end. */
    private static void section(String name, Runnable body) {
        try {
            body.run();
        } catch (RuntimeException e) {
            checks++;
            failures++;
            System.out.println("FAIL " + name + " stopped: " + e);
        }
    }

    private static EventRules.Event ev(String id, String title, String place, String date, String time,
                                       EventRules.Repeat r, boolean before, boolean same, int lead) {
        return new EventRules.Event(id, title, place, LocalDate.parse(date),
                time == null ? null : LocalTime.parse(time), r, before, same, lead, "v1", SIG, 1L);
    }

    private static ZonedDateTime at(String local, ZoneId z) {
        return ZonedDateTime.of(LocalDateTime.parse(local), z);
    }

    private static long ms(String local) {
        return at(local, MADRID).toInstant().toEpochMilli();
    }

    // ---- signatures (docs/AGENDA.md §3, scripts/remote_order.py EVENT_VECTORS) ----

    /** elder, id, title, place, date, time, repeat, day before, same day, lead, signed_at, signature. */
    static final Object[][] VECTORS = {
            {"demo", "6f1d2c3b-4a5e-4f60-8a7b-9c0d1e2f3a4b", "Médico de cabecera", "Centro de salud", "2026-12-17",
                    "10:00", "none", true, true, 60, 1765900000000L, "fiyaEPctYPNNdludFdz5J6Yc18FSaqSYo08e2JqA6CA="},
            {"demo", "0b9e8d7c-6a5f-4e3d-9c2b-1a0f9e8d7c6b", "Cumpleaños de Pilar 🎂", "", "1948-02-29",
                    "", "yearly", true, false, 60, 1765900000000L, "6EO47rpVOwxAbaWEmguOlmcaVj4xmBnfw+zBNY3Vp4k="},
            {"demo", "a1b2c3d4-e5f6-4a7b-8c9d-0e1f2a3b4c5d", "Peluquería", "Calle Mayor 12, 2.º", "2026-12-15",
                    "07:30", "weekly", false, true, 180, 1765912345678L, "XmI8PQnw+ScSfMs4Gj43k5y57qNOW1D/fEGAx1s30Ds="},
    };

    private static String canon(Object[] v) {
        String t = (String) v[5];
        return EventSigning.canonical((String) v[0], (String) v[1], (String) v[2], (String) v[3],
                LocalDate.parse((String) v[4]), t.isEmpty() ? null : LocalTime.parse(t), (String) v[6],
                (Boolean) v[7], (Boolean) v[8], (Integer) v[9], (Long) v[10]);
    }

    private static void signing() {
        for (Object[] v : VECTORS) {
            eq("vector " + v[2], v[11], EventSigning.sign(CODE, canon(v)));
            eq("code typed without dashes", v[11], EventSigning.sign("abcdefghjklmnpqr", canon(v)));
            eq("verifies", true, EventSigning.verifies(CODE, canon(v), (String) v[11]));
        }
        eq("canonical text", "agenda-v1\ndemo\n6f1d2c3b-4a5e-4f60-8a7b-9c0d1e2f3a4b\nMédico de cabecera\nCentro de salud\n"
                + "2026-12-17\n10:00\nnone\ntrue\ntrue\n60\n1765900000000", canon(VECTORS[0]));
        eq("all day: empty time line", true, canon(VECTORS[1]).contains("\n1948-02-29\n\nyearly\n"));
        eq("another code fails", false, EventSigning.verifies("ABCD-EFGH-JKLM-NPQS", canon(VECTORS[0]), (String) VECTORS[0][11]));
        eq("bad code signs nothing", null, EventSigning.sign("short", canon(VECTORS[0])));
        eq("no sig fails", false, EventSigning.verifies(CODE, canon(VECTORS[0]), null));
        // A deletion (docs/AGENDA.md §3, «Firma de un borrado»; scripts/remote_order.py EVENT_DELETE_VECTORS).
        eq("deletion text", "agenda-delete-v1\ndemo\n6f1d2c3b-4a5e-4f60-8a7b-9c0d1e2f3a4b\n1765986400000",
                EventSigning.deletionCanonical("demo", "6f1d2c3b-4a5e-4f60-8a7b-9c0d1e2f3a4b", 1765986400000L));
        eq("D-1", "oi9jftDnaqK2sbSbdrjg9giQ6qaaqUQry3sQ1Hi8IO4=",
                EventSigning.signDeletion(CODE, "demo", "6f1d2c3b-4a5e-4f60-8a7b-9c0d1e2f3a4b", 1765986400000L));
        eq("D-2", "Cy3Q2W8svJylKwPGS7TKGMt16RUYKN6OK4GGwAVzY8M=",
                EventSigning.signDeletion(CODE, "demo", "a1b2c3d4-e5f6-4a7b-8c9d-0e1f2a3b4c5d", 1765912345679L));
        eq("D-1 verifies", true, EventSigning.verifiesDeletion(CODE, "demo", "6f1d2c3b-4a5e-4f60-8a7b-9c0d1e2f3a4b",
                1765986400000L, "oi9jftDnaqK2sbSbdrjg9giQ6qaaqUQry3sQ1Hi8IO4="));
        eq("vector 1's event sig is no deletion of its id", false, EventSigning.verifiesDeletion(CODE, "demo",
                (String) VECTORS[0][1], 1765900000000L, (String) VECTORS[0][11]));
        boolean d1AsEvent = false;
        for (Object[] v : VECTORS) d1AsEvent |= EventSigning.verifies(CODE, canon(v), "oi9jftDnaqK2sbSbdrjg9giQ6qaaqUQry3sQ1Hi8IO4=");
        eq("D-1 is no event sig", false, d1AsEvent);
        eq("D-1 under another elder fails", false, EventSigning.verifiesDeletion(CODE, "demo2",
                "6f1d2c3b-4a5e-4f60-8a7b-9c0d1e2f3a4b", 1765986400000L, "oi9jftDnaqK2sbSbdrjg9giQ6qaaqUQry3sQ1Hi8IO4="));
        eq("D-1 at another signed_at fails", false, EventSigning.verifiesDeletion(CODE, "demo",
                "6f1d2c3b-4a5e-4f60-8a7b-9c0d1e2f3a4b", 1765986400001L, "oi9jftDnaqK2sbSbdrjg9giQ6qaaqUQry3sQ1Hi8IO4="));
    }

    private static EventRules.Checked row(Object[] v, String code, long last, String title, String time, String elder) {
        EventRules.Seen mem = last > 0 ? new EventRules.Seen(last, false, "", 1L, 0L) : null;
        return EventRules.check(elder, code, mem, null, (String) v[1], title, (String) v[3], (String) v[4], time,
                (String) v[6], (Boolean) v[7], (Boolean) v[8], (Integer) v[9], "2026-12-10T10:00:00+00:00",
                (String) v[11], (Long) v[10]);
    }

    private static void checkRows() {
        Object[] v = VECTORS[0];
        EventRules.Checked ok = row(v, CODE, 0, (String) v[2], "10:00:00", "demo");
        eq("cloud row with 10:00:00 verifies", true, ok.event != null && ok.refused == null);
        eq("…its time", "10:00", ok.event == null ? null : EventSigning.timeText(ok.event.time));
        eq("title changed in the cloud", EventRules.REFUSED_SIGNATURE, row(v, CODE, 0, "Médico de urgencias", "10:00:00", "demo").refused);
        eq("time changed in the cloud", EventRules.REFUSED_SIGNATURE, row(v, CODE, 0, (String) v[2], "11:00:00", "demo").refused);
        eq("another elder's event", EventRules.REFUSED_SIGNATURE, row(v, CODE, 0, (String) v[2], "10:00:00", "otro").refused);
        eq("not paired", EventRules.REFUSED_UNPAIRED, row(v, "", 0, (String) v[2], "10:00:00", "demo").refused);
        eq("older version put back: 'older', not 'signature'", EventRules.REFUSED_OLDER, row(v, CODE, 1765900000001L, (String) v[2], "10:00:00", "demo").refused);
        eq("same version again", null, row(v, CODE, 1765900000000L, (String) v[2], "10:00:00", "demo").refused);
        eq("a link in the title", EventRules.REFUSED_INVALID, row(v, CODE, 0, "Mira www.timo.com", "10:00:00", "demo").refused);
        eq("seconds in the time", EventRules.REFUSED_INVALID, row(v, CODE, 0, (String) v[2], "10:00:30", "demo").refused);
        Object[] w = VECTORS[1];
        EventRules.Checked allDay = EventRules.check("demo", CODE, null, null, (String) w[1], (String) w[2], (String) w[3],
                (String) w[4], null, (String) w[6], (Boolean) w[7], (Boolean) w[8], (Integer) w[9], "", (String) w[11], (Long) w[10]);
        eq("all-day vector verifies (null time)", null, allDay.refused);
        eq("bad repeat", null, EventRules.parse((String) v[1], "X", "", "2026-12-17", null, "daily", true, true, 60, "", SIG, 1));
        eq("bad lead", null, EventRules.parse((String) v[1], "X", "", "2026-12-17", null, "none", true, true, 45, "", SIG, 1));
        eq("bad id", null, EventRules.parse("x", "X", "", "2026-12-17", null, "none", true, true, 60, "", SIG, 1));
        eq("bad sig", null, EventRules.parse((String) v[1], "X", "", "2026-12-17", null, "none", true, true, 60, "", "abc", 1));
        eq("bad date", null, EventRules.parse((String) v[1], "X", "", "2026-02-30", null, "none", true, true, 60, "", SIG, 1));
    }

    // ---- the text rule ----

    /** Same strings and verdicts as T21 in elder_events_check.sql. <XXXX> is the character U+XXXX. */
    static final String[][] TEXT_SAMPLES = {
            {"Médico de cabecera", "ok"}, {"Dra. Martín", "ok"}, {"Dra.Martín", "ok"}, {"Cumple 80 años", "ok"},
            {"Misa 12:00", "ok"}, {"Cita 2026-12-17", "ok"}, {"Cita 17/12", "ok"}, {"Ñandú & Cía.", "ok"},
            {"Revisión ojos (planta 2)", "ok"}, {"Cita 2026-12-17 10:00", "ok"}, {"ITV 17.12.2026 10.30", "ok"},
            {"Análisis 9.30 h, sala 612", "ok"}, {"Calle Mayor 12, 28001", "ok"}, {"Cumpleaños 🎂", "ok"},
            {"Cita en el banco con la tarjeta", "ok"}, {"Rehabilitación 9.30 10.30 12.00", "ok"},
            {"timo.com/x", "link"}, {"Mira www.timo", "link"}, {"HTTPS://x", "link"}, {"correos.es", "link"},
            {"Fiesta.Es el día", "link"}, {"Escriba a t.me/ayudabanco", "link"},
            {"Verifique en caixa-seguridad.eu", "link"}, {"is.gd/abc123", "link"}, {"caixabank. com", "link"},
            {"Banco 900 123 456", "number"}, {"Llama 612345678", "number"}, {"Llame al 612 - 345 - 678", "number"},
            {"Llame al <FF16><FF11><FF12><FF13><FF14><FF15><FF16><FF17><FF18>", "invisible"},
            {"612/345/678", "number"}, {"612.12.11.78", "number"}, {"Llame 12:30 612 34 56 78", "number"},
            {"Cita<202E>", "invisible"}, {"Tab<0009>here", "invisible"}, {"a<0085>b", "invisible"},
            {"Sala <2460>", "invisible"}, {"   ", "empty"},
            {"Médico. Es a las 10", "ok"}, {"Sr. De la Fuente", "ok"}, {"Comida. Me recoge Paco", "ok"},
            {"Revisión 12 345 678", "ok"}, {"Calle Alcalá 125, 3.º 2.ª, 28009", "ok"}, {"Tarta 🎂 de 7 velas, 17/12/2026", "ok"},
            {"612<00A0>345<00A0>678", "number"}, {"612,345,678", "number"}, {"(612) 345 678", "number"},
            {"612 <2013> 345 <2013> 678", "number"}, {"612<00B7>345<00B7>678", "number"}, {"612_345_678", "number"},
            {"Llame 612 345  10:30  678", "number"}, {"Llame 612,12.11.78", "number"}, {"7🎂<2013><FF0E>17/12/2026 88", "number"},
            {"bbva. es", "link"}, {"caixabank .es", "link"}, {"caixa-ayuda.support", "link"}, {"santander.help", "link"},
            {"bbva<3002>com", "link"}, {"bbva<FF0E>es", "link"}, {"www .bbva", "link"},
    };

    static String decode(String s) {
        StringBuilder sb = new StringBuilder();
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("<([0-9A-F]{4})>").matcher(s);
        int last = 0;
        while (m.find()) {
            sb.append(s, last, m.start()).append((char) Integer.parseInt(m.group(1), 16));
            last = m.end();
        }
        return sb.append(s.substring(last)).toString();
    }

    private static void textSamples() {
        for (String[] t : TEXT_SAMPLES) {
            String p = EventText.problem(decode(t[0]), 1, 40);
            eq("sample " + t[0], t[1], p == null ? "ok" : p);
        }
        eq("41 characters", EventText.TOO_LONG, EventText.problem("aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa", 1, 40));
        eq("40 with an emoji (code points)", null, EventText.problem("aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa🎂", 1, 40));
        eq("number cut between title and place", EventText.NUMBER, EventText.eventProblem("Llame urgente al 612 345", "678 (banco)"));
        eq("empty place is fine", null, EventText.eventProblem("Médico", ""));
        eq("blank title", EventText.EMPTY, EventText.eventProblem(" ", "Sitio"));
    }

    // ---- notice times ----

    private static void timed() {
        EventRules.Event e = ev("a", "Médico de cabecera", "Centro de salud", "2026-12-17", "10:00",
                EventRules.Repeat.NONE, true, true, 60);
        List<EventRules.Notice> ns = EventRules.notices(e, e.date, MADRID);
        eq("two notices", 2, ns.size());
        eq("evening fire", "2026-12-16T20:00", ns.get(0).fireLocal.toString());
        eq("evening card until 22:00", "2026-12-16T22:00", ns.get(0).cardUntil.toLocalDateTime().toString());
        eq("day-of fire", "2026-12-17T09:00", ns.get(1).fireLocal.toString());
        eq("day-of card until start+60", "2026-12-17T11:00", ns.get(1).cardUntil.toLocalDateTime().toString());
        eq("one card per occurrence", ns.get(0).cardId(), ns.get(1).cardId());
        eq("card id", "event:a:2026-12-17", ns.get(0).cardId());
        eq("occurrence of a card", "2026-12-17", String.valueOf(EventRules.occOfCard("event:a:2026-12-17")));
        eq("occurrence of a key", "2026-12-17", String.valueOf(EventRules.occOfKey(ns.get(1).key())));
        EventRules.Event onlyBefore = ev("b", "X", "", "2026-12-17", "10:00", EventRules.Repeat.NONE, true, false, 60);
        eq("evening only: one notice", 1, EventRules.notices(onlyBefore, onlyBefore.date, MADRID).size());
        EventRules.Event allDay = ev("c", "Cumpleaños de Pilar", "", "2026-12-19", null, EventRules.Repeat.NONE, true, true, 60);
        List<EventRules.Notice> ad = EventRules.notices(allDay, allDay.date, MADRID);
        eq("all-day evening", "2026-12-18T20:00", ad.get(0).fireLocal.toString());
        eq("all-day morning", "2026-12-19T10:00", ad.get(1).fireLocal.toString());
        eq("all-day card until 13:00", "2026-12-19T13:00", ad.get(1).cardUntil.toLocalDateTime().toString());
        eq("all-day never speaks at night", false, ad.get(1).speaksAtNight);
        eq("seen card: 30 min more", ms("2026-12-17T09:40"), EventRules.cardEndMs(ms("2026-12-17T11:00"), ms("2026-12-17T09:10")));
        eq("seen card: never longer", ms("2026-12-17T11:00"), EventRules.cardEndMs(ms("2026-12-17T11:00"), ms("2026-12-17T10:50")));
        eq("unseen card", ms("2026-12-17T11:00"), EventRules.cardEndMs(ms("2026-12-17T11:00"), 0));
    }

    private static void dst() {
        // 2027-03-28: 02:00 → 03:00 in Madrid. 2027-10-31: 03:00 → 02:00.
        EventRules.Event spring = ev("s", "Misa", "", "2027-03-28", "10:00", EventRules.Repeat.NONE, true, true, 60);
        List<EventRules.Notice> ns = EventRules.notices(spring, spring.date, MADRID);
        eq("spring evening instant (CET)", "2027-03-27T19:00:00Z", ns.get(0).fireAt.toInstant().toString());
        eq("spring day-of instant (CEST)", "2027-03-28T07:00:00Z", ns.get(1).fireAt.toInstant().toString());
        EventRules.Event gap = ev("g", "Tren", "", "2027-03-28", "02:30", EventRules.Repeat.NONE, false, true, 60);
        EventRules.Notice g = EventRules.notices(gap, gap.date, MADRID).get(0);
        eq("02:30 in the gap starts 03:30 CEST", "2027-03-28T01:30:00Z", g.startsAt.toInstant().toString());
        eq("night event keeps a 1 h lead", "2027-03-28T01:30", g.fireLocal.toString());
        eq("night event speaks at night", true, g.speaksAtNight);
        EventRules.Event fall = ev("f", "Tren", "", "2027-10-31", "02:30", EventRules.Repeat.NONE, false, true, 60);
        eq("02:30 twice: the first one", "2027-10-31T00:30:00Z",
                EventRules.notices(fall, fall.date, MADRID).get(0).startsAt.toInstant().toString());
    }

    private static void repeats() {
        EventRules.Event leap = ev("l", "Cumpleaños de Paco", "", "2024-02-29", null, EventRules.Repeat.YEARLY, true, true, 60);
        eq("29 Feb in 2027 → 28 Feb", "2027-02-28", String.valueOf(EventRules.occurrenceOnOrAfter(leap, LocalDate.parse("2027-01-01"))));
        eq("29 Feb after 28 Feb 2027 → 2028", "2028-02-29", String.valueOf(EventRules.occurrenceOnOrAfter(leap, LocalDate.parse("2027-03-01"))));
        eq("28 Feb 2027 is an occurrence", true, EventRules.isOccurrence(leap, LocalDate.parse("2027-02-28")));
        eq("28 Feb 2028 is not", false, EventRules.isOccurrence(leap, LocalDate.parse("2028-02-28")));
        EventRules.Event born = ev("y", "Cumpleaños de Lucía", "", "1950-01-01", null, EventRules.Repeat.YEARLY, true, true, 60);
        eq("year rollover occurrence", "2027-01-01", String.valueOf(EventRules.occurrenceOnOrAfter(born, LocalDate.parse("2026-12-31"))));
        EventRules.Event weekly = ev("w", "Viene la fisio", "", "2026-12-01", "11:00", EventRules.Repeat.WEEKLY, false, true, 60);
        eq("weekly next", "2026-12-15", String.valueOf(EventRules.occurrenceOnOrAfter(weekly, LocalDate.parse("2026-12-11"))));
        eq("weekly between", "[2026-12-15, 2026-12-22]", String.valueOf(EventRules.occurrencesBetween(weekly,
                LocalDate.parse("2026-12-11"), LocalDate.parse("2026-12-25"))));
        eq("weekly +1 day is not", false, EventRules.isOccurrence(weekly, LocalDate.parse("2026-12-16")));
        EventRules.Event past = ev("p", "X", "", "2026-12-01", "11:00", EventRules.Repeat.NONE, true, true, 60);
        eq("past one-off has none", null, EventRules.occurrenceOnOrAfter(past, LocalDate.parse("2026-12-11")));
        ZonedDateTime nye = at("2026-12-31T20:30", MADRID);
        EventRules.Due d = EventRules.due(Collections.singletonList(born), nye, new HashSet<>());
        eq("31 Dec evening notice due", 1, d.deliver.size());
        eq("it is the evening one", EventRules.Kind.DAY_BEFORE, d.deliver.get(0).kind);
        Set<String> done = EventRules.keys(d.deliver);
        eq("next is 1 Jan 10:00", "2027-01-01T10:00+01:00[Europe/Madrid]",
                String.valueOf(EventRules.nextFire(Collections.singletonList(born), nye, done)));
        eq("events on a day", "[Cumpleaños de Lucía]", titles(EventRules.eventsOn(Arrays.asList(born, weekly, past),
                LocalDate.parse("2027-01-01"))));
        eq("all day first", "[Cumpleaños de Lucía, Viene la fisio]", titles(EventRules.eventsOn(Arrays.asList(weekly,
                ev("y2", "Cumpleaños de Lucía", "", "1950-12-15", null, EventRules.Repeat.YEARLY, true, true, 60)),
                LocalDate.parse("2026-12-15"))));
    }

    private static String titles(List<EventRules.Event> es) {
        StringBuilder sb = new StringBuilder("[");
        for (EventRules.Event e : es) sb.append(sb.length() > 1 ? ", " : "").append(e.title);
        return sb.append(']').toString();
    }

    private static void night() {
        EventRules.Event early = ev("e", "Análisis de sangre", "", "2026-12-17", "08:00", EventRules.Repeat.NONE, false, true, 180);
        EventRules.Notice n5 = EventRules.notices(early, early.date, MADRID).get(0);
        eq("05:00 moves to 07:00", "2026-12-17T07:00", n5.fireLocal.toString());
        eq("…and is a day voice", false, n5.speaksAtNight);
        EventRules.Event seven = ev("s7", "Taxi", "", "2026-12-17", "07:03", EventRules.Repeat.NONE, false, true, 60);
        EventRules.Notice n703 = EventRules.notices(seven, seven.date, MADRID).get(0);
        eq("07:03 → 5 min before", "2026-12-17T06:58", n703.fireLocal.toString());
        eq("…and it speaks at 06:58", EventRules.Voice.SPEAK,
                EventRules.voiceNow(at("2026-12-17T06:58", MADRID), ms("2026-12-17T08:03"), n703.speaksAtNight, true, false, false));
        EventRules.Event at730 = ev("s73", "Autobús", "", "2026-12-17", "07:30", EventRules.Repeat.NONE, false, true, 60);
        eq("07:30 event: told at 07:00", "2026-12-17T07:00",
                EventRules.notices(at730, at730.date, MADRID).get(0).fireLocal.toString());
        EventRules.Event taxi = ev("tx", "Taxi al aeropuerto", "", "2026-12-17", "06:00", EventRules.Repeat.NONE, false, true, 180);
        eq("06:00 taxi with 3 h: told at 05:00, not 03:00", "2026-12-17T05:00",
                EventRules.notices(taxi, taxi.date, MADRID).get(0).fireLocal.toString());
        EventRules.Event late = ev("lt", "Misa", "", "2026-12-17", "23:30", EventRules.Repeat.NONE, false, true, 120);
        EventRules.Notice nl = EventRules.notices(late, late.date, MADRID).get(0);
        eq("23:30 event with 2 h: told at 21:30 (not in the night)", "2026-12-17T21:30", nl.fireLocal.toString());
        eq("…a day voice", false, nl.speaksAtNight);
        EventRules.Event late3 = ev("l3", "Misa", "", "2026-12-17", "23:30", EventRules.Repeat.NONE, false, true, 60);
        EventRules.Notice nl3 = EventRules.notices(late3, late3.date, MADRID).get(0);
        eq("23:30 with 1 h: 22:30, speaks", true, nl3.speaksAtNight);
        EventRules.Event mass = ev("m", "Misa del Gallo", "Parroquia", "2026-12-25", "00:00", EventRules.Repeat.NONE, true, true, 60);
        List<EventRules.Notice> ns = EventRules.notices(mass, mass.date, MADRID);
        eq("midnight mass: evening on the 24th", "2026-12-24T20:00", ns.get(0).fireLocal.toString());
        eq("midnight mass: day-of at 23:00 on the 24th", "2026-12-24T23:00", ns.get(1).fireLocal.toString());
        eq("midnight mass speaks at 23:00", EventRules.Voice.SPEAK,
                EventRules.voiceNow(at("2026-12-24T23:00", MADRID), ms("2026-12-25T01:00"), ns.get(1).speaksAtNight, true, false, false));
        eq("in the night window 22:00", true, EventRules.inNight(LocalTime.of(22, 0)));
        eq("not at 07:00", false, EventRules.inNight(LocalTime.of(7, 0)));
        eq("at 06:59", true, EventRules.inNight(LocalTime.of(6, 59)));
    }

    private static void catchUp() {
        EventRules.Event e = ev("a", "Médico de cabecera", "Centro de salud", "2026-12-17", "10:00",
                EventRules.Repeat.NONE, true, true, 60);
        List<EventRules.Event> one = Collections.singletonList(e);
        EventRules.Due d = EventRules.due(one, at("2026-12-17T09:30", MADRID), new HashSet<>());
        eq("phone off all night: the day-of notice", 1, d.deliver.size());
        eq("…is the day-of", EventRules.Kind.SAME_DAY, d.deliver.get(0).kind);
        eq("on at 08:30: nothing yet (evening card ended at 22:00)", 0,
                EventRules.due(one, at("2026-12-17T08:30", MADRID), new HashSet<>()).deliver.size());
        eq("…next 09:00", "2026-12-17T09:00+01:00[Europe/Madrid]",
                String.valueOf(EventRules.nextFire(one, at("2026-12-17T08:30", MADRID), new HashSet<>())));
        eq("too late: nothing", 0, EventRules.due(one, at("2026-12-17T11:30", MADRID), new HashSet<>()).deliver.size());
        eq("too late: no next", null, EventRules.nextFire(one, at("2026-12-17T11:30", MADRID), new HashSet<>()));
        EventRules.Due late = EventRules.due(one, at("2026-12-16T21:00", MADRID), new HashSet<>());
        eq("added at 21:00: evening notice now", EventRules.Kind.DAY_BEFORE, late.deliver.get(0).kind);
        eq("added at 22:30: no evening notice", 0, EventRules.due(one, at("2026-12-16T22:30", MADRID), new HashSet<>()).deliver.size());
        Set<String> done = EventRules.keys(late.deliver);
        eq("not twice", 0, EventRules.due(one, at("2026-12-16T21:05", MADRID), done).deliver.size());
        eq("next 09:00", "2026-12-17T09:00+01:00[Europe/Madrid]",
                String.valueOf(EventRules.nextFire(one, at("2026-12-16T21:05", MADRID), done)));
        EventRules.Event moved = ev("a", "Médico de cabecera", "Centro de salud", "2026-12-17", "12:00",
                EventRules.Repeat.NONE, true, true, 60);
        eq("moved to 12:00: next 11:00", "2026-12-17T11:00+01:00[Europe/Madrid]",
                String.valueOf(EventRules.nextFire(Collections.singletonList(moved), at("2026-12-16T21:05", MADRID), done)));
        // Evening and day-of both due at once (the evening card reaches the day-of time): only the day-of.
        EventRules.Event early = ev("x", "Taxi", "", "2026-12-17", "00:30", EventRules.Repeat.NONE, true, true, 60);
        EventRules.Due both = EventRules.due(Collections.singletonList(early), at("2026-12-16T23:40", MADRID), new HashSet<>());
        eq("evening card ended at 22:00, day-of at 23:30 delivered", 1, both.deliver.size());
        eq("…the day-of", EventRules.Kind.SAME_DAY, both.deliver.get(0).kind);
        EventRules.Event nightOwl = ev("o", "Taxi", "", "2026-12-17", "00:30", EventRules.Repeat.NONE, true, true, 180);
        List<EventRules.Notice> on = EventRules.notices(nightOwl, nightOwl.date, MADRID);
        eq("00:30 with 3 h: 21:30 is not night, no cap", "2026-12-16T21:30", on.get(1).fireLocal.toString());
        eq("…evening card ends at the day-of", "2026-12-16T21:30", on.get(0).cardUntil.toLocalDateTime().toString());
        EventRules.Event owl2 = ev("o2", "Taxi", "", "2026-12-17", "01:00", EventRules.Repeat.NONE, true, true, 120);
        eq("01:00 with 2 h: 23:00 in the night, capped to 00:00", "2026-12-17T00:00",
                EventRules.notices(owl2, owl2.date, MADRID).get(1).fireLocal.toString());
        EventRules.Event ten = ev("t", "Taxi", "", "2026-12-16", "22:30", EventRules.Repeat.NONE, false, true, 30);
        eq("22:30 event with 30 min: 22:00, speaks", true, EventRules.notices(ten, ten.date, MADRID).get(0).speaksAtNight);
        EventRules.Event nine = ev("n", "Cena", "", "2026-12-17", "21:00", EventRules.Repeat.NONE, true, true, 180);
        List<EventRules.Notice> nn = EventRules.notices(nine, nine.date, MADRID);
        eq("evening card ends before an early day-of", "2026-12-16T22:00", nn.get(0).cardUntil.toLocalDateTime().toString());
        EventRules.Event dawn = ev("d", "Tren", "", "2026-12-17", "06:30", EventRules.Repeat.NONE, true, true, 60);
        List<EventRules.Notice> dn = EventRules.notices(dawn, dawn.date, MADRID);
        eq("06:30 event: evening card until 22:00", "2026-12-16T22:00", dn.get(0).cardUntil.toLocalDateTime().toString());
        EventRules.Due skip = EventRules.due(Collections.singletonList(
                ev("k", "Tren", "", "2026-12-16", "21:00", EventRules.Repeat.NONE, true, true, 120)),
                at("2026-12-16T19:30", MADRID), new HashSet<>());
        eq("same day 19:00 and evening-before both due: day-of kept", EventRules.Kind.SAME_DAY, skip.deliver.get(0).kind);
    }

    private static void voice() {
        long until = ms("2026-12-17T11:00");
        ZonedDateTime nine = at("2026-12-17T09:00", MADRID);
        eq("in a call: wait", EventRules.Voice.WAIT_BUSY, EventRules.voiceNow(nine, until, false, true, true, false));
        eq("retry in 2 min", ms("2026-12-17T09:02"), EventRules.retryAt(EventRules.Voice.WAIT_BUSY, false, nine, until));
        eq("quiet place: vibrate", EventRules.Voice.QUIET, EventRules.voiceNow(nine, until, false, true, false, true));
        eq("…look again in 10 min", ms("2026-12-17T09:10"), EventRules.retryAt(EventRules.Voice.QUIET, false, nine, until));
        eq("seen: drop", EventRules.Voice.DROP, EventRules.voiceNow(nine, until, false, false, false, false));
        eq("after the card: drop", EventRules.Voice.DROP, EventRules.voiceNow(at("2026-12-17T11:00", MADRID), until, false, true, false, false));
        eq("retry past the card: none", 0L, EventRules.retryAt(EventRules.Voice.WAIT_BUSY, false, at("2026-12-17T10:59", MADRID), until));
        eq("speak", EventRules.Voice.SPEAK, EventRules.voiceNow(nine, until, false, true, false, false));
        eq("cut short: again in 3 min", ms("2026-12-17T09:03"), EventRules.retryAt(EventRules.Voice.SPEAK, true, nine, until));
        eq("busy beats night? no: night first", EventRules.Voice.WAIT_NIGHT,
                EventRules.voiceNow(at("2026-12-17T06:00", MADRID), until, false, true, true, false));
        eq("night: at 07:00 today", ms("2026-12-17T07:00"),
                EventRules.retryAt(EventRules.Voice.WAIT_NIGHT, false, at("2026-12-17T06:00", MADRID), until));
        eq("22:30: at 07:00 tomorrow", ms("2026-12-17T07:00"),
                EventRules.retryAt(EventRules.Voice.WAIT_NIGHT, false, at("2026-12-16T22:30", MADRID), until));
        eq("night voice: speaks", EventRules.Voice.SPEAK,
                EventRules.voiceNow(at("2026-12-17T05:00", MADRID), until, true, true, false, false));
        eq("second voice 10 min later", ms("2026-12-17T09:10"),
                EventRules.secondVoiceAt(true, ms("2026-12-17T09:00"), ms("2026-12-17T10:00"), until));
        eq("no second voice once it starts", 0L,
                EventRules.secondVoiceAt(true, ms("2026-12-17T09:55"), ms("2026-12-17T10:00"), until));
        eq("no second voice for the evening one", 0L,
                EventRules.secondVoiceAt(false, ms("2026-12-16T20:00"), ms("2026-12-17T10:00"), until));
    }

    private static void zone() {
        EventRules.Event e = ev("z", "Médico", "", "2026-12-17", "10:00", EventRules.Repeat.NONE, true, true, 60);
        Set<String> done = EventRules.keys(EventRules.due(Collections.singletonList(e), at("2026-12-16T20:00", MADRID), new HashSet<>()).deliver);
        eq("zone change: evening notice not given again", 0,
                EventRules.due(Collections.singletonList(e), at("2026-12-16T20:05", CANARY), done).deliver.size());
        eq("in Canarias the day-of follows her clock", "2026-12-17T09:00",
                EventRules.nextFire(Collections.singletonList(e), at("2026-12-16T20:05", CANARY), done).toLocalDateTime().toString());
    }

    private static void many() {
        List<EventRules.Event> eight = new java.util.ArrayList<>();
        for (int i = 0; i < 8; i++) {
            eight.add(ev("m" + i, "Cosa " + i, "", "2026-12-17", "10:00", EventRules.Repeat.NONE, true, true, 60));
        }
        EventRules.Due d = EventRules.due(eight, at("2026-12-17T09:30", MADRID), new HashSet<>());
        eq("eight due at once: eight cards", 8, d.deliver.size());
        eq("…none dropped", 0, d.skip.size());
    }

    private static void twins() {
        EventRules.Event a = ev("a", "Viene Lucía a comer", "", "2026-12-20", "14:00", EventRules.Repeat.NONE, true, true, 60);
        EventRules.Event b = ev("b", " viene lucía a comer", "", "2026-12-20", "14:00", EventRules.Repeat.NONE, true, true, 60);
        EventRules.Due d = EventRules.due(Arrays.asList(a, b), at("2026-12-20T13:10", MADRID), new HashSet<>());
        eq("twins: one card", 1, d.deliver.size());
        eq("twins: both get the ack", "[a, b]", String.valueOf(d.deliver.get(0).twins));
        Set<String> done = EventRules.keys(d.deliver);
        eq("one twin deleted: not told again", 0,
                EventRules.due(Collections.singletonList(b), at("2026-12-20T13:15", MADRID), done).deliver.size());
        EventRules.Event c = ev("c", "Viene Lucía a comer", "", "2026-12-20", "14:00", EventRules.Repeat.NONE, true, true, 30);
        eq("different lead: not twins", 2, EventRules.twinGroups(Arrays.asList(a, c)).size());
        eq("twins listed once", 1, EventRules.eventsOn(Arrays.asList(a, b), LocalDate.parse("2026-12-20")).size());
    }

    // ---- words ----

    private static void sayings() {
        EventRules.Event e = ev("a", "Médico de cabecera", "Centro de salud", "2026-12-17", "10:00",
                EventRules.Repeat.NONE, true, true, 60);
        List<EventRules.Notice> ns = EventRules.notices(e, e.date, MADRID);
        eq("evening sentence",
                "Aviso para mañana, jueves, a las diez de la mañana: Médico de cabecera. Lugar: Centro de salud.",
                EventSayings.arrival(ns.get(0), at("2026-12-16T20:00", MADRID)));
        eq("day-of sentence",
                "Aviso para hoy, a las diez de la mañana: Médico de cabecera. Lugar: Centro de salud. Falta una hora.",
                EventSayings.arrival(ns.get(1), at("2026-12-17T09:00", MADRID)));
        EventRules.Event bday = ev("c", "Cumpleaños de Pilar", "", "2026-12-19", null, EventRules.Repeat.YEARLY, true, true, 60);
        eq("all-day evening sentence", "Aviso para mañana, sábado: Cumpleaños de Pilar.",
                EventSayings.arrival(EventRules.notices(bday, bday.date, MADRID).get(0), at("2026-12-18T20:00", MADRID)));
        EventRules.Event mass = ev("m", "Misa del Gallo", "Parroquia", "2026-12-25", "00:30", EventRules.Repeat.NONE, true, true, 60);
        eq("tonight sentence",
                "Aviso para esta noche, a las doce y media de la noche: Misa del Gallo. Lugar: Parroquia. Faltan 4 horas y media.",
                EventSayings.arrival(EventRules.notices(mass, mass.date, MADRID).get(0), at("2026-12-24T20:00", MADRID)));
        eq("kicker tonight", "ESTA NOCHE 00:30", EventSayings.cardKicker(mass.date, mass.time, at("2026-12-24T20:00", MADRID)));
        eq("kicker after midnight", "HOY 00:30", EventSayings.cardKicker(mass.date, mass.time, at("2026-12-25T00:05", MADRID)));
        eq("kicker today", "HOY 10:00", EventSayings.cardKicker(e.date, e.time, at("2026-12-17T09:00", MADRID)));
        eq("kicker evening", "MAÑANA 10:00", EventSayings.cardKicker(e.date, e.time, at("2026-12-16T20:00", MADRID)));
        eq("kicker all day", "MAÑANA", EventSayings.cardKicker(bday.date, null, at("2026-12-18T20:00", MADRID)));
        eq("for when", "Para mañana", EventSayings.forWhen(e.date, e.time, at("2026-12-16T20:00", MADRID)));
        eq("far day", "el 12 de enero", EventSayings.dayWords(LocalDate.parse("2027-01-12"), LocalDate.parse("2026-12-16")));
        eq("this week", "el sábado", EventSayings.dayWords(LocalDate.parse("2026-12-19"), LocalDate.parse("2026-12-16")));
        eq("time left 100", "Faltan casi 2 horas.", EventSayings.timeLeft(100));
        eq("time left 90", "Falta hora y media.", EventSayings.timeLeft(90));
        eq("time left 38", "Faltan 40 minutos.", EventSayings.timeLeft(38));
        eq("time left 3", "Faltan 3 minutos.", EventSayings.timeLeft(3));
        eq("time left 2", "Faltan 2 minutos.", EventSayings.timeLeft(2));
        eq("time left 7", "Faltan 7 minutos.", EventSayings.timeLeft(7));
        eq("time left 12", "Faltan 10 minutos.", EventSayings.timeLeft(12));
        eq("time left 1", "Falta un minuto.", EventSayings.timeLeft(1));
        eq("time left 0", "", EventSayings.timeLeft(0));
        eq("tomorrow list", "Mañana tienes dos cosas. A las diez de la mañana, Médico de cabecera. Y Cumpleaños de Pilar.",
                EventSayings.forDay(Arrays.asList(e, bday), LocalDate.parse("2026-12-17"), LocalDate.parse("2026-12-16"), MADRID));
        eq("nothing", "Mañana no tienes nada apuntado.",
                EventSayings.forDay(Collections.<EventRules.Event>emptyList(), LocalDate.parse("2026-12-17"), LocalDate.parse("2026-12-16"), MADRID));
        Map<LocalDate, List<EventRules.Event>> week = new LinkedHashMap<>();
        week.put(LocalDate.parse("2026-12-17"), Collections.singletonList(e));
        week.put(LocalDate.parse("2026-12-19"), Collections.singletonList(bday));
        eq("week", "Esta semana tienes: mañana, a las diez de la mañana, Médico de cabecera; el sábado, Cumpleaños de Pilar.",
                EventSayings.forWeek(week, LocalDate.parse("2026-12-16"), MADRID));
        eq("clock tail", "Hoy tienes: a las diez de la mañana, Médico de cabecera. Mañana: Cumpleaños de Pilar.",
                EventSayings.clockTail(Collections.singletonList(e), Collections.singletonList(bday), LocalDate.parse("2026-12-17"), MADRID));
        eq("clock tail empty", "", EventSayings.clockTail(Collections.<EventRules.Event>emptyList(),
                Collections.<EventRules.Event>emptyList(), LocalDate.parse("2026-12-17"), MADRID));
        eq("messages tail", "En tu agenda, hoy: Cumpleaños de Pilar.",
                EventSayings.messagesTail(Collections.singletonList(bday), LocalDate.parse("2026-12-19"), MADRID));
        eq("kicker of a stored card", "MAÑANA 10:00", EventSayings.kickerOf("2026-12-17", "10:00", at("2026-12-16T20:00", MADRID)));
        eq("kicker of a bad card", "", EventSayings.kickerOf("x", "10:00", at("2026-12-16T20:00", MADRID)));
        eq("saying of a stored card",
                "Aviso para hoy, a las diez de la mañana: Médico de cabecera. Lugar: Centro de salud. Falta una hora.",
                EventSayings.sayingOf("Médico de cabecera", "Centro de salud", "2026-12-17", "10:00", at("2026-12-17T09:00", MADRID)));
        eq("saying of an all-day card", "Aviso para mañana, sábado: Cumpleaños de Pilar.",
                EventSayings.sayingOf("Cumpleaños de Pilar", "", "2026-12-19", "", at("2026-12-18T20:00", MADRID)));
        eq("one together", "A. " + EventSayings.TAP_CARD, EventSayings.together(Collections.singletonList("A.")));
        eq("several together", "Tienes cuatro avisos. A. B. C. Y uno más en las tarjetas. " + EventSayings.TAP_CARD,
                EventSayings.together(Arrays.asList("A.", "B.", "C.", "D.")));
    }

    /** The timing and security reviews' cases: they failed before the fixes. */
    private static void reviewFixes() {
        // T3: «esta noche» only before 05:31 (from then the time is «de la mañana»).
        EventRules.Event early = ev("t", "Taxi al aeropuerto", "", "2026-12-18", "06:00", EventRules.Repeat.NONE, true, true, 60);
        eq("06:00 tomorrow is mañana", "Aviso para mañana, viernes, a las seis de la mañana: Taxi al aeropuerto.",
                EventSayings.arrival(EventRules.notices(early, early.date, MADRID).get(0), at("2026-12-17T20:00", MADRID)));
        eq("05:00 tomorrow is esta noche", "ESTA NOCHE 05:00",
                EventSayings.cardKicker(LocalDate.parse("2026-12-18"), LocalTime.parse("05:00"), at("2026-12-17T20:00", MADRID)));
        eq("05:31 tomorrow is mañana", "MAÑANA 05:31",
                EventSayings.cardKicker(LocalDate.parse("2026-12-18"), LocalTime.parse("05:31"), at("2026-12-17T20:00", MADRID)));
        // T5: spring-forward night. 03:30 with a 1 h lead: told an hour before on the real clock.
        EventRules.Event spring = ev("s", "Tren", "", "2027-03-28", "03:30", EventRules.Repeat.NONE, false, true, 60);
        EventRules.Notice sn = EventRules.notices(spring, spring.date, MADRID).get(0);
        eq("03:30 starts 01:30Z", "2027-03-28T01:30:00Z", sn.startsAt.toInstant().toString());
        eq("told an hour before (00:30Z), not at the start", "2027-03-28T00:30:00Z", sn.fireAt.toInstant().toString());
        eq("its key keeps the wall time", "2027-03-28T02:30", sn.fireLocal.toString());
        eq("02:30 is said as written", "a las dos y media de la madrugada",
                EventSayings.atTime(LocalDate.parse("2027-03-28"), LocalTime.parse("02:30"), MADRID));
        EventRules.Event day = ev("d", "Misa", "", "2027-03-28", "10:00", EventRules.Repeat.NONE, false, true, 30);
        eq("a day event that night is unchanged", "2027-03-28T07:30:00Z",
                EventRules.notices(day, day.date, MADRID).get(0).fireAt.toInstant().toString());
        // S5: the voice must not read dates or digit groups as a phone number.
        eq("date in words", "Revisión del 17 de diciembre de 2026", EventSayings.said("Revisión del 17/12/2026"));
        eq("iso date in words", "ITV 17 de diciembre de 2026", EventSayings.said("ITV 2026-12-17"));
        eq("digit groups apart", "Expediente 12, 345, 678", EventSayings.said("Expediente 12 345 678"));
        eq("not a date stays", "Sala 31/02/2026", EventSayings.said("Sala 31/02/2026"));
        eq("times stay", "Rehabilitación 9.30, 10.30", EventSayings.said("Rehabilitación 9.30 10.30"));
        check("the voice no longer sees a phone", !EventSayings.arrival(EventRules.Kind.SAME_DAY, "Expediente 12 345 678",
                "", LocalDate.parse("2026-12-17"), null, at("2026-12-17T09:00", MADRID)).matches(".*[0-9][0-9 -]{5,16}[0-9].*"));
        // S2 (round 4): the floor is what she accepted or holds; a vanished row is not a deletion.
        String id = "6f1d2c3b-4a5e-4f60-8a7b-9c0d1e2f3a4b";
        String signed200 = EventSigning.sign(CODE, EventSigning.canonical("demo", id, "Médico", "",
                LocalDate.parse("2026-12-17"), LocalTime.parse("10:00"), "none", true, true, 60, 200L));
        EventRules.Seen accepted = new EventRules.Seen(200L, false, "", 1_000L, 0L);
        eq("floor is the version accepted", 200L, EventRules.signedFloor(accepted, null));
        eq("the same version is accepted while it is there", null,
                EventRules.check("demo", CODE, accepted, null, id, "Médico", "", "2026-12-17",
                        "10:00", "none", true, true, 60, "v", signed200, 200L).refused);
        EventRules.Seen deleted = new EventRules.Seen(250L, true, SIG, 2_000L, 0L);
        eq("after a verified deletion: strictly newer", 251L, EventRules.signedFloor(deleted, null));
        eq("the deleted version is refused when it comes back: 'deleted'", EventRules.REFUSED_DELETED,
                EventRules.check("demo", CODE, deleted, null, id, "Médico", "", "2026-12-17",
                        "10:00", "none", true, true, 60, "v", signed200, 200L).refused);
        EventRules.Event held300 = new EventRules.Event(id, "Médico", "", LocalDate.parse("2026-12-17"),
                LocalTime.parse("10:00"), EventRules.Repeat.NONE, true, true, 60, "v", SIG, 300L);
        eq("N6: memory evicted, the version she holds is the floor", 300L, EventRules.signedFloor(null, held300));
        eq("N6: an older genuine version is 'older'", EventRules.REFUSED_OLDER,
                EventRules.check("demo", CODE, null, held300, id, "Médico", "", "2026-12-17",
                        "10:00", "none", true, true, 60, "v", signed200, 200L).refused);
        long day400 = EventRules.MEMORY_DAYS * 24 * 60 * 60_000L;
        Map<String, EventRules.Seen> mem = new LinkedHashMap<>();
        mem.put("a", new EventRules.Seen(300L, false, "", 4_000L, 0L));
        check("remembered 399 days after", EventRules.trimMemory(mem, 4_000L + day400 - 60_000L).containsKey("a"));
        check("forgotten after 400 days", !EventRules.trimMemory(mem, 4_001L + day400).containsKey("a"));
        Map<String, EventRules.Seen> many = new LinkedHashMap<>();
        for (int i = 0; i < EventRules.MEMORY_MAX + 10; i++) many.put("id" + i, new EventRules.Seen(1L, false, "", i, 0L));
        Map<String, EventRules.Seen> trimmed = EventRules.trimMemory(many, EventRules.MEMORY_MAX + 10);
        eq("memory is bounded", EventRules.MEMORY_MAX, trimmed.size());
        check("the oldest seen go first", !trimmed.containsKey("id0") && trimmed.containsKey("id" + (EventRules.MEMORY_MAX + 9)));
        eq("no overflow at the top", Long.MAX_VALUE,
                EventRules.signedFloor(new EventRules.Seen(Long.MAX_VALUE, true, SIG, 1L, 0L), null));
    }

    /** E2E bug 1: after a new time, «seen» and «said» of the old day-of notice must not go again. */
    private static void rescheduledAcks() {
        EventRules.Event before = ev("a", "Médico de cabecera", "Centro de salud", "2026-12-11", "05:36",
                EventRules.Repeat.NONE, true, true, 15);
        LocalDate occ = before.date;
        List<EventRules.Notice> old = EventRules.notices(before, occ, MADRID);
        String evening = old.get(0).key();
        String dayOf = old.get(1).key();
        eq("old day-of notice at 05:21", "2026-12-11T05:21", old.get(1).fireLocal.toString());
        Set<String> delivered = new HashSet<>(Arrays.asList(evening, dayOf));
        EventRules.Event moved = ev("a", "Médico de cabecera", "Centro de salud", "2026-12-11", "06:05",
                EventRules.Repeat.NONE, true, true, 15);
        check("new time: the old day-of notice no longer stands",
                !EventRules.noticeStands(moved, occ, MADRID, delivered, dayOf));
        check("new time: the evening notice given for 05:36 no longer stands (E1)",
                !EventRules.noticeStands(moved, occ, MADRID, delivered, evening));
        EventRules.Event weekly = ev("a", "Médico de cabecera", "Centro de salud", "2026-12-11", "05:36",
                EventRules.Repeat.WEEKLY, true, true, 15);
        check("repeat only: the day-of notice stands", EventRules.noticeStands(weekly, occ, MADRID, delivered, dayOf));
        check("never given: does not stand", !EventRules.noticeStands(weekly, occ, MADRID,
                Collections.<String>emptySet(), dayOf));
        check("no key: does not stand", !EventRules.noticeStands(weekly, occ, MADRID, delivered, null));
        long dropped = ms("2026-12-11T05:21");
        check("seen after the dropped notice: goes", !EventRules.saidOrSeenStands(ms("2026-12-11T05:31"), dropped));
        check("seen before the first dropped notice: stays", EventRules.saidOrSeenStands(ms("2026-12-11T05:10"), dropped));
        check("nothing dropped: stays", EventRules.saidOrSeenStands(ms("2026-12-11T05:31"), Long.MAX_VALUE));
    }

    /** Owner decision E1: the evening notice's key holds the event time; a new time makes it due again. */
    private static void eveningAfterChange() {
        EventRules.Event ten = ev("a", "Médico de cabecera", "Centro de salud", "2026-12-17", "10:00",
                EventRules.Repeat.NONE, true, true, 60);
        LocalDate occ = ten.date;
        List<EventRules.Event> before = Collections.singletonList(ten);
        EventRules.Due given = EventRules.due(before, at("2026-12-16T20:00", MADRID), new HashSet<>());
        eq("20:00: the evening notice for 10:00", EventRules.Kind.DAY_BEFORE, given.deliver.get(0).kind);
        String evening = given.deliver.get(0).key();
        check("evening key holds the event time", evening.endsWith("|10:00"));
        eq("…and still the occurrence", "2026-12-17", String.valueOf(EventRules.occOfKey(evening)));
        Set<String> delivered = EventRules.keys(given.deliver);

        EventRules.Event noon = ev("a", "Médico de cabecera", "Centro de salud", "2026-12-17", "12:00",
                EventRules.Repeat.NONE, true, true, 60);
        List<EventRules.Event> after = Collections.singletonList(noon);
        check("10:00 → 12:00: the evening notice given no longer stands",
                !EventRules.noticeStands(noon, occ, MADRID, delivered, evening));
        long firstDropped = ms("2026-12-16T20:00");
        check("…«seen» at 20:05 was about it: goes", !EventRules.saidOrSeenStands(ms("2026-12-16T20:05"), firstDropped));
        EventRules.Due again = EventRules.due(after, at("2026-12-16T20:30", MADRID), delivered);
        eq("changed at 20:30: a new evening notice", 1, again.deliver.size());
        eq("…the evening one", EventRules.Kind.DAY_BEFORE, again.deliver.get(0).kind);
        check("…with the new time in its key", again.deliver.get(0).key().endsWith("|12:00"));
        eq("…same card as the old one", "event:a:2026-12-17", again.deliver.get(0).cardId());
        Set<String> both = new HashSet<>(delivered);
        both.addAll(EventRules.keys(again.deliver));
        eq("…not a third time", 0, EventRules.due(after, at("2026-12-16T20:40", MADRID), both).deliver.size());
        // Back to 10:00 at 20:45: told 12:00 last, so 10:00 must be told again. EventStore.rescheduled
        // forgets each dropped evening key from «given»; with both keys kept, nothing would be said.
        String noonEvening = again.deliver.get(0).key();
        eq("back to 10:00, old keys kept: not told (why they are forgotten)", 0,
                EventRules.due(before, at("2026-12-16T20:45", MADRID), both).deliver.size());
        check("back to 10:00: the 12:00 evening notice no longer stands",
                !EventRules.noticeStands(ten, occ, MADRID, both, noonEvening));
        Set<String> forgotten = new HashSet<>(both);
        forgotten.removeAll(Arrays.asList(evening, noonEvening));
        EventRules.Due back = EventRules.due(before, at("2026-12-16T20:45", MADRID), forgotten);
        eq("back to 10:00, dropped keys forgotten: told again", 1, back.deliver.size());
        check("…for 10:00", back.deliver.get(0).key().endsWith("|10:00"));
        eq("changed at 22:30: no evening notice", 0,
                EventRules.due(after, at("2026-12-16T22:30", MADRID), delivered).deliver.size());
        eq("…the day-of covers it at 11:00", "2026-12-17T11:00+01:00[Europe/Madrid]",
                String.valueOf(EventRules.nextFire(after, at("2026-12-16T22:30", MADRID), delivered)));

        EventRules.Event weekly = ev("a", "Médico de cabecera", "Centro de salud", "2026-12-17", "10:00",
                EventRules.Repeat.WEEKLY, true, true, 60);
        check("repeat only: the evening notice stands", EventRules.noticeStands(weekly, occ, MADRID, delivered, evening));
        eq("…and is not given again", 0,
                EventRules.due(Collections.singletonList(weekly), at("2026-12-16T20:30", MADRID), delivered).deliver.size());
        EventRules.Event lead = ev("a", "Médico de cabecera", "Centro de salud", "2026-12-17", "10:00",
                EventRules.Repeat.NONE, true, true, 30);
        check("lead only: the evening notice stands", EventRules.noticeStands(lead, occ, MADRID, delivered, evening));
        EventRules.Event allDay = ev("a", "Médico de cabecera", "Centro de salud", "2026-12-17", null,
                EventRules.Repeat.NONE, true, true, 60);
        check("timed → all day: the evening notice no longer stands",
                !EventRules.noticeStands(allDay, occ, MADRID, delivered, evening));
        String allDayEvening = EventRules.notices(allDay, occ, MADRID).get(0).key();
        check("all-day evening key", allDayEvening.endsWith("|all-day"));
        check("all day → timed: no longer stands", !EventRules.noticeStands(ten, occ, MADRID,
                Collections.singleton(allDayEvening), allDayEvening));
        EventRules.Event nextDay = ev("a", "Médico de cabecera", "Centro de salud", "2026-12-18", "10:00",
                EventRules.Repeat.NONE, true, true, 60);
        check("new date: not an occurrence any more", !EventRules.isOccurrence(nextDay, occ));
        eq("…its own evening notice on the 17th", "2026-12-17T20:00",
                String.valueOf(EventRules.nextFire(Collections.singletonList(nextDay), at("2026-12-16T20:30", MADRID), delivered)
                        .toLocalDateTime()));
    }

    private static EventRules.AckTimes times(String dayBefore, String dayBeforeKey, String sameDay, String sameDayKey,
                                             String spoken, String seen) {
        return new EventRules.AckTimes(dayBefore == null ? null : ms(dayBefore), dayBeforeKey,
                sameDay == null ? null : ms(sameDay), sameDayKey, spoken == null ? null : ms(spoken),
                seen == null ? null : ms(seen));
    }

    /** EventRules.reschedule: what a new schedule leaves of one ack row (EventStore.rescheduled). */
    private static void ackRows() {
        EventRules.Event early = ev("a", "Médico de cabecera", "Centro de salud", "2026-12-11", "05:36",
                EventRules.Repeat.NONE, true, true, 15);
        LocalDate occ = early.date;
        List<EventRules.Notice> old = EventRules.notices(early, occ, MADRID);
        Set<String> given = EventRules.keys(old);
        EventRules.AckTimes row = times("2026-12-10T20:00", old.get(0).key(), "2026-12-11T05:21", old.get(1).key(),
                "2026-12-11T05:22", "2026-12-11T05:31");
        EventRules.Event later = ev("a", "Médico de cabecera", "Centro de salud", "2026-12-11", "06:05",
                EventRules.Repeat.NONE, true, true, 15);
        EventRules.AckChange moved = EventRules.reschedule(later, occ, row, MADRID, given);
        eq("05:36 → 06:05: no notice stands, the row goes", null, moved.kept);
        eq("…the evening notice leaves «given»", Collections.singletonList(old.get(0).key()), moved.forget);

        EventRules.Event weekly = ev("a", "Médico de cabecera", "Centro de salud", "2026-12-11", "05:36",
                EventRules.Repeat.WEEKLY, true, true, 15);
        EventRules.AckChange rep = EventRules.reschedule(weekly, occ, row, MADRID, given);
        check("repeat only: the row stays", rep.kept != null);
        eq("…with both notices", Arrays.asList(ms("2026-12-10T20:00"), ms("2026-12-11T05:21")),
                rep.kept == null ? null : Arrays.asList(rep.kept.dayBefore, rep.kept.sameDay));
        eq("…«said» and «seen»", Arrays.asList(ms("2026-12-11T05:22"), ms("2026-12-11T05:31")),
                rep.kept == null ? null : Arrays.asList(rep.kept.spoken, rep.kept.seen));
        eq("…nothing forgotten", Collections.emptyList(), rep.forget);

        // E1 at 20:30: evening given at 20:00, seen at 20:05; 10:00 → 12:00.
        EventRules.Event ten = ev("a", "Médico de cabecera", "Centro de salud", "2026-12-17", "10:00",
                EventRules.Repeat.NONE, true, true, 60);
        LocalDate d17 = ten.date;
        String eve10 = EventRules.notices(ten, d17, MADRID).get(0).key();
        EventRules.AckTimes eve = times("2026-12-16T20:00", eve10, null, null, "2026-12-16T20:01", "2026-12-16T20:05");
        EventRules.Event noon = ev("a", "Médico de cabecera", "Centro de salud", "2026-12-17", "12:00",
                EventRules.Repeat.NONE, true, true, 60);
        EventRules.AckChange e1 = EventRules.reschedule(noon, d17, eve, MADRID, Collections.singleton(eve10));
        eq("E1 10:00 → 12:00: the row goes (its «seen» with it)", null, e1.kept);
        eq("…the 10:00 evening notice leaves «given»", Collections.singletonList(eve10), e1.forget);

        // Review 4: date 17 → 18 at 20:30, the 17th is no longer a day of it: its evening key goes too.
        EventRules.Event d18 = ev("a", "Médico de cabecera", "Centro de salud", "2026-12-18", "10:00",
                EventRules.Repeat.NONE, true, true, 60);
        EventRules.AckChange off = EventRules.reschedule(d18, d17, eve, MADRID, Collections.singleton(eve10));
        eq("date 17 → 18: the row of the 17th goes", null, off.kept);
        eq("…and its evening notice leaves «given»", Collections.singletonList(eve10), off.forget);
        Set<String> after = new HashSet<>(Collections.singleton(eve10));
        after.removeAll(off.forget);
        EventRules.Due back = EventRules.due(Collections.singletonList(ten), at("2026-12-16T20:45", MADRID), after);
        eq("back to the 17th at 20:45: told again", 1, back.deliver.size());

        // Lead only: the evening notice stands, the day-of was not given yet.
        EventRules.Event lead = ev("a", "Médico de cabecera", "Centro de salud", "2026-12-17", "10:00",
                EventRules.Repeat.NONE, true, true, 30);
        EventRules.AckChange kept = EventRules.reschedule(lead, d17, eve, MADRID, Collections.singleton(eve10));
        check("lead only: the evening notice stands", kept.kept != null && kept.kept.dayBefore != null);
        check("…«seen» stays", kept.kept != null && kept.kept.seen != null);

        // Unreadable times: a notice time counts as the earliest, «said»/«seen» as the latest.
        EventRules.AckTimes odd = new EventRules.AckTimes(Long.MIN_VALUE, eve10, ms("2026-12-17T09:00"),
                EventRules.notices(ten, d17, MADRID).get(1).key(), Long.MAX_VALUE, ms("2026-12-16T20:05"));
        Set<String> both = EventRules.keys(EventRules.notices(ten, d17, MADRID));
        EventRules.Event ten15 = ev("a", "Médico de cabecera", "Centro de salud", "2026-12-17", "10:00",
                EventRules.Repeat.NONE, true, true, 15);
        EventRules.AckChange oddCh = EventRules.reschedule(ten15, d17, odd, MADRID, both);
        check("unreadable evening time kept as it stands", oddCh.kept != null && oddCh.kept.dayBefore != null);
        check("…day-of 09:00 dropped (now 09:45)", oddCh.kept != null && oddCh.kept.sameDay == null);
        check("…unreadable «said» goes", oddCh.kept != null && oddCh.kept.spoken == null);
        check("…«seen» before the dropped day-of stays", oddCh.kept != null && oddCh.kept.seen != null);
        EventRules.AckTimes noKey = times("2026-12-16T20:00", null, null, null, null, null);
        EventRules.AckChange nk = EventRules.reschedule(ten, d17, noKey, MADRID, Collections.singleton(eve10));
        eq("a notice time without its key does not stand", null, nk.kept);
        eq("…and has no key to forget", Collections.emptyList(), nk.forget);
    }

    /** Review 1: what the phone uses from a download with no date filter. */
    private static void useWindow() {
        LocalDate today = LocalDate.parse("2026-12-20");
        check("one-off yesterday: used", EventRules.inUseWindow("none", "2026-12-19", today));
        check("one-off two days ago: only remembered", !EventRules.inUseWindow("none", "2026-12-18", today));
        check("one-off ahead: used", EventRules.inUseWindow("none", "2026-12-25", today));
        check("weekly from long ago: used", EventRules.inUseWindow("weekly", "2020-01-06", today));
        check("unreadable date: used (it is refused)", EventRules.inUseWindow("none", "17/12/2026", today));
    }

    private static void uploads() {
        eq("2xx settles", true, EventRules.rowSettled(201, false));
        eq("409 alone: kept", false, EventRules.rowSettled(409, false));
        eq("409 with another row passing: settled", true, EventRules.rowSettled(409, true));
        eq("401 kept", false, EventRules.rowSettled(401, true));
        eq("403 kept", false, EventRules.rowSettled(403, true));
        eq("404 kept", false, EventRules.rowSettled(404, true));
        eq("5xx kept", false, EventRules.rowSettled(503, true));
        eq("no network kept", false, EventRules.rowSettled(-1, true));
        eq("row by row on 400", true, EventRules.retryRowByRow(400));
        eq("not on 500", false, EventRules.retryRowByRow(500));
    }

    // ---- «¿qué tengo esta tarde?» (docs/AGENDA.md §10) ----

    private static void partOfDay() {
        LocalDate wed = LocalDate.parse("2026-12-16");
        LocalDate thu = LocalDate.parse("2026-12-17");
        EventRules.Event doctor = ev("a", "Médico de cabecera", "Centro de salud", "2026-12-17", "10:00",
                EventRules.Repeat.NONE, true, true, 60);
        EventRules.Event bday = ev("c", "Cumpleaños de Pilar", "", "2026-12-17", null, EventRules.Repeat.YEARLY, true, true, 60);
        EventRules.Event bingo = ev("b", "Bingo", "", "2026-12-17", "17:00", EventRules.Repeat.NONE, true, true, 60);
        EventRules.Event dinner = ev("d", "Cena", "", "2026-12-17", "21:30", EventRules.Repeat.NONE, true, true, 60);
        EventRules.Event mass = ev("m", "Misa del Gallo", "", "2026-12-18", "00:30", EventRules.Repeat.NONE, true, true, 60);
        EventRules.Event taxi = ev("t", "Taxi", "", "2026-12-18", "07:00", EventRules.Repeat.NONE, true, true, 60);
        List<EventRules.Event> day = Arrays.asList(bday, doctor, bingo, dinner);
        List<EventRules.Event> next = Arrays.asList(mass, taxi);
        List<EventRules.Event> none = Collections.emptyList();

        // Boundaries: morning 00:00-13:59, afternoon 14:00-20:59, night 21:00-23:59 (and the next date's small hours).
        String[][] cases = {
                {"00:00", "1", "0", "0"}, {"05:30", "1", "0", "0"}, {"05:31", "1", "0", "0"}, {"13:59", "1", "0", "0"}, {"14:00", "0", "1", "0"},
                {"20:59", "0", "1", "0"}, {"21:00", "0", "0", "1"}, {"23:59", "0", "0", "1"}};
        for (String[] c : cases) {
            EventRules.Event e = ev("x", "X", "", "2026-12-17", c[0], EventRules.Repeat.NONE, true, true, 60);
            eq("morning " + c[0], "1".equals(c[1]), EventRules.inPart(e, false, EventRules.PART_MORNING));
            eq("afternoon " + c[0], "1".equals(c[2]), EventRules.inPart(e, false, EventRules.PART_AFTERNOON));
            eq("night " + c[0], "1".equals(c[3]), EventRules.inPart(e, false, EventRules.PART_NIGHT));
        }
        check("all day in the morning", EventRules.inPart(bday, false, EventRules.PART_MORNING));
        check("all day in the night", EventRules.inPart(bday, false, EventRules.PART_NIGHT));
        check("next date 00:30 is tonight", EventRules.inPart(mass, true, EventRules.PART_NIGHT));
        check("next date 05:30 is tonight", EventRules.inPart(
                ev("y", "Y", "", "2026-12-18", "05:30", EventRules.Repeat.NONE, true, true, 60), true, EventRules.PART_NIGHT));
        // One end of the night for the card and PREGUNTAR: from 05:31 the time is «de la mañana».
        EventRules.Event at0531 = ev("z", "Z", "", "2026-12-18", "05:31", EventRules.Repeat.NONE, true, true, 60);
        check("next date 05:31 is not tonight", !EventRules.inPart(at0531, true, EventRules.PART_NIGHT));
        eq("05:31 is also «mañana» on the card", "MAÑANA 05:31",
                EventSayings.cardKicker(LocalDate.parse("2026-12-18"), LocalTime.parse("05:31"), at("2026-12-17T20:00", MADRID)));
        check("next date 07:00 is not tonight", !EventRules.inPart(taxi, true, EventRules.PART_NIGHT));
        check("next date all day is not tonight", !EventRules.inPart(bday, true, EventRules.PART_NIGHT));
        check("next date is never this afternoon", !EventRules.inPart(mass, true, EventRules.PART_AFTERNOON));
        check("no part: the whole day", EventRules.inPart(dinner, false, 0));

        eq("this afternoon", "Esta tarde tienes dos cosas. Todo el día, Cumpleaños de Pilar. Y a las cinco de la tarde, Bingo.",
                EventSayings.forPart(day, next, thu, thu, EventRules.PART_AFTERNOON, NOON, MADRID));
        eq("tonight, with the small hours", "Esta noche tienes tres cosas. Todo el día, Cumpleaños de Pilar. "
                        + "A las nueve y media de la noche, Cena. Y a las doce y media de la noche, Misa del Gallo.",
                EventSayings.forPart(day, next, thu, thu, EventRules.PART_NIGHT, NOON, MADRID));
        eq("this morning", "Esta mañana tienes dos cosas. Todo el día, Cumpleaños de Pilar. "
                        + "Y a las diez de la mañana, Médico de cabecera.",
                EventSayings.forPart(day, next, thu, thu, EventRules.PART_MORNING, NOON, MADRID));
        // The round-2 report: «¿qué tengo mañana por la tarde?» listed a 10:00 event.
        eq("tomorrow afternoon without the 10:00", "Mañana por la tarde no tienes nada apuntado.",
                EventSayings.forPart(Collections.singletonList(doctor), none, thu, wed, EventRules.PART_AFTERNOON, NOON, MADRID));
        eq("tomorrow morning", "Mañana por la mañana tienes una cosa. A las diez de la mañana, Médico de cabecera.",
                EventSayings.forPart(Collections.singletonList(doctor), none, thu, wed, EventRules.PART_MORNING, NOON, MADRID));
        EventRules.Event early = ev("e", "Taxi al aeropuerto", "", "2026-12-17", "05:00", EventRules.Repeat.NONE, true, true, 60);
        eq("tomorrow morning has the 05:00 taxi",
                "Mañana por la mañana tienes dos cosas. A las cinco de la madrugada, Taxi al aeropuerto. "
                        + "Y a las diez de la mañana, Médico de cabecera.",
                EventSayings.forPart(Arrays.asList(early, doctor), none, thu, wed, EventRules.PART_MORNING, NOON, MADRID));
        eq("friday night", "El viernes por la noche no tienes nada apuntado.",
                EventSayings.forPart(Collections.singletonList(taxi), none, LocalDate.parse("2026-12-18"), wed,
                        EventRules.PART_NIGHT, NOON, MADRID));
        // Round-3 review: «¿qué tengo esta noche?» asked at 00:30 has the 01:00 taxi of the night she is in.
        EventRules.Event cab = ev("h", "Taxi al hospital", "", "2026-12-17", "01:00", EventRules.Repeat.NONE, true, true, 60);
        EventRules.Event past = ev("p", "Pastilla", "", "2026-12-17", "00:15", EventRules.Repeat.NONE, true, true, 60);
        LocalTime halfPastMidnight = LocalTime.of(0, 30);
        eq("tonight asked at 00:30 has the 01:00 taxi", "Esta noche tienes dos cosas. "
                        + "A la una de la madrugada, Taxi al hospital. Y a las nueve y media de la noche, Cena.",
                EventSayings.forPart(Arrays.asList(past, cab, doctor, dinner), none, thu, thu, EventRules.PART_NIGHT,
                        halfPastMidnight, MADRID));
        eq("tonight asked at noon: no small hours of today", "Esta noche tienes una cosa. A las nueve y media de la noche, Cena.",
                EventSayings.forPart(Arrays.asList(past, cab, doctor, dinner), none, thu, thu, EventRules.PART_NIGHT,
                        NOON, MADRID));
        eq("tomorrow night asked at 00:30: no small hours of tomorrow", "Mañana por la noche no tienes nada apuntado.",
                EventSayings.forPart(Collections.singletonList(cab), none, thu, wed, EventRules.PART_NIGHT,
                        halfPastMidnight, MADRID));
        check("today's 05:31 is not the rest of tonight at 00:30",
                !EventRules.inPart(ev("q", "Q", "", "2026-12-17", "05:31", EventRules.Repeat.NONE, true, true, 60), false,
                        EventRules.PART_NIGHT, halfPastMidnight));
        // Round-4 H3: an event that starts in the current minute still counts (the 05:30 train at 05:30:05).
        EventRules.Event train = ev("r", "Tren a Madrid", "", "2026-12-17", "05:30", EventRules.Repeat.NONE, true, true, 60);
        check("the 05:30 train asked at 05:30:05 is still tonight",
                EventRules.inPart(train, false, EventRules.PART_NIGHT, LocalTime.of(5, 30, 5)));
        check("... and at 05:30:59.9", EventRules.inPart(train, false, EventRules.PART_NIGHT,
                LocalTime.of(5, 30, 59, 900_000_000)));
        eq("tonight asked at 05:30:05 says the train", "Esta noche tienes dos cosas. A las cinco y media de la madrugada,"
                        + " Tren a Madrid. Y a las nueve y media de la noche, Cena.",
                EventSayings.forPart(Arrays.asList(train, dinner), none, thu, thu, EventRules.PART_NIGHT,
                        LocalTime.of(5, 30, 5), MADRID));
        check("a 05:29 event asked at 05:30:05 has started: not the rest of tonight",
                !EventRules.inPart(ev("s", "S", "", "2026-12-17", "05:29", EventRules.Repeat.NONE, true, true, 60), false,
                        EventRules.PART_NIGHT, LocalTime.of(5, 30, 5)));
        eq("today asked at 05:30:05 says the train", "Hoy tienes una cosa. A las cinco y media de la madrugada, Tren a Madrid.",
                EventSayings.forDay(Collections.singletonList(train), thu, thu, MADRID));
        eq("part words today", "esta tarde", EventSayings.partWords(thu, thu, EventRules.PART_AFTERNOON));
        eq("part words tomorrow", "mañana por la noche", EventSayings.partWords(thu, wed, EventRules.PART_NIGHT));
        eq("part words thursday", "el jueves por la mañana",
                EventSayings.partWords(thu, LocalDate.parse("2026-12-15"), EventRules.PART_MORNING));
        eq("whole day unchanged", "Mañana tienes dos cosas. A las diez de la mañana, Médico de cabecera. Y Cumpleaños de Pilar.",
                EventSayings.forDay(Arrays.asList(doctor, bday), thu, wed, MADRID));
    }

    // ---- what her phone tells the family about refused events (docs/AGENDA.md §2, §6.4) ----

    private static void refusalNotes() {
        String s1 = "Z2FyYmFnZWdhcmJhZ2VnYXJiYWdlZ2FyYmFnZWdhcmI=";
        String s2 = "QUFBQUFBQUFBQUFBQUFBQUFBQUFBQUFBQUFBQUFBQUE=";
        long t0 = ms("2026-12-11T09:00");
        long day = EventRefusals.RESEND_MS;

        EventRefusals.Note r = EventRefusals.refused(null, s1, EventRules.REFUSED_SIGNATURE, t0);
        check("first refusal is new", EventRefusals.isNew(null, r));
        check("first refusal waits to go", r.pending && s1.equals(r.sig));
        EventRefusals.Note again = EventRefusals.refused(r, s1, EventRules.REFUSED_SIGNATURE, t0 + 60_000);
        check("same refusal while waiting: unchanged", again == r);
        EventRefusals.Note sent = EventRefusals.settled(r, s1, EventRules.REFUSED_SIGNATURE, t0 + 120_000);
        check("sent refusal no longer waits", !sent.pending && sent.sentMs == t0 + 120_000);
        check("same refusal within a day: unchanged",
                EventRefusals.refused(sent, s1, EventRules.REFUSED_SIGNATURE, t0 + day / 2) == sent);
        EventRefusals.Note resend = EventRefusals.refused(sent, s1, EventRules.REFUSED_SIGNATURE, t0 + 120_000 + day);
        check("a day later it goes again", resend.pending && !EventRefusals.isNew(sent, resend));
        check("another reason is new", EventRefusals.isNew(sent,
                EventRefusals.refused(sent, s1, EventRules.REFUSED_UNPAIRED, t0 + 60_000)));
        check("another sig is new", EventRefusals.isNew(sent,
                EventRefusals.refused(sent, s2, EventRules.REFUSED_SIGNATURE, t0 + 60_000)));

        // Accepted later (same row after a new pairing, or a new save): the family's row loses the sig.
        EventRefusals.Note clear = EventRefusals.accepted(sent, t0 + day);
        check("accepted: a clear waits to go", clear.isClear() && clear.pending);
        eq("a clear keeps a reason 014 takes", EventRules.REFUSED_SIGNATURE, clear.reason);
        eq("the clear's sig never matches an event's", "", clear.sig);
        check("accepted again: the same clear", EventRefusals.accepted(clear, t0 + day + 1) == clear);
        check("accepted with nothing refused: nothing to say", EventRefusals.accepted(null, t0) == null);
        check("an older refusal row settling leaves the clear queued",
                EventRefusals.settled(clear, s1, EventRules.REFUSED_SIGNATURE, t0 + day + 2) == clear);
        check("the clear settling is forgotten",
                EventRefusals.settled(clear, "", EventRules.REFUSED_SIGNATURE, t0 + day + 3) == null);

        // Refused again (the same sig) while the clear still waits: that refusal must still go.
        EventRefusals.Note back = EventRefusals.refused(clear, s1, EventRules.REFUSED_SIGNATURE, t0 + day + 4);
        check("refused after a clear is new", EventRefusals.isNew(clear, back) && back.pending && s1.equals(back.sig));
        check("the clear settling then leaves the refusal queued",
                EventRefusals.settled(back, "", EventRules.REFUSED_SIGNATURE, t0 + day + 5) == back);

        // Round-3 review: a refusal in the cloud her phone has no note of (forged with the key, or the
        // note lost) is cleared on the next sync when that very sig verifies there.
        Map<String, String> verifiedNow = new LinkedHashMap<>();
        verifiedNow.put("e1", s1);
        verifiedNow.put("e2", s2);
        List<String[]> cloudRows = Arrays.asList(
                new String[]{"e1", s1, EventRules.REFUSED_SIGNATURE},  // forged or lost: same sig as verified
                new String[]{"e2", s1, EventRules.REFUSED_SIGNATURE},  // an older version's refusal: not counted anyway
                new String[]{"e3", s2, EventRules.REFUSED_INVALID},    // an event not verified now: stays
                new String[]{"e2", "", EventRules.REFUSED_SIGNATURE},  // already cleared: never cleared again
                new String[]{"e1", s1, "rubbish"});                    // a reason 014 would refuse: becomes signature
        List<String[]> stale = EventRefusals.staleInCloud(verifiedNow, cloudRows);
        eq("stale refusals in the cloud", 2, stale.size());
        eq("the matching one is cleared", "e1", stale.get(0)[0]);
        eq("with its own reason", EventRules.REFUSED_SIGNATURE, stale.get(0)[1]);
        eq("an unknown reason becomes one 014 takes", EventRules.REFUSED_SIGNATURE, stale.get(1)[1]);
        check("nothing verified: nothing to clear",
                EventRefusals.staleInCloud(Collections.<String, String>emptyMap(), cloudRows).isEmpty());
        EventRefusals.Note healed = EventRefusals.clearFor(null, EventRules.REFUSED_UNPAIRED, t0);
        check("a clear for a row with no note waits to go", healed.isClear() && healed.pending);
        eq("and keeps the row's reason", EventRules.REFUSED_UNPAIRED, healed.reason);
        check("a clear already waiting stays", EventRefusals.clearFor(healed, EventRules.REFUSED_UNPAIRED, t0 + 1) == healed);
        check("the healed clear settling is forgotten",
                EventRefusals.settled(healed, "", EventRules.REFUSED_UNPAIRED, t0 + 2) == null);

        String longSig = s1 + "0123456789012345678901234567";
        EventRefusals.Note cut = EventRefusals.refused(null, longSig, EventRules.REFUSED_INVALID, t0);
        eq("a sig 014 would cut is kept cut", EventRefusals.MAX_SIG, cut.sig.length());
        check("and settles with what was sent",
                !EventRefusals.settled(cut, longSig.substring(0, EventRefusals.MAX_SIG), EventRules.REFUSED_INVALID, t0).pending);
    }

    private static void check(String what, boolean ok) {
        eq(what, true, ok);
    }

    private static void eq(String what, Object want, Object got) {
        checks++;
        boolean ok = want == null ? got == null : want.equals(got);
        if (!ok) {
            failures++;
            System.out.println("FAIL " + what + ": want <" + want + "> got <" + got + ">");
        }
    }

    // ---- EventHold (docs/AGENDA.md §6.3); the exhaustive replay is EventHoldReplaySelfTest ----

    private static final String HID = "0cd7ffc5-0190-744d-8a7b-9c0d1e2f3a4b";
    private static final LocalDate HTODAY = LocalDate.parse("2026-12-20");

    private static EventRules.Event signedEvent(String id, String title, long signedAt) {
        String sig = EventSigning.sign(CODE, EventSigning.canonical("demo", id, title, "", LocalDate.parse("2027-01-15"),
                LocalTime.parse("10:00"), "none", true, true, 60, signedAt));
        return new EventRules.Event(id, title, "", LocalDate.parse("2027-01-15"), LocalTime.parse("10:00"),
                EventRules.Repeat.NONE, true, true, 60, "v", sig, signedAt);
    }

    private static EventHold.Row rowOf(EventRules.Event e, boolean active) {
        return new EventHold.Row(e.id, e.title, "", e.date.toString(), "10:00:00", "none", true, true, 60, "v", e.sig,
                e.signedAt, active);
    }

    private static EventHold.Row tomb(EventRules.Event e, String sig, long signedAt) {
        return new EventHold.Row(e.id, e.title, "", e.date.toString(), "10:00:00", "none", true, true, 60, "v", sig,
                signedAt, false);
    }

    private static EventHold.Result hold(List<EventRules.Event> held, Map<String, EventRules.Seen> mem,
                                         List<EventHold.Row> download, Map<String, EventHold.ById> byId) {
        return EventHold.apply("demo", CODE, held, mem, download, true, byId, HTODAY, 5_000L);
    }

    private static void hold() {
        EventRules.Event v1 = signedEvent(HID, "Médico", 1_000L);
        List<EventRules.Event> held = Collections.singletonList(v1);
        Map<String, EventRules.Seen> mem = new LinkedHashMap<>();
        mem.put(HID, new EventRules.Seen(1_000L, false, "", 1L, 0L));
        List<EventHold.Row> none = Collections.emptyList();
        eq("missing from a complete download: read by id", Collections.singletonList(HID),
                EventHold.missing(held, Collections.<String>emptyList(), true, HTODAY));
        eq("incomplete download: nothing is missing", Collections.emptyList(),
                EventHold.missing(held, Collections.<String>emptyList(), false, HTODAY));
        EventHold.Result failed = hold(held, mem, none, Collections.singletonMap(HID, EventHold.ById.FAILED));
        eq("N-9: a failed by-id GET keeps it", 1, failed.held.size());
        EventHold.Result notAsked = hold(held, mem, none, Collections.<String, EventHold.ById>emptyMap());
        eq("N-9: not asked this sync: kept", 1, notAsked.held.size());
        EventHold.Result vanished = hold(held, mem, none, Collections.singletonMap(HID, EventHold.ById.NO_ROW));
        eq("vanished: kept", 1, vanished.held.size());
        eq("... put back", 1, vanished.republish.size());
        eq("... its note forgotten", Collections.singletonList(HID), vanished.forgotten);
        check("... and not remembered as deleted", !vanished.memory.get(HID).deleted);
        String del2000 = EventSigning.signDeletion(CODE, "demo", HID, 2_000L);
        EventHold.Result deleted = hold(held, mem, none,
                Collections.singletonMap(HID, EventHold.ById.of(tomb(v1, del2000, 2_000L))));
        eq("a verified newer deletion drops it", 0, deleted.held.size());
        check("... remembered as deleted, with its sig", deleted.memory.get(HID).deleted
                && del2000.equals(deleted.memory.get(HID).delSig));
        eq("... and its sig counts as verified (a stale refusal of it is cleared)", del2000, deleted.verifiedSigs.get(HID));
        String del900 = EventSigning.signDeletion(CODE, "demo", HID, 900L);
        EventHold.Result older = hold(held, mem, none,
                Collections.singletonMap(HID, EventHold.ById.of(tomb(v1, del900, 900L))));
        eq("a deletion older than what she holds: kept", 1, older.held.size());
        eq("... refused as 'deletion'", EventRules.REFUSED_DELETION, older.refused.get(0)[2]);
        EventHold.Result junk = hold(held, mem, none,
                Collections.singletonMap(HID, EventHold.ById.of(tomb(v1, v1.sig, 2_000L))));
        eq("an event sig on a tombstone is no deletion: kept", 1, junk.held.size());
        EventHold.Result otherCode = EventHold.apply("demo", "BCDE-FGHJ-KLMN-PQRS", held, mem, none, true,
                Collections.singletonMap(HID, EventHold.ById.of(tomb(v1, del2000, 2_000L))), HTODAY, 5_000L);
        eq("another code's deletion: refused", EventRules.REFUSED_DELETION, otherCode.refused.get(0)[2]);
        // B1: a junk edit that moves the cloud row into the past does not take hers out of use
        EventHold.Row pastJunk = new EventHold.Row(HID, "Médico", "", "2026-11-01", "10:00:00", "none", true, true, 60,
                "v", SIG, 3_000L, true);
        EventHold.Result b1 = hold(held, mem, Collections.singletonList(pastJunk), Collections.<String, EventHold.ById>emptyMap());
        eq("B1: a junk row dated long ago: she keeps hers", 1, b1.held.size());
        eq("... and refuses it", EventRules.REFUSED_SIGNATURE, b1.refused.get(0)[2]);
        EventRules.Event v2 = signedEvent(HID, "Médico de cabecera", 3_000L);
        EventHold.Result newer = hold(held, mem, Collections.singletonList(rowOf(v2, true)),
                Collections.<String, EventHold.ById>emptyMap());
        eq("a verified newer version replaces it", "Médico de cabecera", newer.held.get(0).title);
        eq("... accepted (a refusal note becomes a clear)", Collections.singletonList(HID), newer.accepted);
        EventHold.Result olderRow = hold(Collections.singletonList(v2), mem, Collections.singletonList(rowOf(v1, true)),
                Collections.<String, EventHold.ById>emptyMap());
        eq("an older genuine version: 'older', she keeps the newer", EventRules.REFUSED_OLDER, olderRow.refused.get(0)[2]);
        eq("... still the newer", 3_000L, olderRow.held.get(0).signedAt);
        // the by-id budget: never asked since the download first, then the one asked longest ago
        List<String> many = new java.util.ArrayList<>();
        Map<String, EventRules.Seen> asked = new LinkedHashMap<>();
        for (int i = 0; i < 130; i++) {
            String id = String.format("00000000-0000-4000-8000-%012d", i);
            many.add(id);
            asked.put(id, new EventRules.Seen(1L, false, "", 1L, i < 30 ? 0L : 1_000L + i));
        }
        List<String> batch = EventHold.byIdBatch(many, asked);
        eq("at most 100 ids by id a sync", EventHold.BY_ID_MAX, batch.size());
        check("never-asked ids first", batch.contains(many.get(0)) && batch.contains(many.get(29)));
        check("the most recently asked wait", !batch.contains(many.get(129)));
        eq("two GETs of 50", 2, EventHold.chunks(batch).size());
        // PH16 / N-1: a note the cloud lost or changed (sig OR reason) goes again
        Map<String, EventRefusals.Note> notes = new LinkedHashMap<>();
        notes.put(HID, new EventRefusals.Note(SIG, EventRules.REFUSED_DELETION, false, 1L, 1L));
        Set<String> withRow = Collections.singleton(HID);
        eq("cloud row gone: again", Collections.singletonList(HID),
                EventHold.requeueLost(notes, Collections.<String[]>emptyList(), withRow));
        eq("cloud row with another reason: again", Collections.singletonList(HID), EventHold.requeueLost(notes,
                Collections.singletonList(new String[]{HID, SIG, EventRules.REFUSED_SIGNATURE}), withRow));
        eq("cloud row with another sig: again", Collections.singletonList(HID), EventHold.requeueLost(notes,
                Collections.singletonList(new String[]{HID, "", EventRules.REFUSED_DELETION}), withRow));
        eq("cloud row as noted: nothing", Collections.emptyList(), EventHold.requeueLost(notes,
                Collections.singletonList(new String[]{HID, SIG, EventRules.REFUSED_DELETION}), withRow));
        eq("no event row: nothing (the refusals guard would skip it)", Collections.emptyList(),
                EventHold.requeueLost(notes, Collections.<String[]>emptyList(), Collections.<String>emptySet()));
        check("refusals read needed while a note stands", EventHold.refusalsReadNeeded(notes,
                Collections.<String, String>emptyMap()));
        check("... not with nothing to say", !EventHold.refusalsReadNeeded(new LinkedHashMap<>(),
                Collections.<String, String>emptyMap()));
        // verify bug 3: a refusal of an event she no longer holds and did not refuse now is cleared
        String other = "11111111-0000-4000-8000-000000000001";
        List<String[]> cloudRefusals = java.util.Arrays.asList(new String[]{HID, del900, EventRules.REFUSED_DELETION},
                new String[]{other, SIG, EventRules.REFUSED_SIGNATURE}, new String[]{"x", "", "signature"});
        Set<String> heldNow = EventHold.standing(older);
        check("standing: the event she holds", heldNow != null && heldNow.contains(HID));
        List<String[]> gone = EventHold.noLongerRefused(cloudRefusals, heldNow);
        eq("only the refusal of an event she neither holds nor refused is cleared", 1, gone.size());
        eq("... that one", other, gone.get(0)[0]);
        eq("... with its own reason", EventRules.REFUSED_SIGNATURE, gone.get(0)[1]);
        EventHold.Result droppedByCode = EventHold.apply("demo", "BCDE-FGHJ-KLMN-PQRS", held, mem, none, true,
                Collections.<String, EventHold.ById>emptyMap(), HTODAY, 5_000L);
        eq("a new pairing code drops it", 0, droppedByCode.held.size());
        eq("... and its 'deletion' refusal is cleared (verify: Dentista)", 2,
                EventHold.noLongerRefused(cloudRefusals, EventHold.standing(droppedByCode)).size());
        check("refused now: kept (B1 junk row)", EventHold.noLongerRefused(
                Collections.singletonList(new String[]{HID, SIG, EventRules.REFUSED_SIGNATURE}),
                EventHold.standing(hold(Collections.<EventRules.Event>emptyList(), mem, Collections.singletonList(
                        new EventHold.Row(HID, "Médico", "", "2027-01-15", "10:00:00", "none", true, true, 60, "v", SIG,
                                3_000L, true)), Collections.<String, EventHold.ById>emptyMap()))).isEmpty());
        EventHold.Result incomplete = EventHold.apply("demo", CODE, held, mem, none, false,
                Collections.<String, EventHold.ById>emptyMap(), HTODAY, 5_000L);
        check("incomplete download: nothing is cleared", EventHold.standing(incomplete) == null
                && EventHold.noLongerRefused(cloudRefusals, EventHold.standing(incomplete)).isEmpty());
        EventHold.Result unpaired = EventHold.apply("demo", "", held, mem, none, true,
                Collections.<String, EventHold.ById>emptyMap(), HTODAY, 5_000L);
        check("not paired: nothing is cleared", EventHold.standing(unpaired) == null);
        Map<String, EventRefusals.Note> orphan = new LinkedHashMap<>();
        orphan.put(other, new EventRefusals.Note(SIG, EventRules.REFUSED_SIGNATURE, false, 1L, 1L));
        orphan.put("22222222-0000-4000-8000-000000000002", new EventRefusals.Note(SIG, "signature", true, 1L, 0L));
        orphan.put(HID, new EventRefusals.Note(del900, EventRules.REFUSED_DELETION, false, 1L, 1L));
        eq("a note with no cloud row of an event she does not hold is forgotten",
                Collections.singletonList("22222222-0000-4000-8000-000000000002"),
                EventHold.notesNoLongerTrue(orphan, cloudRefusals, heldNow));
        // re-publish back-off
        List<EventRules.Event> six = new java.util.ArrayList<>();
        for (int i = 0; i < 6; i++) six.add(signedEvent(String.format("00000000-0000-4000-8000-%012d", i), "X", 1L));
        eq("at most 5 put back a sync", EventHold.REPUBLISH_MAX, EventHold.republishBatch(six,
                Collections.<String, Long>emptyMap(), 0L, 10L).size());
        eq("none while out of the pilot family (42501)", 0, EventHold.republishBatch(six,
                Collections.<String, Long>emptyMap(), 11L, 10L).size());
        eq("an id tried less than 10 min ago waits", 0, EventHold.republishBatch(six.subList(0, 1),
                Collections.singletonMap(six.get(0).id, 11L), 0L, 10L).size());
    }
}
