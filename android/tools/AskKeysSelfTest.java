package org.abueloos.os;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** From who was understood to the keys of the question (AskChoices), measured with the app's own font. AskSelfTest runs it. */
final class AskKeysSelfTest {
    private AskKeysSelfTest() {}

    private static int checks;
    private static int failures;

    /** Returns {checks, failures}. */
    static int[] run() {
        // From what she says to what the screen shows. Luis and Ana come first in the list: offering «the first two» is the fault of issue 21.
        String[] saved = {"Luis|hijo", "Ana|nieta", "Carmen|hija", "Rosa López|vecina", "Rosa|hija", "Rosa Gil"};
        screen("llama a Carmen", "COUNTDOWN CALLING Carmen", saved);
        screen("llama a mi hija", "ASK TWO Carmen/Rosa", saved);
        screen("llama a Karmen", "ASK ONE Carmen +list", saved);
        screen("no sé llamar a Carmen", "ASK ONE Carmen +list", saved);
        screen("llama a Rosa la del quinto", "ASK MANY Rosa López/Rosa +list", saved);
        screen("llama a Pilar", "ASK LIST  +list", saved);
        screen("llama", "ASK LIST  +list", saved);
        screen("no llames a Carmen", "SAY OFF ", saved);
        screen("llama a Carmen", "SAY NO_CONTACTS ");
        screen("me he caído", "HELP HELP_NAMED Luis", saved);
        screen("me he caído, llama a mi hija", "HELP HELP_NAMED Carmen", saved);
        screen("me he caído y no sé llamar a Rosa Gil", "HELP HELP_NAMED Rosa Gil", saved);
        screen("me he caído", "HELP HELP ");
        // Not clear who is hurt: whoever she named and one more share a row, over 112. If they do not fit, only whoever she named.
        screen("avisa a mi nieta, se ha caído", "HELP HELP_TWO Ana/Luis", saved);
        face("avisa a mi nieta, se ha caído", false, "HELP_TWO 1 ANA/NIETA + 0 LUIS/HIJO", saved);
        face("avisa a mi nieta, se ha caído", true, "HELP_TWO 1 ANA/ + 0 LUIS/", saved);
        face("avisa a mi nieta, se me ha dormido el brazo", false, "HELP_NAMED", saved);
        screen("avisa a mi hija, se ha caído", "HELP HELP_NAMED María del Carmen Rodríguez", "Luis|hijo", "María del Carmen Rodríguez|hija");
        screen("avisa a Rosa, se ha caído", "HELP HELP_TWO Rosa, vecina/Rosa, hija", "Luis|hijo", "Rosa|Vecina", "Rosa|Hija");
        screen("llama a Rosa", "ASK TWO Rosa, vecina/Rosa, hija", "Luis|hijo", "Rosa|Vecina", "Rosa|Hija");
        screen("llama a Rosa", "ASK TWO Rosa/Rosa, hija", "Luis|hijo", "Rosa", "Rosa|Hija");
        eq("one name", "ROSA/", lines("ROSA", "LUZ", "", false));
        eq("name and relation", "ROSA/HIJA", lines("ROSA", "LUZ", "HIJA", false));
        eq("two names", "MARÍA/CARMEN", lines("MARÍA CARMEN", "LUZ", "", false));
        eq("the name before the relation", "MARÍA/CARMEN", lines("MARÍA CARMEN", "LUZ", "HIJA", false));
        eq("three words", "MARÍA DEL/CARMEN", lines("MARÍA DEL CARMEN", "LUZ", "", false));
        eq("the surname below", "MARÍA DEL CARMEN/RODRÍGUEZ", lines("MARÍA DEL CARMEN RODRÍGUEZ", "LUZ", "HIJA", false));
        eq("two surnames below", "JOSÉ ANTONIO/FERNÁNDEZ GIL", lines("JOSÉ ANTONIO FERNÁNDEZ GIL", "LUZ", "", false));
        eq("the same name twice: the relation", "ANA GIL/HIJA", lines("ANA GIL", "ANA GIL", "HIJA", false));
        // A low row has no room for a line that is not needed to tell them apart.
        eq("low row, other names", "ROSA/", lines("ROSA", "LUZ", "HIJA", true));
        eq("low row, the same name", "ROSA/HIJA", lines("ROSA", "ROSA", "HIJA", true));
        keys();
        eq("a relation that says something", "hija", AskChoices.relation(" hija "));
        eq("the default says nothing", "", AskChoices.relation("Familia"));
        return new int[]{checks, failures};
    }

    /** The step, the sentence, the names in it and on the keys, and the list key. */
    private static void screen(String text, String expected, String... saved) {
        List<AskIntents.Person> people = AskWhoSelfTest.people(saved);
        AskChoices c = AskChoices.of(AskIntents.match(text, people), people, new Phone(false));
        eq("«" + text + "» on the screen", expected,
                c.step + " " + c.say + " " + String.join("/", c.names) + (c.listKey ? " +list" : ""));
        List<String> keys = new ArrayList<>();
        for (int i : c.shown) keys.add(people.get(i).name);
        List<String> said = new ArrayList<>();
        for (String n : c.names) said.add(n.split(",")[0]);
        eq("«" + text + "»: a key for each name said", said, keys);
    }

    private static String lines(String name, String other, String relation, boolean low) {
        return String.join("/", AskChoices.twoLines(name, name.equals(other), relation, low));
    }

    /** A 360 dp wide phone, with the app's own font: half a row leaves 136.8 dp to each line (Key.textWidthPx). */
    private static final class Phone implements AskChoices.Room {
        private static final double HALF_DP = 136.8;
        private static final java.awt.font.FontRenderContext EXACT = new java.awt.font.FontRenderContext(null, true, true);
        private static final java.awt.Font FONT = font();
        private final boolean low;

        Phone(boolean low) {
            this.low = low;
        }

        private static java.awt.Font font() {
            try {
                return java.awt.Font.createFont(java.awt.Font.TRUETYPE_FONT, new java.io.File("res/font/atkinson_next_800.ttf"));
            } catch (java.awt.FontFormatException | java.io.IOException e) {
                throw new IllegalStateException("the app's font", e);
            }
        }

        static double wide(String line, float sp) {
            return line.isEmpty() ? 0 : FONT.deriveFont(sp).getStringBounds(line, EXACT).getWidth();
        }

        @Override
        public boolean low() {
            return low;
        }

        @Override
        public boolean fitsHalf(String line, float sp) {
            return wide(line, sp) <= HALF_DP;
        }
    }

    /** The keys of «¿a quién llamo?», row by row. */
    private static void keys() {
        String[] rosas = {"Rosa López|vecina", "Rosa|hija", "Rosa Gil"};
        face("llama a mi nieta", false, "TWO 0 ANA/nieta; 1 EVA/nieta", "Ana|nieta", "Eva|nieta");
        face("llama a mi nieta", true, "TWO 0 ANA/; 1 EVA/", "Ana|nieta", "Eva|nieta");
        face("llama a Karmen", false, "ONE 0 CARMEN/hija", "Carmen|hija", "Luis");
        face("llama a Rosa la del quinto", false, "MANY 0 ROSA/LÓPEZ + 1 ROSA/HIJA", rosas);
        face("llama a Rosa la del quinto", true, "MANY 0 ROSA/LÓPEZ + 1 ROSA/", rosas);
        // The same name: what tells them apart is there, on any screen.
        String[] same = {"Rosa|vecina", "ROSA|hija", "Rosa Gil"};
        face("llama a Rosa la del quinto", true, "MANY 0 ROSA/VECINA + 1 ROSA/HIJA", same);
        face("llama a María", true, "TWO 0 MARÍA/hija; 1 MARIA/vecina", "María|hija", "Maria|vecina");
        // Three or more and a name that would be small, or a relation that is needed and would be: VER TODOS alone.
        face("llama a mi hija", false, "LIST", "María del Carmen Rodríguez|hija", "Ana|hija", "Eva|hija");
        face("llama a mi hija", false, "LIST", "Ana|hija", "María del Carmen Gómez|hija", "Eva|hija");
        face("llama a mi vecina", false, "LIST", "Ana|vecina del tercero", "Ana|vecina del cuarto", "Eva|vecina");
        face("llama a mi vecina", false, "MANY 0 ANA/ + 1 EVA/VECINA", "Ana|vecina del tercero", "Eva|vecina", "Luz|vecina");
        // The other Rosa has no key: this one still says which she is, or VER TODOS alone.
        String[] third = {"Rosa|vecina del tercero", "Carmen|hija", "Rosa|hija"};
        face("llama a Rosa o a Carmen", false, "LIST", third);
        face("llama a Rosa o a Carmen", true, "LIST", third);
        face("llama a Rosa o a Carmen", true, "MANY 0 ROSA/VECINA + 1 CARMEN/", "Rosa|vecina", "Carmen|hija", "Rosa|hija");
        face("llama a Rosa o a Carmen", false, "LIST", "Rosa", "Carmen|hija", "Rosa|hija");
        face("llama a Rosa o a Carmen", false, "LIST", "Rosa|hija", "Carmen|hija", "Rosa|hija");
        // Whoever she asks for has a key, and not only those she talks about.
        String[] luises = {"Luis|hijo", "Luis|nieto", "Mercedes|hija"};
        for (String text : ("llama a mi hija que Luis no contesta|Luis no contesta, llama a mi hija|no me llama Luis, llama a mi hija|"
                + "llamé a Luis y no contesta, llama a mi hija|ya llame a Luis y no contesta, llama a mi hija|quiero llamar, por favor, a mi hija, que Luis no contesta|"
                + "no llames a Pilar, llama a mi hija, que Luis no contesta").split("\\|")) {
            face(text, false, "MANY 2 MERCEDES/HIJA + 0 LUIS/HIJO", luises);
        }
        // She pauses and says no «que»: only whoever is said first is the one she asks for. «A mi hija, llámala» asks for her too.
        for (String text : ("llama a mi hija, Luis no contesta|quiero hablar con mi hija, Luis no contesta|necesito que llames a mi hija, Luis está malo|"
                + "a mi hija llámala, que Luis no contesta|a mi hija, por favor, llámala, Luis no contesta|Luis no contesta, a mi hija llámala|llamó Luis, llámala a mi hija").split("\\|")) {
            face(text, false, "MANY 2 MERCEDES/HIJA + 0 LUIS/HIJO", luises);
        }
        face("llama a Pilar o a mi hija, Luis no contesta", false, "MANY 2 MERCEDES/HIJA + 3 PILAR/", "Luis|hijo", "Luis|nieto", "Mercedes|hija", "Pilar");
        face("llama a mi hija, los nietos no contestan", false, "MANY 2 MERCEDES/HIJA + 0 PABLO/NIETO", "Pablo|nieto", "Lucía|nieta", "Mercedes|hija");
        face("llama a mi hija o a Pilar, que Luis no contesta", false, "MANY 2 MERCEDES/HIJA + 3 PILAR/", "Luis|hijo", "Luis|nieto", "Mercedes|hija", "Pilar");
        face("quiero hablar con mi hija o con Pilar, que Luis no contesta", false, "MANY 2 MERCEDES/HIJA + 3 PILAR/", "Luis|hijo", "Luis|nieto", "Mercedes|hija", "Pilar");
        face("llama a mi hija que han venido los nietos", false, "MANY 2 MERCEDES/HIJA + 0 PABLO/NIETO", "Pablo|nieto", "Lucía|nieta", "Mercedes|hija");
        // The same next to 112.
        for (String text : ("me he caído, llamó Luis, llámala a mi hija|me he caído, a mi hija llámala, que Luis no contesta|me he caído, llama a mi hija, Luis no contesta|"
                + "me he caído, quiero hablar con mi hija, Luis no contesta").split("\\|")) {
            screen(text, "HELP HELP_NAMED Mercedes", luises);
        }
        // Whoever is not on a key needs no room.
        face("llama a mi hija", false, "MANY 0 ANA/HIJA + 1 EVA/HIJA", "Ana|hija", "Eva|hija", "María del Carmen Rodríguez|hija");
        // One or two people have a whole row each: long names stay.
        face("llama a mi hija", false, "TWO 0 MARÍA DEL CARMEN/RODRÍGUEZ; 1 ANA/hija", "María del Carmen Rodríguez|hija", "Ana|hija");
        anyKeys();
        // Two lines, one over the other, in the 48 dp that a low key leaves them; 22 is the second line (Key.SUBLABEL_SP).
        java.awt.font.LineMetrics m = Phone.FONT.deriveFont(1f).getLineMetrics("ÁG", Phone.EXACT);
        double share = 48 / ((m.getAscent() + m.getDescent()) * (AskChoices.halfLabelSp(true) + 22));
        check("a low key keeps 18 sp: " + 22 * share, Math.min(22, AskChoices.halfLabelSp(true)) * share >= AskChoices.HALF_FLOOR_SP);
        check("never under 18 sp in half a row", AskChoices.HALF_FLOOR_SP >= 18f);
        // One height for each screen, whatever is on the row: nothing about people or keys goes in.
        eq("a short screen", 66, AskChoices.rowDp(619, 96));
        eq("any other", "96 88", AskChoices.rowDp(620, 96) + " " + AskChoices.rowDp(800, 88));
        check("low goes with the height", AskChoices.isLow(619) && !AskChoices.isLow(620));
    }

    /** The sentence and each key: whom it calls, its two lines; «;» between rows, «+» inside one. */
    private static void face(String text, boolean low, String expected, String... saved) {
        List<AskIntents.Person> people = AskWhoSelfTest.people(saved);
        AskChoices c = AskChoices.of(AskIntents.match(text, people), people, new Phone(low));
        List<String> rows = new ArrayList<>();
        for (List<AskChoices.Face> row : c.rows) {
            List<String> keys = new ArrayList<>();
            for (AskChoices.Face f : row) keys.add(c.shown.get(f.who) + " " + String.join("/", f.lines));
            rows.add(String.join(" + ", keys));
        }
        eq("the keys of «" + text + "» with " + Arrays.asList(saved), expected, (c.say + " " + String.join("; ", rows)).trim());
    }

    /** Any family and anybody understood: each key is of one of them, a different one, and says who. */
    private static void anyKeys() {
        String[] names = {"Rosa", "rosa", "María", "Maria", "Ana Gil", "Luis", "María del Carmen Rodríguez", "José Antonio", "Encarnación",
                "Pepe (Bilbao)", "Mujer Paco"};
        String[] relations = {"Familia", "hija", "Vecina", "vecina del tercero", "", "Hijos"};
        java.util.Random random = new java.util.Random(7);
        List<String> wrong = new ArrayList<>();
        for (int n = 0; n < 20_000; n++) {
            List<AskIntents.Person> people = new ArrayList<>();
            for (int i = random.nextInt(6); i >= 0; i--) {
                people.add(new AskIntents.Person(people.size(), names[random.nextInt(names.length)], relations[random.nextInt(relations.length)]));
            }
            List<Integer> fit = new ArrayList<>();
            for (int i = 0; i < people.size(); i++) if (random.nextBoolean()) fit.add(i);
            Phone phone = new Phone(random.nextBoolean());
            AskChoices c = AskChoices.of(new AskIntents.Match(AskIntents.Kind.CALL_WHO, fit), people, phone);
            String why = wrongKeys(c, fit, people);
            if (!why.isEmpty()) wrong.add(why + " " + fit);
        }
        check("keys that say or call somebody else: " + wrong.subList(0, Math.min(5, wrong.size())), wrong.isEmpty());
    }

    private static String wrongKeys(AskChoices c, List<Integer> fit, List<AskIntents.Person> people) {
        List<AskChoices.Face> keys = new ArrayList<>();
        for (List<AskChoices.Face> row : c.rows) keys.addAll(row);
        if (c.rows.size() + (c.listKey ? 1 : 0) > 2) return "more than two rows";
        if (!c.listKey && keys.size() < fit.size()) return "somebody has no key";
        if (keys.size() != c.shown.size() || (keys.isEmpty() && c.say != AskChoices.Say.LIST)) return "a sentence without its keys";
        java.util.Set<Integer> called = new java.util.HashSet<>();
        for (AskChoices.Face f : keys) {
            AskIntents.Person p = people.get(c.shown.get(f.who));
            called.add(c.shown.get(f.who));
            if (!fit.contains(p.index)) return "nobody understood " + p.name;
            if (!f.name.equals(p.name.toUpperCase(java.util.Locale.ROOT))) return f.name + " calls " + p.name;
            if (!f.relation.equalsIgnoreCase(AskChoices.relation(p.relation))) return f.relation + " is " + p.relation;
            boolean second = !f.lines[1].isEmpty() && !f.lines[1].equals(f.relation);
            if (!f.name.equals(second ? f.lines[0] + " " + f.lines[1] : f.lines[0])) return "a cut name " + f.lines[0];
            if (!f.below.isEmpty() && !f.below.equals(f.relation)) return f.below + " under " + f.name;
            for (String line : f.lines) {
                if (c.rows.size() == 1 && keys.size() == 2 && Phone.wide(line, 18f) > Phone.HALF_DP) return "small " + line;
            }
        }
        if (called.size() < keys.size()) return "the same person twice";
        for (AskChoices.Face f : c.rows.size() == 1 && keys.size() == 2 ? keys : new ArrayList<AskChoices.Face>()) {
            for (int i : fit) { // also those without a key
                AskIntents.Person o = people.get(i);
                if (c.shown.contains(i) || !AskIntents.normalize(o.name).equals(AskIntents.normalize(f.name))) continue;
                if (f.relation.isEmpty() || !f.lines[1].equals(f.relation) || f.relation.equalsIgnoreCase(o.relation)) return "may be the other " + f.name;
            }
        }
        if (keys.size() < 2) return "";
        AskChoices.Face a = keys.get(0);
        AskChoices.Face b = keys.get(1);
        boolean same = AskIntents.normalize(a.name).equals(AskIntents.normalize(b.name)) && !a.relation.equalsIgnoreCase(b.relation);
        boolean told = !a.below.equalsIgnoreCase(b.below) && !a.lines[1].equalsIgnoreCase(b.lines[1]);
        return same && !told ? "two alike: " + a.name : "";
    }

    private static void eq(String name, Object expected, Object got) {
        check(name + " (expected «" + expected + "», got «" + got + "»)", expected.equals(got));
    }

    private static void check(String name, boolean ok) {
        checks++;
        if (ok) return;
        failures++;
        System.out.println("FAIL " + name);
    }
}
