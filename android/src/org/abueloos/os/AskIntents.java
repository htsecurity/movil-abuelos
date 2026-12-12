package org.abueloos.os;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArraySet;

/**
 * PREGUNTAR: what did the person ask for? Pure Java (no Android), so it is unit-tested on the
 * JVM. Matching works on whole words of the normalized text (lower case, no accents, no
 * punctuation), never on substrings: "ahora" is not "hora" and "a tiempo" is not the weather.
 * The order of the checks matters: a fall or feeling ill first, then calls, then the rest.
 */
final class AskIntents {

    enum Kind {
        HELP, WHERE, CALL, CALL_WHO, TORCH_ON, TORCH_OFF, REPEAT, MEDS, MESSAGES, AGENDA, WEATHER, NEWS,
        SUMMARY, TIME_AND_DATE, TIME, DATE, BATTERY, RADIO, CAPABILITIES, THANKS, GREETING, UNKNOWN
    }

    /** A contact the person may call: index in the phone's list, name and relation as the family wrote them. */
    static final class Person {
        final int index;
        final String name;
        final String relation;

        Person(int index, String name, String relation) {
            this.index = index;
            this.name = name == null ? "" : name;
            this.relation = relation == null ? "" : relation;
        }
    }

    /** The part of a day asked about («esta tarde», «mañana por la noche»); PART_NONE for the whole day. */
    static final int PART_NONE = 0;
    static final int PART_MORNING = 1;
    static final int PART_AFTERNOON = 2;
    static final int PART_NIGHT = 3;

    /**
     * What was understood: the kind, the contact for CALL (index, -1 otherwise), "tomorrow" for
     * WEATHER and AGENDA, and for AGENDA the day asked about: dayAhead (0 today, 1 tomorrow, 2 the
     * day after; -1 none) or weekday (1 Monday … 7 Sunday; 0 none), and the part of that day
     * (PART_*). Neither day: the coming week, whatever part was said.
     */
    static final class Match {
        final Kind kind;
        final int contactIndex;
        final boolean tomorrow;
        final int dayAhead;
        final int weekday;
        final int part;

        Match(Kind kind, int contactIndex, boolean tomorrow) {
            this(kind, contactIndex, tomorrow, tomorrow ? 1 : -1, 0, PART_NONE);
        }

        Match(Kind kind, int contactIndex, boolean tomorrow, int dayAhead, int weekday, int part) {
            this.kind = kind;
            this.contactIndex = contactIndex;
            this.tomorrow = tomorrow;
            this.dayAhead = dayAhead;
            this.weekday = weekday;
            this.part = part;
        }
    }

    /** Words people add that never change the meaning ("oye", "por favor"...). */
    private static final Set<String> FILLERS = new CopyOnWriteArraySet<>(Arrays.asList(
            "oye", "oiga", "porfa", "porfavor", "eh", "ehh", "pues", "venga", "anda", "bueno", "mira"));

    private static final String[] CALL_VERBS = {
            "llama", "llamar", "llamame", "llamale", "llamala", "llamalo", "llamas", "llames", "llamarle",
            "llamarla", "telefonea", "telefonear", "marca", "marcar", "habla con", "hablar con", "pon con",
            "ponme con", "comunica con", "conecta con"};

    private static final String[] HELP = {
            "me he caido", "me caido", "me cai", "me he caio", "caido", "me encuentro mal", "me siento mal",
            "estoy mal", "estoy malo", "estoy mala", "me duele*", "me ahogo", "no puedo respirar", "socorro",
            "auxilio", "emergencia*", "ambulancia", "no puedo levantarme", "mareo",
            "mareado", "mareada", "me mareo", "llama al 112", "112", "urgencias"};

    /** Asking for help in general: a named contact to call wins over it ("ayúdame a llamar a mi hija"). */
    private static final String[] HELP_SOFT = {"ayuda", "ayudame", "necesito ayuda"};

    private static final String[] WHERE = {
            "donde estoy", "me he perdido", "estoy perdido", "estoy perdida", "no se donde estoy",
            "donde me encuentro", "en que calle estoy", "que calle es esta", "donde esta mi casa"};

    private AskIntents() {}

    /** Adds a word that never changes the meaning (normalized form: lower case, no accents). */
    static void addFiller(String word) {
        if (word != null && !word.trim().isEmpty()) FILLERS.add(word.trim().toLowerCase(Locale.ROOT));
    }

    // ---- Normalizing ----

    /** Lower case, accents and ñ folded ("año" -> "ano"), punctuation dropped, fillers removed. */
    static String normalize(String raw) {
        if (raw == null) return "";
        String s = Normalizer.normalize(raw.toLowerCase(Locale.ROOT), Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "")
                .replaceAll("[^a-z0-9 ]+", " ")
                .replaceAll("\\bpor favor\\b", " ")
                .trim();
        List<String> kept = new ArrayList<>();
        for (String w : s.split("\\s+")) {
            if (!w.isEmpty() && !FILLERS.contains(w)) kept.add(w);
        }
        return String.join(" ", kept);
    }

    static List<String> tokens(String normalized) {
        if (normalized.isEmpty()) return Collections.emptyList();
        return Arrays.asList(normalized.split(" "));
    }

    /**
     * True when the phrase's words appear one after another. A word ending in "*" matches any word
     * starting with it ("llov*" matches "llovera").
     */
    static boolean hasPhrase(List<String> words, String phrase) {
        String[] p = phrase.split(" ");
        for (int i = 0; i + p.length <= words.size(); i++) {
            boolean all = true;
            for (int j = 0; j < p.length && all; j++) all = wordMatches(words.get(i + j), p[j]);
            if (all) return true;
        }
        return false;
    }

    private static boolean wordMatches(String word, String pattern) {
        if (pattern.endsWith("*")) return word.startsWith(pattern.substring(0, pattern.length() - 1));
        return word.equals(pattern);
    }

    static boolean hasAny(List<String> words, String... phrases) {
        for (String p : phrases) if (hasPhrase(words, p)) return true;
        return false;
    }

    // ---- Matching ----

    static Match match(String utterance, List<Person> people) {
        List<String> w = tokens(normalize(utterance));
        if (w.isEmpty()) return simple(Kind.UNKNOWN);
        if (hasAny(w, WHERE)) return simple(Kind.WHERE);
        boolean callVerb = hasAny(w, CALL_VERBS);
        int who = findPerson(w, people);
        // Help shows two giant buttons (a named contact, or the first one, and 112); nothing is automatic.
        if (hasAny(w, HELP)) return new Match(Kind.HELP, who, false);
        if (callVerb) return who >= 0 ? new Match(Kind.CALL, who, false) : simple(Kind.CALL_WHO);
        if (hasAny(w, HELP_SOFT)) return new Match(Kind.HELP, who, false);
        Kind torch = torchKind(w);
        if (torch != null) return simple(torch);
        if (isRepeat(w)) return simple(Kind.REPEAT);
        if (hasAny(w, "pastilla*", "medicina*", "medicament*", "pildora*", "jarabe", "sintrom", "me he tomado",
                "me la he tomado", "me las he tomado", "tomarme", "tengo que tomar")) {
            return simple(Kind.MEDS);
        }
        if (hasAny(w, "mensaje*", "sms", "llamada perdida", "llamadas perdidas", "quien me ha llamado",
                "me ha llamado", "aviso*", "whatsapp")) {
            return simple(Kind.MESSAGES);
        }
        if (isWeather(w)) return new Match(Kind.WEATHER, -1, isTomorrow(w));
        if (hasAny(w, "noticia*", "periodico", "titulares", "telediario", "actualidad", "que ha pasado",
                "que pasa en el mundo", "que pasa en espana")) {
            return simple(Kind.NEWS);
        }
        if (isAgenda(w)) return new Match(Kind.AGENDA, -1, dayAhead(w) == 1, dayAhead(w), weekday(w), partOfDay(w));
        if (hasAny(w, "buenos dias", "buenas tardes", "buenas noches", "resumen", "que tengo hoy", "que hay hoy",
                "que toca hoy", "como va el dia", "mi dia", "que hago hoy")) {
            return simple(Kind.SUMMARY);
        }
        boolean time = hasAny(w, "hora", "horas", "que horas", "las cuantas");
        boolean date = hasAny(w, "que dia", "dia es hoy", "a cuantos estamos", "a que estamos", "fecha", "que mes",
                "en que mes", "que ano", "festivo", "fiesta", "dia de la semana");
        if (time && date) return simple(Kind.TIME_AND_DATE);
        if (time) return simple(Kind.TIME);
        if (date) return simple(Kind.DATE);
        if (hasAny(w, "bateria", "carga", "cargar", "cargado", "pila")) return simple(Kind.BATTERY);
        if (hasAny(w, "radio", "emisora", "cope", "rne", "cadena ser", "radio nacional", "radio clasica")) {
            return simple(Kind.RADIO);
        }
        if (hasAny(w, "que puedo pedirte", "que puedes hacer", "que sabes hacer", "que sabes", "para que sirves",
                "como funciona", "como te uso", "que te pido", "que te puedo pedir")) {
            return simple(Kind.CAPABILITIES);
        }
        if (hasAny(w, "gracias", "muchas gracias")) return simple(Kind.THANKS);
        if (hasAny(w, "hola", "buenas")) return simple(Kind.GREETING);
        return simple(Kind.UNKNOWN);
    }

    private static Match simple(Kind k) {
        return new Match(k, -1, false);
    }

    private static Kind torchKind(List<String> w) {
        boolean torch = hasAny(w, "linterna", "linternas");
        boolean light = hasAny(w, "luz", "luces");
        boolean off = hasAny(w, "apaga*", "quita*", "quitame");
        boolean on = hasAny(w, "enciende*", "pon", "ponme", "dame", "necesito", "enciendeme", "prende*", "da");
        if (torch) return off ? Kind.TORCH_OFF : Kind.TORCH_ON;
        if (light && off) return Kind.TORCH_OFF;
        if (light && on) return Kind.TORCH_ON;
        return null;
    }

    private static boolean isRepeat(List<String> w) {
        return hasAny(w, "repite", "repitelo", "repiteme", "repetir", "otra vez", "mas despacio", "mas alto",
                "no te he entendido", "no te entiendo", "no te he oido", "no te oigo", "como dices", "que has dicho",
                "que dices");
    }

    private static boolean isWeather(List<String> w) {
        if (hasAny(w, "llov*", "llue*", "lluvia", "paragua*", "abrigo", "abrigarme", "abrigo", "frio", "calor",
                "temperatura", "grados", "nieva", "nevar*", "nieve", "tormenta", "viento", "que tiempo",
                "el tiempo", "tiempo hace", "tiempo va", "tiempo hara", "va a hacer", "hara bueno", "hace bueno",
                "hace sol")) {
            return !hasAny(w, "a tiempo", "cuanto tiempo", "mucho tiempo", "poco tiempo", "al tiempo", "tiempo libre",
                    "hace mucho", "hace poco") || hasAny(w, "llov*", "llue*", "paragua*", "frio", "calor");
        }
        return hasAny(w, "tiempo") && !hasAny(w, "a tiempo", "cuanto tiempo", "mucho tiempo", "poco tiempo",
                "al tiempo", "tiempo libre");
    }

    private static final String[] WEEKDAYS = {"lunes", "martes", "miercoles", "jueves", "viernes", "sabado", "domingo"};

    /** Who or what she may have an appointment with: «¿tengo médico mañana?». */
    private static final String[] APPOINTMENTS = {
            "medico", "medica", "doctor", "doctora", "dentista", "analisis", "enfermera", "enfermero", "fisio",
            "rehabilitacion", "podologo", "podologa", "oculista", "peluqueria", "peluquero", "peluquera", "revision",
            "misa", "visita"};

    /**
     * Feeling ill, afraid or alone: never an agenda question, even with «¿qué tengo esta noche?» in it
     * (PREGUNTAR's fallback answers instead). Not «solo» alone: «¿solo tengo el médico mañana?».
     */
    private static final String[] WORRIES = {
            "fiebre", "miedo", "fatal", "estoy sola", "estoy solo", "estoy mal", "me encuentro mal",
            "me siento mal", "me siento sola", "me siento solo"};

    /**
     * Her agenda: «¿qué tengo mañana?», «¿qué tengo para mañana?», «¿qué tengo el jueves?», «¿tengo
     * médico mañana?», «¿a qué hora tengo el médico?», «¿tengo alguna cita?», «¿qué tengo apuntado?»,
     * «¿cuándo es el cumpleaños de Pilar?», «¿qué tengo esta tarde?», «¿… mañana por la noche?». Not
     * «agenda» alone (her phone book is also called that), not «médico» alone, and not «hoy es mi
     * cumpleaños». Never with the battery, a holiday, pain or another worry (WORRIES)
     * («¿cuándo tengo que cargar el móvil?», «¿cuándo es la fiesta?», «doctor, tengo mucho dolor»,
     * «tengo fiebre esta noche, ¿qué hago?»).
     */
    private static boolean isAgenda(List<String> w) {
        if (hasAny(w, "bateria", "carga", "cargar", "cargado", "pila", "fiesta", "festivo", "dolor", "duele*")
                || hasAny(w, WORRIES)) {
            return false;
        }
        if (hasAny(w, "calendario", "cita", "citas", "apuntado", "apuntada", "apuntados", "apuntadas",
                "a que hora tengo", "a que hora es el", "a que hora es la", "cuando tengo", "cuando es el",
                "cuando es la")) {
            return true;
        }
        if (hasPhrase(w, "cumpleanos")) return !hasPhrase(w, "mi cumpleanos") || hasAny(w, "cuando", "cuantos");
        // «¿Qué tengo hoy?» alone stays the day's summary; «esta tarde», «hoy por la noche» are her agenda.
        boolean someDay = dayAhead(w) >= 1 || weekday(w) > 0 || hasAny(w, "esta semana", "la semana")
                || (dayAhead(w) == 0 && partsSaid(w) != 0);
        if (someDay && hasAny(w, "que tengo", "tengo algo", "que hay", "que toca", "que hago", "que tengo que hacer")) {
            return true;
        }
        return hasPhrase(w, "tengo") && hasAny(w, APPOINTMENTS);
    }

    /**
     * 0 for «hoy» (and «esta mañana», «esta tarde», «esta noche»), 1 for «mañana» as the day after (also «mañana por la mañana», but not «esta
     * mañana» or «por la mañana» alone), 2 for «pasado mañana»; -1 when no day is said.
     */
    static int dayAhead(List<String> w) {
        if (hasPhrase(w, "pasado manana")) return 2;
        for (int i = 0; i < w.size(); i++) {
            if (!"manana".equals(w.get(i))) continue;
            String before = i > 0 ? w.get(i - 1) : "";
            if (!"la".equals(before) && !"esta".equals(before) && !"pasado".equals(before)) return 1;
        }
        return hasAny(w, "hoy", "esta manana", "esta tarde", "esta noche") ? 0 : -1;
    }

    /**
     * The part of the day said, only in its set phrases: «esta / por la / a la / en la» + «mañana /
     * tarde / noche» («llegar tarde», «se me hace tarde», «toda la noche», «a las diez de la noche» and
     * «buenas tardes» are no part). PART_NONE, the whole day, when none or more than one is said («esta mañana y esta
     * tarde»), or when today and another day are both said («esta noche y mañana»): when unsure, the
     * whole day, so nothing booked is ever left out.
     */
    static int partOfDay(List<String> w) {
        boolean today = hasAny(w, "hoy", "esta manana", "esta tarde", "esta noche");
        if (today && (dayAhead(w) >= 1 || weekday(w) > 0)) return PART_NONE;
        switch (partsSaid(w)) {
            case 1: return PART_MORNING;
            case 2: return PART_AFTERNOON;
            case 4: return PART_NIGHT;
            default: return PART_NONE;
        }
    }

    /** Not «de la»: «me acuesto a las diez de la noche» or «a las siete de la mañana» is a clock time. */
    private static final String[] PART_LEADS = {"esta", "por la", "a la", "en la"};
    private static final String[] PART_WORDS = {"manana", "tarde", "noche"};

    /** Bits of the parts said in their set phrases: 1 morning, 2 afternoon, 4 night. */
    private static int partsSaid(List<String> w) {
        int bits = 0;
        for (int p = 0; p < PART_WORDS.length; p++) {
            for (String lead : PART_LEADS) if (hasPhrase(w, lead + " " + PART_WORDS[p])) bits |= 1 << p;
        }
        return bits;
    }

    /** 1 (Monday) … 7 (Sunday) when a day of the week is said, else 0. */
    static int weekday(List<String> w) {
        for (int i = 0; i < WEEKDAYS.length; i++) if (hasPhrase(w, WEEKDAYS[i])) return i + 1;
        return 0;
    }

    /** "mañana" as the day after, not "esta mañana" / "por la mañana" (see dayAhead). */
    private static boolean isTomorrow(List<String> w) {
        return dayAhead(w) == 1;
    }

    // ---- Who to call ----

    /** Index of the contact the words name (by name or relation, forgiving small speech errors), or -1. */
    static int findPerson(List<String> words, List<Person> people) {
        int best = -1;
        int bestScore = 0;
        for (Person p : people) {
            int score = Math.max(scoreWords(words, p.name), scoreWords(words, p.relation));
            if (score > bestScore) {
                bestScore = score;
                best = p.index;
            }
        }
        return best;
    }

    /** 2 = a word of the label heard exactly, 1 = heard with a small error, 0 = not heard. */
    private static int scoreWords(List<String> words, String label) {
        int score = 0;
        for (String part : tokens(normalize(label))) {
            if (part.length() < 3 || "con".equals(part) || "los".equals(part) || "las".equals(part)) continue;
            String stem = singular(part);
            for (String w : words) {
                String ws = singular(w);
                if (ws.equals(stem)) return 2;
                if (stem.length() >= 4 && Math.abs(ws.length() - stem.length()) <= 1
                        && distance(ws, stem) <= (stem.length() >= 7 ? 2 : 1)) score = 1;
            }
        }
        return score;
    }

    /** "hijos" -> "hijo", "nietas" -> "nieta": the family often writes the relation in plural. */
    private static String singular(String w) {
        return w.length() > 4 && w.endsWith("s") ? w.substring(0, w.length() - 1) : w;
    }

    /** Levenshtein distance (short words only). */
    static int distance(String a, String b) {
        int[] prev = new int[b.length() + 1];
        int[] cur = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) prev[j] = j;
        for (int i = 1; i <= a.length(); i++) {
            cur[0] = i;
            for (int j = 1; j <= b.length(); j++) {
                int cost = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                cur[j] = Math.min(Math.min(cur[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost);
            }
            int[] t = prev;
            prev = cur;
            cur = t;
        }
        return prev[b.length()];
    }
}
