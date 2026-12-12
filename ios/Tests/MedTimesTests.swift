import XCTest
@testable import AbueloOSFamilia

/// One medicine at several times: same vectors as familia-android tools/MedTimesSelfTest.java.
final class MedTimesTests: XCTestCase {
    private typealias Row = MedTimes.Row

    private let rows = [
        Row(id: "a", title: "Sintrom", timeHm: "09:00"),
        Row(id: "b", title: "  sintrom ", timeHm: "21:00"),
        Row(id: "c", title: "Pastilla de la tensión", timeHm: "14:00"),
        Row(id: "d", title: "Pastilla  de la tensión", timeHm: "9:00"),
    ]

    func testTimesAreNormalizedSortedAndUnique() {
        XCTAssertEqual(MedTimes.normalize("9:5"), "09:05")
        XCTAssertEqual(MedTimes.normalize("21:30"), "21:30")
        XCTAssertEqual(MedTimes.normalize("--:--"), MedTimes.defaultTime)
        XCTAssertEqual(MedTimes.normalize(nil), MedTimes.defaultTime)
        XCTAssertEqual(MedTimes.normalize("24:15"), "09:15")
        XCTAssertEqual(MedTimes.normalize("10:60"), "10:00")
        let raw = ["21:00", "9:00", "14:00", "09:00"]
        XCTAssertEqual(MedTimes.sortedUnique(raw), ["09:00", "14:00", "21:00"])
        XCTAssertEqual(MedTimes.sortedUnique([]), [])
        XCTAssertTrue(MedTimes.hasRepeats(raw))
        XCTAssertFalse(MedTimes.hasRepeats(["09:00", "14:00"]))
        XCTAssertEqual(MedTimes.meals.map { "\($0.label) \($0.timeHm)" }, ["Desayuno 09:00", "Comida 14:00", "Cena 21:00"])
    }

    func testLimits() {
        XCTAssertEqual(MedTimes.maxTimes, 6)
        XCTAssertTrue(MedTimes.canAddTime(count: 5, fasting: false))
        XCTAssertFalse(MedTimes.canAddTime(count: 6, fasting: false))
        XCTAssertTrue(MedTimes.canAddTime(count: 0, fasting: true))
        XCTAssertFalse(MedTimes.canAddTime(count: 1, fasting: true))
    }

    private let close = "«Sintrom» a las 20:00 y 21:00 son dos tomas demasiado seguidas. Deja al menos 2 horas "
        + "entre una y otra: su móvil enseña cada aviso desde media hora antes hasta hora y media "
        + "después, y se podrían juntar."

    func testSuggestedExtraTime() {
        XCTAssertEqual(MedTimes.suggestedExtraTime([]), "12:00")
        XCTAssertEqual(MedTimes.suggestedExtraTime(["09:00", "14:00", "21:00"]), "12:00")
        XCTAssertEqual(MedTimes.suggestedExtraTime(["09:00", "12:00", "14:00"]), "16:00")
        XCTAssertEqual(MedTimes.suggestedExtraTime(["12:00", "13:00", "14:00", "9:00"]), "16:00")
        XCTAssertEqual(MedTimes.suggestedExtraTime(["09:00", "12:00", "14:00", "16:00", "21:00"]), "18:00")
        XCTAssertEqual(MedTimes.suggestedExtraTime((12..<24).map { MedTimes.format($0, 0) }), "01:00")
        XCTAssertEqual(MedTimes.suggestedExtraTime(stride(from: 0, to: 24, by: 3).map { MedTimes.format($0, 0) }), "01:30")
        var chosen = ["09:00", "14:00", "21:00"]
        for _ in 0..<3 {
            let t = MedTimes.suggestedExtraTime(chosen)
            XCTAssertEqual(MedTimes.tooClose([t], chosen), [], "suggestion \(t) passes the gap")
            chosen.append(t)
        }
        XCTAssertNil(MedTimes.saveProblem([], title: "Gotas", times: chosen, fasting: false, ignoreId: nil))
    }

    func testGapBetweenDoses() {
        XCTAssertEqual(MedTimes.minGapMinutes, 120)
        XCTAssertEqual(MedTimes.minutesOf("21:30"), 21 * 60 + 30)
        XCTAssertEqual(MedTimes.gapMinutes("23:30", "00:30"), 60)
        XCTAssertEqual(MedTimes.gapMinutes("09:00", "21:00"), 720)
        XCTAssertEqual(MedTimes.tooClose(["13:00"], ["14:00", "09:00"]), ["13:00", "14:00"])
        XCTAssertEqual(MedTimes.tooClose(["12:00"], ["14:00"]), [], "exactly 2 h is fine")
        XCTAssertEqual(MedTimes.tooClose(["23:30", "00:30"], []), ["00:30", "23:30"])
        XCTAssertEqual(MedTimes.tooClose(["18:00"], ["09:00", "10:00"]), [], "others alone are not checked")
    }

    func testLimitIsPerMedicine() {
        XCTAssertEqual(MedTimes.timesOf(rows, title: "SINTROM", ignoreId: nil), ["09:00", "21:00"])
        XCTAssertEqual(MedTimes.timesOf(rows, title: "Sintrom", ignoreId: "a"), ["21:00"])
        XCTAssertEqual(MedTimes.saveProblem(rows, title: "Sintrom", times: ["01:00", "03:00", "05:00", "13:00", "15:00"],
                                            fasting: false, ignoreId: nil),
                       "«Sintrom» ya suena a las 09:00 y 21:00. Como mucho 6 horas por medicina.")
        XCTAssertNil(MedTimes.saveProblem(rows, title: "Sintrom", times: ["01:00", "03:00", "13:00", "15:00"],
                                          fasting: false, ignoreId: nil))
        let six = ["01:00", "05:00", "09:00", "13:00", "17:00", "21:00"].enumerated()
            .map { Row(id: "s\($0.offset)", title: "Sintrom", timeHm: $0.element) }
        XCTAssertEqual(MedTimes.copyProblem(six, title: "Sintrom", time: "23:00", fasting: false),
                       "«Sintrom» ya suena a las 01:00, 05:00, 09:00, 13:00, 17:00 y 21:00. Como mucho 6 horas por medicina.")
        XCTAssertNil(MedTimes.editProblem(six, id: "s0", title: "Sintrom", time: "02:00", fasting: false))
    }

    func testEditsCheckOnlyWhatChanges() {
        // A duplicate another device left behind.
        let dup = rows + [Row(id: "x", title: "Sintrom", timeHm: "09:00")]
        XCTAssertNil(MedTimes.editProblem(dup, id: "a", title: "Sintrom", time: "09:00", fasting: true))
        XCTAssertNil(MedTimes.editProblem(dup, id: "a", title: " SINTROM", time: "9:00", fasting: false))
        XCTAssertEqual(MedTimes.editProblem(dup, id: "a", title: "Sintrom", time: "21:00", fasting: false),
                       "«Sintrom» ya suena a las 21:00. Quita esa hora para no avisarle dos veces.")
        XCTAssertEqual(MedTimes.editProblem(rows, id: "a", title: "Sintrom", time: "20:00", fasting: false), close)
        XCTAssertEqual(MedTimes.editProblem(dup, id: "a", title: "Pastilla de la tensión", time: "14:00", fasting: false),
                       "«Pastilla de la tensión» ya suena a las 14:00. Quita esa hora para no avisarle dos veces.")
        XCTAssertNil(MedTimes.editProblem(dup, id: "c", title: "Pastilla de la tensión", time: "14:00", fasting: false))
        XCTAssertEqual(MedTimes.editProblem(dup, id: "a", title: "  ", time: "09:00", fasting: false),
                       "Escribe qué tiene que tomar.")
        XCTAssertNil(MedTimes.editProblem(rows, id: "zz", title: "Gotas", time: "10:00", fasting: false))
    }

    func testClashesAndSiblingTimes() {
        XCTAssertEqual(MedTimes.titleKey("  Pastilla  DE la Tensión "), "pastilla de la tensión")
        XCTAssertEqual(MedTimes.titleKey("Sintrom\u{00A0}"), "sintrom")
        XCTAssertEqual(MedTimes.titleKey("\u{2007}Pastilla\u{00A0}de\u{202F}la\ttensión\n"), "pastilla de la tensión")
        XCTAssertTrue(MedTimes.sameMedicine("SINTROM ", "sintrom"))
        XCTAssertFalse(MedTimes.sameMedicine(" ", ""))
        XCTAssertEqual(MedTimes.clashes(rows, title: "sintrom", times: ["21:00", "14:00", "9:00"], ignoreId: nil), ["09:00", "21:00"])
        XCTAssertEqual(MedTimes.clashes(rows, title: "Gotas de los ojos", times: ["09:00", "21:00"], ignoreId: nil), [])
        XCTAssertEqual(MedTimes.clashes(rows, title: "Sintrom", times: ["09:00"], ignoreId: "a"), [], "edit keeps own time")
        XCTAssertEqual(MedTimes.clashes(rows, title: "Sintrom", times: ["21:00"], ignoreId: "a"), ["21:00"], "edit onto sibling")
        XCTAssertEqual(MedTimes.clashes(rows, title: "pastilla de la tensión", times: ["14:00"], ignoreId: "a"), ["14:00"])
        XCTAssertEqual(MedTimes.clashes(rows, title: "Pastilla de la tensión", times: ["09:00"], ignoreId: nil), ["09:00"])
        XCTAssertEqual(MedTimes.otherTimes(rows, of: rows[0]), ["21:00"])
        XCTAssertEqual(MedTimes.otherTimes(rows, of: rows[2]), ["09:00"])
        XCTAssertEqual(MedTimes.otherTimes(rows, of: Row(id: "x", title: "Gotas", timeHm: "10:00")), [])
        let edited = MedTimes.withRow(rows, Row(id: "a", title: "Sintrom", timeHm: "08:00"))
        XCTAssertEqual(edited[0].timeHm, "08:00")
        XCTAssertEqual(edited.count, 4)
        XCTAssertEqual(MedTimes.withRow(rows, Row(id: "z", title: "Gotas", timeHm: "10:00")).count, 5)
    }

    func testProblemsTellTheFamilyInSpanish() {
        XCTAssertNil(MedTimes.saveProblem(rows, title: "Gotas", times: ["09:00", "14:00", "21:00"], fasting: false, ignoreId: nil))
        XCTAssertEqual(MedTimes.saveProblem(rows, title: "  ", times: ["09:00"], fasting: false, ignoreId: nil),
                       "Escribe qué tiene que tomar.")
        XCTAssertEqual(MedTimes.saveProblem(rows, title: "Gotas", times: [], fasting: false, ignoreId: nil),
                       "Elige al menos una hora.")
        XCTAssertEqual(MedTimes.saveProblem(rows, title: "Gotas", times: ["09:00", "9:00"], fasting: false, ignoreId: nil),
                       "Has puesto dos veces la misma hora. Quita una.")
        XCTAssertEqual(MedTimes.saveProblem(rows, title: "Análisis", times: ["08:00", "09:00"], fasting: true, ignoreId: nil),
                       "Un aviso en ayunas lleva una sola hora: la del análisis. Deja solo esa.")
        XCTAssertNil(MedTimes.saveProblem(rows, title: "Análisis", times: ["08:00"], fasting: true, ignoreId: nil))
        let seven = ["01:00", "02:00", "03:00", "04:00", "05:00", "06:00", "07:00"]
        XCTAssertEqual(MedTimes.saveProblem(rows, title: "Gotas", times: seven, fasting: false, ignoreId: nil),
                       "Como mucho 6 horas por medicina.")
        XCTAssertNil(MedTimes.saveProblem(rows, title: "Gotas", times: ["01:00", "03:00", "05:00", "07:00", "09:00", "11:00"],
                                          fasting: false, ignoreId: nil))
        XCTAssertEqual(MedTimes.saveProblem(rows, title: "Sintrom", times: ["20:00"], fasting: false, ignoreId: nil), close)
        XCTAssertNil(MedTimes.saveProblem(rows, title: "Sintrom", times: ["13:00"], fasting: false, ignoreId: nil))
        XCTAssertEqual(MedTimes.saveProblem(rows, title: "Gotas", times: ["09:00", "10:00"], fasting: false, ignoreId: nil),
                       "«Gotas» a las 09:00 y 10:00 son dos tomas demasiado seguidas. Deja al menos 2 horas entre una "
                       + "y otra: su móvil enseña cada aviso desde media hora antes hasta hora y media después, y se "
                       + "podrían juntar.")
        XCTAssertEqual(MedTimes.saveProblem(rows, title: " Sintrom ", times: ["09:00", "21:00", "14:00"], fasting: false, ignoreId: nil),
                       "«Sintrom» ya suena a las 09:00 y 21:00. Quita esa hora para no avisarle dos veces.")
        XCTAssertNil(MedTimes.saveProblem(rows, title: "Sintrom", times: ["09:00"], fasting: false, ignoreId: "a"))
        XCTAssertNil(MedTimes.copyProblem(rows, title: "Sintrom", time: "14:00", fasting: false))
        XCTAssertEqual(MedTimes.copyProblem(rows, title: "Sintrom", time: "9:00", fasting: false),
                       "«Sintrom» ya suena a las 09:00. Elige otra hora.")
        XCTAssertEqual(MedTimes.copyProblem(rows, title: "Análisis", time: "14:00", fasting: true),
                       "Un aviso en ayunas lleva una sola hora: la del análisis. No se copia.")
        XCTAssertEqual(MedTimes.copyProblem(rows, title: "Sintrom", time: "20:00", fasting: false), close)
    }

    func testTexts() {
        XCTAssertEqual(MedTimes.atTimes(["9:00"]), "a las 09:00")
        XCTAssertEqual(MedTimes.atTimes(["01:30"]), "a la 01:30")
        XCTAssertEqual(MedTimes.atTimes(["14:00", "01:00"]), "a las 01:00 y 14:00")
        XCTAssertEqual(MedTimes.atTimes(["21:00", "09:00", "14:00"]), "a las 09:00, 14:00 y 21:00")
        XCTAssertEqual(MedTimes.alsoAtCaption([]), "")
        XCTAssertEqual(MedTimes.alsoAtCaption(["14:00", "21:00"]), "También a las 14:00 y 21:00")
        XCTAssertEqual(MedTimes.savedWhat(title: "Sintrom", times: ["9:00"]), "Aviso de las 09:00 guardado")
        XCTAssertEqual(MedTimes.savedWhat(title: "Sintrom", times: ["1:00"]), "Aviso de la 01:00 guardado")
        XCTAssertEqual(MedTimes.ofTimes(["09:00"]), "de las 09:00")
        XCTAssertEqual(MedTimes.ofTimes(["1:30"]), "de la 01:30")
        XCTAssertEqual(MedTimes.ofTimes(["14:00", "01:00"]), "de las 01:00 y 14:00")
        XCTAssertEqual(MedTimes.copiedWhat("1:30"), "Aviso copiado a la 01:30")
        XCTAssertEqual(MedTimes.copiedWhat("21:00"), "Aviso copiado a las 21:00")
        XCTAssertEqual(MedTimes.failedPart(["09:00", "14:00"], total: 2), "la nube no lo aceptó")
        XCTAssertEqual(MedTimes.failedPart(["09:00"], total: 1), "la nube no lo aceptó")
        XCTAssertEqual(MedTimes.failedPart([], total: 3), "la nube no lo aceptó")
        XCTAssertEqual(MedTimes.failedPart(["21:00"], total: 3), "no llegó a la nube el aviso de las 21:00")
        XCTAssertEqual(MedTimes.failedPart(["01:00"], total: 2), "no llegó a la nube el aviso de la 01:00")
        XCTAssertEqual(MedTimes.failedPart(["21:00", "14:00"], total: 3), "no llegaron a la nube los avisos de las 14:00 y 21:00")
        XCTAssertEqual(MedTimes.savedWhat(title: " Sintrom", times: ["21:00", "09:00", "14:00"]),
                       "3 avisos de «Sintrom» guardados (09:00, 14:00 y 21:00)")
    }
}
