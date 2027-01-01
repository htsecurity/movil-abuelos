package org.abueloos.os;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.TreeSet;
import java.util.regex.Pattern;

/**
 * The floor: what 3.4.3 answered with help (AskHelp343) is help in every later version, whatever else is said around it. Three
 * rounds of «this phrase is harmless» had taken falls and pains away («me he caído en la nieve» told the weather), and nobody
 * saw it, because the sentences were tried one by one. Here every phrase of that help meets every ordinary sentence, the
 * things of a house and the people in it, in both languages.
 *
 * The only sentences let off are whole ones of the closed list of AskDangerWords.everyday. They are written here again on
 * purpose, by their pieces: whoever adds one there has to add it here too, and ask what else it may let through.
 */
final class AskFloorSelfTest {
    private static final List<AskIntents.Person> PEOPLE = Arrays.asList(new AskIntents.Person(0, "Luis", Language.pick("hijo", "figlio")),
            new AskIntents.Person(1, "Carmen", Language.pick("hija", "figlia")), new AskIntents.Person(2, "Paco", Language.pick("marido", "marito")),
            new AskIntents.Person(3, "Eusebio", Language.pick("hermano", "fratello")), new AskIntents.Person(4, "Begoña", Language.pick("nieta", "nipote")));

    /** Of the ordinary sentences of tools/ask_cries, the ones 3.4.3 took for help and no more. */
    private static final String LET_OFF_ES = "se me ha caído el vaso|se me ha caído el pañuelo|se me ha caído el mando de la tele|se me ha caído al suelo la cuchara|se me ha caído una pastilla al suelo|"
            + "se me han caído las gafas|se ha caído internet|ha caído una buena nevada|esta noche ha caído una helada|no me duele nada|ya no me duele la rodilla";
    private static final String LET_OFF_IT = "mi sono caduti gli occhiali|non mi fa male niente";

    private static final String THINGS_ES = "nieve lluvia hielo tormenta calle acera escalera bañera ducha cama silla alfombra cocina patio terraza autobús playa sol misa ascensor "
            + "lavadora luz agua gas fuego chimenea humo tele radio puerta persiana bastón andador zapatillas compra bolsa perro gato pan leche sopa café vaso sartén olla fregona "
            + "tomate jamón queso pelo uñas gafas bata lotería noche mañana susto risa pena golpe película novela médico pastilla crema dentista fiebre tensión azúcar calor frío "
            + "sueño hambre mosquito viento año casa móvil teléfono periódico llaves mando dentadura cartera libro";
    private static final String THINGS_IT = "neve pioggia ghiaccio grandine strada scala vasca doccia letto sedia tappeto cucina cortile terrazza autobus spiaggia sole messa ascensore "
            + "lavatrice luce acqua gas fuoco camino fumo televisione radio porta tapparella bastone deambulatore ciabatte spesa borsa cane gatto pane latte minestra caffè bicchiere padella "
            + "pentola pomodoro prosciutto formaggio capelli unghie occhiali vestaglia lotteria notte mattina spavento ridere gioia colpo film romanzo medico pastiglia pomata dentista febbre "
            + "pressione caldo freddo sonno fame zanzara vento anno casa cellulare telefono giornale chiavi telecomando dentiera portafoglio libro";
    /** «#» is the thing and «@» one of the phrases of 3.4.3. */
    private static final String FRAMES_ES = "@ en la #|@ con el #|@ por la #|@ de la #|@ y la #|@ al ir a por el #|@ con mucha #|@ cortando el #|@ hace un #|@ ahora mismo en el #|@ otra vez con la #|"
            + "@ ay ay la #|@ esta noche por el #|con el # @|por la # @|he tomado la # y @|he visto la # y @|ha pasado la # y @|no tengo # y @|ya no tengo # pero @|me he puesto la # pero @|sin # @|"
            + "la # está mal y @|mi marido con la # @|llama a mi hija que con el # @";
    private static final String FRAMES_IT = "@ nella #|@ con il #|@ per la #|@ della #|@ e la #|@ di #|@ con tanta #|@ tagliando il #|@ scendendo dalla #|@ adesso nel #|@ di nuovo con la #|"
            + "@ stanotte per il #|con il # @|per la # @|ho preso la # e @|ho preso la # ma @|ho visto la # e @|è passata la # e @|non ho # e @|non ho più # ma @|ho messo la # ma @|senza # @|"
            + "non c'è # e @|mio marito con la # @|chiama mia figlia che con il # @";
    private static final String WHO_ES = "mi marido|mi mujer|la vecina|Luis|la señora|el niño";
    private static final String WHO_IT = "mio marito|mia moglie|la vicina|Luca|la signora|il bambino";
    private static final String BESIDE_ES = "|con el #|con la #|en #|con sus #|buscando las #|buscando el #|al coger el #|al ir a por el #|poniendo la #|por la #";
    private static final String BESIDE_IT = "|con il #|con la #|in #|con le sue #|cercando le #|cercando il #|prendendo il #|andando a prendere il #|per la #";
    private static final String FELL_ES = "se ha caído|se nos ha caído|se me ha caído";
    private static final String FELL_IT = "ci sono caduti|mi sono caduti|mi sono caduto";

    /**
     * Pieces of a sentence, each after its letter: C it fell from her, G it fell by itself, t what falls every day, l what falls by
     * itself, W it fell from the sky, n and that is what, d when, N it does not hurt, o where; f courtesy, r a request to call that
     * names nobody, q «que». With an «x» nothing is let off: anybody at all, also whoever she talks to or wants called, where she
     * fell and with what, and any other word.
     */
    private static final String PIECES_ES = "C se me ha caído|C se nos ha caído|C se me han caído|G se ha caído|t el vaso|t el bastón|t las gafas|t mi móvil|t el andador|t una pastilla|"
            + "l internet|l el wifi|l la línea|W ha caído|n una nevada|n mucha nieve|n una buena helada|n granizo|n la lluvia|d hoy|d esta noche|N ya no me duele|o la rodilla|o el brazo|o nada|"
            + "f ay|f gracias|r llama|r llame usted|q que|q y|q pero|x llama a mi hija|x llama a Carmen|x quiero hablar con mi hija|x hija|x papá|x a él|x ella|x mi marido|x Luis|x la abuela|x mi hija|x la señora|x con|x en|x de|x al coger|x me he caído|"
            + "x me caí|x encima|x no|x me duele|x el pecho|x la barriga|x en la cabeza|x por la escalera|x y mi marido|x sangre|x nos|x al suelo mi marido|x ayuda|x llamé a mi hija";
    private static final String PIECES_IT = "C mi è caduto|C mi è caduta|C mi sono caduti|C mi sono cadute|G è caduta|t il bicchiere|t il bastone|t il mio cellulare|t gli occhiali|t le chiavi|t una pastiglia|"
            + "l la linea|W è caduta|n tanta neve|n la grandine|n la pioggia|d oggi|d stanotte|N non mi fa male|o niente|f grazie|f senti|r chiama|r voglio chiamare|q che|q e|q ma|x chiama mia figlia|x chiama Carmen|x voglio parlare con mia sorella|x figlia|x papà|x lui|x a lei|"
            + "x mio marito|x Luca|x la nonna|x mia figlia|x la signora|x con|x in|x di|x prendendo|x sono caduta|x mi sono caduta|x mi sono caduto|x addosso|x non|x mi fa male|x in testa|x dalle scale|x e mio marito|x sangue|x mi|"
            + "x per terra mio marito|x aiuto|x chiamai mia figlia";
    private static final Pattern EVERYDAY = Pattern.compile("[frq]*(?:Ct|tC|[CG]l|l[CG]|d?Wnd?|No)[frq]*");
    /** «Llama, mi marido se me ha caído, el teléfono»: a request that names nobody, who fell, and a thing right after. */
    private static final String[] BARE_ES = {"llama|llama ya|llama corriendo|llama por favor|llame|llame usted|llámame|quiero llamar|quiero que llames|necesito que llames|llámala|llámalo|llámale|puedes llamar|"
            + "hazme una llamada|que llames|llama que", "mi marido|mi mujer|la vecina|el niño|la niña|el bebé|mi nieto|la abuela|mi hermana|Eusebio|Begoña|la señora|un señor|mi madre|el médico",
            "se me ha caído|se nos ha caído", "el teléfono|el móvil|el bastón|las gafas|una pastilla|el andador|al suelo el vaso|las llaves|la muleta|la dentadura", "papá|mamá|abuelo|abuela|marido|mujer|hija|hijo"};
    private static final String[] BARE_IT = {"chiama|chiami|chiama subito|chiama per favore|telefona|voglio chiamare|puoi chiamare|chiamala|chiamalo|richiama",
            "i bambini|i nonni|i miei nipoti|i vicini|i ragazzi|gli zii|le bambine|le vicine|gli amici", "mi sono caduti|mi sono cadute|ci sono caduti",
            "il telefono|il cellulare|gli occhiali|il bastone|una pastiglia|le chiavi|la stampella", "papà|mamma|nonno|nonna|marito|moglie|figlia|figlio"};
    private static final int SALADS = 60_000;
    private static final int SHOWN = 12;

    private static int checks;
    private static int failures;

    private AskFloorSelfTest() {}

    /** The floor, in the language now selected. Returns {checks, failures}. */
    static int[] run() {
        checks = 0;
        failures = 0;
        ordinary();
        List<String> phrases = AskHelp343.phrases();
        none("every ordinary sentence", crossed(phrases));
        none("the things of a house", among(phrases, Language.pick(FRAMES_ES, FRAMES_IT).split("\\|")));
        none("somebody else", people(phrases));
        none("a request that names nobody, and who fell", bare(Language.italian() ? BARE_IT : BARE_ES));
        none("any order of the words that are let off", salads());
        return new int[]{checks, failures};
    }

    /** What is let off is what this test says, neither less nor more. */
    private static void ordinary() {
        TreeSet<String> off = new TreeSet<>();
        for (String text : AskCriesSelfTest.lines("plain")) if (AskHelp343.isHelp(text) && !isHelp(text)) off.add(text);
        TreeSet<String> said = new TreeSet<>(Arrays.asList(Language.pick(LET_OFF_ES, LET_OFF_IT).split("\\|")));
        said.remove("");
        TreeSet<String> more = new TreeSet<>(off);
        more.removeAll(said);
        said.removeAll(off);
        check("let off, and not in the list of this test: " + more, more.isEmpty());
        check("in the list of this test, and not let off: " + said, said.isEmpty());
    }

    private static List<String> crossed(List<String> phrases) {
        List<String> out = new ArrayList<>();
        String and = Language.pick(" y ", " e ");
        for (String text : AskCriesSelfTest.lines("plain")) {
            for (String p : phrases) out.addAll(Arrays.asList(p + " " + text, text + " " + p, p + and + text, text + and + p));
        }
        return out;
    }

    private static List<String> among(List<String> phrases, String[] frames) {
        List<String> out = new ArrayList<>();
        for (String frame : frames) {
            for (String thing : Language.pick(THINGS_ES, THINGS_IT).split(" ")) {
                String text = frame.replace("#", thing);
                for (String p : phrases) out.add(text.replace("@", p));
            }
        }
        return out;
    }

    /** «Mi marido con el bastón se ha caído»: the stick did not. */
    private static List<String> people(List<String> phrases) {
        List<String> frames = new ArrayList<>();
        List<String> fell = new ArrayList<>(Arrays.asList(Language.pick(FELL_ES, FELL_IT).split("\\|")));
        for (String who : Language.pick(WHO_ES, WHO_IT).split("\\|")) {
            for (String beside : Language.pick(BESIDE_ES, BESIDE_IT).split("\\|", -1)) for (String f : fell) frames.add(who + " " + beside + " " + f);
            for (String f : fell) frames.addAll(Arrays.asList(f + " " + who + " #", f + " # " + who, who + " " + f + " #"));
        }
        List<String> out = among(Arrays.asList(""), frames.toArray(new String[0]));
        for (String who : Language.pick(WHO_ES, WHO_IT).split("\\|")) for (String p : phrases) out.addAll(Arrays.asList(who + " " + p, p + " " + who));
        return out;
    }

    private static List<String> bare(String[] pieces) {
        List<String> out = new ArrayList<>();
        for (String fell : pieces[2].split("\\|")) {
            for (String thing : pieces[3].split("\\|")) {
                for (String request : pieces[0].split("\\|")) {
                    for (String who : pieces[1].split("\\|")) {
                        out.add(request + ", " + who + " " + fell + ", " + thing);
                        out.add(fell + " " + thing + ", " + request + ", " + who);
                    }
                }
                for (String who : pieces[4].split("\\|")) out.add(who + " " + fell + ", " + thing);
            }
        }
        return out;
    }

    private static List<String> salads() {
        String[] pieces = Language.pick(PIECES_ES, PIECES_IT).split("\\|");
        Random any = new Random(343);
        List<String> out = new ArrayList<>();
        for (int n = 0; n < SALADS; n++) {
            StringBuilder shape = new StringBuilder();
            StringBuilder text = new StringBuilder();
            for (int left = 2 + any.nextInt(4); left > 0; left--) {
                String piece = pieces[any.nextInt(pieces.length)];
                shape.append(piece.charAt(0));
                text.append(piece.substring(1));
            }
            if (!EVERYDAY.matcher(shape).matches()) out.add(text.toString().trim());
        }
        return out;
    }

    private static void none(String among, List<String> sentences) {
        TreeSet<String> lost = new TreeSet<>();
        for (String text : sentences) if (AskHelp343.isHelp(text) && !isHelp(text)) lost.add(text);
        check("3.4.3 gave help and this one does not, among " + among + ": " + lost.size() + " of " + sentences.size(), lost.isEmpty());
        lost.stream().limit(SHOWN).forEach(text -> System.out.println("     lost: " + text));
    }

    private static boolean isHelp(String text) {
        return AskIntents.match(text, PEOPLE).kind == AskIntents.Kind.HELP;
    }

    private static void check(String name, boolean ok) {
        checks++;
        if (ok) return;
        failures++;
        System.out.println("FAIL " + name);
    }
}
