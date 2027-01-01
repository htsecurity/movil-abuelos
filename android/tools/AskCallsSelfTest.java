package org.abueloos.os;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.TreeSet;

/**
 * What must hold for any sentence about a call, in both languages: PREGUNTAR dials only when nothing at all is
 * left unexplained. AskSelfTest and ItalianSelfTest give it every sentence they expect to dial.
 *
 * The closed list is written here again on purpose: a word added to AskWords must be added here too, by somebody
 * who asked himself what «llama a Rosa» plus that word may mean.
 */
final class AskCallsSelfTest {
    private AskCallsSelfTest() {}

    /** A sentence that dials: what is said, who is called, and who is saved («Name|relation»). */
    static final class Called {
        final String text;
        final String who;
        final List<String> saved;

        Called(String text, String who, String... saved) {
            this.text = text;
            this.who = who;
            this.saved = Arrays.asList(saved);
        }
    }

    private static final int RANDOM_SENTENCES = 300_000;
    /** People saved in each random list, at most. */
    private static final int FAMILY = 6;

    /** Dropped before anything is understood (AskIntents.normalize), in both languages. */
    private static final String FILLERS = "oye oiga porfa porfavor eh ehh pues venga anda bueno mira";

    /** The verbs that ask for a call: one in each call, never two. */
    private static final String VERBS_ES = "llama llamame llamas llamala llamalo llamale llames llamar llamarle llamarla "
            + "llamarlo telefonea telefonear marca marcale marcar marcarle habla hablar pon ponme comunica conecta llame llameme "
            + "marquele marcame pasame comunicame llamada";
    private static final String VERBS_IT = "chiama chiamami chiamare chiameresti telefona telefonare parlare metti fai fare";

    /** Everything else that may be in a call, besides the person. */
    private static final String CLOSED_ES = "a al el la los las mi mis nuestro nuestra con de del casa numero telefono movil fijo "
            + "contacto don dona sr sra srta senor senora senorita quiero queria quisiera querria necesito que me gustaria puedes "
            + "puede podrias podria quieres ayudame ayudeme hola gracias muchas buenos buenas dias tardes noches ver ahora mismo ya "
            + "rapido corriendo deprisa enseguida en seguida otra vez nuevo un momento por haz hazme favor vuelve puedo he dicho "
            + "usted ay vale es urgente una hacer si " + AskIntents.YES;
    private static final String CLOSED_IT = "a al allo alla all ai agli alle ad il lo la i gli le l mio mia miei mie nostro nostra "
            + "con di del dello della dell dei degli delle d casa numero telefono cellulare telefonino signor signora signorina "
            + "sig don donna voglio vorrei puoi puo potresti potrebbe mi aiutami aiuti ho bisogno in contatto una chiamata per favore "
            + "piacere ciao grazie buongiorno buonasera senti adesso ora subito presto nuovo un momento devo posso fammi dai allora "
            + "scusa va bene e urgente se " + AskIntents.YES;

    /** Common words that are not in the closed list: with any of them, anywhere, it asks. */
    private static final String OTHER_ES = "no ni nunca jamas tampoco nada nadie nunca aquella aquel aquellos este esta estos estas "
            + "ese esa esos esas su sus tu tus unos unas uno otro otros otras algun alguna alguien cualquier cada todo toda "
            + "todos todas mucho mucha poco poca bastante demasiado mas menos muy tan tanto casi solo sola solamente tambien "
            + "ademas quizas tal acaso siempre luego despues antes pronto tarde hoy manana ayer anoche dia noche semana mes ano "
            + "hora minuto rato lunes martes domingo verano aqui alli ahi cerca lejos arriba abajo dentro fuera delante detras "
            + "donde cuando como quien cual cuanto porque aunque mientras hasta desde entre sin sobre para pero sino y o u e "
            + "mejor peor igual bien mal asi verdad cierto claro espera esperate digo dice dicen dile dijo decir dejalo deja "
            + "deje dejes dejar para pare evita evite olvida olvidate cancela anula perdon perdona equivocado cuidado basta "
            + "se te le lo les nos os yo ella ellos ustedes nosotros vosotros son soy era fue sera esta estan estaba ha "
            + "han hay habia tiene tengo tienes tenia hace hizo va voy van vas ir iba viene ven venir vino sale salir entra "
            + "llega llego puso pone quita coge cogio trae traiga lleva llevo vive vivia trabaja come comer duerme durmiendo "
            + "despierta cae caido sabe saber creo cree piensa parece quiere dado dame dar toma hablo "
            + "escucha escribe manda avisa pregunta contesta ayuda espera busca pierde perdido encuentra olvide recuerda "
            + "hermana hermano prima tia abuela sobrina vecino amiga amigo cuidadora peluquera enfermera medico doctor "
            + "doctora dentista cura panadero fontanero portera jefe gente persona familia nino nina mujer hombre marido novio "
            + "viuda guapa pequena mayor joven vieja nueva buena mala rubia morena gorda flaca alta baja enferma malo pueblo "
            + "quinto tercero segundo primero piso calle plaza bar tienda mercado iglesia hospital farmacia ambulatorio colegio "
            + "banco parque playa campo ciudad madrid bilbao sevilla valencia italia espana cocina bano cama puerta ventana "
            + "mesa silla coche autobus tren perro gato pan leche agua cafe vino pescado carne fruta pastillas dinero ropa "
            + "zapatos gafas llaves bolso papel libro foto radio tele musica noticias tiempo frio calor lluvia sol cumpleanos "
            + "boda fiesta misa cita visita viaje problema cosa cosas duda razon culpa miedo dolor pena risa sueno "
            + "cabeza pierna mano ojos corazon pecho llamo llamaron mensaje aviso codigo cuenta tarjeta letra "
            + "cinco dos tres cuatro diez cien mil pilar antonio manuel teresa paco josefa encarna francisco lucia dolores isabel "
            + "ines sofia jorge raul marina julia angel martinez garcia fernandez perez cabecera suegra cunada parte "
            + "llamé llamó marqué marcó telefoneé hablé habló llamado marque llámela pásame";
    private static final String OTHER_IT = "no non si mai neanche nemmeno neppure niente nulla nessuno quella quello quelle quelli questa "
            + "questo queste questi sua suo suoi sue tua tuo tuoi uno altra altro altre altri qualcuno qualche ogni tutto tutta tutti "
            + "molto molta poco troppo piu meno cosi tanto quasi solo sola soltanto anche inoltre forse sempre poi dopo prima "
            + "tardi oggi domani ieri giorno notte sera mattina settimana mese anno minuto lunedi martedi domenica estate qui "
            + "qua li dove quando come chi quale quanto perche anche mentre fino da tra fra senza sopra sotto dentro fuori ma "
            + "o oppure invece anzi meglio peggio male vero certo aspetta dico dice dicono digli dille detto dire "
            + "lascia lasciare smetti smetta smettere evita eviti basta annulla dimentica perdere stare sbagliato sbagliata ti si "
            + "ci vi ne io lui lei loro voi noi che cui sono sei era fu sara sta stanno stava ha hai hanno abbiamo aveva avere "
            + "fa fatto vado vai andare viene vieni venire venuta esce entra arriva arrivata mette messo toglie prende "
            + "porta portare vive viveva abita lavora mangia mangiare dorme sveglia cade caduta sa sapere so credo crede pensa "
            + "pare vuole dato dammi dare guarda ascolta scrive manda avvisa chiede rispondi aiuto cerca perso trova ricorda "
            + "sorella fratello cugina zia nonna nipotina vicino amica amico badante parrucchiera infermiera medico dottore "
            + "dottoressa dentista prete panettiere idraulico capo gente persona famiglia bambino bambina uomo moglie marito "
            + "fidanzato vedova bella piccola grande giovane vecchia nuova buona cattiva bionda mora alta bassa malata "
            + "paese quinto terzo secondo primo piano via piazza bar negozio mercato chiesa ospedale farmacia scuola banca "
            + "parco spiaggia campagna citta roma torino milano napoli palermo spagna cucina bagno letto porta finestra tavolo "
            + "sedia macchina autobus treno cane gatto pane latte acqua caffe vino pesce carne frutta pillole soldi vestiti "
            + "scarpe occhiali chiavi borsa carta libro foto radio tele musica notizie tempo freddo caldo pioggia sole compleanno "
            + "festa messa appuntamento visita viaggio problema cosa cose dubbio ragione colpa paura dolore pena sonno testa "
            + "gamba mano occhi cuore petto chiamato chiamo messaggio avviso codice conto lettera cinque due tre quattro dieci "
            + "cento mille piera giovanni teresa francesca giuseppe caterina lucia isabella sofia giorgio marina giulia angelo "
            + "ferrari esposito ricci suocera cognata base fiducia parte chiamò chiamai telefonò telefonai parlai parlò";

    private static final String[] SAVED_ES = {"Rosa López|vecina", "Rosa|hija", "Carmen|hija", "Luis|nieto", "José Antonio|hijo",
            "Antonio|hermano", "Casa Rosa", "Ana Gil|médico", "Eva|hija mayor", "Inés|hija de Rosa", "Luis|hijo", "Luis Bueno|primo",
            "Pablo Llamas", "Pepe el de Luisa", "Rosa de la Fuente|vecina", "Hermana Luis", "Paco|marido de mi hija",
            "Carmen", "Pilar de Antonio", "Pili|vecina del tercero", "Pepe (Bilbao)|primo", "María José|nieta", "José María", "Manuel"};
    private static final String[] SAVED_IT = {"Rosa Bianchi|vicina", "Rosa|figlia", "Anna|figlia", "Luca|nipote", "Gian Carlo|figlio",
            "Carlo|fratello", "Casa Rosa", "Pia Neri|medico", "Eva|figlia maggiore", "Ines|figlia di Rosa", "Luca|figlio", "Luca Mira|cugino",
            "Mira|badante", "Gianni quello di Anna", "Carlo|marito di mia figlia", "Anna", "Suocera Luca", "Pina di Mario",
            "Lia|vicina del terzo", "Beppe (Torino)|cugino", "Anna Maria|zia", "Maria Anna", "Mario"};

    /** She tells of a call already made: it never dials. «Ya llame» is «ya llamé» as it is often written. */
    private static final java.util.regex.Pattern PAST = java.util.regex.Pattern.compile("\\b(?:(?:llame|llamo|marque|marco|telefonee|hable|"
            + "hablo|chiamo|telefono|parlo)1|(?:chiam|telefon|parl)ai|llamado|chiamato|ya (?:(?!(?:no|ni|nunca|jamas|tampoco)\\b)\\w+ )*(?:llame|marque))\\b");

    private static int checks;
    private static int failures;
    private static final List<String> told = new ArrayList<>();

    /** Every property, in the language now selected. Returns {checks, failures}. */
    static int[] run(List<Called> called) {
        checks = 0;
        failures = 0;
        told.clear();
        boolean italian = Language.italian();
        Set<String> verbs = words(italian ? VERBS_IT : VERBS_ES);
        Set<String> closed = words(italian ? CLOSED_IT : CLOSED_ES);
        closed.addAll(verbs);
        closed.addAll(words(FILLERS));
        List<String> others = new ArrayList<>(new TreeSet<>(words(italian ? OTHER_IT : OTHER_ES)));
        Set<String> both = new TreeSet<>(others);
        both.retainAll(closed);
        check("words in the closed list and out of it: " + both, both.isEmpty());
        for (String word : words(italian ? "devo vado domani poi venga cara passami chiami chiamarmi chiamo1" : "voy vamos tengo manana luego venga guapa hija no llamela llame1 llamo1 pasame")) {
            check("not in the closed list: " + word, !AskWords.now().closed.containsKey(word));
        }
        Set<String> added = new TreeSet<>();
        for (String phrase : AskWords.now().closed.keySet()) added.addAll(words(phrase));
        added.removeAll(closed);
        check("words added to the closed list and not here: " + added, added.isEmpty());
        check("at least 300 other words: " + others.size(), others.size() >= 300);
        for (Called c : called) otherWord(c, others, closed, verbs);
        random(called, italian ? SAVED_IT : SAVED_ES, others, closed, verbs);
        check("called with a past form: " + told.size() + " " + some(told), told.isEmpty());
        return new int[]{checks, failures};
    }

    /** One more word, anywhere: it asks, unless that word belongs to a phrase of the list or to whoever is called. */
    private static void otherWord(Called c, List<String> others, Set<String> closed, Set<String> verbs) {
        List<AskIntents.Person> people = people(c.saved);
        List<String> said = said(c.text, c.saved);
        List<String> wrong = new ArrayList<>();
        Set<String> extra = new TreeSet<>(others);
        for (String s : c.saved) extra.addAll(own(s));
        extra.addAll(closed);
        for (String word : extra) {
            for (int i = 0; i <= said.size(); i++) {
                List<String> more = new ArrayList<>(said);
                more.add(i, word);
                String text = String.join(" ", more);
                AskIntents.Match m = AskIntents.match(text, people);
                if (m.kind != AskIntents.Kind.CALL || isExplained(text, c.saved.get(m.contactIndex), c.saved, closed, verbs)) continue;
                wrong.add("«" + text + "» " + c.saved);
            }
        }
        check("one more word in «" + c.text + "» still dials: " + wrong.size() + " " + some(wrong), wrong.isEmpty());
    }

    /** Any sentence at all, from pieces of requests, names and other words. */
    private static void random(List<Called> called, String[] saved, List<String> others, Set<String> closed, Set<String> verbs) {
        Random random = new Random(20261229);
        List<String> small = new ArrayList<>(new TreeSet<>(closed));
        List<String> names = new ArrayList<>();
        for (String s : saved) names.addAll(own(s));
        List<String> start = new ArrayList<>(new TreeSet<>(verbs));
        int dialled = 0;
        List<String> unexplained = new ArrayList<>();
        List<String> several = new ArrayList<>();
        List<String> changed = new ArrayList<>();
        List<String> hidden = new ArrayList<>();
        int namesakes = 0;
        for (int n = 0; n < RANDOM_SENTENCES; n++) {
            List<String> said = new ArrayList<>();
            if (n % 3 > 0) { // a sentence that dials, with a change or two
                said.addAll(AskIntents.spoken(called.get(random.nextInt(called.size())).text));
                for (int i = random.nextInt(3); i > 0 && !said.isEmpty(); i--) said.remove(random.nextInt(said.size()));
                for (int i = random.nextInt(3); i > 0; i--) said.add(random.nextInt(said.size() + 1), pick(random, small, names, others));
                if (said.size() > 1 && random.nextInt(4) == 0) Collections.swap(said, random.nextInt(said.size()), random.nextInt(said.size()));
            } else {
                said.add(start.get(random.nextInt(start.size())));
                for (int i = random.nextInt(7); i >= 0; i--) said.add(pick(random, small, names, others));
            }
            String text = String.join(" ", said);
            List<String> list = new ArrayList<>(Arrays.asList(saved));
            Collections.shuffle(list, random);
            list = new ArrayList<>(list.subList(0, 1 + random.nextInt(FAMILY)));
            List<String> other = new ArrayList<>(list);
            Collections.shuffle(other, random);
            AskIntents.Match a = AskIntents.match(text, people(list));
            AskIntents.Match b = AskIntents.match(text, people(other));
            if (a.kind != b.kind || !who(a, list).equals(who(b, other))) changed.add("«" + text + "» " + list);
            Set<String> same = a.kind == AskIntents.Kind.CALL_WHO ? namesakes(said, list) : new TreeSet<>();
            if (same.size() > 1) namesakes++;
            if (!who(a, list).containsAll(same)) hidden.add("«" + text + "» " + list + " offers " + who(a, list));
            if (a.kind != AskIntents.Kind.CALL) continue;
            dialled++;
            String whom = a.choices.size() == 1 ? list.get(a.contactIndex) : "";
            if (!isExplained(text, whom, list, closed, verbs)) unexplained.add("«" + text + "» -> " + whom + " " + list);
            for (String rival : list) {
                if (!rival.equals(whom) && isAlso(text, whom, rival)) several.add("«" + text + "» -> " + whom + " or " + rival);
            }
        }
        check("random sentences that dial, enough to prove something: " + dialled, dialled > RANDOM_SENTENCES / 100);
        check("dialled with a word nobody explains, two requests or nobody named: " + unexplained.size() + " " + some(unexplained),
                unexplained.isEmpty());
        check("dialled when it may be somebody else as well: " + several.size() + " " + some(several), several.isEmpty());
        check("asked with somebody of the same name left out: " + hidden.size() + " " + some(hidden), hidden.isEmpty());
        check("questions about a name of several, enough to prove something: " + namesakes, namesakes > RANDOM_SENTENCES / 1000);
        check("the order of the list changed the answer: " + changed.size() + " " + some(changed), changed.isEmpty());
    }

    /**
     * «Llama a Rosa» and then a word that is nobody's: everybody called Rosa. Nobody when there is a «no», or when
     * the next word may say which Rosa, also heard one letter off («Luis Sueno» is «Luis Bueno»).
     */
    private static Set<String> namesakes(List<String> said, List<String> list) {
        Set<String> out = new TreeSet<>();
        int at = 1 + Math.max(String.join(" ", said).startsWith("llama a ") ? 1 : -1, said.get(0).equals("chiama") ? 0 : -1);
        if (at == 0 || at >= said.size() || !Collections.disjoint(said, NO)) return out;
        int after = at + 1; // «casa, anda, de Díaz» is «casa de Díaz»
        while (after < said.size() - 1 && AskIntents.isFiller(said.get(after))) after++;
        List<String> next = said.subList(at + 1, Math.min(after + 1, said.size()));
        for (String s : list) for (String w : own(s)) if (next.stream().anyMatch(n -> n.equals(w) || (w.length() > 3 && AskIntents.distance(n, w) == 1))) return out;
        if (AskWords.now().isLink(said.get(at)) || next.stream().anyMatch(w -> AskWords.now().isLink(w))) return out;
        for (String s : list) if (hers(s).contains(said.get(at)) && !RELATIONS.contains(said.get(at))) out.add(s);
        return out;
    }

    private static final Set<String> NO = words("no ni nunca jamas tampoco nada deja deje dejes dejar para pare evita evite olvida "
            + "olvidate basta non mai neanche nemmeno neppure niente smetti smetta smettere eviti");
    /** Those of the saved people above. */
    private static final Set<String> RELATIONS = words("hija hijo nieto nieta vecina vecino hermano hermana primo prima medico marido "
            + "suegra mujer madre padre mama papa doctor dr cuidadora enfermera amigo amiga tia abuela sobrina prima cunada mujer novio "
            + "nina nino doctora figlia figlio nipote vicina fratello sorella cugino cugina zia nonna nipotina amico amica medico badante "
            + "marito moglie suocera cognata fidanzato vicino infermiera dottore dottor dottoressa mamma dott");
    /** First names that go in twos, of the people above and in the sentences. */
    private static final Set<String> TWOS = words("jose maria antonio rosa jesus juan anna gian carlo");

    /** The words that name this contact on their own: not «Luisa» for «Pepe el de Luisa», nor «Luis» for «Hermana Luis». */
    private static Set<String> hers(String contact) {
        String[] p = contact.split("\\|");
        Set<String> out = new TreeSet<>();
        for (String part : p[0].split("[(/)]")) {
            for (String w : AskIntents.words(part.replaceAll("(?<=\\S) (de|del|di) .*", ""))) {
                out.addAll(own(w));
                if (RELATIONS.contains(w)) break;
            }
        }
        return out;
    }

    /**
     * Each word is in a phrase of the closed list or is the called person's own; there is one request and then
     * somebody is named, or «a Rosa, llámala». «Luis llama» is about Luis. And what names her is hers.
     */
    private static boolean isExplained(String text, String whom, List<String> list, Set<String> closed, Set<String> verbs) {
        if (PAST.matcher(String.join(" ", AskIntents.spoken(text))).find()) {
            told.add("«" + text + "» -> " + whom);
            return false;
        }
        if (whom.isEmpty()) return false;
        Set<String> own = own(whom);
        List<String> said = new ArrayList<>(said(text, list));
        boolean unwritten = false;
        for (int i = 1; i < said.size() && !whom.contains("|") && Collections.disjoint(own, RELATIONS); i++) {
            // «Mi hija Carmen», with nobody saved as a daughter.
            String relation = said.get(i);
            if (!RELATIONS.contains(relation) || !AskWords.now().articles.contains(said.get(i - 1))) continue;
            if (list.stream().anyMatch(s -> own(s.replaceAll(" (de|di) .*", "")).contains(relation))) return false;
            said.subList(i - 1, i + 1).clear();
            unwritten = true;
            break;
        }
        if (unwritten && list.stream().filter(s -> !s.equals(whom)).anyMatch(s -> !Collections.disjoint(hers(s), common(said, hers(whom))))) return false;
        String once = (" " + String.join(" ", said) + " ").replace(" llama llama ", " llama ").trim();
        int requests = 0;
        int named = 0;
        for (String w : once.split(" ")) {
            if (own.contains(w)) named++;
            else if (!closed.contains(w)) return false;
            if (!verbs.contains(w) || own.contains(w)) continue;
            requests++;
            if (named > 0 && !w.matches("llamal[aeo]|marcale|marquele")) return false;
        }
        return requests == 1 && isHers(said, whom) && inPhrases(said, own);
    }

    private static boolean isHers(List<String> said, String whom) {
        Set<String> named = common(said, hers(whom));
        if (whom.contains("|")) named.addAll(common(said, own("|" + whom.split("\\|")[1])));
        List<String> name = AskIntents.words(whom.replaceAll("[|(].*", ""));
        boolean twos = name.size() > 1 && TWOS.containsAll(name.subList(0, 2)) && !whom.startsWith("M");
        if (twos && name.stream().filter(w -> !Collections.disjoint(said, own(w))).count() == 1) return false; // «José» is not José Antonio
        return !named.isEmpty() && !(named.size() == 1 && named.contains("casa") && name.size() > 1);
    }

    /** Cut into whole phrases of the list and words of theirs, nothing is left: «he» alone is not «he dicho que llames». */
    private static boolean inPhrases(List<String> said, Set<String> own) {
        boolean[] ok = new boolean[said.size() + 1];
        ok[0] = true;
        for (int i = 0; i < said.size(); i++) {
            if (!ok[i]) continue;
            boolean inside = AskWords.now().of.contains(said.get(i)) && !Collections.disjoint(said.subList(0, i), own)
                    && !Collections.disjoint(said.subList(i, said.size()), own); // «María del Carmen» is María Carmen
            ok[i + 1] |= inside || own.contains(said.get(i));
            for (int end = i + 1; end <= said.size(); end++) {
                ok[end] |= AskWords.now().closed.containsKey(String.join(" ", said.subList(i, end)));
            }
        }
        return ok[said.size()];
    }

    private static Set<String> common(Collection<String> a, Set<String> b) {
        Set<String> out = new TreeSet<>(a);
        out.retainAll(b);
        return out;
    }

    /** Her words without the fillers, but «bueno» and «mira» right after a name, and any word in the name of somebody saved. */
    private static List<String> said(String text, List<String> list) {
        Set<String> names = new TreeSet<>();
        for (String s : list) for (String w : own(s.replaceAll("\\|.*", ""))) if (!RELATIONS.contains(w) && !AskWords.now().isLink(w)) names.add(w);
        List<String> out = new ArrayList<>();
        for (String w : AskIntents.spoken(text)) {
            boolean surname = w.matches("bueno|mira") && !out.isEmpty() && names.contains(out.get(out.size() - 1));
            if (surname || names.contains(w) || !words(FILLERS).contains(w)) out.add(w);
        }
        return out;
    }

    /** The other one has every word said of whoever is called, and the called one's name is not the only one said whole. */
    private static boolean isAlso(String text, String whom, String other) {
        Set<String> said = common(AskIntents.spoken(text), own(whom));
        // «Hija de Rosa» is a daughter, not a Rosa.
        return own(other.replaceAll(" (de|di) .*", "")).containsAll(said) && (!isWhole(text, whom) || isWhole(text, other));
    }

    /** The name in its order, once or more, and no word of it anywhere else. */
    private static boolean isWhole(String text, String contact) {
        String of = " (" + String.join("|", AskWords.now().of) + ")(?: (?:la|los|las|lo|il))?(?= )"; // «María del Carmen»
        String name = String.join(" ", AskIntents.words(contact.replaceAll("[|(].*", ""))).replaceAll(of, "");
        List<String> heard = new ArrayList<>(AskIntents.spoken(text));
        heard.removeIf(w -> AskIntents.isFiller(w) && !words(name).contains(w));
        String said = " " + String.join(" ", heard).replaceAll("\\bmari\\b", "maria").replaceAll(of, "").replace(" ", "  ") + " ";
        String rest = said.replace(" " + name.replace(" ", "  ") + " ", " ");
        return !rest.equals(said) && Collections.disjoint(words(rest), words(name));
    }

    @SafeVarargs
    private static String pick(Random random, List<String>... lists) {
        List<String> from = lists[random.nextInt(lists.length)];
        return from.get(random.nextInt(from.size()));
    }

    /** The words of a contact, the ways of saying the same one included. */
    private static Set<String> own(String contact) {
        Set<String> out = new TreeSet<>();
        String plain = contact.replaceAll("\\|(Familia|Famiglia)$", "").replaceAll("M\\.?ª", "María").replace("Dott.ssa", "Dottoressa");
        for (String w : AskIntents.words(plain)) {
            out.add(w);
            if (w.endsWith("s") && RELATIONS.contains(w.substring(0, w.length() - 1))) out.add(w.substring(0, w.length() - 1));
        }
        String[][] same = {{"maria", "mari", "maricarmen"}, {"carmen", "maricarmen"}, {"madre", "mama", "mamma"},
                {"padre", "papa", "babbo"}, {"doctor", "dr"}, {"dottore", "dott", "dottor"}, {"dottoressa", "dott", "ssa"}};
        for (String[] ways : same) {
            if (Language.italian() && ways[ways.length - 1].equals("maricarmen")) continue;
            if (!Collections.disjoint(out, Arrays.asList(ways)) && (!ways[0].equals("carmen") || out.contains("carmen"))) {
                out.addAll(Arrays.asList(ways));
            }
        }
        return out;
    }

    private static List<AskIntents.Person> people(List<String> saved) {
        List<AskIntents.Person> out = new ArrayList<>();
        for (String s : saved) {
            String[] p = s.split("\\|");
            out.add(new AskIntents.Person(out.size(), p[0], p.length > 1 ? p[1] : Language.pick("Familia", "Famiglia")));
        }
        return out;
    }

    private static Set<String> who(AskIntents.Match m, List<String> list) {
        Set<String> out = new TreeSet<>();
        for (int i : m.choices) out.add(list.get(i));
        return out;
    }

    private static Set<String> words(String text) {
        return new HashSet<>(Arrays.asList(text.split(" ")));
    }

    private static List<String> some(List<String> all) {
        return all.subList(0, Math.min(6, all.size()));
    }

    private static void check(String name, boolean ok) {
        checks++;
        if (ok) return;
        failures++;
        System.out.println("FAIL " + name);
    }
}
