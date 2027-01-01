package org.abueloos.os;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Cries for help and ordinary sentences, one in each line of tools/ask_cries, in both languages. A cry that is missed is
 * the worst fault; an ordinary sentence taken for one costs a tap. AskSelfTest and ItalianSelfTest run it.
 *
 * Not in the lists, and taken for help on purpose: «hoy no me he caído» and «no han entrado ladrones» (without its comma it may
 * be «no, me he caído»), «se me ha caído la sopa» (it may be hot), what is long over («se rompió el brazo, ya está bien») and
 * whatever has a word of the floor (AskFloorSelfTest) and is not one of the few whole sentences let off: «he visto una
 * ambulancia», «hoy me duele menos», «me ahogo en un vaso de agua», «la Bolsa ha caído», «non sono caduta».
 */
final class AskCriesSelfTest {
    private static final List<AskIntents.Person> PEOPLE = Arrays.asList(new AskIntents.Person(0, "Luis", Language.pick("hijo", "figlio")),
            new AskIntents.Person(1, "Carmen", Language.pick("hija", "figlia")), new AskIntents.Person(2, "Paco", Language.pick("marido", "marito")));

    private AskCriesSelfTest() {}

    /** Every sentence, in the language now selected. Returns {checks, failures}. */
    static int[] run() {
        List<String> wrong = new ArrayList<>();
        int checks = 0;
        String request = Language.pick("llama a mi hija", "chiama mia figlia");
        for (String text : lines("help")) {
            String plain = text.replaceAll("[¿?¡!.]", "");
            for (String said : new String[]{text, plain.toUpperCase(java.util.Locale.ROOT), plain + ", " + request, request + ", " + Language.pick("que ", "") + plain}) {
                checks++;
                if (!isHelp(said)) wrong.add("missed: " + said);
            }
        }
        for (String text : lines("plain")) {
            checks++;
            if (isHelp(text)) wrong.add("no danger: " + text);
        }
        for (String w : wrong) System.out.println("FAIL " + w);
        return new int[]{checks, wrong.size()};
    }

    private static boolean isHelp(String said) {
        return AskIntents.match(said, PEOPLE).kind == AskIntents.Kind.HELP;
    }

    static List<String> lines(String kind) {
        try {
            return Files.readAllLines(Paths.get("tools/ask_cries/" + kind + Language.pick("_es", "_it") + ".txt"));
        } catch (IOException e) {
            throw new IllegalStateException("the sentences of " + kind, e);
        }
    }
}
