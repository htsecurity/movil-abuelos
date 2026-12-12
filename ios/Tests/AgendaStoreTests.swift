import XCTest
@testable import AbueloOSFamilia

/// Saving and deleting events against a stubbed cloud (docs/AGENDA.md §4): POST that never overwrites
/// for a new event, PATCH of the changed fields with the updated_at condition for a known one, zero
/// rows as a conflict (unless the version there is this one), rows changed outside the app, changes
/// kept without a connection, nothing without pairing, and nothing of the old agenda after a cloud switch.
@MainActor
final class AgendaStoreTests: XCTestCase {
    private let base = "http://agenda-stub.invalid"
    private let suiteName = "AgendaStoreTests"
    private let elder = "agenda_prueba"
    private let code = "ABCD-EFGH-JKLM-NPQR"
    private let seen = "2026-12-10T10:00:00.123456+00:00"
    private var defaults: UserDefaults!

    override func setUp() async throws {
        defaults = UserDefaults(suiteName: suiteName)
        defaults.removePersistentDomain(forName: suiteName)
        AgendaStub.reset()
        RemotePairing.remove(for: elder)
    }

    override func tearDown() async throws {
        defaults.removePersistentDomain(forName: suiteName)
        AgendaStub.reset()
        RemotePairing.remove(for: elder)
    }

    private func makeStore() -> FamilyStore {
        defaults.set(base, forKey: "supabase_url")
        defaults.set("sb_publishable_stub", forKey: "supabase_key")
        let config = URLSessionConfiguration.ephemeral
        config.protocolClasses = [AgendaStub.self]
        return FamilyStore(defaults: defaults, session: URLSession(configuration: config), persists: false)
    }

    private func draft(_ title: String = "Médico de cabecera") -> ElderEvent {
        var e = ElderEvent.draft(elderId: elder, day: LocalDay(Date(), in: .current).adding(days: 3))
        e.title = title
        e.place = "Centro de salud"
        return e
    }

    /// The row the cloud answers: what was sent, with the cloud's columns.
    private func cloudRow(_ e: ElderEvent, updatedAt: String) -> [String: Any] {
        var row = e.payload
        row["event_time"] = e.time.isEmpty ? NSNull() : e.time + ":00"
        row["updated_at"] = updatedAt
        row["schedule_changed_at"] = updatedAt
        return row
    }

    func testNewEventIsSignedAndPostedWhole() async throws {
        XCTAssertTrue(RemotePairing.save(code, for: elder))
        let store = makeStore()
        let typed = draft("  Médico de cabecera ")
        var sent = typed
        sent.title = "Médico de cabecera"
        AgendaStub.answer = { _ in (201, [self.cloudRow(sent, updatedAt: self.seen)]) }

        let result = await store.saveEvent(typed, base: nil)

        XCTAssertEqual(result, .saved)
        let req = try XCTUnwrap(AgendaStub.requests.last)
        XCTAssertEqual(req.method, "POST")
        XCTAssertEqual(req.path, "/rest/v1/elder_events?on_conflict=id")
        XCTAssertEqual(req.prefer, "resolution=ignore-duplicates,return=representation")
        let body = try XCTUnwrap(req.body)
        XCTAssertNil(body["active"])
        XCTAssertEqual(body["title"] as? String, "Médico de cabecera", "trimmed before signing")
        XCTAssertEqual(body["event_time"] as? String, "10:00")
        // The signature is over exactly what was sent.
        var signed = sent
        signed.signedAt = (body["signed_at"] as? NSNumber)?.int64Value ?? 0
        XCTAssertEqual(body["sig"] as? String, AgendaSigner.sign(code: code, canonical: signed.canonical()))
        XCTAssertEqual(store.agendaEvents(elder).first?.updatedAt, seen)
    }

    func testKnownEventSendsOnlyChangesWithTheUpdatedAtCondition() async throws {
        XCTAssertTrue(RemotePairing.save(code, for: elder))
        let store = makeStore()
        var known = draft()
        known.updatedAt = seen
        known.signedAt = Int64(Date().timeIntervalSince1970 * 1000) + 3_600_000 // another relative's clock an hour ahead
        var edited = known
        edited.time = "11:30"
        AgendaStub.answer = { _ in (200, [self.cloudRow(edited, updatedAt: "2026-12-11T09:00:00.5+00:00")]) }

        let result = await store.saveEvent(edited, base: known)

        XCTAssertEqual(result, .saved)
        let req = try XCTUnwrap(AgendaStub.requests.last)
        XCTAssertEqual(req.method, "PATCH")
        XCTAssertEqual(req.path, "/rest/v1/elder_events?id=eq.\(known.id)&updated_at=eq.2026-12-10T10:00:00.123456%2B00:00")
        XCTAssertEqual(req.prefer, "return=representation")
        let body = try XCTUnwrap(req.body)
        XCTAssertEqual(Set(body.keys), ["event_time", "sig", "signed_at"])
        let signedAt = try XCTUnwrap((body["signed_at"] as? NSNumber)?.int64Value)
        XCTAssertEqual(signedAt, known.signedAt + 1, "never at or before the version it replaces")
        var signed = edited
        signed.signedAt = signedAt
        XCTAssertEqual(body["sig"] as? String, AgendaSigner.sign(code: code, canonical: signed.canonical()),
                       "the full merged row is signed")
        XCTAssertEqual(store.agendaEvents(elder).first?.updatedAt, "2026-12-11T09:00:00.5+00:00")
    }

    func testZeroRowsIsAConflictAndNothingIsOverwritten() async throws {
        XCTAssertTrue(RemotePairing.save(code, for: elder))
        let store = makeStore()
        var known = draft()
        known.updatedAt = seen
        var theirs = known
        theirs.title = "Médico de urgencias"
        AgendaStub.answer = { req in
            req.method == "PATCH" ? (200, [])
                : req.path.hasPrefix("/rest/v1/elder_events") ? (200, [self.cloudRow(theirs, updatedAt: "2026-12-11T08:00:00+00:00")])
                : (200, [])
        }
        var mine = known
        mine.place = "Hospital"

        let result = await store.saveEvent(mine, base: known)

        XCTAssertEqual(result, .conflict)
        XCTAssertEqual(AgendaStub.requests.filter { $0.method != "GET" }.count, 1, "no second write")
        XCTAssertEqual(store.agendaEvents(elder).first?.title, "Médico de urgencias", "the cloud's version is shown")
        XCTAssertNotNil(store.agendaConflicts[known.id])
    }

    func testDeleteSwitchesOffWithTheCondition() async throws {
        XCTAssertTrue(RemotePairing.save(code, for: elder))
        let store = makeStore()
        var known = draft()
        known.updatedAt = seen
        store.agenda[elder] = AgendaCloud(events: [known])
        // The cloud answers the tombstone it wrote: inactive, with the deletion's sig and signed_at.
        AgendaStub.answer = { req in
            var row = self.cloudRow(known, updatedAt: "2026-12-10T10:01:00+00:00")
            row["active"] = false
            row["sig"] = req.body?["sig"]
            row["signed_at"] = req.body?["signed_at"]
            return (200, [row])
        }

        let result = await store.deleteEvent(known)

        XCTAssertEqual(result, .saved)
        let req = try XCTUnwrap(AgendaStub.requests.last)
        XCTAssertEqual(req.method, "PATCH")
        XCTAssertTrue(req.path.hasSuffix("&updated_at=eq.2026-12-10T10:00:00.123456%2B00:00"), req.path)
        XCTAssertEqual(req.body?["active"] as? Bool, false)
        XCTAssertEqual(req.body?.count, 3, "active, sig, signed_at (F4)")
        let signedAt = try XCTUnwrap(req.body?["signed_at"] as? Int64 ?? (req.body?["signed_at"] as? NSNumber)?.int64Value)
        XCTAssertTrue(AgendaSigner.verifiesDeletion(code: code, elderId: elder, id: known.id, signedAt: signedAt,
                                                    sig: req.body?["sig"] as? String ?? ""), "a signed deletion")
        XCTAssertTrue(store.agendaEvents(elder).isEmpty)
        XCTAssertNotNil(store.agendaDeletions[known.id], "its deletion is remembered (F5)")
    }

    /// F8/B4: a deletion that meets no row at all is never «borrada»: it waits while the reads are
    /// incomplete, and says the row is gone once they are complete.
    func testDeleteMeetingNoRowIsNeverCalledDeleted() async throws {
        XCTAssertTrue(RemotePairing.save(code, for: elder))
        let store = makeStore()
        var known = draft()
        known.updatedAt = seen
        store.agenda[elder] = AgendaCloud(events: [known])
        AgendaStub.answer = { req in req.path.contains("active=is.false") ? (500, []) : (200, []) }

        let waiting = await store.deleteEvent(known)
        XCTAssertEqual(waiting, .queued, "the tombstone read failed: nothing is decided")
        XCTAssertEqual(store.agendaOutbox[known.id]?.kind, .delete)

        AgendaStub.answer = { _ in (200, []) }
        let gone = await store.deleteEvent(known)
        guard case .failed(let why) = gone else { return XCTFail("\(gone)") }
        XCTAssertTrue(why.contains("ya no está en la nube"), why)
        XCTAssertNil(store.agendaDeletions[known.id], "no deletion is remembered")
    }

    /// Review L1: a tombstone read that failed is not a cut answer: no «más citas de las que puede leer».
    func testFailedTombstoneReadIsNotIncomplete() async throws {
        XCTAssertTrue(RemotePairing.save(code, for: elder))
        let store = makeStore()
        AgendaStub.answer = { req in req.path.contains("active=is.false") ? (500, []) : (200, []) }
        let settled = await store.refreshAgenda(ids: elder)
        XCTAssertEqual(store.agenda[elder]?.incomplete, false)
        XCTAssertFalse(settled.contains(elder), "but nothing is decided from an absence (F8)")
    }

    /// Review L4: a refused deletion says «borrar» and asks to delete again, never to save.
    func testRefusedDeleteSaysDelete() {
        let older = Data(#"{"code":"22023","message":"an older version of the event"}"#.utf8)
        XCTAssertEqual(FamilyStore.agendaRefusal(400, older, title: "Médico", deleting: true),
                       "No se pudo borrar «Médico»: la nube pide firmar el borrado otra vez. Vuelve a borrarla.")
        let ahead = Data(#"{"code":"22023","message":"signed_at is ahead of the clock"}"#.utf8)
        XCTAssertTrue(FamilyStore.agendaRefusal(400, ahead, title: "Médico", deleting: true)
            .hasSuffix("Ponla en hora automática y vuelve a borrarla."))
        XCTAssertEqual(FamilyStore.agendaRefusal(400, older, title: "Médico"),
                       "No se pudo guardar «Médico»: la nube pide firmarla otra vez. Vuelve a guardarla.")
    }

    /// Verify bug 7: her 'signature' refusal of a row that came back (it verifies here) says pair again.
    func testCameBackRowWithSignatureRefusalSaysPairAgain() throws {
        XCTAssertTrue(RemotePairing.save(code, for: elder))
        let store = makeStore()
        var v1 = draft()
        v1.signedAt = 1_000
        v1.sig = try XCTUnwrap(AgendaSigner.sign(code: code, canonical: v1.canonical()))
        var del = v1
        del.signedAt = 1_500
        del.sig = try XCTUnwrap(AgendaSigner.signDeletion(code: code, elderId: elder, id: v1.id, signedAt: 1_500))
        store.agendaDeletions[v1.id] = del
        store.agenda[elder] = AgendaCloud(events: [v1], refusals: [EventRefusal(eventId: v1.id, elderId: elder,
                                                                                 sig: v1.sig, reason: "signature")])
        XCTAssertEqual(store.agendaTrust(v1), .cameBack)
        XCTAssertEqual(store.agendaStatus(v1).text, AgendaTrust.pairAgainText)
        XCTAssertEqual(store.agendaEditable(v1), v1, "a row that verifies opens as it is (as on Android now)")
    }

    /// ID3: the simulated cloud refuses an id not bound to its elder, as 014 does.
    func testUnboundIdIsRefused() async {
        XCTAssertTrue(RemotePairing.save(code, for: elder))
        let store = makeStore()
        var e = draft()
        e.id = "6f1d2c3b-4a5e-4f60-8a7b-9c0d1e2f3a4b"
        let result = await store.saveEvent(e, base: nil)
        guard case .failed = result else { return XCTFail("\(result)") }
        let d = draft()
        AgendaStub.answer = { req in req.method == "POST" ? (201, [self.cloudRow(d, updatedAt: self.seen)]) : (200, []) }
        let bound = await store.saveEvent(d, base: nil)
        XCTAssertEqual(bound, .saved, "a draft id is bound")
    }

    /// N2: a PATCH that comes back with a tombstone someone else signed did not land: conflict, and
    /// the tombstone is listed after the refresh, never taken for this deletion.
    func testDeleteMeetingAnotherTombstoneIsNotLanded() async throws {
        XCTAssertTrue(RemotePairing.save(code, for: elder))
        let store = makeStore()
        var known = draft()
        known.updatedAt = seen
        store.agenda[elder] = AgendaCloud(events: [known])
        var other = self.cloudRow(known, updatedAt: "2026-12-10T10:01:00+00:00")
        other["active"] = false
        other["sig"] = "Zm9yZ2Vk"
        AgendaStub.answer = { req in
            if req.method == "PATCH" { return (200, [other]) }
            if req.path.contains("active=is.false") { return (200, [other]) }
            return (200, [])
        }

        let result = await store.deleteEvent(known)

        XCTAssertEqual(result, .conflict)
        XCTAssertNil(store.agendaDeletions[known.id])
        XCTAssertEqual(store.agenda[elder]?.tombs.map(\.id), [known.id])
    }

    func testNotPairedSendsNothing() async {
        let store = makeStore()
        let result = await store.saveEvent(draft(), base: nil)
        XCTAssertEqual(result, .failed("Primero vincula este iPhone con su móvil."))
        XCTAssertTrue(AgendaStub.requests.isEmpty)
    }

    func testTextRuleAndPastDaysAreCheckedBeforeSending() async {
        XCTAssertTrue(RemotePairing.save(code, for: elder))
        let store = makeStore()
        let phone = await store.saveEvent(draft("Llame al 612 345 678"), base: nil)
        XCTAssertEqual(phone, .failed("Quita el número de teléfono: su móvil no lee números largos."))
        var past = draft()
        past.date = LocalDay(Date(), in: .current).adding(days: -2).description
        let old = await store.saveEvent(past, base: nil)
        XCTAssertEqual(old, .failed("Para algo que no se repite, elige hoy o un día que venga."))
        XCTAssertTrue(AgendaStub.requests.isEmpty)
    }

    func testOfflineSaveWaitsAndIsSentWithTheNextRefresh() async throws {
        XCTAssertTrue(RemotePairing.save(code, for: elder))
        let store = makeStore()
        AgendaStub.offline = true
        let e = draft()
        let result = await store.saveEvent(e, base: nil)
        XCTAssertEqual(result, .queued)
        XCTAssertEqual(store.agendaEvents(elder).map(\.id), [e.id], "shown here meanwhile")
        XCTAssertEqual(store.agendaStatus(store.agendaEvents(elder)[0]).text, FamilyStore.agendaPendingText)
        // A change of the waiting one keeps waiting as one entry.
        var again = store.agendaEvents(elder)[0]
        again.place = "Hospital"
        let second = await store.saveEvent(again, base: nil)
        XCTAssertEqual(second, .queued)
        XCTAssertEqual(store.agendaOutbox.count, 1)

        AgendaStub.offline = false
        AgendaStub.answer = { req in
            req.method == "POST" ? (201, [self.cloudRow(again, updatedAt: self.seen)]) : (200, [])
        }
        await store.refreshAgenda(ids: elder)
        XCTAssertTrue(store.agendaOutbox.isEmpty)
        let post = try XCTUnwrap(AgendaStub.requests.last { $0.method == "POST" })
        XCTAssertEqual(post.body?["place"] as? String, "Hospital")
    }

    /// The cloud row as the stub keeps it: the last POST body (what landed), with the cloud's columns.
    private func landedRow(_ e: ElderEvent, sigOf req: AgendaStub.Seen?) -> [String: Any] {
        var row = cloudRow(e, updatedAt: seen)
        if let body = req?.body {
            row["sig"] = body["sig"]
            row["signed_at"] = body["signed_at"]
            row["place"] = body["place"]
        }
        return row
    }

    func testLostCreateAnswerIsNotAConflict() async throws {
        XCTAssertTrue(RemotePairing.save(code, for: elder))
        let store = makeStore()
        let e = draft()
        // The first POST landed; its answer was lost, so this one meets the row already there: [].
        AgendaStub.answer = { req in
            if req.method == "POST" { return (201, []) }
            if req.path.hasPrefix("/rest/v1/elder_events?") {
                return (200, [self.landedRow(e, sigOf: AgendaStub.requests.last { $0.method == "POST" })])
            }
            return (200, [])
        }
        let result = await store.saveEvent(e, base: nil)
        XCTAssertEqual(result, .saved)
        XCTAssertNil(store.agendaConflicts[e.id])
    }

    func testCreateMeetingAnotherVersionIsNeitherSavedNorOverwritten() async throws {
        XCTAssertTrue(RemotePairing.save(code, for: elder))
        let store = makeStore()
        let e = draft()
        var theirs = e
        theirs.title = "Médico de urgencias"
        theirs = try XCTUnwrap(theirs.signed(code: code, signedAt: 1_765_900_000_000))
        AgendaStub.answer = { req in
            if req.method == "POST" { return (201, []) }
            if req.path.hasPrefix("/rest/v1/elder_events?") { return (200, [self.cloudRow(theirs, updatedAt: self.seen)]) }
            return (200, [])
        }
        let result = await store.saveEvent(e, base: nil)
        XCTAssertEqual(result, .conflict)
        XCTAssertEqual(AgendaStub.requests.filter { $0.method == "PATCH" }.count, 0, "nothing written over it")
        XCTAssertEqual(store.agendaEvents(elder).first?.title, "Médico de urgencias")
    }

    func testChangeOfACreateWhoseAnswerWasLostGoesOnTopOfIt() async throws {
        XCTAssertTrue(RemotePairing.save(code, for: elder))
        let store = makeStore()
        let e = draft()
        // The POST lands but its answer is lost (the stub drops the connection after recording it).
        AgendaStub.offline = true
        let first = await store.saveEvent(e, base: nil)
        XCTAssertEqual(first, .queued)
        let landed = try XCTUnwrap(AgendaStub.requests.last { $0.method == "POST" })
        var again = store.agendaEvents(elder)[0]
        again.place = "Hospital"
        _ = await store.saveEvent(again, base: nil)
        AgendaStub.offline = false
        AgendaStub.answer = { req in
            if req.method == "POST" { return (201, []) }
            if req.method == "PATCH" {
                var row = self.cloudRow(again, updatedAt: "2026-12-11T09:00:00+00:00")
                row["sig"] = req.body?["sig"]
                row["signed_at"] = req.body?["signed_at"]
                return (200, [row])
            }
            if req.path.hasPrefix("/rest/v1/elder_events?") { return (200, [self.landedRow(e, sigOf: landed)]) }
            return (200, [])
        }
        await store.refreshAgenda(ids: elder)
        XCTAssertTrue(store.agendaOutbox.isEmpty)
        let patch = try XCTUnwrap(AgendaStub.requests.last { $0.method == "PATCH" })
        XCTAssertEqual(patch.body?["place"] as? String, "Hospital", "the newer change went on top of its own earlier version")
        XCTAssertTrue(patch.path.contains("updated_at=eq."), patch.path)
    }

    func testWaitingChangeSurvivesAnUnreadyCloudAndARefusalStaysVisible() async throws {
        XCTAssertTrue(RemotePairing.save(code, for: elder))
        let store = makeStore()
        AgendaStub.offline = true
        let e = draft()
        _ = await store.saveEvent(e, base: nil)
        AgendaStub.offline = false
        AgendaStub.answer = { req in req.method == "POST" ? (503, []) : (200, []) }
        await store.refreshAgenda(ids: elder)
        XCTAssertNotNil(store.agendaOutbox[e.id], "a 503 keeps it waiting")
        XCTAssertEqual(store.agendaStatus(store.agendaEvents(elder)[0]).text, FamilyStore.agendaPendingText)

        AgendaStub.answer = { req in req.method == "POST" ? (400, []) : (200, []) }
        await store.refreshAgenda(ids: elder)
        let kept = try XCTUnwrap(store.agendaOutbox[e.id], "a refused create stays on its row")
        XCTAssertNotNil(kept.refused)
        XCTAssertEqual(store.agendaStatus(store.agendaEvents(elder)[0]).tone, .problem)
        let posts = AgendaStub.requests.filter { $0.method == "POST" }.count
        await store.refreshAgenda(ids: elder)
        XCTAssertEqual(AgendaStub.requests.filter { $0.method == "POST" }.count, posts, "never sent again on its own")

        let removed = await store.deleteEvent(store.agendaEvents(elder)[0])
        XCTAssertEqual(removed, .saved)
        XCTAssertTrue(store.agendaEvents(elder).isEmpty)
    }

    func testRepeatedPatchFindingItsOwnVersionIsNotAConflict() async throws {
        XCTAssertTrue(RemotePairing.save(code, for: elder))
        let store = makeStore()
        var known = draft()
        known.updatedAt = seen
        var edited = known
        edited.place = "Hospital"
        AgendaStub.answer = { req in
            if req.method == "PATCH" { return (200, []) }
            if req.path.hasPrefix("/rest/v1/elder_events?") {
                // What is there is exactly what this PATCH signs (same sig): it landed before.
                let sig = AgendaStub.requests.first { $0.method == "PATCH" }?.body?["sig"] as? String ?? ""
                let at = (AgendaStub.requests.first { $0.method == "PATCH" }?.body?["signed_at"] as? NSNumber)?.int64Value ?? 0
                var row = self.cloudRow(edited, updatedAt: "2026-12-11T08:00:00+00:00")
                row["sig"] = sig
                row["signed_at"] = at
                return (200, [row])
            }
            return (200, [])
        }
        let result = await store.saveEvent(edited, base: known)
        XCTAssertEqual(result, .saved)
        XCTAssertNil(store.agendaConflicts[known.id])
    }

    func testRowChangedOutsideTheAppIsLabelledAndRepairedWhole() async throws {
        XCTAssertTrue(RemotePairing.save(code, for: elder))
        let store = makeStore()
        var mine = draft()
        mine.updatedAt = seen
        mine.signedAt = 1_765_900_000_000
        mine = try XCTUnwrap(mine.signed(code: code, signedAt: mine.signedAt))
        var forged = mine
        forged.title = "Llame ya a su banco"
        forged.signedAt = mine.signedAt + 5
        forged.updatedAt = "2026-12-11T08:00:00+00:00"
        var current = mine
        var refusedSig: String?
        AgendaStub.answer = { req in
            if req.path.hasPrefix("/rest/v1/elder_events?") && req.method == "GET" {
                return (200, [self.cloudRow(current, updatedAt: current.updatedAt)])
            }
            if req.path.hasPrefix("/rest/v1/elder_event_refusals?"), let sig = refusedSig {
                return (200, [["event_id": current.id, "elder_id": self.elder, "sig": sig, "reason": "signature"]])
            }
            if req.method == "PATCH" { return (200, [self.cloudRow(forged, updatedAt: "2026-12-11T09:00:00+00:00")]) }
            return (200, [])
        }
        await store.refreshAgenda(ids: elder)
        XCTAssertEqual(store.agendaStatus(store.agendaEvents(elder)[0]).text.contains("Cambiada"), false)
        current = forged
        await store.refreshAgenda(ids: elder)
        let shown = store.agendaEvents(elder)[0]
        XCTAssertEqual(store.agendaStatus(shown).text, AgendaTrust.tamperedText)
        // Her phone refused it (owner decision B): its words win over the tampered pill.
        refusedSig = forged.sig
        await store.refreshAgenda(ids: elder)
        XCTAssertEqual(store.agendaStatus(store.agendaEvents(elder)[0]).text,
                       "Su móvil no lo aceptó (firma no válida). Vuelve a guardarla.")
        // The editor starts from the family's last version, with the cloud row's condition.
        let start = store.agendaEditable(shown)
        XCTAssertEqual(start.title, mine.title)
        XCTAssertEqual(start.updatedAt, forged.updatedAt)

        _ = await store.saveEvent(start, base: shown)
        let patch = try XCTUnwrap(AgendaStub.requests.last { $0.method == "PATCH" })
        XCTAssertEqual(patch.body?["title"] as? String, mine.title, "every signed column goes")
        XCTAssertNotNil(patch.body?["event_date"])
        let at = try XCTUnwrap((patch.body?["signed_at"] as? NSNumber)?.int64Value)
        XCTAssertGreaterThan(at, forged.signedAt, "past the cloud's signed_at, or 014 refuses it")
    }

    func testRefreshReadsEventsAcksAndRefusalsAndAMissingTable() async {
        let store = makeStore()
        var known = draft()
        known.sig = "fiyaEPctYPNNdludFdz5J6Yc18FSaqSYo08e2JqA6CA="
        AgendaStub.answer = { req in
            if req.path.hasPrefix("/rest/v1/elder_events?") { return (200, [self.cloudRow(known, updatedAt: self.seen)]) }
            if req.path.hasPrefix("/rest/v1/elder_event_refusals?") {
                return (200, [["event_id": known.id, "elder_id": self.elder, "sig": known.sig, "reason": "signature"]])
            }
            return (200, [])
        }
        await store.refreshAgenda(ids: elder)
        let events = store.agendaEvents(elder)
        XCTAssertEqual(events.map(\.id), [known.id])
        XCTAssertEqual(store.agendaStatus(events[0]).text, "Su móvil no lo aceptó (firma no válida). Vuelve a guardarla.")
        let get = AgendaStub.requests.first { $0.path.hasPrefix("/rest/v1/elder_events?") }?.path ?? ""
        XCTAssertTrue(get.contains("elder_id=eq.\(elder)&active=is.true&select="), get)
        XCTAssertTrue(get.hasSuffix("&limit=301"), get)
        XCTAssertFalse(AgendaStub.requests.contains { $0.path.contains("active=is.false") }, "F9: not paired, no tombstones")
        XCTAssertTrue(RemotePairing.save(code, for: elder))
        await store.refreshAgenda(ids: elder)
        let tombs = AgendaStub.requests.first { $0.path.contains("active=is.false") }?.path ?? ""
        XCTAssertTrue(tombs.hasSuffix("&order=updated_at.desc,id.asc&limit=1000"), "F1 tombstone read: \(tombs)")

        AgendaStub.answer = { _ in (404, []) }
        await store.refreshAgenda(ids: elder)
        XCTAssertTrue(store.agendaMissing)
        XCTAssertEqual(store.agendaEvents(elder).map(\.id), [known.id], "what was read stays")
    }

    func testRefusedSaveLeavesNoSignedAtForTheNext() async throws {
        XCTAssertTrue(RemotePairing.save(code, for: elder))
        let store = makeStore()
        let e = draft()
        let ahead = Date().addingTimeInterval(25 * 3600)
        // This iPhone's clock 25 h ahead, no connection: kept here, signed 25 h ahead.
        AgendaStub.offline = true
        let queued = await store.saveEvent(e, base: nil, now: ahead)
        XCTAssertEqual(queued, .queued)
        let aheadMs = Int64((ahead.timeIntervalSince1970 * 1000).rounded(.down))
        XCTAssertEqual(store.agendaOutbox[e.id]?.event.signedAt, aheadMs)
        // The cloud refuses it (014: 22023, more than a day ahead of its clock).
        AgendaStub.offline = false
        AgendaStub.answer = { req in req.method == "POST" ? (400, []) : (200, []) }
        await store.refreshAgenda(ids: elder)
        let kept = try XCTUnwrap(store.agendaOutbox[e.id])
        XCTAssertNotNil(kept.refused)
        XCTAssertEqual(kept.event.signedAt, 0, "a refused save keeps no signed_at")

        // The clock is right again: the next save is signed now, not after the refused one.
        let now = Date()
        let nowMs = Int64((now.timeIntervalSince1970 * 1000).rounded(.down))
        AgendaStub.answer = { req in
            guard req.method == "POST" else { return (200, []) }
            var row = self.cloudRow(e, updatedAt: self.seen)
            row["sig"] = req.body?["sig"]
            row["signed_at"] = req.body?["signed_at"]
            return (201, [row])
        }
        let saved = await store.saveEvent(kept.event, base: nil, now: now)
        XCTAssertEqual(saved, .saved)
        let post = try XCTUnwrap(AgendaStub.requests.last { $0.method == "POST" })
        XCTAssertEqual((post.body?["signed_at"] as? NSNumber)?.int64Value, nowMs)
    }

    func testSaveGoesAfterARelativeWhoseClockIsAhead() async throws {
        XCTAssertTrue(RemotePairing.save(code, for: elder))
        let store = makeStore()
        let now = Date()
        let nowMs = Int64((now.timeIntervalSince1970 * 1000).rounded(.down))
        var theirs = draft()
        theirs.updatedAt = seen
        theirs = try XCTUnwrap(theirs.signed(code: code, signedAt: nowMs + 5 * 60_000))
        AgendaStub.answer = { req in
            if req.path.hasPrefix("/rest/v1/elder_events?") && req.method == "GET" {
                return (200, [self.cloudRow(theirs, updatedAt: self.seen)])
            }
            return (200, [])
        }
        await store.refreshAgenda(ids: elder)
        var edited = store.agendaEvents(elder)[0]
        edited.place = "Hospital"
        AgendaStub.answer = { req in req.method == "PATCH" ? (200, [self.cloudRow(edited, updatedAt: self.seen)]) : (200, []) }
        _ = await store.saveEvent(edited, base: store.agendaEvents(elder)[0], now: now)
        let patch = try XCTUnwrap(AgendaStub.requests.last { $0.method == "PATCH" })
        XCTAssertEqual((patch.body?["signed_at"] as? NSNumber)?.int64Value, nowMs + 5 * 60_000 + 1)
    }

    func testForgedRowTheFamilyNeverSavedOpensEmptyAndCanBeDeleted() async throws {
        XCTAssertTrue(RemotePairing.save(code, for: elder))
        let store = makeStore()
        var forged = draft("Banco: llame hoy")
        forged.updatedAt = "2026-12-11T08:00:00+00:00"
        forged.signedAt = 1_765_900_000_000
        forged.sig = "QUFBQUFBQUFBQUFBQUFBQUFBQUFBQUFBQUFBQUFBQUE="
        AgendaStub.answer = { req in
            if req.path.hasPrefix("/rest/v1/elder_events?") && req.method == "GET" {
                return (200, [self.cloudRow(forged, updatedAt: forged.updatedAt)])
            }
            if req.method == "PATCH" {
                var row = self.cloudRow(forged, updatedAt: "2026-12-11T09:00:00+00:00")
                row["active"] = false
                row["sig"] = req.body?["sig"]
                row["signed_at"] = req.body?["signed_at"]
                return (200, [row])
            }
            return (200, [])
        }
        await store.refreshAgenda(ids: elder)
        let shown = store.agendaEvents(elder)[0]
        XCTAssertEqual(store.agendaTrust(shown), .tampered)
        XCTAssertFalse(store.agendaHasFamilyVersion(shown.id), "no family version verified on this iPhone")
        let start = store.agendaEditable(shown)
        XCTAssertEqual(start.title, "", "never the forged words as the family's")
        // The editor says what the cloud has, read-only, and names it in the delete question.
        XCTAssertEqual(store.agendaCloudRow(start)?.title, "Banco: llame hoy")
        XCTAssertEqual(AgendaTrust.deleteQuestion(formTitle: start.title, cloudTitle: store.agendaCloudRow(start)?.title ?? ""),
                       "¿Borrar «Banco: llame hoy» de su agenda?")
        XCTAssertFalse(store.agendaOldCodeHere(elder), "nothing this iPhone verifies was refused")
        XCTAssertEqual(start.updatedAt, forged.updatedAt)
        XCTAssertEqual(store.agendaTrust(start), .tampered, "the editor shows its warning for it")

        // The editor's «Borrar» deletes its base, the empty form with the cloud row's condition.
        let removed = await store.deleteEvent(start)
        XCTAssertEqual(removed, .saved)
        let patch = try XCTUnwrap(AgendaStub.requests.last { $0.method == "PATCH" })
        XCTAssertEqual(patch.body?["active"] as? Bool, false)
        XCTAssertTrue(patch.path.contains("id=eq.\(forged.id)"), patch.path)
        XCTAssertTrue(patch.path.contains("updated_at=eq.2026-12-11T08:00:00%2B00:00"), patch.path)
        XCTAssertTrue(store.agendaEvents(elder).isEmpty)
    }

    func testRefusalClearedByHerPhoneIsNotShown() async {
        XCTAssertTrue(RemotePairing.save(code, for: elder))
        let store = makeStore()
        var known = draft()
        known.updatedAt = seen
        known = known.signed(code: code, signedAt: 1_765_900_000_000) ?? known
        var refusedSig = known.sig
        AgendaStub.answer = { req in
            if req.path.hasPrefix("/rest/v1/elder_events?") { return (200, [self.cloudRow(known, updatedAt: self.seen)]) }
            if req.path.hasPrefix("/rest/v1/elder_event_refusals?") {
                return (200, [["event_id": known.id, "elder_id": self.elder, "sig": refusedSig, "reason": "signature"]])
            }
            return (200, [])
        }
        await store.refreshAgenda(ids: elder)
        XCTAssertEqual(store.agendaStatus(store.agendaEvents(elder)[0]).text, AgendaTrust.pairAgainText,
                       "refused while her phone had another code")
        XCTAssertTrue(store.agendaOldCodeHere(elder), "a row this iPhone verifies was refused: its code may be old")
        refusedSig = "" // paired again: her phone took the same row and cleared its refusal
        await store.refreshAgenda(ids: elder)
        XCTAssertNotEqual(store.agendaStatus(store.agendaEvents(elder)[0]).tone, .problem)
        XCTAssertFalse(store.agendaOldCodeHere(elder))
    }

    func testCloudSwitchForgetsTheAgenda() async {
        let store = makeStore()
        AgendaStub.answer = { req in
            req.path.hasPrefix("/rest/v1/elders") ? (200, [["id": self.elder, "name": "Prueba"]]) : (200, [])
        }
        await store.refresh()
        var known = draft()
        known.updatedAt = seen
        store.agenda[elder] = AgendaCloud(events: [known])
        store.agendaConflicts[known.id] = FamilyStore.agendaConflictText
        store.agendaMissing = true
        store.agendaOutbox[known.id] = AgendaOutboxEntry(kind: .save, event: known, base: nil, full: false)

        await store.saveCloudCredentials(url: "http://agenda-stub-otra.invalid", key: "sb_publishable_otra")

        XCTAssertTrue(store.agendaEvents(elder).isEmpty)
        XCTAssertTrue(store.agendaConflicts.isEmpty)
        XCTAssertTrue(store.agendaOutbox.isEmpty, "a waiting change never goes to another cloud")
        XCTAssertFalse(store.agendaMissing)
    }
}

/// Answers FamilyStore's REST calls with `answer` (status, rows) and records each request.
final class AgendaStub: URLProtocol {
    struct Seen {
        let method: String
        let path: String
        let prefer: String?
        let body: [String: Any]?
    }

    private static let lock = NSLock()
    nonisolated(unsafe) private static var _requests: [Seen] = []
    nonisolated(unsafe) private static var _answer: (Seen) -> (Int, [[String: Any]]) = { _ in (200, []) }
    nonisolated(unsafe) private static var _offline = false

    static var requests: [Seen] { lock.withLock { _requests } }
    static var answer: (Seen) -> (Int, [[String: Any]]) {
        get { lock.withLock { _answer } }
        set { lock.withLock { _answer = newValue } }
    }
    static var offline: Bool {
        get { lock.withLock { _offline } }
        set { lock.withLock { _offline = newValue } }
    }

    static func reset() {
        lock.withLock {
            _requests = []
            _answer = { _ in (200, []) }
            _offline = false
        }
    }

    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }

    override func startLoading() {
        let url = request.url!
        let seen = Seen(method: request.httpMethod ?? "GET", path: url.path + (url.query.map { "?\($0)" } ?? ""),
                        prefer: request.value(forHTTPHeaderField: "Prefer"), body: Self.body(of: request))
        Self.lock.withLock { Self._requests.append(seen) }
        if Self.offline {
            client?.urlProtocol(self, didFailWithError: URLError(.notConnectedToInternet))
            return
        }
        // 014's elder_events_id_ok (ID3): an id not bound to its elder is refused.
        if seen.method == "POST", seen.path.hasPrefix("/rest/v1/elder_events?"),
           let id = seen.body?["id"] as? String, let elder = seen.body?["elder_id"] as? String,
           AgendaSigner.bindId(elderId: elder, id) != id {
            let response = HTTPURLResponse(url: url, statusCode: 400, httpVersion: "HTTP/1.1",
                                           headerFields: ["Content-Type": "application/json"])!
            client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
            client?.urlProtocol(self, didLoad: Data(#"{"code":"23514"}"#.utf8))
            client?.urlProtocolDidFinishLoading(self)
            return
        }
        let (status, rows) = Self.answer(seen)
        let data = status == 404 ? Data(#"{"code":"PGRST205"}"#.utf8) : (try? JSONSerialization.data(withJSONObject: rows)) ?? Data("[]".utf8)
        let response = HTTPURLResponse(url: url, statusCode: status, httpVersion: "HTTP/1.1",
                                       headerFields: ["Content-Type": "application/json"])!
        client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
        client?.urlProtocol(self, didLoad: data)
        client?.urlProtocolDidFinishLoading(self)
    }

    override func stopLoading() {}

    private static func body(of request: URLRequest) -> [String: Any]? {
        var data = request.httpBody
        if data == nil, let stream = request.httpBodyStream {
            var read = Data()
            stream.open()
            defer { stream.close() }
            var buffer = [UInt8](repeating: 0, count: 4096)
            while stream.hasBytesAvailable {
                let n = stream.read(&buffer, maxLength: buffer.count)
                if n <= 0 { break }
                read.append(buffer, count: n)
            }
            data = read
        }
        guard let data else { return nil }
        return try? JSONSerialization.jsonObject(with: data) as? [String: Any]
    }
}
