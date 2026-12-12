import XCTest
@testable import AbueloOSFamilia

/// Her agenda's shared rules (docs/AGENDA.md): the signature vectors, the text samples shared with
/// elder_events_check.sql and the phone's EventRulesSelfTest, the notice times and the status line.
final class AgendaRulesTests: XCTestCase {
    private let code = "ABCD-EFGH-JKLM-NPQR"
    private let madrid = TimeZone(identifier: "Europe/Madrid")!

    /// elder, id, title, place, date, time, repeat, day before, same day, lead, signed_at, signature (§3).
    private struct Vector {
        let id, title, place, date, time: String
        let repeats: AgendaRepeat
        let dayBefore, sameDay: Bool
        let lead: Int
        let signedAt: Int64
        let sig: String

        var event: ElderEvent {
            ElderEvent(id: id, elderId: "demo", title: title, place: place, date: date, time: time, repeats: repeats,
                       remindDayBefore: dayBefore, remindSameDay: sameDay, leadMinutes: lead, sig: "", signedAt: signedAt,
                       updatedAt: "", scheduleChangedAt: nil)
        }
    }

    private let vectors = [
        Vector(id: "6f1d2c3b-4a5e-4f60-8a7b-9c0d1e2f3a4b", title: "Médico de cabecera", place: "Centro de salud",
               date: "2026-12-17", time: "10:00", repeats: .none, dayBefore: true, sameDay: true, lead: 60,
               signedAt: 1_765_900_000_000, sig: "fiyaEPctYPNNdludFdz5J6Yc18FSaqSYo08e2JqA6CA="),
        Vector(id: "0b9e8d7c-6a5f-4e3d-9c2b-1a0f9e8d7c6b", title: "Cumpleaños de Pilar 🎂", place: "",
               date: "1948-02-29", time: "", repeats: .yearly, dayBefore: true, sameDay: false, lead: 60,
               signedAt: 1_765_900_000_000, sig: "6EO47rpVOwxAbaWEmguOlmcaVj4xmBnfw+zBNY3Vp4k="),
        Vector(id: "a1b2c3d4-e5f6-4a7b-8c9d-0e1f2a3b4c5d", title: "Peluquería", place: "Calle Mayor 12, 2.º",
               date: "2026-12-15", time: "07:30", repeats: .weekly, dayBefore: false, sameDay: true, lead: 180,
               signedAt: 1_765_912_345_678, sig: "XmI8PQnw+ScSfMs4Gj43k5y57qNOW1D/fEGAx1s30Ds="),
    ]

    // MARK: Signature

    func testVectors() throws {
        for v in vectors {
            XCTAssertEqual(AgendaSigner.sign(code: code, canonical: v.event.canonical()), v.sig, v.title)
            XCTAssertEqual(AgendaSigner.sign(code: "abcdefghjklmnpqr", canonical: v.event.canonical()), v.sig, "code typed without dashes")
            XCTAssertEqual(v.event.signed(code: code, signedAt: v.signedAt)?.sig, v.sig)
        }
    }

    func testCanonicalText() {
        XCTAssertEqual(vectors[0].event.canonical(),
                       "agenda-v1\ndemo\n6f1d2c3b-4a5e-4f60-8a7b-9c0d1e2f3a4b\nMédico de cabecera\nCentro de salud\n"
                       + "2026-12-17\n10:00\nnone\ntrue\ntrue\n60\n1765900000000")
        XCTAssertTrue(vectors[1].event.canonical().contains("\n\n1948-02-29\n\nyearly\n"), "empty place and time lines")
        XCTAssertNotEqual(AgendaSigner.sign(code: "ABCD-EFGH-JKLM-NPQS", canonical: vectors[0].event.canonical()), vectors[0].sig)
        XCTAssertNil(AgendaSigner.sign(code: "short", canonical: vectors[0].event.canonical()))
    }

    /// A row as PostgREST sends it (time «10:00:00», numbers) signs as the vector.
    func testCloudRowVerifies() throws {
        let row: [String: Any] = [
            "id": vectors[0].id, "elder_id": "demo", "title": "Médico de cabecera", "place": "Centro de salud",
            "event_date": "2026-12-17", "event_time": "10:00:00", "repeat": "none", "remind_day_before": true,
            "remind_same_day": true, "lead_minutes": 60, "sig": vectors[0].sig, "signed_at": 1_765_900_000_000,
            "schedule_changed_at": "2026-12-10T10:00:00.123456+00:00", "updated_at": "2026-12-10T10:00:00.123456+00:00"]
        let e = try XCTUnwrap(ElderEvent.parse(row))
        XCTAssertEqual(e.time, "10:00")
        XCTAssertEqual(e.updatedAt, "2026-12-10T10:00:00.123456+00:00", "kept as text, microseconds included")
        XCTAssertEqual(AgendaSigner.sign(code: code, canonical: e.canonical()), e.sig)
        var allDay = row
        allDay["event_time"] = NSNull()
        XCTAssertEqual(ElderEvent.parse(allDay)?.time, "")
        XCTAssertNil(AgendaSigner.timeText("10:00:30"))
    }

    func testPayloadAndChangedFields() {
        var e = vectors[0].event
        e.sig = vectors[0].sig
        let full = e.payload
        XCTAssertEqual(Set(full.keys), ["id", "elder_id", "title", "place", "event_date", "event_time", "repeat",
                                        "remind_day_before", "remind_same_day", "lead_minutes", "sig", "signed_at"])
        XCTAssertNil(full["active"])
        var allDay = e
        allDay.time = ""
        XCTAssertTrue(allDay.payload["event_time"] is NSNull)

        var changed = e
        changed.time = "11:00"
        changed.sig = "new"
        XCTAssertEqual(Set(changed.changedFields(from: e).keys), ["event_time", "sig", "signed_at"])
        XCTAssertEqual(Set(e.changedFields(from: e).keys), ["sig", "signed_at"], "saving again re-signs")
        // Same text to Swift's ==, other bytes to the signature.
        var nfd = e
        nfd.title = "Me\u{301}dico de cabecera"
        XCTAssertEqual(nfd.title, e.title)
        XCTAssertEqual(Set(nfd.changedFields(from: e).keys), ["title", "sig", "signed_at"])
    }

    func testSignedAtNeverGoesBack() {
        let now = Date(timeIntervalSince1970: 1_765_900_000.5)
        XCTAssertEqual(AgendaSigner.nextSignedAt(now: now, previous: nil), 1_765_900_000_500)
        XCTAssertEqual(AgendaSigner.nextSignedAt(now: now, previous: 1_765_900_000_000), 1_765_900_000_500)
        XCTAssertEqual(AgendaSigner.nextSignedAt(now: now, previous: 1_765_900_060_000), 1_765_900_060_001)
        // Another relative's clock more than a day ahead of this iPhone's (this one is behind): still after it.
        XCTAssertEqual(AgendaSigner.nextSignedAt(now: now, previous: 1_765_999_999_999), 1_766_000_000_000)
        // No overflow (014 keeps the cloud's within a day of its clock; this saturates anyway).
        XCTAssertEqual(AgendaSigner.nextSignedAt(now: now, previous: .max), .max)
    }

    // MARK: Trust (§4.3)

    func testTrust() {
        var good = vectors[0].event
        good.sig = vectors[0].sig
        XCTAssertEqual(AgendaTrust.of(good, lastVerified: nil, code: code), .ok)
        XCTAssertEqual(AgendaTrust.of(good, lastVerified: nil, code: nil), .unknown)
        var changed = good
        changed.title = "Médico de urgencias"
        XCTAssertEqual(AgendaTrust.of(changed, lastVerified: good, code: code), .tampered, "changed outside the app")
        XCTAssertEqual(AgendaTrust.of(changed, lastVerified: nil, code: code), .tampered)
        // Signed before a new pairing: still exactly the version verified here.
        XCTAssertEqual(AgendaTrust.of(good, lastVerified: good, code: "WXYZ-WXYZ-WXYZ-WXYZ"), .oldCode)
        // An older version put back verifies: OLDER, never tampered (B3).
        var newer = good
        newer.signedAt = good.signedAt + 10
        XCTAssertEqual(AgendaTrust.of(good, lastVerified: newer, code: code), .older)
    }

    // MARK: Round 4: signed deletion, bound ids, F2/F3/F7 (docs/AGENDA.md §3, §4)

    func testDeletionVectorsAndBoundIds() {
        XCTAssertEqual(AgendaSigner.deletionCanonical(elderId: "demo", id: "6f1d2c3b-4a5e-4f60-8a7b-9c0d1e2f3a4b",
                                                      signedAt: 1765986400000),
                       "agenda-delete-v1\ndemo\n6f1d2c3b-4a5e-4f60-8a7b-9c0d1e2f3a4b\n1765986400000")
        XCTAssertEqual(AgendaSigner.signDeletion(code: code, elderId: "demo", id: "6f1d2c3b-4a5e-4f60-8a7b-9c0d1e2f3a4b",
                                                 signedAt: 1765986400000), "oi9jftDnaqK2sbSbdrjg9giQ6qaaqUQry3sQ1Hi8IO4=")
        XCTAssertEqual(AgendaSigner.signDeletion(code: code, elderId: "demo", id: "a1b2c3d4-e5f6-4a7b-8c9d-0e1f2a3b4c5d",
                                                 signedAt: 1765912345679), "Cy3Q2W8svJylKwPGS7TKGMt16RUYKN6OK4GGwAVzY8M=")
        XCTAssertFalse(AgendaSigner.verifiesDeletion(code: code, elderId: "demo2", id: "6f1d2c3b-4a5e-4f60-8a7b-9c0d1e2f3a4b",
                                                     signedAt: 1765986400000, sig: "oi9jftDnaqK2sbSbdrjg9giQ6qaaqUQry3sQ1Hi8IO4="))
        XCTAssertFalse(AgendaSigner.verifiesDeletion(code: code, elderId: "demo", id: vectors[0].event.id,
                                                     signedAt: vectors[0].event.signedAt, sig: vectors[0].sig),
                       "an event signature is no deletion")
        XCTAssertEqual(AgendaSigner.bindId(elderId: "demo", "6f1d2c3b-4a5e-4f60-8a7b-9c0d1e2f3a4b"),
                       "0cd7ffc5-0190-744d-8a7b-9c0d1e2f3a4b")
        XCTAssertEqual(AgendaSigner.bindId(elderId: "casa_prueba", "eeeeeeee-0000-4000-8000-000000000001"),
                       "c18cbc37-c5da-5f7f-8000-000000000001")
        XCTAssertEqual(AgendaSigner.bindId(elderId: "demo2", "6f1d2c3b-4a5e-4f60-8a7b-9c0d1e2f3a4b"),
                       "b62422c6-b00e-3c2c-8a7b-9c0d1e2f3a4b")
        XCTAssertEqual(AgendaSigner.bindId(elderId: "demo", "0cd7ffc5-0190-744d-8a7b-9c0d1e2f3a4b"),
                       "0cd7ffc5-0190-744d-8a7b-9c0d1e2f3a4b", "idempotent")
        let d = ElderEvent.draft(elderId: "demo", day: LocalDay("2026-12-20")!)
        XCTAssertEqual(AgendaSigner.bindId(elderId: "demo", d.id), d.id, "a new event's id is bound")
    }

    func testTrustTombstonesAndReview() {
        var v1 = vectors[0].event
        v1.signedAt = 1_000
        v1.sig = AgendaSigner.sign(code: code, canonical: v1.canonical()) ?? ""
        var v2 = v1
        v2.signedAt = 2_000
        v2.sig = AgendaSigner.sign(code: code, canonical: v2.canonical()) ?? ""
        var del = v1
        del.signedAt = 1_500
        del.sig = AgendaSigner.signDeletion(code: code, elderId: v1.elderId, id: v1.id, signedAt: 1_500) ?? ""
        XCTAssertEqual(AgendaTrust.of(v1, lastVerified: nil, lastDeletion: del, code: code), .cameBack)
        XCTAssertEqual(AgendaTrust.of(v2, lastVerified: nil, lastDeletion: del, code: code), .ok)
        XCTAssertEqual(AgendaTrust.of(v1, lastVerified: v2, code: code), .older)
        XCTAssertEqual(AgendaTrust.tamperedText, "Con una firma que esta app no reconoce")
        // F2
        XCTAssertEqual(AgendaTrust.tomb(del, lastVerified: v1, code: code, refusal: nil), .deleted)
        XCTAssertEqual(AgendaTrust.tomb(del, lastVerified: v2, code: code, refusal: nil), .staleDeletion)
        XCTAssertEqual(AgendaTrust.tomb(del, lastVerified: v1, code: code,
                                        refusal: EventRefusal(eventId: del.id, elderId: del.elderId, sig: del.sig, reason: "deletion")),
                       .deletionRefused)
        var junk = del
        junk.sig = "Zm9yZ2Vk"
        XCTAssertEqual(AgendaTrust.tomb(junk, lastVerified: v1, code: code, refusal: nil), .unconfirmed)
        XCTAssertEqual(AgendaTrust.tomb(junk, lastVerified: nil, code: code, refusal: nil), .hidden, "junk nobody knew")
        XCTAssertEqual(AgendaTrust.tomb(junk, lastVerified: v1, code: nil, refusal: nil), .hidden, "F9 unpaired")
        // review L6: a deletion verified here (no active version kept), then signed again with junk
        XCTAssertEqual(AgendaTrust.tomb(junk, lastVerified: nil, remembered: true, code: code, refusal: nil), .unconfirmed)
        // verify bug 7: a row that came back verifies here, so a 'signature' refusal of it means another code
        let refusedSig = EventRefusal(eventId: v1.id, elderId: v1.elderId, sig: v1.sig, reason: "signature")
        XCTAssertTrue(AgendaTrust.oldCodeHint(trust: .cameBack, refusal: refusedSig))
        XCTAssertFalse(AgendaTrust.oldCodeHint(trust: .tampered, refusal: refusedSig))
        XCTAssertTrue(AgendaTrust.cameBack.verifiesHere && !AgendaTrust.oldCode.verifiesHere)
        XCTAssertTrue(AgendaTrust.tombSheet(.unconfirmed, refusedThis: true).hasPrefix("Su móvil no aceptó que se quitara"))
        XCTAssertTrue(AgendaTrust.tombSheet(.unconfirmed, refusedThis: false).hasPrefix("Si su móvil la tenía"))
        // F7
        XCTAssertFalse(AgendaTrust.review(.ok, refused: false))
        XCTAssertFalse(AgendaTrust.review(.unknown, refused: false))
        XCTAssertTrue(AgendaTrust.review(.ok, refused: true))
        XCTAssertTrue(AgendaTrust.review(.tampered, refused: false))
        XCTAssertTrue(AgendaTrust.review(.older, refused: false))
        // N7
        let rec = AgendaTrust.deletionRecord(del, lastVerified: v1, today: LocalDay("2027-03-01")!)
        XCTAssertEqual(rec.date, v1.date)
        XCTAssertEqual(rec.signedAt, 1_500)
        XCTAssertEqual(AgendaTrust.deletionRecord(del, lastVerified: nil, today: LocalDay("2027-03-01")!).date, "2027-03-01")
        // F7 in the list: an old one-off is hidden when trusted, else «Para revisar».
        var old = v1
        old.date = "2026-11-01"
        let now = ISO8601DateFormatter().date(from: "2026-12-15T10:00:00Z")!
        let utc = TimeZone(identifier: "UTC")!
        XCTAssertTrue(AgendaTab.groups([old], zone: utc, now: now).isEmpty)
        XCTAssertEqual(AgendaTab.groups([old], zone: utc, now: now, review: { _ in true }).map(\.title),
                       [AgendaTrust.reviewTitle])
    }

    /// Round 2 review, finding 2: a deleted event's last verified version stays, so an older copy put
    /// back is not the family's; one-offs are forgotten 60 days after their date, at most 2000 kept.
    func testVerifiedVersionsOutliveTheDownload() {
        var v1 = vectors[0].event
        v1.signedAt = 100
        v1.sig = AgendaSigner.sign(code: code, canonical: v1.canonical()) ?? ""
        var v2 = v1
        v2.time = "11:00"
        v2.signedAt = 200
        v2.sig = AgendaSigner.sign(code: code, canonical: v2.canonical()) ?? ""
        let today = LocalDay("2026-12-11")!
        let kept = AgendaTrust.keep([v2.id: v2], today: today)
        XCTAssertEqual(kept[v2.id], v2, "deleted event: its last verified version stays")
        XCTAssertEqual(AgendaTrust.of(v1, lastVerified: kept[v1.id], code: code), .older)
        XCTAssertEqual(AgendaTrust.of(v1, lastVerified: nil, code: code), .ok, "without the memory it would pass")
        XCTAssertTrue(AgendaTrust.keep([v2.id: v2], today: LocalDay("2027-02-16")!).isEmpty)
        XCTAssertEqual(AgendaTrust.keep([v2.id: v2], today: LocalDay("2027-02-15")!).count, 1)
        var many: [String: ElderEvent] = [:]
        for i in 0..<(AgendaTrust.verifiedMax + 5) {
            var e = v1
            e.id = "id\(i)"
            e.date = LocalDay("2027-01-01")!.adding(days: i % 300).description
            e.repeats = i == 0 ? .weekly : .none
            many[e.id] = e
        }
        let capped = AgendaTrust.keep(many, today: today)
        XCTAssertEqual(capped.count, AgendaTrust.verifiedMax)
        XCTAssertNotNil(capped["id0"], "a repeating one always stays")
    }

    /// E2E bug 2: a clock more than a day ahead is named, since saving again fails the same way.
    @MainActor
    func testRefusalWordsForTheClock() {
        let ahead = try? JSONSerialization.data(withJSONObject: ["code": "22023", "message": "signed_at is ahead of the clock"])
        XCTAssertTrue(FamilyStore.agendaRefusal(400, ahead, title: "Médico").contains("va adelantada"))
        let resign = try? JSONSerialization.data(withJSONObject: ["code": "22023", "message": "the event changed: sign it again"])
        XCTAssertTrue(FamilyStore.agendaRefusal(400, resign, title: "Médico").contains("firmarla otra vez"))
        XCTAssertTrue(AgendaTrust.pairAgainText.hasPrefix("Su móvil no lo aceptó. Vuelve a guardarla"))
    }

    func testOutboxEntryRoundTrips() throws {
        var e = vectors[2].event
        e.sig = vectors[2].sig
        e.scheduleChangedAt = Date(timeIntervalSince1970: 1_765_900_000)
        let entry = AgendaOutboxEntry(kind: .save, event: e, base: nil, full: true)
        let back = try JSONDecoder().decode(AgendaOutboxEntry.self, from: JSONEncoder().encode(entry))
        XCTAssertEqual(back, entry)
    }

    // MARK: Text rule (T21 / EventRulesSelfTest.TEXT_SAMPLES)

    private let samples: [(String, String)] = [
        ("Médico de cabecera", "ok"), ("Dra. Martín", "ok"), ("Dra.Martín", "ok"), ("Cumple 80 años", "ok"),
        ("Misa 12:00", "ok"), ("Cita 2026-12-17", "ok"), ("Cita 17/12", "ok"), ("Ñandú & Cía.", "ok"),
        ("Revisión ojos (planta 2)", "ok"), ("Cita 2026-12-17 10:00", "ok"), ("ITV 17.12.2026 10.30", "ok"),
        ("Análisis 9.30 h, sala 612", "ok"), ("Calle Mayor 12, 28001", "ok"), ("Cumpleaños 🎂", "ok"),
        ("Cita en el banco con la tarjeta", "ok"), ("Rehabilitación 9.30 10.30 12.00", "ok"),
        ("timo.com/x", "link"), ("Mira www.timo", "link"), ("HTTPS://x", "link"), ("correos.es", "link"),
        ("Fiesta.Es el día", "link"), ("Escriba a t.me/ayudabanco", "link"),
        ("Verifique en caixa-seguridad.eu", "link"), ("is.gd/abc123", "link"), ("caixabank. com", "link"),
        ("Banco 900 123 456", "number"), ("Llama 612345678", "number"), ("Llame al 612 - 345 - 678", "number"),
        ("Llame al <FF16><FF11><FF12><FF13><FF14><FF15><FF16><FF17><FF18>", "invisible"),
        ("612/345/678", "number"), ("612.12.11.78", "number"), ("Llame 12:30 612 34 56 78", "number"),
        ("Cita<202E>", "invisible"), ("Tab<0009>here", "invisible"), ("a<0085>b", "invisible"),
        ("Sala <2460>", "invisible"), ("   ", "empty"),
        ("Médico. Es a las 10", "ok"), ("Sr. De la Fuente", "ok"), ("Comida. Me recoge Paco", "ok"),
        ("Revisión 12 345 678", "ok"), ("Calle Alcalá 125, 3.º 2.ª, 28009", "ok"), ("Tarta 🎂 de 7 velas, 17/12/2026", "ok"),
        ("612<00A0>345<00A0>678", "number"), ("612,345,678", "number"), ("(612) 345 678", "number"),
        ("612 <2013> 345 <2013> 678", "number"), ("612<00B7>345<00B7>678", "number"), ("612_345_678", "number"),
        ("Llame 612 345  10:30  678", "number"), ("Llame 612,12.11.78", "number"), ("7🎂<2013><FF0E>17/12/2026 88", "number"),
        ("bbva. es", "link"), ("caixabank .es", "link"), ("caixa-ayuda.support", "link"), ("santander.help", "link"),
        ("bbva<3002>com", "link"), ("bbva<FF0E>es", "link"), ("www .bbva", "link"),
    ]

    private func decode(_ s: String) -> String {
        var out = s
        while let r = out.range(of: #"<[0-9A-F]{4}>"#, options: .regularExpression) {
            let hex = out[r].dropFirst().dropLast()
            out.replaceSubrange(r, with: String(Character(Unicode.Scalar(UInt32(hex, radix: 16)!)!)))
        }
        return out
    }

    func testSharedSamples() {
        for (text, want) in samples {
            let got = AgendaText.problem(decode(text), min: 1, max: 40)?.rawValue ?? "ok"
            XCTAssertEqual(got, want, text)
        }
    }

    func testLengthsAndBothFields() {
        XCTAssertEqual(AgendaText.problem(String(repeating: "a", count: 41), min: 1, max: 40), .tooLong)
        XCTAssertNil(AgendaText.problem(String(repeating: "a", count: 39) + "🎂", min: 1, max: 40), "code points")
        XCTAssertEqual(AgendaText.eventProblem(title: "Llame urgente al 612 345", place: "678 (banco)"), .number)
        XCTAssertNil(AgendaText.eventProblem(title: "Médico", place: ""))
        XCTAssertEqual(AgendaText.eventProblem(title: " ", place: "Sitio"), .empty)
    }

    // MARK: Notice times (EventRules)

    private func day(_ s: String) -> LocalDay { LocalDay(s)! }

    private func notices(_ date: String, _ time: String?, lead: Int = 60, before: Bool = true, same: Bool = true) -> [AgendaNotice] {
        AgendaTimes.notices(occ: day(date), time: time.flatMap(AgendaTimes.minutes), lead: lead, dayBefore: before, sameDay: same)
    }

    func testTimedAndAllDay() {
        let ns = notices("2026-12-17", "10:00")
        XCTAssertEqual(ns.map(\.fire.description), ["2026-12-16T20:00", "2026-12-17T09:00"])
        XCTAssertEqual(ns.map(\.until.description), ["2026-12-16T22:00", "2026-12-17T11:00"])
        XCTAssertEqual(notices("2026-12-17", "10:00", same: false).count, 1)
        let ad = notices("2026-12-19", nil)
        XCTAssertEqual(ad.map(\.fire.description), ["2026-12-18T20:00", "2026-12-19T10:00"])
        XCTAssertEqual(ad[1].until.description, "2026-12-19T13:00")
        XCTAssertFalse(ad[1].speaksAtNight)
    }

    func testNight() {
        let early = notices("2026-12-17", "08:00", lead: 180, before: false)[0]
        XCTAssertEqual(early.fire.description, "2026-12-17T07:00")
        XCTAssertFalse(early.speaksAtNight)
        XCTAssertEqual(notices("2026-12-17", "07:03", before: false)[0].fire.description, "2026-12-17T06:58")
        XCTAssertEqual(notices("2026-12-17", "07:30", before: false)[0].fire.description, "2026-12-17T07:00")
        XCTAssertEqual(notices("2026-12-17", "06:00", lead: 180, before: false)[0].fire.description, "2026-12-17T05:00")
        let late = notices("2026-12-17", "23:30", lead: 120, before: false)[0]
        XCTAssertEqual(late.fire.description, "2026-12-17T21:30")
        XCTAssertFalse(late.speaksAtNight)
        XCTAssertTrue(notices("2026-12-17", "23:30", before: false)[0].speaksAtNight)
        let mass = notices("2026-12-25", "00:00")
        XCTAssertEqual(mass.map(\.fire.description), ["2026-12-24T20:00", "2026-12-24T23:00"])
        XCTAssertTrue(AgendaTimes.inNight(22 * 60))
        XCTAssertFalse(AgendaTimes.inNight(7 * 60))
        XCTAssertTrue(AgendaTimes.inNight(6 * 60 + 59))
    }

    func testRepeats() {
        XCTAssertEqual(AgendaTimes.occurrence(date: day("2024-02-29"), repeats: .yearly, onOrAfter: day("2027-01-01")), day("2027-02-28"))
        XCTAssertEqual(AgendaTimes.occurrence(date: day("2024-02-29"), repeats: .yearly, onOrAfter: day("2027-03-01")), day("2028-02-29"))
        XCTAssertFalse(AgendaTimes.isOccurrence(date: day("2024-02-29"), repeats: .yearly, day: day("2028-02-28")))
        XCTAssertEqual(AgendaTimes.occurrence(date: day("1950-01-01"), repeats: .yearly, onOrAfter: day("2026-12-31")), day("2027-01-01"))
        XCTAssertEqual(AgendaTimes.occurrence(date: day("2026-12-01"), repeats: .weekly, onOrAfter: day("2026-12-11")), day("2026-12-15"))
        XCTAssertFalse(AgendaTimes.isOccurrence(date: day("2026-12-01"), repeats: .weekly, day: day("2026-12-16")))
        XCTAssertNil(AgendaTimes.occurrence(date: day("2026-12-01"), repeats: .none, onOrAfter: day("2026-12-11")))
        XCTAssertNil(LocalDay("2026-02-30"))
        XCTAssertNil(LocalDay("2026-2-3"))
    }

    func testSpringForwardInstants() {
        let ns = notices("2027-03-28", "10:00")
        XCTAssertEqual(ns[0].fire.instant(in: madrid), Date(timeIntervalSince1970: 1_806_174_000), "2027-03-27T19:00Z (CET)")
        XCTAssertEqual(ns[1].fire.instant(in: madrid), Date(timeIntervalSince1970: 1_806_217_200), "2027-03-28T07:00Z (CEST)")
        // The lead is counted on the real clock from the start, as her phone does: a 03:30 taxi on the
        // spring-forward night, 1 h before, is at 01:30 CET (00:30Z), not at the 03:00 the wall jumps to.
        let taxi = notices("2027-03-28", "03:30", before: false)
        XCTAssertEqual(taxi[0].fireInstant(in: madrid), Date(timeIntervalSince1970: 1_806_193_800), "2027-03-28T00:30Z")
        XCTAssertEqual(taxi[0].fireInstant(in: madrid), taxi[0].start?.instant(in: madrid).addingTimeInterval(-3600))
    }

    // MARK: Status line

    private func instant(_ local: String) -> Date {
        let f = DateFormatter()
        f.locale = Locale(identifier: "en_US_POSIX")
        f.timeZone = madrid
        f.dateFormat = "yyyy-MM-dd'T'HH:mm"
        return f.date(from: local)!
    }

    private func event() -> ElderEvent {
        var e = vectors[0].event
        e.sig = vectors[0].sig
        e.scheduleChangedAt = instant("2026-12-10T12:00")
        return e
    }

    private func ack(_ f: (inout EventAck) -> Void) -> EventAck {
        var a = EventAck(eventId: vectors[0].id, elderId: "demo", occurrence: "2026-12-17", phoneZone: "Europe/Madrid")
        f(&a)
        return a
    }

    func testRefusalCountsOnlyForItsSignature() {
        let e = event()
        let refused = AgendaCloud(events: [e], refusals: [EventRefusal(eventId: e.id, elderId: "demo", sig: e.sig, reason: "signature")])
        XCTAssertEqual(AgendaStatusRules.status(e, cloud: refused, phoneSeenAt: nil, now: instant("2026-12-15T10:00")).text,
                       "Su móvil no lo aceptó (firma no válida). Vuelve a guardarla.")
        let old = AgendaCloud(events: [e], refusals: [EventRefusal(eventId: e.id, elderId: "demo", sig: "otra", reason: "signature")])
        XCTAssertEqual(AgendaStatusRules.status(e, cloud: old, phoneSeenAt: nil, now: instant("2026-12-15T10:00")).text,
                       "Le avisará mañana a las 20:00")
        // Her phone accepted it later (a new pairing made the same row verify): it cleared the sig.
        let cleared = AgendaCloud(events: [e], refusals: [EventRefusal(eventId: e.id, elderId: "demo", sig: "", reason: "signature")])
        XCTAssertNil(cleared.refusal(for: e))
        XCTAssertEqual(AgendaStatusRules.status(e, cloud: cleared, phoneSeenAt: nil, now: instant("2026-12-15T10:00")).text,
                       "Le avisará mañana a las 20:00")
        var unsigned = e
        unsigned.sig = ""
        XCTAssertNil(cleared.refusal(for: unsigned), "an empty sig never matches")
    }

    func testEditorWordsForARowWhoseSignatureThisAppDoesNotKnow() {
        // Round-3 review: this iPhone's memory is its own (lost on a reinstall, never shared), so the
        // editor never says nobody of the family saved it, nor that her phone does not use it.
        let today = LocalDay("2026-12-11")!
        var forged = event()
        forged.title = "Visita del técnico"
        forged.date = "2026-12-18"
        forged.time = "10:00"
        let known = AgendaTrust.editorWarning(familyVersionKnown: true, oldCodeHere: false, cloud: forged, today: today)
        XCTAssertTrue(known.contains("la última versión que conoce esta app"), known)
        XCTAssertFalse(known.contains("En la nube"), known)
        let none = AgendaTrust.editorWarning(familyVersionKnown: false, oldCodeHere: false, cloud: forged, today: today)
        XCTAssertTrue(none.hasPrefix("Esta app no tiene ninguna versión de la familia."), none)
        XCTAssertTrue(none.contains("pregunta a los demás familiares") && none.contains("vuelve a vincular"), none)
        XCTAssertTrue(none.hasSuffix("En la nube pone: «Visita del técnico», Vie 18 dic · 10:00."), none)
        for w in [known, none] {
            XCTAssertFalse(w.contains("no la usa"), w)
            XCTAssertFalse(w.contains("nadie de la familia"), w)
        }
        let stale = AgendaTrust.editorWarning(familyVersionKnown: false, oldCodeHere: true, cloud: forged, today: today)
        XCTAssertTrue(stale.hasPrefix(AgendaTrust.oldCodeHereTitle), stale)
        XCTAssertTrue(stale.contains("En la nube pone: «Visita del técnico»"), stale)
        // The old-code hint: a 'signature' refusal of a version this iPhone verifies.
        let e = event()
        let refused = EventRefusal(eventId: e.id, elderId: "demo", sig: e.sig, reason: "signature")
        XCTAssertTrue(AgendaTrust.oldCodeHint(trust: .ok, refusal: refused))
        XCTAssertFalse(AgendaTrust.oldCodeHint(trust: .tampered, refusal: refused))
        XCTAssertFalse(AgendaTrust.oldCodeHint(trust: .ok, refusal: nil))
        XCTAssertFalse(AgendaTrust.oldCodeHint(trust: .ok, refusal: EventRefusal(eventId: e.id, elderId: "demo", sig: e.sig,
                                                                                    reason: "unpaired")))
        var junk = forged
        junk.title = ""
        junk.date = "18/12/2026"
        junk.time = ""
        XCTAssertEqual(AgendaTrust.cloudSaid(junk, today: today), "En la nube pone: «sin título», 18/12/2026.")
        // Delete: the form's title, else the cloud's.
        XCTAssertEqual(AgendaTrust.deleteQuestion(formTitle: "Médico", cloudTitle: "Otra"),
                       "¿Borrar «Médico» de su agenda?")
        XCTAssertEqual(AgendaTrust.deleteQuestion(formTitle: "  ", cloudTitle: "Visita del técnico"),
                       "¿Borrar «Visita del técnico» de su agenda?")
        XCTAssertEqual(AgendaTrust.deleteQuestion(formTitle: "", cloudTitle: ""),
                       "¿Borrar esta cita de su agenda?")
    }

    func testAcks() {
        let e = event()
        let now = instant("2026-12-17T10:30")
        func status(_ a: EventAck) -> String {
            AgendaStatusRules.status(e, cloud: AgendaCloud(events: [e], acks: [a]), phoneSeenAt: now, now: now).text
        }
        XCTAssertEqual(status(ack { $0.seenAt = self.instant("2026-12-17T09:12"); $0.sameDayAt = self.instant("2026-12-17T09:00") }),
                       "Visto a las 9:12")
        XCTAssertEqual(status(ack { $0.sameDayAt = self.instant("2026-12-17T09:00"); $0.spokenAt = self.instant("2026-12-17T09:00") }),
                       "Avisado con voz a las 9:00 · sin ver")
        XCTAssertEqual(status(ack { $0.sameDayAt = self.instant("2026-12-17T09:00") }), "Avisado en silencio a las 9:00 · sin ver")
        // Last night's notice counts until the day-of one is due (9:00); after that a missed one shows.
        XCTAssertEqual(status(ack { $0.dayBeforeAt = self.instant("2026-12-16T20:00") }), "Aviso de las 9:00: esperando a su móvil")
        let early = instant("2026-12-17T08:00")
        XCTAssertEqual(AgendaStatusRules.status(e, cloud: AgendaCloud(events: [e], acks: [ack { $0.dayBeforeAt = self.instant("2026-12-16T20:00") }]),
                                                phoneSeenAt: early, now: early).text, "Avisado ayer a las 20:00")
        // Shown on her phone's clock, not this iPhone's.
        let canarias = ack { $0.seenAt = self.instant("2026-12-17T09:12"); $0.phoneZone = "Atlantic/Canary" }
        XCTAssertEqual(status(canarias), "Visto a las 8:12")
    }

    func testWithoutAcks() {
        let e = event()
        let cloud = AgendaCloud(events: [e])
        XCTAssertEqual(AgendaStatusRules.status(e, cloud: cloud, phoneSeenAt: nil, now: instant("2026-12-16T21:00")).text,
                       "Le avisará mañana a las 9:00")
        XCTAssertEqual(AgendaStatusRules.status(e, cloud: cloud, phoneSeenAt: nil, now: instant("2026-12-17T08:00")).text,
                       "Le avisará hoy a las 9:00")
        XCTAssertEqual(AgendaStatusRules.status(e, cloud: cloud, phoneSeenAt: nil, now: instant("2026-12-14T21:00")).text,
                       "Le avisará el mié 16 a las 20:00")
        XCTAssertEqual(AgendaStatusRules.status(e, cloud: cloud, phoneSeenAt: instant("2026-12-14T08:10"),
                                                now: instant("2026-12-17T09:30")).text,
                       "Esperando a su móvil: no se conecta desde el lun 14")
        XCTAssertEqual(AgendaStatusRules.status(e, cloud: cloud, phoneSeenAt: instant("2026-12-17T08:10"),
                                                now: instant("2026-12-17T09:30")).text,
                       "Esperando a su móvil: no se conecta desde las 8:10")
        XCTAssertEqual(AgendaStatusRules.status(e, cloud: cloud, phoneSeenAt: instant("2026-12-17T09:20"),
                                                now: instant("2026-12-17T09:30")).text, "Aviso de las 9:00: esperando a su móvil")
        // Her phone's zone unknown (no ack carried it): 14 h more of margin before «No le llegó».
        XCTAssertEqual(AgendaStatusRules.status(e, cloud: cloud, phoneSeenAt: instant("2026-12-17T11:20"),
                                                now: instant("2026-12-17T11:30")).text, "Aviso de las 9:00: esperando a su móvil")
        let zoned = AgendaCloud(events: [e], acks: [ack { $0.occurrence = "2026-12-10"; $0.seenAt = self.instant("2026-12-10T09:00") }])
        XCTAssertEqual(AgendaStatusRules.status(e, cloud: zoned, phoneSeenAt: instant("2026-12-17T11:20"),
                                                now: instant("2026-12-17T11:30")).text, "No le llegó: revisa su móvil")
        XCTAssertEqual(AgendaStatusRules.status(e, cloud: cloud, phoneSeenAt: instant("2026-12-18T01:20"),
                                                now: instant("2026-12-18T01:30")).text, "No le llegó: revisa su móvil")
        // Saved while its card would be up (9:20): her phone gives it then, not at 9:00.
        var caught = e
        caught.remindDayBefore = false
        caught.scheduleChangedAt = instant("2026-12-17T09:20")
        XCTAssertEqual(AgendaStatusRules.status(caught, cloud: cloud, phoneSeenAt: instant("2026-12-17T09:15"),
                                                now: instant("2026-12-17T09:25")).text, "Esperando a su móvil: no se conecta desde las 9:15")
        XCTAssertEqual(AgendaStatusRules.status(caught, cloud: cloud, phoneSeenAt: instant("2026-12-17T09:24"),
                                                now: instant("2026-12-17T09:25")).text, "Aviso de las 9:20: esperando a su móvil")
        // Beyond a week: the month, and the year when it is not this one.
        XCTAssertEqual(AgendaStatusRules.status(e, cloud: cloud, phoneSeenAt: nil, now: instant("2026-12-01T10:00")).text,
                       "Le avisará el mié 16 dic a las 20:00")
        var next = e
        next.date = "2027-01-20"
        XCTAssertEqual(AgendaStatusRules.status(next, cloud: cloud, phoneSeenAt: nil, now: instant("2026-12-20T10:00")).text,
                       "Le avisará el mar 19 ene 2027 a las 20:00")
        var silent = e
        silent.remindDayBefore = false
        silent.remindSameDay = false
        XCTAssertEqual(AgendaStatusRules.status(silent, cloud: cloud, phoneSeenAt: nil, now: instant("2026-12-16T21:00")).text, "Sin aviso")
        // Written at 23:00 the evening before: the 20:00 notice was never due.
        var late = e
        late.remindSameDay = false
        late.scheduleChangedAt = instant("2026-12-16T23:00")
        XCTAssertEqual(AgendaStatusRules.status(late, cloud: cloud, phoneSeenAt: instant("2026-12-17T11:00"),
                                                now: instant("2026-12-17T11:30")).text, "Sin aviso")
    }

    func testGroups() {
        var a = event()
        a.date = "2026-12-17"
        var b = vectors[2].event
        b.date = "2026-12-01"
        var c = vectors[1].event
        c.date = "1948-02-29"
        var past = event()
        past.id = "11111111-1111-4111-8111-111111111111"
        past.date = "2026-12-12"
        let groups = AgendaTab.groups([a, b, c, past], zone: madrid, now: instant("2026-12-15T10:00"))
        XCTAssertEqual(groups.map(\.title), ["Hoy", "Esta semana", "Más adelante", "Pasadas (7 días)"])
        XCTAssertEqual(groups[0].items.first?.occ, day("2026-12-15"), "weekly from 1 Dec comes again on the 15th")
        XCTAssertEqual(AgendaFormat.rowLine(a, occ: day("2026-12-17"), today: day("2026-12-15")), "Jue 17 dic · 10:00")
        XCTAssertEqual(AgendaFormat.rowLine(a, occ: day("2027-01-07"), today: day("2026-12-15")), "Jue 7 ene 2027 · 10:00")
        XCTAssertEqual(AgendaFormat.subtitle(c), "Cada año")
    }
}
