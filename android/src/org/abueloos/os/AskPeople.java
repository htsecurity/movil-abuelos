package org.abueloos.os;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Predicate;
import java.util.regex.Pattern;

/**
 * Who a request is about. {@link #called}: the one person it calls, when nothing in the sentence is left to
 * explain. {@link #heard}: everybody who shares a name or a relation with what was said, to ask. Neither depends
 * on the order of the list. Pure Java. It grew from the report and the first matcher of RBalles (issue 21).
 */
final class AskPeople {
    /**
     * A call, once each phrase is its letter (AskWords.closed; N is a name and R only a relation): one request and one
     * person, with courtesy around them. «Llama a mi hija Rosa», «quiero hablar con Rosa», «llama corriendo Luis», «a
     * Rosa, llámala». A relation needs its «a» or its «mi»: «llama, hija» talks to her, and «llama el domingo» says when.
     * Any other order is asked.
     */
    private static final Pattern CALL = Pattern.compile("f*(?:[CD]|[IOV]f*a)#+f*|I(?:f*t?N|[lf]*(?<=l|lt)R)#*f*|f*a#+Of*"
            .replace("#", "(?:[alf]*t?(?:N|(?<=[alC]|[alC]t)R))"));

    /** May also be a surname. */
    private static final Set<String> SURNAMES = new HashSet<>(Arrays.asList("bueno", "mira"));

    /** A word of a saved contact. */
    private static final class Word {
        final String said;
        final String one;
        /** A relation or a job, in the relation or inside the name («Hija Ana»). */
        final boolean relation;
        /** «de», «la», «don»: said or left out, it is the same person. */
        final boolean small;
        /** «de Luis» in «Mujer de Luis»: without «mujer», somebody else. */
        final boolean owned;
        /** «de Luisa» in «Pepe el de Luisa», «de la Fuente» in «Rosa de la Fuente»: hers only after the name. */
        final boolean behind;
        /** «Casa» in «Casa Rosa», «Mª» in «Mª Carmen», «Luis» in «Hermana Luis»: alone, it may be somebody else. */
        final boolean weak;

        Word(String said, String one, boolean relation, boolean small, boolean owned, boolean behind, boolean weak) {
            this.said = said;
            this.one = one;
            this.relation = relation;
            this.small = small;
            this.owned = owned;
            this.behind = behind;
            this.weak = weak;
        }

        boolean is(String w) {
            return w.equals(said) || (relation && w.equals(one)); // «Hijos» on a card is «hijo»
        }
    }

    /** One thing the family wrote: a name («José (Pepe)» has two), or the relation. */
    private static final class Field {
        final List<Word> words = new ArrayList<>();
        final boolean relation;
        /** Both halves of «María José», or nothing. */
        final List<Word> pair = new ArrayList<>();

        Field(String text, boolean relation, AskWords lex) {
            this.relation = relation;
            List<String> said = lex.canonical(AskIntents.words(text));
            Predicate<String> isSmall = relation ? lex::isSmall : lex::isLink;
            boolean abbreviated = ABBREVIATED.matcher(text).matches();
            boolean onlySmall = said.stream().allMatch(isSmall);
            boolean several = said.stream().filter(w -> !isSmall.test(w) && !lex.relations.contains(lex.singular(w))).count() > 1;
            boolean owned = false;
            boolean behind = false;
            boolean related = false;
            for (int i = 0; i < said.size(); i++) {
                String w = said.get(i);
                String one = lex.singular(w);
                owned |= i > 0 && lex.of.contains(w) && lex.relations.contains(lex.singular(said.get(i - 1)));
                behind |= i > 0 && lex.of.contains(w) && !owned && !abbreviated;
                boolean weak = !relation && (related || (several && (HOUSE.equals(w) || (abbreviated && i == 0))));
                words.add(new Word(w, one, relation || lex.relations.contains(one), !onlySmall && isSmall.test(w), owned, behind, weak));
                related |= lex.relations.contains(one);
            }
            if (!relation) pair.addAll(pair(abbreviated, lex));
        }

        /** Not «Rosa López», nor «Rosa de Luis»; and «Mª Carmen» is Carmen, but «Mª José» is not José. */
        private List<Word> pair(boolean abbreviated, AskWords lex) {
            List<Word> names = new ArrayList<>();
            for (Word w : words) if (!w.small && !w.relation) names.add(w);
            if (names.size() < 2 || !lex.given.contains(names.get(0).said) || !lex.given.contains(names.get(1).said)) return new ArrayList<>();
            boolean together = !names.get(1).behind || MARIA.equals(names.get(0).said);
            boolean hers = abbreviated && !MENS.contains(names.get(1).said);
            return together && !hers ? names.subList(0, 2) : new ArrayList<>();
        }

        /** «José», of José Antonio, and nothing else of his name: his brother José may not be saved. */
        boolean isHalf(List<Word> own) {
            long said = pair.stream().filter(own::contains).count();
            return said == 1 && words.stream().noneMatch(w -> !w.relation && !pair.contains(w) && own.contains(w));
        }

        boolean has(String said) {
            for (Word w : words) if (w.is(said)) return true;
            return false;
        }

        /** The next word that is this one; -1 when it is not here, or only as somebody else's («hija de Rosa» is not Rosa). */
        int find(String said, int after) {
            for (int i = after + 1; i < words.size(); i++) {
                Word w = words.get(i);
                if (w.is(said) && (after >= 0 || !(w.owned || w.behind))) return i;
                // Its «de» is never left out: «Carmen Antonio» is not «Carmen la de Antonio». «Rosa Fuente» is Rosa de la Fuente.
                boolean starts = i > 0 && (w.owned || w.behind) && !(words.get(i - 1).owned || words.get(i - 1).behind);
                if (starts && (w.owned || words.get(i - 1).small)) return -1;
            }
            return -1;
        }

        /** «Fuente» after «Rosa»: said in that order, with nothing but small words in between. */
        boolean follows(String before, String said) {
            int at = -1;
            for (int i = 0; i < words.size(); i++) {
                Word w = words.get(i);
                if (at >= 0 && w.is(said)) return true;
                if (!w.small) at = w.is(before) ? i : -1;
            }
            return false;
        }

        /** Every word of the name was said. */
        boolean isWhole(List<Word> heard) {
            boolean named = false;
            for (Word w : words) {
                if (relation || w.small || w.relation) continue;
                if (!heard.contains(w)) return false;
                named = true;
            }
            return named;
        }
    }

    /** What the sentence says of one field from some word on: «Rosa López», of «Rosa María López». */
    private static final class Run {
        final List<Word> said = new ArrayList<>();
        int end;

        /** Said again, whole or in part: «Rosa, a Rosa López». «José, María» is not María José. */
        boolean agrees(Run again) {
            return said.containsAll(again.said) || again.said.containsAll(said);
        }
    }

    /** Where people are said, all together: «mi hija Rosa», «Rosa, la vecina». */
    static final class Mention {
        final int start;
        final int end;
        /** Whoever fits all of it, in the family's order: «mi hija Rosa» is not every Rosa. */
        final List<Integer> people;
        /** Those of them who are said first: «mi hija, Luis no contesta», with nobody who is both, is her daughter. */
        final List<Integer> first;

        private Mention(int start, int end, List<Integer> people, List<Integer> first) {
            this.start = start;
            this.end = end;
            this.people = people;
            this.first = first;
        }
    }

    private static final String HOUSE = "casa";
    private static final String MARIA = "maria";
    /** After «Mª», what is not her name on its own. */
    private static final Set<String> MENS = new HashSet<>(Arrays.asList("jose", "jesus"));
    /** «Mª Carmen», «Ma Carmen»: nobody calls her María. */
    private static final Pattern ABBREVIATED = Pattern.compile("\\s*m(\\.? ?[ªº]|a\\.? ).*", Pattern.CASE_INSENSITIVE);

    private final AskWords lex = AskWords.now();
    private final List<AskIntents.Person> people;
    /** What the family wrote of each one: the names and, last, the relation. */
    private final List<List<Field>> saved = new ArrayList<>();
    /** The usual ones and those this family wrote («peluquera»). */
    private final Set<String> relations = new HashSet<>(lex.relations);

    AskPeople(List<AskIntents.Person> people) {
        this.people = people;
        for (AskIntents.Person p : people) {
            List<Field> who = new ArrayList<>();
            for (String part : p.name.split("[()/]")) who.add(new Field(part, false, lex));
            Field relation = new Field(AskChoices.relation(p.relation), true, lex);
            who.add(relation);
            saved.add(who);
            for (Word w : relation.words) if (!w.owned && !w.small && !HOUSE.equals(w.said)) relations.add(w.one);
        }
    }

    /**
     * What she said, without the words that add nothing. «Bueno» and «mira» stay right after a name, and any word that
     * is in the name of somebody saved: «llama a Luis Bueno» is not Luis.
     */
    List<String> said(String utterance) {
        List<String> out = new ArrayList<>();
        for (String w : AskIntents.spoken(utterance)) {
            boolean surname = SURNAMES.contains(w) && !out.isEmpty() && isName(out.get(out.size() - 1));
            if (surname || isName(w) || !AskIntents.isFiller(w)) out.add(w);
        }
        return lex.canonical(out);
    }

    private boolean isName(String said) {
        String w = lex.canonical(Collections.singletonList(said)).get(0);
        return saved.stream().flatMap(List::stream).flatMap(f -> f.words.stream()).anyMatch(o -> !o.small && !o.relation && o.is(w));
    }

    // ---- The one she calls ----

    /** Whoever explains the whole sentence: the most words of theirs, then the whole name («Rosa» before «Rosa López»). */
    List<Integer> called(List<String> words) {
        if (lex.isPast(words)) return new ArrayList<>();
        List<Integer> best = saidWhole(words);
        return best.isEmpty() ? unwritten(words) : best;
    }

    private List<Integer> saidWhole(List<String> words) {
        List<Integer> best = new ArrayList<>();
        List<Integer> others = new ArrayList<>();
        List<Word> own = new ArrayList<>();
        List<Field> who = new ArrayList<>();
        int most = 1;
        for (int p = 0; p < people.size(); p++) {
            List<Word> said = explained(words, saved.get(p));
            if (said.isEmpty()) others.add(p);
            int fit = 2 * said.size() + (saved.get(p).stream().anyMatch(f -> f.isWhole(said)) ? 1 : 0);
            if (fit < most) continue;
            if (fit > most) best.clear();
            most = fit;
            own = said;
            who = saved.get(p);
            best.add(people.get(p).index);
        }
        if (best.size() == 1 && !isSure(own, who, others)) best.clear();
        return best;
    }

    /**
     * Not «Casa» alone, nor «José» for José Antonio; nor «mi vecina» or «María José María», when a «vecina del tercero»
     * or José María is saved as well. A «marido de mi hija» is no daughter.
     */
    private boolean isSure(List<Word> own, List<Field> who, List<Integer> others) {
        if (own.stream().allMatch(w -> w.weak) || who.stream().anyMatch(f -> f.isHalf(own))) return false;
        if (own.stream().anyMatch(w -> !w.relation) && new HashSet<>(own).size() == own.size()) return true;
        return others.stream().noneMatch(p -> own.stream().allMatch(w -> isAlso(p, w.said) || isAlso(p, w)));
    }

    /** «Vecinas» on a card and «vecina del quinto» on the other: the family writes the relation either way. */
    private boolean isAlso(int person, Word own) {
        return own.relation && saved.get(person).stream().anyMatch(f -> f.words.stream().anyMatch(w -> w.relation && !w.owned && !w.behind
                && (lex.isPlural(w.said) || lex.isPlural(own.said))
                && (w.one.equals(own.one) || means(w.said, own.one) || means(own.said, w.one))));
    }

    private boolean isAlso(int person, String said) {
        return saved.get(person).stream().anyMatch(f -> f.find(said, -1) >= 0);
    }

    /**
     * «Mi hija Carmen», when the family did not write that she is the daughter: the only Carmen, with no relation
     * saved, and nobody else is a daughter. By her first name: «mi hermana, bueno» is not Luis Bueno.
     */
    private List<Integer> unwritten(List<String> words) {
        for (int i = 1; i < words.size(); i++) {
            String relation = words.get(i);
            if (!lex.relations.contains(relation) || lex.kind(words, i - 1, i) != 'l' || isAnybodys(relation)) continue;
            List<String> rest = new ArrayList<>(words.subList(0, i - 1));
            rest.addAll(words.subList(i + 1, words.size()));
            for (int p = 0; p < people.size(); p++) {
                List<Field> who = saved.get(p);
                if (who.stream().anyMatch(f -> f.words.stream().anyMatch(w -> (w.relation && !w.small) || HOUSE.equals(w.said)))) continue;
                boolean beside = (i > 1 && isAlso(p, words.get(i - 2))) || (i + 1 < words.size() && isAlso(p, words.get(i + 1)));
                List<Word> own = beside ? explained(rest, who) : new ArrayList<>();
                if (!own.stream().anyMatch(w -> isFirstName(w, who, relation)) || !isSure(own, who, new ArrayList<>())) continue;
                boolean only = true;
                for (int o = 0; o < people.size(); o++) {
                    List<Field> other = saved.get(o);
                    only &= o == p || !own.stream().allMatch(w -> other.stream().anyMatch(f -> f.has(w.said)));
                }
                if (only) return Collections.singletonList(people.get(p).index);
            }
        }
        return new ArrayList<>();
    }

    /** Not «llama a mi hija, Luis»: there she talks to him. */
    private boolean isFirstName(Word said, List<Field> who, String relation) {
        boolean first = who.stream().anyMatch(f -> f.words.stream().filter(w -> !w.small && !w.weak).findFirst().orElse(null) == said);
        return first && lex.agree(relation, said.said) && !SURNAMES.contains(said.said);
    }

    private boolean isAnybodys(String relation) {
        return saved.stream().flatMap(List::stream).flatMap(f -> f.words.stream())
                .anyMatch(w -> w.relation && !w.owned && (w.is(relation) || means(relation, w.one) || means(w.said, relation)));
    }

    /** This contact's words in a sentence with nothing but a call to them; none when a word is left over or out of place. */
    private List<Word> explained(List<String> words, List<Field> who) {
        StringBuilder shape = new StringBuilder();
        List<Word> heard = new ArrayList<>();
        Map<Field, Run> before = new HashMap<>();
        for (int i = 0; i < words.size(); ) {
            int end = AskWords.after(words, i, lex.closed.keySet());
            Field field = null;
            Run own = null;
            for (Field f : who) {
                Run run = read(words, i, f);
                boolean again = run.end > i && before.getOrDefault(f, run).agrees(run);
                if (!again || run.end < end || (own != null && run.end == end)) continue;
                end = run.end;
                own = run;
                field = f;
            }
            if (end == i) return new ArrayList<>();
            shape.append(own == null ? lex.kind(words, i, end) : own.said.stream().allMatch(w -> w.relation) ? 'R' : 'N');
            if (own != null) {
                heard.addAll(own.said);
                before.put(field, own);
            }
            i = end;
        }
        return CALL.matcher(shape).matches() ? heard : new ArrayList<>();
    }

    /** The words of this field from i on, in its order: «hija» of «hija mayor», not «mayor»; not «mujer» of «mujer de Luis». */
    private Run read(List<String> words, int i, Field f) {
        Run run = new Run();
        run.end = i;
        int at = -1;
        int last = -1;
        for (int j = i; j < words.size(); j++) {
            int next = f.find(words.get(j), at);
            if (next < 0 && (at < 0 || !joins(words, j, f, at))) break;
            if (next < 0) continue;
            // «La Luisa» is not «Pepe el de Luisa»; «la del quinto» is who they saved with those words.
            if (f.words.get(next).behind && run.said.isEmpty() && !(f.relation && next == at + 1)) break;
            at = next;
            if (f.words.get(at).small) continue;
            run.said.add(f.words.get(at));
            run.end = j + 1;
            last = at;
        }
        boolean half = last >= 0 && last + 1 < f.words.size() && f.words.get(last + 1).owned && !f.words.get(last).owned;
        if (half || (last >= 0 && f.relation && f.words.stream().filter(w -> !w.small).findFirst().get() != run.said.get(0))) {
            run.said.clear();
            run.end = i;
        }
        return run;
    }

    /** «María del Carmen», saved as «María Carmen»; «la mujer de Paco», as «Mujer Paco». Not «la hija de Ana», as «Hija Ana». */
    private boolean joins(List<String> words, int i, Field f, int at) {
        if (lex.of.contains(words.get(i))) {
            return !f.words.get(at).relation || lex.couples.contains(f.words.get(at).said);
        }
        return lex.of.contains(words.get(i - 1)) && lex.kind(words, i, i + 1) == 'l';
    }

    // ---- Everybody who may be the one ----

    /** Everybody who shares a name or a relation with what was said, in the family's order. */
    List<Integer> heard(List<String> words) {
        return everybody(mentions(words, false));
    }

    /** Everybody who has this word, on its own. */
    List<Integer> named(String word) {
        return heard(Arrays.asList(lex.mine.iterator().next(), word));
    }

    /** As {@link #heard}, and also whoever she is talking to: «me he caído, hija». */
    List<Integer> spokenTo(List<String> words) {
        return everybody(mentions(words, true));
    }

    private List<Integer> everybody(List<Mention> mentions) {
        List<Integer> out = new ArrayList<>();
        for (AskIntents.Person p : people) if (mentions.stream().anyMatch(m -> m.people.contains(p.index))) out.add(p.index);
        return out;
    }

    /** Each place where people are said, and who fits there. */
    List<Mention> mentions(List<String> words) {
        return mentions(words, false);
    }

    private List<Mention> mentions(List<String> words, boolean spokenTo) {
        int[] owners = owners(words);
        List<Set<Integer>> at = new ArrayList<>();
        int request = 0; // «llama» there is not «Pablo Llamas»
        while (request < words.size() && !lex.asks(words, request)) request++;
        int asked = AskWords.after(words, request, lex.closed.keySet());
        for (int i = 0; i < words.size(); i++) {
            at.add(i >= request && i < asked ? new TreeSet<>() : whoIs(words, i, owners[i], spokenTo));
        }
        List<Mention> out = new ArrayList<>();
        int start = -1;
        int last = -1;
        for (int i = 0; i < words.size(); i++) {
            if (at.get(i).isEmpty()) continue;
            if (start >= 0 && !isTogether(words, last, i, owners)) {
                add(out, words, at, start, last + 1);
                start = -1;
            }
            if (start < 0) start = i;
            last = i;
        }
        if (start >= 0) add(out, words, at, start, last + 1);
        return out;
    }

    /** Whoever this word may be: exactly, then only by what follows a «de» in the name, then nearly. By position in {@link #saved}. */
    private Set<Integer> whoIs(List<String> words, int i, int owner, boolean spokenTo) {
        Set<Integer> out = new TreeSet<>();
        boolean named = !spokenTo && isSpokenTo(words, i);
        for (int p = 0; p < saved.size(); p++) if (hears(saved.get(p), words, i, owner, named, false)) out.add(p);
        if (!out.isEmpty()) return out;
        for (int p = 0; p < saved.size(); p++) if (hears(saved.get(p), words, i, owner, named, true)) out.add(p);
        if (!out.isEmpty()) return out;
        for (int p = 0; p < saved.size(); p++) if (nearly(saved.get(p), words, i)) out.add(p);
        return out;
    }

    /** Nothing but «la» or «doña» in between, or the «de» of the same name: «Rosa, la vecina», «Rosa de la Fuente». */
    private boolean isTogether(List<String> words, int before, int i, int[] owners) {
        List<String> between = words.subList(before + 1, i);
        if (between.stream().allMatch(w -> lex.articles.contains(w) || lex.titles.contains(w))) return true;
        if (!between.stream().allMatch(w -> lex.articles.contains(w) || lex.of.contains(w))) return false;
        return owners[before] == i || owners[i] == before
                || saved.stream().flatMap(List::stream).anyMatch(f -> f.words.stream().anyMatch(w -> w.behind || w.owned)
                        && f.follows(words.get(before), words.get(i)));
    }

    /** «Mi hija Rosa» is whoever has both; «Piera, Marina» or «mia figlia, mio figlio», with nobody who is both, is two. */
    private void add(List<Mention> out, List<String> words, List<Set<Integer>> at, int start, int end) {
        Map<Integer, Set<Integer>> places = new HashMap<>();
        for (int i = start; i < end; i++) for (int p : at.get(i)) places.computeIfAbsent(p, k -> new TreeSet<>()).add(i);
        Set<Integer> fit = new TreeSet<>();
        for (int p : places.keySet()) {
            Set<Integer> here = places.get(p);
            if (places.values().stream().noneMatch(o -> o.size() > here.size() && o.containsAll(here))) fit.add(p);
        }
        int from = start;
        for (int i = start + 1; i < end; i++) {
            int cut = i;
            if (at.get(i).isEmpty()) continue;
            int before = i - 1;
            while (at.get(before).isEmpty()) before--;
            boolean names = before == i - 1 && !isRelation(words.get(i)) && !isRelation(words.get(before));
            if (!(names || isAnother(words, before, i)) || fit.stream().anyMatch(p -> isAround(places.get(p), cut))) continue;
            out.add(mention(from, i, fit, places));
            from = i;
        }
        out.add(mention(from, end, fit, places));
    }

    /**
     * «Mia figlia, mio figlio», «mia figlia, Luca»: in Italian there is no «a» to tell that they are two. Not «mia figlia
     * Anna», nor «il figlio di mia sorella».
     */
    private boolean isAnother(List<String> words, int before, int i) {
        if (!Language.italian() || !lex.articles.containsAll(words.subList(before + 1, i))) return false;
        String one = words.get(before);
        String other = words.get(i);
        if (isRelation(one) && isRelation(other)) return !one.equals(other) && !means(one, other) && !means(other, one);
        return (isRelation(one) || isRelation(other)) && lex.differ(one, other);
    }

    private static boolean isAround(Set<Integer> places, int cut) {
        return places.stream().anyMatch(i -> i < cut) && places.stream().anyMatch(i -> i >= cut);
    }

    private Mention mention(int start, int end, Set<Integer> fit, Map<Integer, Set<Integer>> places) {
        List<Integer> who = new ArrayList<>();
        List<Integer> first = new ArrayList<>();
        int from = end;
        for (int p : fit) {
            int at = places.get(p).stream().filter(i -> i >= start && i < end).min(Integer::compare).orElse(end);
            if (at == end) continue;
            who.add(people.get(p).index);
            if (at < from) first.clear();
            from = Math.min(from, at);
            if (at == from) first.add(people.get(p).index);
        }
        return new Mention(start, end, who, first);
    }

    private boolean isRelation(String w) {
        return relations.contains(lex.singular(w));
    }

    /** «Llama, hija», «hija, llama a Luis»: a relation with no «mi», right after the request or before anything, is who she talks to. */
    private boolean isSpokenTo(List<String> words, int i) {
        if (!isRelation(words.get(i))) return false;
        for (int from = Math.max(0, i - AskWords.LONGEST); from < i; from++) {
            if ("IOVDf".indexOf(lex.kind(words, from, i)) >= 0) return true;
        }
        return i == 0;
    }

    /**
     * «La hija de Carmen» is neither Carmen nor a daughter of hers, «casa de Rosa» is not her own «Casa», and «en casa
     * de Rosa» is where she is: for each of those words, the one it goes with. It only counts for whoever is saved
     * with both. -1 for any other word.
     */
    private int[] owners(List<String> words) {
        int[] out = new int[words.size()];
        Arrays.fill(out, -1);
        for (int i = 0; i < words.size(); i++) {
            for (int j = i + 2; HOUSE.equals(words.get(i)) && j < words.size() && lex.of.contains(words.get(i + 1)) && out[i] < 0; j++) {
                if (!lex.isSmall(words.get(j))) out[i] = j;
            }
            int from = AskWords.after(words, i, lex.places);
            boolean relation = isRelation(words.get(i));
            if (from == i && i + 1 < words.size() && lex.of.contains(words.get(i + 1))
                    && (relation || lex.articles.contains(words.get(i)))) from = i + 2;
            if (from == i) continue;
            for (int j = from; j < words.size() && !ends(words.get(j)); j++) {
                out[j] = i;
                boolean hers = i > 0 && lex.mine.contains(words.get(i - 1)); // «mi hermana de Bilbao»
                if (relation && !hers && !lex.isSmall(words.get(j))) out[i] = j;
            }
        }
        return out;
    }

    /** What is said about somebody ends here: at a small word, a verb or courtesy, not at «la» or «doña». */
    private boolean ends(String w) {
        return lex.joints.contains(w) || (lex.closed.containsKey(w) && "lt".indexOf(lex.closed.get(w)) < 0);
    }

    /** @param named only by name, not by the relation; @param behind also «Luisa» for «Pepe el de Luisa» */
    private boolean hears(List<Field> who, List<String> words, int i, int owner, boolean named, boolean behind) {
        String said = words.get(i);
        int before = i - 1;
        while (before >= 0 && lex.isSmall(words.get(before))) before--;
        for (Field f : who) {
            for (Word w : f.words) {
                if (w.small || !(w.is(said) || (w.relation && (means(said, w.one) || means(w.said, said))))) continue;
                if (named && w.relation) continue;
                if (w.behind && !behind && (before < 0 || !f.follows(words.get(before), said))) continue;
                if (owner >= 0 ? f.has(words.get(owner)) : !w.owned) return true;
            }
        }
        return false;
    }

    /** «Mis hijos» are sons and daughters, and «Hijos» on a card may be either; a «doctor» may be the «médico». */
    private boolean means(String said, String other) {
        if (lex.several.containsKey(said)) return lex.several.get(said).contains(other);
        String one = lex.singular(said);
        if (one.equals(said)) return false;
        return one.equals(other) || (one.endsWith("o") && other.equals(one.substring(0, one.length() - 1) + "a"))
                || (one.endsWith("or") && other.equals(one + "a")); // «cuidadores»
    }

    /** A small speech error right where the person goes: «llama a Luiz», «a mi hija Karmen». */
    private boolean nearly(List<Field> who, List<String> words, int i) {
        String one = lex.singular(words.get(i));
        if (lex.isSmall(words.get(i)) || relations.contains(one)) return false;
        int before = i - 1;
        while (before >= 0 && isPerson(words, before, who)) before--;
        if (before < 0 || ("aIOVCD".indexOf(lex.kind(words, before, before + 1)) < 0 && !"con".equals(words.get(before)))) return false;
        for (Field f : who) {
            for (Word w : f.words) {
                if (!w.relation && !w.small && !w.owned && !w.is(words.get(i)) && isMisheard(one, w.one)) return true;
            }
        }
        return false;
    }

    private boolean isPerson(List<String> words, int i, List<Field> who) {
        String w = words.get(i);
        return lex.articles.contains(w) || lex.titles.contains(w) || relations.contains(lex.singular(w))
                || who.stream().anyMatch(f -> f.has(w)) || "f".indexOf(lex.kind(words, i, i + 1)) >= 0;
    }

    private static boolean isMisheard(String said, String saved) {
        // Mario and María, Juan and Juana: different people, not a speech error.
        if (saved.length() < 4 || said.endsWith("a") != saved.endsWith("a")) return false;
        return Math.abs(said.length() - saved.length()) <= 1
                && AskIntents.distance(said, saved) <= (saved.length() >= 7 ? 2 : 1);
    }
}
