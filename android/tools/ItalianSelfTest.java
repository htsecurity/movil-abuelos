package org.abueloos.os;

import java.time.*;
import java.util.*;
import static org.abueloos.os.AskIntents.*;

/** Run with tools/italian_selftest.sh. Synthetic requests exercise only pure Java logic. */
public final class ItalianSelfTest {
    private static int checks;
    /** Every sentence that must dial, for AskCallsSelfTest. */
    private static final List<AskCallsSelfTest.Called> CALLED = new ArrayList<>();
    private static void check(boolean ok, String label) {
        checks++;
        if (!ok) throw new AssertionError(label);
    }
    private static void kind(String phrase, Kind expected) {
        Match result = match(phrase, Collections.emptyList());
        check(result.kind == expected, phrase + " -> " + result.kind);
    }
    /** The same rules as in Spanish: exactly the right person, or a question. */
    private static void calls() {
        call("Chiama Mario", Kind.CALL, "Mario Rossi", "Mario Rossi", "Anna");
        call("Chiama Maria Rosa", Kind.CALL, "Maria Rosa", "Maria", "Maria Rosa");
        call("Chiama Rosa", Kind.CALL_WHO, "Rosa Bianchi, Rosa Russo", "Rosa Bianchi", "Rosa Russo");
        call("Chiama Rosa Verdi", Kind.CALL_WHO, "Rosa Bianchi", "Rosa Bianchi", "Anna");
        call("Chiama Maria", Kind.CALL_WHO, "", "Mario", "Anna");
        call("Chiama Marja", Kind.CALL_WHO, "Maria", "Maria", "Luca");
        call("Telefona a mia figlia", Kind.CALL, "Anna|figlia", "Anna|figlia", "Luca|nipote");
        call("Chiama mia figlia Anna", Kind.CALL, "Anna|figlia", "Anna|figlia", "Maria|figlia");
        call("Chiama mia figlia", Kind.CALL_WHO, "Anna|figlia, Maria|figlia", "Anna|figlia", "Maria|figlia", "Luca|figlio");
        call("Chiama mia figlia Piera", Kind.CALL_WHO, "Anna|figlia", "Anna|figlia", "Luca|figlio");
        call("Chiama mio figlio", Kind.CALL_WHO, "", "Anna|figlia", "Luca|nipote");
        call("Chiama i miei figli", Kind.CALL_WHO, "Anna|figlia, Luca|figlio", "Anna|figlia", "Luca|figlio", "Rosa|vicina");
        call("Chiama la figlia di Anna", Kind.CALL_WHO, "", "Anna|figlia", "Luca|nipote");
        call("Chiama la figlia dell'Anna", Kind.CALL_WHO, "", "Anna", "Luca|nipote");
        call("Chiama la moglie di mio figlio", Kind.CALL_WHO, "", "Luca|figlio", "Anna|figlia");
        call("Chiama Rosa, la madre di mio nipote", Kind.CALL_WHO, "Rosa Bianchi", "Rosa Bianchi", "Luca|nipote", "Anna");
        call("Chiama mia sorella, quella di Torino", Kind.CALL_WHO, "Lia|sorella, Pia|sorella", "Lia|sorella", "Pia|sorella");
        call("Chiama Anna, no, Maria", Kind.CALL_WHO, "Anna, Maria", "Anna", "Maria", "Luca");
        call("Chiama Anna, no, Piera", Kind.CALL_WHO, "Anna", "Anna", "Luca");
        call("Chiama Anna, anzi Maria", Kind.CALL_WHO, "Anna, Maria", "Anna", "Maria", "Luca");
        call("Chiama Anna, no, aspetta", Kind.CALL_OFF, "", "Anna", "Maria");
        call("Chiama Anna, no, lascia stare", Kind.CALL_OFF, "", "Anna", "Maria");
        call("Chiama Anna... lascia perdere", Kind.CALL_OFF, "", "Anna", "Maria");
        call("Non chiamare Anna", Kind.CALL_OFF, "", "Anna", "Maria");
        call("Non voglio che chiami Anna", Kind.CALL_OFF, "", "Anna", "Maria");
        call("Non voglio parlare con Anna", Kind.CALL_OFF, "", "Anna", "Maria");
        call("Non chiamare nessuno", Kind.CALL_OFF, "", "Anna", "Maria");
        call("Non chiamare Anna, chiama Maria", Kind.CALL_WHO, "Maria", "Anna", "Maria");
        call("Non riesco a chiamare Anna", Kind.CALL_WHO, "Anna", "Anna", "Maria");
        call("Vorrei parlare con Anna", Kind.CALL, "Anna", "Anna", "Maria");
        call("Chiama Anna che non ho il pane", Kind.CALL_WHO, "Anna", "Anna", "Maria");
        call("Chiama il dottor Neri", Kind.CALL, "Dott. Neri", "Dott. Neri", "Anna");
        call("Chiama la dottoressa", Kind.CALL, "Dott.ssa Neri", "Dott.ssa Neri", "Anna");
        call("Chiama a casa di Rosa", Kind.CALL, "Casa Rosa", "Casa Rosa", "Rosa");
        call("Chiama a casa di mia figlia", Kind.CALL, "Anna|figlia", "Anna|figlia", "Casa");
        call("Chiama a casa di Rosa", Kind.CALL, "Rosa", "Rosa", "Anna");
        call("Chiama il numero di Anna", Kind.CALL, "Anna", "Anna", "Maria");
        call("Sono caduta, chiama Anna", Kind.HELP, "Anna", "Anna", "Maria");
        call("Aiuto, chiama qualcuno", Kind.HELP, "", "Anna", "Maria");
        call("Aiuto, non chiamare Anna", Kind.HELP, "", "Anna", "Maria");
        for (String which : List.of("la parrucchiera", "quella di Torino", "quella che abita a Torino", "che abita a Torino", "la figlia della mia vicina")) {
            call("Chiama Anna " + which, Kind.CALL_WHO, "Anna|figlia", "Anna|figlia", "Luca|figlio");
            call("Chiama Anna " + which, Kind.CALL_WHO, "Anna, Anna Russo", "Anna", "Anna Russo", "Luca");
        }
        call("Chiama Anna Maria", Kind.CALL_WHO, "Maria Anna", "Maria Anna", "Luca");
        call("Chiama Anna Maria", Kind.CALL, "Anna Maria", "Maria Anna", "Anna Maria");
        call("Evita di chiamare Anna", Kind.CALL_OFF, "", "Anna", "Maria");
        call("Smetti di chiamare Anna", Kind.CALL_OFF, "", "Anna", "Maria");
        call("Smettila di chiamare Anna", Kind.CALL_OFF, "", "Anna", "Maria");
        call("Basta chiamare Anna", Kind.CALL_OFF, "", "Anna", "Maria");
        call("Non so chiamare Anna", Kind.CALL_WHO, "Anna", "Anna", "Maria");
        call("Sono caduta e non so chiamare Anna", Kind.HELP, "Anna", "Maria", "Anna");
        call("Non ho detto di chiamare Anna", Kind.CALL_WHO, "Anna", "Anna", "Maria");
        call("Non ho il pane, chiama Anna", Kind.CALL_WHO, "Anna", "Anna", "Maria");
        call("Chiama che Luca sta male", Kind.CALL_WHO, "Luca", "Anna", "Luca");
        // Without «a» in Italian: the words in between do not make her somebody talked about.
        call("Chiama subito Anna", Kind.CALL, "Anna", "Anna", "Maria");
        call("Chiama per favore mia figlia", Kind.CALL, "Anna|figlia", "Anna|figlia", "Luca|figlio");
        call("Metti in contatto con Anna", Kind.CALL, "Anna", "Anna", "Maria");
        // What the reviews found, with the other one first in the list.
        for (String which : List.of("questa del quinto piano", ", sì, la parrucchiera", "quella", "un'amica", "adesso quella del bar", ", sai, la vicina"))
            call("Chiama Anna " + which, Kind.CALL_WHO, "Anna Russo, Anna|figlia", "Anna Russo", "Anna|figlia");
        for (String no : List.of("Non so nemmeno chiamare", "Non posso neanche chiamare", "Non riesco neppure a chiamare", "Nessuno ha detto di chiamare"))
            call(no + " Anna", Kind.CALL_WHO, "Anna", "Luca", "Anna");
        call("Sono caduta e non posso nemmeno chiamare Anna", Kind.HELP, "Anna", "Luca", "Anna");
        call("Sono caduta, non chiamare Anna, chiama Luca", Kind.HELP, "Luca", "Anna", "Luca");
        for (String no : List.of("Smetta di chiamare", "Vorrei smettere di chiamare", "Eviti di chiamare", "Non mi chiamare"))
            call(no + " Anna", Kind.CALL_OFF, "", "Luca", "Anna");
        call("Perché non chiami Anna?", Kind.CALL_WHO, "Anna", "Luca", "Anna");
        call("Chiama Anna, Luca no", Kind.CALL_WHO, "Anna, Luca", "Luca", "Anna");
        call("Chiama don Luca", Kind.CALL, "Luca", "Anna", "Luca");
        call("Chiama signora Anna", Kind.CALL, "Anna", "Luca", "Anna");
        call("Chiama la signora Anna", Kind.CALL, "Anna", "Luca", "Anna");
        for (String please : List.of("Puoi chiamare", "Vorrei telefonare a", "Ciao, senti, chiama", "Aiutami a chiamare", "Mi puoi chiamare"))
            call(please + " mia figlia, per favore", Kind.CALL, "Anna|figlia", "Luca|figlio", "Anna|figlia");
        check(match("Come si chiama mio nipote?", List.of(new Person(0, "Luca", "nipote"))).kind != Kind.CALL, "a name");
    }
    /** The review of the closed list, as in AskWhoSelfTest. */
    private static void callsReviewed() {
        // Everybody with the name, unless what says which one is right next to it.
        String[] luca = {"Luca|nipote", "Luca|figlio"};
        for (String more : List.of("ma non mio figlio", "che mio figlio non risponde", "domani"))
            call("Chiama Luca, " + more, Kind.CALL_WHO, "Luca|nipote, Luca|figlio", luca);
        call("Chiama mio figlio Luca domani", Kind.CALL_WHO, "Luca|figlio", luca);
        call("Chiama Luca, mio figlio, domani", Kind.CALL_WHO, "Luca|figlio", luca);
        call("Mia sorella è caduta, chiama Rosa", Kind.HELP, "Rosa|vicina, Rosa|sorella", "Rosa|vicina", "Rosa|sorella");
        call("Sono caduta, chiama Rosa, che mia sorella non c'è", Kind.HELP, "Rosa|vicina, Rosa|sorella", "Rosa|vicina", "Rosa|sorella");
        // Whoever she asks for has a key, and not only those she talks about.
        List<Person> three = List.of(new Person(0, "Luca", "figlio"), new Person(1, "Luca", "nipote"), new Person(2, "Mercedes", "figlia"), new Person(3, "Piera", ""));
        for (String text : List.of("Chiama mia figlia che Luca non risponde", "Luca non risponde, chiama mia figlia", "Non chiamare Teresa, chiama mia figlia, che Luca non risponde"))
            check(match(text, three.subList(0, 3)).choices.equals(List.of(2, 0, 1)), "asked for first: " + text);
        List<Person> annas = List.of(new Person(0, "Anna", "vicina"), new Person(1, "Anna", "sorella"), new Person(2, "Rita", "figlia"));
        for (String text : List.of("Chiama mia figlia, Anna non risponde", "Voglio parlare con mia figlia, Anna non risponde"))
            check(match(text, annas).choices.equals(List.of(2, 0, 1)), "asked for first, with no «che»: " + text);
        check(match("Chiama mia figlia o Piera, che Luca non risponde", three).choices.equals(List.of(2, 3, 0, 1)), "both of them first");
        check(match("Chiama Luca o Piera, che mia figlia non risponde", three).choices.equals(List.of(0, 1, 3, 2)), "the family's order in each half");
        // Relations.
        call("Chiama mia figlia", Kind.CALL, "Anna|figlia", "Carlo|marito di mia figlia", "Anna|figlia");
        call("Chiama mia figlia Anna", Kind.CALL, "Anna", "Luca|figlio", "Anna");
        call("Chiama Anna, mia figlia", Kind.CALL, "Anna", "Carlo|marito di mia figlia", "Anna");
        call("Chiama mia figlia Anna", Kind.CALL_WHO, "Anna|vicina", "Luca|figlio", "Anna|vicina");
        call("Chiama mia figlia Anna", Kind.CALL_WHO, "Anna, Rosa|figlia", "Rosa|figlia", "Anna");
        call("Chiama mio figlio Luca", Kind.CALL, "Luca Bianchi", "Luca Bianchi", "Anna");
        call("Chiama mio nipote Andrea", Kind.CALL, "Andrea", "Andrea", "Anna");
        call("Chiama mia figlia, Luca", Kind.CALL_WHO, "Luca Bianchi", "Luca Bianchi", "Anna");
        call("Chiama mia figlia Bianchi", Kind.CALL_WHO, "Luca Bianchi", "Luca Bianchi", "Anna");
        // A relation written in plural is the same one.
        call("Chiama mia figlia", Kind.CALL_WHO, "Rita|figli, Anna|figlia", "Rita|figli", "Anna|figlia");
        call("Chiama la vicina", Kind.CALL_WHO, "Rita|vicine, Anna|vicina del quinto", "Rita|vicine", "Anna|vicina del quinto");
        call("Chiama mia zia", Kind.CALL_WHO, "Rita|zii, Anna|zia", "Rita|zii", "Anna|zia");
        call("Chiama mia figlia", Kind.CALL, "Anna|figlia", "Rita|amiche di mia figlia", "Anna|figlia");
        // A word of somebody else, and half a first name.
        call("Chiama Anna", Kind.CALL_WHO, "Gianni quello di Anna", "Luca", "Gianni quello di Anna");
        call("Chiama Luca", Kind.CALL_WHO, "Suocera Luca", "Rosa", "Suocera Luca");
        call("Chiama Mario", Kind.CALL_WHO, "Pina di Mario", "Rosa", "Pina di Mario");
        call("Chiama Pina", Kind.CALL, "Pina di Mario", "Rosa", "Pina di Mario");
        call("Chiama Anna", Kind.CALL_WHO, "Anna Maria", "Rosa", "Anna Maria");
        call("Chiama Maria", Kind.CALL_WHO, "Anna Maria", "Rosa", "Anna Maria");
        call("Chiama Carlo", Kind.CALL_WHO, "Gian Carlo", "Rosa", "Gian Carlo");
        call("Chiama Anna Maria", Kind.CALL, "Anna Maria", "Rosa", "Anna Maria");
        // Her own name is not a filler, nor a word of a request.
        call("Chiama Mira", Kind.CALL, "Mira|badante", "Luca", "Mira|badante");
        call("Chiama Luca Mira", Kind.CALL_WHO, "Luca|figlio", "Anna", "Luca|figlio");
        call("Chiama Luca Mira", Kind.CALL, "Luca Mira", "Luca|figlio", "Luca Mira");
        // «Chiama, figlia» talks to her.
        for (String text : List.of("Chiama, figlia", "Chiama subito, figlia", "Chiama, per favore, figlia", "Figlia, chiama"))
            call(text, Kind.CALL_WHO, "", "Luca|figlio", "Anna|figlia");
        call("Figlia, chiama Luca", Kind.CALL_WHO, "Luca|figlio", "Luca|figlio", "Anna|figlia");
        call("Chiama la figlia", Kind.CALL, "Anna|figlia", "Luca|figlio", "Anna|figlia");
        call("Sono caduta, figlia", Kind.HELP, "Anna|figlia", "Luca|figlio", "Anna|figlia");
        // After a «no», the one she wants instead.
        String[] saved = {"Piera|sorella", "Marina|vicina", "Luca|figlio"};
        for (String rest : List.of("ma Marina", "Marina", "ma sì Marina", "invece Marina", "Marina sì", "meglio Marina", "la vicina Marina", "ma la vicina")) {
            if (!rest.equals("la vicina Marina")) call("Non chiamare Piera, " + rest, Kind.CALL_WHO, "Marina|vicina", saved);
            if (!rest.equals("la vicina Marina")) call("Sono caduta, non chiamare Piera, " + rest, Kind.HELP, "Marina|vicina", saved);
        }
        call("Non telefonare a Piera, a Marina", Kind.CALL_WHO, "Marina|vicina", saved);
        call("Non voglio parlare con Piera ma con Marina", Kind.CALL_WHO, "Marina|vicina", saved);
        call("Sono caduta, Piera no, Marina", Kind.HELP, "Marina|vicina", saved);
        call("Non chiamare Teresa ma Marina", Kind.CALL_WHO, "Marina|vicina", saved);
        // Without «ma»: another relation, or a woman and a man, are two people.
        for (String text : List.of("Non chiamare mia sorella, mio figlio", "Non chiamare mia sorella, Luca", "Non chiamare Piera, mio figlio", "Non chiamare la vicina, il figlio",
                "Non chiamare nessuno, solo Luca", "Non chiamare nessuno, soltanto mio figlio", "Non telefonare a Piera, che lavora, a mio figlio")) {
            call(text, Kind.CALL_WHO, "Luca|figlio", saved);
            call("Sono caduta, " + text, Kind.HELP, "Luca|figlio", saved);
        }
        call("Non chiamare mia sorella, la vicina", Kind.CALL_WHO, "Marina|vicina", saved);
        for (String text : List.of("Non chiamare mia sorella Piera", "Non chiamare Piera, mia sorella", "Non chiamare il figlio di mia sorella", "Non chiamare mia sorella, mio figlio dorme",
                "Non chiamare mia sorella né mio figlio", "Non chiamare nessuno", "Non chiamare nessuno, Luca dorme"))
            call(text, Kind.CALL_OFF, "", saved);
        call("Non chiamare mia nipote, Andrea", Kind.CALL_OFF, "", "Andrea", "Lia|nipote"); // a woman or a man
        // «Non» right before a name, and then the request.
        for (String text : List.of("No, non Piera, chiama Luca", "Non Piera, chiama Luca", "No, non mia sorella, chiama mio figlio", "Non Piera, voglio parlare con Luca")) {
            call(text, Kind.CALL_WHO, "Luca|figlio", saved);
            call("Sono caduta, " + text, Kind.HELP, "Luca|figlio", saved);
        }
        call("No, non Piera, chiama Teresa", Kind.CALL_WHO, "", saved);
        for (String rest : List.of("né Marina", "e Marina", "o Marina", "nemmeno Marina", "che sta con Marina", "che Marina dorme", "Marina no", "la sorella di Marina"))
            call("Non chiamare Piera " + rest, Kind.CALL_OFF, "", saved);
        for (String text : List.of("Non voglio altro che parlare con", "Non chiamare altri che", "No, che chiami", "No, chiama"))
            call(text + " mio figlio", Kind.CALL_WHO, "Luca|figlio", saved);
        call("Sono caduta e non voglio altro che parlare con mio figlio", Kind.HELP, "Luca|figlio", saved);
        List<Person> two = List.of(new Person(0, "Piera", "sorella"), new Person(1, "Luca", "figlio"));
        for (String no : List.of("non chiamare Piera", "non chiamare più Piera", "non chiamare a quest'ora mia sorella", "chiama qualcuno ma non Piera",
                "chiama chi vuoi tranne mia sorella", "Piera no", "chiama Piera, no, lascia stare"))
            check(AskChoices.of(match("Sono caduta, " + no, two), two, null).shown.equals(List.of(1)), "help without the one she refused: " + no);
        // A danger or a worry: help, with 112.
        for (String text : List.of("sto molto male", "mi sento molto male", "sono per terra", "mi sono rotta il femore", "mi manca il respiro",
                "ho dolore al petto", "ho un dolore forte al petto", "sto sanguinando", "non riesco ad alzarmi", "non riesco a rialzarmi", "ho la febbre")) {
            call(text, Kind.HELP, "", "Luca|figlio", "Anna|figlia");
            call(text + ", chiama mia figlia", Kind.HELP, "Anna|figlia", "Luca|figlio", "Anna|figlia");
        }
        for (String text : List.of("ho paura", "ho molta paura", "mi sento sola", "non so tornare a casa")) {
            call(text + ", chiama mia figlia", Kind.HELP, "Anna|figlia", "Luca|figlio", "Anna|figlia");
            check(match(text, two).kind != Kind.HELP, "alone, as before: " + text);
        }
        // What hurts her, whoever is with her, the house: alone and with a request.
        String[] home = {"Carlo|marito", "Luca|figlio", "Anna|figlia", "Pia|moglie"};
        for (String text : List.of("non mi sento bene", "non mi sento per niente bene", "faccio fatica a respirare", "faccio molta fatica a respirare", "perdo sangue", "sto perdendo sangue",
                "ho battuto la testa", "sono svenuta", "sono svenuto", "vomito sangue", "vedo doppio", "non sento il braccio", "non mi sento più la gamba",
                "c'è fuoco", "c'è un incendio in cucina", "sta bruciando la casa", "la cucina va a fuoco", "c'è odore di gas", "sento puzza di gas", "sono entrati in casa")) {
            call(text, Kind.HELP, "", home);
            call(text + ", chiama mia figlia", Kind.HELP, "Anna|figlia", home);
            call("Chiama mia figlia, " + text, Kind.HELP, "Anna|figlia", home);
        }
        for (String text : List.of("mio marito non riesce a respirare", "mio marito non respira", "mio marito è caduto", "è caduto mio marito", "mio marito non si sveglia",
                "mio marito non risponde", "mio marito Carlo non risponde", "Carlo non risponde")) {
            call(text + ", chiama mia figlia", Kind.HELP, "Anna|figlia", home);
            List<Person> four = List.of(new Person(0, "Carlo", "marito"), new Person(1, "Luca", "figlio"), new Person(2, "Anna", "figlia"), new Person(3, "Pia", "moglie"));
            AskChoices c = AskChoices.of(match(text, four), four, null);
            check(c.step == AskChoices.Step.HELP && c.names.equals(List.of("Luca")), "not the one who cannot answer: " + text + " -> " + c.step + " " + c.names);
        }
        List<Person> couple = List.of(new Person(0, "Carlo", "marito"), new Person(1, "Rosa", "sorella"));
        for (String text : List.of("mio marito non risponde, è per terra", "mio marito non risponde, sta a letto", "mio marito non risponde, chiama qualcuno",
                "mio marito non risponde e non respira, chiamalo", "mio marito non risponde, voglio parlare con il medico")) {
            check(AskChoices.of(match(text, couple), couple, null).names.equals(List.of("Rosa")), "who is on the key next to 112: " + text);
        }
        for (String text : List.of("mio marito non risponde, chiamalo di nuovo", "mio marito non risponde, chiama di nuovo", "Carlo non risponde, chiama Carlo", "mio marito non risponde, richiama mio marito",
                "mio marito non risponde, chiama di nuovo mio marito", "mio marito non risponde, voglio parlare con lui", "mio marito non risponde, passami lui")) {
            check(AskChoices.of(match(text, couple), couple, null).names.equals(List.of("Carlo")), "who is on the key next to 112: " + text);
        }
        check(AskChoices.of(match("mia moglie non risponde, voglio parlare con lei", List.of(new Person(0, "Anna", "figlia"), new Person(1, "Pia", "moglie"))),
                List.of(new Person(0, "Anna", "figlia"), new Person(1, "Pia", "moglie")), null).names.equals(List.of("Pia")), "«lei» is her");
        // Whoever she wants told has the key; when it is not clear who is hurt, somebody else has another.
        List<Person> told = List.of(new Person(0, "Carlo", "marito"), new Person(1, "Anna", "figlia"), new Person(2, "Luca", "figlio"));
        AskChoices.Room room = new AskChoices.Room() {
            @Override public boolean low() { return false; }
            @Override public boolean fitsHalf(String line, float sp) { return true; }
        };
        for (String text : List.of("avvisa mia figlia, sto perdendo sangue", "avvisa mia figlia, mi si è gonfiata la gamba", "di' a mia figlia che mi si è addormentato il braccio", "di' a mia figlia che ho perso conoscenza"))
            check(AskChoices.of(match(text, told), told, room).names.equals(List.of("Anna")), "she is hurt, and her daughter told: " + text);
        for (String text : List.of("avvisa mia figlia, è caduto", "di' a mia figlia che è caduto", "che venga mia figlia, mi si è gonfiata la gamba", "mia figlia mi si è gonfiata la gamba"))
            check(AskChoices.of(match(text, told), told, room).names.equals(List.of("Anna", "Carlo")), "not clear who is hurt: " + text);
        check(AskChoices.of(match("mio marito è caduto", told), told, room).names.equals(List.of("Anna")), "it is he");
        for (String text : List.of("cerca mia figlia, è caduto", "cercate mia figlia, è caduto", "avvisate mia figlia, è caduto", "avvisi mia figlia, è caduto", "voglio mia figlia, è caduto"))
            check(AskChoices.of(match(text, told), told, room).names.equals(List.of("Anna", "Carlo")), "whoever she wants told has a key: " + text);
        call("Chiama mio marito, Rosa non risponde", Kind.CALL_WHO, "Carlo|marito, Rosa|sorella", "Carlo|marito", "Rosa|sorella");
        call("Mia figlia, chiamala", Kind.CALL_WHO, "Anna|figlia", home);
        check(match("Mia figlia, chiamala, Anna non risponde", annas).choices.equals(List.of(2, 0, 1)), "asked for first, right before «chiamala»");
        check(match("Mio marito dice che è caduta la linea", couple).kind != Kind.HELP, "nobody fell");
        call("Passami mia figlia, mio marito non respira", Kind.HELP, "Anna|figlia", home);
        call("Chiama mio marito, non risponde", Kind.HELP, "Carlo|marito", home);
        for (String text : List.of("mi è caduto il bicchiere", "mi sono caduti gli occhiali", "si è rotta la radio", "c'è fuoco alla tele", "alla tele dicono che c'è un incendio",
                "è caduta la linea", "non c'è odore di gas", "mio figlio non risponde", "mio marito non risponde al telefono")) {
            check(match(text, two).kind != Kind.HELP, "no danger: " + text);
            // With anybody in it, they may be who fell: help.
            call(text + ", chiama Teresa e Anna", text.startsWith("mi ") ? Kind.HELP : Kind.CALL_WHO, text.contains("figlio") ? "Luca|figlio, Anna|figlia" : text.contains("marito") ? "Carlo|marito, Anna|figlia" : "Anna|figlia", home);
        }
        for (String text : List.of("mi sono caduti i piatti e mi sono tagliata", "mi sono caduti i piatti sui piedi", "mi sono caduti i ragazzi", "mi è caduta la pentola addosso",
                "con il bastone mi sono caduta", "mi sono caduto, il telefono", "con il deambulatore mi è caduto mio marito", "mio marito mi è caduto, il telefono, chiama mia figlia", "sono caduta nella neve",
                "sono caduta di nuovo", "ho preso la pastiglia ma ho un dolore al petto", "sto male dallo spavento", "mi sono caduti gli occhiali e mio marito"))
            check(match(text, two).kind == Kind.HELP, "dropped, and help: " + text);
        for (String text : List.of("mi sono caduti i piatti", "mi sono caduti per terra gli occhiali", "mi sono cadute le chiavi, grazie", "mi è caduto il bastone",
                "la linea è caduta", "stanotte è caduta la grandine", "non mi fa male niente", "chiama, mi sono caduti gli occhiali"))
            check(match(text, two).kind != Kind.HELP, "only dropped: " + text);
        // Anybody at all in it may be who fell, also whoever she talks to or wants called.
        for (String text : List.of("Mi sono caduti i piatti, chiama mia figlia", "Figlia, mi sono caduti i piatti", "Chiama Anna, mi sono cadute le chiavi", "La linea è caduta, chiama mia figlia"))
            call(text, text.startsWith("La linea") ? Kind.CALL_WHO : Kind.HELP, "Anna|figlia", home);
        for (String text : List.of("chiama, i bambini mi sono caduti, il telefono", "i nonni mi sono caduti, il telefono", "mi sono caduti gli occhiali, a lui", "mi sono caduti gli occhiali, lei"))
            check(match(text, two).kind == Kind.HELP, "somebody fell: " + text);
        call("Aiuto, torna a chiamare mia figlia", Kind.HELP, "Anna|figlia", home);
        for (String text : List.of("Aiuto, chiami mia figlia per chiamare", "Aiuto, voglio provare a chiamare mia figlia")) call(text, Kind.HELP, "Anna|figlia", home);
        for (String text : List.of("Aiutami per favore a chiamare mia figlia", "Ho bisogno di aiuto per chiamare mia figlia")) call(text, Kind.CALL_WHO, "Anna|figlia", home);
        for (String text : List.of("Aiutami a chiamare mia figlia", "Mi aiuti a chiamare mia figlia")) call(text, Kind.CALL, "Anna|figlia", home);
        for (String text : List.of("Aiutatemi a chiamare mia figlia", "Richiama mia figlia")) call(text, Kind.CALL_WHO, "Anna|figlia", home);
        check(match("Quando devo andare in ospedale?", two).kind == Kind.AGENDA && match("A che ora devo andare in ospedale domani?", two).kind == Kind.TIME, "a question about the hospital");
        // Lost, with a request: help. On its own: where she is.
        for (String text : List.of("mi sono persa", "dove mi trovo?")) {
            call(text + " Chiama mia figlia", Kind.HELP, "Anna|figlia", home);
            call(text, Kind.WHERE, "", home);
            call(text + " Non chiamare nessuno", Kind.WHERE, "", home);
            for (String more : List.of("sono caduta", "sto male", "aiuto")) call(text + " " + more, Kind.HELP, "", home);
        }
        // The same words on the television, or as a way of speaking.
        for (String[] both : new String[][]{{"Muoio dal ridere", "Muoio dal dolore"}, {"Mi sono tagliata i capelli", "Mi sono tagliata"}, {"Un colpo di fortuna", "Ho preso un colpo in testa"},
                {"Il fumo della sigaretta", "Esce fumo dalla cucina"}, {"In tv ci sono i ladri", "Ci sono i ladri"}, {"Alla tele c'è un incendio", "Alla tele c'è un film e in cucina c'è un incendio"}}) {
            check(match(both[0], two).kind != Kind.HELP, "no danger: " + both[0]);
            check(match(both[1], two).kind == Kind.HELP, "a danger: " + both[1]);
        }
        // She cannot see what it is dark for: the light, the time or what she wants read. Alone it is a danger.
        String[][] dark = {{"TORCH_ON", "Accendi la luce che non ci vedo più", "Accendi la torcia, che non vedo più niente", "Non ci vedo più, accendi la luce", "Dammi la torcia perché non ci vedo più"},
                {"TIME", "Che ore sono, che non ci vedo più", "Non vedo più bene, dimmi che ora è"}, {"MESSAGES", "Leggimi i messaggi, che non ci vedo più", "Non vedo più bene, mi leggi i messaggi"},
                {"MEDS", "Che pillola devo prendere, che non ci vedo più", "Leggimi la scatola delle medicine che non vedo più bene"}};
        for (String[] d : dark) for (int i = 1; i < d.length; i++) check(match(d[i], two).kind.name().equals(d[0]), d[i] + " -> " + match(d[i], two).kind);
        for (String text : List.of("Non ci vedo più", "Non vedo più niente", "È un'ora che non ci vedo più", "Ho acceso la luce e non vedo più niente", "Ho preso la pastiglia e non ci vedo più",
                "Non vedo più niente, dammi la mano", "Accendi la luce che non ci vedo più e sanguino", "Accendi la luce che non ci vedo più, sono caduta"))
            check(match(text, two).kind == Kind.HELP, "she cannot see: " + text);
        // A name that is also a cry for help.
        call("Chiama Soccorso", Kind.HELP, "Soccorso|vicino", "Anna|figlia", "Soccorso|vicino");
        call("Si è rotta la radio, chiama mio figlio", Kind.CALL_WHO, "Luca|figlio", "Anna|figlia", "Luca|figlio");
        call("Ho paura, non chiamare Anna", Kind.CALL_OFF, "", "Anna|figlia", "Luca|figlio");
        // Everyday ways.
        for (String ask : List.of("Dai, chiama", "Allora, chiama", "Scusa, chiama", "Sì, chiama", "Va bene, chiama", "Devo chiamare", "Posso parlare con",
                "Fammi parlare con", "È urgente, chiama")) call(ask + " mia figlia", Kind.CALL, "Anna|figlia", "Luca|figlio", "Anna|figlia");
        for (String after : List.of("è urgente", "se puoi", "dai")) call("Chiama Anna, " + after, Kind.CALL, "Anna", "Luca", "Anna");
        for (String ask : List.of("Fai il numero di", "Vorrei fare una chiamata a")) call(ask + " Anna", Kind.CALL, "Anna", "Luca", "Anna");
        call("Fai il numero della vicina", Kind.CALL, "Anna|vicina", "Luca", "Anna|vicina");
        for (String ask : List.of("Passami", "Mi chiami", "Puoi chiamarmi", "Per favore, passami")) {
            call(ask + " Anna", Kind.CALL_WHO, "Anna", "Luca", "Anna");
            call("Non chiamare Luca, " + ask + " Anna", Kind.CALL_WHO, "Anna", "Luca", "Anna");
            call("Sono caduta, " + ask + " Anna, che Luca non c'è", Kind.HELP, "Anna", "Luca", "Anna");
        }
        call("Non voglio fare una chiamata a Anna", Kind.CALL_OFF, "", "Luca", "Anna");
        check(match("Passami il sale", List.of(new Person(0, "Anna", "figlia"))).kind == Kind.UNKNOWN, "salt is nobody");
        for (String text : List.of("No, chiama Anna", "Chiama Anna domani", "Chiama Anna dopo", "Cara, chiama Anna", "Vado a chiamare Anna", "Non devo chiamare Anna",
                "Chiama Anna, che venga")) call(text, Kind.CALL_WHO, "Anna", "Luca", "Anna");
        // A call already made: no past form is a word of a request, and one guess that tells of it is enough to ask.
        List<Person> anna = List.of(new Person(0, "Luca", "figlio"), new Person(1, "Anna", "figlia"));
        for (String text : List.of("Chiamai mia figlia", "Chiamò mia figlia", "Ho già chiamato mia figlia", "Telefonò a mia figlia", "Telefonai a mia figlia",
                "Ho parlato con mia figlia")) {
            check(match(text, anna).kind != Kind.CALL, "a call already made: " + text);
            String now = text.contains("arl") ? "vorrei parlare con mia figlia" : text.contains("elefon") ? "telefona a mia figlia" : "chiama mia figlia";
            Match m = guess(List.of(now, text), anna);
            check(m.kind == Kind.CALL_WHO && m.choices.equals(List.of(1)), "guesses " + now + " / " + text + " -> " + m.kind);
            check(guess(List.of(text, now), anna).kind != Kind.CALL, "the other way round: " + text);
        }
        String[][] besides = {{"Mi chiami alle otto, che ore sono?", "TIME"}, {"Chiamò mio figlio, cosa ho domani?", "AGENDA"}, {"Ho parlato con mia figlia, pioverà domani?", "WEATHER"},
                {"Chi ha chiamato?", "MESSAGES"}, {"Chiamai mia figlia, che pillole devo prendere?", "MEDS"}, {"Mi chiami Anna, grazie", "CALL_WHO"},
                {"Buongiorno, mi chiami Anna", "CALL_WHO"}, {"Mia figlia, chiamala, che ora è?", "CALL_WHO"}, {"Chiamò Luca, chiama mia figlia, che ore sono?", "CALL_WHO"}};
        for (String[] b : besides) check(match(b[0], anna).kind.name().equals(b[1]), "besides the call: " + b[0] + " -> " + match(b[0], anna).kind);
        for (List<String> heard : List.of(List.of("Sono cadetta, chiami mia figlia", "Sono caduta, chiami mia figlia"), List.of("Chiama mia figlia", "Chiamò mia figlia", "Sono caduta, chiami mia figlia")))
            check(guess(heard, anna).kind == Kind.HELP, "a later guess is a cry: " + heard + " -> " + guess(heard, anna).kind);
        check(guess(List.of("Chiama mia figlia", "Chiama mio figlio"), anna).kind == Kind.CALL, "guesses without a past form");
        // «Si chiama» is a name, with or without somebody saved.
        check(!match("Si chiama Anna", List.of(new Person(0, "Anna", "figlia"))).kind.name().startsWith("CALL"), "a name again");
    }
    /** The same as in AskDangersSelfTest: what is help and what only looks like it. */
    private static void dangersReviewed() {
        String[] home = {"Carlo|marito", "Luca|figlio", "Anna|figlia"};
        List<Person> people = List.of(new Person(0, "Carlo", "marito"), new Person(1, "Luca", "figlio"), new Person(2, "Anna", "figlia"));
        // Her «no» is respected too: help dials nobody.
        for (List<String> heard : List.of(List.of("Sono cadetta, non chiamare nessuno", "Sono caduta, non chiamare nessuno"), List.of("Non chiamare Anna", "Che ore sono", "Soffoco, non chiamare Anna")))
            check(guess(heard, people).kind == Kind.HELP, "no call, and help: " + heard);
        check(guess(List.of("Non chiamare nessuno", "Non chiami nessuno"), people).kind == Kind.CALL_OFF, "no cry in any guess");
        // Only «parlare con» is a call.
        for (String text : List.of("Aiutami a parlare, passami mia figlia", "Aiutami a parlare, richiama mia figlia", "Passami mia figlia, aiutami a parlare")) call(text, Kind.HELP, "Anna|figlia", home);
        call("Aiutami a parlare con mia figlia", Kind.CALL, "Anna|figlia", home);
        // Since when she is ill, and when she goes.
        for (String text : List.of("Non mangio da domenica, devo andare in ospedale", "Sto così da lunedì, devo andare in ospedale", "Non urino da un'ora, devo andare in ospedale")) call(text, Kind.HELP, "", home);
        // All of a sudden, or with one eye.
        for (String text : List.of("All'improvviso non ci vedo più, accendi la luce", "Improvvisamente non vedo più niente, accendi la luce", "Di colpo non ci vedo, che ore sono?", "Non ci vedo più all'improvviso, accendi la luce",
                "Accendi la luce che tutto a un tratto non ci vedo", "Accendi la luce che non ci vedo più da un occhio", "Accendi la luce che non vedo più niente da un occhio", "Che pillola devo prendere, che non vedo più bene dall'occhio destro",
                "Non vedo più niente da un occhio, che pillola devo prendere?", "Da un occhio non ci vedo più, accendi la luce", "Non ci vedo da un occhio", "All'improvviso non vedo, che pillola devo prendere?")) call(text, Kind.HELP, "", home);
        // «Mi può aiutare» is a cry, but not when she says who will do it, and when.
        String[] not = {"Domani mi può aiutare mio nipote", "Mio nipote mi può aiutare domani", "Domani mio nipote mi può aiutare", "Mi può aiutare domani mio nipote", "Lunedì mi può aiutare Luca", "Stasera mi possono aiutare i vicini", "Domani può aiutarmi mio nipote",
                "Martedì devo andare in ospedale", "Da lunedì prossimo devo andare in ospedale", "Da che ora devo andare in ospedale?", "Da quando devo andare in ospedale?",
                "All'improvviso è andata via la luce, accendi la torcia che non ci vedo più", "Credo che qualcuno chiami alla porta", "Spero che venga qualcuno a pranzo", "Aspetto che venga qualcuno", "Non mi posso alzare presto domani", "Mi si appannano gli occhiali", "Costa centotredici euro", "Tirami fuori i vestiti"};
        for (String text : not) check(match(text, people).kind != Kind.HELP, "no danger: " + text);
        for (String text : List.of("Mi può aiutare?", "Mi può aiutare qualcuno?", "Mi può aiutare mio nipote", "Domani mi può aiutare mio nipote, ma sono caduta", "Domani mi può aiutare mio nipote, non riesco a muovermi",
                "Sto così da lunedì, mi può aiutare mio nipote?")) check(match(text, people).kind == Kind.HELP, "a plea: " + text);
        // «Chiamala» speaks of somebody, and she may be who fell.
        for (String text : List.of("Mi sono caduti gli occhiali, chiamala", "Chiamalo, mi è caduto il telefono", "Mi sono caduti gli occhiali, puoi chiamarla?")) call(text, Kind.HELP, "", home);
        call("Mi sono caduti gli occhiali, chiama", Kind.CALL_WHO, "", home);
        // Cries nobody had tried.
        for (String text : List.of("Non mi posso alzare", "Non mi posso più alzare", "Non mi riesco a muovere", "Mi si annebbia la vista", "Mi si è annebbiata la vista", "Mi si sta offuscando la vista", "Che venga qualcuno", "Che venga qualcuno, presto",
                "Che venga qualcuno ad aiutarmi", "Che venga qualcuno, chiama", "Sono sola e che venga qualcuno", "Mio marito si sta strozzando", "Il bambino si strozza", "Mi sto strozzando", "Mia moglie si è strozzata", "Mi si annebbia tutto", "Fatemi uscire di qui", "Tiratemi fuori di qui", "Tirami fuori da qui", "Chiama il centotredici", "Centoquindici", "Chiama il cento quindici")) {
            check(match(text, people).kind == Kind.HELP, "a cry: " + text);
            check(match(text + ", chiama mia figlia", people).kind == Kind.HELP, "a cry, with a request: " + text);
        }
    }
    private static Match guess(List<String> guesses, List<Person> people) {
        return match(bestGuess(guesses, people), guesses, people);
    }
    /** Same answer in any order of the list. */
    private static void call(String phrase, Kind kind, String who, String... saved) {
        if (kind == Kind.CALL) CALLED.add(new AskCallsSelfTest.Called(phrase, who, saved));
        List<String> order = new ArrayList<>(List.of(saved));
        List<String> expected = new ArrayList<>(List.of(who.split(", ")));
        Collections.sort(expected);
        for (int turn = 0; turn < 2; turn++) {
            List<Person> people = new ArrayList<>();
            for (String s : order) {
                String[] p = s.split("\\|");
                people.add(new Person(people.size(), p[0], p.length > 1 ? p[1] : "Famiglia"));
            }
            Match m = match(phrase, people);
            List<String> got = new ArrayList<>();
            for (int i : m.choices) got.add(order.get(i));
            Collections.sort(got);
            check(m.kind == kind && String.join(", ", got).equals(String.join(", ", expected)),
                    phrase + " with " + order + " -> " + m.kind + " " + got);
            Collections.reverse(order);
        }
    }
    public static void main(String[] args) {
        Language.select("it");
        check(ItalianReceipt.show("Botón «Musica» puesto en inicio").equals("Pulsante «Musica» aggiunto all’inizio"), "receipt");
        check(ItalianReceipt.show("No se pudo abrir Prova.").equals("Non posso aprire Prova."), "target label");
        check(ItalianReceipt.show("Test preservato").equals("Test preservato"), "unknown receipt");
        kind("Guida", Kind.CAPABILITIES);
        kind("Meteo", Kind.WEATHER);
        kind("Notizie", Kind.NEWS);
        kind("Che giorno è?", Kind.DATE);
        kind("Cosa posso chiederti?", Kind.CAPABILITIES);
        kind("Che ore sono?", Kind.TIME);
        kind("Che giorno e che ora è?", Kind.TIME_AND_DATE);
        kind("Buongiorno", Kind.SUMMARY);
        kind("Mi dici le medicine di oggi?", Kind.MEDS);
        kind("Chi mi ha chiamato?", Kind.MESSAGES);
        kind("Accendi la torcia", Kind.TORCH_ON);
        kind("Spegni la luce", Kind.TORCH_OFF);
        kind("Sono caduta", Kind.HELP);
        kind("Chiama il 112", Kind.HELP);
        kind("Dove mi trovo?", Kind.WHERE);
        kind("Ripeti", Kind.REPEAT);
        kind("Accendi la radio", Kind.RADIO);
        kind("Non chiamare", Kind.CALL_OFF);
        kind("Quanta batteria mi resta?", Kind.BATTERY);
        kind("Grazie!", Kind.THANKS);
        kind("Ciao", Kind.GREETING);
        kind("Chiama", Kind.CALL_WHO);
        check(match("Domani piove?", List.of()).tomorrow, "tomorrow");
        Match a = match("Che appuntamenti ho giovedì pomeriggio?", List.of());
        check(a.kind == Kind.AGENDA && a.weekday == 4 && a.part == PART_AFTERNOON, "weekday");
        check(match("Cosa ho dopodomani?", List.of()).dayAhead == 2, "day after tomorrow");
        List<Person> people = List.of(new Person(0, "Anna", "figlia"), new Person(1,"Maria", "figlia"));
        check(match("Chiama Maria", people).contactIndex == 1, "unique contact");
        check(match("Chiama mia figlia", people).kind == Kind.CALL_WHO, "ambiguous");
        check(match("Non chiamare Anna", people).kind != Kind.CALL, "negation");
        check(match("Mi sento male, chiama Anna",people).kind == Kind.HELP, "prioritize help");
        calls();
        callsReviewed();
        dangersReviewed();
        int[] any = AskCallsSelfTest.run(CALLED);
        checks += any[0];
        check(any[1] == 0, any[1] + " rules about any sentence are broken");
        int[] cries = AskCriesSelfTest.run();
        checks += cries[0];
        check(cries[1] == 0, cries[1] + " cries missed or ordinary sentences taken for one");
        int[] floor = AskFloorSelfTest.run();
        checks += floor[0];
        check(floor[1] == 0, "3.4.3 gave help and this version does not");
        check(AskSafetyRules.match("Non riesco ad alzarmi").serious, "fall");
        check(AskSafetyRules.match("Non posso alzare la tapparella") == null, "unrelated");
        check(AskSafetyRules.match("Chiama l’ambulanza").serious, "urgent");
        check(AskSafetyRules.match("Mi hanno chiesto il codice").kind.equals("estafa"), "safety");
        check(AskSafetyRules.match("Ho visto un’ambulanza") == null, "unrelated ambulance");
        check(AskSayings.spokenTime(0,0).equals("È mezzanotte."), "midnight");
        check(AskSayings.spokenTime(12,0).equals("È mezzogiorno."), "midday");
        check(AskSayings.spokenTime(1,30).contains("l’una e mezza"), "one");
        check(AskSayings.spokenTime(17,45).contains("le sei meno un quarto"), "quarter");
        LocalDate day = LocalDate.of(2026,12,14);
        check(AskSayings.spokenDate(day).contains("lunedì 14 dicembre"), "date");
        check(AskSayings.pills(List.of(new AskSayings.Pill(9,0,"Prova",false,false)),day.atTime(11,0)).contains("non ho ricevuto"), "no confirmation");
        check(AskSayings.notices(List.of(new AskSayings.Notice(true,"Anna","09:00",2,"")),1).contains("chiamate perse"), "missed");
        check(AskSayings.capabilities("").contains("pulsante verde"), "capabilities");
        check(AskForecast.spoken(new AskForecast.Day(3,10,"nubes y claros","por la tarde",false,false,8,"nieve"), false,"").contains("nel pomeriggio"), "forecast");
        check(AskRss.spoken(List.of("Prova"), "Test").startsWith("Le notizie di Test"), "headlines");
        check(AskRss.spoken(List.of(), "").contains("Riprova"), "offline");
        check(WebRules.searchUrl("prova").contains("kl=it-it"), "web locale");
        ZonedDateTime now = day.atTime(9,15).atZone(ZoneId.of("Europe/Rome"));
        check(EventSayings.cardKicker(day.plusDays(1), LocalTime.NOON, now).equals("DOMANI 12:00"), "agenda");
        check(EventSayings.arrival(EventRules.Kind.DAY_BEFORE, "Prova", "Roma", day.plusDays(1),
                LocalTime.of(9,0),now).contains("domani, martedì, alle nove"), "spoken agenda");
        check(EventSayings.said("14/12/2026").contains("dicembre"), "spoken date");
        check(EventSayings.timeLeft(90).contains("un’ora e mezza"), "relative time");
        for (int h = 0; h < 24; h++) for (int m = 0; m < 60; m++) {
            Calendar c = new GregorianCalendar(2026,11,14,h,m);
            check(SpokenTime.timeSentence(c).equals(AskSayings.spokenTime(h,m)), "clock " + h + "/" + m);
        }
        for (String code : new String[]{"es", "de", "fr", ""}) {
            Language.select(code);
            kind("¿Qué día es hoy?", Kind.DATE);
            check(AskSayings.spokenTime(12,0).startsWith("Son las doce"), "Spanish default");
            check(WebRules.searchUrl("pregunta").contains("kl=es-es"), "Spanish search");
        }
        System.out.println(checks + " checks, 0 failed");
    }
}
