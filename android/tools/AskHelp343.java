package org.abueloos.os;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * What 3.4.3 (commit 933a35d) answered with help, copied as it was published: its words, its order and its way of cleaning
 * a sentence. It is the floor AskFloorSelfTest measures against, so nothing here follows the app: do not touch it.
 */
final class AskHelp343 {
    private static final List<String> FILLERS = Arrays.asList("oye", "oiga", "porfa", "porfavor", "eh", "ehh", "pues", "venga", "anda", "bueno", "mira");

    private static final String[] WHERE_ES = {
            "donde estoy", "me he perdido", "estoy perdido", "estoy perdida", "no se donde estoy",
            "donde me encuentro", "en que calle estoy", "que calle es esta", "donde esta mi casa"};
    private static final String[] HELP_ES = {
            "me he caido", "me caido", "me cai", "me he caio", "caido", "me encuentro mal", "me siento mal",
            "estoy mal", "estoy malo", "estoy mala", "me duele*", "me ahogo", "no puedo respirar", "socorro",
            "auxilio", "emergencia*", "ambulancia", "no puedo levantarme", "mareo",
            "mareado", "mareada", "me mareo", "llama al 112", "112", "urgencias"};
    private static final String[] CALL_ES = {
            "llama", "llamar", "llamame", "llamale", "llamala", "llamalo", "llamas", "llames", "llamarle",
            "llamarla", "telefonea", "telefonear", "marca", "marcar", "habla con", "hablar con", "pon con",
            "ponme con", "comunica con", "conecta con"};
    private static final String[] SOFT_ES = {"ayuda", "ayudame", "necesito ayuda"};

    private static final String[] WHERE_IT = {
            "dove sono", "dove mi trovo", "mi sono perso", "mi sono persa", "che via e questa",
            "in che via sono", "sono smarrito", "sono smarrita"};
    private static final String[] HELP_IT = {
            "sono cadut*", "non mi alzo", "non posso alzarmi", "non riesco ad alzarmi",
            "sto male", "mi sento male", "mi sento malissimo", "ho un dolore", "mi fa male",
            "non respiro", "non riesco a respirare", "ho le vertigini", "mi gira la testa",
            "soccorso", "emergenza", "ambulanza", "112", "centododici"};
    private static final String[] CALL_IT = {
            "chiamami", "chiama", "chiamare", "telefona", "telefonare", "parlare con", "chiameresti",
            "metti in contatto con", "fai una chiamata"};
    private static final String[] SOFT_IT = {"aiuto", "aiutami", "ho bisogno di aiuto"};

    private AskHelp343() {}

    /** 3.4.3 showed the two help keys. */
    static boolean isHelp(String utterance) {
        List<String> w = words(utterance);
        boolean it = Language.italian();
        if (w.isEmpty() || hasAny(w, it ? WHERE_IT : WHERE_ES)) return false;
        return hasAny(w, it ? HELP_IT : HELP_ES) || (!hasAny(w, it ? CALL_IT : CALL_ES) && hasAny(w, it ? SOFT_IT : SOFT_ES));
    }

    /** Every phrase of its help, with the words each «*» stood for. */
    static List<String> phrases() {
        List<String> out = new ArrayList<>();
        for (String[] some : Language.italian() ? new String[][]{HELP_IT, SOFT_IT} : new String[][]{HELP_ES, SOFT_ES}) {
            for (String p : some) {
                String stem = p.replace("*", "");
                if (stem.equals(p)) out.add(p);
                else for (String end : stem.endsWith("duele") ? new String[]{"", "n"} : stem.endsWith("cadut") ? new String[]{"a", "o", "i"} : new String[]{"", "s"}) out.add(stem + end);
            }
        }
        return out;
    }

    private static List<String> words(String raw) {
        String s = Normalizer.normalize(raw.toLowerCase(Locale.ROOT), Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "")
                .replaceAll("[^a-z0-9 ]+", " ")
                .replaceAll("\\bpor favor\\b", " ")
                .trim();
        List<String> kept = new ArrayList<>();
        for (String w : s.split("\\s+")) if (!w.isEmpty() && !FILLERS.contains(w)) kept.add(w);
        return kept;
    }

    private static boolean hasAny(List<String> words, String[] phrases) {
        for (String p : phrases) if (hasPhrase(words, p)) return true;
        return false;
    }

    private static boolean hasPhrase(List<String> words, String phrase) {
        String[] p = phrase.split(" ");
        for (int i = 0; i + p.length <= words.size(); i++) {
            boolean all = true;
            for (int j = 0; j < p.length && all; j++) {
                String w = words.get(i + j);
                all = p[j].endsWith("*") ? w.startsWith(p[j].substring(0, p[j].length() - 1)) : w.equals(p[j]);
            }
            if (all) return true;
        }
        return false;
    }
}
