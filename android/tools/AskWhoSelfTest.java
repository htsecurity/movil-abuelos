package org.abueloos.os;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** Who PREGUNTAR calls, in Spanish: exactly the right person, or a question (never a guess). AskSelfTest runs it. */
final class AskWhoSelfTest {
    private AskWhoSelfTest() {}

    private static int checks;
    private static int failures;
    /** Every sentence that must dial, for AskCallsSelfTest. */
    private static final List<AskCallsSelfTest.Called> CALLED = new ArrayList<>();

    /** Returns {checks, failures}, those of AskCallsSelfTest included. */
    static int[] run() {
        callsRightPerson();
        callsRelations();
        callsOfSomebodyElse();
        callsHesitation();
        callsOff();
        callsWhichOne();
        callsNameOrder();
        callsTalkedAbout();
        callsNotKnowingHow();
        callsSavedNames();
        callsHelp();
        callsReviewed();
        everybodyWithTheName();
        relationsAndNames();
        somebodyElsesWord();
        surnames();
        talkedTo();
        insteadOfHer();
        dangerStaysHelp();
        everydayWays();
        callAlreadyMade();
        AskDangersSelfTest.run();
        callsAnyOrder();
        int[] any = AskCallsSelfTest.run(CALLED);
        return new int[]{checks + any[0], failures + any[1]};
    }

    /** Calls the right one, among names and surnames that share words. */
    private static void callsRightPerson() {
        calls("llama a José Antonio", "José Antonio", "Antonio", "José Antonio");
        calls("llama a Antonio", "Antonio", "Antonio", "José Antonio");
        calls("llama a Rosa Ruiz", "Rosa Ruiz", "Rosa", "Rosa López", "Rosa Ruiz", "María Rosa");
        calls("llama a Rosa", "Rosa", "Rosa", "Rosa López");
        calls("llama a Rosa", "Rosa López", "Rosa López", "Luis");
        asks("llama a Rosa", "Rosa López, Rosa Ruiz", "Rosa López", "Rosa Ruiz");
        asks("llama a Rosa", "Rosa López, Rosa Ruiz García", "Rosa López", "Rosa Ruiz García");
        asks("llama a Rosa", "Rosa|vecina, Rosa|hija", "Rosa|vecina", "Rosa|hija", "Luis|hijo");
        calls("llama a Carmen ahora mismo, por favor", "Carmen", "Carmen", "Rosa");
        calls("oye, quiero hablar con Rosa", "Rosa", "Carmen", "Rosa");
        calls("quiero que llames a Rosa", "Rosa", "Carmen", "Rosa");
        calls("marca el número de Rosa", "Rosa", "Carmen", "Rosa");
        calls("llama al móvil de mi hija", "Carmen|hija", "Carmen|hija", "Luis|hijo");
        calls("a Rosa, llámala", "Rosa", "Carmen", "Rosa");
        // Mario and María, Juan and Juana: other people, not a speech error.
        asks("llama a María", "", "Mario", "Luis");
        asks("llama a Juana", "", "Juan", "Luis");
        asks("llama a Luiz", "Luis", "Carmen", "Luis");
        asks("llama a Karmen Ruiz", "Carmen Ruiz", "Carmen Ruiz", "Luis Ruiz");
        // Small words are not names.
        asks("llama al médico del ambulatorio", "", "María del Carmen", "Luis");
        asks("marca el número de la peluquera", "", "Marta", "Luis");
        // Another person who is not saved: the one who shares a word is never called on its own.
        asks("llama a Rosa Martínez", "Rosa López", "Rosa López", "Luis");
        asks("llama a Rosa Martínez", "Rosa López, Rosa", "Rosa López", "Rosa");
        asks("llama a José Luis", "Luis|nieto", "Luis|nieto", "Carmen");
        asks("llama a Ana Belén", "Ana", "Ana", "Carmen");
        asks("llama a María Rosa", "María, Rosa", "María", "Rosa");
        asks("llama a Rosa de la Fuente", "Rosa López", "Rosa López", "Luis");
        calls("llama a Rosa de la Fuente", "Rosa de la Fuente", "Rosa de la Fuente", "Rosa López");
        asks("llama a mi familia", "", "Carmen|Familia", "Luis|hijo");
        asks("llama", "", "Carmen", "Luis");
        // Talking about a name or a call is not asking for one.
        check("a grandson's name is not a call", AskIntents.match("¿cómo se llama mi nieto?",
                people("Luis|nieto")).kind != AskIntents.Kind.CALL);
        asks("no me llama mi hija", "Carmen|hija", "Carmen|hija", "Luis|hijo");
        asks("¿cuándo me llama mi hija?", "Carmen|hija", "Carmen|hija", "Luis|hijo");
        calls("¿me llama a mi hija?", "Carmen|hija", "Carmen|hija", "Luis|hijo");
    }

    private static void callsRelations() {
        calls("llama a mi hija", "Carmen|hija", "Carmen|hija", "Luis|nieto");
        calls("llama a mi hija Rosa", "Rosa|hija", "Carmen|hija", "Rosa|hija");
        calls("llama a mi hija Rosa", "Rosa López|hija", "Rosa|vecina", "Rosa López|hija");
        // «Hija» is Carmen and «Rosa» is Rosa, who nobody saved as a daughter: she says which.
        asks("llama a mi hija Rosa", "Rosa|Familia, Carmen|hija", "Rosa|Familia", "Carmen|hija");
        calls("llama a Rosa mi hija", "Rosa|hija", "Rosa|vecina", "Rosa|hija");
        asks("llama a mi hija", "Carmen|hija, Rosa|hija", "Carmen|hija", "Rosa|hija", "Luis|hijo");
        asks("llama a mi hija", "Ana|hija, Carmen|hija, Rosa|hija", "Ana|hija", "Carmen|hija", "Rosa|hija");
        asks("llama a mi hijo", "", "Carmen|hija", "Luis|nieto");
        asks("llama a mi nieta", "", "Carmen|hija", "Luis|nieto");
        // The daughter she names is not saved, or the neighbour has her name.
        asks("llama a mi hija Pilar", "Carmen|hija", "Carmen|hija", "Luis|hijo");
        asks("llama a mi hija Rosa", "Rosa|vecina, Carmen|hija", "Rosa|vecina", "Carmen|hija");
        // She has several and says which: the only one saved may be another.
        asks("llama a mi hija la pequeña", "Carmen|hija", "Carmen|hija", "Luis|hijo");
        asks("llama a mi otra hija", "Carmen|hija", "Carmen|hija", "Luis|hijo");
        asks("llama a mi hermana la de Bilbao", "Lola|hermana, Pilar|hermana", "Lola|hermana", "Pilar|hermana");
        asks("llama a mi hermana la de Bilbao", "Pilar|hermana", "Pilar|hermana", "Carmen|hija");
        asks("llama a mi hermana la de Bilbao", "Lola Bilbao|hermana, Pilar|hermana", "Lola Bilbao|hermana", "Pilar|hermana");
        calls("llama a mi hija mayor", "Carmen|hija mayor", "Carmen|hija mayor", "Rosa|hija");
        calls("llama a mi hija", "Carmen|hija mayor", "Carmen|hija mayor", "Luis|hijo");
        // Two daughters, however the family wrote it.
        asks("llama a mi hija", "Carmen|hija mayor, Rosa|hija", "Carmen|hija mayor", "Rosa|hija");
        asks("llama a mi vecina", "Ana|vecina del tercero, Eva|vecina", "Ana|vecina del tercero", "Eva|vecina");
        asks("llama a la mayor", "Carmen|hija mayor", "Carmen|hija mayor", "Luis|hijo");
        asks("llama a mis hijos", "Carmen|hija, Luis|hijo", "Carmen|hija", "Luis|hijo", "Rosa|vecina");
        asks("llama a mis hijos", "Luis|hijo", "Luis|hijo", "Rosa|vecina");
        calls("llama a mi hijo", "Luis|Hijos", "Luis|Hijos", "Rosa|vecina");
        // One word more than a call: one key with her name, and it is not for the phone to say what it changes.
        asks("llama a mi hija por su cumpleaños", "Carmen|hija", "Carmen|hija", "Luis|nieto");
        asks("llama a mi hija que no tengo pan", "Carmen|hija", "Carmen|hija", "Luis|nieto");
        calls("llama al médico", "Ana Gil|médico", "Ana Gil|médico", "Luis|nieto");
        asks("llama al médico de cabecera", "Ana Gil|médico", "Ana Gil|médico", "Luis|nieto");
        // Two people heard in one breath: which one is the call for? She says it.
        asks("llama a mi hija y dile que estoy con Rosa", "Carmen|hija, Rosa|vecina", "Carmen|hija", "Rosa|vecina");
        asks("llama a Carmen y a Rosa", "Carmen, Rosa", "Carmen", "Rosa", "Luis");
        asks("estoy en casa de Rosa, llama a mi hija", "Carmen|hija", "Carmen|hija", "Rosa|vecina");
    }

    /** «La hija de Carmen» is somebody else: never Carmen, never her own daughter. */
    private static void callsOfSomebodyElse() {
        asks("llama a la hija de Carmen", "", "Carmen", "Luis");
        asks("llama a la hija de Carmen", "", "Carmen|hija", "Luis|nieto");
        asks("llama a la hija de Encarna", "", "Carmen|hija", "Luis|nieto");
        asks("llama a la mujer de mi hijo", "", "Luis|hijo", "Rosa|vecina");
        asks("llama al marido de Rosa López", "", "Rosa López", "Luis");
        asks("llama a la de Carmen", "", "Carmen", "Luis");
        asks("llama a mi nieta la de Carmen", "Lucía|nieta, Marta|nieta", "Carmen|hija", "Lucía|nieta", "Marta|nieta");
        asks("llama al médico de mi hija", "", "Carmen|hija", "Ana Gil|médico");
        asks("llama a la hija de Rosa que se llama Carmen", "Carmen", "Rosa", "Carmen");
        asks("llama a Rosa, la madre de mi nieto", "Rosa López", "Rosa López", "Luis|nieto", "Ana");
        asks("llama a Rosa, la hija de Carmen", "Rosa", "Carmen|hija", "Rosa");
        calls("llama a la mujer de Luis", "Mujer de Luis", "Mujer de Luis", "Luis");
        calls("llama a la hija de Rosa", "Ana|hija de Rosa", "Ana|hija de Rosa", "Rosa", "Carmen|hija");
        asks("llama a Luis", "", "Mujer de Luis", "Carmen");
        asks("llama a Rosa", "", "Ana|hija de Rosa", "Carmen");
        asks("llama a mi hijo", "Pablo (hijo de Ana)", "Pablo (hijo de Ana)", "Carmen|hija");
        asks("llama a mi vecina", "Ana|vecina del tercero", "Ana|vecina del tercero", "Carmen|hija");
        calls("llama a la vecina del tercero", "Ana|vecina del tercero", "Ana|vecina del tercero", "Rosa|vecina");
        asks("llama a la hija de Ana", "Hija Ana", "Hija Ana", "Luis");
    }

    private static void callsHesitation() {
        asks("llama a Carmen, no, a Rosa", "Carmen, Rosa", "Carmen", "Rosa", "Luis");
        asks("llama a Carmen, no, a Rosa", "Carmen, Rosa López", "Carmen", "Rosa López", "Luis");
        asks("a Carmen, no, llama a Rosa", "Carmen, Rosa", "Carmen", "Rosa", "Luis");
        asks("llama a Carmen, digo a Rosa", "Carmen, Rosa", "Carmen", "Rosa", "Luis");
        asks("llama a Carmen, mejor dicho, a Rosa", "Carmen, Rosa", "Carmen", "Rosa", "Luis");
        asks("llama a Carmen, bueno, mejor a Rosa", "Carmen, Rosa", "Carmen", "Rosa", "Luis");
        asks("llama a mi hija, no, a Rosa", "Carmen|hija, Rosa|vecina", "Carmen|hija", "Rosa|vecina");
        asks("llama a Carmen o a Rosa", "Carmen, Rosa", "Carmen", "Rosa", "Luis");
        // She corrects to somebody who is not saved: Carmen was heard, and VER TODOS goes with her.
        asks("llama a Carmen, no, a Pilar", "Carmen", "Carmen", "Luis");
        asks("llama a mi hija, a Pilar", "Carmen|hija", "Carmen|hija", "Luis");
        asks("llama a Carmen, no, a Rosa, a Rosa", "Carmen, Rosa", "Carmen", "Rosa", "Luis");
        asks("llama a mi hija, a Pilar, a mi hija Carmen", "Carmen|hija", "Carmen|hija", "Luis");
        asks("no, llama a Rosa", "Rosa", "Carmen", "Rosa");
        asks("llama a Rosa, espera", "Rosa", "Carmen", "Rosa");
        asks("no puedo llamar a mi hija", "Carmen|hija", "Carmen|hija", "Luis");
        asks("llama a Carmen, pero no le digas nada a Rosa", "Carmen, Rosa", "Carmen", "Rosa", "Luis");
        // The same person twice, or first the relation and then the name: one person.
        calls("llama a... a Rosa, a Rosa", "Rosa", "Carmen", "Rosa");
        asks("llama a la... ¿cómo se llama?... a Rosa", "Rosa", "Carmen", "Rosa");
        calls("llama a mi hija, a Rosa", "Rosa|hija", "Carmen|hija", "Rosa|hija");
        calls("eh... pues llama a mi... a mi hija", "Carmen|hija", "Carmen|hija", "Luis");
        calls("a ver, llama a Rosa otra vez", "Rosa", "Carmen", "Rosa");
    }

    private static void callsOff() {
        off("no llames a Carmen", "Carmen", "Rosa");
        off("no quiero que llames a Carmen", "Carmen", "Rosa");
        off("no la llames", "Carmen");
        off("no llames", "Carmen");
        off("no llames a nadie", "Carmen");
        off("a Carmen no la llames", "Carmen", "Rosa");
        off("no hace falta que llames a mi hija", "Carmen|hija");
        off("no quiero hablar con Carmen", "Carmen", "Rosa");
        off("no quiero llamar", "Carmen");
        off("ni se te ocurra llamar a Carmen", "Carmen");
        off("ya no llames a Carmen", "Carmen");
        off("mejor no llames a Carmen", "Carmen");
        off("llama a Carmen, no, espera", "Carmen", "Rosa");
        off("llama a Carmen, no", "Carmen", "Rosa");
        off("llama a Carmen, no, no", "Carmen", "Rosa");
        off("llama a Carmen, no, déjalo", "Carmen", "Rosa");
        off("llama a Carmen... déjalo", "Carmen", "Rosa");
        off("llama a Carmen, no, no la llames", "Carmen", "Rosa");
        off("llama a Carmen, no, que está durmiendo", "Carmen", "Rosa");
        off("llama a Pilar, no, espera", "Carmen", "Rosa");
        off("llama a Carmen, me he equivocado", "Carmen", "Rosa");
        off("llama a Carmen, no, me he equivocado", "Carmen", "Rosa");
        off("llama a Carmen, para, para", "Carmen", "Rosa");
        asks("llama a Carmen para que me traiga el pan", "Carmen", "Carmen", "Rosa");
        // «No, está durmiendo» and «no está bien» sound the same: asked.
        asks("llama a Carmen, no, está durmiendo", "Carmen", "Carmen", "Rosa");
        off("llama, no, nada", "Carmen", "Rosa");
        off("llama a Carmen, ahora no", "Carmen", "Rosa");
        off("no es necesario que llames a Carmen", "Carmen");
        // A «no» about something else does not take the call back, but with a «no» before the verb she is asked.
        asks("no tengo pan, quiero que llames a Carmen", "Carmen", "Carmen", "Rosa");
        check("not a call at all", AskIntents.match("no quiero hablar de política, dame las noticias", people("Carmen")).kind
                == AskIntents.Kind.NEWS);
        // «No» to one and a clear request for another: asked, with the one she wants.
        asks("no llames a Carmen, llama a Rosa", "Rosa", "Carmen", "Rosa");
        asks("llama a Rosa, no llames a Carmen", "Rosa", "Carmen", "Rosa");
        asks("no llames a Carmen, mejor a Rosa", "Rosa", "Carmen", "Rosa");
        asks("no llames a Carmen, sino a Rosa", "Rosa", "Carmen", "Rosa");
        asks("no llames a Carmen, quiero hablar con Rosa", "Rosa", "Carmen", "Rosa");
        asks("no llames a Carmen, llama a mi hija", "Rosa|hija", "Carmen|hija", "Rosa|hija");
        asks("no dejes de llamar a Carmen", "Carmen", "Carmen", "Rosa");
        // Telling something with a «no» in it is not taking the call back.
        asks("llama a Carmen y dile que no pasa nada", "Carmen", "Carmen", "Rosa");
    }

    /** A name and then which one of them: the half nobody saved is a doubt, never left out. */
    private static void callsWhichOne() {
        String[] which = {"la del quinto", "la peluquera", "la de Bilbao", "la pequeña", "la que vive en el quinto",
                "la del 5", "esa del quinto", "que vive en el quinto", "la guapa", "la hija de mi vecina", "la mujer de Encarna"};
        for (String w : which) {
            asks("llama a Carmen " + w, "Carmen|hija, Carmen Ruiz|vecina", "Carmen|hija", "Carmen Ruiz|vecina");
            asks("llama a Carmen " + w, "Carmen, Carmen Ruiz", "Carmen", "Carmen Ruiz", "Luis");
            asks("llama a Carmen " + w, "Carmen|hija", "Carmen|hija", "Luis|hijo");
        }
        asks("llama a Rosa la madre de mi nieto", "Rosa|vecina, Rosa López|nuera", "Rosa|vecina", "Rosa López|nuera");
        asks("llama a Rosa la madre de mi nieto", "Rosa, Rosa López", "Rosa", "Rosa López");
        asks("llama a Luis el marido de Encarna", "Luis|hijo, Luis Gil", "Luis|hijo", "Luis Gil");
        asks("llama a Luis el marido de Encarna", "Luis|hijo", "Luis|hijo", "Carmen|hija");
        // The only Rosa saved may be another: one key.
        asks("llama a Rosa la madre de mi nieto", "Rosa", "Rosa", "Luis|nieto");
        asks("llama a Rosa la madre de mi nieto", "Rosa", "Rosa", "Carmen|hija");
        asks("llama a mi hermana de Bilbao", "Pilar|hermana", "Pilar|hermana", "Carmen|hija");
        calls("llama a la mujer de Paco", "Mujer Paco", "Mujer Paco", "Carmen");
        // What was said is what is saved.
        calls("llama a Carmen la vecina", "Carmen Ruiz|vecina", "Carmen|hija", "Carmen Ruiz|vecina");
        calls("llama a Carmen la peluquera", "Carmen Ruiz|peluquera", "Carmen|hija", "Carmen Ruiz|peluquera");
        asks("llama a Carmen la de Bilbao", "Carmen, Carmen Bilbao", "Carmen", "Carmen Bilbao");
        calls("llama a Carmen Bilbao", "Carmen Bilbao", "Carmen", "Carmen Bilbao");
        // Not a description; and two requests are one too many.
        calls("llama a Carmen un momento", "Carmen", "Carmen", "Carmen Ruiz");
        asks("llama a Carmen, la llamas ahora", "Carmen", "Carmen", "Luis");
    }

    /** José María and María José are two people. */
    private static void callsNameOrder() {
        String[][] pairs = {{"José María", "María José"}, {"Jesús María", "María Jesús"}, {"Rosa María", "María Rosa"},
                {"Juan José", "José Juan"}};
        for (String[] p : pairs) {
            for (int i = 0; i < 2; i++) {
                asks("llama a " + p[i], p[1 - i], p[1 - i], "Luis");
                calls("llama a " + p[i], p[i], p[0], p[1]);
                calls("llama a " + p[i], p[i] + " López", p[i] + " López", p[1 - i]);
                calls("llama a " + p[i] + ", a " + p[i], p[i], p[i], "Luis");
                calls("llama a " + p[i] + ", " + p[i], p[i], p[i], "Luis");
            }
        }
        // «María José, María» or «María, José María»: it may be either.
        asks("llama a María José María", "José María, María José", "José María", "María José");
        calls("llama a Rosa, a Rosa López", "Rosa López", "Rosa", "Rosa López");
        calls("llama a Rosa López", "Rosa María López", "Rosa María López", "Luis");
        asks("llama a Rosa López María", "Rosa María López", "Rosa María López", "Luis");
        // A name that ends in «s» is not the one without it.
        asks("llama a Marco", "Marcos", "Marcos", "Luis");
        asks("llama a Carlo", "Carlos", "Carlos", "Luis");
        asks("llama a Marcos", "Marco", "Marco", "Luis");
        calls("llama a Marco", "Marco", "Marco", "Marcos");
        calls("llama a Marcos", "Marcos", "Marco", "Marcos");
    }

    /** Somebody only talked about is not who to call. */
    private static void callsTalkedAbout() {
        asks("llama corriendo que Luis se ha puesto malo", "Luis|hijo", "Carmen|hija", "Luis|hijo");
        asks("llama que Luis está malo", "Luis|hijo", "Carmen|hija", "Luis|hijo");
        asks("llama a Carmen, que Carmen está sola", "Carmen", "Carmen", "Luis");
        calls("llama corriendo Luis", "Luis", "Carmen", "Luis");
        asks("¿cuándo llama mi hija?", "Carmen|hija", "Carmen|hija", "Luis|hijo");
        asks("¿cuándo me llama a casa mi hija?", "Carmen|hija", "Carmen|hija", "Luis|hijo");
        asks("me llama mi hija", "Carmen|hija", "Carmen|hija", "Luis|hijo");
        asks("¿quién llama a mi hija?", "Carmen|hija", "Carmen|hija", "Luis|hijo");
    }

    /** «No sé llamar» asks for help with the call; and no «no» before the verb ever dials. */
    private static void callsNotKnowingHow() {
        String[] saved = {"Luis|hijo", "Carmen|hija"};
        asks("no sé llamar a mi hija", "Carmen|hija", saved);
        asks("no sé marcar el número de mi hija", "Carmen|hija", saved);
        asks("no sé llamar por teléfono a mi hija", "Carmen|hija", saved);
        asks("no sé cómo llamar a mi hija", "Carmen|hija", saved);
        help("me he caído y no sé llamar a mi hija", "Carmen|hija", saved);
        help("ayúdame, no sé llamar a mi hija", "Carmen|hija", saved);
        off("ni se te ocurra llamar a mi hija", saved);
        off("que no se te ocurra llamar a mi hija", saved);
        off("no quiero que se llame a mi hija", "Carmen|hija");
        off("jamás llames a mi hija", saved);
        off("nunca jamás llames a mi hija", saved);
        off("nada de llamar a mi hija", saved);
        off("para de llamar a mi hija", saved);
        off("para ya de llamar a mi hija", saved);
        off("deja de llamar a mi hija", saved);
        off("deja de llamar a Carmen", saved);
        off("olvídate de llamar a mi hija", saved);
        off("evita llamar a mi hija", saved);
        asks("deja de llamar a Carmen, llama a Luis", "Luis|hijo", saved);
        asks("no he dicho que llames a mi hija", "Carmen|hija", saved);
        asks("no hay necesidad de llamar a mi hija", "Carmen|hija", saved);
        asks("no me coge el teléfono, llama a mi hija", "Carmen|hija", saved);
        asks("que no se te olvide llamar a mi hija", "Carmen|hija", saved);
        asks("no para de llamar mi hija", "Carmen|hija", saved);
        for (String no : new String[]{"no", "ni", "nunca", "tampoco", "jamás"}) {
            for (String rest : ("llama a|quiero que llames a|tengo pan, llama a|sé llamar a|he dicho que llames a|hay que "
                    + "llamar a|me gusta nada de nada de nada de nada que llames a|puedo marcar el número de").split("\\|")) {
                String text = no + " " + rest + " mi hija";
                check("«" + text + "» never dials", AskIntents.match(text, people(saved)).kind != AskIntents.Kind.CALL);
            }
        }
    }

    /** The ways families write a contact. */
    private static void callsSavedNames() {
        asks("llama a Ana", "Hija Ana", "Hija Ana", "Luis"); // as «Hermana Luis»: Ana may be somebody else
        calls("llama a mi hija", "Hija Ana", "Hija Ana", "Luis");
        calls("llama a mi hija Ana", "Hija Ana", "Hija Ana", "Ana|vecina", "Carmen|hija");
        asks("llama a Ana", "Hija Ana, Ana|vecina", "Hija Ana", "Ana|vecina");
        asks("llama a mi hija", "Hija Ana, Carmen|hija", "Hija Ana", "Carmen|hija");
        calls("llama a casa de Rosa", "Casa Rosa", "Casa Rosa", "Rosa");
        calls("llama a Rosa", "Rosa", "Casa Rosa", "Rosa");
        calls("llama a casa de Rosa", "Rosa", "Casa", "Rosa");
        calls("llama a casa de mi hija", "Carmen|hija", "Casa", "Carmen|hija");
        calls("llama a casa", "Casa", "Casa", "Carmen|hija");
        calls("llama a casa", "Casa|Casa", "Casa|Casa", "Casa Rosa");
        asks("llama a casa", "Casa Rosa", "Casa Rosa", "Carmen|hija");
        // Her sister's house is not her own.
        asks("llama a casa de mi hermana", "", "Casa", "Carmen|hija");
        asks("llama a casa de Rosa Gil", "Casa Rosa", "Casa", "Casa Rosa");
        asks("llama a casa de Rosa mañana", "Rosa", "Casa", "Rosa");
        calls("llama al doctor Ruiz", "Dr. Ruiz", "Dr. Ruiz", "Carmen");
        calls("llama al doctor", "Dr. Ruiz", "Dr. Ruiz", "Carmen");
        asks("llama al médico", "Dr. Ruiz", "Dr. Ruiz", "Carmen");
        asks("llama a la doctora Ruiz", "Dr. Ruiz", "Dr. Ruiz", "Carmen");
        calls("llama a María Carmen", "Mª Carmen", "Mª Carmen", "Carmen", "María");
        calls("llama a Mª Carmen", "Mª Carmen", "Mª Carmen", "Carmen", "María");
        calls("llama a Mari Carmen", "Mª Carmen", "Mª Carmen", "Carmen", "María");
        calls("llama a Maricarmen", "M.ª Carmen", "M.ª Carmen", "Carmen");
        // «Mª Carmen» is not called María.
        asks("llama a María", "Mª Carmen", "Mª Carmen", "Luis");
        calls("llama a Carmen", "Mª Carmen", "Mª Carmen", "Luis");
        calls("llama a María del Carmen", "María del Carmen", "María del Carmen", "Carmen");
        calls("llama a Pepe", "José (Pepe)", "José (Pepe)", "Luis");
        calls("llama a José", "José (Pepe)", "José (Pepe)", "José Antonio");
        asks("llama a Pepe", "José (Pepe), Pepe", "José (Pepe)", "Pepe");
        calls("llama a mamá", "Mamá", "Mamá", "Papá");
        calls("llama a Luz", "Luz", "Luz", "Carmen");
        // «Marido Paco» may be her husband or Paco's: asked, unless she says it.
        asks("llama a Paco", "Mujer Paco, Paco", "Mujer Paco", "Paco");
        asks("llama a Paco", "Mujer Paco", "Mujer Paco", "Carmen");
        calls("llama a mi marido Paco", "Marido Paco", "Marido Paco", "Carmen");
    }

    /** Help keeps its screen (a person and 112) whatever the rules about calls say. */
    private static void callsHelp() {
        help("me he caído, llama a Rosa", "Rosa", "Carmen", "Rosa");
        help("me he caído, llama a mi hija", "Carmen|hija, Rosa|hija", "Carmen|hija", "Rosa|hija", "Luis");
        help("me he caído, no llames a nadie", "", "Carmen", "Rosa");
        help("me he caído, no llames a Carmen", "", "Carmen", "Rosa");
        help("me encuentro mal", "", "Carmen", "Rosa");
        help("no llames al 112", "", "Carmen", "Rosa");
        help("llama a una ambulancia", "", "Carmen", "Rosa");
        help("ayuda", "", "Carmen", "Rosa");
        help("ayuda, llama a alguien", "", "Carmen", "Rosa");
        help("ayuda, llama a Rosa Martínez", "Rosa López", "Carmen", "Rosa López");
        help("necesito ayuda, llama a mi hija", "Carmen|hija, Rosa|hija", "Carmen|hija", "Rosa|hija");
        help("ayuda, no llames a Carmen", "", "Carmen", "Rosa");
        calls("ayúdame a llamar a mi hija", "Carmen|hija", "Carmen|hija", "Luis");
        asks("ayúdame a llamar a mi hija", "Carmen|hija, Rosa|hija", "Carmen|hija", "Rosa|hija");
        check("112 with nobody saved", AskIntents.match("me he caído", people()).kind == AskIntents.Kind.HELP);
    }

    /** What the reviews found that dialled or offered somebody else. The other one is always the first in the list. */
    private static void callsReviewed() {
        for (String which : ("aquella del pueblo|esta del quinto|ahora la del quinto|, sí, la del quinto|, ya sabes, la del quinto|"
                + "o sea la del quinto|que es la del quinto|una amiga|aquella|sin prisa").split("\\|")) {
            asks("llama a Carmen " + which, "Carmen Ruiz|vecina, Carmen|hija", "Carmen Ruiz|vecina", "Carmen|hija");
        }
        asks("llama a Luis este del quinto", "Luis Gil, Luis|hijo", "Luis Gil", "Luis|hijo");
        asks("llama a Luis aquel del bar", "Luis Gil, Luis|hijo", "Luis Gil", "Luis|hijo");
        String[] saved = {"Luis|hijo", "Carmen|hija"};
        // A «no» that is not about calling.
        for (String no : ("no sé ni llamar a|no puedo ni llamar a|no sé ni cómo llamar a|nadie ha dicho que llames a|"
                + "no puedo llamar a|no sé si llamar a|no consigo llamar a|no me dejes de llamar a").split("\\|")) {
            asks(no + " mi hija", "Carmen|hija", saved);
        }
        asks("no puedo llamar a mi hija, no", "Carmen|hija", saved);
        asks("¿por qué no llamar a mi hija?", "Carmen|hija", saved);
        asks("si no llames a mi hija", "Carmen|hija", saved);
        off("he dicho que no llames a mi hija", saved);
        // That «no» is only for Luis.
        asks("llama a mi hija, a Luis no", "Carmen|hija, Luis|hijo", saved);
        off("llama a Rosa, no", "Rosa López", "Rosa Gil");
        // Help keeps whoever she asked for.
        help("no puedo levantarme ni llamar a mi hija", "Carmen|hija", saved);
        help("me he caído y no puedo ni llamar a mi hija", "Carmen|hija", saved);
        help("me he caído y no sé ni llamar a mi hija", "Carmen|hija", saved);
        help("me he caído, no llames a mi hija, llama a Luis", "Luis|hijo", "Carmen|hija", "Luis|hijo");
        help("me he caído, llama a mi hija, que Luis no está", "Carmen|hija", saved);
        help("me he caído, llama a Rosa", "Rosa", "Rosa López", "Rosa");
        // Clearly «do not call».
        for (String no : ("deje de llamar a|quiero que dejes de llamar a|puedes dejar de llamar a|deja ahora mismo de llamar a|"
                + "deja lo de llamar a|evite llamar a|jamás llames a|no se le ocurra llamar a|no me llames a").split("\\|")) {
            off(no + " mi hija", saved);
        }
        // Talking about it, or about something else first.
        help("es que estoy sola, ponme con mi hija", "Carmen|hija", saved); // a worry (AskIntents.WORRIES)
        asks("si no te importa, ponme con mi hija", "Carmen|hija", saved);
        asks("que no comunica con mi hija", "Carmen|hija", saved);
        // Without «a», Luis is not who to call: he is why.
        asks("llama corriendo, Luis se ha puesto malo", "Luis|hijo", "Carmen|hija", "Luis|hijo");
        asks("llama, Luis está malo", "Luis|hijo", "Carmen|hija", "Luis|hijo");
        help("llama rápido Luis está en el suelo", "", "Carmen|hija", "Luis|hijo");
        asks("Luis llama", "Luis|hijo", "Carmen|hija", "Luis|hijo");
        asks("Luis, llama a mi hija", "Luis|hijo, Carmen|hija", "Luis|hijo", "Carmen|hija");
        asks("llama mi hijo está malo", "Luis|hijo", "Carmen|hija", "Luis|hijo");
        // Ordinary requests, said politely.
        calls("llama a don Manuel", "Don Manuel|médico", "Luis", "Don Manuel|médico");
        calls("llama a don Manuel", "Manuel", "Luis", "Manuel");
        calls("llama a Manuel", "Don Manuel|médico", "Luis", "Don Manuel|médico");
        calls("llama a don Luis", "Luis|hijo", "Carmen|hija", "Luis|hijo");
        calls("llama a doña Rosa", "Rosa", "Carmen", "Rosa");
        calls("llama al señor Luis", "Luis|hijo", "Carmen|hija", "Luis|hijo");
        for (String please : ("márcale a|quiero que me llames a|me puedes llamar a|¿puedes llamar a|podrías llamar a|necesito llamar a|"
                + "ponme con|necesito hablar con|hola, buenos días, llama a|venga, corriendo, llama a").split("\\|")) {
            calls(please + " mi hija", "Carmen|hija", saved);
        }
        calls("llama a mi hija al móvil, gracias", "Carmen|hija", saved);
        calls("llama por teléfono a mi hija Carmen, por favor", "Carmen|hija", saved);
    }

    /** One more word says which one only right next to the name; anywhere else, everybody with that name is offered. */
    private static void everybodyWithTheName() {
        String[] luises = {"Luis|nieto", "Luis|hijo"};
        for (String more : ("pero no a mi hijo|que mi hijo está enfermo|que mi hijo no contesta|y dile a mi hijo que venga|mañana").split("\\|")) {
            asks("llama a Luis, " + more, "Luis|nieto, Luis|hijo", luises);
        }
        asks("llama a Carmen, que mi hija no contesta", "Carmen Ruiz|vecina, Carmen|hija", "Carmen Ruiz|vecina", "Carmen|hija");
        String[] rosas = {"Rosa|vecina", "Rosa|hermana"};
        help("me he caído, llama a Rosa, que mi hermana no está", "Rosa|vecina, Rosa|hermana", rosas);
        help("mi hermana se ha caído, llama a Rosa", "Rosa|vecina, Rosa|hermana", rosas);
        help("mi hermana Rosa se ha caído, llama a Luis", "Luis|hijo", "Rosa|hermana", "Luis|hijo");
        help("me he caído, llama a Rosa, que Luis no está", "Rosa Gil, Rosa López", "Luis|hijo", "Rosa Gil", "Rosa López");
        // Next to it, it does.
        asks("llama a mi hijo Luis mañana", "Luis|hijo", luises);
        asks("llama a Luis, mi hijo, mañana", "Luis|hijo", luises);
        asks("llama a Rosa la vecina mañana", "Rosa|vecina", rosas);
        asks("llama a Rosa de la Fuente mañana", "Rosa de la Fuente", "Rosa López", "Rosa de la Fuente");
        asks("llama a la vecina del tercero mañana", "Ana|vecina del tercero", "Eva|vecina", "Ana|vecina del tercero");
        // A name nearly said is not lost because somebody else is said well.
        asks("llama a Luiz, que Carmen no está", "Luis, Carmen", "Carmen", "Luis");
    }

    private static void relationsAndNames() {
        // A relation written in plural is the same one.
        asks("llama a la vecina", "Toñi|vecinas, Pilar|vecina del quinto", "Toñi|vecinas", "Pilar|vecina del quinto");
        asks("llama a mi hija", "Carmen|hijos, Rosa|hija", "Carmen|hijos", "Rosa|hija");
        asks("llama a mi tía", "Lola|tías, Pilar|tía de Bilbao", "Lola|tías", "Pilar|tía de Bilbao");
        asks("llama a la cuidadora", "Lola|cuidadores, Pilar|cuidadora", "Lola|cuidadores", "Pilar|cuidadora");
        calls("llama a la vecina", "Toñi|vecinas", "Toñi|vecinas", "Carmen|hija");
        // Somebody of theirs is not one of them.
        calls("llama a mi hija", "Rosa|hija", "Rosa|hija", "Lola|amiga de mis hijas");
        calls("llama a mi hija", "Rosa|hijas", "Rosa|hijas", "Lola|cuidadora de mi hija");
        calls("llama a mi vecina", "Rosa|vecina", "Rosa|vecina", "Lola|la de las vecinas");
        calls("llama a Toñi la vecina", "Toñi|vecinas", "Toñi|vecinas", "Pilar|vecina del quinto");
        calls("llama a mi hija", "Rosa|hija", "Lola|amigas de mi hija", "Rosa|hija");
        // «Marido de mi hija» is no daughter.
        calls("llama a mi hija", "Carmen|hija", "Paco|marido de mi hija", "Carmen|hija");
        calls("llama a mi hijo", "Luis|hijo", "Ana|mujer de mi hijo", "Luis|hijo");
        calls("llama a mi hermana", "Pilar|hermana", "Lucía|hija de mi hermana", "Pilar|hermana");
        calls("llama a la vecina", "Rosa|vecina", "Juan|hijo de la vecina", "Rosa|vecina");
        // The family did not write that she is the daughter: the only Carmen, and nobody else is.
        calls("llama a mi hija Carmen", "Carmen", "Luis|hijo", "Carmen");
        calls("llama a Carmen, mi hija", "Carmen", "Luis|hijo", "Carmen");
        calls("llama a mi hija Carmen", "Carmen Ruiz", "Paco|marido de mi hija", "Carmen Ruiz");
        asks("llama a mi hija Carmen", "Carmen|vecina", "Luis|hijo", "Carmen|vecina");
        asks("llama a mi hija Carmen", "Carmen, Rosa|hija", "Rosa|hija", "Carmen");
        asks("llama a mi hija Carmen", "Carmen, Hija Rosa", "Hija Rosa", "Carmen");
        asks("llama a mi hija Carmen", "Carmen Ruiz, Carmen Gil", "Carmen Ruiz", "Carmen Gil");
        asks("llama a mi hija Carmen", "Casa Carmen", "Luis|hijo", "Casa Carmen");
        asks("llama a mi hija Pilar", "", "Luis|hijo", "Carmen");
        asks("llama a mi hija de Carmen", "", "Luis|hijo", "Carmen");
        asks("llama a mi hija y a Carmen", "Carmen", "Luis|hijo", "Carmen");
        asks("llama a mi hija Carmen mañana", "Carmen", "Luis|hijo", "Carmen");
        // By her first name, and not a word that adds nothing nor the man she is talking to.
        asks("llama a mi hermana, bueno", "Luis Bueno", "Luis Bueno", "Carmen");
        asks("que llames a, bueno, la vecina", "Luis Bueno", "Luis Bueno", "Carmen");
        asks("llama a mi hija, mira", "Mira", "Mira", "Carmen");
        asks("llama a mi hija Ruiz", "Carmen Ruiz", "Luis|hijo", "Carmen Ruiz");
        asks("llama a mi hija, Antonio", "Antonio", "Antonio", "Carmen");
        asks("llama a mi hijo, Rosa", "Rosa", "Rosa", "Carmen");
        asks("llama a mi hija, Luis", "Luis", "Luis", "Carmen");
        calls("llama a mi hijo Luis", "Luis Bueno", "Luis Bueno", "Carmen");
        calls("llama a mi hermana Rocío", "Rocío", "Rocío", "Luis");
    }

    /** A word inside a name that is somebody else's: that contact is offered, not called. */
    private static void somebodyElsesWord() {
        asks("llama a Luisa", "Pepe el de Luisa", "Carmen", "Pepe el de Luisa");
        asks("llama a la Luisa", "Pepa la de Luisa", "Carmen", "Pepa la de Luisa");
        asks("llama a Antonio", "Carmen la de Antonio", "Luis", "Carmen la de Antonio");
        asks("llama a Luis", "Rosa de Luis", "Carmen", "Rosa de Luis");
        asks("llama a Luis", "Hermana Luis", "Carmen", "Hermana Luis");
        asks("llama a Luis", "Suegra Luis", "Carmen", "Suegra Luis");
        asks("llama a Rosa", "Ana|peluquera de Rosa", "Carmen", "Ana|peluquera de Rosa");
        asks("llama a la Fuente", "Rosa de la Fuente", "Carmen", "Rosa de la Fuente");
        calls("llama a Pepe", "Pepe el de Luisa", "Carmen", "Pepe el de Luisa");
        calls("llama a Carmen la de Antonio", "Carmen la de Antonio", "Luis", "Carmen la de Antonio");
        calls("llama a Rosa", "Rosa de la Fuente", "Carmen", "Rosa de la Fuente");
        calls("llama a Rosa", "Rosa de Luis", "Luis", "Rosa de Luis");
        calls("llama a Luis", "Luis", "Rosa de Luis", "Luis");
        calls("llama a mi hermana", "Hermana Luis", "Carmen", "Hermana Luis");
        calls("llama a mi hermano Luis", "Hermano Luis", "Carmen", "Hermano Luis");
        // One half of a first name that goes in twos.
        String[][] halves = {{"José", "María José"}, {"María", "María José"}, {"María", "José María"}, {"José", "José María López"},
                {"Antonio", "José Antonio"}, {"María", "María del Carmen"}, {"Carmen", "María del Carmen"}, {"José", "Mª José"}, {"Luis", "José Luis"}};
        for (String[] h : halves) asks("llama a " + h[0], h[1], "Rosa", h[1]);
        asks("llama a mi hermana María", "María José|hermana", "Luis|hijo", "María José|hermana");
        calls("llama a José López", "José María López", "Rosa", "José María López");
        calls("llama a María", "María|hija", "María José", "María|hija");
        calls("llama a María", "María López", "Rosa", "María López");
    }

    /** «Bueno» and «mira» add nothing, unless they are her surname; and «Llamas» is a surname too. */
    private static void surnames() {
        asks("llama a Luis Bueno", "Luis|hijo", "Carmen|hija", "Luis|hijo");
        asks("llama a Carmen Mira", "Carmen|hija", "Luis|hijo", "Carmen|hija");
        calls("llama a Luis Bueno", "Luis Bueno", "Luis|hijo", "Luis Bueno");
        calls("llama a Luis", "Luis|hijo", "Luis Bueno", "Luis|hijo");
        calls("llama a Pablo Llamas", "Pablo Llamas", "Carmen", "Pablo Llamas");
        calls("llama a Pablo", "Pablo Llamas", "Carmen", "Pablo Llamas");
        asks("llama a Pablo Llamas", "Pablo", "Carmen", "Pablo");
        asks("llama a Pablo Llamas mañana", "Pablo Llamas", "Pablo Gil", "Pablo Llamas");
        asks("llama a alguien", "", "Carmen", "Pablo Llamas");
        calls("llama a Llamas", "Señor Llamas", "Señor Llamas", "Pablo Llamas|primo"); // all of his name
        calls("bueno, mira, llama a mi hija", "Carmen|hija", "Luis|hijo", "Carmen|hija");
        calls("llama a mi hija, bueno", "Carmen|hija", "Luis|hijo", "Carmen|hija");
    }

    /** Without «a», a relation is who to call only with «mi» or «la». */
    private static void talkedTo() {
        String[] saved = {"Luis|hijo", "Carmen|hija"};
        for (String text : ("llama, hija|llama corriendo, hija|llama, por favor, hija|llámame, hija|márcale, hija|llámala, hija|"
                + "hija, llama|llama ahora mismo, hija").split("\\|")) asks(text, "", saved);
        asks("hija, llama a Luis", "Luis|hijo", saved);
        asks("llama, hija, a Luis", "Luis|hijo", saved);
        asks("llama a Pilar, hijo", "Luis|hijo", saved);
        asks("oye, guapa, llama a mi hija", "Carmen|hija", saved);
        asks("para llamar a mi hija, ¿qué toco?", "Carmen|hija", saved);
        asks("llama, hija", "", "Hija", "Luis");
        asks("llama el domingo", "Domingo", "Carmen", "Domingo");
        calls("llama a Domingo", "Domingo", "Carmen", "Domingo");
        calls("llama mi hija", "Carmen|hija", saved);
        calls("llama corriendo a mi hija", "Carmen|hija", saved);
        calls("llama corriendo Luis", "Luis|hijo", saved);
        calls("quiero hablar con mamá", "Mamá", "Papá", "Mamá");
        // With a danger, whoever she talks to is somebody to offer.
        help("me he caído, hija", "Carmen|hija", saved);
    }

    /** After a «no», somebody else said without a verb is the one she wants. */
    private static void insteadOfHer() {
        String[] saved = {"Pilar|hermana", "Mercedes|vecina", "Luis|hijo"};
        for (String rest : ("a Mercedes|pero sí a Mercedes|sí a Mercedes|es a Mercedes|que es a Mercedes|no, a Mercedes|sino a Mercedes|"
                + "mejor a Mercedes|a Mercedes sí|a Mercedes, por favor|Mercedes|a la vecina|a mi vecina Mercedes|digo a Mercedes").split("\\|")) {
            asks("no llames a Pilar, " + rest, "Mercedes|vecina", saved);
            asks("no quiero hablar con Pilar, " + rest, "Mercedes|vecina", saved);
            help("me he caído, no llames a Pilar, " + rest, "Mercedes|vecina", saved);
        }
        for (String rest : "con Mercedes|pero sí con Mercedes|sino con Mercedes".split("\\|")) {
            asks("no quiero hablar con Pilar, " + rest, "Mercedes|vecina", saved);
        }
        off("no quiero hablar con Pilar, que está con Mercedes", saved);
        // With a reason in between, «a» right before whoever ends the sentence.
        for (String why : "que está trabajando|que está con Luis|te he dicho|te he dicho que|porque se enfada|que ya me llamó ella".split("\\|")) {
            asks("no llames a Pilar, " + why + ", a Mercedes", "Mercedes|vecina", saved);
            asks("no llames a Pilar, " + why + ", a mi vecina, por favor", "Mercedes|vecina", saved);
            help("me he caído, no llames a Pilar, " + why + ", a Mercedes", "Mercedes|vecina", saved);
            off("no llames a Pilar, " + why + ", ni a Mercedes", saved);
            off("no llames a Pilar, " + why + ", con Mercedes", saved);
        }
        off("no llames a Pilar, que a Mercedes le molesta", saved);
        asks("no llames a Pilar, a Mercedes y a Luis", "Mercedes|vecina, Luis|hijo", saved); // the same «and»
        asks("a Pilar no la llames, a Mercedes", "Mercedes|vecina", saved);
        asks("no llames a Dolores, a Mercedes", "Mercedes|vecina", saved); // Dolores is not saved
        asks("no llames a nadie, a Mercedes", "Mercedes|vecina", saved);
        asks("no llames a Luis, a mi nieto", "Luis|nieto", "Luis|hijo", "Luis|nieto");
        // The same «no», or only talking about her.
        for (String rest : ("ni a Mercedes|y a Mercedes|o a Mercedes|a Mercedes tampoco|a Mercedes no|que está con Mercedes|la hermana de Mercedes|"
                + "que Mercedes está durmiendo|porque está Mercedes").split("\\|")) {
            off("no llames a Pilar " + rest, saved);
        }
        off("no llames ahora a Pilar", saved);
        off("no llames a estas horas a Pilar", saved);
        off("no llames más a Pilar", saved);
        off("no llames todavía a Pilar", saved);
        off("no llames más, que está durmiendo", saved);
        off("no llames a mi hermana Pilar", saved);
        off("no llames a mi hermana, a Pilar", saved);
        off("no llames a mi hermana Rosa", "Casa Rosa", "Luis|hijo"); // that sister is not saved
        // Not refusals.
        for (String ask : ("no quiero más que hablar con|no quiero más que llamar a|no quiero nada más que hablar con|no llames más que a|"
                + "no llames a nadie más que a|no, que llames a|que no, que llames a|no, que me llames a").split("\\|")) {
            asks(ask + " mi hijo", "Luis|hijo", saved);
            help("me he caído, " + ask + " mi hijo", "Luis|hijo", saved);
        }
        asks("llama a Pilar, no, que llames a Mercedes", "Pilar|hermana, Mercedes|vecina", saved);
        off("no, que no llames a Pilar", saved);
        // Help never offers whoever she refused, when there is anybody else.
        refused("me he caído, no llames a Pilar", "Pilar|hermana", saved);
        refused("me he caído, llama a Pilar, no, déjalo", "Pilar|hermana", saved);
        refused("me he caído, a Pilar no", "Pilar|hermana", saved);
        refused("me he caído, no llames a Pilar, llama a Dolores", "Pilar|hermana", saved);
        refused("me he caído, no llames a Pilar ni a Mercedes", "Pilar|hermana, Mercedes|vecina", saved);
        help("me he caído, a Pilar no, a Mercedes", "Mercedes|vecina", saved);
        for (String no : "pero no a|y no a|menos a|excepto a|ni a".split("\\|")) {
            refused("me he caído, llama a quien sea, " + no + " mi hermana", "Pilar|hermana", saved);
            help("me he caído, llama a Luis, " + no + " mi hijo", "Luis|nieto", "Luis|hijo", "Luis|nieto");
        }
        help("me he caído, llama a Pilar, no puedo levantarme", "Pilar|hermana", saved);
    }

    /** Help, and the key next to 112 is for somebody else, whoever is first in the list. */
    private static void refused(String text, String who, String... saved) {
        help(text, "", saved);
        List<String> order = new ArrayList<>(Arrays.asList(saved));
        for (int turn = 0; turn < saved.length; turn++) {
            List<AskIntents.Person> people = people(order.toArray(new String[0]));
            AskChoices c = AskChoices.of(AskIntents.match(text, people), people, null);
            String offered = order.get(c.shown.get(0));
            check("«" + text + "» offers " + offered, c.step == AskChoices.Step.HELP && !Arrays.asList(who.split(", ")).contains(offered));
            Collections.rotate(order, 1);
        }
        help(text, "", saved[0]);
        List<AskIntents.Person> one = people(saved[0]);
        eq("«" + text + "» with nobody else", 0, AskChoices.of(AskIntents.match(text, one), one, null).shown.get(0));
    }

    /** With a danger or a worry in it, a request to call has 112 next to whoever she asked for. */
    private static void dangerStaysHelp() {
        String[] saved = {"Luis|hijo", "Carmen|hija"};
        String[] always = ("me encuentro muy mal|me siento muy mal|estoy muy mal|estoy muy mala|estoy en el suelo|estoy tirada en el suelo|"
                + "me he roto la cadera|tengo un dolor en el pecho|tengo un dolor muy fuerte en el pecho|me falta el aire|sangro mucho|"
                + "estoy sangrando|no me puedo levantar|me ha dado un dolor aquí en medio del pecho|"
                + "me encuentro fatal|estoy fatal|tengo fiebre|tengo mucho dolor|no puedo ponerme de pie").split("\\|");
        for (String text : always) {
            help(text, "", saved);
            help(text + ", llama a mi hija", "Carmen|hija", saved);
            help("llama a mi hija, que " + text, "Carmen|hija", saved);
            help(text + ", no llames a mi hija", "", saved);
        }
        for (String text : ("tengo miedo|tengo mucho miedo|estoy sola|me siento sola|me piden el código de la tarjeta|no sé volver a casa|tengo miedo de que se le olvide").split("\\|")) {
            help(text + ", llama a mi hija", "Carmen|hija", saved);
            help("llama a mi hija, " + text, "Carmen|hija", saved);
            check("alone, as before: " + text, AskIntents.match(text, people(saved)).kind != AskIntents.Kind.HELP);
        }
        off("tengo miedo, no llames a mi hija", saved);
        // Not a danger.
        for (String text : ("se me ha roto la radio|la tele se ve fatal|no puedo levantar la persiana|estoy de mal humor|no tengo pan|"
                + "se ha roto el jarrón del suelo|estoy viendo un vaso en el suelo").split("\\|")) {
            asks(text + ", llama a mi hijo", "Luis|hijo", saved);
        }
    }

    /** What old people say every day and changes nothing about who is meant; and what does, or may. */
    private static void everydayWays() {
        String[] saved = {"Luis|hijo", "Carmen|hija"};
        for (String ask : ("haz el favor de llamar a|hazme el favor de llamar a|¿puedo hablar con|vuelve a llamar a|que llames a|que me llames a|"
                + "he dicho que llames a|llame a|llame usted a|llámeme a|márquele a|márquele usted a|ponme a|pásame con|márcame a|llama, llama a|"
                + "márcame el número de|ay, llama a|sí, llama a|vale, llama a|venga, llama a|hola, buenas, llama a|es urgente, llama a|"
                + "sí, sí, quiero hablar con").split("\\|")) {
            calls(ask + " mi hija", "Carmen|hija", saved);
        }
        for (String after : "es urgente|que es urgente|si puedes|si puede|vale|venga".split("\\|")) {
            calls("llama a mi hija, " + after, "Carmen|hija", saved);
        }
        for (String ask : "ponme al teléfono con|comunícame con|hazme una llamada a|quiero hacer una llamada a|oye, quiero hacer una llamada, por favor, a".split("\\|")) {
            calls(ask + " mi hija", "Carmen|hija", saved);
            calls(ask + " Carmen", "Carmen|hija", saved);
            asks(ask + " mi hija, que Luis no contesta", "Luis|hijo, Carmen|hija", saved);
        }
        for (String ask : "pásame a|llámela a|por favor, pásame a".split("\\|")) {
            asks(ask + " mi hija", "Carmen|hija", saved);
            asks("no llames a Luis, " + ask + " mi hija", "Carmen|hija", saved);
            help("me he caído, " + ask + " mi hija, que Luis no está", "Carmen|hija", saved);
        }
        off("no quiero hacer una llamada a mi hija", saved);
        asks("quiero hacer una llamada", "", saved);
        calls("llama a Carmen si puedes", "Carmen|hija", "Carmen Ruiz|vecina", "Carmen|hija");
        calls("llame al médico", "Ana|médico", "Carmen|hija", "Ana|médico");
        calls("ponme al médico", "Ana|médico", "Carmen|hija", "Ana|médico");
        // These may change who, when or what for.
        for (String text : ("voy a llamar a mi hija|vamos a llamar a mi hija|tengo que llamar a mi hija|llama a mi hija mañana|llama a mi hija luego|"
                + "llama a mi hija, que venga|guapa, llama a mi hija|llama a mi hija, guapa|si llamas a mi hija|que llame mi hija").split("\\|")) {
            asks(text, "Carmen|hija", saved);
        }
        for (String text : ("no, llama a mi hija|no puedo hablar con mi hija|no he dicho que llames a mi hija|yo no digo que llames a mi hija").split("\\|")) {
            asks(text, "Carmen|hija", saved);
        }
        off("no me llame a mi hija", saved);
        off("no quiero que vuelva a llamar a mi hija", saved);
        // «Ponme a» is for many things.
        for (String text : "ponme a cargar|ponme a las ocho la pastilla|ponme al día|pásame a la cocina|pásame el agua".split("\\|")) {
            check("not a call: " + text, !AskIntents.match(text, people(saved)).kind.name().startsWith("CALL"));
        }
        check("a call to her is not one from her", AskIntents.match("quiero que me llame el médico", people("Ana|médico")).kind != AskIntents.Kind.CALL);
    }

    /** «Llamé» is not «llame»: she tells of a call, with the accent or, after «ya», without it. */
    private static void callAlreadyMade() {
        String[] saved = {"Luis|hijo", "Carmen|hija"};
        for (String text : ("ya llamé a mi hija|llamé a mi hija|sí, ya llamé a mi hija|llamé a mi hija por teléfono|ahora mismo llamé a mi hija|"
                + "LLAMÉ A MI HIJA|ya llame a mi hija|sí, ya llame a mi hija|ya, por favor, llame a mi hija|llamó a mi hija|llamó mi hija|"
                + "marqué el número de mi hija|marcó el número de mi hija|ya marque el número de mi hija|telefoneé a mi hija|hablé con mi hija|"
                + "ya hablé con mi hija|habló con mi hija|no llamé a mi hija").split("\\|")) {
            asks(text, "Carmen|hija", saved);
        }
        asks("ya llamé a Luis, gracias", "Luis|hijo", saved);
        help("me he caído y ya llamé a mi hija", "Carmen|hija", saved);
        // Whatever else she asks goes first; not courtesy, nor when it was.
        String[][] besides = {{"llamó mi hijo, ¿qué tengo mañana?", "AGENDA"}, {"hablé con el médico, ¿cuándo tengo cita?", "AGENDA"},
                {"¿qué pastilla me toca? ya hablé con el médico", "MEDS"}, {"llamó mi hija y dejó un mensaje", "MESSAGES"}, {"¿quién llamó?", "MESSAGES"},
                {"¿quién me llamó?", "MESSAGES"}, {"¿quién ha llamado?", "MESSAGES"}, {"hablé con mi hija, ¿lloverá mañana?", "WEATHER"},
                {"ya llame a mi hija, ¿qué hora es?", "TIME"}, {"llamó a la puerta", "UNKNOWN"}, {"alguien llama al timbre", "UNKNOWN"}, {"¿quién llamó a la puerta?", "UNKNOWN"},
                {"marcó un gol", "UNKNOWN"}};
        for (String[] b : besides) eq("«" + b[0] + "»", b[1], AskIntents.match(b[0], people(saved)).kind.name());
        for (String text : ("buenos días, ya llamé a mi hija|llamé a mi hija otra vez|llamé a mi hija hace una hora|hace ya dos horas que llamé a mi hija|"
                + "hace tiempo que llamé a mi hija|marcó el número de mi hija|llamó a mi hija, llama a mi hija, ¿qué hora es?").split("\\|")) {
            asks(text, "Carmen|hija", saved);
        }
        for (String text : "llame a mi hija|llame usted a mi hija|ya llama a mi hija|ya, llama a mi hija|llama ya a mi hija|quiero llamar ya a mi hija".split("\\|")) {
            calls(text, "Carmen|hija", saved);
        }
        off("ya no llame a mi hija", saved);
        // «Ya no» tells of no call: she asks for one, whatever else she says.
        for (String text : "ya no me quedan pastillas, llame a mi hija|ya no funciona la radio, llame a mi hija|ya no llame a Luis, llame a mi hija".split("\\|")) {
            asks(text, "Carmen|hija", saved);
        }
        off("no llames a mi hija, ya llamé yo", saved);
        asks("que no llamen a Luis, sino a mi hija, ¿qué hora es?", "Carmen|hija", saved); // a «no» is about a call, and not only told
        asks("llama a Marcó", "Juan Marcó", "Juan Gil", "Juan Marcó"); // a rare surname: one more tap
        check("a name", !AskIntents.match("¿cómo se llamó mi abuelo?", people("Luis|abuelo")).kind.name().startsWith("CALL"));
        // The recognizer gives several guesses: one that tells of the call is enough to ask.
        guesses("llame a mi hija|llamé a mi hija", AskIntents.Kind.CALL_WHO);
        guesses("llama a mi hija|llamó a mi hija", AskIntents.Kind.CALL_WHO);
        guesses("llama a mi hija|ya llame a mi hija", AskIntents.Kind.CALL_WHO);
        guesses("he llamado a mi hija|llama a mi hija", AskIntents.Kind.CALL_WHO);
        guesses("marca el número de mi hija|marqué el número de mi hija", AskIntents.Kind.CALL_WHO);
        guesses("quiero hablar con mi hija|hablé con mi hija", AskIntents.Kind.CALL_WHO);
        guesses("llama a mi hija|llama a mi hijo|llama a mi ija", AskIntents.Kind.CALL);
        guesses("llama a mi hija|marcó a mi hija", AskIntents.Kind.CALL); // another verb
        guesses("ija|llama a mi hija", AskIntents.Kind.CALL);
        eq("no guess", "", AskIntents.bestGuess(Collections.emptyList(), people(saved)));
    }

    /** What the recognizer may have heard, the likeliest first: always about Carmen. */
    static void guesses(String heard, AskIntents.Kind kind) {
        List<String> guesses = Arrays.asList(heard.split("\\|"));
        List<AskIntents.Person> people = people("Luis|hijo", "Carmen|hija");
        AskIntents.Match m = AskIntents.match(AskIntents.bestGuess(guesses, people), guesses, people);
        eq("guesses " + heard, kind + " [1]", m.kind + " " + m.choices);
    }

    /** Any sentence at all: the order of the list changes nothing, and a call needs one name said exactly. */
    private static void callsAnyOrder() {
        String[] said = ("llama a la mi hija hijo de Rosa López Carmen Luis no espera y que o casa vecina nieto José Antonio "
                + "María del la con quiero dile Ruiz doctor Pilar hermana Bilbao me llames llamar").split(" ");
        List<String> saved = Arrays.asList("Rosa López|hija", "Carmen|hija", "Luis|nieto", "Hija Rosa", "José Antonio|hijo",
                "Antonio", "Casa Rosa", "Dr. Ruiz", "Mª Carmen|vecina", "Mujer de Luis", "Pepe (Bilbao)|hermana");
        java.util.Random random = new java.util.Random(21);
        int changed = 0;
        int guessed = 0;
        int against = 0;
        for (int n = 0; n < 20_000; n++) {
            StringBuilder text = new StringBuilder("llama");
            for (int i = random.nextInt(9); i >= 0; i--) text.append(' ').append(said[random.nextInt(said.length)]);
            List<String> order = new ArrayList<>(saved);
            Collections.shuffle(order, random);
            order = order.subList(0, 1 + random.nextInt(saved.size()));
            List<String> other = new ArrayList<>(order);
            Collections.shuffle(other, random);
            AskIntents.Match a = AskIntents.match(text.toString(), people(order.toArray(new String[0])));
            AskIntents.Match b = AskIntents.match(text.toString(), people(other.toArray(new String[0])));
            java.util.Set<String> first = new java.util.HashSet<>();
            java.util.Set<String> second = new java.util.HashSet<>();
            for (int i : a.choices) first.add(order.get(i));
            for (int i : b.choices) second.add(other.get(i));
            if (a.kind != b.kind || !first.equals(second)) changed++;
            if ((a.kind == AskIntents.Kind.CALL) != (a.contactIndex >= 0)) guessed++;
            if (a.kind == AskIntents.Kind.CALL && a.choices.size() != 1) guessed++;
            if (a.kind == AskIntents.Kind.CALL && text.toString().matches(".* no .*\\bllam.*")) against++;
        }
        eq("sentences whose answer changed with the order", 0, changed);
        eq("calls to nobody or to several", 0, guessed);
        eq("calls with a «no» before a call verb", 0, against);
    }

    static void calls(String text, String who, String... saved) {
        CALLED.add(new AskCallsSelfTest.Called(text, who, saved));
        calling(text, AskIntents.Kind.CALL, who, saved);
    }

    static void asks(String text, String who, String... saved) {
        calling(text, AskIntents.Kind.CALL_WHO, who, saved);
    }

    private static void off(String text, String... saved) {
        calling(text, AskIntents.Kind.CALL_OFF, "", saved);
    }

    static void help(String text, String who, String... saved) {
        calling(text, AskIntents.Kind.HELP, who, saved);
    }

    /** The same answer with the list in the family's order, reversed and turned round. */
    private static void calling(String text, AskIntents.Kind kind, String who, String... saved) {
        List<String> order = new ArrayList<>(Arrays.asList(saved));
        List<String> all = new ArrayList<>(Arrays.asList(who.split(", ")));
        Collections.sort(all);
        String expected = kind + " " + all;
        for (int turn = 0; turn < 2 * saved.length; turn++) {
            if (turn == saved.length) Collections.reverse(order);
            AskIntents.Match m = AskIntents.match(text, people(order.toArray(new String[0])));
            List<String> got = new ArrayList<>();
            for (int i : m.choices) got.add(order.get(i));
            Collections.sort(got);
            String found = m.kind + " [" + String.join(", ", got) + "]";
            check("«" + text + "» with " + order + " (expected " + expected + ", got " + found + ")",
                    expected.equals(found) && (m.contactIndex >= 0) == (got.size() == 1 && kind != AskIntents.Kind.CALL_WHO)
                            && (m.contactIndex < 0 || order.get(m.contactIndex).equals(who)));
            Collections.rotate(order, 1);
        }
    }

    /** «Name|relation»; without the relation, the phone's own default. */
    static List<AskIntents.Person> people(String... saved) {
        List<AskIntents.Person> out = new ArrayList<>();
        for (String s : saved) {
            String[] p = s.split("\\|");
            out.add(new AskIntents.Person(out.size(), p[0], p.length > 1 ? p[1] : "Familia"));
        }
        return out;
    }

    static void eq(String name, Object expected, Object got) {
        check(name + " (expected «" + expected + "», got «" + got + "»)", expected.equals(got));
    }

    static void check(String name, boolean ok) {
        checks++;
        if (ok) return;
        failures++;
        System.out.println("FAIL " + name);
    }
}
