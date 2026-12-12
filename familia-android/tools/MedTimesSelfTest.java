package org.abueloos.familia;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * JVM self-test of MedTimes: one medicine at several times. Normalized and sorted times, repeats,
 * the 6-time (per medicine) and fasting limits, the 2-hour gap between doses, «Añadir otra hora»
 * suggestions, same-dose clashes (new rows, an edited row, a copy) and the Spanish texts. Same vectors as ios/Tests/MedTimesTests.swift.
 *
 *   bash familia-android/tools/med_times_selftest.sh
 *
 * Exit code 0 = every check passed.
 */
public final class MedTimesSelfTest {
    private MedTimesSelfTest() {}

    private static int failures;

    public static void main(String[] args) {
        times();
        limits();
        suggestions();
        gaps();
        clashes();
        problems();
        limitPerMedicine();
        edits();
        texts();
        System.out.println(failures == 0 ? "ALL OK" : failures + " FAILED");
        System.exit(failures == 0 ? 0 : 1);
    }

    private static List<MedTimes.Row> sample() {
        return Arrays.asList(
                new MedTimes.Row("a", "Sintrom", "09:00"),
                new MedTimes.Row("b", "  sintrom ", "21:00"),
                new MedTimes.Row("c", "Pastilla de la tensión", "14:00"),
                new MedTimes.Row("d", "Pastilla  de la tensión", "9:00"));
    }

    private static void times() {
        check("normalize pads", "09:05", MedTimes.normalize("9:5"));
        check("normalize keeps", "21:30", MedTimes.normalize("21:30"));
        check("normalize odd text", MedTimes.DEFAULT_TIME, MedTimes.normalize("--:--"));
        check("normalize null", MedTimes.DEFAULT_TIME, MedTimes.normalize(null));
        check("normalize hour 24", "09:15", MedTimes.normalize("24:15"));
        check("normalize minute 60", "10:00", MedTimes.normalize("10:60"));
        List<String> raw = new ArrayList<>(Arrays.asList("21:00", "9:00", "14:00", "09:00"));
        check("sortedUnique", Arrays.asList("09:00", "14:00", "21:00"), MedTimes.sortedUnique(raw));
        check("sortedUnique leaves input", Arrays.asList("21:00", "9:00", "14:00", "09:00"), raw);
        check("sortedUnique null", Collections.emptyList(), MedTimes.sortedUnique(null));
        check("hasRepeats 9:00/09:00", true, MedTimes.hasRepeats(raw));
        check("hasRepeats none", false, MedTimes.hasRepeats(Arrays.asList("09:00", "14:00")));
        check("meals", "Desayuno 09:00, Comida 14:00, Cena 21:00",
                MedTimes.MEALS.get(0).label + " " + MedTimes.MEALS.get(0).timeHm + ", "
                        + MedTimes.MEALS.get(1).label + " " + MedTimes.MEALS.get(1).timeHm + ", "
                        + MedTimes.MEALS.get(2).label + " " + MedTimes.MEALS.get(2).timeHm);
    }

    private static void limits() {
        check("max times", 6, MedTimes.MAX_TIMES);
        check("can add 5th..6th", true, MedTimes.canAddTime(5, false));
        check("cannot add 7th", false, MedTimes.canAddTime(6, false));
        check("fasting first", true, MedTimes.canAddTime(0, true));
        check("fasting second", false, MedTimes.canAddTime(1, true));
    }

    private static void suggestions() {
        check("suggest empty", "12:00", MedTimes.suggestedExtraTime(Collections.emptyList()));
        check("suggest after the meals", "12:00", MedTimes.suggestedExtraTime(Arrays.asList("09:00", "14:00", "21:00")));
        check("suggest 2 h from every time", "16:00",
                MedTimes.suggestedExtraTime(Arrays.asList("09:00", "12:00", "14:00")));
        check("suggest skips run", "16:00",
                MedTimes.suggestedExtraTime(Arrays.asList("12:00", "13:00", "14:00", "9:00")));
        check("suggest fifth", "18:00",
                MedTimes.suggestedExtraTime(Arrays.asList("09:00", "12:00", "14:00", "16:00", "21:00")));
        List<String> late = new ArrayList<>();
        for (int h = 12; h < 24; h++) late.add(MedTimes.format(h, 0));
        check("suggest wraps midnight", "01:00", MedTimes.suggestedExtraTime(late));
        List<String> every3h = new ArrayList<>();
        for (int h = 0; h < 24; h += 3) every3h.add(MedTimes.format(h, 0));
        check("suggest middle of longest gap", "01:30", MedTimes.suggestedExtraTime(every3h));
        List<String> meals = Arrays.asList("09:00", "14:00", "21:00");
        List<String> chosen = new ArrayList<>(meals);
        for (int i = 0; i < 3; i++) {
            String t = MedTimes.suggestedExtraTime(chosen);
            check("suggestion " + t + " passes the gap", Collections.emptyList(),
                    MedTimes.tooClose(Collections.singletonList(t), chosen));
            chosen.add(t);
        }
        check("six suggested times save", null, MedTimes.saveProblem(Collections.emptyList(), "Gotas", chosen, false, null));
    }

    private static void gaps() {
        check("min gap", 120, MedTimes.MIN_GAP_MIN);
        check("minutesOf", 21 * 60 + 30, MedTimes.minutesOf("21:30"));
        check("gap round midnight", 60, MedTimes.gapMinutes("23:30", "00:30"));
        check("gap half a day", 720, MedTimes.gapMinutes("09:00", "21:00"));
        check("too close to sibling", Arrays.asList("13:00", "14:00"),
                MedTimes.tooClose(Collections.singletonList("13:00"), Arrays.asList("14:00", "09:00")));
        check("exactly 2 h is fine", Collections.emptyList(),
                MedTimes.tooClose(Collections.singletonList("12:00"), Collections.singletonList("14:00")));
        check("too close within mine", Arrays.asList("00:30", "23:30"),
                MedTimes.tooClose(Arrays.asList("23:30", "00:30"), Collections.emptyList()));
        check("others alone are not checked", Collections.emptyList(),
                MedTimes.tooClose(Collections.singletonList("18:00"), Arrays.asList("09:00", "10:00")));
    }

    private static void clashes() {
        List<MedTimes.Row> rows = sample();
        check("title key", "pastilla de la tensión", MedTimes.titleKey("  Pastilla  DE la Tensión "));
        check("title key non-breaking space", "sintrom", MedTimes.titleKey("Sintrom\u00A0"));
        check("title key other spaces", "pastilla de la tensión",
                MedTimes.titleKey("\u2007Pastilla\u00A0de\u202Fla\ttensión\n"));
        check("same medicine ignores case/spaces", true, MedTimes.sameMedicine("SINTROM ", "sintrom"));
        check("empty title is never the same", false, MedTimes.sameMedicine(" ", ""));
        check("new rows clash", Arrays.asList("09:00", "21:00"),
                MedTimes.clashes(rows, "sintrom", Arrays.asList("21:00", "14:00", "9:00"), null));
        check("other medicine no clash", Collections.emptyList(),
                MedTimes.clashes(rows, "Gotas de los ojos", Arrays.asList("09:00", "21:00"), null));
        check("edit keeps own time", Collections.emptyList(),
                MedTimes.clashes(rows, "Sintrom", Collections.singletonList("09:00"), "a"));
        check("edit onto sibling", Collections.singletonList("21:00"),
                MedTimes.clashes(rows, "Sintrom", Collections.singletonList("21:00"), "a"));
        check("edit title onto other medicine", Collections.singletonList("14:00"),
                MedTimes.clashes(rows, "pastilla de la tensión", Collections.singletonList("14:00"), "a"));
        check("stored 9:00 matches 09:00", Collections.singletonList("09:00"),
                MedTimes.clashes(rows, "Pastilla de la tensión", Collections.singletonList("09:00"), null));
        check("other times of a", Collections.singletonList("21:00"), MedTimes.otherTimes(rows, rows.get(0)));
        check("other times of c", Collections.singletonList("09:00"), MedTimes.otherTimes(rows, rows.get(2)));
        check("other times alone", Collections.emptyList(),
                MedTimes.otherTimes(rows, new MedTimes.Row("x", "Gotas", "10:00")));
        List<MedTimes.Row> edited = MedTimes.withRow(rows, new MedTimes.Row("a", "Sintrom", "08:00"));
        check("withRow replaces", "08:00", edited.get(0).timeHm);
        check("withRow same size", 4, edited.size());
        check("withRow leaves input", "09:00", rows.get(0).timeHm);
        check("withRow adds", 5, MedTimes.withRow(rows, new MedTimes.Row("z", "Gotas", "10:00")).size());
    }

    private static void problems() {
        List<MedTimes.Row> rows = sample();
        check("ok new", null,
                MedTimes.saveProblem(rows, "Gotas", Arrays.asList("09:00", "14:00", "21:00"), false, null));
        check("no title", "Escribe qué tiene que tomar.",
                MedTimes.saveProblem(rows, "  ", Collections.singletonList("09:00"), false, null));
        check("no time", "Elige al menos una hora.",
                MedTimes.saveProblem(rows, "Gotas", Collections.emptyList(), false, null));
        check("repeat", "Has puesto dos veces la misma hora. Quita una.",
                MedTimes.saveProblem(rows, "Gotas", Arrays.asList("09:00", "9:00"), false, null));
        check("fasting one time", "Un aviso en ayunas lleva una sola hora: la del análisis. Deja solo esa.",
                MedTimes.saveProblem(rows, "Análisis", Arrays.asList("08:00", "09:00"), true, null));
        check("fasting ok", null,
                MedTimes.saveProblem(rows, "Análisis", Collections.singletonList("08:00"), true, null));
        List<String> seven = Arrays.asList("01:00", "02:00", "03:00", "04:00", "05:00", "06:00", "07:00");
        check("seven times", "Como mucho 6 horas por medicina.",
                MedTimes.saveProblem(rows, "Gotas", seven, false, null));
        check("six times ok", null, MedTimes.saveProblem(rows, "Gotas",
                Arrays.asList("01:00", "03:00", "05:00", "07:00", "09:00", "11:00"), false, null));
        String close = "«Sintrom» a las 20:00 y 21:00 son dos tomas demasiado seguidas. Deja al menos 2 horas "
                + "entre una y otra: su móvil enseña cada aviso desde media hora antes hasta hora y media "
                + "después, y se podrían juntar.";
        check("new time close to a sibling", close,
                MedTimes.saveProblem(rows, "Sintrom", Collections.singletonList("20:00"), false, null));
        check("new time far from siblings", null,
                MedTimes.saveProblem(rows, "Sintrom", Collections.singletonList("13:00"), false, null));
        check("new times close together", "«Gotas» a las 09:00 y 10:00 son dos tomas demasiado seguidas. Deja al "
                        + "menos 2 horas entre una y otra: su móvil enseña cada aviso desde media hora antes hasta "
                        + "hora y media después, y se podrían juntar.",
                MedTimes.saveProblem(rows, "Gotas", Arrays.asList("09:00", "10:00"), false, null));
        check("clash", "«Sintrom» ya suena a las 09:00 y 21:00. Quita esa hora para no avisarle dos veces.",
                MedTimes.saveProblem(rows, " Sintrom ", Arrays.asList("09:00", "21:00", "14:00"), false, null));
        check("edit itself ok", null,
                MedTimes.saveProblem(rows, "Sintrom", Collections.singletonList("09:00"), false, "a"));
        check("copy ok", null, MedTimes.copyProblem(rows, "Sintrom", "14:00", false));
        check("copy onto itself", "«Sintrom» ya suena a las 09:00. Elige otra hora.",
                MedTimes.copyProblem(rows, "Sintrom", "9:00", false));
        check("copy fasting", "Un aviso en ayunas lleva una sola hora: la del análisis. No se copia.",
                MedTimes.copyProblem(rows, "Análisis", "14:00", true));
        check("copy too close", close, MedTimes.copyProblem(rows, "Sintrom", "20:00", false));
    }

    private static void limitPerMedicine() {
        List<MedTimes.Row> rows = sample();
        check("timesOf", Arrays.asList("09:00", "21:00"), MedTimes.timesOf(rows, "SINTROM", null));
        check("timesOf ignores the edited row", Collections.singletonList("21:00"), MedTimes.timesOf(rows, "Sintrom", "a"));
        String tooMany = "«Sintrom» ya suena a las 09:00 y 21:00. Como mucho 6 horas por medicina.";
        check("second add counts the rows already there", tooMany, MedTimes.saveProblem(rows, "Sintrom",
                Arrays.asList("01:00", "03:00", "05:00", "13:00", "15:00"), false, null));
        check("second add up to six in all", null, MedTimes.saveProblem(rows, "Sintrom",
                Arrays.asList("01:00", "03:00", "13:00", "15:00"), false, null));
        List<MedTimes.Row> six = new ArrayList<>();
        String[] at = {"01:00", "05:00", "09:00", "13:00", "17:00", "21:00"};
        for (int i = 0; i < at.length; i++) six.add(new MedTimes.Row("s" + i, "Sintrom", at[i]));
        check("copy counts every row of the medicine",
                "«Sintrom» ya suena a las 01:00, 05:00, 09:00, 13:00, 17:00 y 21:00. Como mucho 6 horas por medicina.",
                MedTimes.copyProblem(six, "Sintrom", "23:00", false));
        check("editing one of six is fine", null, MedTimes.editProblem(six, "s0", "Sintrom", "02:00", false));
    }

    private static void edits() {
        List<MedTimes.Row> rows = new ArrayList<>(sample());
        // A duplicate another device left behind.
        rows.add(new MedTimes.Row("x", "Sintrom", "09:00"));
        check("unchanged row saves despite a duplicate", null, MedTimes.editProblem(rows, "a", "Sintrom", "09:00", true));
        check("same title and time, other spelling", null, MedTimes.editProblem(rows, "a", " SINTROM", "9:00", false));
        check("moved onto a sibling", "«Sintrom» ya suena a las 21:00. Quita esa hora para no avisarle dos veces.",
                MedTimes.editProblem(rows, "a", "Sintrom", "21:00", false));
        check("moved next to a sibling", "«Sintrom» a las 20:00 y 21:00 son dos tomas demasiado seguidas. Deja al "
                        + "menos 2 horas entre una y otra: su móvil enseña cada aviso desde media hora antes hasta "
                        + "hora y media después, y se podrían juntar.",
                MedTimes.editProblem(sample(), "a", "Sintrom", "20:00", false));
        check("renamed onto another medicine", "«Pastilla de la tensión» ya suena a las 14:00. Quita esa hora para no avisarle dos veces.",
                MedTimes.editProblem(rows, "a", "Pastilla de la tensión", "14:00", false));
        check("the other row itself unchanged", null, MedTimes.editProblem(rows, "c", "Pastilla de la tensión", "14:00", false));
        check("edit with no title", "Escribe qué tiene que tomar.", MedTimes.editProblem(rows, "a", "  ", "09:00", false));
        check("unknown id is checked as new", null, MedTimes.editProblem(sample(), "zz", "Gotas", "10:00", false));
    }

    private static void texts() {
        check("at one", "a las 09:00", MedTimes.atTimes(Collections.singletonList("9:00")));
        check("at one o'clock", "a la 01:30", MedTimes.atTimes(Collections.singletonList("01:30")));
        check("at two", "a las 01:00 y 14:00", MedTimes.atTimes(Arrays.asList("14:00", "01:00")));
        check("at three", "a las 09:00, 14:00 y 21:00", MedTimes.atTimes(Arrays.asList("21:00", "09:00", "14:00")));
        check("also none", "", MedTimes.alsoAtCaption(Collections.emptyList()));
        check("also two", "También a las 14:00 y 21:00", MedTimes.alsoAtCaption(Arrays.asList("14:00", "21:00")));
        check("saved one", "Aviso de las 09:00 guardado", MedTimes.savedWhat("Sintrom", Collections.singletonList("9:00")));
        check("saved one o'clock", "Aviso de la 01:00 guardado", MedTimes.savedWhat("Sintrom", Collections.singletonList("1:00")));
        check("of one", "de las 09:00", MedTimes.ofTimes(Collections.singletonList("09:00")));
        check("of one o'clock", "de la 01:30", MedTimes.ofTimes(Collections.singletonList("1:30")));
        check("of two", "de las 01:00 y 14:00", MedTimes.ofTimes(Arrays.asList("14:00", "01:00")));
        check("copied", "Aviso copiado a la 01:30", MedTimes.copiedWhat("1:30"));
        check("copied 21", "Aviso copiado a las 21:00", MedTimes.copiedWhat("21:00"));
        check("failed all", "la nube no lo aceptó", MedTimes.failedPart(Arrays.asList("09:00", "14:00"), 2));
        check("failed single row", "la nube no lo aceptó", MedTimes.failedPart(Collections.singletonList("09:00"), 1));
        check("failed none named", "la nube no lo aceptó", MedTimes.failedPart(Collections.emptyList(), 3));
        check("failed one of three", "no llegó a la nube el aviso de las 21:00",
                MedTimes.failedPart(Collections.singletonList("21:00"), 3));
        check("failed one o'clock", "no llegó a la nube el aviso de la 01:00",
                MedTimes.failedPart(Collections.singletonList("01:00"), 2));
        check("failed two of three", "no llegaron a la nube los avisos de las 14:00 y 21:00",
                MedTimes.failedPart(Arrays.asList("21:00", "14:00"), 3));
        check("saved three", "3 avisos de «Sintrom» guardados (09:00, 14:00 y 21:00)",
                MedTimes.savedWhat(" Sintrom", Arrays.asList("21:00", "09:00", "14:00")));
    }

    private static void check(String name, Object expected, Object got) {
        boolean ok = expected == null ? got == null : expected.equals(got);
        if (!ok) failures++;
        System.out.println((ok ? "OK   " : "BAD  ") + name + (ok ? "" : "  expected=" + expected + " got=" + got));
    }
}
