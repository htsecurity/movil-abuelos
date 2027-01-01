package org.abueloos.os;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * PREGUNTAR: turns the MET Norway hourly forecast into plain Spanish with practical advice
 * (umbrella when it rains, coat below 12 degrees). Pure Java: the Android side parses the JSON
 * into {@link Point}s, everything here is unit-tested on the JVM. Times are UTC in the data and
 * the day is the phone's.
 */
final class AskForecast {
    /** Below this the advice is to put a coat on (brief: coat if < 12 C). */
    static final int COAT_BELOW_C = 12;
    static final int VERY_COLD_BELOW_C = 5;
    static final int HOT_FROM_C = 32;
    /** Rain in an hour that counts (mm); drizzle under this is ignored. */
    static final double RAIN_MM = 0.2;
    private static final int DAY_FROM_HOUR = 8;
    private static final int DAY_UNTIL_HOUR = 21;

    /** One forecast hour: start (epoch ms, UTC), temperature, rain in that hour (mm) and MET symbol code. */
    static final class Point {
        final long epochMs;
        final double tempC;
        final double rainMm;
        final String symbol;

        Point(long epochMs, double tempC, double rainMm, String symbol) {
            this.epochMs = epochMs;
            this.tempC = tempC;
            this.rainMm = rainMm;
            this.symbol = symbol == null ? "" : symbol;
        }
    }

    /** What one day looks like: min/max, main sky, whether and when it rains, and the hour now. */
    static final class Day {
        final int min;
        final int max;
        final String sky;
        final String rainWhen;   // "" when it does not rain
        final boolean snow;
        final boolean storm;
        final Integer nowTemp;   // null for tomorrow
        final String nowSky;

        Day(int min, int max, String sky, String rainWhen, boolean snow, boolean storm, Integer nowTemp, String nowSky) {
            this.min = min;
            this.max = max;
            this.sky = sky;
            this.rainWhen = rainWhen;
            this.snow = snow;
            this.storm = storm;
            this.nowTemp = nowTemp;
            this.nowSky = nowSky;
        }

        boolean rains() {
            return !rainWhen.isEmpty();
        }
    }

    private AskForecast() {}

    // ---- Symbols ----

    /** MET Norway symbol code ("lightrainshowers_day") in plain Spanish ("chubascos flojos"). */
    static String sky(String symbol) {
        String s = symbol.replace("_day", "").replace("_night", "").replace("_polartwilight", "");
        if (s.contains("thunder")) return "tormenta";
        if (s.contains("sleet")) return "aguanieve";
        if (s.contains("snow")) return s.startsWith("heavy") ? "mucha nieve" : "nieve";
        if (s.contains("rainshowers")) return s.startsWith("light") ? "chubascos flojos" : "chubascos";
        if (s.contains("rain")) {
            if (s.startsWith("light")) return "lluvia floja";
            return s.startsWith("heavy") ? "lluvia fuerte" : "lluvia";
        }
        switch (s) {
            case "clearsky": return "despejado";
            case "fair": return "casi despejado";
            case "partlycloudy": return "nubes y claros";
            case "cloudy": return "nublado";
            case "fog": return "niebla";
            default: return "";
        }
    }

    private static boolean isWet(String symbol) {
        return symbol.contains("rain") || symbol.contains("sleet") || symbol.contains("snow") || symbol.contains("thunder");
    }

    // ---- Summarising a day ----

    /** Today or tomorrow on the phone's calendar; null without data. */
    static Day day(List<Point> points, boolean tomorrow, long nowMs) {
        LocalDate today = PhoneZone.at(nowMs).toLocalDate();
        return summarize(points, tomorrow ? today.plusDays(1) : today, nowMs);
    }

    /** The day of {@code date} (the phone's), from {@code nowMs} on when it is today; null without data. */
    static Day summarize(List<Point> points, LocalDate date, long nowMs) {
        List<Point> hours = new ArrayList<>();
        Point current = null;
        for (Point p : points) {
            LocalDateTime t = PhoneZone.at(p.epochMs);
            if (!t.toLocalDate().equals(date)) continue;
            if (p.epochMs + 3_600_000L <= nowMs) continue; // that hour is over
            hours.add(p);
            if (current == null) current = p;
        }
        if (hours.isEmpty()) return null;
        boolean isToday = PhoneZone.at(nowMs).toLocalDate().equals(date);
        double min = Double.MAX_VALUE;
        double max = -Double.MAX_VALUE;
        Map<String, Integer> skyCount = new HashMap<>();
        boolean morning = false;
        boolean afternoon = false;
        boolean night = false;
        boolean snow = false;
        boolean storm = false;
        for (Point p : hours) {
            int h = PhoneZone.at(p.epochMs).getHour();
            min = Math.min(min, p.tempC);
            max = Math.max(max, p.tempC);
            boolean daytime = h >= DAY_FROM_HOUR && h < DAY_UNTIL_HOUR;
            if (daytime || hours.size() < 4) skyCount.merge(sky(p.symbol), 1, Integer::sum);
            if (p.rainMm >= RAIN_MM || isWet(p.symbol)) {
                if (h >= 7 && h < 14) morning = true;
                else if (h >= 14 && h < 21) afternoon = true;
                else night = true;
            }
            snow |= p.symbol.contains("snow") || p.symbol.contains("sleet");
            storm |= p.symbol.contains("thunder");
        }
        String sky = mostCommon(skyCount);
        return new Day((int) Math.round(min), (int) Math.round(max), sky, rainWhen(morning, afternoon, night),
                snow, storm, isToday ? (int) Math.round(current.tempC) : null, isToday ? sky(current.symbol) : "");
    }

    private static String mostCommon(Map<String, Integer> counts) {
        String best = "";
        int n = 0;
        for (Map.Entry<String, Integer> e : counts.entrySet()) {
            if (!e.getKey().isEmpty() && e.getValue() > n) {
                best = e.getKey();
                n = e.getValue();
            }
        }
        return best;
    }

    private static String rainWhen(boolean morning, boolean afternoon, boolean night) {
        if (morning && afternoon) return "todo el día";
        if (morning) return "por la mañana";
        if (afternoon) return "por la tarde";
        if (night) return "por la noche";
        return "";
    }

    // ---- Sentences ----

    /** Full answer for "¿qué tiempo hace?" (today) or "¿y mañana?" (tomorrow). */
    static String spoken(Day d, boolean tomorrow, String place) {
        if (Language.italian()) return italianWeather(d, tomorrow, place, false);
        if (d == null) return "Ahora mismo no tengo el tiempo. Prueba otra vez dentro de un rato.";
        String where = place == null || place.isEmpty() ? "" : " en " + place;
        StringBuilder sb = new StringBuilder();
        if (tomorrow) {
            sb.append("Mañana").append(where).append(": ").append(skyOr(d.sky, "tiempo variable"))
                    .append(", con máxima de ").append(d.max).append(" grados y mínima de ").append(d.min).append(". ");
        } else {
            sb.append("Ahora").append(where).append(" hace ").append(d.nowTemp).append(" grados");
            if (!d.nowSky.isEmpty()) sb.append(" y está ").append(withArticle(d.nowSky));
            sb.append(". Lo que queda de hoy, entre ").append(d.min).append(" y ").append(d.max).append(" grados. ");
        }
        sb.append(rainSentence(d, tomorrow)).append(' ').append(advice(d, tomorrow));
        return sb.toString().trim();
    }

    /** One sentence for the day summary: "Hoy, nubes y claros, entre 3 y 14 grados; no va a llover." */
    static String oneLine(Day d) {
        if (d == null) return "";
        if (Language.italian()) return italianWeather(d, false, "", true);
        String rain = d.rains() ? "va a llover " + d.rainWhen : "no va a llover";
        return "El tiempo de hoy: " + skyOr(d.sky, "variable") + ", entre " + d.min + " y " + d.max
                + " grados; " + rain + ". " + advice(d, false);
    }

    private static String rainSentence(Day d, boolean tomorrow) {
        String when = tomorrow ? "Mañana" : "Hoy";
        if (d.storm) return "Puede haber tormenta " + d.rainWhen + ".";
        if (d.snow) return "Puede nevar " + d.rainWhen + ".";
        if (d.rains()) return "Va a llover " + d.rainWhen + ".";
        return when + " no va a llover.";
    }

    /** Umbrella if it rains, coat below 12 degrees, water if it is very hot; "" when nothing applies. */
    static String advice(Day d, boolean tomorrow) {
        List<String> tips = new ArrayList<>();
        if (d.rains() || d.snow || d.storm) tips.add("coge el paraguas si sales");
        int coldest = d.nowTemp == null || tomorrow ? d.min : Math.min(d.nowTemp, d.max);
        if (coldest < VERY_COLD_BELOW_C) tips.add("abrígate mucho, que hace mucho frío");
        else if (coldest < COAT_BELOW_C) tips.add("ponte el abrigo, que hace fresco");
        if (d.max >= HOT_FROM_C) tips.add("bebe agua y no salgas en las horas de más sol");
        if (tips.isEmpty()) return "";
        return AskSayings.capitalize(String.join(" y ", tips)) + ".";
    }

    // Weather symbols are shared with AskScreen. Translate only at the speech boundary.
    private static String italianSky(String sky) {
        switch (sky) {
            case "tormenta": return "temporale";
            case "aguanieve": return "nevischio";
            case "nieve": return "neve";
            case "mucha nieve": return "neve intensa";
            case "chubascos flojos": return "deboli rovesci";
            case "chubascos": return "rovesci";
            case "lluvia floja": return "pioggia leggera";
            case "lluvia fuerte": return "pioggia forte";
            case "lluvia": return "pioggia";
            case "despejado": return "cielo sereno";
            case "casi despejado": return "cielo quasi sereno";
            case "nubes y claros": return "nuvole e schiarite";
            case "nublado": return "cielo nuvoloso";
            case "niebla": return "nebbia";
            default: return "tempo variabile";
        }
    }

    private static String italianWeather(Day day, boolean tomorrow, String place, boolean brief) {
        if (day == null) return "Non riesco a controllare il meteo. Riprova tra poco.";
        String where = place == null || place.isEmpty() ? "" : " a " + place;
        StringBuilder out = new StringBuilder(tomorrow ? "Domani" : "Oggi").append(where).append(", ");
        out.append(italianSky(day.sky)).append(". Minima di ").append(day.min)
                .append(day.min == 1 ? " grado" : " gradi").append(" e massima di ").append(day.max)
                .append(day.max == 1 ? " grado." : " gradi.");
        if (!brief && !tomorrow && day.nowTemp != null)
            out.append(" Ora ci sono ").append(day.nowTemp).append(" gradi, ").append(italianSky(day.nowSky)).append(".");
        String period = "por la mañana".equals(day.rainWhen) ? " di mattina"
                : "por la tarde".equals(day.rainWhen) ? " nel pomeriggio"
                : "por la noche".equals(day.rainWhen) ? " di sera"
                : "todo el día".equals(day.rainWhen) ? " per tutto il giorno" : "";
        if (day.storm || day.snow || day.rains()) {
            out.append(day.storm ? " Possibili temporali" : day.snow ? " Può nevicare" : " È prevista pioggia")
                    .append(period).append(". Se esci, porta l’ombrello.");
        } else out.append(" Non è prevista pioggia.");
        int coldest = day.nowTemp == null || tomorrow ? day.min : Math.min(day.nowTemp, day.max);
        if (coldest < VERY_COLD_BELOW_C) out.append(" Fa molto freddo. Copriti bene.");
        else if (coldest < COAT_BELOW_C) out.append(" Fa fresco. Porta il cappotto.");
        if (day.max >= HOT_FROM_C) out.append(" Bevi acqua ed evita di uscire nelle ore più calde.");
        return out.toString();
    }

    private static String skyOr(String sky, String other) {
        return sky.isEmpty() ? other : sky;
    }

    /** "despejado" -> "despejado"; "niebla" -> "con niebla"; "lluvia" -> "lloviendo". */
    private static String withArticle(String sky) {
        if (sky.contains("lluvia") || sky.contains("chubascos")) return "lloviendo";
        if (sky.equals("nieve") || sky.equals("mucha nieve")) return "nevando";
        if (sky.equals("nubes y claros")) return "con nubes y claros";
        if (sky.equals("niebla") || sky.equals("tormenta") || sky.equals("aguanieve")) return "con " + sky;
        return sky;
    }
}
