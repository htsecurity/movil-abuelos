package org.abueloos.os;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The words of a request to call, in Spanish and in Italian (normalized: no accents, lower case).
 *
 * {@link #closed} is the only list that can start a call: PREGUNTAR dials when every word is there or is the
 * person's own, and asks otherwise. A word missing there costs one more tap; a word that should not be there may
 * dial for somebody who said something else. The other lists choose who is offered, tell whose a word is («hija de
 * Rosa») and «no llames» from «no puedo llamar»: no word there lets a call through.
 */
final class AskWords {
    /**
     * Each phrase of a call and what it is there: I «llama», O «llámala», V «quiero llamar» (needs its «a»),
     * C «hablar con», D «chiama» (Italian, with no «a»), a «a» or «al móvil de», l «mi» or «casa de», t «don»,
     * f courtesy and hurry, that change nothing.
     */
    final Map<String, Character> closed = new HashMap<>();
    /** Every way to ask for a call: «llama», «hablar con». */
    final Set<String> verbs;
    /** «Llamé», «ha llamado», of the verbs that ask for a call: the first letters are the verb. */
    private final Pattern past;
    /** Those that may mean something else and never call: «mi chiami» may be for her to be called. */
    final Set<String> unsure;
    /** «A mi hija llámala»: whoever it is about came right before. */
    final Set<String> before;
    /** Only with somebody saved right after: «ponme a mi hija», not «ponme a cargar». */
    final Set<String> perhaps;
    /** «Ponme con él»: whoever she has just talked about. */
    final Set<String> him;

    // ---- Who is offered ----

    /** «el», «mi», «esa»: inside the words that name somebody. */
    final Set<String> articles;
    /** «mi»: the relation is hers («mi hermana de Bilbao»), not somebody else's («la hermana de Carmen»). */
    final Set<String> mine;
    final Set<String> of;
    /** «don», «señora»: say nothing about who. */
    final Set<String> titles;
    /** Small words that end what is said about somebody. */
    final Set<String> joints;
    /** «en casa de Rosa»: where she is, not who to call. */
    final Set<String> places;
    final Set<String> relations;
    /** «La mujer de Paco» is who they saved as «Mujer Paco». */
    final Set<String> couples;
    /** First names that go in twos: María José is not María, and not José. */
    final Set<String> given;
    /** Names and relations whose ending does not tell a woman from a man: {@link #agree}. */
    private final Set<String> women;
    private final Set<String> men;
    /** Several people said at once, or other words for the same one: each word and those it may mean. */
    final Map<String, List<String>> several = new HashMap<>();
    /** Other ways to say the same word. */
    private final Map<String, String> same = new HashMap<>();

    // ---- «No» to a call ----

    final Set<String> no;
    /** «ni»: after another «no», it says what that one says («no puedo ni llamar»). */
    final Set<String> nor;
    /** «¿Por qué no llamar a Rosa?» asks for it. */
    final Set<String> why;
    /** «deja de llamar». */
    final Set<String> stop;
    /** Those that need no «de»: «evita llamar». */
    final Set<String> avoid;
    /** Between the «no» and the verb, what keeps it a «no» to the call: «no quiero que me llames». */
    final Set<String> willing;
    /** After those, what is refused: «llames», «llamar», «hablar con». */
    final Set<String> refused;
    /** «A Pilar no la llames»: the «no» is for whoever came before. */
    final Set<String> her;
    /** «Sino a Rosa», «mejor a Rosa»: another one instead. */
    final Set<String> instead;
    /** Right before the one she does want: «no llames a Pilar, pero sí a Rosa», «es a Rosa». */
    final Set<String> rather;
    /** Between two people of the same «no»: «no llames a Pilar ni a Rosa». */
    final Set<String> and;
    /** «Pero no a Rosa», «menos a Rosa»: with a danger, she is not the one to offer. */
    final Set<String> but;
    /** «No llames a estas horas a Rosa»: when, not whom. */
    final Set<String> when;
    /** «No, que llames»: that «no» is not for the call. */
    final String that;
    /** «No quiero más que hablar con Rosa» asks for it. */
    final Set<String> only;
    /** The end of a sentence that takes it all back: «…, no, espera», «…, déjalo». */
    final Pattern undone;
    /** A name, or somebody at the door, not a call. */
    final Set<String> named;

    private static final AskWords SPANISH = new AskWords(false);
    private static final AskWords ITALIAN = new AskWords(true);

    static AskWords now() {
        return Language.italian() ? ITALIAN : SPANISH;
    }

    private AskWords(boolean italian) {
        if (italian) {
            Set<String> infinitive = set("chiamare|telefonare|parlare con");
            Set<String> ask = set("chiama|chiamami|chiameresti|telefona|metti in contatto con|fai una chiamata");
            past = Pattern.compile("(?:chiam|telefon|parl)(?:ai|ato|o" + AskIntents.PAST + ")"); // none is a word of the closed list
            Set<String> make = set("vorrei fare una chiamata");
            before = set("chiamala|chiamalo|richiamala|richiamalo");
            unsure = union(before, set("mi chiami|puoi chiamarmi|richiama"));
            verbs = union(union(union(ask, infinitive), union(make, unsure)), set("non chiami|che chiami|fai il numero")); // not «chiami» alone: «come ti chiami?»
            perhaps = set("passami"); // «passami il sale»
            him = set("lui|lei");
            of = set("di|del|dello|della|dell|dei|degli|delle|d");
            titles = set("signor|signora|signorina|sig|don|donna");
            mine = set("mio|mia|miei|mie|nostro|nostra");
            close('D', ask); // «Chiama Anna»: no «a» in between
            close('D', joined(set("|voglio |vorrei |puoi |puo |potresti |potrebbe |mi puoi |mi potresti |aiutami a |mi aiuti a |ho bisogno di "),
                    infinitive));
            close('V', make);
            close('C', joined(set("fai il numero "), of)); // «della vicina»
            close('D', set("devo chiamare|posso parlare con|fammi parlare con"));
            close('a', set("a|al|allo|alla|all|ai|agli|alle|ad"));
            close('a', joined(joined(set("il |al "), set("numero |telefono |cellulare |telefonino ")), of));
            close('l', union(mine, set("il|lo|la|i|gli|le|l")));
            close('l', joined(set("casa "), of));
            close('t', titles);
            close('f', set("per favore|per piacere|ciao|grazie|buongiorno|buonasera|senti|adesso|ora|subito|presto|di nuovo|"
                    + "un momento|al telefono|per telefono|al cellulare|dai|allora|scusa|va bene|e urgente|se puoi|"
                    + AskIntents.YES));
            articles = union(mine, set("il|lo|la|i|gli|le|l|un|uno|una|suo|sua|suoi|sue|tuo|tua|quello|quella|questo|questa"));
            joints = set("che|e|ed|o|oppure|no|non|ma|con|in|per|perche|se|quando|come|dove|chi|si|mi|ti|sta|ha|abita|vive|"
                    + "famiglia|base|fiducia|sempre"); // «il medico di famiglia» is hers
            places = set("in casa di|da|dal|dalla");
            relations = set("figlio|figlia|nipote|nipotino|nipotina|fratello|sorella|cugino|cugina|zio|zia|madre|padre|nonno|"
                    + "nonna|moglie|marito|cognato|cognata|nuora|genero|suocero|suocera|fidanzato|fidanzata|amico|amica|"
                    + "vicino|vicina|compagno|compagna|badante|medico|dottore|dottoressa|infermiere|infermiera");
            couples = set("moglie|marito|fidanzato|fidanzata");
            given = set("maria|anna|rosa|teresa|luisa|pia|grazia|antonietta|antonia|elena|chiara|laura|lucia|giovanna|"
                    + "giuseppina|carla|paola|rita|stella|vittoria|cristina|gian|giovanni|pier|piero|pietro|paolo|carlo|luigi|"
                    + "franco|francesco|marco|antonio|giuseppe|battista|mario|angelo|alberto|luca");
            women = set("madre|moglie|nipote|badante|irene|beatrice|alice|adele|agnese|matilde|clotilde|ester|carmen|noemi|andrea");
            men = set("padre|nipote|badante|dottore|infermiere|luca|andrea|nicola|mattia|elia|tobia|battista|giuseppe|giovanni|"
                    + "luigi|davide|michele|daniele|gabriele|raffaele|emanuele|samuele|simone|cesare|ettore|salvatore|"
                    + "pasquale|felice|achille|oreste|gian|pier|walter");
            same("mamma madre papa padre babbo padre dott dottore dottor dottore");
            means("figli", "figlio", "figlia");
            means("figlie", "figlia");
            means("nipoti", "nipote");
            means("fratelli", "fratello", "sorella");
            means("sorelle", "sorella");
            means("amici", "amico", "amica");
            means("amiche", "amica");
            means("vicini", "vicino", "vicina");
            means("vicine", "vicina");
            for (String both : new String[]{"nonn", "zi", "cugin", "cognat", "suocer", "fidanzat", "compagn", "nipotin"}) {
                means(both + "i", both + "o", both + "a");
                means(both + "e", both + "a");
            }
            means("nuore", "nuora");
            means("badanti", "badante");
            means("medici", "medico", "dottore", "dottoressa");
            means("dottori", "dottore", "dottoressa", "medico");
            means("infermieri", "infermiere", "infermiera");
            means("medico", "dottore", "dottoressa");
            means("dottore", "medico");
            means("dottoressa", "medico");
            nor = set("neanche|nemmeno|neppure");
            no = union(nor, set("no|non|mai"));
            why = set("perche|se");
            avoid = set("evita|eviti|evitare|basta");
            stop = union(avoid, set("smetti|smettila|smetta|smettere|niente"));
            willing = union(no, set("voglio|vorrei|devi|deve|bisogna|serve|provare|osare|di|che|mi|la|lo|le|gli|a|ora|adesso|"
                    + "subito|piu|e necessario|c e bisogno"));
            refused = union(infinitive, set("fare una chiamata|chiami|chiamarla|chiamarlo|chiamarmi|telefoni|telefonarle|telefonargli"));
            instead = set("invece|meglio|anzi");
            rather = union(instead, set("ma|si|no|bensi|" + AskIntents.YES));
            and = union(nor, set("e|ed|o|oppure|ne"));
            but = union(nor, set("ma no|ma non|e no|e non|tranne|eccetto|salvo|ne"));
            when = set("a quest ora|a questa ora|a quest ore");
            that = "che";
            her = set("la|lo|le|gli|chiamarla|chiamarlo|telefonarle|telefonargli");
            only = set("altro che|altri che|nessuno se non|nessuno solo|nessuno soltanto");
            undone = undone("che|perche|se|e|o", "no|no aspetta|no niente|no che .*|lascia stare|lascia perdere|annulla|"
                    + "mi sono sbagliat[oa]|ho sbagliato");
            named = set("si chiama|ti chiama");
        } else {
            Set<String> infinitive = set("llamar|llamarle|llamarla|llamarlo|telefonear|marcar|marcarle|hablar con");
            Set<String> ask = set("llama|llamame|llamas|telefonea|marca");
            Set<String> formal = set("llame|llame usted|llameme|llameme usted|marcame"); // «llame Luis» may be for him to call
            Set<String> orders = set("llamala|llamalo|llamale|marcale|marquele");
            Set<String> with = set("habla con|pon con|ponme con|ponme al telefono con|pasame con|comunica con|comunicame con|conecta con");
            Set<String> make = set("hazme una llamada|quiero hacer una llamada");
            Set<String> put = set("ponme a|ponme al");
            unsure = set("llamela|llamelo|llamele");
            before = union(union(orders, unsure), set("marquele usted"));
            past = Pattern.compile("(?:llam|mar(?:c|qu)|telefone|habl)(?:ado|[eo]" + AskIntents.PAST + ")");
            Set<String> told = joined(set("llame|llamo|marque|telefonee|telefoneo"), set(AskIntents.PAST));
            told = union(told, joined(set("marco" + AskIntents.PAST + " "), set("a|al|el numero|el telefono|su numero"))); // «marcó un gol»
            told = union(told, joined(set("hable|hablo"), set(AskIntents.PAST + " con")));
            verbs = union(union(union(ask, orders), union(with, infinitive)), union(union(formal, told), union(union(make, unsure), set("llames"))));
            perhaps = union(put, set("pasame a|pasame al")); // «pásame a la cocina»
            him = set("el|ella");
            of = set("de|del");
            titles = set("don|dona|sr|sra|srta|senor|senora|senorita");
            mine = set("mi|mis|nuestro|nuestra");
            close('I', union(ask, set("llama llama")));
            close('O', union(orders, set("marquele usted")));
            close('V', union(formal, set("me llama|me llamas")));
            close('V', joined(set("|quiero |necesito |he dicho "), joined(set("que |que me "), set("llames"))));
            close('V', joined(set("haz el favor de |hazme el favor de |vuelve a "), infinitive));
            close('V', joined(set("|quiero |queria |quisiera |querria |necesito |me gustaria |quieres |puedes |puede |podrias |"
                    + "podria |me puedes |me puede |me podrias |me podria |ayudame a |ayudeme a "), infinitive));
            close('V', make);
            close('C', union(union(with, put), set("puedo hablar con")));
            close('a', set("a|al"));
            close('a', joined(joined(set("el |al "), set("numero |telefono |movil |fijo |contacto ")), of));
            close('l', union(mine, set("el|la|los|las")));
            close('l', joined(set("casa "), of));
            close('t', titles);
            close('f', set("hola|gracias|muchas gracias|buenos dias|buenas tardes|buenas noches|a ver|ahora|ahora mismo|ya|"
                    + "rapido|corriendo|deprisa|enseguida|en seguida|otra vez|de nuevo|un momento|por telefono|al telefono|"
                    + "al movil|ay|vale|buenas|es urgente|que es urgente|si puedes|si puede|" + AskIntents.YES));
            articles = union(mine, set("el|la|los|las|un|una|tu|tus|su|sus|ese|esa|este|esta|aquel|aquella"));
            joints = set("que|y|e|o|u|no|ni|con|en|por|para|pero|porque|si|cuando|como|donde|se|me|te|es|esta|vive|"
                    + "cabecera|familia|siempre"); // «el médico de cabecera» is hers, not Cabecera's
            places = set("en casa de|en casa del");
            relations = set("hijo|hija|nieto|nieta|bisnieto|bisnieta|biznieto|biznieta|hermano|hermana|primo|prima|sobrino|"
                    + "sobrina|tio|tia|madre|padre|abuelo|abuela|mujer|marido|pareja|cunado|cunada|nuera|yerno|suegro|suegra|"
                    + "consuegro|consuegra|novio|novia|amigo|amiga|vecino|vecina|companero|companera|ahijado|ahijada|padrino|"
                    + "madrina|cuidador|cuidadora|nino|nina|chico|chica|medico|medica|doctor|doctora|enfermero|enfermera");
            couples = set("mujer|marido|novio|novia|pareja");
            given = set("maria|jose|juan|ana|luis|luisa|antonio|antonia|carmen|carlos|angel|angela|angeles|manuel|manuela|"
                    + "francisco|francisca|miguel|jesus|pilar|isabel|teresa|belen|rosa|javier|ramon|ignacio|pablo|dolores|"
                    + "mercedes|victoria|cristina|elena|josefa|mar|luz|paz|concepcion|rosario|soledad|eugenia|fernando|"
                    + "alberto|enrique|pedro|andres|felix|tomas|vicente|rafael|santiago|alfonso|julio|julia|inmaculada");
            women = set("madre|mujer|pareja|carmen|pilar|isabel|belen|ines|raquel|esther|ester|ruth|judith|miriam|noemi|mercedes|"
                    + "dolores|angeles|milagros|remedios|lourdes|nieves|reyes|luz|paz|mar|sol|soledad|trinidad|natividad|"
                    + "caridad|piedad|concepcion|encarnacion|asuncion|consolacion|visitacion|rosario|rocio|consuelo|amparo|"
                    + "socorro|beatriz|irene|matilde|maite|maribel|montse|merche|charo");
            men = set("padre|pareja|cuidador|doctor|jose|luis|juan|carlos|angel|manuel|miguel|rafael|gabriel|daniel|samuel|"
                    + "ismael|javier|ramon|agustin|joaquin|martin|fermin|benjamin|sebastian|julian|adrian|ivan|ruben|jesus|"
                    + "andres|tomas|nicolas|marcos|lucas|matias|elias|felix|vicente|enrique|jorge|jaime|felipe|cesar|oscar|"
                    + "victor|hector|david|joel|jordi|pepe|borja");
            same("mama madre mami madre papa padre esposa mujer esposo marido mari maria dr doctor dra doctora");
            means("medico", "doctor", "doctora", "medica");
            means("medica", "doctora");
            means("doctor", "medico");
            means("doctora", "medica", "medico");
            nor = set("ni|tampoco");
            no = union(nor, set("no|nunca|jamas"));
            why = set("por que|si");
            avoid = set("evita|evite|evites|eviten|evitar");
            stop = union(avoid, set("deja|deje|dejes|dejen|dejad|dejar|dejate|para|pare|pares|paren|parad|parar|olvida|olvidate|"
                    + "olvidese|nada|basta"));
            willing = union(no, set("quiero|quiera|quieras|hace falta|hay|tienes|tiene|necesito|debes|vayas|vaya|vuelvas|vuelva|"
                    + "apetece|conviene|que|que se|se te ocurra|se le ocurra|te|me|la|le|lo|las|les|los|a|mas|ahora|mismo|hoy|ya|es necesario|"
                    + "de|eso|una vez"));
            refused = union(infinitive, set("hacer una llamada|llames|llame|llameis|llamen|marques|marque|telefonees"));
            instead = set("sino|mejor");
            rather = union(instead, set("pero|si|es|no|" + AskIntents.YES));
            and = union(nor, set("y|e|o|u"));
            but = union(nor, set("pero no|y no|menos|excepto|salvo"));
            when = set("a estas horas|a esta hora|a diario|a menudo|a cada rato|a todas horas|a gritos");
            that = "que";
            her = union(orders, set("la|lo|le|las|los|les|llamarla|llamarlo|llamarle|marcarle"));
            only = set("mas que");
            undone = undone("que|porque|si|y|o", "no|no espera|no nada|no que .*|dejal[oa]|olvidal[oa]|cancela|anula|para|"
                    + "me he equivocad[oa]");
            named = set("llama a la puerta|llama al timbre|llamo" + AskIntents.PAST + " a la puerta|llamo" + AskIntents.PAST + " al timbre|se llama|se llamo" + AskIntents.PAST + "|te llama|te llamas|me llame|se llame|te llame|le llame|cuando llame");
        }
    }

    /** The words as they are matched: «mari» is «maría», «mamá» is «madre». */
    List<String> canonical(List<String> words) {
        List<String> out = new ArrayList<>();
        for (int i = 0; i < words.size(); i++) {
            String w = words.get(i);
            String next = i + 1 < words.size() ? words.get(i + 1) : "";
            if ("maricarmen".equals(w)) {
                out.addAll(Arrays.asList("maria", "carmen"));
            } else if ("dott".equals(w) && "ssa".equals(next)) {
                out.add("dottoressa"); // «Dott.ssa»
                i++;
            } else {
                boolean maria = "ma".equals(w) && this != ITALIAN && !next.isEmpty(); // «Ma Carmen»; in Italian it is «but»
                out.add(maria ? "maria" : same.getOrDefault(w, w));
            }
        }
        return out;
    }

    /** Where the longest of these phrases that starts at i ends; i when none does. */
    static int after(List<String> words, int i, Collection<String> phrases) {
        int end = i;
        StringBuilder said = new StringBuilder();
        for (int j = i; j < words.size() && j < i + LONGEST; j++) {
            said.append(j > i ? " " : "").append(words.get(j));
            if (phrases.contains(said.toString())) end = j + 1;
        }
        return end;
    }

    /** «Mi hija Carmen», «mi hijo Luis»: said of the same person. A name that tells nothing is asked. */
    boolean agree(String relation, String name) {
        return (isHers(relation) && isHers(name)) || (isHis(relation) && isHis(name));
    }

    /** A woman and a man. Not «nipote», nor a name that tells nothing. */
    boolean differ(String one, String other) {
        return !agree(one, other) && ((isHers(one) && isHis(other)) || (isHis(one) && isHers(other)));
    }

    private boolean isHers(String w) {
        return women.contains(w) || (w.endsWith("a") && !men.contains(w));
    }

    private boolean isHis(String w) {
        return men.contains(w) || (w.endsWith("o") && !women.contains(w));
    }

    /** What the closed list says of the phrase from i to end, or 0. */
    char kind(List<String> words, int i, int end) {
        return closed.getOrDefault(String.join(" ", words.subList(i, end)), (char) 0);
    }

    /** A request to call starts at i. */
    boolean asks(List<String> words, int i) {
        return "IOVCD".indexOf(kind(words, i, after(words, i, closed.keySet()))) >= 0 && !isPast(words, i);
    }

    /** She tells of a call: «llamé a mi hija», and «ya llame a mi hija», as it is often written. */
    boolean isPast(List<String> words) {
        for (int i = 0; i < words.size(); i++) if (isPast(words, i)) return true;
        return false;
    }

    boolean isPast(List<String> words, int i) {
        return (words.get(i).endsWith(AskIntents.PAST) && past.matcher(words.get(i)).matches()) || isAlready(words, i);
    }

    /** «Ya llame», «ya marque», without the accent. Not «ya llama» nor «ya no llame». */
    boolean isAlready(List<String> words, int i) {
        String w = words.get(i);
        if (this == ITALIAN || !("llame".equals(w) || "marque".equals(w))) return false;
        for (int j = i - 1; j >= 0 && !no.contains(words.get(j)); j--) if ("ya".equals(words.get(j))) return true;
        return false;
    }

    /** One guess of what she said tells of a call and the other asks for it, with the same verb. */
    boolean isToldIn(List<String> guess, List<String> request) {
        for (int i = 0; i < guess.size(); i++) {
            String verb = guess.get(i);
            if (!isPast(guess, i) && !past.matcher(verb).matches()) continue;
            if (request.stream().anyMatch(w -> w.startsWith(verb.substring(0, SAME_VERB)))) return true;
        }
        return false;
    }

    /** «Llámala», «llamarle», «chiamalo»: a request to call somebody, whoever it is. */
    private static final Pattern SOMEBODY = Pattern.compile("(?:llam|marc|marqu)(?:a|e|ar)l[aeo]s?|(?:ri)?chiam(?:a|i|ar)l[aeio]|telefonar(?:le|gli)");

    boolean isOfSomebody(String w) {
        return SOMEBODY.matcher(w).matches();
    }

    /** A word that never says who somebody is. */
    boolean isSmall(String w) {
        return isLink(w) || closed.containsKey(w);
    }

    /** Small inside a name as well. Not «Llamas» or «Mira»: there it is her surname, whatever it is in a request. */
    boolean isLink(String w) {
        return articles.contains(w) || of.contains(w) || titles.contains(w) || joints.contains(w)
                || "alt".indexOf(closed.getOrDefault(w, 'f')) >= 0 || (w.length() == 1 && Character.isLetter(w.charAt(0)));
    }

    /** «hijos» → «hijo»: the family often writes the relation in plural. Italian plurals are in {@link #several}. */
    String singular(String w) {
        if (this == ITALIAN) return w;
        for (String end : new String[]{"s", "es"}) { // «tías», «cuidadores»
            if (w.endsWith(end) && relations.contains(w.substring(0, w.length() - end.length()))) return w.substring(0, w.length() - end.length());
        }
        return w.length() > 4 && w.endsWith("s") ? w.substring(0, w.length() - 1) : w;
    }

    /** «Vecinas», «figli». */
    boolean isPlural(String relation) {
        return !relations.contains(relation) && (several.containsKey(relation) || !singular(relation).equals(relation));
    }

    /** «Marca» and «marqué» are the same verb. */
    private static final int SAME_VERB = 3;

    /** «ho bisogno di parlare con»: no phrase has more words. */
    static final int LONGEST = 6;

    private void close(char kind, Set<String> phrases) {
        for (String p : phrases) closed.put(p, p.endsWith(" con") ? 'C' : kind);
    }

    /** After a word of links, the «no» is somebody's: «dile que no». */
    private static Pattern undone(String links, String ends) {
        return Pattern.compile("(?:.* )?(?<!\\b(?:" + links + ") )(?:" + ends + ")");
    }

    private void same(String pairs) {
        String[] p = pairs.split(" ");
        for (int i = 0; i + 1 < p.length; i += 2) same.put(p[i], p[i + 1]);
    }

    private void means(String word, String... others) {
        several.put(word, Arrays.asList(others));
    }

    private static Set<String> set(String phrases) {
        return new HashSet<>(Arrays.asList(phrases.split("\\|", -1)));
    }

    private static Set<String> union(Set<String> a, Set<String> b) {
        Set<String> out = new HashSet<>(a);
        out.addAll(b);
        return out;
    }

    /** Each beginning with each end: «quiero » and «llamar». */
    private static Set<String> joined(Set<String> starts, Set<String> ends) {
        Set<String> out = new HashSet<>();
        for (String s : starts) for (String e : ends) out.add(s + e);
        return out;
    }
}
