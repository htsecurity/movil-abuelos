package org.abueloos.os;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What hurts her, and what happens to somebody at home or to the house, by the words of {@link AskDangerWords} and by who
 * they are said of. PREGUNTAR then shows help, with 112, and dials nobody. In doubt it is a danger: a glass that fell is
 * not, nor a fire on the television. What 3.4.3 took for help always is. Pure Java, on the words of {@link AskPeople#said}.
 */
final class AskDangers {
    /** People that are no relation. */
    private static final Set<String> PEOPLE = new HashSet<>(Arrays.asList("bebe", "persona", "hombre", "anciano", "anciana", "abuelito", "abuelita",
            "yayo", "yaya", "nene", "nena", "crio", "cria", "pobre", "bambino", "bambina", "bimbo", "bimba", "bambini", "bimbi", "uomo", "donna", "anziano", "anziana",
            "ragazzo", "ragazza", "povero", "poverino", "poverina"));
    /** What a sentence about the television ends with: «en la tele hay fuego y me he caído». */
    private static final Pattern CLAUSE = Pattern.compile("\\b(?:y|pero|porque|(?<!\\bc )e|ma|perche)\\b");
    /** Before «el gato no se mueve»: it is about the cat. */
    private static final Set<String> CLAUSE_STARTS = new HashSet<>(Arrays.asList("que", "y", "pero", "porque", "che", "e", "ma", "perche"));

    private static final Pattern TO_ME = Pattern.compile("\\b(?:me|nos|mi|ci)\\b");
    private static final Pattern TO_THEM = Pattern.compile("\\b(?:les?|gli)\\b");
    private static final Set<String> I_HAVE = new HashSet<>(Arrays.asList("he", "ho", "sto"));
    /** In Italian whoever she wants told comes with no «a». */
    private static final Set<String> TELL = new HashSet<>(Arrays.asList("avvisa", "avvisi", "avvisate", "avvisare", "cerca", "cercate", "voglio"));
    private static final Set<String> WANT = new HashSet<>(Arrays.asList("quiero", "necesito", "voglio"));

    private AskDangers() {}

    /**
     * She or somebody at home is in danger, or the house.
     *
     * @param plain all she said, as {@link AskIntents#normalize} leaves it: no name of hers hides a word of the floor there
     */
    static boolean said(List<String> plain, List<String> words, AskPeople who) {
        if (isEveryday(words, who)) return false;
        return isAlways(plain) || isWorse(words, who) || !silent(real(words, who), who).isEmpty();
    }

    /** The floor: nothing else she says takes it away. */
    private static boolean isAlways(List<String> words) {
        return AskDangerWords.now().always.matcher(String.join(" ", words)).find();
    }

    /** There is more than «no responde»: with that alone he may only be away from the telephone. */
    static boolean isWorse(List<String> words, AskPeople who) {
        AskDangerWords lex = AskDangerWords.now();
        List<String> real = real(words, who);
        String text = String.join(" ", real);
        return isAlways(words) || lex.her.matcher(text).find() || isThere(text, lex) || isAnybody(real, lex.cannot, who) || !whose(real, lex.hurt, false, who).isEmpty()
                || !partner(real, lex.partner, false, who).isEmpty();
    }

    /** Where whoever cannot answer is said: «mi marido no respira». */
    static List<Integer> cannotAnswer(List<String> words, AskPeople who) {
        List<String> real = real(words, who);
        List<Integer> out = claimed(real, AskDangerWords.now().cannot, true, Claim.THEIRS, who);
        out.addAll(silent(real, who));
        return out;
    }

    /** And also who is hurt or ill: they may answer, but are the last to call when she asks for nobody. */
    static List<Integer> hurt(List<String> words, AskPeople who) {
        List<String> real = real(words, who);
        List<Integer> out = cannotAnswer(words, who);
        out.addAll(claimed(real, AskDangerWords.now().hurt, false, Claim.THEIRS, who));
        out.addAll(partner(real, AskDangerWords.now().partner, false, who));
        return out;
    }

    /** Where somebody is said who may be the one who is hurt, or only whoever she wants told: «avisa a mi hija, se ha caído». */
    static List<Integer> perhapsHurt(List<String> words, AskPeople who) {
        List<String> real = real(words, who);
        List<Integer> out = claimed(real, AskDangerWords.now().cannot, true, Claim.PERHAPS, who);
        out.addAll(claimed(real, AskDangerWords.now().hurt, false, Claim.PERHAPS, who));
        return out;
    }

    /** The same words, each in its place, with a dot for those that are no danger here. */
    private static List<String> real(List<String> words, AskPeople who) {
        String text = String.join(" ", words);
        Matcher m = AskDangerWords.now().harmless.matcher(text);
        StringBuilder out = new StringBuilder();
        int from = 0;
        while (m.find()) {
            out.append(text, from, m.start()).append(m.group().replaceAll("\\w+", "."));
            from = m.end();
        }
        return withoutPromises(AskIntents.tokens(out.append(text.substring(from)).toString()), who);
    }

    /** «Mañana me puede ayudar mi nieto»: only who is left. */
    private static List<String> withoutPromises(List<String> words, AskPeople who) {
        if (words.stream().noneMatch(w -> w.startsWith("ayudar") || w.startsWith("aiutar"))) return words;
        List<String> marked = new ArrayList<>();
        for (String w : words) marked.add(!isPerson(w, who) ? w : isKin(w) ? AskDangerWords.KIN : AskDangerWords.NAME);
        String text = String.join(" ", marked);
        List<String> out = new ArrayList<>(words);
        for (Matcher m = AskDangerWords.now().promised.matcher(text); m.find(); ) {
            int start = AskIntents.tokens(text.substring(0, m.start()).trim()).size();
            int end = start + AskIntents.tokens(m.group()).size();
            for (int i = start; i < end; i++) if (!isPerson(words.get(i), who)) out.set(i, ".");
        }
        return out;
    }

    /** The house, blood or an intruder, but on the television. */
    private static boolean isThere(String text, AskDangerWords lex) {
        for (Matcher m = lex.there.matcher(text); m.find(); ) {
            int start = 0;
            int end = text.length();
            for (Matcher c = CLAUSE.matcher(text); c.find(); ) {
                if (c.end() <= m.start()) start = c.end();
                else if (c.start() >= m.end() && end == text.length()) end = c.start();
            }
            if (!lex.onTv.matcher(text.substring(start, end)).find()) return true;
        }
        return false;
    }

    private static List<Integer> silent(List<String> words, AskPeople who) {
        return partner(words, AskDangerWords.now().silent, true, who);
    }

    private static List<Integer> partner(List<String> words, Pattern phrase, boolean cannot, AskPeople who) {
        List<Integer> out = whose(words, phrase, cannot, who);
        out.removeIf(i -> !isCouple(words, i, who));
        return out;
    }

    /** «Mi marido», «mi marido Paco», or Paco, saved as her husband. */
    private static boolean isCouple(List<String> words, int i, AskPeople who) {
        AskWords lex = AskWords.now();
        if (lex.couples.contains(words.get(i)) || (i > 0 && lex.couples.contains(words.get(i - 1)) && isSame(words.get(i - 1), words.get(i), who))) return true;
        List<Integer> named = who.named(words.get(i));
        return lex.couples.stream().anyMatch(c -> !Collections.disjoint(named, who.named(c)));
    }

    /** «Mi marido Paco». Not «llama a mi marido, Rosa no responde». */
    private static boolean isSame(String couple, String name, AskPeople who) {
        List<Integer> one = who.named(couple);
        List<Integer> other = who.named(name);
        return one.isEmpty() || other.isEmpty() ? !AskWords.now().differ(couple, name) : !Collections.disjoint(one, other);
    }

    // ---- Who it is about ----

    /** NOBODY: «no respira», with nobody named. THING: «el gato no se mueve», «se ha cortado la luz». */
    private static final int NOBODY = -1;
    private static final int THING = -2;

    /** «No respira», of somebody or with nobody named. */
    private static boolean isAnybody(List<String> words, Pattern phrase, AskPeople who) {
        String text = String.join(" ", words);
        for (Matcher m = phrase.matcher(text); m.find(); ) if (subject(words, text, m, true, who) != THING) return true;
        return false;
    }

    /** For each of these phrases, where the person it is about is said. */
    private static List<Integer> whose(List<String> words, Pattern phrase, boolean cannot, AskPeople who) {
        List<Integer> out = new ArrayList<>();
        String text = String.join(" ", words);
        for (Matcher m = phrase.matcher(text); m.find(); ) {
            int at = subject(words, text, m, cannot, who);
            if (at >= 0) out.add(at);
        }
        return out;
    }

    /** Who is hurt, as far as the words tell: she is, whoever is said there, or either of them. */
    private enum Claim { HERS, THEIRS, PERHAPS }

    private static List<Integer> claimed(List<String> words, Pattern phrase, boolean cannot, Claim claim, AskPeople who) {
        List<Integer> out = new ArrayList<>();
        String text = String.join(" ", words);
        for (Matcher m = phrase.matcher(text); m.find(); ) {
            int at = subject(words, text, m, cannot, who);
            if (at >= 0 && claim(words, text, m, at, who) == claim) out.add(at);
        }
        return out;
    }

    /**
     * «He perdido el conocimiento», «dile a mi hija que se me ha dormido el brazo»: she is. «Mi hija se me ha torcido el tobillo»:
     * either, as «que venga» is not among the words. «Avisa a mi hija, se ha caído»: her daughter or anybody else, but not «a mi
     * marido le ha dado un infarto».
     */
    private static Claim claim(List<String> words, String text, Matcher m, int at, AskPeople who) {
        int start = AskIntents.tokens(text.substring(0, m.start()).trim()).size();
        int end = start + AskIntents.tokens(m.group()).size();
        String before = start > 0 ? words.get(start - 1) : "";
        if (I_HAVE.contains(before)) return Claim.HERS;
        boolean mine = "mi".equals(before); // «mi si è gonfiata la gamba»
        if ((mine || TO_ME.matcher(m.group()).find()) && isOnBody(words, end)) {
            int beside = mine ? start - 2 : start - 1;
            return beside < 0 || !isPerson(words.get(beside), who) || isCalled(words, beside) ? Claim.HERS : Claim.PERHAPS;
        }
        boolean said = "que".equals(words.get(0)) || "che".equals(words.get(0)); // «que venga mi hija»
        return !TO_THEM.matcher(m.group()).find() && (isCalled(words, at) || (said && lead(words, at) == 1)) ? Claim.PERHAPS : Claim.THEIRS;
    }

    /** «…el brazo», the last word of what was found or right after it. */
    private static boolean isOnBody(List<String> words, int end) {
        int next = end;
        while (next < words.size() && AskWords.now().articles.contains(words.get(next))) next++;
        Set<String> body = AskDangerWords.now().body;
        return body.contains(words.get(end - 1)) || (next < words.size() && body.contains(words.get(next)));
    }

    /** «A mi hija», «avvisa mia figlia», «quiero que venga mi hija»: she wants them told, or here. */
    private static boolean isCalled(List<String> words, int at) {
        AskWords lex = AskWords.now();
        int lead = lead(words, at);
        if (lead == 0) return false;
        String w = words.get(lead - 1);
        return lex.closed.getOrDefault(w, 'f') == 'a' || TELL.contains(w) || (lex.that.equals(w) && lead > 1 && WANT.contains(words.get(lead - 2)));
    }

    /** Where «mi hija», «la señora Rosa» begins. */
    private static int lead(List<String> words, int at) {
        int lead = at;
        while (lead > 0 && (AskWords.now().articles.contains(words.get(lead - 1)) || AskWords.now().titles.contains(words.get(lead - 1)))) lead--;
        return lead;
    }

    /**
     * Right before the phrase, right after it or else the nearest one before. «Llama a mi hija, no respira mi marido»: not
     * her. Nor «llama a mi hija, que se ha cortado la luz», but for those who cannot answer any person said counts first.
     */
    private static int subject(List<String> words, String text, Matcher m, boolean cannot, AskPeople who) {
        int start = AskIntents.tokens(text.substring(0, m.start()).trim()).size();
        int end = start + AskIntents.tokens(m.group()).size();
        int before = start - 1;
        while (before >= 0 && !isPerson(words.get(before), who)) before--;
        int next = end;
        while (next < words.size() && isLead(words.get(next))) next++;
        boolean after = next < words.size() && isPerson(words.get(next), who);
        boolean thing = next < words.size() && isThingAfter(words, end, next);
        boolean told = TO_ME.matcher(m.group()).find() && (after || thing); // «se me ha caído el niño»
        boolean asked = before >= 0 && AskCalls.isAsked(words, before, who.named(words.get(before)), who, AskWords.now());
        if (!told && before >= 0 && before == start - 1 && !asked) return before;
        if (after) return next;
        thing |= isThingBefore(words, start, who);
        if (thing && (!cannot || before < 0 || asked)) return THING;
        return before >= 0 ? before : NOBODY;
    }

    /** «A mi», «la señora». */
    private static boolean isLead(String w) {
        AskWords lex = AskWords.now();
        return lex.articles.contains(w) || lex.titles.contains(w) || lex.closed.getOrDefault(w, 'f') == 'a';
    }

    /** «La luz», «internet». Not «la mano», nor «en la cocina», nor «mucho». */
    private static boolean isThingAfter(List<String> words, int end, int next) {
        String w = words.get(next);
        return next > end && !AskWords.now().isSmall(w) && !AskDangerWords.now().body.contains(w) && !".".equals(w);
    }

    /** «El gato», «que la persiana del salón». Not «mi marido, en la cama». */
    private static boolean isThingBefore(List<String> words, int start, AskPeople who) {
        AskWords lex = AskWords.now();
        int noun = start - 1;
        while (noun >= 2 && lex.of.contains(words.get(noun - 1))) noun -= 2;
        while (noun >= 3 && lex.articles.contains(words.get(noun - 1)) && lex.of.contains(words.get(noun - 2))) noun -= 3;
        if (noun < 1 || lex.isSmall(words.get(noun)) || !lex.articles.contains(words.get(noun - 1))) return false;
        return noun == 1 || CLAUSE_STARTS.contains(words.get(noun - 2)) || isPerson(words.get(noun - 2), who);
    }

    private static boolean isPerson(String said, AskPeople who) {
        AskWords lex = AskWords.now();
        String w = lex.canonical(Collections.singletonList(said)).get(0);
        return isKin(w) || lex.given.contains(w) || (!lex.isSmall(w) && !who.named(w).isEmpty());
    }

    /** «Hija», «señora», «niño»: no name. */
    private static boolean isKin(String said) {
        AskWords lex = AskWords.now();
        String w = lex.canonical(Collections.singletonList(said)).get(0);
        return lex.titles.contains(w) || lex.relations.contains(lex.singular(w)) || lex.several.containsKey(w) || PEOPLE.contains(w);
    }

    // ---- The whole sentence is of every day ----

    /**
     * «Se me ha caído el vaso», «llama, que ha caído una nevada»: courtesy and a request to call apart, one of
     * {@link AskDangerWords#everyday} and nothing else. Never with anybody in it, whoever she talks to or wants called included: they
     * may be who fell («llama, mi marido se me ha caído, el teléfono»). «Llámala» has somebody in it too. Nor «se me ha caído el
     * vaso y me he cortado».
     */
    private static boolean isEveryday(List<String> words, AskPeople who) {
        if (words.stream().anyMatch(w -> isPerson(w, who) || AskWords.now().isOfSomebody(w))) return false;
        String text = String.join(" ", words);
        for (Matcher m = AskDangerWords.now().everyday.matcher(text); m.find(); ) {
            if (isNothing(AskIntents.tokens(text.substring(0, m.start()).trim())) && isNothing(AskIntents.tokens(text.substring(m.end()).trim()))) return true;
        }
        return false;
    }

    /** Courtesy, «que», and a request that names nobody. */
    private static boolean isNothing(List<String> words) {
        AskWords lex = AskWords.now();
        for (int i = 0; i < words.size(); ) {
            int end = AskWords.after(words, i, lex.closed.keySet());
            if (lex.isPast(words, i)) return false;
            if (!lex.asks(words, i)) {
                int request = AskWords.after(words, i, lex.verbs);
                if (request > i) end = request;
                else if (CLAUSE_STARTS.contains(words.get(i))) end = i + 1;
                else if (end == i || lex.kind(words, i, end) != 'f') return false;
            }
            i = end;
        }
        return true;
    }
}
