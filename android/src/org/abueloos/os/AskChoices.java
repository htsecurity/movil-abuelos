package org.abueloos.os;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * From who was understood to what the screen does about a call: count down, ask with a key for each one
 * who fits, or offer help; and those keys: who, which words, how small and how high. Pure Java: AskBrain only
 * turns {@link #say} into the sentence and the positions into contacts, and AskScreen draws {@link #rows}.
 */
final class AskChoices {
    private static final int KEYS = 2;
    /** The smallest text of a name that needs two lines of a whole row: any bigger and the longest ones are cut. */
    static final float ROW_FLOOR_SP = 13f;
    /** The smallest text of a key of half a row. A name that needs less is not there: VER TODOS has them all, big. */
    static final float HALF_FLOOR_SP = 18f;
    /** Under this usable height the rows are low, or the answer has no room. */
    private static final int LOW_SCREEN_DP = 620;
    private static final int LOW_ROW_DP = 66;

    enum Step { SAY, COUNTDOWN, ASK, HELP }

    enum Say { CALLING, NO_CONTACTS, OFF, LIST, ONE, TWO, MANY, HELP, HELP_NAMED, HELP_TWO }

    /** The screen the keys go on. */
    interface Room {
        boolean low();

        /** One line of this size, whole, in a key of half a row. */
        boolean fitsHalf(String line, float sp);
    }

    /** A key with somebody on it. */
    static final class Face {
        /** Whom it calls: a position in {@link #shown}. */
        final int who;
        /** «ROSA LÓPEZ», never cut: the only word that may take its place are its own two lines. */
        final String name;
        /** Spoken with the name, always. */
        final String relation;
        /** Under the name when it fits on one line. */
        final String below;
        /** Half a row, or a name too long for one line. */
        final String[] lines;

        private Face(int who, String name, boolean shared, String relation, boolean low) {
            this.who = who;
            this.name = name;
            this.relation = relation;
            this.below = below(shared, relation, low);
            this.lines = twoLines(name, shared, relation, low);
        }

        private boolean fits(Room room) {
            return room.fitsHalf(lines[0], HALF_FLOOR_SP) && room.fitsHalf(lines[1], HALF_FLOOR_SP);
        }
    }

    final Step step;
    final Say say;
    /** Up to two people, the first of the match: who the countdown is for, or a key for each. */
    final List<Integer> shown;
    /** Those people as the sentence says them. */
    final List<String> names;
    /** A key that opens LLAMAR, where everybody is: unless the two on screen are all there is to choose from. */
    final boolean listKey;
    /** When it asks, the keys with somebody on them, row by row: one, or two of half a row. Also two people of help, over 112. */
    final List<List<Face>> rows;

    private AskChoices(Step step, Say say, List<Integer> candidates, boolean listKey, List<AskIntents.Person> people) {
        this(step, say, candidates, listKey, people, Collections.emptyList());
    }

    private AskChoices(Step step, Say say, List<Integer> candidates, boolean listKey, List<AskIntents.Person> people,
            List<List<Face>> rows) {
        this.step = step;
        this.say = say;
        this.shown = Collections.unmodifiableList(
                new ArrayList<>(candidates.subList(0, Math.min(KEYS, candidates.size()))));
        this.listKey = listKey;
        this.rows = rows;
        List<String> said = new ArrayList<>();
        for (int i = 0; i < shown.size(); i++) said.add(spokenName(people, i));
        this.names = Collections.unmodifiableList(said);
    }

    /** @param m a CALL, CALL_WHO, CALL_OFF or HELP about these same people */
    static AskChoices of(AskIntents.Match m, List<AskIntents.Person> people, Room room) {
        List<Integer> fit = m.choices;
        switch (m.kind) {
            case CALL:
                return new AskChoices(Step.COUNTDOWN, Say.CALLING, fit, false, people);
            case CALL_WHO:
                if (people.isEmpty()) return new AskChoices(Step.SAY, Say.NO_CONTACTS, fit, false, people);
                return ask(fit, people, room);
            case HELP:
                if (people.isEmpty()) return new AskChoices(Step.HELP, Say.HELP, fit, false, people);
                // Whoever she named (the first of them), or contact 1, if she did not refuse it: the other key is 112.
                int first = 0;
                while (m.refused.contains(first) && first + 1 < people.size()) first++;
                if (m.refused.contains(first)) first = 0;
                return m.two ? helpWithTwo(m, people, room) : new AskChoices(Step.HELP, Say.HELP_NAMED, Arrays.asList(fit.isEmpty() ? first : fit.get(0)), false, people);
            default:
                return new AskChoices(Step.SAY, Say.OFF, Collections.emptyList(), false, people);
        }
    }

    /** Whoever she named and one more share a row, over 112. Only whoever she named when both names do not fit. */
    private static AskChoices helpWithTwo(AskIntents.Match m, List<AskIntents.Person> people, Room room) {
        List<Integer> both = new ArrayList<>(m.choices);
        for (int i = 0; i < people.size() && both.size() < KEYS; i++) if (!both.contains(i) && !m.refused.contains(i)) both.add(i);
        List<Face> faces = new ArrayList<>();
        if (both.size() < KEYS || !faces(both, true, people, room, faces)) return new AskChoices(Step.HELP, Say.HELP_NAMED, both.subList(0, 1), false, people);
        return new AskChoices(Step.HELP, Say.HELP_TWO, both, false, people, Collections.singletonList(faces));
    }

    /** A row for each one; with more than two people, two share a row, because VER TODOS needs the other. */
    private static AskChoices ask(List<Integer> fit, List<AskIntents.Person> people, Room room) {
        boolean half = fit.size() > KEYS;
        List<Face> faces = new ArrayList<>();
        if (fit.isEmpty() || !faces(fit, half, people, room, faces)) {
            return new AskChoices(Step.ASK, Say.LIST, Collections.emptyList(), true, people);
        }
        List<List<Face>> rows = new ArrayList<>();
        if (half) rows.add(faces);
        else for (Face f : faces) rows.add(Collections.singletonList(f));
        Say say = half ? Say.MANY : fit.size() == 1 ? Say.ONE : Say.TWO;
        return new AskChoices(Step.ASK, say, fit, fit.size() != KEYS, people, rows);
    }

    /** Adds the keys of the first two. False when they share a row and do not fit there, or do not say who each one is. */
    private static boolean faces(List<Integer> fit, boolean half, List<AskIntents.Person> people, Room room, List<Face> faces) {
        boolean told = true;
        for (int i = 0; i < Math.min(KEYS, fit.size()); i++) {
            AskIntents.Person who = people.get(fit.get(i));
            // Anybody who fits, with a key or without: «ROSA» alone may be the other Rosa.
            List<Integer> alike = new ArrayList<>(fit);
            alike.removeIf(p -> people.get(p) == who || !isSame(who.name, people.get(p).name));
            told &= isTold(who, alike, fit.subList(0, Math.min(KEYS, fit.size())), people);
            String relation = relation(who.relation);
            if (half) relation = relation.toUpperCase(Language.locale());
            // «VECINA DEL TERCERO» does not fit in half a row: spoken, but not on the key unless it is needed.
            boolean low = room.low() || (half && !room.fitsHalf(relation, HALF_FLOOR_SP));
            faces.add(new Face(i, upper(who.name), !alike.isEmpty(), relation, low));
        }
        return !half || (told && faces.stream().allMatch(f -> f.fits(room)));
    }

    /** Among people of the same name, the relation says who a key is for; without one, only next to the key of the other. */
    private static boolean isTold(AskIntents.Person who, List<Integer> alike, List<Integer> onKeys, List<AskIntents.Person> people) {
        String relation = relation(who.relation);
        if (relation.isEmpty() && !onKeys.containsAll(alike)) return false;
        return alike.stream().noneMatch(p -> relation(people.get(p).relation).equalsIgnoreCase(relation));
    }

    /** The name on a key of half a row, at most: both lines keep {@link #HALF_FLOOR_SP} in the height of a low row too. */
    static float halfLabelSp(boolean low) {
        return low ? 22f : 26f;
    }

    static boolean isLow(int usableHeightDp) {
        return usableHeightDp < LOW_SCREEN_DP;
    }

    /** Every row on this screen, whatever is on it: TOCA Y HABLA is above them and must never move under her finger. */
    static int rowDp(int usableHeightDp, int keyDp) {
        return isLow(usableHeightDp) ? LOW_ROW_DP : keyDp;
    }

    /** «María» and «MARIA»: she hears and reads the same. */
    private static boolean isSame(String name, String other) {
        return AskIntents.words(name).equals(AskIntents.words(other));
    }

    private static String upper(String name) {
        return name.trim().toUpperCase(new Locale("es", "ES"));
    }

    /** «Rosa», or «Rosa, vecina» when both are called Rosa. */
    private String spokenName(List<AskIntents.Person> people, int i) {
        AskIntents.Person who = people.get(shown.get(i));
        String name = who.name.trim();
        String relation = relation(who.relation);
        boolean same = shown.size() == 2 && isSame(name, people.get(shown.get(1 - i)).name);
        return same && !relation.isEmpty() ? name + ", " + relation.toLowerCase(Language.locale()) : name;
    }

    /** The relation as the family wrote it, or "" when it is only the default («Familia») and says nothing. */
    static String relation(String written) {
        String r = written == null ? "" : written.trim();
        String plain = r.toLowerCase(Locale.ROOT);
        return plain.equals("familia") || plain.equals("famiglia") ? "" : r;
    }

    /**
     * The relation under a name. A low row (short screens) keeps the name big instead, unless somebody
     * else who fits is called the same and only the relation tells them apart.
     */
    static String below(boolean shared, String relation, boolean low) {
        return low && !shared ? "" : relation;
    }

    /**
     * A name for a key where it does not fit on one line: «MARÍA DEL CARMEN» over «RODRÍGUEZ», cut where
     * the longest line is shortest. Never a cut name: two people must not end up with the same key.
     */
    static String[] twoLines(String name, boolean shared, String relation, boolean low) {
        String n = name.trim();
        int cut = -1;
        for (int i = n.indexOf(' '); i >= 0; i = n.indexOf(' ', i + 1)) {
            if (cut < 0 || Math.max(i, n.length() - i - 1) <= Math.max(cut, n.length() - cut - 1)) cut = i;
        }
        if (cut < 0 || shared) return new String[]{n, below(shared, relation, low)};
        return new String[]{n.substring(0, cut).trim(), n.substring(cut + 1).trim()};
    }
}
