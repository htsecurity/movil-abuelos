package org.abueloos.os;

import java.util.List;
import java.util.regex.Pattern;

import static org.abueloos.os.AskIntents.*;

/** Local interpretation of Italian questions. Who to call follows the same rules as in Spanish (AskCalls). */
final class ItalianIntents {
    private static final String[] HELP_SOFT = {"aiuto", "aiutami", "aiutatemi", "mi aiuti", "mi aiutate", "mi aiutino", "aiutateci"};
    /** «Aiutami a chiamare Anna» asks for a call, not for help. Not «aiuto, torna a chiamare Anna», nor «aiuto, mi passi Anna per chiamare»; and «aiutami a parlare» is help. */
    private static final Pattern HELP_TO_CALL = Pattern.compile("\\baiut\\w+ (?:lei |tu |voi |per favore |per piacere )?(?:a (?:tornare a )?(?:chiamare|telefonare|parlare con)|per chiamare)\\b");

    /** Never an agenda question, and with a call, help. */
    private static final String[] WORRIES = {"dolore", "febbre", "paura", "mi sento solo", "mi sento sola"};

    private ItalianIntents() {}

    private static Match answer(Kind kind) { return new Match(kind, -1, false); }

    static Match match(List<String> w, String utterance, List<Person> people) {
        AskPeople who = new AskPeople(people);
        List<String> said = who.said(utterance);
        if (AskDangers.said(w, said, who)) return AskCalls.help(said, who);
        if (hasAny(w, "dove sono", "dove mi trovo", "mi sono perso", "mi sono persa", "che via e questa",
                "in che via sono", "sono smarrito", "sono smarrita")) return hasAny(w, HELP_SOFT) ? AskCalls.help(said, who) : AskCalls.lost(said, who);
        if (AskCalls.asked(said, who)) {
            boolean asksHelp = hasAny(w, HELP_SOFT) && !HELP_TO_CALL.matcher(String.join(" ", w)).find();
            boolean worried = hasAny(w, WORRIES) || AskSafetyRules.match(String.join(" ", w)) != null;
            Match call = AskCalls.answer(said, who, asksHelp, worried);
            Match other = call.kind == Kind.CALL_WHO && AskCalls.isTold(said, who) ? rest(AskCalls.besides(w)) : call;
            return other.kind == Kind.UNKNOWN ? call : other;
        }
        if (hasAny(w, HELP_SOFT)) return AskCalls.help(said, who);
        return rest(w);
    }

    /** Everything that is not help nor a call. */
    private static Match rest(List<String> w) {
        if (hasAny(w, "torcia", "luce", "pila")) {
            if (hasAny(w, "spegni*", "spegnere", "togli", "disattiva")) return answer(Kind.TORCH_OFF);
            if (hasAny(w, "torcia", "accendi*", "accendere", "attiva", "fammi luce")) return answer(Kind.TORCH_ON);
        }
        if (hasAny(w, "ripeti*", "ripetere", "di nuovo", "piu piano", "piu lento", "non ho capito",
                "non ho sentito", "cosa hai detto", "che hai detto")) return answer(Kind.REPEAT);
        if (hasAny(w, "farmac*", "medicin*", "medicament*", "compress*", "pillol*", "pastigli*",
                "cosa devo prendere", "ho gia preso", "sciroppo")) return answer(Kind.MEDS);
        if (hasAny(w, "messagg*", "chiamate perse", "chiamata persa", "chi mi ha chiamato", "chi ha chiamato",
                "sms", "avvis*", "whatsapp")) return answer(Kind.MESSAGES);
        if (hasAny(w, "meteo", "che tempo", "il tempo", "previsioni", "piov*", "pioggia", "nevica*", "neve",
                "temporale", "sole", "vento", "freddo", "caldo", "ombrello", "temperatura", "gradi"))
            return new Match(Kind.WEATHER, -1, hasPhrase(w, "domani"));
        if (hasAny(w, "notizie", "giornale", "ultim ora", "telegiornale", "novita", "cronaca")) return answer(Kind.NEWS);
        if (hasAny(w, "batteria", "carica", "caricare", "ricaricare")) return answer(Kind.BATTERY);
        int part = hasAny(w, "mattina", "mattino", "stamattina", "stamane") ? PART_MORNING
                : hasAny(w, "pomeriggio") ? PART_AFTERNOON
                : hasAny(w, "sera", "stasera", "notte", "stanotte") ? PART_NIGHT : PART_NONE;
        int ahead = hasAny(w, "dopodomani", "dopo domani") ? 2 : hasPhrase(w, "domani") ? 1 :
                hasAny(w, "oggi", "stamattina", "stamane", "stasera", "stanotte", "questo pomeriggio",
                        "questa mattina", "questa sera", "questa notte") ? 0 : -1;
        String[] days = {"lunedi","martedi","mercoledi","giovedi","venerdi","sabato","domenica"};
        int weekday = 0;
        for (int i = 0; i < days.length; i++) if (hasPhrase(w, days[i])) weekday = i + 1;
        if (!hasAny(w, WORRIES) &&
                (hasAny(w, "agenda", "calendario", "appuntament*", "impegn*", "visita", "dentista", "compleanno",
                        "quando devo", "quando ho", "a che ora ho", "ho il medico", "ho il dottore")
                 || ((ahead >= 0 || weekday != 0 || hasPhrase(w, "settimana"))
                        && hasAny(w, "cosa ho", "che ho", "che cosa c e", "cosa devo fare", "ho qualcosa"))))
            return new Match(Kind.AGENDA, -1, ahead == 1, ahead, weekday, part);
        if (hasAny(w, "buongiorno", "buon giorno", "riepilogo", "la mia giornata", "come sara la giornata"))
            return answer(Kind.SUMMARY);
        boolean time = hasAny(w, "ora", "ore", "orario", "orologio");
        boolean date = hasAny(w, "giorno", "data", "mese", "che anno", "quanti ne abbiamo");
        if (date && time) return answer(Kind.TIME_AND_DATE);
        if (time) return answer(Kind.TIME);
        if (date) return answer(Kind.DATE);
        if (hasAny(w, "radio", "stazione radio", "ascoltare la musica")) return answer(Kind.RADIO);
        if (hasAny(w, "cosa posso chiederti", "che posso chiederti", "come funziona", "cosa puoi fare",
                "guida", "cosa sai fare", "cosa ti posso chiedere", "come si usa")) return answer(Kind.CAPABILITIES);
        if (hasAny(w, "grazie", "ti ringrazio")) return answer(Kind.THANKS);
        if (hasAny(w, "ciao", "salve", "buonasera", "buona sera", "buonanotte")) return answer(Kind.GREETING);
        return answer(Kind.UNKNOWN);
    }
}
