package org.abueloos.os;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

/**
 * A request to call: a call, a question or nothing. Asking is the rule. It calls only when nothing in the
 * sentence is left unexplained ({@link AskPeople#called}), and says «no llamo a nadie» only when she clearly
 * refused the call: a key she does not tap calls nobody. Pure Java.
 */
final class AskCalls {
    private AskCalls() {}

    /** True when the words are about a call: not «¿cómo se llama mi nieto?». */
    static boolean asked(List<String> words, AskPeople who) {
        AskWords lex = AskWords.now();
        for (int i = 0; i < words.size(); i++) if (isAbout(words, i, who, lex)) return true;
        return refusal(words, lex) != null;
    }

    private static boolean isAbout(List<String> words, int i, AskPeople who, AskWords lex) {
        boolean name = AskWords.after(words, i, lex.named) > i || (i > 0 && AskWords.after(words, i - 1, lex.named) > i - 1);
        if (!name && (AskWords.after(words, i, lex.verbs) > i || lex.isAlready(words, i))) return true;
        int end = AskWords.after(words, i, lex.perhaps);
        return end > i && who.mentions(words).stream().anyMatch(m -> m.start >= end && isBare(words.subList(end, m.start), lex));
    }

    /** She asks for no call: she tells of one, or «mi chiami» may be for her. Whatever else she asks goes first. */
    static boolean isTold(List<String> words, AskPeople who) {
        AskWords lex = AskWords.now();
        for (int i = 0; i < words.size(); i++) {
            boolean unsure = AskWords.after(words, i, lex.unsure) > i && AskWords.after(words, i, lex.before) == i;
            if (!unsure && !lex.isPast(words, i) && isAbout(words, i, who, lex)) return false;
        }
        return refusal(words, lex) == null;
    }

    /** «Llamé hace una hora»: no question about the time. */
    private static final Pattern AGO = Pattern.compile("\\bhace (?:(?!buen|mal|que)\\w+ ){0,2}(?:tiempo|horas?)\\b|\\b\\w+ or[ae] fa\\b");

    /** What else she says when she tells of a call, without courtesy: «ya llamé a Luis, gracias» is nothing else. */
    static List<String> besides(List<String> words) {
        AskWords lex = AskWords.now();
        List<String> out = new ArrayList<>();
        List<String> w = AskIntents.tokens(AGO.matcher(String.join(" ", words)).replaceAll("").trim());
        for (int i = 0; i < w.size(); ) {
            int end = AskWords.after(w, i, lex.closed.keySet());
            if (end == i || lex.kind(w, i, end) != 'f') out.addAll(w.subList(i, end = Math.max(end, i + 1)));
            i = end;
        }
        return out;
    }

    /** CALL (one person, nothing left to explain), CALL_WHO (ask, with everybody who was heard) or CALL_OFF. */
    static AskIntents.Match decide(List<String> words, AskPeople who) {
        AskWords lex = AskWords.now();
        if (takenBack(words, who, lex)) return off(who.heard(words));
        Refusal refusal = refusal(words, lex);
        if (refusal != null) return afterRefusal(words, refusal, who, lex);
        List<Integer> called = who.called(words);
        if (called.size() == 1) return new AskIntents.Match(AskIntents.Kind.CALL, called);
        List<Integer> heard = new ArrayList<>(who.heard(words));
        Set<Integer> no = notThese(words, who, lex);
        heard.removeAll(no);
        return new AskIntents.Match(AskIntents.Kind.CALL_WHO, inOrder(words, heard, who, lex), no);
    }

    /**
     * Only two of them get a key: with more, whoever she asks for goes first. «Llama a mi hija, que Luis no contesta»,
     * with two called Luis; «llama a Rosa o a Carmen», both.
     */
    private static List<Integer> inOrder(List<String> words, List<Integer> people, AskPeople who, AskWords lex) {
        if (people.size() < 3) return people;
        Set<Integer> first = new TreeSet<>();
        List<AskPeople.Mention> mentions = who.mentions(words);
        int next = firstAsked(words, mentions, lex);
        for (int i = next; i < mentions.size() && (i == next || isJoined(words.subList(mentions.get(i - 1).end, mentions.get(i).start), lex)); i++) {
            first.addAll(mentions.get(i).first);
        }
        List<Integer> out = new ArrayList<>(people);
        out.sort(Comparator.comparing(p -> !first.contains(p))); // the family's order in each half
        return out;
    }

    /**
     * The first one said after the request, or right before «llámala»; past the last one when there is none. Not «me llama
     * Luis»: there it is his call.
     */
    private static int firstAsked(List<String> words, List<AskPeople.Mention> mentions, AskWords lex) {
        int end;
        for (int i = 0; i < words.size(); i = Math.max(end, i + 1)) {
            end = asked(words, i, lex);
            if (end == i || (lex.kind(words, i, end) == 'V' && !isTo(words, end, lex))) continue;
            for (int m = 0; m < mentions.size(); m++) if (isBefore(words, mentions, mentions.get(m), i, end, lex) || mentions.get(m).start >= end) return m;
        }
        return mentions.size();
    }

    /** «A mi hija, por favor, llámala». Not «llamó Luis, llámala a mi hija». */
    private static boolean isBefore(List<String> words, List<AskPeople.Mention> mentions, AskPeople.Mention m, int request, int end, AskWords lex) {
        if (!lex.before.contains(String.join(" ", words.subList(request, end))) || m.end > request) return false;
        boolean other = mentions.stream().anyMatch(o -> o.start > end && lex.kind(words, end, end + 1) == 'a' && isBare(words.subList(end + 1, o.start), lex));
        return !other && isCourtesy(words.subList(0, request), m.end, lex);
    }

    /** Where the request that starts at i ends, also one that only asks («pásame a», «mi chiami»); i when there is none. */
    private static int asked(List<String> words, int i, AskWords lex) {
        if (lex.isPast(words, i)) return i;
        if (lex.asks(words, i)) return AskWords.after(words, i, lex.closed.keySet());
        return Math.max(AskWords.after(words, i, lex.verbs), AskWords.after(words, i, lex.perhaps));
    }

    /** «A» comes next, or courtesy and then «a»: «quiero llamar, por favor, al móvil de…». */
    private static boolean isTo(List<String> words, int from, AskWords lex) {
        int end = AskWords.after(words, from, lex.closed.keySet());
        char kind = lex.kind(words, from, end);
        return kind == 'a' || (kind == 'f' && isTo(words, end, lex));
    }

    /** «O», «y a mi»: the next one is said together with the one before. */
    private static boolean isJoined(List<String> between, AskWords lex) {
        List<String> small = new ArrayList<>(between);
        small.removeIf(w -> "con".equals(w) || lex.closed.getOrDefault(w, 'f') == 'a' || isBare(Collections.singletonList(w), lex));
        return small.size() == 1 && lex.and.contains(small.get(0)) && !lex.nor.contains(small.get(0));
    }

    /**
     * «Llama a Carmen, no, espera». Not «no puedo llamar a Carmen, no», where it is the first «no» again, nor «llama
     * a Carmen, a Luis no», where it is only for Luis, nor «llama a Carmen, no, que llames a Rosa».
     */
    private static boolean takenBack(List<String> words, AskPeople who, AskWords lex) {
        if (!lex.undone.matcher(String.join(" ", words)).matches()) return false;
        int no = 0;
        while (no < words.size() && !lex.no.contains(words.get(no))) no++;
        if (no == words.size()) return true;
        List<String> before = words.subList(0, no);
        return !insists(words, no, lex) && asked(before, who) && (who.heard(before).size() < 2 || !who.called(before).isEmpty());
    }

    /** «No, que llames a Rosa»: it is a «no» to what was said before. */
    private static boolean insists(List<String> words, int no, AskWords lex) {
        int that = no + 1;
        if (that >= words.size() || !"no".equals(words.get(no)) || !lex.that.equals(words.get(that))) return false;
        return lex.asks(words, that) || AskWords.after(words, that + 1, lex.refused) > that + 1;
    }

    // ---- Help ----

    /**
     * What to do about a request to call. With a danger or a worry in the same sentence, a call or a question is
     * help: whoever she asked for and 112. «Ayuda, no llames a nadie» is help too.
     */
    static AskIntents.Match answer(List<String> words, AskPeople who, boolean asksHelp, boolean worried) {
        AskIntents.Match call = decide(words, who);
        boolean help = (asksHelp && call.kind != AskIntents.Kind.CALL) || (worried && call.kind != AskIntents.Kind.CALL_OFF);
        return help ? help(words, who) : call;
    }

    /** «Estoy perdida, llama a mi hija»: her daughter and 112. «Estoy perdida»: where she is. */
    static AskIntents.Match lost(List<String> words, AskPeople who) {
        boolean calls = asked(words, who) && decide(words, who).kind != AskIntents.Kind.CALL_OFF;
        return calls ? help(words, who) : new AskIntents.Match(AskIntents.Kind.WHERE, -1, false);
    }

    /**
     * Help, with who is offered next to 112: whoever she asked to call, before anybody she only talked about; nobody
     * when she says not to call. Whoever cannot answer («mi marido no respira») only when she asks for them. When it is not clear
     * who is hurt («avisa a mi hija, se ha caído»), whoever she named and somebody else.
     */
    static AskIntents.Match help(List<String> words, AskPeople who) {
        AskWords lex = AskWords.now();
        AskIntents.Match call = decide(words, who);
        Set<Integer> denied = new TreeSet<>();
        for (AskPeople.Mention m : who.mentions(words)) if (isDenied(words, m, lex)) denied.addAll(m.people);
        List<Integer> named = new ArrayList<>(call.choices);
        named.removeAll(denied);
        Set<Integer> refused = new TreeSet<>(call.refused);
        refused.addAll(denied);
        Set<Integer> hurt = hurt(words, who, lex);
        if (hurt.containsAll(named) && asksForHim(words, hurt, who, lex) && !AskDangers.isWorse(words, who)) hurt.clear();
        named.removeAll(hurt);
        if (named.isEmpty() && refused.isEmpty()) named = who.spokenTo(words);
        named.removeAll(hurt);
        refused.addAll(hurt);
        List<Integer> offered = new ArrayList<>(wanted(words, named, who, lex));
        Set<Integer> perhaps = perhapsHurt(words, who, lex);
        perhaps.removeAll(refused);
        if (offered.isEmpty()) offered.addAll(perhaps);
        if (Collections.disjoint(offered, perhaps)) return new AskIntents.Match(AskIntents.Kind.HELP, offered, refused);
        offered.sort(Comparator.comparing(p -> !perhaps.contains(p))); // the family's order in each half
        return AskIntents.Match.helpWithTwo(offered, refused);
    }

    /**
     * «Mi marido no responde, llámalo otra vez», «…, ponme con él», «…, vuelve a llamar a Paco». Not «…, llama a la vecina»,
     * who is nobody saved.
     */
    private static boolean asksForHim(List<String> words, Set<Integer> him, AskPeople who, AskWords lex) {
        if (who.mentions(words).stream().anyMatch(m -> !Collections.disjoint(m.people, him) && isAsked(words, m.start, m.people, who, lex))) return true;
        for (int i = 0; i < words.size(); i++) {
            int end = asked(words, i, lex);
            if (end == i) continue;
            int to = end < words.size() && lex.kind(words, end, end + 1) == 'a' ? end + 1 : end;
            boolean said = to < words.size() && lex.him.contains(words.get(to));
            if (isCourtesy(words, said ? to + 1 : end, lex)) return true;
        }
        return false;
    }

    private static Set<Integer> hurt(List<String> words, AskPeople who, AskWords lex) {
        List<Integer> at = AskDangers.hurt(words, who);
        if (at.isEmpty()) return new TreeSet<>();
        List<AskPeople.Mention> mentions = who.mentions(words);
        boolean asked = mentions.stream().anyMatch(m -> isAsked(words, m.start, m.people, who, lex));
        for (int i = 0; i < words.size(); i++) asked |= AskWords.after(words, i, lex.before) > i; // «llámalo»
        if (asked && nextRequest(words, 0, lex) < words.size()) at = AskDangers.cannotAnswer(words, who);
        return saidAt(at, words, who, lex);
    }

    /** «Avisa a mi hija, se ha caído»: she, or somebody else. */
    private static Set<Integer> perhapsHurt(List<String> words, AskPeople who, AskWords lex) {
        List<Integer> at = AskDangers.perhapsHurt(words, who);
        return at.isEmpty() ? new TreeSet<>() : saidAt(at, words, who, lex);
    }

    /** Whoever is said in these places, but for the one she asks to call. */
    private static Set<Integer> saidAt(List<Integer> at, List<String> words, AskPeople who, AskWords lex) {
        Set<Integer> out = new TreeSet<>();
        for (AskPeople.Mention m : who.mentions(words)) {
            for (int i : at) {
                if (i < m.start || i >= m.end) continue;
                List<Integer> people = new ArrayList<>(m.people); // «pásame a la vecina, mi marido no respira»: only him
                people.retainAll(who.named(words.get(i)));
                if (!isAsked(words, i, people, who, lex)) out.addAll(people);
            }
        }
        return out;
    }

    /** «Llama a mi marido Paco», «chiama mio marito»: said right after the request or its «a». Not «a mi marido le ha dado un infarto». */
    static boolean isAsked(List<String> words, int at, List<Integer> people, AskPeople who, AskWords lex) {
        int before = at;
        for (int from; (from = startBefore(words, before, people, who, lex)) >= 0; ) before = from;
        boolean to = before > 0 && lex.kind(words, before - 1, before) == 'a';
        for (int i = 0; i < words.size() && to; i++) if (asked(words, i, lex) > i && (i < before || AskWords.after(words, i, lex.before) > i)) return true;
        for (int i = 0; i < before; i++) {
            // «Llama, Luis está en el suelo»: in Spanish he is why, not whom.
            if (asked(words, i, lex) == before && (Language.italian() || lex.kind(words, i, before) == 'C')) return true;
        }
        return false;
    }

    /** Where the article, the courtesy («di nuovo») or another word of these people that ends here begins; -1 when it is none. */
    private static int startBefore(List<String> words, int end, List<Integer> people, AskPeople who, AskWords lex) {
        if (end == 0) return -1;
        if (isBare(words.subList(end - 1, end), lex) || !Collections.disjoint(who.named(words.get(end - 1)), people)) return end - 1;
        for (int from = end - 1; from >= Math.max(0, end - AskWords.LONGEST); from--) if (lex.kind(words, from, end) == 'f') return from;
        return -1;
    }

    /** «Me he caído, llama a mi hija, que Luis no está»: from the verb on, as far as it is a call, or whoever comes first. */
    private static List<Integer> wanted(List<String> words, List<Integer> named, AskPeople who, AskWords lex) {
        for (int i = 0; i < words.size() && named.size() > 1; i++) {
            int request = asked(words, i, lex);
            if (request == i) continue;
            for (int end = words.size(); end > i; end--) {
                List<Integer> called = new ArrayList<>(who.called(words.subList(i, end)));
                called.retainAll(named);
                if (!called.isEmpty()) return called;
            }
            List<AskPeople.Mention> mentions = who.mentions(words);
            for (AskPeople.Mention m : mentions) {
                List<Integer> first = new ArrayList<>(m.first);
                first.retainAll(named);
                if ((m.start > i || isBefore(words, mentions, m, i, request, lex)) && !first.isEmpty()) return first;
            }
        }
        return named;
    }

    /**
     * «Llama a alguien, pero no a mi hija»; «a mi hija no», at the end or before another request. Not «llama a mi hija,
     * no puedo levantarme».
     */
    private static boolean isDenied(List<String> words, AskPeople.Mention m, AskWords lex) {
        int to = m.start - 1;
        while (to >= 0 && isBare(words.subList(to, to + 1), lex)) to--;
        boolean her = to >= 0 && lex.kind(words, to, to + 1) == 'a';
        int before = her ? to : to + 1;
        if (AskWords.after(words, Math.max(0, before - 2), lex.but) == before || AskWords.after(words, Math.max(0, before - 1), lex.but) == before) {
            return before > 0;
        }
        if (m.end >= words.size() || !(her ? lex.no.contains(words.get(m.end)) : Language.italian() && "no".equals(words.get(m.end)))) return false;
        for (int i = 0; i < before; i++) if (lex.asks(words, i) && AskWords.after(words, i, lex.closed.keySet()) == before) return false;
        int next = m.end + 1;
        return !her || next == words.size() || lex.kind(words, next, next + 1) == 'a' || lex.asks(words, next);
    }

    // ---- «No» to a call ----

    /** «No, non Anna, chiama Luca»: right before a name, and another request after it. In Spanish it is «no llames a Ana» or «a Ana no». */
    private static Set<Integer> notThese(List<String> words, AskPeople who, AskWords lex) {
        Set<Integer> out = new TreeSet<>();
        for (AskPeople.Mention m : Language.italian() ? who.mentions(words) : new ArrayList<AskPeople.Mention>()) {
            int before = m.start - 1;
            while (before >= 0 && isBare(words.subList(before, before + 1), lex)) before--;
            if (before >= 0 && "non".equals(words.get(before)) && nextRequest(words, m.end, lex) < words.size()) out.addAll(m.people);
        }
        return out;
    }

    /** A clear «no» to a call: its words, up to the next request. */
    private static final class Refusal {
        final int start;
        /** Where the verb ends and whoever it is about begins. */
        final int about;
        final int end;

        Refusal(int start, int about, int end) {
            this.start = start;
            this.about = about;
            this.end = end;
        }
    }

    /**
     * «No llames a Carmen», «no quiero hablar con…», «deje ya de llamar a…». Not «no sé llamar», nor «no puedo
     * levantarme ni llamar», nor «no quiero más que llamar»: there she still wants the call.
     */
    private static Refusal refusal(List<String> words, AskWords lex) {
        boolean denied = false;
        for (int i = 0; i < words.size(); i++) {
            String w = words.get(i);
            boolean stop = lex.stop.contains(w);
            if (!stop && !lex.no.contains(w)) continue;
            if (insists(words, i, lex)) continue;
            if (denied && (stop || lex.nor.contains(w))) continue; // «no dejes de llamar»
            if (i > 0 && (lex.why.contains(words.get(i - 1)) || AskWords.after(words, Math.max(0, i - 2), lex.why) == i)) continue;
            int verb = i + 1;
            for (int next = verb; (next = AskWords.after(words, verb, lex.willing)) > verb; ) verb = next;
            int about = AskWords.after(words, verb, lex.refused);
            boolean clear = !stop || lex.avoid.contains(w) || lex.of.contains(words.get(verb - 1));
            if (about > verb && clear) {
                int end = nextRequest(words, about, lex);
                if (!isExcept(words, i, end, lex)) return new Refusal(i, about, end);
            }
            denied |= !stop;
        }
        return null;
    }

    private static int nextRequest(List<String> words, int from, AskWords lex) {
        int i = from;
        while (i < words.size() && !lex.asks(words, i) && AskWords.after(words, i, lex.unsure) == i && !lex.instead.contains(words.get(i))) i++;
        return i;
    }

    /** «No quiero más que hablar con Rosa», «no llames más que a Rosa». Not «no llames más, que está durmiendo». */
    private static boolean isExcept(List<String> words, int from, int to, AskWords lex) {
        for (int i = from; i < to; i++) {
            int next = AskWords.after(words, i, lex.only);
            if (next > i && next < words.size() && (lex.kind(words, next, next + 1) == 'a' || "con".equals(words.get(next))
                    || Language.italian() || lex.asks(words, next))) return true;
        }
        return false;
    }

    /** «No llames a Carmen, llama a Rosa», «…, a Rosa»: asks, with Rosa. «No llames a Carmen», «llama a Carmen, no, no la llames»: nobody. */
    private static AskIntents.Match afterRefusal(List<String> words, Refusal no, AskPeople who, AskWords lex) {
        Set<Integer> refused = new TreeSet<>();
        Set<Integer> rather = new TreeSet<>();
        sort(words, no, who, lex, refused, rather);
        List<String> rest = new ArrayList<>(words.subList(0, no.start));
        boolean another = no.end < words.size() || (no.end > no.about && asked(rest, who));
        if (!another && rather.isEmpty()) return off(refused);
        rest.addAll(words.subList(no.end, words.size()));
        List<Integer> wanted = another ? who.heard(rest) : new ArrayList<>();
        Set<Integer> others = new TreeSet<>(wanted);
        others.removeAll(refused);
        others.addAll(rather);
        return new AskIntents.Match(AskIntents.Kind.CALL_WHO,
                inOrder(rest, others.isEmpty() ? wanted : new ArrayList<>(others), who, lex), refused);
    }

    /** Whoever is said after the «no»: the one she refuses, those of the same «no», and the one she wants instead. */
    private static void sort(List<String> words, Refusal no, AskPeople who, AskWords lex, Set<Integer> refused, Set<Integer> rather) {
        boolean said = false; // whom the «no» is for
        for (int i = no.start; i < no.about && !said; i++) said = lex.her.contains(words.get(i)); // «a Pilar no la llames»
        if (said) refused.addAll(who.heard(words.subList(0, no.start)));
        said = !refused.isEmpty();
        Set<Integer> last = refused;
        int from = no.about;
        for (AskPeople.Mention m : who.mentions(words)) {
            if (m.start < no.about || m.start >= no.end) continue;
            Set<Integer> to = side(words, from, m, "con".equals(words.get(no.about - 1)), said, lex, refused, rather, last);
            if (to == rather && refused.containsAll(m.people) && m.people.containsAll(refused)) to = refused; // «no llames a mi hija, a Carmen»
            if (to != null) to.addAll(m.people);
            last = to;
            said |= to == refused;
            from = m.end;
        }
    }

    /**
     * Where this one goes: refused, wanted instead, or null when she only talks about them.
     *
     * @param with the call she refuses is «hablar con»: the next one comes with its «con» too
     */
    private static Set<Integer> side(List<String> words, int from, AskPeople.Mention m, boolean with, boolean said, AskWords lex,
            Set<Integer> refused, Set<Integer> rather, Set<Integer> last) {
        List<String> between = new ArrayList<>(words.subList(from, m.start));
        while (!between.isEmpty() && isBare(between.subList(between.size() - 1, between.size()), lex)) between.remove(between.size() - 1);
        boolean her = !between.isEmpty() && lex.kind(between, between.size() - 1, between.size()) == 'a';
        boolean to = her || (with && !between.isEmpty() && "con".equals(between.get(between.size() - 1)));
        if (to) between.remove(between.size() - 1);
        boolean alone = isCourtesy(words, m.end, lex);
        // «…, a Rosa tampoco», «…, a Rosa no».
        boolean neither = m.end < words.size() && (lex.nor.contains(words.get(m.end)) || (m.end + 1 == words.size() && lex.no.contains(words.get(m.end))));
        if (neither) return refused;
        if (!between.isEmpty() && lex.and.contains(between.get(between.size() - 1))) return last;
        if (!between.isEmpty() && lex.rather.contains(between.get(between.size() - 1))) return rather;
        for (int i = 0; i < between.size(); i++) {
            int end = AskWords.after(between, i, lex.when);
            int polite = AskWords.after(between, i, lex.closed.keySet()); // «per favore» is no reason
            if (end == i && lex.kind(between, i, polite) == 'f') end = polite;
            between.subList(i, end).clear();
            if (end > i) i--;
        }
        // «A Pilar», who is nobody saved, «, a Rosa».
        int stranger = 0;
        while (stranger < between.size() && lex.kind(between, stranger, stranger + 1) != 'a') stranger++;
        boolean other = said || between.stream().skip(stranger + 1).anyMatch(w -> !lex.isSmall(w));
        boolean told = between.stream().anyMatch(w -> lex.joints.contains(w) && !lex.rather.contains(w)); // «que está con Rosa»
        // «No llames a mi hermana Rosa», with another Rosa saved: that is one person. In Italian there is no «a» to tell.
        boolean same = !said && !to && !Language.italian();
        if (!other || same) return to || !told ? refused : null;
        // «No llames a Luis, que está trabajando, a mi hija»: at the very end. Not «con»: «…, que está con Rosa».
        return (told ? her && alone : to || alone) ? rather : null;
    }

    /** Nothing from here on, or only «por favor». */
    private static boolean isCourtesy(List<String> words, int from, AskWords lex) {
        int i = from;
        while (i < words.size()) {
            int end = AskWords.after(words, i, lex.closed.keySet());
            if (end == i || lex.kind(words, i, end) != 'f') return false;
            i = end;
        }
        return true;
    }

    /** «Mi», «la señora»: nothing yet. */
    private static boolean isBare(List<String> words, AskWords lex) {
        return words.stream().allMatch(w -> lex.articles.contains(w) || lex.titles.contains(w));
    }

    private static AskIntents.Match off(Collection<Integer> refused) {
        return new AskIntents.Match(AskIntents.Kind.CALL_OFF, new ArrayList<>(), refused);
    }
}
