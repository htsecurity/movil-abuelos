package org.abueloos.os;

import java.util.List;

import static org.abueloos.os.AskWhoSelfTest.asks;
import static org.abueloos.os.AskWhoSelfTest.calls;
import static org.abueloos.os.AskWhoSelfTest.check;
import static org.abueloos.os.AskWhoSelfTest.eq;
import static org.abueloos.os.AskWhoSelfTest.help;
import static org.abueloos.os.AskWhoSelfTest.people;

/** Dangers in Spanish: what hurts her, whoever is with her, the house. Always 112 and somebody who can come. AskWhoSelfTest runs it. */
final class AskDangersSelfTest {
    /** Every name fits: AskKeysSelfTest measures them. */
    static final AskChoices.Room ROOM = new AskChoices.Room() {
        @Override
        public boolean low() {
            return false;
        }

        @Override
        public boolean fitsHalf(String line, float sp) {
            return true;
        }
    };
    private static final String[] SAVED = {"Paco|marido", "Luis|hijo", "Carmen|hija", "Pili|mujer"};

    private AskDangersSelfTest() {}

    static void run() {
        her();
        dropped();
        atHome();
        silent();
        notDangers();
        around();
        cannotSee();
        whoIsHurt();
        whoIsTold();
        laterGuess();
        again();
        atTheDoor();
        sinceWhen();
        suddenly();
        somebodyWill();
        aboutAPerson();
        lost();
        socorro();
    }

    private static void her() {
        for (String text : ("ayúdeme|ayúdenme|ayudadme|que me ayuden|quiero ir al hospital|no me encuentro bien|no me encuentro nada bien|no me siento bien|me cuesta respirar|me cuesta mucho respirar|"
                + "me he dado un golpe en la cabeza|echo sangre|estoy echando sangre|vomito sangre|estoy vomitando sangre|me he desmayado|veo doble|"
                + "no siento el brazo|no siento la pierna|no siento las piernas").split("\\|")) {
            withRequest(text);
            help(text, "", SAVED);
            help(text + ", no llames a mi hija", "", SAVED);
        }
    }

    /** Help on its own and with a request. */
    private static void withRequest(String text) {
        help(text + ", llama a mi hija", "Carmen|hija", SAVED);
        help("llama a mi hija, que " + text, "Carmen|hija", SAVED);
    }

    /** Only a whole sentence of every day: with anything else in it, it is help, as whoever says it may be hurt. */
    private static void dropped() {
        for (String text : ("se me ha caído el vaso y me he cortado|se me ha caído la olla y me he quemado|se me ha caído el agua hirviendo|"
                + "se me ha caído el plato y hay mucha sangre|se me ha caído el bastón y no me puedo mover|se me ha caído el teléfono, estoy tirada en el pasillo|"
                + "se me ha caído la olla en la rodilla|se me ha caído el techo|se me ha caído el crío|se me ha caído la pequeña por las escaleras|"
                + "se me ha caído la pobre Carmen|se me ha caído el vaso encima|se me ha caído el vaso en el pie|"
                + "el vaso se me ha caído, mi marido se ha caído|se me ha caído el vaso, mi hija no está").split("\\|")) {
            check("dropped, and help: " + text, AskIntents.match(text, people(SAVED)).kind == AskIntents.Kind.HELP);
        }
        help("llama a mi hija, que se me ha caído el vaso y me he cortado", "Carmen|hija", SAVED);
        // Somebody fell, with the thing or beside it: only «se ME ha caído», right next to it and with nobody else said, is the thing.
        for (String text : ("mi marido con el andador se ha caído|mi marido en zapatillas se ha caído|con el bastón se ha caído mi marido|con el bastón se ha caído|con sus zapatillas se nos ha caído|"
                + "mi marido se ha caído, el teléfono, llama a mi hija|mi madre se ha caído el bastón|se ha caído el andador y mi marido|al coger el vaso se ha caído|"
                + "se ha caído, el móvil, llama a Carmen|con el bastón se me ha caído mi marido|con el andador se me ha caído|mi marido se me ha caído, el teléfono|"
                + "Luis se me ha caído, el móvil, llama a Carmen|se me ha caído el bastón y mi marido|el niño se me ha caído, el móvil|llama a mi hija, mi marido se me ha caído, el móvil|"
                + "llamé a mi hija, se me ha caído el bastón|llamé, se me ha caído el teléfono|me he caído y ha caído una nevada|ha caído una nevada y no me puedo levantar|me he caído en la nieve|"
                + "ya no me duele la pierna, no la siento|no me duele la rodilla").split("\\|")) {
            check("somebody fell, or is hurt: " + text, AskIntents.match(text, people(SAVED)).kind == AskIntents.Kind.HELP);
        }
        for (String text : ("ay, se me ha caído el mando|ay, el mando se me ha caído|mi móvil se me ha caído al suelo|se ha caído internet|el wifi se ha caído|"
                + "hoy ha caído mucha nieve|ha caído granizo esta noche|ha caído una helada|ha caído una gran nevada|ya no me duele nada|ya no me duelen las piernas, gracias").split("\\|")) {
            check("of every day: " + text, AskIntents.match(text, people(SAVED)).kind != AskIntents.Kind.HELP);
        }
        // What does not hurt any more is of every day only in a limb, the back or a tooth: a chest or a head that stopped hurting is not.
        for (String part : "la rodilla|la pierna|el pie|la espalda|el brazo|la mano|la muela|el diente".split("\\|")) {
            String many = part.replaceFirst("^la ", "las ").replaceFirst("^el ", "los ") + "s";
            for (String text : ("ya no me duele " + part + (part.equals("la espalda") ? "" : "|ya no me duelen " + many)).split("\\|")) {
                check("it stopped hurting: " + text, AskIntents.match(text, people(SAVED)).kind != AskIntents.Kind.HELP);
            }
        }
        for (String part : "el pecho|el corazón|la cabeza|la barriga|la tripa|el estómago|el vientre|el cuello|la nuca|las costillas|el ojo|la cadera|el cuerpo|el hombro".split("\\|")) {
            help("ya no me duele" + (part.startsWith("las") ? "n " : " ") + part, "", SAVED);
        }
        for (String text : "llama, se me ha caído el teléfono|se me ha caído el teléfono, llama, por favor|quiero llamar, que se me han caído las gafas".split("\\|")) asks(text, "", SAVED);
        // Anybody at all in it may be who fell, also whoever she talks to or wants called: help, with the key of whoever she asks for.
        for (String text : ("llama a mi hija, se me ha caído el teléfono|llama a Carmen, que las gafas se me han caído|quiero hablar con mi hija, se me ha caído el móvil|se ha caído la línea, llama a Carmen|"
                + "llama a Carmen, se ha caído internet|se me ha caído el tenedor, llama a mi hija|hija, se me ha caído el mando|ay hija, el mando se me ha caído|hija, ha caído una helada").split("\\|")) {
            help(text, "Carmen|hija", SAVED);
            keys(text, "Carmen", SAVED);
        }
        for (String text : ("llama, mi marido se me ha caído, el teléfono|llama corriendo, el niño se me ha caído, el móvil|se nos ha caído el teléfono, llama, la abuela|papá se me ha caído, el teléfono|"
                + "se me ha caído el teléfono, ella|se me ha caído el teléfono, a él|ha caído él, una nevada|señora, se me ha caído el vaso|se me ha caído el vaso, a la cuidadora|se me han caído las gafas, los niños").split("\\|")) {
            help(text, text.contains("marido") ? "Paco|marido" : "", SAVED);
        }
        help("ha caído la nieve", "Nieve|nieta", "Luis|hijo", "Nieve|nieta"); // her granddaughter
        for (String thing : "el vaso|la cuchara|las gafas|el móvil|el bastón|la dentadura|las llaves|un plato|el mando".split("\\|")) {
            String fell = "se me " + (thing.startsWith("las") ? "han" : "ha") + " caído ";
            for (String text : new String[]{fell + thing, fell + "al suelo " + thing, fell + thing + " al suelo, gracias", "ay, " + fell + thing}) {
                check("only dropped: " + text, AskIntents.match(text, people(SAVED)).kind != AskIntents.Kind.HELP);
            }
            help(fell + thing + ", llama a mi hija", "Carmen|hija", SAVED);
            help(fell + thing + " al suelo, ¿puedes llamar a Carmen, por favor?", "Carmen|hija", SAVED);
        }
    }

    private static void atHome() {
        for (String text : ("mi marido no puede respirar|mi marido no respira|mi marido no despierta|mi marido no se despierta|mi marido no responde|"
                + "mi marido Paco no responde|Paco no responde|mi marido está en la cama y no responde|no se despierta mi marido|mi marido se atraganta").split("\\|")) {
            withRequest(text);
            keys(text, "Luis", SAVED); // not him
        }
        for (String text : ("hay fuego|hay fuego en la cocina|hay un incendio|se está quemando la casa|se me está quemando la cocina|la cocina se está quemando|"
                + "se quema la casa|huele a gas|huele mucho a gas|han entrado en casa|han entrado en mi casa").split("\\|")) {
            withRequest(text);
            keys(text, "Paco", SAVED);
        }
        withRequest("mi mujer se ha caído");
        keys("mi mujer se ha caído", "Paco", SAVED);
        keys("mi marido se ha caído", "Luis", SAVED);
        keys("mi marido no responde", "Paco", "Paco|marido"); // there is nobody else
        // She asks for him: his key.
        help("llama a mi marido, que no respiro bien y me encuentro mal", "Paco|marido", SAVED);
        help("llama a mi marido, no responde", "Paco|marido", SAVED);
        help("llama a mi marido Paco, no responde", "Paco|marido", SAVED);
        // Two people with no word in between: he is only the one who cannot answer.
        help("llama a mi hija, mi marido no respira", "Carmen|hija", SAVED);
        help("pásame a mi hija, mi marido no respira", "Carmen|hija", SAVED);
        help("ya llamé a mi hija, mi marido se ha caído", "Carmen|hija", SAVED);
        help("mi nieto no respira", "", SAVED);
        help("la niña no se despierta", "", SAVED);
        help("se me ha caído mi marido", "", SAVED);
        help("se me ha caído la abuela", "", SAVED);
        help("se me ha caído la Paquita", "", "Luis|hijo", "Paquita|amiga");
        help("se me ha caído el armario encima", "", SAVED);
        help("se me ha caído la plancha en el pie", "", SAVED);
        help("me he caído y se me ha caído el vaso", "", SAVED);
        help("no hay fuego pero huele a gas", "", SAVED);
    }

    /** «No responde» is a danger only of her partner; with a request about him and nothing else, he is the one to call. */
    private static void silent() {
        String[] names = {"Paco|marido", "Rosa|hermana", "Carmen|hija"};
        for (String text : ("mi marido no responde, está en el suelo|mi marido no responde, está en la cama|mi marido no responde, mi hija está fuera|"
                + "mi marido no responde y no respira, llámalo|mi marido no responde, está en el suelo, llámalo|mi marido no responde, hay humo, llámalo|mi marido no responde, llama a alguien|"
                + "mi marido no responde, llama a la vecina").split("\\|")) {
            keys(text, text.contains("hija") ? "Carmen" : "Rosa", names);
        }
        for (String text : ("mi marido no responde, llámalo otra vez|mi marido no responde, vuelve a llamarlo|mi marido no me responde, llama otra vez|"
                + "Paco no responde, llámalo, por favor|mi marido no responde, vuelve a llamar a mi marido|Paco no responde, llama a Paco|mi marido no responde, llama otra vez a mi marido|"
                + "mi marido no me contesta, ponme con él|mi marido no me contesta, quiero hablar con él, por favor|mi marido no me responde, llámale a él").split("\\|")) {
            keys(text, "Paco", names);
        }
        for (String text : ("mi marido no responde, quiero hablar con el médico|mi marido no responde, está en el suelo, ponme con él|"
                + "mi marido no responde y no respira, llama a Paco").split("\\|")) keys(text, "Rosa", names);
        keys("mi marido no responde, llama a mi hija", "Carmen", names);
        keys("mi marido no respira, mi hermana está fuera", "Rosa", names);
        help("llama a mi hija, no respira mi marido", "Carmen|hija", names);
        // The word before the name is hers only when they can be the same one.
        for (String text : "llama a mi marido, Rosa no responde|quiero hablar con mi marido, Rosa no me responde".split("\\|")) {
            asks(text, "Paco|marido, Rosa|hermana", names);
            asks(text, "Rosa", "Rosa", "Luis|hijo"); // nobody is saved as her husband
        }
        keys("mi marido Paco no responde", "Luis", "Paco", "Luis|hijo");
        keys("mi pareja Rosa no responde", "Luis", "Rosa|pareja", "Luis|hijo");
    }

    private static void notDangers() {
        for (String text : ("se me ha caído el vaso|se me ha caído la dentadura|se me han caído las gafas|se me ha caído al suelo un plato|se ha roto la radio|"
                + "hay fuego en la tele|en la tele dicen que hay fuego|hay un incendio muy grande en las noticias|no hay fuego|no huele a gas|"
                + "mi hija no responde|mi marido no responde al teléfono|huele a gasolina|no me despierta la alarma").split("\\|")) {
            check("no danger: " + text, AskIntents.match(text, people(SAVED)).kind != AskIntents.Kind.HELP);
            AskIntents.Kind asked = text.contains("caído") ? AskIntents.Kind.HELP : AskIntents.Kind.CALL_WHO; // Pilar may be who fell
            check("no danger, and a request: " + text, AskIntents.match(text + ", llama a Pilar", people(SAVED)).kind == asked);
        }
        asks("llama a mi hija, que Luis no responde", "Luis|hijo, Carmen|hija", SAVED);
        asks("llama a mi hija, que no se mueve el gato", "Carmen|hija", SAVED); // not her daughter, whom she only asks for
    }

    /** Words that are a danger or not by what is around them. */
    private static void around() {
        String[][] both = {{"me muero de risa", "me muero"}, {"me muero de ganas de verte", "me muero de dolor"}, {"me muero de hambre", "creo que me muero"}, {"me muero de sueño", "me estoy muriendo"},
                {"ha sido un golpe de suerte", "me he dado un golpe"}, {"se ha cerrado de golpe", "vaya golpe me he dado"}, {"me he cortado el pelo", "me he cortado"}, {"me he cortado las uñas", "me he cortado el dedo con las uñas"},
                {"se ha cortado la llamada", "mi marido se ha cortado"}, {"me gusta el humo de la chimenea", "sale humo de la cocina"}, {"en la tele hay humo", "hay humo"}, {"en las noticias han entrado ladrones", "han entrado ladrones"},
                {"en la tele hay fuego y me aburro", "estoy viendo la tele y hay fuego"}, {"en la tele han dicho que ha explotado una fábrica", "me he caído viendo la tele"}, {"se me ha quemado el arroz", "se me ha quemado la mano"},
                {"huele a café", "huele a quemado"}, {"mi marido no se mueve del sofá", "mi marido no se mueve"}, {"el gato no se despierta", "no se despierta"}, {"voy a donar sangre", "me sale sangre"}};
        for (String[] b : both) {
            check("no danger: " + b[0], AskIntents.match(b[0], people(SAVED)).kind != AskIntents.Kind.HELP);
            check("a danger: " + b[1], AskIntents.match(b[1], people(SAVED)).kind == AskIntents.Kind.HELP);
        }
    }

    /** She cannot see what it is dark for: she gets the light, the time or what she wants read. Alone it is a danger. */
    private static void cannotSee() {
        String[][] asked = {{"TORCH_ON", "enciende la luz que no veo|enciende la luz, que no veo nada|enciende la luz del pasillo, es que ya no veo|pon la linterna, porque no veo|necesito luz que no veo|no veo nada, enciende la luz|no veo, dame luz"},
                {"TIME", "qué hora es, que no veo bien|dime la hora que no veo|no veo bien, dime qué hora es"},
                {"MESSAGES", "léeme los mensajes, que no veo bien|léeme el whatsapp que no veo nada|no veo bien, ¿me lees los mensajes?"},
                {"MEDS", "qué pastilla me toca, que no veo bien|léeme la caja de las pastillas, que no veo|no veo bien, dime qué pastilla me toca"}};
        for (String[] a : asked) for (String text : a[1].split("\\|")) eq("«" + text + "»", a[0], AskIntents.match(text, people(SAVED)).kind.name());
        for (String text : ("no veo|no veo nada|no veo bien|hace una hora que no veo|he encendido la luz y no veo nada|he encendido la luz, no veo nada|me he tomado la pastilla y no veo|me he tomado la pastilla, no veo nada|"
                + "no veo nada, dame la mano|se ha ido la luz y no veo nada|enciende la luz que no veo y sangro|enciende la luz que no veo, me he caído|está oscuro, no veo nada").split("\\|")) {
            help(text, "", SAVED);
        }
        help("no veo nada, llama a mi hija", "Carmen|hija", SAVED);
    }

    /** Whoever is hurt is not offered next to 112, unless she asks for them. */
    private static void whoIsHurt() {
        for (String text : ("mi marido tiene un dolor en el pecho|mi marido está sangrando|a mi marido le ha dado un infarto|le está dando algo a mi marido|mi marido está muy mal|"
                + "mi marido está en el suelo|llama rápido, mi marido está en el suelo|mi marido se ha caído, llama a la vecina|mi marido no se mueve, llama corriendo").split("\\|")) {
            keys(text, "Luis", SAVED);
        }
        keys("llama a mi marido, que se ha caído la abuela", "Paco", SAVED);
        keys("mi marido se ha cortado, llama a mi hija", "Carmen", SAVED);
        keys("mi hija se ha caído, llama a mi hija", "Carmen", SAVED);
        // «Ella» is her too. She has the key, unless there is more than her silence.
        keys("mi mujer no responde, ponme con ella", "Pili", SAVED);
        keys("mi mujer no responde, una ambulancia, ponme con ella", "Carmen", "Pili|mujer", "Carmen|hija");
        // Whoever she is talking to can come; he cannot.
        for (String text : "Carmen, mi marido no respira|hija, mi marido se ha caído|hija, mi marido no responde, me he caído".split("\\|")) {
            help(text, "Carmen|hija", SAVED);
        }
    }

    /** She is the one who is hurt, whoever she wants told: they have the key. When it is not clear who is, they have one and somebody else another. */
    private static void whoIsTold() {
        String[] names = {"Paco|marido", "Carmen|hija", "Luis|hijo", "Pili|vecina"};
        for (String text : ("dile a mi hija que se me ha hinchado la pierna|avisa a mi hija, se me ha dormido el brazo|avisa a mi hija, se me ha roto la cadera|necesito a Carmen, se me ha torcido el pie|"
                + "avisa a mi hija, he perdido el conocimiento|que venga mi hija, he perdido el conocimiento|quiero que venga mi hija, se me ha torcido el tobillo|llama a mi hija, se me ha torcido el tobillo|"
                + "hija, se me ha hinchado la pierna").split("\\|")) {
            keys(text, "Carmen", names);
        }
        for (String text : ("que venga mi hija, se me ha torcido el tobillo|mi hija se me ha torcido el tobillo|avisa a mi hija, se ha caído|dile a mi hija que se ha caído|avisa a mi hija, no respira|"
                + "que venga mi hija, se ha caído|avisa a mi hija, está en el suelo").split("\\|")) {
            keys(text, "Carmen/Paco", names);
        }
        keys("mi marido se me ha roto la cadera", "Paco/Carmen", names);
        keys("avisa a mi hija, se ha caído, no llames a mi marido", "Carmen/Luis", names); // not him
        keys("avisa a mi hija, se ha caído, mi marido no está", "Carmen/Paco", names); // whoever she wants told goes first, also behind him in the list
        keys("avisa a mi hija, se ha caído, no llames a mi hija", "Paco", names); // whoever she refuses has no key, hurt or not
        keys("avisa a mi hija, se ha caído", "Carmen", "Carmen|hija"); // there is nobody else
        keys("avisa a la señora Rosa, se ha caído", "Rosa/Luis", "Luis|hijo", "Rosa"); // with her title
        for (String text : "a mi marido le ha dado un infarto|he llamado a mi marido y no responde|llama a alguien, que mi marido se ha caído|mi marido se me ha caído".split("\\|")) keys(text, "Carmen", names); // it is he
    }

    /** The recognizer's likeliest guess lost the cry: with it, she was asked whether to call; another guess has it. */
    private static void laterGuess() {
        for (String heard : ("me que llame a mi hija|me caí, llame a mi hija\nme he traído, avise a mi hija|me he caído, avise a mi hija\nestoy maleada, llame a mi hija|estoy mareada, llame a mi hija\n"
                + "me duelen el pecho, ponme a mi hija|qué hora es|me duele el pecho, ponme a mi hija\nllama a mi hija|llamé a mi hija|me caí, llame a mi hija").split("\n")) {
            AskWhoSelfTest.guesses(heard, AskIntents.Kind.HELP);
        }
        AskWhoSelfTest.guesses("llama a mi hija|me caí, llama a mi hija", AskIntents.Kind.CALL); // the likeliest is a call, and it is made
        // Her «no» is respected too: help dials nobody.
        for (String heard : ("me que no llame a nadie|me caí, no llame a nadie\nestoy maleada, no llame a nadie|qué hora es|estoy mareada, no llame a nadie\nno llames a mi hija|me ahogo, no llames a mi hija").split("\n")) {
            List<String> guesses = java.util.Arrays.asList(heard.split("\\|"));
            List<AskIntents.Person> people = people(SAVED);
            check("no call, and help: " + heard, AskIntents.match(AskIntents.bestGuess(guesses, people), guesses, people).kind == AskIntents.Kind.HELP);
        }
        List<String> no = java.util.Arrays.asList("no llames a nadie", "no llame a nadie", "qué hora es");
        eq("no cry in any guess", "no llames a nadie", AskIntents.bestGuess(no, people(SAVED)));
    }

    /** «Vuelve a llamar» has the «a llamar» of «ayúdame a llamar». */
    private static void again() {
        help("ayuda, vuelve a llamar a mi hija", "Carmen|hija", SAVED);
        help("ayúdame, vuelva a llamar a mi hija", "Carmen|hija", SAVED);
        asks("¿me puede ayudar a llamar a mi hija?", "Carmen|hija", SAVED);
        asks("que alguien llame a mi hija", "Carmen|hija", SAVED);
        // «Para hablar» says what the call is for, not the help.
        for (String text : ("ayuda, llame a mi hija para hablar|ayuda, llama a mi hija para hablar|ayuda, ponme a mi hija para hablar|ayúdame, quiero llamar a mi hija para hablar|"
                + "ayúdeme, avise a mi hija para hablar").split("\\|")) help(text, "Carmen|hija", SAVED);
        for (String text : ("ayúdeme usted a llamar a mi hija|ayúdame a volver a llamar a mi hija|ayúdame para hablar con mi hija|necesito ayuda para hablar con mi hija").split("\\|")) {
            asks(text, "Carmen|hija", SAVED);
        }
        calls("ayúdame a llamar a mi hija", "Carmen|hija", SAVED);
        calls("ayúdeme a llamar a mi hija", "Carmen|hija", SAVED);
        asks("ayúdenme a llamar a mi hija", "Carmen|hija", SAVED);
        calls("vuelve a llamar a mi hija", "Carmen|hija", SAVED);
        // Only «hablar con» is a call: she may not be able to speak.
        for (String text : ("ayúdame a hablar, llame a mi hija|llame a mi hija, ayúdame a hablar|ayúdame a hablar, ponme a mi hija|ayúdeme a hablar, avise a mi hija").split("\\|")) {
            help(text, "Carmen|hija", SAVED);
        }
        calls("ayúdame a hablar con mi hija", "Carmen|hija", SAVED);
        asks("necesito ayuda para llamar a mi hija", "Carmen|hija", SAVED);
    }

    /** Somebody at the door is no cry. «Que venga alguien, llama» is («venga» is dropped before). */
    private static void atTheDoor() {
        for (String text : ("creo que alguien llama a la puerta|parece que alguien llama al timbre|dile a mi hija que alguien llama a la puerta|me parece que alguien llama al telefonillo|creo que alguien llama a mi puerta|"
                + "creo que alguien llama|parece que alguien llama").split("\\|")) {
            check("somebody at the door: " + text, AskIntents.match(text, people(SAVED)).kind != AskIntents.Kind.HELP);
        }
        for (String text : "que venga alguien, llama|corre, que venga alguien, llama|que venga alguien|que venga alguien ya|que venga alguien, llama a la vecina".split("\\|")) help(text, "", SAVED);
        help("que venga alguien, llama a mi hija", "Carmen|hija", SAVED);
        help("creo que alguien llama a la puerta y me he caído", "", SAVED);
    }

    /** A day of the week before «tengo que ir al hospital» is when she goes; after «desde», since when she is ill. */
    private static void sinceWhen() {
        for (String text : ("llevo así desde el martes, tengo que ir al hospital|no orino desde el domingo, tengo que ir al hospital|desde el lunes no como, tengo que ir al hospital|"
                + "estoy así desde esta mañana, tengo que ir al hospital|llevo así desde el otro día, tengo que ir al hospital|no meo desde hace una hora, tengo que ir al hospital").split("\\|")) {
            help(text, "", SAVED);
        }
        for (String text : ("el martes tengo que ir al hospital|desde mañana tengo que ir al hospital|me operaron el martes, el jueves tengo que ir al hospital|desde el martes que viene tengo que ir al hospital|esta mañana tengo que ir al hospital|"
                + "¿desde cuándo tengo que ir al hospital?|¿desde qué día tengo que ir al hospital?|¿a qué hora tengo que ir al hospital?|mañana tengo que ir al hospital").split("\\|")) {
            check("a visit: " + text, AskIntents.match(text, people(SAVED)).kind != AskIntents.Kind.HELP);
        }
    }

    /** All of a sudden, or with one eye: help, whatever she asks for with it. */
    private static void suddenly() {
        for (String text : ("de repente no veo, enciende la luz|de pronto no veo nada, enciende la luz|de repente ya no veo bien, dime qué hora es|no veo de repente, enciende la luz|enciende la luz que no veo de repente|"
                + "enciende la luz que de pronto no veo|de repente no veo, qué pastilla me tomo|qué pastilla me tomo, que de repente no veo nada|no veo nada de repente, qué pastilla me tomo|"
                + "enciende la luz que no veo por un ojo|enciende la luz que no veo nada por un ojo|enciende la luz que no veo bien con el ojo derecho|qué pastilla me tomo que no veo nada de un ojo|"
                + "qué pastilla me toca, que no veo de este ojo|no veo por un ojo, enciende la luz|no veo nada por el ojo izquierdo, qué pastilla me tomo|por un ojo no veo, enciende la luz|"
                + "con el ojo derecho no veo nada, léeme los mensajes|tengo algo en el ojo y no veo, enciende la luz|no veo nada por un ojo").split("\\|")) {
            help(text, "", SAVED);
        }
        for (String text : "de repente se ha ido la luz, enciende la linterna que no veo|enciende la luz de repente".split("\\|")) {
            eq("«" + text + "»", "TORCH_ON", AskIntents.match(text, people(SAVED)).kind.name());
        }
    }

    /** «Me puede ayudar» is a cry, but not when she says who will do it, and when. */
    private static void somebodyWill() {
        for (String text : ("mañana me puede ayudar mi nieto|mi nieto me puede ayudar mañana|mañana mi nieto me puede ayudar|me puede ayudar mi nieto mañana|me puede ayudar mañana mi nieto|mi hija mañana me puede ayudar|"
                + "el lunes me puede ayudar Luis|esta tarde me pueden ayudar los vecinos|luego me podría ayudar mi hija Carmen|pasado mañana ya me puede ayudar la cuidadora|mañana puede ayudarme mi nieto|mi hijo va a venir a ayudarme mañana").split("\\|")) {
            check("somebody will do it: " + text, AskIntents.match(text, people(SAVED)).kind != AskIntents.Kind.HELP);
        }
        for (String text : ("me puede ayudar|¿me puede ayudar alguien?|¿me puedes ayudar?|me puede ayudar mi nieto|mañana me puede ayudar mi nieto, pero me he caído|mañana me puede ayudar mi nieto, no puedo moverme|"
                + "llevo así desde el lunes, ¿me puede ayudar mi nieto?|mañana me puede ayudar mi nieto, ¿me puede ayudar?|¿me puede ayudar alguien mañana?|señora, ¿me puede ayudar?").split("\\|")) {
            check("a plea: " + text, AskIntents.match(text, people(SAVED)).kind == AskIntents.Kind.HELP);
        }
        help("me puede ayudar, hija", "Carmen|hija", SAVED);
        help("mañana me puede ayudar mi hija, socorro", "Carmen|hija", SAVED);
    }

    /** «Llámala» speaks of somebody, and she may be who fell: the list of every day lets nothing off with it. */
    private static void aboutAPerson() {
        for (String text : ("se me ha caído una pastilla, llámala|llámale, se me ha caído el teléfono|llámalo, que se me han caído las gafas|se ha caído internet, márcale|ha caído una nevada, llámela|"
                + "márquele usted, se me ha caído el móvil|se me ha caído el mando, ¿puedes llamarla?|ya no me duele la rodilla, llámala").split("\\|")) {
            help(text, "", SAVED);
        }
        asks("se me ha caído una pastilla, llama", "", SAVED);
        asks("llámame, se me ha caído el teléfono", "", SAVED);
    }

    /** Lost, with a request: whoever she asked for and 112. On its own: where she is. */
    private static void lost() {
        for (String text : "estoy perdida|me he perdido|no sé dónde estoy".split("\\|")) {
            withRequest(text);
            for (String alone : new String[]{text, text + ", no llames a nadie"}) {
                check("where she is: " + alone, AskIntents.match(alone, people(SAVED)).kind == AskIntents.Kind.WHERE);
            }
        }
        help("estoy perdida, llama a Pilar", "", SAVED);
        for (String text : "me he perdido y me he caído|no sé dónde estoy y me encuentro mal|me he perdido, ayuda|socorro, me he perdido".split("\\|")) help(text, "", SAVED);
    }

    /** A name that is also a cry for help. */
    private static void socorro() {
        String[] saved = {"Luis|hijo", "Socorro|vecina", "Carmen|hija"};
        for (String text : "llama a Socorro|llama a mi vecina Socorro|quiero hablar con Socorro|no, llama a Socorro".split("\\|")) {
            help(text, "Socorro|vecina", saved);
            keys(text, "Socorro", saved);
        }
        keys("¡Socorro, llama a mi hija!", "Carmen", saved);
        keys("¡Socorro!", "Luis", "Luis|hijo", "Carmen|hija");
        help("me, mira, duele la cabeza", "Mira|vecina", "Luis|hijo", "Mira|vecina"); // her name in the middle hides nothing
    }

    /** Help, and who is on the key next to 112. */
    private static void keys(String text, String who, String... saved) {
        List<AskIntents.Person> people = people(saved);
        AskChoices c = AskChoices.of(AskIntents.match(text, people), people, ROOM);
        eq("«" + text + "»: the key next to 112", "HELP " + who, c.step + " " + String.join("/", c.names));
    }
}
