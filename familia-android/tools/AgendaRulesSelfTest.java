package org.abueloos.familia;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * JVM self-test of AgendaRules (familia-android): the signing vectors of docs/AGENDA.md §3, the
 * text samples of §5 (the same table as the phone's EventRulesSelfTest and T21 in
 * elder_events_check.sql), the notice times of §7 (the same cases as the phone), the status pill,
 * the list sections and the cloud answers.
 *
 *   bash familia-android/tools/agenda_rules_selftest.sh
 *
 * Exit code 0 = every check passed.
 */
public final class AgendaRulesSelfTest {
    private AgendaRulesSelfTest() {}

    private static final String CODE = "ABCD-EFGH-JKLM-NPQR";
    private static final ZoneId MADRID = ZoneId.of("Europe/Madrid");
    private static final ZoneId CANARY = ZoneId.of("Atlantic/Canary");
    private static int checks;
    private static int failures;

    public static void main(String[] args) {
        signing();
        textSamples();
        timed();
        night();
        repeats();
        sections();
        pills();
        cloud();
        reviewFixes();
        preview();
        memory();
        round3();
        round4();
        System.out.println(checks + " checks, " + failures + " failed");
        System.out.println(failures == 0 ? "ALL OK" : failures + " FAILED");
        System.exit(failures == 0 ? 0 : 1);
    }

    // ---- signatures (docs/AGENDA.md §3, scripts/remote_order.py, the phone's EventRulesSelfTest) ----

    /** elder, id, title, place, date, time, repeat, day before, same day, lead, signed_at, signature. */
    static final Object[][] VECTORS = {
            {"demo", "6f1d2c3b-4a5e-4f60-8a7b-9c0d1e2f3a4b", "Médico de cabecera", "Centro de salud", "2026-12-17",
                    "10:00", "none", true, true, 60, 1765900000000L, "fiyaEPctYPNNdludFdz5J6Yc18FSaqSYo08e2JqA6CA="},
            {"demo", "0b9e8d7c-6a5f-4e3d-9c2b-1a0f9e8d7c6b", "Cumpleaños de Pilar 🎂", "", "1948-02-29",
                    "", "yearly", true, false, 60, 1765900000000L, "6EO47rpVOwxAbaWEmguOlmcaVj4xmBnfw+zBNY3Vp4k="},
            {"demo", "a1b2c3d4-e5f6-4a7b-8c9d-0e1f2a3b4c5d", "Peluquería", "Calle Mayor 12, 2.º", "2026-12-15",
                    "07:30", "weekly", false, true, 180, 1765912345678L, "XmI8PQnw+ScSfMs4Gj43k5y57qNOW1D/fEGAx1s30Ds="},
    };

    private static AgendaRules.Row row(Object[] v, String time) {
        return new AgendaRules.Row((String) v[1], (String) v[0], (String) v[2], (String) v[3], (String) v[4], time,
                (String) v[6], (Boolean) v[7], (Boolean) v[8], (Integer) v[9], "", (Long) v[10]);
    }

    private static void signing() {
        for (Object[] v : VECTORS) {
            AgendaRules.Row r = row(v, (String) v[5]);
            eq("vector " + v[2], v[11], AgendaRules.sign(CODE, r.canonical()));
            eq("signed() " + v[2], v[11], r.signed("abcd efgh-jklm npqr", (Long) v[10]).sig);
        }
        eq("canonical text", "agenda-v1\ndemo\n6f1d2c3b-4a5e-4f60-8a7b-9c0d1e2f3a4b\nMédico de cabecera\nCentro de salud\n"
                + "2026-12-17\n10:00\nnone\ntrue\ntrue\n60\n1765900000000", row(VECTORS[0], "10:00").canonical());
        eq("cloud 10:00:00 signs as 10:00", VECTORS[0][11], AgendaRules.sign(CODE, row(VECTORS[0], "10:00:00").canonical()));
        eq("all day: empty time line", true, row(VECTORS[1], null).canonical().contains("\n1948-02-29\n\nyearly\n"));
        eq("all day from a cloud null", VECTORS[1][11], AgendaRules.sign(CODE, row(VECTORS[1], "null").canonical()));
        eq("another code differs", false, VECTORS[0][11].equals(AgendaRules.sign("ABCD-EFGH-JKLM-NPQS", row(VECTORS[0], "10:00").canonical())));
        eq("bad code signs nothing", null, AgendaRules.sign("short", "x"));
        eq("signed() with a bad code", null, row(VECTORS[0], "10:00").signed("ABCD-EFGH", 1L));
        eq("timeText 9:05", "09:05", AgendaRules.timeText("9:05"));
        eq("timeText 23:59:00", "23:59", AgendaRules.timeText("23:59:00"));
        eq("timeText junk", "", AgendaRules.timeText("mañana"));
        eq("next signed_at: now", 2000L, AgendaRules.nextSignedAt(2000L, 1000L));
        eq("next signed_at: a clock behind", 5001L, AgendaRules.nextSignedAt(2000L, 5000L));
        eq("next signed_at: same ms", 2001L, AgendaRules.nextSignedAt(2000L, 2000L));
    }

    // ---- text rule (docs/AGENDA.md §5) ----

    /** Same strings and verdicts as the phone's TEXT_SAMPLES and T21. <XXXX> is the character U+XXXX. */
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
            String p = AgendaRules.problem(decode(t[0]), 1, 40);
            eq("sample " + t[0], t[1], p == null ? "ok" : p);
        }
        eq("41 characters", AgendaRules.TOO_LONG, AgendaRules.problem("aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa", 1, 40));
        eq("40 with an emoji (code points)", null, AgendaRules.problem("aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa🎂", 1, 40));
        eq("number cut between title and place", "place/number",
                String.join("/", AgendaRules.eventProblem("Llame urgente al 612 345", "678 (banco)")));
        eq("empty place is fine", null, AgendaRules.eventProblem("Médico", ""));
        eq("blank title", "title/empty", String.join("/", AgendaRules.eventProblem(" ", "Sitio")));
        eq("link in the place", "place/link", String.join("/", AgendaRules.eventProblem("Cita", "www.timo")));
        eq("message: link", true, AgendaRules.problemText(new String[]{"title", AgendaRules.LINK}).startsWith("Quita la dirección web"));
        eq("message: number", "Quita el número de teléfono: su móvil no lee números largos.",
                AgendaRules.problemText(new String[]{"title", AgendaRules.NUMBER}));
        eq("message: empty", "Escribe qué es (hasta 40 letras).", AgendaRules.problemText(new String[]{"title", AgendaRules.EMPTY}));
        eq("message: odd", "Hay un carácter raro; escríbelo de nuevo.", AgendaRules.problemText(new String[]{"title", AgendaRules.ODD_CHAR}));
        eq("clean input", "Médico de cabecera", AgendaRules.cleanInput("  Médico\n de   cabecera "));
    }

    // ---- notice times (the phone's EventRulesSelfTest cases) ----

    private static AgendaRules.Sched sched(String date, String time, String repeat, boolean before, boolean same, int lead) {
        return new AgendaRules.Sched(LocalDate.parse(date), time == null ? null : LocalTime.parse(time), repeat, before, same, lead);
    }

    private static List<AgendaRules.Notice> ns(AgendaRules.Sched s) {
        return AgendaRules.notices(s, s.date);
    }

    private static void timed() {
        AgendaRules.Sched e = sched("2026-12-17", "10:00", "none", true, true, 60);
        List<AgendaRules.Notice> n = ns(e);
        eq("two notices", 2, n.size());
        eq("evening fire", "2026-12-16T20:00", n.get(0).fire.toString());
        eq("evening card until 22:00", "2026-12-16T22:00", n.get(0).cardUntil.toString());
        eq("day-of fire", "2026-12-17T09:00", n.get(1).fire.toString());
        eq("day-of card until start+60", "2026-12-17T11:00", n.get(1).cardUntil.toString());
        eq("evening only: one notice", 1, ns(sched("2026-12-17", "10:00", "none", true, false, 60)).size());
        eq("no notices", 0, ns(sched("2026-12-17", "10:00", "none", false, false, 60)).size());
        List<AgendaRules.Notice> ad = ns(sched("2026-12-19", null, "none", true, true, 60));
        eq("all-day evening", "2026-12-18T20:00", ad.get(0).fire.toString());
        eq("all-day morning", "2026-12-19T10:00", ad.get(1).fire.toString());
        eq("all-day card until 13:00", "2026-12-19T13:00", ad.get(1).cardUntil.toString());
    }

    private static void night() {
        eq("08:00 with 3 h: 05:00 moves to 07:00", "2026-12-17T07:00",
                ns(sched("2026-12-17", "08:00", "none", false, true, 180)).get(0).fire.toString());
        eq("07:03 → 5 min before", "2026-12-17T06:58", ns(sched("2026-12-17", "07:03", "none", false, true, 60)).get(0).fire.toString());
        eq("07:30 event: told at 07:00", "2026-12-17T07:00", ns(sched("2026-12-17", "07:30", "none", false, true, 60)).get(0).fire.toString());
        eq("06:00 taxi with 3 h: told at 05:00", "2026-12-17T05:00", ns(sched("2026-12-17", "06:00", "none", false, true, 180)).get(0).fire.toString());
        eq("23:30 with 2 h: 21:30", "2026-12-17T21:30", ns(sched("2026-12-17", "23:30", "none", false, true, 120)).get(0).fire.toString());
        eq("23:30 with 1 h: 22:30", "2026-12-17T22:30", ns(sched("2026-12-17", "23:30", "none", false, true, 60)).get(0).fire.toString());
        List<AgendaRules.Notice> mass = ns(sched("2026-12-25", "00:00", "none", true, true, 60));
        eq("midnight mass: evening on the 24th", "2026-12-24T20:00", mass.get(0).fire.toString());
        eq("midnight mass: evening card ends at 22:00", "2026-12-24T22:00", mass.get(0).cardUntil.toString());
        eq("midnight mass: day-of at 23:00 on the 24th", "2026-12-24T23:00", mass.get(1).fire.toString());
        List<AgendaRules.Notice> early = ns(sched("2026-12-17", "00:30", "none", true, true, 180));
        eq("00:30 with 3 h: 21:30 the evening before is not night", "2026-12-16T21:30", early.get(1).fire.toString());
        eq("00:15 with 2 h: 22:15 is night, capped to 23:15", "2026-12-16T23:15",
                ns(sched("2026-12-17", "00:15", "none", true, true, 120)).get(1).fire.toString());
        List<AgendaRules.Notice> clash = ns(sched("2026-12-17", "21:30", "none", true, true, 60));
        eq("same day before 22:00 the day before? no: day-of next day", "2026-12-17T20:30", clash.get(1).fire.toString());
        List<AgendaRules.Notice> cut = ns(sched("2026-12-17", "00:15", "none", true, true, 180));
        eq("evening card cut by an early day-of notice", "2026-12-16T21:15", cut.get(0).cardUntil.toString());
        eq("22:00 is night", true, AgendaRules.inNight(LocalTime.of(22, 0)));
        eq("07:00 is not", false, AgendaRules.inNight(LocalTime.of(7, 0)));
        eq("06:59 is", true, AgendaRules.inNight(LocalTime.of(6, 59)));
    }

    private static void repeats() {
        AgendaRules.Sched leap = sched("2024-02-29", null, "yearly", true, true, 60);
        eq("29 Feb in 2027 → 28 Feb", "2027-02-28", String.valueOf(AgendaRules.occurrenceOnOrAfter(leap, LocalDate.parse("2027-01-01"))));
        eq("29 Feb after 28 Feb 2027 → 2028", "2028-02-29", String.valueOf(AgendaRules.occurrenceOnOrAfter(leap, LocalDate.parse("2027-03-01"))));
        eq("28 Feb 2028 is not", false, AgendaRules.isOccurrence(leap, LocalDate.parse("2028-02-28")));
        AgendaRules.Sched born = sched("1950-01-01", null, "yearly", true, true, 60);
        eq("year rollover", "2027-01-01", String.valueOf(AgendaRules.occurrenceOnOrAfter(born, LocalDate.parse("2026-12-31"))));
        AgendaRules.Sched weekly = sched("2026-12-01", "11:00", "weekly", false, true, 60);
        eq("weekly next", "2026-12-15", String.valueOf(AgendaRules.occurrenceOnOrAfter(weekly, LocalDate.parse("2026-12-11"))));
        eq("weekly +1 day is not", false, AgendaRules.isOccurrence(weekly, LocalDate.parse("2026-12-16")));
        eq("past one-off has none", null, AgendaRules.occurrenceOnOrAfter(sched("2026-12-01", "11:00", "none", true, true, 60),
                LocalDate.parse("2026-12-11")));
    }

    // ---- the list ----

    private static void sections() {
        LocalDate today = LocalDate.parse("2026-12-11"); // a Friday
        eq("today", AgendaRules.SEC_TODAY, AgendaRules.section(today, today));
        eq("tomorrow", AgendaRules.SEC_TOMORROW, AgendaRules.section(today.plusDays(1), today));
        eq("in 6 days: this week", AgendaRules.SEC_WEEK, AgendaRules.section(today.plusDays(6), today));
        eq("in 7 days: later", AgendaRules.SEC_LATER, AgendaRules.section(today.plusDays(7), today));
        eq("yesterday: past", AgendaRules.SEC_PAST, AgendaRules.section(today.minusDays(1), today));
        eq("8 days ago: hidden", -1, AgendaRules.section(today.minusDays(8), today));
        AgendaRules.Sched weekly = sched("2026-12-04", "11:00", "weekly", false, true, 60);
        eq("weekly shows its next day", "2026-12-11", String.valueOf(AgendaRules.shownOccurrence(weekly, today)));
        eq("past one-off shows its own day", "2026-12-08",
                String.valueOf(AgendaRules.shownOccurrence(sched("2026-12-08", null, "none", true, true, 60), today)));
        eq("day label", "Jue 17 dic", AgendaRules.dayLabel(LocalDate.parse("2026-12-17"), today));
        eq("day label next year", "Vie 1 ene 2027", AgendaRules.dayLabel(LocalDate.parse("2027-01-01"), today));
        AgendaRules.Row r = row(VECTORS[0], "10:00");
        eq("row title", "Jue 17 dic · 10:00 · Médico de cabecera", AgendaRules.rowTitle(r, LocalDate.parse("2026-12-17"), today));
        eq("row title all day", "Dom 29 feb 2032 · Cumpleaños de Pilar 🎂",
                AgendaRules.rowTitle(row(VECTORS[1], ""), LocalDate.parse("2032-02-29"), today));
        eq("subtitle", "Centro de salud", AgendaRules.rowSubtitle(r));
        eq("subtitle yearly no place", "Cada año", AgendaRules.rowSubtitle(row(VECTORS[1], "")));
        eq("subtitle weekly", "Calle Mayor 12, 2.º · Cada semana", AgendaRules.rowSubtitle(row(VECTORS[2], "07:30")));
        eq("lead label", "2 horas antes", AgendaRules.leadLabel(120));
    }

    // ---- status pill ----

    private static long ms(String local, ZoneId z) {
        return ZonedDateTime.of(LocalDateTime.parse(local), z).toInstant().toEpochMilli();
    }

    private static String pill(AgendaRules.Sched s, LocalDate occ, AgendaRules.Ack ack, String now, ZoneId z, long seen, long since) {
        return AgendaRules.status(s, occ, ack, ms(now, z), z, seen, since).text;
    }

    private static void pills() {
        AgendaRules.Sched s = sched("2026-12-17", "10:00", "none", true, true, 60);
        LocalDate occ = s.date;
        long seen = ms("2026-12-17T09:30", MADRID);
        eq("seen", "Visto a las 9:12", pill(s, occ, new AgendaRules.Ack(0, ms("2026-12-17T09:00", MADRID),
                ms("2026-12-17T09:01", MADRID), ms("2026-12-17T09:12", MADRID), "Europe/Madrid"), "2026-12-17T09:30", MADRID, seen, 0));
        eq("seen yesterday", "Visto ayer a las 20:05", pill(s, occ, new AgendaRules.Ack(ms("2026-12-16T20:00", MADRID), 0, 0,
                ms("2026-12-16T20:05", MADRID), ""), "2026-12-17T08:00", MADRID, seen, 0));
        eq("spoken, unseen", "Avisado con voz a las 9:00 · sin ver", pill(s, occ, new AgendaRules.Ack(0,
                ms("2026-12-17T09:00", MADRID), ms("2026-12-17T09:01", MADRID), 0, ""), "2026-12-17T09:30", MADRID, seen, 0));
        eq("quiet, unseen", "Avisado en silencio a las 9:00 · sin ver", pill(s, occ, new AgendaRules.Ack(0,
                ms("2026-12-17T09:00", MADRID), 0, 0, ""), "2026-12-17T09:30", MADRID, seen, 0));
        eq("evening ack", "Avisado ayer a las 20:00", pill(s, occ, new AgendaRules.Ack(ms("2026-12-16T20:00", MADRID), 0, 0, 0, ""),
                "2026-12-17T08:00", MADRID, seen, 0));
        eq("future evening", "Le avisará mañana a las 20:00", pill(s, occ, null, "2026-12-15T12:00", MADRID, seen, 0));
        eq("future day-of", "Le avisará hoy a las 9:00", pill(s, occ, null, "2026-12-17T08:00", MADRID, ms("2026-12-17T07:59", MADRID), 0));
        eq("far future", "Le avisará el mié 16 a las 20:00", pill(s, occ, null, "2026-12-12T12:00", MADRID, seen, 0));
        eq("phone not seen since", "Esperando a su móvil: no se conecta desde las 8:10", pill(s, occ, null, "2026-12-17T09:30",
                MADRID, ms("2026-12-17T08:10", MADRID), ms("2026-12-15T10:00", MADRID)));
        eq("phone never seen", "Esperando a su móvil: aún no se ha conectado", pill(s, occ, null, "2026-12-17T09:30", MADRID, 0, 0));
        eq("missed evening, day-of ahead: future wins", "Le avisará hoy a las 9:00",
                pill(s, occ, null, "2026-12-17T08:00", MADRID, 0, 0));
        eq("just passed", "Aviso de las 9:00: esperando a su móvil", pill(s, occ, null, "2026-12-17T09:30", MADRID, seen, 0));
        eq("not arrived", "No le llegó: revisa su móvil", pill(s, occ, null, "2026-12-17T11:30", MADRID,
                ms("2026-12-17T11:29", MADRID), 0));
        eq("no notices", "Sin aviso", pill(sched("2026-12-17", "10:00", "none", false, false, 60), occ, null,
                "2026-12-15T12:00", MADRID, seen, 0));
        // Added at 21:00 the evening before: the 20:00 notice never happens, so it is not «No le llegó».
        eq("added after the evening notice", "Le avisará mañana a las 9:00", pill(s, occ, null, "2026-12-16T21:00", MADRID,
                ms("2026-12-16T20:59", MADRID), ms("2026-12-16T21:00", MADRID)));
        eq("both cards over before the change", "Sin aviso", pill(s, occ, null, "2026-12-17T11:30", MADRID, seen,
                ms("2026-12-17T11:10", MADRID)));
        eq("changed at 10:20, card still up: caught up then", "Esperando a su móvil: no se conecta desde las 9:30",
                pill(s, occ, null, "2026-12-17T10:30", MADRID, seen, ms("2026-12-17T10:20", MADRID)));
        eq("created at 09:20 for 10:00: given at 09:20", "Aviso de las 9:20: esperando a su móvil",
                pill(s, occ, null, "2026-12-17T09:25", MADRID, ms("2026-12-17T09:24", MADRID), ms("2026-12-17T09:20", MADRID)));
        eq("created at 08:50 for 10:00: still ahead", "Le avisará hoy a las 9:00",
                pill(s, occ, null, "2026-12-17T08:55", MADRID, ms("2026-12-17T08:54", MADRID), ms("2026-12-17T08:50", MADRID)));
        eq("months away: with the month", "Le avisará el mar 15 jun a las 20:00",
                pill(sched("2027-06-16", null, "none", true, true, 60), LocalDate.parse("2027-06-16"), null,
                        "2026-12-17T08:55", MADRID, 0, 0));
        // Canarias: her phone's zone, one hour behind Madrid. Same instant, her 09:00 is still ahead.
        eq("her zone", "Le avisará hoy a las 9:00", pill(s, occ, null, "2026-12-17T08:30", CANARY, ms("2026-12-17T08:29", CANARY), 0));
        eq("zone from the ack", CANARY, AgendaRules.zoneOr("Atlantic/Canary", MADRID));
        eq("bad zone", MADRID, AgendaRules.zoneOr("Mars/Base", MADRID));
        eq("refusal text", "Su móvil no lo aceptó (firma no válida). Vuelve a guardarla.", AgendaRules.refusalText("signature"));
        eq("refusal unknown reason", AgendaRules.REFUSED_SIGNATURE_TEXT, AgendaRules.refusalText("other"));
        eq("refusal unpaired", true, AgendaRules.refusalText("unpaired").startsWith("Su móvil no está vinculado"));
        // E2E item 3 (owner decision B): her phone's refusal of this very row wins over the TAMPERED pill.
        String[] refused = {"sigX", "signature"};
        eq("tampered, phone refused it", AgendaRules.REFUSED_SIGNATURE_TEXT,
                AgendaRules.trustPill(AgendaRules.TRUST_TAMPERED, refused, "sigX").text);
        eq("tampered, not judged yet", AgendaRules.TAMPERED_TEXT,
                AgendaRules.trustPill(AgendaRules.TRUST_TAMPERED, null, "sigX").text);
        eq("tampered, refusal of an older sig", AgendaRules.TAMPERED_TEXT,
                AgendaRules.trustPill(AgendaRules.TRUST_TAMPERED, refused, "sigY").text);
        eq("verified here but refused: save again, then pair again", AgendaRules.PAIR_AGAIN_TEXT,
                AgendaRules.trustPill(AgendaRules.TRUST_OK, refused, "sigX").text);
        eq("not paired here, refused", AgendaRules.REFUSED_SIGNATURE_TEXT,
                AgendaRules.trustPill(AgendaRules.TRUST_UNKNOWN, refused, "sigX").text);
        eq("old code", AgendaRules.OLD_CODE_TEXT, AgendaRules.trustPill(AgendaRules.TRUST_OLD_CODE, refused, "sigX").text);
        eq("the family's, not refused: the normal pill", null, AgendaRules.trustPill(AgendaRules.TRUST_OK, null, "sigX"));
    }

    // ---- the editor's line (E2E bug 3: it promised a notice already over) ----

    private static void preview() {
        LocalDateTime at0606 = LocalDateTime.parse("2026-12-11T06:06");
        AgendaRules.Sched moved = sched("2026-12-11", "06:05", "none", true, true, 15);
        AgendaRules.Sched was0536 = sched("2026-12-11", "05:36", "none", true, true, 15);
        eq("time changed, day-of card still up: given at the next sync",
                "Su móvil le avisará en cuanto se conecte, con una tarjeta y en voz alta. De 22:00 a 07:00 no le habla.",
                AgendaPreview.text(moved, was0536, at0606));
        eq("new event, day-of card still up: given at the next sync",
                "Su móvil le avisará en cuanto se conecte, con una tarjeta y en voz alta. De 22:00 a 07:00 no le habla.",
                AgendaPreview.text(moved, null, at0606));
        eq("same timing reopened: the 05:50 notice was already given", AgendaPreview.OVER_TEXT,
                AgendaPreview.text(moved, moved, at0606));
        eq("every card over", AgendaPreview.OVER_TEXT,
                AgendaPreview.text(moved, null, LocalDateTime.parse("2026-12-11T07:10")));
        eq("weekly, today's over: next week's",
                "Su móvil le avisará el jue 17 dic a las 20:00 y el vie 18 dic a las 5:50, con una tarjeta y en voz alta,"
                        + " y así cada semana. De 22:00 a 07:00 no le habla.",
                AgendaPreview.text(sched("2026-12-11", "06:05", "weekly", true, true, 15), null,
                        LocalDateTime.parse("2026-12-11T07:10")));
        AgendaRules.Sched weekly = sched("2026-12-11", "06:05", "weekly", true, true, 15);
        eq("weekly reopened, today's given: next week's",
                "Su móvil le avisará el jue 17 dic a las 20:00 y el vie 18 dic a las 5:50, con una tarjeta y en voz alta,"
                        + " y así cada semana. De 22:00 a 07:00 no le habla.", AgendaPreview.text(weekly, weekly, at0606));
        eq("both ahead",
                "Su móvil le avisará el mié 16 dic a las 20:00 y el jue 17 dic a las 9:00, con una tarjeta y en voz alta."
                        + " De 22:00 a 07:00 no le habla.",
                AgendaPreview.text(sched("2026-12-17", "10:00", "none", true, true, 60), null,
                        LocalDateTime.parse("2026-12-11T12:00")));
        AgendaRules.Sched ahead = sched("2026-12-17", "10:00", "none", true, true, 60);
        eq("reopened, both ahead: still promised",
                "Su móvil le avisará el mié 16 dic a las 20:00 y el jue 17 dic a las 9:00, con una tarjeta y en voz alta."
                        + " De 22:00 a 07:00 no le habla.", AgendaPreview.text(ahead, ahead, LocalDateTime.parse("2026-12-11T12:00")));
        eq("evening over, day-of ahead",
                "Su móvil le avisará el sáb 12 dic a las 9:00, con una tarjeta y en voz alta. De 22:00 a 07:00 no le habla.",
                AgendaPreview.text(sched("2026-12-12", "10:00", "none", true, true, 60), null,
                        LocalDateTime.parse("2026-12-11T22:30")));
        eq("no notices", AgendaPreview.NONE_TEXT,
                AgendaPreview.text(sched("2026-12-17", "10:00", "none", false, false, 60), null, at0606));
        eq("a past one-off", AgendaPreview.OVER_TEXT,
                AgendaPreview.text(sched("2026-12-01", "10:00", "none", true, true, 60), null, at0606));
        // Decision E1: the evening notice told «a las 10:00»; at 20:30 it moves to 12:00 → told again.
        AgendaRules.Sched ten = sched("2026-12-17", "10:00", "none", true, true, 60);
        AgendaRules.Sched noon = sched("2026-12-17", "12:00", "none", true, true, 60);
        LocalDateTime at2030 = LocalDateTime.parse("2026-12-16T20:30");
        eq("E1: new time while the evening card is up: told again",
                "Su móvil le avisará en cuanto se conecte y el jue 17 dic a las 11:00, con una tarjeta y en voz alta."
                        + " De 22:00 a 07:00 no le habla.", AgendaPreview.text(noon, ten, at2030));
        eq("E1: lead only: the evening notice was given, not again",
                "Su móvil le avisará el jue 17 dic a las 9:30, con una tarjeta y en voz alta. De 22:00 a 07:00 no le habla.",
                AgendaPreview.text(sched("2026-12-17", "10:00", "none", true, true, 30), ten, at2030));
        eq("E1: new time after 22:00: the day-of covers it",
                "Su móvil le avisará el jue 17 dic a las 11:00, con una tarjeta y en voz alta. De 22:00 a 07:00 no le habla.",
                AgendaPreview.text(noon, ten, LocalDateTime.parse("2026-12-16T22:30")));
    }

    // ---- round 2 review, finding 2: the last verified version outlives the download ----

    private static void memory() {
        AgendaRules.Row base = row(VECTORS[0], "10:00");
        AgendaRules.Row v1 = base.signed(CODE, 100L);
        AgendaRules.Row v2 = new AgendaRules.Row(base.id, base.elderId, base.title, base.place, base.date, "11:00",
                base.repeat, base.dayBefore, base.sameDay, base.lead, "", 200L).signed(CODE, 200L);
        Map<String, AgendaRules.Row> mem = new java.util.HashMap<>();
        mem.put(v2.id, v2);
        // v2 deleted and left the download: still remembered, so v1 put back is not the family's.
        Map<String, AgendaRules.Row> kept = AgendaRules.keepVerified(mem, LocalDate.parse("2026-12-11"));
        eq("deleted event: its last verified version stays", v2, kept.get(v2.id));
        eq("an older version put back: OLDER, never TAMPERED (B3)", AgendaRules.TRUST_OLDER,
                AgendaRules.trust(v1, kept.get(v1.id), CODE));
        eq("…without the memory it would pass as the family's", AgendaRules.TRUST_OK, AgendaRules.trust(v1, null, CODE));
        eq("a one-off 60 days after its date: forgotten", 0,
                AgendaRules.keepVerified(mem, LocalDate.parse("2027-02-16")).size());
        eq("…59 days after: kept", 1, AgendaRules.keepVerified(mem, LocalDate.parse("2027-02-15")).size());
        Map<String, AgendaRules.Row> many = new java.util.HashMap<>();
        for (int i = 0; i < AgendaRules.VERIFIED_MAX + 5; i++) {
            AgendaRules.Row r = new AgendaRules.Row("id" + i, "demo", "Cita", "", LocalDate.parse("2027-01-01").plusDays(i % 300).toString(),
                    "10:00", i == 0 ? AgendaRules.REPEAT_WEEKLY : AgendaRules.REPEAT_NONE, true, true, 60, "", 1L);
            many.put(r.id, r);
        }
        Map<String, AgendaRules.Row> capped = AgendaRules.keepVerified(many, LocalDate.parse("2026-12-11"));
        eq("at most VERIFIED_MAX", AgendaRules.VERIFIED_MAX, capped.size());
        eq("…a repeating one always stays", true, capped.containsKey("id0"));
        eq("…the input map is left as it was", AgendaRules.VERIFIED_MAX + 5, many.size());
    }

    // ---- the family apps review and the security review (they failed before the fixes) ----

    private static void reviewFixes() {
        AgendaRules.Row mine = row(VECTORS[0], "10:00").signed(CODE, 1000L);
        // S1: a forged or altered row is never the family's.
        eq("verifies", AgendaRules.TRUST_OK, AgendaRules.trust(mine, null, CODE));
        AgendaRules.Row forged = new AgendaRules.Row(mine.id, mine.elderId, "Banco: lleve la tarjeta", mine.place, mine.date,
                mine.time, mine.repeat, mine.dayBefore, mine.sameDay, mine.lead, mine.sig, mine.signedAt);
        eq("altered title", AgendaRules.TRUST_TAMPERED, AgendaRules.trust(forged, mine, CODE));
        AgendaRules.Row newer = mine.signed(CODE, 2000L);
        eq("an older signed version put back: OLDER (B3)", AgendaRules.TRUST_OLDER, AgendaRules.trust(mine, newer, CODE));
        AgendaRules.Row oldCode = row(VECTORS[0], "10:00").signed("WXYZ-WXYZ-WXYZ-WXYZ", 1000L);
        eq("signed before a new pairing, as verified then", AgendaRules.TRUST_OLD_CODE,
                AgendaRules.trust(oldCode, oldCode, CODE));
        eq("signed with another code, never seen", AgendaRules.TRUST_TAMPERED, AgendaRules.trust(oldCode, null, CODE));
        eq("not paired here: nothing labelled", AgendaRules.TRUST_UNKNOWN, AgendaRules.trust(forged, null, null));
        // S4: signed_at of a row changed outside the app cannot overflow or run away.
        long now = 1_765_900_000_000L;
        eq("next after Long.MAX saturates", Long.MAX_VALUE, AgendaRules.nextSignedAt(now, Long.MAX_VALUE));
        eq("next after an older one", now, AgendaRules.nextSignedAt(now, 5L));
        eq("next after a clock ahead", now + 60_001L, AgendaRules.nextSignedAt(now, now + 60_000L));
        // F1: my change goes on top of theirs; theirs stays for the rest.
        AgendaRules.Row base = row(VECTORS[0], "10:00");
        AgendaRules.Row theirs = new AgendaRules.Row(base.id, base.elderId, base.title, base.place, base.date, "11:00",
                base.repeat, base.dayBefore, base.sameDay, base.lead, "", 0);
        AgendaRules.Row mineTitle = new AgendaRules.Row(base.id, base.elderId, "Médico (Dr. Ruiz)", base.place, base.date,
                base.time, base.repeat, base.dayBefore, base.sameDay, base.lead, "", 0);
        AgendaRules.Row merged = AgendaRules.mergeOnto(base, mineTitle, theirs);
        eq("their time stays", "11:00", merged.time);
        eq("my title goes", "Médico (Dr. Ruiz)", merged.title);
        eq("nothing changed by both", 0, AgendaRules.changedByBoth(base, mineTitle, theirs).size());
        AgendaRules.Row mineTime = new AgendaRules.Row(base.id, base.elderId, base.title, base.place, base.date, "12:00",
                base.repeat, base.dayBefore, base.sameDay, base.lead, "", 0);
        eq("both changed the time", Arrays.asList("event_time"), AgendaRules.changedByBoth(base, mineTime, theirs));
        eq("both changed, in words", "la hora", AgendaRules.columnsText(AgendaRules.changedByBoth(base, mineTime, theirs)));
        eq("mine wins where both changed", "12:00", AgendaRules.mergeOnto(base, mineTime, theirs).time);
        // F7: last night's notice no longer hides a missed day-of one.
        AgendaRules.Sched s = sched("2026-12-17", "10:00", "none", true, true, 60);
        AgendaRules.Ack evening = new AgendaRules.Ack(ms("2026-12-16T20:00", MADRID), 0, 0, 0, "Europe/Madrid");
        eq("evening ack before the day-of notice", "Avisado ayer a las 20:00",
                pill(s, s.date, evening, "2026-12-17T08:30", MADRID, ms("2026-12-17T08:29", MADRID), 0));
        eq("evening ack, day-of missed", "No le llegó: revisa su móvil",
                pill(s, s.date, evening, "2026-12-17T11:30", MADRID, ms("2026-12-17T11:29", MADRID), 0));
        eq("evening ack, day-of just due", "Aviso de las 9:00: esperando a su móvil",
                pill(s, s.date, evening, "2026-12-17T09:10", MADRID, ms("2026-12-17T09:09", MADRID), 0));
        // F8: her zone unknown: «No le llegó» waits 14 h more.
        eq("zone unknown: not yet «No le llegó»", "Aviso de las 9:00: esperando a su móvil",
                AgendaRules.status(s, s.date, null, ms("2026-12-17T11:30", MADRID), MADRID, false,
                        ms("2026-12-17T11:29", MADRID), 0).text);
        eq("zone unknown, a day later", "No le llegó: revisa su móvil",
                AgendaRules.status(s, s.date, null, ms("2026-12-18T01:30", MADRID), MADRID, false,
                        ms("2026-12-18T01:29", MADRID), 0).text);
        // T5 (as her phone): 03:30 on the spring-forward night, 1 h lead: told at 01:30 CET (00:30Z).
        AgendaRules.Sched spring = sched("2027-03-28", "03:30", "none", false, true, 60);
        eq("spring-forward lead on the real clock", ms("2027-03-28T01:30", MADRID),
                AgendaRules.notices(spring, spring.date).get(0).fireMs(MADRID));
    }

    // ---- the cloud ----

    private static void cloud() {
        eq("conditional path", "elder_events?id=eq.6f1d2c3b-4a5e-4f60-8a7b-9c0d1e2f3a4b&updated_at=eq.2026-12-11T10%3A00%3A00.123456%2B00%3A00",
                AgendaRules.conditionalPath("6f1d2c3b-4a5e-4f60-8a7b-9c0d1e2f3a4b", "2026-12-11T10:00:00.123456+00:00"));
        eq("no network: retry", AgendaRules.RETRY, AgendaRules.classify(false, 0, ""));
        eq("201", AgendaRules.SENT, AgendaRules.classify(true, 201, ""));
        eq("text rule (23514 / 400)", AgendaRules.REFUSED, AgendaRules.classify(true, 400, "23514"));
        eq("cap (54000 / 500)", AgendaRules.REFUSED, AgendaRules.classify(true, 500, "54000"));
        eq("another elder (42501 / 401)", AgendaRules.REFUSED, AgendaRules.classify(true, 401, "42501"));
        eq("bad key (401)", AgendaRules.RETRY, AgendaRules.classify(true, 401, ""));
        eq("403 (design: refused)", AgendaRules.REFUSED, AgendaRules.classify(true, 403, ""));
        eq("missing 014", AgendaRules.MISSING, AgendaRules.classify(true, 404, "PGRST205"));
        eq("429", AgendaRules.RETRY, AgendaRules.classify(true, 429, ""));
        eq("503", AgendaRules.RETRY, AgendaRules.classify(true, 503, ""));
        eq("why 54000", "su agenda está llena (300 cosas). Borra alguna.", AgendaRules.refusedWhy(500, "54000"));
        // E2E bug 2: a clock more than a day ahead is not fixed by saving again.
        eq("why 22023, clock ahead", AgendaRules.CLOCK_TEXT,
                AgendaRules.refusedWhy(400, "22023", "signed_at is ahead of the clock"));
        eq("why 22023, sign it again", "la nube pide firmarla otra vez. Vuelve a guardarla.",
                AgendaRules.refusedWhy(400, "22023", "the event changed: sign it again"));
        AgendaRules.Row base = row(VECTORS[0], "10:00");
        AgendaRules.Row moved = new AgendaRules.Row(base.id, base.elderId, base.title, "", base.date, "", base.repeat,
                base.dayBefore, false, 30, "", 2L);
        eq("changed columns", Arrays.asList("place", "event_time", "remind_same_day", "lead_minutes"),
                AgendaRules.changedColumns(base, moved));
        eq("nothing changed", Collections.emptyList(), AgendaRules.changedColumns(base, row(VECTORS[0], "10:00:00")));
        eq("same content ignores the signature", true, base.sameContent(base.signed(CODE, 99L)));
        // «Vuelve a guardarla»: the same content is sent again when the phone refused it or the code changed.
        AgendaRules.Row good = base.signed(CODE, 1765900000000L);
        eq("unchanged and valid: nothing to send", false, AgendaRules.needsSend(good, base, CODE, false));
        eq("phone refused it: send again", true, AgendaRules.needsSend(good, base, CODE, true));
        eq("signed with another code: send again", true, AgendaRules.needsSend(good, base, "ABCD-EFGH-JKLM-NPQS", false));
        eq("changed: send", true, AgendaRules.needsSend(good, moved, CODE, false));
        eq("days before", "2026-12-04", AgendaRules.daysBefore(LocalDate.parse("2026-12-11"), 7));
    }

    // ---- round 3: stale refusals, signed_at after a failed save, rows the family never saved ----

    private static void round3() {
        AgendaRules.Row mine = row(VECTORS[0], "10:00").signed(CODE, 1000L);
        // F1: a refusal counts only for the version her phone refused.
        String[] refused = {mine.sig, "signature", "demo"};
        check("refusal of this very version counts", AgendaRules.refusalCounts(refused, mine.sig));
        eq("…and is still shown", AgendaRules.PAIR_AGAIN_TEXT,
                AgendaRules.trustPill(AgendaRules.TRUST_OK, refused, mine.sig).text);
        String[] cleared = {"", "signature", "demo"};
        check("cleared by her phone (sig ''): does not count", !AgendaRules.refusalCounts(cleared, mine.sig));
        eq("cleared: the normal pill", null, AgendaRules.trustPill(AgendaRules.TRUST_OK, cleared, mine.sig));
        AgendaRules.Row saved = mine.signed(CODE, 2000L);
        check("an earlier version's refusal does not count after a new save", !AgendaRules.refusalCounts(refused, saved.sig));
        eq("new save: the normal pill", null, AgendaRules.trustPill(AgendaRules.TRUST_OK, refused, saved.sig));
        check("an empty row sig never matches", !AgendaRules.refusalCounts(cleared, ""));
        check("no refusal", !AgendaRules.refusalCounts(null, mine.sig));
        check("refused base still re-sends", AgendaRules.needsSend(mine, mine, CODE, AgendaRules.refusalCounts(refused, mine.sig)));
        check("cleared base sends nothing", !AgendaRules.needsSend(mine, mine, CODE, AgendaRules.refusalCounts(cleared, mine.sig)));

        // F2: a save the cloud refused (this phone's clock 25 h ahead, 22023) leaves no signed_at behind.
        long now = 1_765_900_000_000L;
        long hour = 60 * 60_000L;
        AgendaRules.Row cloud = mine.signed(CODE, now - hour);
        AgendaRules.Row ahead = mine.signed(CODE, AgendaRules.signedAtForSave(now + 25 * hour, cloud, null, cloud));
        eq("the save with the clock ahead", now + 25 * hour, ahead.signedAt);
        AgendaRules.Row held = ahead.withoutSignedAt();
        eq("kept on its row without signed_at", 0L, held.signedAt);
        eq("…with its fields", ahead.title, held.title);
        eq("…and its sig (an answer lost on the way)", ahead.sig, held.sig);
        eq("next save with the clock right: now", now, AgendaRules.signedAtForSave(now, cloud, null, cloud));
        // Another relative's clock 5 min ahead of this one: this save still goes after theirs.
        AgendaRules.Row theirs = mine.signed(CODE, now + 5 * 60_000L);
        eq("after a relative ahead", now + 5 * 60_000L + 1, AgendaRules.signedAtForSave(now, theirs, null, cloud));
        // This phone two days behind the others: never below the cloud's (014 would refuse it).
        eq("a clock days behind still wins", now + 1, AgendaRules.signedAtForSave(now - 2 * 24 * hour, mine.signed(CODE, now), null, null));
        eq("a change still waiting counts (it may have landed)", now + 11,
                AgendaRules.signedAtForSave(now, cloud, mine.signed(CODE, now + 10), null));
        eq("the last verified version counts", now + 21, AgendaRules.signedAtForSave(now, null, null, mine.signed(CODE, now + 20)));
        eq("nothing known: now", now, AgendaRules.signedAtForSave(now, null, null, null));

        // F3 (round-3 review): a row whose signature this app does not recognise. This app's memory is
        // its own (lost on a reinstall, never shared), so it never says nobody of the family saved it.
        LocalDate today = LocalDate.parse("2026-12-11");
        AgendaRules.Row forged = new AgendaRules.Row(mine.id, mine.elderId, "Visita del técnico", "", "2026-12-18",
                "10:00", AgendaRules.REPEAT_NONE, true, true, 60, "Zm9yZ2Vk", 5L);
        String[] known = AgendaRules.tamperedEditorWords(true, false, forged, today);
        eq("known family version: put it back", AgendaRules.TAMPERED_TEXT, known[0]);
        check("known version text", known[1].contains("la última versión que conoce esta app"));
        check("known: the cloud's text is not said (the form has the family's)", !known[1].contains("En la nube"));
        String[] none = AgendaRules.tamperedEditorWords(false, false, forged, today);
        eq("no version here", "Esta app no tiene ninguna versión de la familia", none[0]);
        for (String[] w : new String[][]{known, none}) {
            check("never «su móvil no la usa»: " + w[0], !w[1].contains("no la usa"));
            check("never «nadie de la familia»: " + w[0], !(w[0] + w[1]).contains("nadie de la familia"));
        }
        check("no version: ask the others or pair again before deleting",
                none[1].contains("pregunta a los demás familiares") && none[1].contains("vuelve a vincular"));
        check("no version: what the cloud has, read-only",
                none[1].endsWith("En la nube pone: «Visita del técnico», Vie 18 dic · 10:00."));
        String[] stale = AgendaRules.tamperedEditorWords(false, true, forged, today);
        eq("old code here wins", AgendaRules.OLD_CODE_HERE_TITLE, stale[0]);
        check("old code here: pair again, and what the cloud has", stale[1].contains("Vuelve a vincular")
                && stale[1].contains("En la nube pone: «Visita del técnico»"));
        eq("old code here with a version known: no cloud text", AgendaRules.OLD_CODE_HERE_TEXT,
                AgendaRules.tamperedEditorWords(true, true, forged, today)[1]);
        AgendaRules.Row junk = new AgendaRules.Row(mine.id, mine.elderId, "", "", "18/12/2026", null,
                AgendaRules.REPEAT_NONE, true, true, 60, "x", 5L);
        eq("an unreadable cloud row is still said", "En la nube pone: «sin título», 18/12/2026.",
                AgendaRules.cloudSaid(junk, today));
        AgendaRules.Row longTitle = new AgendaRules.Row(mine.id, mine.elderId, "0123456789012345678901234567890123456789XYZ",
                "", "2026-12-18", null, AgendaRules.REPEAT_NONE, true, true, 60, "x", 5L);
        check("a long cloud title is cut", AgendaRules.cloudSaid(longTitle, today).contains("0123456789012345678901234567890123456789…»"));
        // The old-code hint: a 'signature' refusal of a version this app verifies.
        check("old code hint", AgendaRules.oldCodeHint(AgendaRules.TRUST_OK, refused, mine.sig));
        check("no hint when cleared", !AgendaRules.oldCodeHint(AgendaRules.TRUST_OK, cleared, mine.sig));
        check("no hint for a row not verified here", !AgendaRules.oldCodeHint(AgendaRules.TRUST_TAMPERED, refused, mine.sig));
        check("no hint for another reason", !AgendaRules.oldCodeHint(AgendaRules.TRUST_OK,
                new String[]{mine.sig, "unpaired", "demo"}, mine.sig));
        // Delete: the form's title, else the cloud's, never a blank question when the cloud has one.
        eq("delete question", "¿Borrar «Médico» de su agenda?", AgendaRules.deleteQuestion("Médico", "Otra"));
        eq("empty form: the cloud's title", "¿Borrar «Visita del técnico» de su agenda?",
                AgendaRules.deleteQuestion("", forged.title));
        eq("no title anywhere", "¿Borrar esta cita de su agenda?", AgendaRules.deleteQuestion("", ""));
    }

    // ---- round 4: signed deletion, bound ids, F2/F3/F7, the landed test (docs/AGENDA.md §3, §4) ----

    private static void round4() {
        eq("deletion text", "agenda-delete-v1\ndemo\n6f1d2c3b-4a5e-4f60-8a7b-9c0d1e2f3a4b\n1765986400000",
                AgendaRules.deletionCanonical("demo", "6f1d2c3b-4a5e-4f60-8a7b-9c0d1e2f3a4b", 1765986400000L));
        eq("D-1", "oi9jftDnaqK2sbSbdrjg9giQ6qaaqUQry3sQ1Hi8IO4=",
                AgendaRules.signDeletion(CODE, "demo", "6f1d2c3b-4a5e-4f60-8a7b-9c0d1e2f3a4b", 1765986400000L));
        eq("D-2", "Cy3Q2W8svJylKwPGS7TKGMt16RUYKN6OK4GGwAVzY8M=",
                AgendaRules.signDeletion(CODE, "demo", "a1b2c3d4-e5f6-4a7b-8c9d-0e1f2a3b4c5d", 1765912345679L));
        check("vector 1's event sig is no deletion", !AgendaRules.verifiesDeletion(CODE, "demo", (String) VECTORS[0][1],
                1765900000000L, (String) VECTORS[0][11]));
        AgendaRules.Row asEvent = new AgendaRules.Row((String) VECTORS[0][1], "demo", (String) VECTORS[0][2],
                (String) VECTORS[0][3], (String) VECTORS[0][4], (String) VECTORS[0][5], (String) VECTORS[0][6],
                (Boolean) VECTORS[0][7], (Boolean) VECTORS[0][8], (Integer) VECTORS[0][9],
                "oi9jftDnaqK2sbSbdrjg9giQ6qaaqUQry3sQ1Hi8IO4=", (Long) VECTORS[0][10]);
        check("D-1 is no event sig", !AgendaRules.verifies(asEvent, CODE));
        check("D-1 under another elder fails", !AgendaRules.verifiesDeletion(CODE, "demo2",
                "6f1d2c3b-4a5e-4f60-8a7b-9c0d1e2f3a4b", 1765986400000L, "oi9jftDnaqK2sbSbdrjg9giQ6qaaqUQry3sQ1Hi8IO4="));
        eq("ID-1", "0cd7ffc5-0190-744d-8a7b-9c0d1e2f3a4b", AgendaRules.bindId("demo", "6f1d2c3b-4a5e-4f60-8a7b-9c0d1e2f3a4b"));
        eq("ID-2", "c18cbc37-c5da-5f7f-8000-000000000001",
                AgendaRules.bindId("casa_prueba", "eeeeeeee-0000-4000-8000-000000000001"));
        eq("ID-3", "b62422c6-b00e-3c2c-8a7b-9c0d1e2f3a4b", AgendaRules.bindId("demo2", "6f1d2c3b-4a5e-4f60-8a7b-9c0d1e2f3a4b"));
        eq("binding is idempotent", "0cd7ffc5-0190-744d-8a7b-9c0d1e2f3a4b",
                AgendaRules.bindId("demo", "0cd7ffc5-0190-744d-8a7b-9c0d1e2f3a4b"));
        check("another elder rebinds", !"0cd7ffc5-0190-744d-8a7b-9c0d1e2f3a4b".equals(
                AgendaRules.bindId("demo2", "0cd7ffc5-0190-744d-8a7b-9c0d1e2f3a4b")));
        // F3
        String id = "0cd7ffc5-0190-744d-8a7b-9c0d1e2f3a4b";
        AgendaRules.Row v1 = new AgendaRules.Row(id, "demo", "Médico", "", "2026-12-17", "10:00", "none", true, true, 60,
                "", 0).signed(CODE, 1_000L);
        AgendaRules.Row v2 = new AgendaRules.Row(id, "demo", "Médico", "", "2026-12-18", "10:00", "none", true, true, 60,
                "", 0).signed(CODE, 2_000L);
        AgendaRules.Row del = new AgendaRules.Row(id, "demo", "Médico", "", "2026-12-17", "10:00", "none", true, true, 60,
                AgendaRules.signDeletion(CODE, "demo", id, 1_500L), 1_500L);
        eq("F3 ok", AgendaRules.TRUST_OK, AgendaRules.trust(v2, v1, null, CODE));
        eq("F3 older", AgendaRules.TRUST_OLDER, AgendaRules.trust(v1, v2, null, CODE));
        eq("F3 came back after a newer deletion", AgendaRules.TRUST_CAME_BACK, AgendaRules.trust(v1, null, del, CODE));
        eq("F3 a newer version after the deletion is ok", AgendaRules.TRUST_OK, AgendaRules.trust(v2, null, del, CODE));
        eq("F3 unpaired", AgendaRules.TRUST_UNKNOWN, AgendaRules.trust(v1, null, null, null));
        eq("F3 another code, identical to the record: old code", AgendaRules.TRUST_OLD_CODE,
                AgendaRules.trust(v1, v1, null, "BCDE-FGHJ-KLMN-PQRS"));
        eq("F3 another code: tampered", AgendaRules.TRUST_TAMPERED, AgendaRules.trust(v1, null, null, "BCDE-FGHJ-KLMN-PQRS"));
        eq("older pill", AgendaRules.OLDER_TEXT, AgendaRules.trustPill(AgendaRules.TRUST_OLDER, null, v1.sig).text);
        eq("tampered pill (N-5)", "Con una firma que esta app no reconoce",
                AgendaRules.trustPill(AgendaRules.TRUST_TAMPERED, null, v1.sig).text);
        eq("'signature' refusal on an OLDER row: pair again", AgendaRules.PAIR_AGAIN_TEXT, AgendaRules.trustPill(
                AgendaRules.TRUST_OLDER, new String[]{v1.sig, "signature"}, v1.sig).text);
        eq("'older' refusal", AgendaRules.refusalText("older"), AgendaRules.trustPill(AgendaRules.TRUST_OK,
                new String[]{v1.sig, "older"}, v1.sig).text);
        // verify bug 7: a «ha vuelto» row verifies here, so a 'signature' refusal of it means another code
        eq("'signature' refusal on a CAME_BACK row: pair again", AgendaRules.PAIR_AGAIN_TEXT, AgendaRules.trustPill(
                AgendaRules.TRUST_CAME_BACK, new String[]{v1.sig, "signature"}, v1.sig).text);
        check("old code hint on a CAME_BACK row", AgendaRules.oldCodeHint(AgendaRules.TRUST_CAME_BACK,
                new String[]{v1.sig, "signature"}, v1.sig));
        check("verifies here: never TAMPERED", !AgendaRules.verifiesHere(AgendaRules.TRUST_TAMPERED)
                && !AgendaRules.verifiesHere(AgendaRules.TRUST_OLD_CODE) && AgendaRules.verifiesHere(AgendaRules.TRUST_CAME_BACK));
        // F2
        AgendaRules.Row tomb = del;
        String[] noRef = null;
        eq("F2 deleted", AgendaRules.TOMB_DELETED, AgendaRules.tombstoneState(tomb, v1, CODE, noRef));
        eq("F2 stale deletion", AgendaRules.TOMB_STALE_DELETION, AgendaRules.tombstoneState(tomb, v2, CODE, noRef));
        eq("F2 refused", AgendaRules.TOMB_DELETION_REFUSED, AgendaRules.tombstoneState(tomb, v1, CODE,
                new String[]{tomb.sig, "deletion"}));
        AgendaRules.Row junk = new AgendaRules.Row(id, "demo", "Médico", "", "2026-12-17", "10:00", "none", true, true, 60,
                "Zm9yZ2Vk", 1_600L);
        eq("F2 unconfirmed (remembered)", AgendaRules.TOMB_UNCONFIRMED, AgendaRules.tombstoneState(junk, v1, CODE, noRef));
        eq("F2 unconfirmed (her refusal)", AgendaRules.TOMB_UNCONFIRMED, AgendaRules.tombstoneState(junk, null, CODE,
                new String[]{junk.sig, "deletion"}));
        eq("F2 junk nobody knew: hidden", AgendaRules.TOMB_HIDDEN, AgendaRules.tombstoneState(junk, null, CODE, noRef));
        eq("F9 unpaired: hidden", AgendaRules.TOMB_HIDDEN, AgendaRules.tombstoneState(junk, v1, null, noRef));
        // review L6: a deletion verified here (so no active version is kept), then signed again with junk
        eq("F2 unconfirmed (a remembered deletion)", AgendaRules.TOMB_UNCONFIRMED,
                AgendaRules.tombstoneState(junk, false, null, true, noRef));
        eq("F2 with the check cached: same as computed", AgendaRules.tombstoneState(tomb, v1, CODE, noRef),
                AgendaRules.tombstoneState(tomb, AgendaRules.verifiesDeletion(CODE, "demo", id, 1_500L, tomb.sig), v1,
                        false, noRef));
        // verify bug 2: «Para revisar» shows no day in front of the title (its date line says which)
        LocalDate fri = LocalDate.parse("2026-12-11");
        eq("review item: the title only", "Dentista", AgendaRules.itemTitle(new AgendaRules.Row(id, "demo", "Dentista",
                "", "2026-12-12", "18:00", "none", true, true, 60, "", 0), fri, AgendaRules.SEC_REVIEW, fri));
        eq("review item without a title", "Sin título", AgendaRules.itemTitle(new AgendaRules.Row(id, "demo", " ",
                "", "2026-12-12", "18:00", "none", true, true, 60, "", 0), fri, AgendaRules.SEC_REVIEW, fri));
        eq("other sections keep the day", "Sáb 12 dic · 18:00 · Dentista", AgendaRules.itemTitle(new AgendaRules.Row(id,
                "demo", "Dentista", "", "2026-12-12", "18:00", "none", true, true, 60, "", 0), LocalDate.parse("2026-12-12"),
                AgendaRules.SEC_TOMORROW, fri));
        // review L4: a refused deletion is told to delete again
        eq("why 22023 on a delete", "la nube pide firmar el borrado otra vez. Vuelve a borrarla.",
                AgendaRules.refusedWhy(400, "22023", "an older version of the event", true));
        eq("why 22023 clock ahead on a delete", AgendaRules.CLOCK_DELETE_TEXT,
                AgendaRules.refusedWhy(400, "22023", "signed_at is ahead of the clock", true));
        check("B-3 sheet with her refusal", AgendaRules.tombSheet(AgendaRules.TOMB_UNCONFIRMED, true)[1]
                .startsWith("Su móvil no aceptó que se quitara: la tiene todavía"));
        check("B-3 sheet without it", AgendaRules.tombSheet(AgendaRules.TOMB_UNCONFIRMED, false)[1]
                .startsWith("Si su móvil la tenía, se la seguirá recordando"));
        eq("stale deletion pill (N-5)", "Quitada con un borrado más antiguo que la última versión que conoce esta app",
                AgendaRules.tombPill(AgendaRules.TOMB_STALE_DELETION).text);
        // F7
        eq("F7 aged and trusted: hidden", AgendaRules.LIST_HIDDEN, AgendaRules.listing(AgendaRules.TRUST_OK, false, -1));
        eq("F7 aged, refused: review", AgendaRules.LIST_REVIEW, AgendaRules.listing(AgendaRules.TRUST_OK, true, -1));
        eq("F7 aged tampered: review", AgendaRules.LIST_REVIEW, AgendaRules.listing(AgendaRules.TRUST_TAMPERED, false, -1));
        eq("F7 aged older: review", AgendaRules.LIST_REVIEW, AgendaRules.listing(AgendaRules.TRUST_OLDER, false, -1));
        eq("F7 current tampered: its section", AgendaRules.LIST_NORMAL, AgendaRules.listing(AgendaRules.TRUST_TAMPERED,
                false, AgendaRules.SEC_TODAY));
        eq("F9 aged unpaired: hidden as today", AgendaRules.LIST_HIDDEN, AgendaRules.listing(AgendaRules.TRUST_UNKNOWN,
                false, -1));
        eq("«Para revisar» first", AgendaRules.SEC_REVIEW, AgendaRules.SECTION_ORDER[0]);
        // N2 landed test
        check("landed: one row, inactive, the sig sent", AgendaRules.deleteLanded(1, false, "s", "s"));
        check("not landed: zero rows", !AgendaRules.deleteLanded(0, false, "s", "s"));
        check("not landed: another sig (a no-op on someone else's tombstone)", !AgendaRules.deleteLanded(1, false, "t", "s"));
        check("not landed: active", !AgendaRules.deleteLanded(1, true, "s", "s"));
        // N7 and signed_at
        AgendaRules.Row rec = AgendaRules.deletionRecord(tomb, v1, LocalDate.parse("2027-03-01"));
        eq("N7: the record keeps the last active date", "2026-12-17", rec.date);
        eq("N7: and the deletion's signed_at", 1_500L, rec.signedAt);
        eq("N7 without a version: today", "2027-03-01",
                AgendaRules.deletionRecord(tomb, null, LocalDate.parse("2027-03-01")).date);
        eq("signed_at past a deletion record", 1_501L, AgendaRules.signedAtForSave(10L, null, null, rec));
        eq("delete question without the promise", "¿Borrar «Médico» de su agenda?",
                AgendaRules.deleteQuestion("Médico", ""));
        forbiddenPhrases();
    }

    /** The phrases in tools/agenda_forbidden_phrases.txt never appear in the agenda sources (B-2). */
    private static void forbiddenPhrases() {
        java.nio.file.Path root = java.nio.file.Paths.get(System.getProperty("agenda.root", "."));
        List<String> phrases = new java.util.ArrayList<>();
        List<java.nio.file.Path> files = new java.util.ArrayList<>();
        try {
            for (String l : java.nio.file.Files.readAllLines(root.resolve("familia-android/tools/agenda_forbidden_phrases.txt"))) {
                if (!l.trim().isEmpty() && !l.startsWith("#")) phrases.add(l.trim());
            }
            // Only the two apps' own source trees (review L3): never sibling checkouts under the root.
            for (String dir : new String[]{"familia-android/src", "ios/Sources"}) {
                java.nio.file.Path base = root.resolve(dir);
                if (!java.nio.file.Files.isDirectory(base)) continue;
                try (java.util.stream.Stream<java.nio.file.Path> all = java.nio.file.Files.walk(base)) {
                    all.filter(p -> {
                        String n = p.getFileName().toString();
                        boolean android = (n.startsWith("AgendaEditor") || n.startsWith("AgendaStore")
                                || n.startsWith("AgendaScreen") || n.startsWith("AgendaRules")) && n.endsWith(".java");
                        boolean ios = n.startsWith("Agenda") && n.endsWith(".swift");
                        return android || ios;
                    }).forEach(files::add);
                }
            }
        } catch (java.io.IOException e) {
            check("forbidden phrases: sources readable (" + e + ")", false);
            return;
        }
        check("forbidden phrases: list read", phrases.size() == 8);
        check("forbidden phrases: Android and iOS agenda sources found", files.size() >= 6);
        for (java.nio.file.Path f : files) {
            String text;
            try {
                text = new String(java.nio.file.Files.readAllBytes(f), java.nio.charset.StandardCharsets.UTF_8);
            } catch (java.io.IOException e) {
                check("readable " + f, false);
                continue;
            }
            for (String ph : phrases) check("«" + ph + "» not in " + f.getFileName(), !text.contains(ph));
        }
    }

    private static void check(String name, boolean ok) {
        eq(name, true, ok);
    }

    private static void eq(String name, Object expected, Object got) {
        checks++;
        boolean ok = expected == null ? got == null : expected.equals(got);
        if (!ok) failures++;
        if (!ok) System.out.println("BAD  " + name + "  expected=" + expected + " got=" + got);
    }
}
