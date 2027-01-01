package org.abueloos.os;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.TextStyle;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.GregorianCalendar;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Spanish words for her agenda: the card, the arrival sentence, the clock tap and PREGUNTAR. Pure Java. */
final class EventSayings {
    private static String words(String es, String it) { return Language.pick(es, it); }
    private static final int WEEK_DAYS = 7;
    private static final int MAX_SAID = 5;
    /** The clock tap says at most this many events per day. */
    private static final int MAX_CLOCK = 3;
    /** Several notices due together: at most this many are said in the one sentence. */
    static final int MAX_TOGETHER = 3;
    /** «esta noche» and the time left: only when the start is closer than this. */
    private static final long NEAR_MIN = 12 * 60;
    static final String TAP_CARD = "Toca la tarjeta amarilla.";
    /** «esta noche» only for a start before this: from 05:31 the voice says «de la mañana» (SpokenTime). */
    private static final LocalTime TONIGHT_END = EventRules.SMALL_HOURS_END;
    /** Under this many minutes the time left is said exactly; from it on, rounded to 5. */
    private static final long EXACT_LEFT_MIN = 10;

    private EventSayings() {}

    /** Minutes from now to the start of the occurrence (the start of the day when all day). */
    static long minutesUntil(LocalDate occ, LocalTime time, ZonedDateTime now) {
        ZonedDateTime start = ZonedDateTime.of(time == null ? occ.atStartOfDay() : occ.atTime(time), now.getZone());
        return ChronoUnit.MINUTES.between(now, start);
    }

    /**
     * A timed occurrence tomorrow before 05:31 that is less than 12 h away: «esta noche» (a 06:00
     * start is «mañana, a las seis de la mañana», never «esta noche, a las seis de la mañana»).
     */
    static boolean tonight(LocalDate occ, LocalTime time, ZonedDateTime now) {
        if (time == null || !time.isBefore(TONIGHT_END)) return false;
        if (ChronoUnit.DAYS.between(now.toLocalDate(), occ) != 1) return false;
        long m = minutesUntil(occ, time, now);
        return m >= 0 && m < NEAR_MIN;
    }

    /** «hoy», «esta noche», «mañana», «el jueves», «el 12 de diciembre» (from the date, not an instant). */
    static String dayWords(LocalDate occ, LocalTime time, ZonedDateTime now) {
        long d = ChronoUnit.DAYS.between(now.toLocalDate(), occ);
        if (Language.italian()) {
            if (d == 0) return "oggi";
            if (tonight(occ, time, now)) return "stanotte";
            if (d == 1) return "domani";
            if (d > 1 && d < WEEK_DAYS) return weekday(occ);
            return occ.getDayOfMonth() + " " + occ.getMonth().getDisplayName(TextStyle.FULL, Locale.ITALY);
        }
        if (d == 0) return "hoy";
        if (tonight(occ, time, now)) return "esta noche";
        if (d == 1) return "mañana";
        if (d > 1 && d < WEEK_DAYS) return "el " + weekday(occ);
        return "el " + occ.getDayOfMonth() + " de " + occ.getMonth().getDisplayName(TextStyle.FULL, Language.locale());
    }

    /** Plain day words without a time («hoy», «mañana», «el jueves»), for lists. */
    static String dayWords(LocalDate day, LocalDate today) {
        return dayWords(day, null, today.atStartOfDay(ZoneId.of("UTC")));
    }

    private static String weekday(LocalDate d) {
        return d.getDayOfWeek().getDisplayName(TextStyle.FULL, Language.locale());
    }

    /**
     * «a las diez de la mañana» from the wall time as the family wrote it (SpokenTime's words). The
     * calendar is in UTC so that a time the clock skips (02:30 on the spring-forward night) is still
     * said «las dos y media», not moved to «las tres y media».
     */
    static String atTime(LocalDate occ, LocalTime time, ZoneId zone) {
        GregorianCalendar wall = new GregorianCalendar(java.util.TimeZone.getTimeZone("UTC"), Language.locale());
        wall.clear();
        wall.set(occ.getYear(), occ.getMonthValue() - 1, occ.getDayOfMonth(), time.getHour(), time.getMinute(), 0);
        return words("a ", "") + SpokenTime.time(wall);
    }

    /** «Falta una hora.», «Faltan cuarenta minutos.», «Falta hora y media.»; "" when it is time. */
    static String timeLeft(long minutes) {
        if (Language.italian()) return ItalianTime.remaining(minutes);
        if (minutes <= 0) return "";
        if (minutes < EXACT_LEFT_MIN) return minutes == 1 ? "Falta un minuto." : "Faltan " + minutes + " minutos.";
        long m = Math.round(minutes / 5.0) * 5;
        if (m < 60) return "Faltan " + m + " minutos.";
        long h = m / 60;
        long r = m % 60;
        String hours = h == 1 ? "una hora" : h + " horas";
        if (r >= 25 && r <= 35) return h == 1 ? "Falta hora y media." : "Faltan " + h + " horas y media.";
        if (r < 25) return (h == 1 ? "Falta " : "Faltan ") + hours + ".";
        return "Faltan casi " + (h + 1) + " horas.";
    }

    /**
     * What the phone says for one notice (also when she opens the card): «Aviso para mañana, jueves,
     * a las diez de la mañana: Médico de cabecera. Lugar: Centro de salud.» The time left is added
     * for today and for «esta noche».
     */
    static String arrival(EventRules.Kind kind, String title, String place, LocalDate occ, LocalTime time,
                          ZonedDateTime now) {
        String day = dayWords(occ, time, now);
        boolean near = occ.equals(now.toLocalDate()) || tonight(occ, time, now);
        StringBuilder sb = new StringBuilder(words("Aviso para ", "Promemoria per ")).append(day);
        if (kind == EventRules.Kind.DAY_BEFORE && !near && occ.equals(now.toLocalDate().plusDays(1))) sb.append(", ").append(weekday(occ));
        if (time != null) sb.append(", ").append(atTime(occ, time, now.getZone()));
        sb.append(": ").append(sentence(said(title)));
        if (place != null && !place.trim().isEmpty()) sb.append(words(" Lugar: ", " Luogo: ")).append(sentence(said(place)));
        if (near && time != null) {
            String left = timeLeft(minutesUntil(occ, time, now));
            if (!left.isEmpty()) sb.append(' ').append(left);
        }
        return sb.toString();
    }

    static String arrival(EventRules.Notice n, ZonedDateTime now) {
        return arrival(n.kind, n.event.title, n.event.place, n.occ, n.event.time, now);
    }

    /**
     * Several notices due together become one sentence: «Tienes dos avisos. Aviso para… Aviso para…
     * Toca la tarjeta amarilla.» At most MAX_TOGETHER are said; the rest are on the cards.
     */
    static String together(List<String> arrivals) {
        if (arrivals.isEmpty()) return "";
        if (arrivals.size() == 1) return arrivals.get(0) + " " + words(TAP_CARD, "Tocca il riquadro giallo.");
        StringBuilder sb = new StringBuilder(words("Tienes ", "Hai ")).append(count(arrivals.size())).append(words(" avisos.", " avvisi."));
        for (int i = 0; i < Math.min(arrivals.size(), MAX_TOGETHER); i++) sb.append(' ').append(arrivals.get(i));
        int more = arrivals.size() - MAX_TOGETHER;
        if (more > 0) sb.append(more == 1 ? words(" Y uno más en las tarjetas.", " E un altro nei riquadri.") : words(" Y ", " E ") + count(more) + words(" más en las tarjetas.", " in più nei riquadri."));
        return sb.append(' ').append(words(TAP_CARD, "Tocca il riquadro giallo.")).toString();
    }

    /** Line 1 of the home card, computed when drawn: «HOY 10:00», «MAÑANA 10:00», «ESTA NOCHE 00:30», «HOY», «JUEVES». */
    static String cardKicker(LocalDate occ, LocalTime time, ZonedDateTime now) {
        long d = ChronoUnit.DAYS.between(now.toLocalDate(), occ);
        String day = d == 0 ? words("HOY", "OGGI") : tonight(occ, time, now) ? words("ESTA NOCHE", "STANOTTE") : d == 1 ? words("MAÑANA", "DOMANI")
                : d < 0 ? words("AYER", "IERI") : weekday(occ).toUpperCase(Language.locale());
        return time == null ? day : day + " " + hhmm(time);
    }

    /** «Para hoy», «Para esta noche», «Para mañana», «Para el jueves»: the kicker of the notice screen. */
    static String forWhen(LocalDate occ, LocalTime time, ZonedDateTime now) {
        return words("Para ", "Per ") + dayWords(occ, time, now);
    }

    /** cardKicker from a stored card (yyyy-MM-dd, HH:MM or ""); "" when the date is unreadable. */
    static String kickerOf(String date, String time, ZonedDateTime now) {
        LocalDate occ = dateOf(date);
        return occ == null ? "" : cardKicker(occ, timeOf(time), now);
    }

    /** What the Aviso screen says for a stored card: the arrival sentence, worded for now. */
    static String sayingOf(String title, String place, String date, String time, ZonedDateTime now) {
        LocalDate occ = dateOf(date);
        if (occ == null) return sentence(title);
        return arrival(EventRules.Kind.DAY_BEFORE, title, place, occ, timeOf(time), now);
    }

    private static LocalDate dateOf(String s) {
        try {
            return s == null || s.isEmpty() ? null : LocalDate.parse(s);
        } catch (java.time.format.DateTimeParseException e) {
            return null;
        }
    }

    private static LocalTime timeOf(String s) {
        try {
            return s == null || s.isEmpty() ? null : LocalTime.parse(s);
        } catch (java.time.format.DateTimeParseException e) {
            return null;
        }
    }

    static String hhmm(LocalTime t) {
        return String.format(Locale.ROOT, "%02d:%02d", t.getHour(), t.getMinute());
    }

    /** One item for PREGUNTAR and the clock tap: «a las diez de la mañana, Médico de cabecera». */
    static String item(EventRules.Event e, LocalDate occ, ZoneId zone) {
        if (e.allDay()) return said(e.title);
        return atTime(occ, e.time, zone) + ", " + said(e.title);
    }

    private static final java.util.regex.Pattern YMD = java.util.regex.Pattern.compile(
            "(?<![0-9])((?:19|20)[0-9]{2})[./-](0?[1-9]|1[0-2])[./-](0?[1-9]|[12][0-9]|3[01])(?![0-9])");
    private static final java.util.regex.Pattern DMY = java.util.regex.Pattern.compile(
            "(?<![0-9])(0?[1-9]|[12][0-9]|3[01])[./-](0?[1-9]|1[0-2])[./-]((?:19|20)[0-9]{2})(?![0-9])");
    /** Spaces or dashes inside a run of digits: the voice would read the run as a phone number. */
    private static final java.util.regex.Pattern DIGIT_GAP = java.util.regex.Pattern.compile(
            "(?<=[0-9])[\\s-]+(?=[0-9])");

    /**
     * A title or place as the voice should read it. The voice reads any run of 6 to 13 digits
     * joined by spaces or dashes as a phone number, digit by digit (VoiceSpeaker); an agenda text
     * never holds a phone (the text rule refuses 9 or more digits), so full dates become words
     * («17 de diciembre de 2026») and the other digit groups are said apart («12, 345, 678»).
     */
    static String said(String t) {
        if (t == null || t.isEmpty()) return t == null ? "" : t;
        String s = dateWords(YMD.matcher(t), 1, 2, 3);
        s = dateWords(DMY.matcher(s), 3, 2, 1);
        return DIGIT_GAP.matcher(s).replaceAll(", ");
    }

    private static String dateWords(java.util.regex.Matcher m, int year, int month, int day) {
        // The Matcher overloads that take StringBuilder require Android 14 (API 34).
        StringBuffer out = new StringBuffer();
        while (m.find()) {
            String words;
            try {
                LocalDate d = LocalDate.of(Integer.parseInt(m.group(year)), Integer.parseInt(m.group(month)),
                        Integer.parseInt(m.group(day)));
                words = Language.italian() ? d.format(java.time.format.DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.ITALY))
                        : d.getDayOfMonth() + " de " + d.getMonth().getDisplayName(TextStyle.FULL, Language.locale()) + " de " + d.getYear();
            } catch (java.time.DateTimeException e) {
                words = m.group(); // 31/02/2026: not a date, left as written
            }
            m.appendReplacement(out, java.util.regex.Matcher.quoteReplacement(words));
        }
        m.appendTail(out);
        return out.toString();
    }

    /** «Mañana tienes dos cosas. A las diez de la mañana, Médico de cabecera. Y Cumpleaños de Pilar.» */
    static String forDay(List<EventRules.Event> events, LocalDate day, LocalDate today, ZoneId zone) {
        List<String> items = new ArrayList<>();
        for (EventRules.Event e : events) items.add(item(e, day, zone));
        return listed(capital(dayWords(day, today)), items);
    }

    /**
     * «Esta tarde tienes una cosa. A las cinco de la tarde, Bingo.», «Mañana por la mañana no tienes
     * nada apuntado.»: the events of day (onDay) in that part of it, and for the night the small hours
     * of the next date (nextDay) too (EventRules.inPart). All-day events are said «todo el día».
     * now: her wall clock when asked; for «esta noche» in the small hours the rest of them count too.
     */
    static String forPart(List<EventRules.Event> onDay, List<EventRules.Event> nextDay, LocalDate day,
                          LocalDate today, int part, LocalTime now, ZoneId zone) {
        LocalTime nowToday = day.equals(today) ? now : null;
        List<String> items = new ArrayList<>();
        for (EventRules.Event e : onDay) {
            if (!EventRules.inPart(e, false, part, nowToday)) continue;
            items.add(e.allDay() ? words("todo el día, ", "tutto il giorno, ") + said(e.title) : item(e, day, zone));
        }
        for (EventRules.Event e : nextDay) {
            if (EventRules.inPart(e, true, part)) items.add(item(e, day.plusDays(1), zone));
        }
        return listed(capital(partWords(day, today, part)), items);
    }

    /** «esta tarde», «mañana por la noche», «el jueves por la mañana»; the day words for any other part. */
    static String partWords(LocalDate day, LocalDate today, int part) {
        if (Language.italian()) {
            String name = part == EventRules.PART_MORNING ? "mattina" : part == EventRules.PART_AFTERNOON
                    ? "pomeriggio" : part == EventRules.PART_NIGHT ? "sera" : "";
            if (name.isEmpty()) return dayWords(day, today);
            if (day.equals(today)) return part == EventRules.PART_MORNING ? "stamattina"
                    : part == EventRules.PART_AFTERNOON ? "oggi pomeriggio" : "stasera";
            return dayWords(day, today) + " " + name;
        }
        String p = part == EventRules.PART_MORNING ? "mañana" : part == EventRules.PART_AFTERNOON ? "tarde"
                : part == EventRules.PART_NIGHT ? "noche" : "";
        if (p.isEmpty()) return dayWords(day, today);
        return day.equals(today) ? "esta " + p : dayWords(day, today) + " por la " + p;
    }

    /** «<When> tienes dos cosas. A… Y B.» (at most MAX_SAID said), or «<When> no tienes nada apuntado.» */
    private static String listed(String when, List<String> items) {
        if (items.isEmpty()) return when + words(" no tienes nada apuntado.", " non hai impegni.");
        StringBuilder sb = new StringBuilder(when)
                .append(items.size() == 1 ? words(" tienes una cosa. ", " hai un impegno. ") : words(" tienes ", " hai ") + count(items.size()) + words(" cosas. ", " impegni. "));
        int said = Math.min(items.size(), MAX_SAID);
        for (int i = 0; i < said; i++) {
            boolean last = i > 0 && i == said - 1;
            sb.append(last ? words("Y ", "E ") + items.get(i) : capital(items.get(i))).append(". ");
        }
        if (items.size() > MAX_SAID) sb.append(words("Y alguna cosa más: pregunta a tu familia.", "Ci sono altri impegni. Chiedi alla tua famiglia."));
        return sb.toString().trim();
    }

    /** «Esta semana tienes: el jueves, Médico de cabecera; el sábado, Cumpleaños de Pilar.» (days in order). */
    static String forWeek(Map<LocalDate, List<EventRules.Event>> byDay, LocalDate today, ZoneId zone) {
        StringBuilder sb = new StringBuilder();
        int said = 0;
        int total = 0;
        for (Map.Entry<LocalDate, List<EventRules.Event>> en : byDay.entrySet()) {
            for (EventRules.Event e : en.getValue()) {
                total++;
                if (said >= MAX_SAID) continue;
                sb.append(said == 0 ? "" : "; ").append(dayWords(en.getKey(), today)).append(", ")
                        .append(item(e, en.getKey(), zone));
                said++;
            }
        }
        if (total == 0) return words("Esta semana no tienes nada apuntado.", "Questa settimana non hai impegni.");
        String out = words("Esta semana tienes: ", "Questa settimana hai questi impegni. ") + sb + ".";
        return total > MAX_SAID ? out + words(" Y alguna cosa más: pregunta a tu familia.", " Ci sono altri impegni. Chiedi alla tua famiglia.") : out;
    }

    /** After the time and date when she taps the clock: «Hoy tienes: … Mañana: …»; "" when nothing. */
    static String clockTail(List<EventRules.Event> today, List<EventRules.Event> tomorrow, LocalDate day, ZoneId zone) {
        StringBuilder sb = new StringBuilder();
        if (!today.isEmpty()) sb.append(words("Hoy tienes: ", "Oggi hai questi impegni. ")).append(list(today, day, zone, MAX_CLOCK)).append('.');
        if (!tomorrow.isEmpty()) {
            sb.append(sb.length() > 0 ? " " : "").append(words("Mañana: ", "Domani, "))
                    .append(list(tomorrow, day.plusDays(1), zone, MAX_CLOCK)).append('.');
        }
        return sb.toString();
    }

    /** For «¿qué avisos tengo?»: «En tu agenda, hoy: …»; "" when nothing today. */
    static String messagesTail(List<EventRules.Event> today, LocalDate day, ZoneId zone) {
        if (today.isEmpty()) return "";
        return words("En tu agenda, hoy: ", "Nella tua agenda di oggi, ") + list(today, day, zone, MAX_CLOCK) + ".";
    }

    private static String list(List<EventRules.Event> events, LocalDate day, ZoneId zone, int max) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < Math.min(events.size(), max); i++) {
            if (i > 0) sb.append(i == Math.min(events.size(), max) - 1 ? words(" y ", " e ") : "; ");
            sb.append(item(events.get(i), day, zone));
        }
        if (events.size() > max) sb.append(words(", y alguna cosa más", ", e altri impegni"));
        return sb.toString();
    }

    private static String count(int n) {
        if (Language.italian()) return ItalianTime.number(n);
        String[] w = {"cero", "una", "dos", "tres", "cuatro", "cinco", "seis", "siete", "ocho", "nueve", "diez"};
        return n < w.length ? w[n] : String.valueOf(n);
    }

    static String sentence(String t) {
        String s = t == null ? "" : t.trim();
        if (s.isEmpty()) return s;
        return ".!?…".indexOf(s.charAt(s.length() - 1)) >= 0 ? s : s + ".";
    }

    static String capital(String s) {
        return s.isEmpty() ? s : s.substring(0, 1).toUpperCase(Language.locale()) + s.substring(1);
    }
}
