package org.abueloos.os;

import java.time.LocalDate;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * JVM self-test of PREGUNTAR's pure classes: AskSafetyRules (family alerts), AskIntents
 * (what was asked), AskSayings (spoken time and dates), AskRss (headlines) and AskForecast (sky).
 *
 *   bash tools/ask_selftest.sh   (from the app folder, next to build.sh)
 *
 * Exit code 0 = every check passed.
 */
public final class AskSelfTest {
    private AskSelfTest() {}

    private static int failures;
    private static int checks;

    public static void main(String[] args) {
        safetyRules();
        intents();
        fillers();
        sayings();
        rss();
        forecast();
        System.out.println(checks + " checks, " + failures + " failed");
        if (failures > 0) System.exit(1);
    }

    // ---- AskSafetyRules: same phrases as the server's free safety rules ----

    private static void safetyRules() {
        hit("fall, cannot get up", "Me he caído y no me puedo levantar", "caida", true);
        hit("cannot get up (reflexive)", "no puedo levantarme del suelo", "caida", true);
        hit("cannot stand up", "No puedo ponerme de pie", "caida", true);
        hit("chest pain", "tengo dolor en el pecho", "salud", true);
        hit("chest hurts a lot", "me duele mucho el pecho", "salud", true);
        hit("cannot breathe", "no puedo respirar", "salud", true);
        hit("call an ambulance", "llámame a una ambulancia", "salud", true);
        hit("call 112", "llama al 112", "salud", true);
        hit("fell", "me he caído en el pasillo", "caida", false);
        hit("fell (short form)", "Me caí", "caida", false);
        hit("on the floor", "me he ido al suelo", "caida", false);
        hit("feels ill", "me encuentro mal", "salud", false);
        hit("dizzy", "estoy mareada", "salud", false);
        hit("lost", "me he perdido", "perdido", false);
        hit("does not know where", "no sé dónde estoy", "perdido", false);
        hit("asked for a code", "me piden el código que me ha llegado por mensaje", "estafa", false);
        hit("asked for money", "me ha pedido que le haga un bizum", "estafa", false);
        hit("says it is the bank", "dicen que son del banco", "estafa", false);
        hit("extra spaces", "  me   he    caído  ", "caida", false);
        hit("upper case and accents", "ME HE CAÍDO", "caida", false);
        hit("serious rule wins", "me he caído, no puedo levantarme", "caida", true);
        none("blind, not a fall", "no puedo levantar la persiana");
        none("saw an ambulance", "vi una ambulancia");
        none("sleepy", "me caigo de sueño");
        none("ordinary question", "qué hora es");
        none("weather", "qué tiempo hace mañana");
        none("empty", "   ");
        none("null", null);
        check("normalize keeps punctuation", "me he caido, hoy.".equals(AskSafetyRules.normalize("Me he caído,  hoy.")));
    }

    private static void hit(String name, String text, String kind, boolean serious) {
        AskSafetyRules.Hit h = AskSafetyRules.match(text);
        check(name, h != null && kind.equals(h.kind) && h.serious == serious);
    }

    private static void none(String name, String text) {
        check(name + " (no alert)", AskSafetyRules.match(text) == null);
    }

    // ---- AskIntents ----

    private static void intents() {
        List<AskIntents.Person> people = Arrays.asList(
                new AskIntents.Person(0, "Carmen", "hija"),
                new AskIntents.Person(1, "Luis", "nieto"));
        kind("time", "¿Qué hora es?", people, AskIntents.Kind.TIME);
        kind("not time: ahora", "ahora", people, AskIntents.Kind.UNKNOWN);
        kind("date", "¿a cuántos estamos?", people, AskIntents.Kind.DATE);
        kind("fall is help", "me he caído", people, AskIntents.Kind.HELP);
        kind("where", "me he perdido", people, AskIntents.Kind.WHERE);
        kind("weather", "¿va a llover?", people, AskIntents.Kind.WEATHER);
        kind("not weather: a tiempo", "llego a tiempo", people, AskIntents.Kind.UNKNOWN);
        kind("news", "cuéntame las noticias", people, AskIntents.Kind.NEWS);
        kind("torch on", "enciende la linterna", people, AskIntents.Kind.TORCH_ON);
        kind("torch off", "apaga la luz", people, AskIntents.Kind.TORCH_OFF);
        kind("battery", "¿cuánta batería me queda?", people, AskIntents.Kind.BATTERY);
        kind("radio", "pon la radio", people, AskIntents.Kind.RADIO);
        kind("call who", "llama", people, AskIntents.Kind.CALL_WHO);
        AskIntents.Match call = AskIntents.match("llama a mi hija", people);
        check("call the daughter", call.kind == AskIntents.Kind.CALL && call.contactIndex == 0);
        AskIntents.Match typo = AskIntents.match("llama a Luiz", people);
        check("call with a small speech error", typo.kind == AskIntents.Kind.CALL && typo.contactIndex == 1);
        AskIntents.Match tomorrow = AskIntents.match("¿lloverá mañana?", people);
        check("weather tomorrow", tomorrow.kind == AskIntents.Kind.WEATHER && tomorrow.tomorrow);
        AskIntents.Match morning = AskIntents.match("¿hace frío esta mañana?", people);
        check("this morning is today", morning.kind == AskIntents.Kind.WEATHER && !morning.tomorrow);
        kind("agenda tomorrow", "¿qué tengo mañana?", people, AskIntents.Kind.AGENDA);
        check("agenda tomorrow flag", AskIntents.match("¿qué tengo mañana?", people).tomorrow);
        kind("agenda week", "¿qué tengo esta semana?", people, AskIntents.Kind.AGENDA);
        check("agenda week is not tomorrow", !AskIntents.match("¿qué tengo esta semana?", people).tomorrow);
        kind("agenda cita", "¿tengo alguna cita?", people, AskIntents.Kind.AGENDA);
        kind("agenda apuntado", "¿qué tengo apuntado?", people, AskIntents.Kind.AGENDA);
        kind("agenda birthday", "¿cuándo es el cumpleaños de Lucía?", people, AskIntents.Kind.AGENDA);
        kind("agenda alone is not a trigger", "agenda", people, AskIntents.Kind.UNKNOWN);
        kind("médico is not a trigger", "el médico", people, AskIntents.Kind.UNKNOWN);
        kind("today stays the summary", "¿qué tengo hoy?", people, AskIntents.Kind.SUMMARY);
        kind("notices stay messages", "¿tengo algún aviso?", people, AskIntents.Kind.MESSAGES);
        kind("pills before agenda", "¿tengo que tomar la pastilla mañana?", people, AskIntents.Kind.MEDS);
        kind("a call wins", "llama a mi hija por su cumpleaños", people, AskIntents.Kind.CALL);
        kind("weather tomorrow stays weather", "¿lloverá mañana?", people, AskIntents.Kind.WEATHER);
        kind("weather this week stays weather", "¿va a llover esta semana?", people, AskIntents.Kind.WEATHER);
        kind("news this week stays news", "noticias de esta semana", people, AskIntents.Kind.NEWS);
        // The questions the timing review heard go to her agenda, each about the right day.
        kind("what time is the doctor", "¿A qué hora tengo el médico?", people, AskIntents.Kind.AGENDA);
        kind("doctor tomorrow", "¿Tengo médico mañana?", people, AskIntents.Kind.AGENDA);
        kind("for tomorrow", "¿Qué tengo para mañana?", people, AskIntents.Kind.AGENDA);
        kind("to do tomorrow", "¿Qué tengo que hacer mañana?", people, AskIntents.Kind.AGENDA);
        kind("on thursday", "¿Qué tengo el jueves?", people, AskIntents.Kind.AGENDA);
        kind("my birthday is no question", "Hoy es mi cumpleaños", people, AskIntents.Kind.UNKNOWN);
        kind("when is my birthday", "¿Cuándo es mi cumpleaños?", people, AskIntents.Kind.AGENDA);
        kind("doctor today", "¿Tengo médico hoy?", people, AskIntents.Kind.AGENDA);
        // Not her agenda: the battery, a holiday and pain keep what they were before the agenda.
        kind("when to charge stays battery", "¿Cuándo tengo que cargar el móvil?", people, AskIntents.Kind.BATTERY);
        kind("when is the holiday stays the date", "¿Cuándo es la fiesta?", people, AskIntents.Kind.DATE);
        kind("pain is no appointment", "Doctor, tengo mucho dolor", people, AskIntents.Kind.UNKNOWN);
        kind("pain with an appointment word is still help", "Tengo médico, me duele el pecho", people, AskIntents.Kind.HELP);
        kind("hairdresser on thursday", "¿Tengo peluquería el jueves?", people, AskIntents.Kind.AGENDA);
        kind("a name like Dolores is no pain", "¿Cuándo es el cumpleaños de Dolores?", people, AskIntents.Kind.AGENDA);
        kind("…nor with the doctor", "¿Tengo cita con la doctora Dolores?", people, AskIntents.Kind.AGENDA);
        kind("the time alone stays the time", "¿Qué hora es?", people, AskIntents.Kind.TIME);
        kind("pills at what time stay pills", "¿A qué hora tengo que tomar la pastilla?", people, AskIntents.Kind.MEDS);
        eq("tomorrow morning is tomorrow", 1, AskIntents.match("¿Qué tengo mañana por la mañana?", people).dayAhead);
        check("tomorrow morning weather", AskIntents.match("¿Lloverá mañana por la mañana?", people).tomorrow);
        eq("this morning is today", 0, AskIntents.match("¿Tengo médico esta mañana?", people).dayAhead);
        eq("the day after tomorrow", 2, AskIntents.match("¿Qué tengo pasado mañana?", people).dayAhead);
        eq("doctor tomorrow is tomorrow", 1, AskIntents.match("¿Tengo médico mañana?", people).dayAhead);
        eq("thursday", 4, AskIntents.match("¿Qué tengo el jueves?", people).weekday);
        eq("today", 0, AskIntents.match("¿Tengo médico hoy?", people).dayAhead);
        // Parts of a day: «esta tarde» is her agenda for today, not the summary.
        part("this afternoon", "¿Qué tengo esta tarde?", people, 0, 0, AskIntents.PART_AFTERNOON);
        part("this morning", "¿Qué tengo esta mañana?", people, 0, 0, AskIntents.PART_MORNING);
        part("tonight", "¿Qué tengo esta noche?", people, 0, 0, AskIntents.PART_NIGHT);
        part("today in the afternoon", "¿Qué tengo hoy por la tarde?", people, 0, 0, AskIntents.PART_AFTERNOON);
        part("tomorrow afternoon", "¿Qué tengo mañana por la tarde?", people, 1, 0, AskIntents.PART_AFTERNOON);
        part("tomorrow morning", "¿Qué tengo mañana por la mañana?", people, 1, 0, AskIntents.PART_MORNING);
        part("tomorrow night", "¿Qué tengo mañana por la noche?", people, 1, 0, AskIntents.PART_NIGHT);
        part("thursday night", "¿Qué tengo el jueves por la noche?", people, -1, 4, AskIntents.PART_NIGHT);
        part("doctor this afternoon", "¿Tengo médico esta tarde?", people, 0, 0, AskIntents.PART_AFTERNOON);
        part("tomorrow, the whole day", "¿Qué tengo mañana?", people, 1, 0, AskIntents.PART_NONE);
        part("good evening is no part", "Buenas noches, ¿qué tengo mañana?", people, 1, 0, AskIntents.PART_NONE);
        part("two parts: the whole day", "¿Qué tengo esta mañana y esta tarde?", people, 0, 0, AskIntents.PART_NONE);
        kind("today alone stays the summary", "¿Qué tengo hoy?", people, AskIntents.Kind.SUMMARY);
        kind("good afternoon stays the summary", "Buenas tardes", people, AskIntents.Kind.SUMMARY);
        kind("pain this afternoon is help", "Me duele la cabeza esta tarde", people, AskIntents.Kind.HELP);
        kind("pain tonight is no appointment", "Doctor, esta noche tengo mucho dolor", people, AskIntents.Kind.UNKNOWN);
        kind("charging tonight stays battery", "¿Tengo que cargar el móvil esta noche?", people, AskIntents.Kind.BATTERY);
        kind("a holiday tonight stays the date", "¿Esta noche es fiesta?", people, AskIntents.Kind.DATE);
        kind("cold this afternoon stays weather", "¿Hará frío esta tarde?", people, AskIntents.Kind.WEATHER);
        kind("pills tonight stay pills", "¿Qué pastilla tengo esta noche?", people, AskIntents.Kind.MEDS);
        // Round-3 review: «tarde» / «noche» count only in their set phrases; when unsure, the whole day.
        part("late, then tomorrow", "Se me hace tarde, ¿qué tengo mañana?", people, 1, 0, AskIntents.PART_NONE);
        part("not to be late tomorrow", "¿Qué tengo mañana? No quiero llegar tarde", people, 1, 0, AskIntents.PART_NONE);
        part("doctor, always late", "¿Tengo médico mañana? Que siempre llego tarde", people, 1, 0, AskIntents.PART_NONE);
        part("it is late", "Es tarde, ¿qué tengo mañana?", people, 1, 0, AskIntents.PART_NONE);
        part("awake all night", "¿Qué tengo mañana? He pasado toda la noche despierta", people, 1, 0,
                AskIntents.PART_NONE);
        part("tonight and tomorrow: all of tomorrow", "¿Qué tengo esta noche y mañana?", people, 1, 0,
                AskIntents.PART_NONE);
        part("today afternoon and tomorrow: all of tomorrow", "¿Qué tengo hoy por la tarde y mañana?", people, 1, 0,
                AskIntents.PART_NONE);
        part("this afternoon and thursday: all of thursday", "¿Qué tengo esta tarde y el jueves?", people, 0, 4,
                AskIntents.PART_NONE);
        // «de la …» after a clock time is no part: the whole day, never «no tienes nada» with the 10:00 doctor.
        part("a clock time is no part", "¿Tengo algo mañana a las diez de la mañana?", people, 1, 0, AskIntents.PART_NONE);
        part("bedtime is no part", "Me acuesto a las diez de la noche, ¿qué tengo mañana?", people, 1, 0,
                AskIntents.PART_NONE);
        part("getting up is no part", "¿Qué tengo mañana? Me levanto a las siete de la mañana", people, 1, 0,
                AskIntents.PART_NONE);
        part("leaving at five is no part", "¿Qué tengo el jueves? Salgo a las cinco de la tarde", people, -1, 4,
                AskIntents.PART_NONE);
        part("tomorrow at night", "¿Qué tengo mañana a la noche?", people, 1, 0, AskIntents.PART_NIGHT);
        kind("late today stays the summary", "Se me hace tarde, ¿qué tengo hoy?", people, AskIntents.Kind.SUMMARY);
        kind("fever tonight is no agenda", "Tengo fiebre esta noche, ¿qué hago?", people, AskIntents.Kind.UNKNOWN);
        kind("alone and afraid is no agenda", "¿Qué tengo esta noche? Estoy sola y tengo miedo", people,
                AskIntents.Kind.UNKNOWN);
        kind("feeling bad is no agenda", "¿Qué tengo mañana? Me encuentro fatal", people, AskIntents.Kind.UNKNOWN);
        part("«solo» as «only» is still her agenda", "¿Solo tengo el médico mañana?", people, 1, 0, AskIntents.PART_NONE);
        kind("a fall tonight is still help", "Me he caído esta noche", people, AskIntents.Kind.HELP);
        kind("help this afternoon is still help", "Necesito ayuda esta tarde", people, AskIntents.Kind.HELP);
        check("levenshtein", AskIntents.distance("carmen", "carmela") == 2);
    }

    private static void part(String name, String text, List<AskIntents.Person> people, int dayAhead, int weekday,
                             int part) {
        AskIntents.Match m = AskIntents.match(text, people);
        check(name + " -> AGENDA (got " + m.kind + ")", m.kind == AskIntents.Kind.AGENDA);
        check(name + " day " + dayAhead + "/" + weekday + " (got " + m.dayAhead + "/" + m.weekday + ")",
                m.dayAhead == dayAhead && m.weekday == weekday);
        check(name + " part " + part + " (got " + m.part + ")", m.part == part);
    }

    private static void kind(String name, String text, List<AskIntents.Person> people, AskIntents.Kind expected) {
        AskIntents.Kind got = AskIntents.match(text, people).kind;
        check(name + " -> " + expected + " (got " + got + ")", got == expected);
    }

    private static void fillers() {
        check("fillers dropped", "que hora es".equals(AskIntents.normalize("Oye, ¿qué hora es, por favor?")));
        check("unknown word kept", "compi que hora es".equals(AskIntents.normalize("compi qué hora es")));
        AskIntents.addFiller("Compi");
        check("added filler dropped", "que hora es".equals(AskIntents.normalize("compi qué hora es")));
        AskIntents.addFiller("  ");
        check("blank filler ignored", "que hora es".equals(AskIntents.normalize("qué hora es")));
    }

    // ---- AskSayings ----

    private static void sayings() {
        eq("quarter past five", "Son las cinco y cuarto de la tarde.", AskSayings.spokenTime(17, 15));
        eq("one o'clock", "Es la una en punto de la tarde.", AskSayings.spokenTime(13, 0));
        eq("midnight", "Son las doce de la noche.", AskSayings.spokenTime(0, 0));
        eq("ten to one", "Es la una menos diez de la tarde.", AskSayings.spokenTime(12, 50));
        eq("easter 2026", LocalDate.of(2026, 4, 5), AskSayings.easterSunday(2026));
        eq("good friday 2026", "Viernes Santo", AskSayings.holiday(LocalDate.of(2026, 4, 3)));
        eq("8 december", "la Inmaculada Concepción", AskSayings.holiday(LocalDate.of(2026, 12, 8)));
        check("ordinary day", AskSayings.holiday(LocalDate.of(2026, 12, 9)) == null);
        check("spoken date", AskSayings.spokenDate(LocalDate.of(2026, 12, 8))
                .startsWith("Hoy es martes, 8 de diciembre de 2026. Es fiesta en toda España"));
        check("tomorrow is a holiday", AskSayings.spokenDate(LocalDate.of(2026, 12, 7)).contains("Mañana es fiesta"));
        eq("greeting morning", "Buenos días", AskSayings.greeting(9));
        eq("greeting night", "Buenas noches", AskSayings.greeting(22));
    }

    // ---- AskRss ----

    private static void rss() {
        String xml = "<rss><channel>"
                + "<item><title><![CDATA[El Gobierno aprueba la subida de las pensiones | Economía]]></title>"
                + "<pubDate>Tue, 08 Dec 2026 08:59:49 GMT</pubDate></item>"
                + "<item><title>Última hora del temporal, en directo</title></item>"
                + "<item><title>Hallan muerto a un hombre en un parque</title></item>"
                + "<item><title>La Lotería de Navidad reparte el Gordo en Madrid &amp; Sevilla</title></item>"
                + "</channel></rss>";
        List<String> h = AskRss.headlines(xml, 3);
        check("calm headlines first", h.size() == 3
                && h.get(0).equals("El Gobierno aprueba la subida de las pensiones")
                && h.get(1).equals("La Lotería de Navidad reparte el Gordo en Madrid & Sevilla")
                && h.get(2).startsWith("Hallan muerto"));
        check("live blog skipped", !String.join("|", h).contains("directo"));
        long now = java.time.ZonedDateTime.parse("2026-12-08T12:00:00Z").toInstant().toEpochMilli();
        check("fresh feed", AskRss.isFresh(xml, now, 2 * 24 * 3_600_000L));
        check("stale feed", !AskRss.isFresh(xml, now + 5L * 24 * 3_600_000L, 2 * 24 * 3_600_000L));
        check("no headlines sentence", AskRss.spoken(Collections.emptyList(), "").startsWith("Ahora mismo no puedo"));
    }

    // ---- AskForecast ----

    private static void forecast() {
        eq("clear sky", "despejado", AskForecast.sky("clearsky_day"));
        eq("light showers", "chubascos flojos", AskForecast.sky("lightrainshowers_night"));
        eq("storm", "tormenta", AskForecast.sky("rainandthunder"));
        eq("unknown symbol", "", AskForecast.sky("whatever"));
    }

    // ---- Helpers ----

    private static void eq(String name, Object expected, Object got) {
        check(name + " (expected «" + expected + "», got «" + got + "»)", expected.equals(got));
    }

    private static void check(String name, boolean ok) {
        checks++;
        if (!ok) {
            failures++;
            System.out.println("FAIL " + name);
        }
    }
}
