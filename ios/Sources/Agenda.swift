import Foundation

/// How a save or delete of an event ended.
enum AgendaSaveResult: Equatable {
    case saved
    /// No connection: kept on this iPhone and sent with the next refresh.
    case queued
    /// The cloud row changed first (the PATCH matched no row, or not as sent): reloaded, nothing overwritten.
    case conflict
    /// Not sent or refused; the text says why, for the open form.
    case failed(String)
}

// Her agenda (migration 014, docs/AGENDA.md §4): read with every refresh, written one event at a
// time. Only a paired iPhone signs events; her phone shows nothing that does not verify.
extension FamilyStore {
    static let agendaMissingText = "La agenda necesita la migración 014 en la nube: ejecuta las migraciones de backend/supabase/migrations."
    static let agendaConflictText = "Cambió en la nube antes que tu cambio. Toca para revisarlo."
    private static let deletionsKey = "agenda_deletions_v1"
    /// F1: 014 keeps at most 300 active rows per elder; one more back means the answer is incomplete.
    static let activeLimit = 301
    /// F1: refusals and tombstones per elder fit in 900; this many back counts as incomplete.
    static let readLimit = 1000

    static let agendaPendingText = "Pendiente de subir"
    private static let verifiedKey = "agenda_verified_v1"
    private static let outboxKey = "agenda_outbox_v1"

    /// Active events of a grandparent as last read, with the changes waiting here on top.
    func agendaEvents(_ elderId: String) -> [ElderEvent] {
        var out = agenda[elderId]?.events ?? []
        for entry in agendaOutbox.values where entry.event.elderId == elderId {
            out.removeAll { $0.id == entry.event.id }
            if entry.kind == .save { out.append(entry.event) }
        }
        return out
    }

    /// How far the cloud's version of this event is the family's.
    func agendaTrust(_ e: ElderEvent) -> AgendaTrust {
        guard let cloud = agenda[e.elderId]?.events.first(where: { $0.id == e.id }) else { return .unknown }
        return AgendaTrust.of(cloud, lastVerified: agendaVerified[e.id], lastDeletion: agendaDeletions[e.id],
                              code: RemotePairing.code(for: e.elderId))
    }

    /// The listed tombstones of a grandparent (F2), with their state.
    func agendaTombs(_ elderId: String) -> [(ElderEvent, AgendaTrust.Tomb)] {
        let cloud = agenda[elderId] ?? AgendaCloud()
        let code = RemotePairing.code(for: elderId)
        return cloud.tombs.compactMap { t in
            guard agendaOutbox[t.id] == nil else { return nil }
            let refusal = cloud.refusals.first { $0.eventId == t.id }
            let state = AgendaTrust.tomb(t, lastVerified: agendaVerified[t.id], remembered: agendaDeletions[t.id] != nil,
                                         code: code, refusal: refusal)
            return state == .hidden || state == .deleted ? nil : (t, state)
        }
    }

    /// « La última versión que conoce esta app: …» for the OLDER editor, "" when none is kept.
    func agendaLastKnownText(_ id: String) -> String {
        agendaVerified[id].map { " " + AgendaTrust.lastKnown($0, today: LocalDay(Date(), in: .current)) } ?? ""
    }

    /// Her phone's 'deletion' refusal names the very sig of this tombstone (the sheet's wording).
    func agendaTombRefusedHere(_ t: ElderEvent) -> Bool {
        agenda[t.elderId]?.refusals.contains { $0.eventId == t.id && $0.sig == t.sig && $0.reason == "deletion" } ?? false
    }

    /// F7: this active row goes to «Para revisar» (its date is past or unreadable and this iPhone
    /// cannot vouch for it), else nil when hidden or listed as usual is decided by the caller.
    func agendaReview(_ e: ElderEvent) -> Bool {
        let cloud = agenda[e.elderId] ?? AgendaCloud()
        return AgendaTrust.review(agendaTrust(e), refused: cloud.refusal(for: e) != nil)
    }

    /// The version an editor opens: never a cloud row no relative signed. Then the last version
    /// verified here, or an empty form for that event (docs/AGENDA.md §4.3).
    func agendaEditable(_ e: ElderEvent) -> ElderEvent {
        guard agendaOutbox[e.id] == nil, agendaTrust(e) == .tampered else { return e }
        if var last = agendaVerified[e.id] {
            last.updatedAt = e.updatedAt // the PATCH condition is the cloud row of now
            last.scheduleChangedAt = e.scheduleChangedAt
            return last
        }
        var blank = ElderEvent.draft(elderId: e.elderId, day: LocalDay(Date(), in: .current))
        blank.id = e.id
        blank.updatedAt = e.updatedAt
        return blank
    }

    /// This iPhone verified a version of this event once: there is one to put back. Only this iPhone's
    /// memory (lost on a reinstall, never shared with other relatives), so never «nobody of the family saved it».
    func agendaHasFamilyVersion(_ id: String) -> Bool {
        agendaVerified[id] != nil
    }

    /// The row as the cloud has it now, whoever wrote it (nil when not downloaded): for showing only.
    func agendaCloudRow(_ e: ElderEvent) -> ElderEvent? {
        agenda[e.elderId]?.events.first { $0.id == e.id }
    }

    /// Her phone refused, for its signature, a row of this elder that this iPhone verifies (AgendaTrust.oldCodeHint).
    func agendaOldCodeHere(_ elderId: String) -> Bool {
        guard let cloud = agenda[elderId] else { return false }
        return cloud.events.contains { AgendaTrust.oldCodeHint(trust: agendaTrust($0), refusal: cloud.refusal(for: $0)) }
    }

    /// When her phone last reported (telemetry), for the status line.
    func phoneSeenAt(_ elderId: String) -> Date? {
        guard let e = elders.first(where: { $0.id == elderId }), !e.telemetryIsSample else { return nil }
        return e.telemetryUpdatedAt
    }

    func agendaStatus(_ event: ElderEvent, now: Date = Date()) -> AgendaStatus {
        if let waiting = agendaOutbox[event.id] {
            if let why = waiting.refused { return AgendaStatus(text: why, tone: .problem) }
            return AgendaStatus(text: Self.agendaPendingText, tone: .waiting)
        }
        let cloud = agenda[event.elderId] ?? AgendaCloud()
        let trust = agendaTrust(event)
        if trust == .oldCode { return AgendaStatus(text: AgendaTrust.oldCodeText, tone: .problem) }
        // Her phone refused this very row (owner decision B: its words win over the tampered pill).
        // A signature this iPhone verifies: her phone has another code.
        if let r = cloud.refusal(for: event) {
            let pairAgain = r.reason == "signature" && trust.verifiesHere
            return AgendaStatus(text: pairAgain ? AgendaTrust.pairAgainText : r.text, tone: .problem)
        }
        if trust == .tampered { return AgendaStatus(text: AgendaTrust.tamperedText, tone: .problem) }
        if trust == .older { return AgendaStatus(text: AgendaTrust.olderText, tone: .problem) }
        if trust == .cameBack { return AgendaStatus(text: AgendaTrust.cameBackText, tone: .problem) }
        return AgendaStatusRules.status(event, cloud: cloud, phoneSeenAt: phoneSeenAt(event.elderId), now: now)
    }

    /// Cloud switch or reset: nothing of the old agenda stays on this iPhone (nor its waiting changes).
    func forgetAgenda() {
        agenda = [:]
        agendaConflicts = [:]
        agendaMissing = false
        agendaVerified = [:]
        agendaDeletions = [:]
        agendaOutbox = [:]
        saveAgendaLocal()
    }

    /// Reads the verified versions and the waiting changes (FamilyStore.init).
    func loadAgendaLocal() {
        guard let d = agendaDefaults else { return }
        let dec = JSONDecoder()
        if let data = d.data(forKey: Self.verifiedKey), let v = try? dec.decode([String: ElderEvent].self, from: data) {
            agendaVerified = v
        }
        if let data = d.data(forKey: Self.deletionsKey), let v = try? dec.decode([String: ElderEvent].self, from: data) {
            agendaDeletions = v
        }
        if let data = d.data(forKey: Self.outboxKey), let o = try? dec.decode([String: AgendaOutboxEntry].self, from: data) {
            // A refused save keeps no signed_at, also as an older version of the app stored it.
            agendaOutbox = o.mapValues { entry in
                guard entry.refused != nil else { return entry }
                var kept = entry
                kept.event.signedAt = 0
                return kept
            }
        }
    }

    func saveAgendaLocal() {
        guard let d = agendaDefaults else { return }
        let enc = JSONEncoder()
        if let data = try? enc.encode(agendaVerified) { d.set(data, forKey: Self.verifiedKey) }
        if let data = try? enc.encode(agendaDeletions) { d.set(data, forKey: Self.deletionsKey) }
        if let data = try? enc.encode(agendaOutbox) { d.set(data, forKey: Self.outboxKey) }
    }

    /// F5: remembers e as the newest verified record of its event when it verifies and is newer: not
    /// older than the active version kept, strictly newer than the deletion kept.
    private func noteVerified(_ e: ElderEvent) {
        guard let code = RemotePairing.code(for: e.elderId), e.verifies(code: code) else { return }
        if let d = agendaDeletions[e.id], e.signedAt <= d.signedAt { return }
        if let v = agendaVerified[e.id], e.signedAt < v.signedAt { return }
        if agendaVerified[e.id] != e { agendaVerified[e.id] = e }
        if agendaDeletions[e.id] != nil { agendaDeletions[e.id] = nil }
    }

    /// F5/N7: remembers a tombstone's deletion when it verifies here and is newer than the record kept.
    private func noteDeletion(_ t: ElderEvent) {
        guard AgendaSigner.verifiesDeletion(code: RemotePairing.code(for: t.elderId), elderId: t.elderId, id: t.id,
                                            signedAt: t.signedAt, sig: t.sig) else { return }
        let rec = agendaDeletions[t.id] ?? agendaVerified[t.id]
        if let rec, t.signedAt <= rec.signedAt { return }
        agendaDeletions[t.id] = AgendaTrust.deletionRecord(t, lastVerified: agendaVerified[t.id],
                                                           today: LocalDay(Date(), in: .current))
        agendaVerified[t.id] = nil
    }

    // MARK: Reading

    /// F1, per grandparent: every active row (no date filter, limit 301), its refusals (limit 1000)
    /// and, when paired here, its tombstones (limit 1000); the acks of the last days for all. A cloud
    /// without 014 answers 404: the tab says so. A grandparent whose read fails keeps what was read
    /// before; an incomplete one adds what it read and drops nothing (F8).
    /// Returns the grandparents whose active and tombstone reads both came back complete: only for
    /// them may an absence decide anything (F8). Not paired here: never (no tombstone read, F9).
    @discardableResult
    func refreshAgenda(ids: String, sendWaiting: Bool = true) async -> Set<String> {
        let elderIds = ids.split(separator: ",").map(String.init)
        guard !elderIds.isEmpty else { return [] }
        var settled = Set<String>()
        if sendWaiting { await sendAgendaOutbox(elderIds: Set(elderIds)) }
        let today = LocalDay(Date(), in: .current)
        var map = agenda
        var anyRead = false
        for eid in elderIds {
            let e = Self.filterValue(eid)
            let (data, status, error) = await rawRequest(
                "GET", "elder_events?elder_id=eq.\(e)&active=is.true&select=\(ElderEvent.columns)"
                    + "&order=event_date.asc,id.asc&limit=\(Self.activeLimit)", body: nil)
            guard error == nil else { continue }
            if status == 404 { agendaMissing = true; return [] }
            guard (200..<300).contains(status) else { continue }
            anyRead = true
            let old = agenda[eid] ?? AgendaCloud()
            let rows = Self.rows(data).compactMap(ElderEvent.parse).filter { $0.elderId == eid }
            let complete = rows.count < Self.activeLimit
            var events = Array(rows.prefix(Self.activeLimit - 1))
            if !complete {
                let seen = Set(events.map(\.id))
                events += old.events.filter { !seen.contains($0.id) }
            }
            let (refData, refStatus, refError) = await rawRequest(
                "GET", "elder_event_refusals?elder_id=eq.\(e)&select=\(EventRefusal.columns),refused_at"
                    + "&order=refused_at.desc&limit=\(Self.readLimit)", body: nil)
            let refusalsRead = refError == nil && (200..<300).contains(refStatus)
            let refusals = Self.rows(refData).compactMap(EventRefusal.parse).filter { $0.elderId == eid }
            var tombs: [ElderEvent] = []
            var tombsComplete = true
            var tombsRead = false
            if RemotePairing.code(for: eid) != nil {
                let (tData, tStatus, tError) = await rawRequest(
                    "GET", "elder_events?elder_id=eq.\(e)&active=is.false&select=\(ElderEvent.columns)"
                        + "&order=updated_at.desc,id.asc&limit=\(Self.readLimit)", body: nil)
                if tError == nil && (200..<300).contains(tStatus) {
                    tombsRead = true
                    let active = Set(events.map(\.id))
                    tombs = Self.rows(tData).compactMap(ElderEvent.parse).filter { $0.elderId == eid && !active.contains($0.id) }
                    tombsComplete = tombs.count < Self.readLimit
                    if !tombsComplete {
                        let seen = Set(tombs.map(\.id))
                        tombs += old.tombs.filter { !seen.contains($0.id) }
                    }
                } else {
                    tombs = old.tombs
                    tombsComplete = false
                }
            }
            let refusalsComplete = refusalsRead && refusals.count < Self.readLimit
            map[eid] = AgendaCloud(events: events, tombs: tombs,
                                   // A read that failed is not a cut answer (review L1): only one that came back full.
                                   incomplete: !complete || (refusalsRead && !refusalsComplete) || (tombsRead && !tombsComplete),
                                   acks: old.acks,
                                   refusals: refusalsRead ? refusals : old.refusals)
            for ev in events { noteVerified(ev) }
            for t in tombs { noteDeletion(t) }
            if complete && tombsRead && tombsComplete { settled.insert(eid) }
        }
        guard anyRead else { return settled }
        agendaMissing = false
        let (ackData, ackStatus, ackError) = await rawRequest(
            "GET", "elder_event_acks?elder_id=in.(\(ids))&occurrence_date=gte.\(today.adding(days: -8))"
                + "&select=\(EventAck.columns)&order=occurrence_date.desc", body: nil)
        if ackError == nil && (200..<300).contains(ackStatus) {
            let acks = Self.rows(ackData).compactMap(EventAck.parse)
            for eid in elderIds where map[eid] != nil { map[eid]?.acks = acks.filter { $0.elderId == eid } }
        }
        if map != agenda { agenda = map }
        // The last verified records stay after an event leaves the download (a deleted version put
        // back, or an older one, must not count as the family's), pruned by their own dates (N7).
        let kept = AgendaTrust.keep(agendaVerified, today: today)
        if kept != agendaVerified { agendaVerified = kept }
        let keptDel = AgendaTrust.keep(agendaDeletions, today: today)
        if keptDel != agendaDeletions { agendaDeletions = keptDel }
        saveAgendaLocal()
        return settled
    }

    /// The changes kept here without a connection, in no particular order (one per event).
    private func sendAgendaOutbox(elderIds: Set<String>) async {
        for (id, entry) in agendaOutbox where elderIds.contains(entry.event.elderId) && entry.refused == nil {
            let result: AgendaSaveResult
            switch entry.kind {
            case .save: result = await send(entry.event, base: entry.base, full: entry.full, earlierSigs: entry.earlierSigs ?? [])
            case .delete: result = await sendDelete(entry.event)
            }
            switch result {
            case .queued: continue // no connection, or the cloud cannot take it yet: it waits
            case .saved: agendaOutbox[id] = nil
            case .conflict: agendaOutbox[id] = nil // agendaConflicts says it on the row
            case .failed(let why):
                if entry.kind == .save {
                    // Kept on its row with the reason, to be corrected or deleted (a create has no other row),
                    // without its signed_at: a refused save never sets the time of the next one.
                    agendaOutbox[id]?.refused = why
                    agendaOutbox[id]?.event.signedAt = 0
                } else {
                    agendaOutbox[id] = nil
                    agendaConflicts[id] = why
                }
            }
        }
        saveAgendaLocal()
    }

    // MARK: Writing

    /// Signs and sends one event. New (never seen in the cloud): POST of the full row that never
    /// overwrites one already there. Known: PATCH of the changed fields plus sig and signed_at, only if
    /// the cloud row is still the one read (updated_at); every column when the cloud row is not the
    /// family's. Every save signs again, also with no change: that clears a refusal. Without a
    /// connection it is kept here and sent with the next refresh (.queued).
    func saveEvent(_ draft: ElderEvent, base: ElderEvent?, now: Date = Date()) async -> AgendaSaveResult {
        guard isCloudConfigured else { return .failed("Conecta la nube para usar la agenda.") }
        var e = draft
        e.title = draft.title.trimmingCharacters(in: .whitespacesAndNewlines)
        e.place = draft.place.trimmingCharacters(in: .whitespacesAndNewlines)
        // A change of a change still waiting here is measured from the cloud version that one started on.
        let waiting = agendaOutbox[e.id]
        let cloudBase = waiting.map { $0.base } ?? base
        if let problem = Self.eventProblem(e, base: cloudBase, now: now) { return .failed(problem) }
        if cloudBase?.isInCloud != true, waiting == nil, agendaEvents(e.elderId).count >= AgendaTimes.maxEvents {
            return .failed("Su agenda está llena (300 cosas). Borra alguna.")
        }
        let cloudRow = agenda[e.elderId]?.events.first { $0.id == e.id }
        // signed_at must pass the cloud's, even when the cloud row is not the family's (014 refuses lower).
        // A change waiting here counts (it may have landed with its answer lost); one the cloud refused
        // does not: its signed_at (a clock ahead, 22023) would push every later save ahead too.
        let waitingAt = waiting.flatMap { $0.refused == nil ? $0.event.signedAt : nil }
        let previous = [cloudBase?.signedAt, cloudRow?.signedAt, waitingAt, agendaVerified[e.id]?.signedAt,
                        agendaDeletions[e.id]?.signedAt]
            .compactMap { $0 }.max()
        // Read at the moment of signing: the family may have unpaired meanwhile.
        guard let code = RemotePairing.code(for: e.elderId),
              let signed = e.signed(code: code, signedAt: AgendaSigner.nextSignedAt(now: now, previous: previous))
        else { return .failed("Primero vincula este iPhone con su móvil.") }
        let full = (waiting?.full ?? false) || cloudRow.map {
            AgendaTrust.of($0, lastVerified: agendaVerified[e.id], code: code) != .ok
        } ?? false
        let earlier = waiting.map { ($0.earlierSigs ?? []) + [$0.event.sig] } ?? []
        let result = await send(signed, base: cloudBase, full: full, earlierSigs: earlier)
        switch result {
        case .queued:
            agendaOutbox[e.id] = AgendaOutboxEntry(kind: .save, event: signed, base: cloudBase, full: full,
                                                   earlierSigs: earlier)
        case .failed:
            break // the form stays open with the reason; what was waiting (if anything) still waits
        case .saved, .conflict:
            agendaOutbox[e.id] = nil
        }
        saveAgendaLocal()
        return result
    }

    /// Statuses after which a change is kept and sent again later, as the Android app does: the key
    /// or the cloud is not ready (401, 404 without 014, 408, 429, 5xx), not a refusal of the change.
    static func isTransient(_ status: Int) -> Bool {
        status == 401 || status == 404 || status == 408 || status == 429 || status >= 500
    }

    /// One signed event to the cloud. .queued: no connection, or the cloud cannot take it yet.
    /// earlierSigs: earlier versions of this same change that may have landed already.
    private func send(_ signed: ElderEvent, base: ElderEvent?, full: Bool, earlierSigs: [String] = []) async -> AgendaSaveResult {
        let (data, status, error): (Data?, Int, String?)
        let isNew = base?.isInCloud != true
        if let base, !isNew {
            var body = full ? signed.allSignedFields : signed.changedFields(from: base)
            body["sig"] = signed.sig
            body["signed_at"] = signed.signedAt
            (data, status, error) = await rawRequest(
                "PATCH", "elder_events?id=eq.\(signed.id)&updated_at=eq.\(Self.filterValue(base.updatedAt))",
                body: body, prefer: "return=representation")
        } else {
            // A create sent again (its answer was lost) must never overwrite a newer version.
            (data, status, error) = await rawRequest(
                "POST", "elder_events?on_conflict=id", body: signed.payload,
                prefer: "resolution=ignore-duplicates,return=representation")
        }
        if error != nil || Self.isTransient(status) { return .queued }
        guard (200..<300).contains(status) else { return .failed(Self.agendaRefusal(status, data, title: signed.title)) }
        guard let row = Self.rows(data).first, let saved = ElderEvent.parse(row) else {
            if isNew { return await alreadyThere(signed, earlierSigs: earlierSigs) }
            return await conflict(signed)
        }
        agendaConflicts[signed.id] = nil
        var cloud = agenda[signed.elderId] ?? AgendaCloud()
        if let i = cloud.events.firstIndex(where: { $0.id == signed.id }) { cloud.events[i] = saved } else { cloud.events.append(saved) }
        agenda[signed.elderId] = cloud
        noteVerified(saved)
        saveAgendaLocal()
        return .saved
    }

    /// A signed deletion (F4: «agenda-delete-v1», signed at «Borrar»), with the same updated_at
    /// condition as an edit; on a listed tombstone it signs it again (G9). Not paired here: refused
    /// (F9). Without a connection the signed tombstone is kept here and sent with the next refresh.
    func deleteEvent(_ e: ElderEvent) async -> AgendaSaveResult {
        guard isCloudConfigured else { return .failed("Conecta la nube para usar la agenda.") }
        // Waiting here: delete the cloud version it started on (or nothing, if it never got there).
        let target = agendaOutbox[e.id].map { $0.base } ?? e
        guard let target, target.isInCloud else {
            agendaOutbox[e.id] = nil
            saveAgendaLocal()
            return .saved
        }
        guard let code = RemotePairing.code(for: target.elderId) else {
            return .failed("Falta vincular su móvil con esta app.")
        }
        let cloud = agenda[target.elderId]
        let now = cloud?.events.first { $0.id == target.id } ?? cloud?.tombs.first { $0.id == target.id }
        let previous = [now?.signedAt, agendaOutbox[e.id]?.event.signedAt, agendaDeletions[e.id]?.signedAt,
                        agendaVerified[e.id]?.signedAt].compactMap { $0 }.max()
        var signed = target
        signed.signedAt = AgendaSigner.nextSignedAt(now: Date(), previous: previous)
        guard let sig = AgendaSigner.signDeletion(code: code, elderId: target.elderId, id: target.id,
                                                  signedAt: signed.signedAt) else {
            return .failed("Falta vincular su móvil con esta app.")
        }
        signed.sig = sig
        let result = await sendDelete(signed)
        agendaOutbox[e.id] = result == .queued ? AgendaOutboxEntry(kind: .delete, event: signed, base: target, full: false) : nil
        saveAgendaLocal()
        return result
    }

    /// F4/N2: landed only when exactly one row comes back, inactive, with the sig sent. Any other answer
    /// goes to the conflict path; after the refresh, a tombstone with the sig sent counts as landed (N-3).
    private func sendDelete(_ e: ElderEvent) async -> AgendaSaveResult {
        let (data, status, error) = await rawRequest(
            "PATCH", "elder_events?id=eq.\(e.id)&updated_at=eq.\(Self.filterValue(e.updatedAt))",
            body: ["active": false, "sig": e.sig, "signed_at": e.signedAt], prefer: "return=representation")
        if error != nil || Self.isTransient(status) { return .queued }
        guard (200..<300).contains(status) else {
            return .failed(Self.agendaRefusal(status, data, title: e.title, deleting: true))
        }
        let rows = Self.rows(data)
        let landed = rows.count == 1 && (rows[0]["active"] as? Bool) == false && (rows[0]["sig"] as? String) == e.sig
        if !landed {
            let settled = await refreshAgendaOnly(e.elderId)
            if agenda[e.elderId]?.tombs.contains(where: { $0.id == e.id && $0.sig == e.sig }) == true {
                agendaConflicts[e.id] = nil
                return .saved
            }
            let there = agendaEvents(e.elderId).contains { $0.id == e.id }
                || agenda[e.elderId]?.tombs.contains { $0.id == e.id } == true
            // No row at all is not a deletion (her phone puts a vanished row back): never «borrada».
            // Until complete reads show it, the signed deletion waits here and is sent again.
            guard there else {
                guard settled else { return .queued }
                return .failed("«\(e.title)» ya no está en la nube. Si vuelve a salir, bórrala otra vez.")
            }
            agendaConflicts[e.id] = "«\(e.title)» cambió en la nube antes de que llegara tu borrado. Mírala y bórrala"
                + " otra vez si quieres."
            return .conflict
        }
        agendaConflicts[e.id] = nil
        agenda[e.elderId]?.events.removeAll { $0.id == e.id }
        if let t = ElderEvent.parse(rows[0]) {
            agenda[e.elderId]?.tombs.removeAll { $0.id == e.id }
            agenda[e.elderId]?.tombs.append(t)
            noteDeletion(t)
        }
        return .saved
    }

    /// Zero rows back: the cloud row changed first, unless the version there is this very
    /// one (an answer lost on the way, then the same PATCH again found a newer updated_at).
    private func conflict(_ signed: ElderEvent) async -> AgendaSaveResult {
        _ = await refreshAgendaOnly(signed.elderId)
        if agenda[signed.elderId]?.events.first(where: { $0.id == signed.id })?.sig == signed.sig {
            agendaConflicts[signed.id] = nil
            return .saved
        }
        agendaConflicts[signed.id] = Self.agendaConflictText
        return .conflict
    }

    /// A create answered «[]»: the id was already in the cloud and nothing was overwritten. It is
    /// saved only if the version there is this one (its answer was lost). An earlier version of this
    /// same change (sent, answer lost, then changed again here) gets this one on top of it; anything
    /// else is shown instead.
    private func alreadyThere(_ signed: ElderEvent, earlierSigs: [String]) async -> AgendaSaveResult {
        let settled = await refreshAgendaOnly(signed.elderId)
        guard let there = agenda[signed.elderId]?.events.first(where: { $0.id == signed.id }) else {
            // F8: only complete reads may decide from an absence; until then the change waits here.
            guard settled else { return .queued }
            if agenda[signed.elderId]?.tombs.contains(where: { $0.id == signed.id }) == true {
                return .failed("«\(signed.title)» ya no está activa en la nube. Tu cambio no se guardó: mírala en la lista.")
            }
            return .failed("«\(signed.title)» ya no está en la nube. Tu cambio no se guardó.")
        }
        if there.sig == signed.sig {
            agendaConflicts[signed.id] = nil
            return .saved
        }
        if earlierSigs.contains(there.sig) {
            return await send(signed, base: there, full: false)
        }
        agendaConflicts[signed.id] = Self.agendaConflictText
        return .conflict
    }

    /// Reads again without sending the waiting changes (called from inside a send).
    /// Whether this grandparent's reads came back complete (F8).
    private func refreshAgendaOnly(_ elderId: String) async -> Bool {
        await refreshAgenda(ids: elderId, sendWaiting: false).contains(elderId)
    }

    /// The form's checks before signing: the text rule (§5) and a one-off day not in the past.
    static func eventProblem(_ e: ElderEvent, base: ElderEvent?, now: Date) -> String? {
        if let p = AgendaText.problem(e.title, min: 1, max: AgendaText.titleMax) { return AgendaText.message(p, place: false) }
        if let p = AgendaText.problem(e.place, min: 0, max: AgendaText.placeMax) { return AgendaText.message(p, place: true) }
        if let p = AgendaText.eventProblem(title: e.title, place: e.place) { return AgendaText.message(p, place: false) }
        guard let day = e.day, AgendaSigner.timeText(e.time) == e.time, AgendaTimes.leads.contains(e.leadMinutes) else {
            return "Revisa el día y la hora."
        }
        let moved = base == nil || base?.date != e.date || base?.repeats != e.repeats
        if moved && e.repeats == .none && day < LocalDay(now, in: .current) {
            return "Para algo que no se repite, elige hoy o un día que venga."
        }
        return nil
    }

    /// A value for a PostgREST filter: the «+» of the zone must travel as %2B.
    static func filterValue(_ s: String) -> String {
        s.addingPercentEncoding(withAllowedCharacters: CharacterSet(charactersIn:
            "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789-._:")) ?? s
    }

    /// What the cloud's refusal means for the family. deleting: the refused write was a signed deletion
    /// (review L4: «No se pudo borrar», and «vuelve a borrarla», never «guardarla»).
    static func agendaRefusal(_ status: Int, _ data: Data?, title: String, deleting: Bool = false) -> String {
        let body = data.flatMap { try? JSONSerialization.jsonObject(with: $0) as? [String: Any] } ?? [:]
        let verb = deleting ? "borrar" : "guardar"
        let again = deleting ? "vuelve a borrarla" : "vuelve a guardarla"
        switch body["code"] as? String ?? "" {
        case "54000": return "Su agenda está llena (300 cosas). Borra alguna."
        case "PGRST205": return agendaMissingText
        case "23514": return "No se pudo \(verb) «\(title)»: la nube no aceptó el texto (enlaces o números de teléfono)."
        case "22023":
            // 014: a clock more than a day ahead fails again on every save; the others need a new signature.
            if (body["message"] as? String ?? "").contains("ahead of the clock") {
                return "No se pudo \(verb) «\(title)»: la hora de este iPhone va adelantada. Ponla en hora automática y \(again)."
            }
            if deleting { return "No se pudo borrar «\(title)»: la nube pide firmar el borrado otra vez. Vuelve a borrarla." }
            return "No se pudo guardar «\(title)»: la nube pide firmarla otra vez. Vuelve a guardarla."
        default: break
        }
        if status == 404 { return agendaMissingText }
        if status == 401 || status == 403 { return "No se pudo \(verb) «\(title)»: sin permiso (HTTP \(status))." }
        return "No se pudo \(verb) «\(title)»: HTTP \(status)."
    }
}
