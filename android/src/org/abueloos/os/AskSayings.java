package org.abueloos.os;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * PREGUNTAR: the sentences it says, in plain Spanish for someone of 85. Pure Java (no Android)
 * and with the clock passed in, so every sentence is unit-tested on the JVM.
 */
final class AskSayings {
    private static final String[] HOURS = {"doce", "una", "dos", "tres", "cuatro", "cinco", "seis", "siete",
            "ocho", "nueve", "diez", "once", "doce"};
    private static final String[] NUMBERS = {"cero", "uno", "dos", "tres", "cuatro", "cinco", "seis", "siete",
            "ocho", "nueve", "diez", "once", "doce", "trece", "catorce", "quince", "dieciséis", "diecisiete",
            "dieciocho", "diecinueve", "veinte", "veintiuno", "veintidós", "veintitrés", "veinticuatro",
            "veinticinco", "veintiséis", "veintisiete", "veintiocho", "veintinueve"};
    private static final String[] MONTHS = {"enero", "febrero", "marzo", "abril", "mayo", "junio", "julio",
            "agosto", "septiembre", "octubre", "noviembre", "diciembre"};
    private static final String[] WEEKDAYS = {"lunes", "martes", "miércoles", "jueves", "viernes", "sábado",
            "domingo"};

    /**
     * A medicine reminder for today, or one of the day before that is still asked for (last night's, after
     * midnight): its time, what it is and whether she already said she took it.
     */
    static final class Pill {
        final int hour;
        final int minute;
        final String title;
        final boolean confirmed;
        final boolean fasting;
        final boolean dayBefore;

        Pill(int hour, int minute, String title, boolean confirmed, boolean fasting) {
            this(hour, minute, title, confirmed, fasting, false);
        }

        Pill(int hour, int minute, String title, boolean confirmed, boolean fasting, boolean dayBefore) {
            this.hour = hour;
            this.minute = minute;
            this.title = title == null ? "" : title.trim();
            this.confirmed = confirmed;
            this.fasting = fasting;
            this.dayBefore = dayBefore;
        }

        /** Minutes from today's midnight: before it, for one of the day before. */
        int minutes() {
            return hour * 60 + minute - (dayBefore ? 24 * 60 : 0);
        }

        private boolean past(LocalDateTime now) {
            return minutes() <= now.getHour() * 60 + now.getMinute();
        }
    }

    /** A pending missed call or message, as the home screen card shows it. */
    static final class Notice {
        final boolean call;
        final String who;
        final String timeHm;
        final int count;
        final String body;
        /** The text is ours («Te ha mandado un enlace.»): said after the name, not as the sender's words. */
        final boolean ourWords;

        Notice(boolean call, String who, String timeHm, int count, String body) {
            this(call, who, timeHm, count, body, false);
        }

        Notice(boolean call, String who, String timeHm, int count, String body, boolean ourWords) {
            this.call = call;
            this.who = who == null || who.trim().isEmpty() ? Language.pick("un número desconocido", "un numero sconosciuto") : who.trim();
            this.timeHm = timeHm == null ? "" : timeHm;
            this.count = Math.max(1, count);
            this.body = body == null ? "" : body.trim();
            this.ourWords = ourWords;
        }
    }

    private AskSayings() {}

    // ---- Time and date ----

    /** "Son las cinco y cuarto de la tarde.", "Es la una menos diez de la tarde.", "Son las doce de la noche." */
    static String spokenTime(int hour24, int minute) {
        if (Language.italian()) return ItalianTime.sentence(hour24, minute);
        int shown = minute > 30 ? (hour24 + 1) % 24 : hour24;
        int h12 = shown % 12 == 0 ? 12 : shown % 12;
        StringBuilder sb = new StringBuilder(h12 == 1 ? "Es la una" : "Son las " + HOURS[h12]);
        if (minute == 0) {
            sb.append(shown == 0 || shown == 12 ? "" : " en punto");
        } else if (minute == 15) {
            sb.append(" y cuarto");
        } else if (minute == 30) {
            sb.append(" y media");
        } else if (minute == 45) {
            sb.append(" menos cuarto");
        } else if (minute < 30) {
            sb.append(" y ").append(NUMBERS[minute]);
        } else {
            sb.append(" menos ").append(NUMBERS[60 - minute]);
        }
        return sb.append(' ').append(partOfDay(shown)).append('.').toString();
    }

    private static String partOfDay(int hour24) {
        if (hour24 == 0 || hour24 >= 21) return "de la noche";
        if (hour24 <= 5) return "de la madrugada";
        if (hour24 <= 11) return "de la mañana";
        if (hour24 == 12) return "del mediodía";
        return "de la tarde";
    }

    /** "Hoy es martes, 8 de diciembre de 2026." plus the holiday of today or tomorrow, if any. */
    static String spokenDate(LocalDate today) {
        if (Language.italian()) return ItalianTime.date(today);
        StringBuilder sb = new StringBuilder("Hoy es ").append(dayName(today)).append(", ")
                .append(today.getDayOfMonth()).append(" de ").append(MONTHS[today.getMonthValue() - 1])
                .append(" de ").append(today.getYear()).append('.');
        String h = holiday(today);
        if (h != null) {
            sb.append(" Es fiesta en toda España: ").append(h).append('.');
        } else {
            String t = holiday(today.plusDays(1));
            if (t != null) sb.append(" Mañana es fiesta: ").append(t).append('.');
        }
        return sb.toString();
    }

    static String dayName(LocalDate d) {
        if (Language.italian()) return d.getDayOfWeek().getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.ITALY);
        return WEEKDAYS[d.getDayOfWeek().getValue() - 1];
    }

    /** "Buenos días" until 13:59, "Buenas tardes" until 20:59, then "Buenas noches". */
    static String greeting(int hour24) {
        if (Language.italian()) return hour24 >= 5 && hour24 < 17 ? "Buongiorno" : "Buonasera";
        if (hour24 >= 6 && hour24 < 14) return "Buenos días";
        if (hour24 >= 14 && hour24 < 21) return "Buenas tardes";
        return "Buenas noches";
    }

    // ---- National holidays (the same every year in all of Spain; Good Friday moves) ----

    /** Name of the national holiday on that day, or null. Regional and local holidays are not included. */
    static String holiday(LocalDate d) {
        int m = d.getMonthValue();
        int day = d.getDayOfMonth();
        if (m == 1 && day == 1) return "Año Nuevo";
        if (m == 1 && day == 6) return "el día de Reyes";
        if (m == 5 && day == 1) return "el día del Trabajo";
        if (m == 8 && day == 15) return "la Asunción de la Virgen";
        if (m == 10 && day == 12) return "el día de la Hispanidad";
        if (m == 11 && day == 1) return "Todos los Santos";
        if (m == 12 && day == 6) return "el día de la Constitución";
        if (m == 12 && day == 8) return "la Inmaculada Concepción";
        if (m == 12 && day == 25) return "Navidad";
        if (d.equals(easterSunday(d.getYear()).minusDays(2))) return "Viernes Santo";
        return null;
    }

    /** Gregorian Easter Sunday (anonymous Gregorian algorithm, Meeus/Jones/Butcher). */
    static LocalDate easterSunday(int year) {
        int a = year % 19;
        int b = year / 100;
        int c = year % 100;
        int d = b / 4;
        int e = b % 4;
        int f = (b + 8) / 25;
        int g = (b - f + 1) / 3;
        int h = (19 * a + b - d - g + 15) % 30;
        int i = c / 4;
        int k = c % 4;
        int l = (32 + 2 * e + 2 * i - h - k) % 7;
        int m = (a + 11 * h + 22 * l) / 451;
        int month = (h + l - 7 * m + 114) / 31;
        int day = ((h + l - 7 * m + 114) % 31) + 1;
        return LocalDate.of(year, month, day);
    }

    // ---- Medicines ----

    /** Today's reminders, in time order, saying which ones she already confirmed. */
    static String pills(List<Pill> today, LocalDateTime now) {
        if (today.isEmpty()) return Language.pick("Hoy no tienes ningún aviso de medicinas apuntado.", "Oggi non hai promemoria per i farmaci.");
        List<String> parts = new ArrayList<>();
        for (Pill p : today) {
            String when = Language.pick("a ", "") + clock(p.hour, p.minute);
            if (p.fasting) {
                parts.add(capitalize(when) + ", " + p.title + Language.pick(": recuerda ir en ayunas", ", ricordati di andare a digiuno"));
            } else if (p.confirmed) {
                parts.add(capitalize(when) + ", " + p.title + Language.pick(": ya me dijiste que te la tomaste", ", hai già confermato di aver preso il farmaco"));
            } else if (p.past(now)) {
                parts.add(capitalize(when) + ", " + p.title + Language.pick(": no me consta que te la hayas tomado", ", non ho ricevuto la conferma"));
            } else {
                parts.add(capitalize(when) + ", " + p.title + Language.pick(": todavía no te toca", ", non è ancora ora"));
            }
        }
        String head = today.size() == 1 ? Language.pick("Hoy tienes un aviso. ", "Oggi hai un promemoria. ") : Language.pick("Hoy tienes ", "Oggi hai ") + today.size() + Language.pick(" avisos. ", " promemoria. ");
        String tail = anyMissed(today, now)
                ? Language.pick(" Si tienes dudas, no tomes otra sin preguntar a tu familia.", " Se hai dubbi, chiedi alla tua famiglia prima di prendere un’altra dose.") : "";
        return head + String.join(". ", parts) + "." + tail;
    }

    private static boolean anyMissed(List<Pill> today, LocalDateTime now) {
        for (Pill p : today) {
            if (!p.fasting && !p.confirmed && p.past(now)) {
                return true;
            }
        }
        return false;
    }

    /** "las nueve", "las tres y media", "la una y diez": the time without the part of day, for lists. */
    static String clock(int hour24, int minute) {
        if (Language.italian()) return ItalianTime.time(hour24, minute, true);
        String t = spokenTime(hour24, minute);
        String core = t.startsWith("Es la ") ? "la " + t.substring("Es la ".length())
                : "las " + t.substring("Son las ".length());
        return core.substring(0, core.lastIndexOf(" de")).replace(" en punto", "").trim();
    }

    // ---- Missed calls and messages ----

    static String notices(List<Notice> list, int maxBodies) {
        if (list.isEmpty()) return Language.pick("No tienes llamadas perdidas ni mensajes nuevos.", "Non hai chiamate perse né nuovi messaggi.");
        List<String> parts = new ArrayList<>();
        int bodies = 0;
        for (Notice n : list) {
            if (n.call) {
                String times = n.count > 1 ? n.count + Language.pick(" llamadas perdidas", " chiamate perse") : Language.pick("una llamada perdida", "una chiamata persa");
                parts.add(Language.pick("Tienes ", "Hai ") + times + Language.pick(" de ", " da ") + n.who + (n.timeHm.isEmpty() ? "" : Language.pick(", a las ", ", alle ") + n.timeHm));
            } else if (bodies < maxBodies && !n.body.isEmpty()) {
                bodies++;
                parts.add(Language.pick("Mensaje de ", "Messaggio da ") + n.who + (n.ourWords ? ". " : ". Dice: ") + n.body);
            } else {
                parts.add(Language.pick("Tienes un mensaje de ", "Hai un messaggio da ") + n.who);
            }
        }
        return String.join(". ", parts) + Language.pick(". Para devolver la llamada, toca el aviso del inicio.", ". Per richiamare, tocca l’avviso nella schermata iniziale.");
    }

    /** One short line for the day summary: "Tienes 2 llamadas perdidas y 1 mensaje." or "". */
    static String noticesShort(List<Notice> list) {
        int calls = 0;
        int msgs = 0;
        for (Notice n : list) {
            if (n.call) calls += n.count;
            else msgs++;
        }
        if (calls == 0 && msgs == 0) return "";
        List<String> parts = new ArrayList<>();
        if (calls > 0) parts.add(calls == 1 ? Language.pick("una llamada perdida", "una chiamata persa") : calls + Language.pick(" llamadas perdidas", " chiamate perse"));
        if (msgs > 0) parts.add(msgs == 1 ? Language.pick("un mensaje", "un messaggio") : msgs + Language.pick(" mensajes", " messaggi"));
        return Language.pick("Tienes ", "Hai ") + String.join(Language.pick(" y ", " e "), parts) + Language.pick(". Si quieres, dime «mensajes» y te los leo.", ". Di’ «messaggi» per ascoltarli.");
    }

    // ---- Help texts ----

    static String capabilities(String name) {
        if (Language.italian()) return (name.isEmpty() ? "Puoi" : name + ", puoi")
                + " chiedermi l’ora, la data, il meteo, le notizie, gli impegni, i farmaci di oggi o i messaggi. "
                + "Posso anche chiamare la tua famiglia, accendere la torcia o la radio e dirti dove sei. "
                + "Tocca il pulsante verde e dimmi cosa vuoi fare.";
        return (name.isEmpty() ? "" : name + ", ") + "puedes pedirme: la hora, qué día es, el tiempo, las noticias, "
                + "tus medicinas de hoy, tus mensajes, llamar a tu familia, la linterna, la radio "
                + "o dónde estás. Toca el botón verde y dímelo con tus palabras.";
    }

    static String fallback() {
        if (Language.italian()) return "Non ho capito. Prova a dire «che ore sono», «meteo» o «chiama» e il nome della persona. "
                + "Tocca il pulsante verde per riprovare.";
        return "Eso no lo sé hacer. Puedo decirte la hora, el tiempo y las noticias, "
                + "recordarte tus medicinas, llamar a tu familia, encender la linterna o decirte dónde estás. "
                + "Toca el botón verde y pídemelo.";
    }

    static String capitalize(String s) {
        return s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }
}
