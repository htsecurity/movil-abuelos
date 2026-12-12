import Foundation

// Rows of migration 014 as the family app reads and writes them (docs/AGENDA.md §2, §4), and
// the status line of each event. Foundation only.

/// One row of elder_events. Date and time stay the strings that are signed.
struct ElderEvent: Identifiable, Equatable, Codable {
    static let columns = "id,elder_id,title,place,event_date,event_time,repeat,remind_day_before,remind_same_day,"
        + "lead_minutes,sig,signed_at,schedule_changed_at,updated_at"

    var id: String
    var elderId: String
    var title: String
    var place: String
    /// YYYY-MM-DD, her wall-clock day.
    var date: String
    /// HH:MM, or "" for all day.
    var time: String
    var repeats: AgendaRepeat
    var remindDayBefore: Bool
    var remindSameDay: Bool
    var leadMinutes: Int
    var sig: String
    var signedAt: Int64
    /// updated_at exactly as the cloud sent it ("" = not in the cloud yet). Kept as text: a round
    /// trip through Date loses the microseconds and the PATCH condition would never match.
    var updatedAt: String
    var scheduleChangedAt: Date?

    /// A new event for a grandparent: a lower-case UUID bound to the elder (ID2, docs/AGENDA.md §3).
    static func draft(elderId: String, day: LocalDay) -> ElderEvent {
        ElderEvent(id: AgendaSigner.bindId(elderId: elderId, UUID().uuidString.lowercased()), elderId: elderId, title: "", place: "", date: day.description,
                   time: "10:00", repeats: .none, remindDayBefore: true, remindSameDay: true, leadMinutes: 60,
                   sig: "", signedAt: 0, updatedAt: "", scheduleChangedAt: nil)
    }

    var isInCloud: Bool { !updatedAt.isEmpty }
    var isAllDay: Bool { time.isEmpty }
    var day: LocalDay? { LocalDay(date) }
    var minuteOfDay: Int? { time.isEmpty ? nil : AgendaTimes.minutes(time) }

    func canonical() -> String {
        AgendaSigner.canonical(elderId: elderId, id: id, title: title, place: place, date: date, time: time,
                               repeats: repeats.rawValue, dayBefore: remindDayBefore, sameDay: remindSameDay,
                               lead: leadMinutes, signedAt: signedAt)
    }

    /// This version signed with the pairing code; nil for an invalid code.
    func signed(code: String, signedAt: Int64) -> ElderEvent? {
        var e = self
        e.signedAt = signedAt
        guard let sig = AgendaSigner.sign(code: code, canonical: e.canonical()) else { return nil }
        e.sig = sig
        return e
    }

    /// The full row for a new event (POST): every column of §2 but active and the ones the cloud sets.
    var payload: [String: Any] {
        signedFields.merging(["id": id, "elder_id": elderId]) { a, _ in a }
    }

    private var signedFields: [String: Any] {
        ["title": title, "place": place, "event_date": date, "event_time": time.isEmpty ? NSNull() : time,
         "repeat": repeats.rawValue, "remind_day_before": remindDayBefore, "remind_same_day": remindSameDay,
         "lead_minutes": leadMinutes, "sig": sig, "signed_at": signedAt]
    }

    /// A PATCH of a known event: the fields that differ from `base`, plus sig and signed_at always.
    /// Text is compared by Unicode scalars: Swift's == treats NFC and NFD as equal, the signature does not.
    func changedFields(from base: ElderEvent) -> [String: Any] {
        let all = signedFields
        func same(_ a: String, _ b: String) -> Bool { Array(a.unicodeScalars) == Array(b.unicodeScalars) }
        var keep: Set<String> = ["sig", "signed_at"]
        if !same(title, base.title) { keep.insert("title") }
        if !same(place, base.place) { keep.insert("place") }
        if date != base.date { keep.insert("event_date") }
        if time != base.time { keep.insert("event_time") }
        if repeats != base.repeats { keep.insert("repeat") }
        if remindDayBefore != base.remindDayBefore { keep.insert("remind_day_before") }
        if remindSameDay != base.remindSameDay { keep.insert("remind_same_day") }
        if leadMinutes != base.leadMinutes { keep.insert("lead_minutes") }
        return all.filter { keep.contains($0.key) }
    }

    /// Every signed column (a repair of a row changed outside the app sends them all, §4.3).
    var allSignedFields: [String: Any] { signedFields }

    /// The row verifies with this code: its sig is the HMAC of its canonical text.
    func verifies(code: String) -> Bool {
        guard let s = AgendaSigner.sign(code: code, canonical: canonical()) else { return false }
        return s == sig
    }

    /// The same row to the byte: every signed field (Unicode scalars), the sig and signed_at.
    func identical(to o: ElderEvent) -> Bool {
        canonical().unicodeScalars.elementsEqual(o.canonical().unicodeScalars) && sig == o.sig
    }

    /// One elder_events row as PostgREST sends it (event_time «10:00:00» becomes «10:00»).
    static func parse(_ row: [String: Any]) -> ElderEvent? {
        guard let id = row["id"] as? String, let elderId = row["elder_id"] as? String,
              let title = row["title"] as? String, let date = row["event_date"] as? String,
              let time = AgendaSigner.timeText(row["event_time"] as? String),
              let repeats = AgendaRepeat(rawValue: row["repeat"] as? String ?? ""),
              let lead = (row["lead_minutes"] as? NSNumber)?.intValue,
              let signedAt = (row["signed_at"] as? NSNumber)?.int64Value else { return nil }
        return ElderEvent(id: id, elderId: elderId, title: title, place: row["place"] as? String ?? "", date: date,
                          time: time, repeats: repeats, remindDayBefore: row["remind_day_before"] as? Bool ?? true,
                          remindSameDay: row["remind_same_day"] as? Bool ?? true, leadMinutes: lead,
                          sig: row["sig"] as? String ?? "", signedAt: signedAt,
                          updatedAt: row["updated_at"] as? String ?? "",
                          scheduleChangedAt: RemoteRules.parseDate(row["schedule_changed_at"] as? String ?? ""))
    }
}

/// How far the family app trusts a cloud row (docs/AGENDA.md §4.3; the Android app's AgendaRules.trust).
enum AgendaTrust: Equatable {
    /// It verifies with the pairing code of now.
    case ok
    /// It does not, but it is exactly the last version verified here: signed before a new pairing.
    case oldCode
    /// A signature this app does not recognize: never shown as the family's, never signed here.
    case tampered
    /// Not paired here: nothing can be checked, nothing is labelled.
    case unknown
    /// It verifies, but this iPhone verified a newer version of it: a genuine older one put back (B3).
    case older
    /// It verifies, but this iPhone verified a newer deletion of it: it came back after being deleted.
    case cameBack

    static let tamperedText = "Con una firma que esta app no reconoce"
    /// The editor of such a row, when this iPhone has its last verified version: only what it can verify.
    static let tamperedEditText = "Esta app no reconoce la firma de lo que hay en la nube: pudo escribirlo alguien sin"
        + " la app de la familia, o un familiar con un código de vinculación que esta app no tiene. Aquí tienes la"
        + " última versión que conoce esta app: guárdala para ponerla otra vez, o bórrala."
    static let olderText = "Versión anterior a la última que conoce esta app"
    static let olderEditText = "Esta app conoce una versión más nueva de esta cita. Si esta es la buena, vuelve a"
        + " guardarla; si no, bórrala."
    static let cameBackText = "Ha vuelto a la nube después de que esta app la viera borrada. Bórrala otra vez."
    static let cameBackEditText = "Esta app la vio borrada, pero ha vuelto a la nube con una versión anterior. Si su"
        + " móvil la tiene, puede seguir recordándosela: bórrala otra vez."
    /// The editor of such a row when this iPhone never verified a version of it. Only what this app
    /// knows: another relative (or this app before a reinstall) may have saved it, and her phone may use it.
    static let noVersionTitle = "Esta app no tiene ninguna versión de la familia"
    static let noVersionText = "Por eso no puede comprobar quién la escribió: pudo ser otro familiar con un código de"
        + " vinculación más nuevo, o alguien sin la app de la familia. Antes de borrarla, pregunta a los demás"
        + " familiares o vuelve a vincular esta app con su móvil."
    /// Her phone refused a row this iPhone verifies (a 'signature' refusal): this app's code may be the old one.
    static let oldCodeHereTitle = "Puede que esta app tenga un código antiguo"
    static let oldCodeHereText = "Su móvil no aceptó otra cita que esta app da por buena: puede que su móvil tenga ya"
        + " otro código de vinculación. Vuelve a vincular esta app con su móvil antes de cambiar o borrar esta cita;"
        + " con el código bueno la verás como es."

    /// Her phone refused, for its signature, the very version of a row this iPhone verifies (refusal:
    /// AgendaCloud.refusal(for:), which only gives one of that sig).
    static func oldCodeHint(trust: AgendaTrust, refusal: EventRefusal?) -> Bool {
        trust.verifiesHere && refusal?.reason == "signature"
    }

    /// The row's signature verifies with this iPhone's code (.ok, .older or .cameBack: never .tampered, F3).
    var verifiesHere: Bool {
        self == .ok || self == .older || self == .cameBack
    }

    /// The editor's warning for a row changed outside the app (docs/AGENDA.md §4.3). familyVersionKnown:
    /// this iPhone verified a version of it (the form starts from it). oldCodeHere: oldCodeHint for a row
    /// of the same elder. cloud: the row as the cloud has it, said read-only when the form starts empty.
    static func editorWarning(familyVersionKnown: Bool, oldCodeHere: Bool, cloud: ElderEvent?, today: LocalDay) -> String {
        let seen = familyVersionKnown ? "" : cloud.map { " " + cloudSaid($0, today: today) } ?? ""
        if oldCodeHere { return "\(oldCodeHereTitle). \(oldCodeHereText)" + seen }
        if familyVersionKnown { return "\(tamperedText). \(tamperedEditText)" }
        return "\(noVersionTitle). \(noVersionText)" + seen
    }

    /// «La última versión que conoce esta app: «Médico», Jue 17 dic · 10:00.»
    static func lastKnown(_ e: ElderEvent, today: LocalDay) -> String {
        "La última versión que conoce esta app: " + String(cloudSaid(e, today: today).dropFirst("En la nube pone: ".count))
    }

    /// «Fecha en la nube: Jue 17 dic · 10:00» for an active row in «Para revisar» (F7).
    static func cloudDate(_ e: ElderEvent, today: LocalDay) -> String {
        guard let d = e.day else { return "Fecha en la nube: " + cut(e.date, 10) }
        let day = AgendaFormat.dayWithMonth(d, today: today)
        return "Fecha en la nube: " + day.prefix(1).uppercased() + day.dropFirst() + (e.time.isEmpty ? "" : " · " + e.time)
    }

    /// «En la nube pone: «Visita del técnico», Vie 18 dic · 10:00.» (the title cut at AgendaText.titleMax).
    static func cloudSaid(_ e: ElderEvent, today: LocalDay) -> String {
        var when: String
        if let d = e.day {
            let day = AgendaFormat.dayWithMonth(d, today: today)
            when = day.prefix(1).uppercased() + day.dropFirst()
        } else {
            when = cut(e.date, 10)
        }
        if !e.time.isEmpty { when += " · " + e.time }
        let title = cut(e.title.trimmingCharacters(in: .whitespacesAndNewlines), AgendaText.titleMax)
        return "En la nube pone: «\(title.isEmpty ? "sin título" : title)», \(when)."
    }

    private static func cut(_ s: String, _ max: Int) -> String {
        s.count <= max ? s : String(s.prefix(max)) + "…"
    }

    /// «¿Borrar «Médico» de su agenda? …»: the form's title, else (a form that starts empty) the cloud's,
    /// cut at AgendaText.titleMax; «¿Borrar esta cita de su agenda? …» when neither has one.
    static func deleteQuestion(formTitle: String, cloudTitle: String) -> String {
        var t = formTitle.trimmingCharacters(in: .whitespacesAndNewlines)
        if t.isEmpty { t = cut(cloudTitle.trimmingCharacters(in: .whitespacesAndNewlines), AgendaText.titleMax) }
        return t.isEmpty ? "¿Borrar esta cita de su agenda?" : "¿Borrar «\(t)» de su agenda?"
    }

    static let oldCodeText = "Firmada con un código anterior. Vuelve a guardarla."
    /// Her phone refused a row this iPhone verifies: most often her phone holds a newer version of it
    /// (it saw the event leave the cloud), which saving again fixes; else her phone has another code.
    static let pairAgainText =
        "Su móvil no lo aceptó. Vuelve a guardarla; si sigue sin aceptarlo, vuelve a vincular esta app con su móvil."

    /// A one-off event's last verified version is kept this long after its date (014 removes it then).
    static let verifiedPastDays = 60
    /// At most this many remembered versions (repeating events and the latest dates stay).
    static let verifiedMax = 2000

    /// What this iPhone keeps of the last versions it verified. An event that left the download
    /// (deleted, or a one-off now in the past) stays remembered, so an older copy put back in the
    /// cloud is .older or .cameBack, not the family's newest (docs/AGENDA.md §4.3).
    static func keep(_ verified: [String: ElderEvent], today: LocalDay) -> [String: ElderEvent] {
        let oldest = today.adding(days: -verifiedPastDays).description
        let kept = verified.filter { $0.value.repeats != .none || $0.value.date >= oldest }
        guard kept.count > verifiedMax else { return kept }
        let order = kept.sorted { a, b in
            let ra = a.value.repeats != .none, rb = b.value.repeats != .none
            if ra != rb { return ra }
            return a.value.date > b.value.date
        }
        return Dictionary(uniqueKeysWithValues: order.prefix(verifiedMax).map { ($0.key, $0.value) })
    }

    /// F3 (docs/AGENDA.md §4.3): a row that verifies is never tampered: an older one is .older, or
    /// .cameBack after a newer deletion this iPhone verified.
    static func of(_ cloud: ElderEvent, lastVerified: ElderEvent?, lastDeletion: ElderEvent? = nil,
                   code: String?) -> AgendaTrust {
        guard let code, RemoteSigner.normalizedCode(code) != nil else { return .unknown }
        if cloud.verifies(code: code) {
            if let d = lastDeletion, d.signedAt > cloud.signedAt { return .cameBack }
            if let v = lastVerified, v.signedAt > cloud.signedAt { return .older }
            return .ok
        }
        if let lastVerified, cloud.identical(to: lastVerified) { return .oldCode }
        return .tampered
    }

    /// F2: a tombstone as this iPhone lists it.
    enum Tomb: Equatable { case hidden, staleDeletion, deleted, deletionRefused, unconfirmed }

    /// remembered: this iPhone keeps a verified deletion of this id (F5), so it «remembers the id» even
    /// with no active version left (review L6: a deletion verified here, then signed again with junk).
    static func tomb(_ t: ElderEvent, lastVerified: ElderEvent?, remembered: Bool = false, code: String?,
                     refusal: EventRefusal?) -> Tomb {
        guard let code, RemoteSigner.normalizedCode(code) != nil else { return .hidden }
        let ver = AgendaSigner.verifiesDeletion(code: code, elderId: t.elderId, id: t.id, signedAt: t.signedAt, sig: t.sig)
        let ref = refusal.map { !$0.sig.isEmpty && $0.sig == t.sig } ?? false
        if ver, let v = lastVerified, v.signedAt > t.signedAt { return .staleDeletion }
        if ver { return ref ? .deletionRefused : .deleted }
        if lastVerified != nil || remembered || ref { return .unconfirmed }
        return .hidden
    }

    static let unconfirmedText = "Quitada sin una firma que esta app reconozca"
    static let unconfirmedTitle = "Esta app no puede confirmar quién la quitó"
    static let unconfirmedRefusedSheet = "Su móvil no aceptó que se quitara: la tiene todavía y se la seguirá"
        + " recordando hasta que se borre desde una app de la familia vinculada con su móvil. Bórrala desde aquí."
    static let unconfirmedSheet = "Si su móvil la tenía, se la seguirá recordando hasta que se borre desde una app de"
        + " la familia vinculada con su móvil. Bórrala desde aquí."
    static let tombFrozenSheet = "Una cita quitada ya no se puede cambiar: si hace falta, bórrala y apúntala otra vez."
    static let deletionRefusedText = "Su móvil no aceptó el borrado"
    static let deletionRefusedSheet = "Bórrala otra vez. Si sigue sin aceptarlo, comprueba la fecha y la hora de este"
        + " móvil y vuelve a vincular esta app con su móvil."
    static let staleDeletionText = "Quitada con un borrado más antiguo que la última versión que conoce esta app"
    static let staleDeletionSheet = "La nube tiene un borrado de esta cita más antiguo que la última versión que conoce"
        + " esta app. Puede que su móvil ya no se la recuerde. Si quieres que se la recuerde, apúntala otra vez como"
        + " cita nueva; si no, bórrala para estar seguros."
    static let reviewTitle = "Para revisar"
    static let incompleteText = "La nube tiene más citas de las que esta app puede leer"

    static func tombPill(_ t: Tomb) -> String {
        switch t {
        case .staleDeletion: return staleDeletionText
        case .deletionRefused: return deletionRefusedText
        default: return unconfirmedText
        }
    }

    /// The sheet of a listed tombstone (F2/F6). refusedThis: her 'deletion' refusal of this very sig.
    static func tombSheet(_ t: Tomb, refusedThis: Bool) -> String {
        switch t {
        case .staleDeletion: return staleDeletionSheet + " " + tombFrozenSheet
        case .deletionRefused: return deletionRefusedSheet + " " + tombFrozenSheet
        default: return (refusedThis ? unconfirmedRefusedSheet : unconfirmedSheet) + " " + tombFrozenSheet
        }
    }

    /// F7: a row whose date is past or unreadable is hidden only when this iPhone trusts it (or cannot
    /// check it) and her phone did not refuse it; otherwise it goes to «Para revisar».
    static func review(_ trust: AgendaTrust, refused: Bool) -> Bool {
        !((trust == .ok || trust == .oldCode || trust == .unknown) && !refused)
    }

    /// F5/N7: the record of a verified deletion: its sig and signed_at on the last active version verified
    /// here (whose date and repeat prune it), else on today, no repeat.
    static func deletionRecord(_ tomb: ElderEvent, lastVerified: ElderEvent?, today: LocalDay) -> ElderEvent {
        var r = lastVerified ?? ElderEvent.draft(elderId: tomb.elderId, day: today)
        if lastVerified == nil {
            r.id = tomb.id
            r.title = tomb.title
            r.time = ""
        }
        r.sig = tomb.sig
        r.signedAt = tomb.signedAt
        return r
    }
}

/// A change made without a connection, sent with the next refresh (docs/AGENDA.md §4.2).
struct AgendaOutboxEntry: Codable, Equatable {
    enum Kind: String, Codable { case save, delete }
    var kind: Kind
    /// The signed row to send (for delete: the row being deleted).
    var event: ElderEvent
    /// The cloud version it was made on; nil for a new event.
    var base: ElderEvent?
    /// Every signed column goes (the cloud row was not the family's).
    var full: Bool
    /// Signatures of earlier versions of this change that may have reached the cloud (a create
    /// answered «already there» is this change's own earlier version only if its sig is here).
    var earlierSigs: [String]? = nil
    /// The cloud refused it for good: kept here with the reason, never sent again on its own.
    var refused: String? = nil
}

/// What her phone did with one day of an event (elder_event_acks).
struct EventAck: Equatable {
    static let columns = "event_id,elder_id,occurrence_date,day_before_at,same_day_at,spoken_at,seen_at,phone_zone"

    var eventId: String
    var elderId: String
    var occurrence: String
    var dayBeforeAt: Date?
    var sameDayAt: Date?
    var spokenAt: Date?
    var seenAt: Date?
    /// Her phone's zone (IANA id); "" from a phone that did not say.
    var phoneZone: String

    static func parse(_ row: [String: Any]) -> EventAck? {
        guard let eid = row["event_id"] as? String, let elder = row["elder_id"] as? String,
              let occ = row["occurrence_date"] as? String else { return nil }
        func at(_ k: String) -> Date? { (row[k] as? String).flatMap(RemoteRules.parseDate) }
        return EventAck(eventId: eid, elderId: elder, occurrence: occ, dayBeforeAt: at("day_before_at"),
                        sameDayAt: at("same_day_at"), spokenAt: at("spoken_at"), seenAt: at("seen_at"),
                        phoneZone: row["phone_zone"] as? String ?? "")
    }
}

/// An event her phone would not show (elder_event_refusals). Counts only while its sig is the event's.
struct EventRefusal: Equatable {
    static let columns = "event_id,elder_id,sig,reason"

    var eventId: String
    var elderId: String
    var sig: String
    var reason: String

    static func parse(_ row: [String: Any]) -> EventRefusal? {
        guard let eid = row["event_id"] as? String, let elder = row["elder_id"] as? String,
              let sig = row["sig"] as? String else { return nil }
        return EventRefusal(eventId: eid, elderId: elder, sig: sig, reason: row["reason"] as? String ?? "")
    }

    /// docs/AGENDA.md §2.
    var text: String {
        switch reason {
        case "unpaired": return "Su móvil no está vinculado. Vincúlalo y vuelve a guardarla."
        case "invalid": return "Su móvil no pudo leerla. Vuelve a guardarla."
        case "older":
            return "Su móvil ya vio una versión más nueva y no aceptó esta. Si esta es la buena, vuelve a guardarla;"
                + " si no, bórrala."
        case "deleted":
            return "Su móvil no la aceptó porque ya la tenía borrada. Bórrala de aquí, o guárdala otra vez si quieres"
                + " que se la recuerde."
        case "deletion": return "Su móvil no aceptó el borrado."
        default: return "Su móvil no lo aceptó (firma no válida). Vuelve a guardarla."
        }
    }
}

/// One grandparent's agenda as last read from the cloud.
struct AgendaCloud: Equatable {
    var events: [ElderEvent] = []
    /// Inactive rows (F1), read only when paired here (F9): their sig and signed_at are the deletion's.
    var tombs: [ElderEvent] = []
    /// The last read came back incomplete (301 active rows, or 1000 refusals or tombstones): F8.
    var incomplete = false
    var acks: [EventAck] = []
    var refusals: [EventRefusal] = []

    func ack(_ eventId: String, _ occ: LocalDay) -> EventAck? {
        let day = occ.description
        return acks.first { $0.eventId == eventId && $0.occurrence == day }
    }

    /// A refusal that still counts: the phone refused exactly this signature. Her phone clears it
    /// (sig "") once it accepts the event, and a new save has another sig: neither counts any more.
    func refusal(for event: ElderEvent) -> EventRefusal? {
        refusals.first { $0.eventId == event.id && !$0.sig.isEmpty && $0.sig == event.sig }
    }

    /// Her phone's zone from its latest ack, else this iPhone's.
    var zone: TimeZone { knownZone ?? .current }

    /// Her phone's zone, when an ack carried one.
    var knownZone: TimeZone? {
        acks.sorted { $0.occurrence > $1.occurrence }.lazy.compactMap { TimeZone(identifier: $0.phoneZone) }.first
    }
}

// MARK: - Status line of an event (design §5, first match wins)

struct AgendaStatus: Equatable {
    enum Tone { case good, info, waiting, problem, neutral }
    let text: String
    let tone: Tone
}

enum AgendaStatusRules {
    /// 2 h of margin before «No le llegó» (her phone syncs every few minutes; Canarias is an hour off).
    static let missedAfter: TimeInterval = 2 * 3600
    /// Her phone's zone unknown (no ack carried it): this iPhone's is used, and «No le llegó» waits
    /// this much more, as her notice may be due up to that much later.
    static let zoneUnknownMargin: TimeInterval = 14 * 3600

    /// The occurrence a row is about: the next one from today, or the date of a past one-off.
    static func occurrence(_ e: ElderEvent, today: LocalDay) -> LocalDay? {
        guard let day = e.day else { return nil }
        return AgendaTimes.occurrence(date: day, repeats: e.repeats, onOrAfter: today) ?? day
    }

    static func status(_ e: ElderEvent, cloud: AgendaCloud, phoneSeenAt: Date?, now: Date) -> AgendaStatus {
        let zone = cloud.zone
        if let r = cloud.refusal(for: e) { return AgendaStatus(text: r.text, tone: .problem) }
        guard let occ = occurrence(e, today: LocalDay(now, in: zone)) else {
            return AgendaStatus(text: "Su móvil no pudo leerla. Vuelve a guardarla.", tone: .problem)
        }
        let all = AgendaTimes.notices(occ: occ, time: e.minuteOfDay, lead: e.leadMinutes,
                                      dayBefore: e.remindDayBefore, sameDay: e.remindSameDay)
        // A notice whose card had already left her screen when the event was written is never given;
        // one saved while its card would be up is caught up then (as the Android app).
        let since = e.scheduleChangedAt ?? .distantPast
        func due(_ n: AgendaNotice) -> Date { max(n.fireInstant(in: zone), since) }
        var eveningGiven: Date?
        if let a = cloud.ack(e.id, occ) {
            let az = TimeZone(identifier: a.phoneZone) ?? zone
            if let seen = a.seenAt { return AgendaStatus(text: "Visto " + when(seen, now: now, zone: az), tone: .good) }
            if let given = a.sameDayAt {
                let how = a.spokenAt == nil ? "Avisado en silencio " : "Avisado con voz "
                return AgendaStatus(text: how + when(given, now: now, zone: az) + " · sin ver", tone: .info)
            }
            if let given = a.dayBeforeAt {
                // Last night's notice counts only until the day-of one is due: a missed one must show.
                let dayOf = all.first { $0.kind == .sameDay }
                if dayOf.map({ now < due($0) }) ?? true {
                    return AgendaStatus(text: "Avisado " + when(given, now: now, zone: az), tone: .info)
                }
                eveningGiven = given
            }
        }
        if all.isEmpty { return AgendaStatus(text: "Sin aviso", tone: .neutral) }
        let notices = all.filter { $0.until.instant(in: zone) > since && !(eveningGiven != nil && $0.kind == .dayBefore) }
        if let next = notices.first(where: { due($0) > now }) {
            return AgendaStatus(text: "Le avisará " + when(due(next), now: now, zone: zone, sayToday: true), tone: .waiting)
        }
        guard let last = notices.last else {
            if let eveningGiven { return AgendaStatus(text: "Avisado " + when(eveningGiven, now: now, zone: zone), tone: .info) }
            return AgendaStatus(text: "Sin aviso", tone: .neutral)
        }
        let fired = due(last)
        guard let seen = phoneSeenAt, seen >= fired else {
            let since = phoneSeenAt.map { "no se conecta desde " + whenSince($0, now: now, zone: zone) } ?? "aún no se ha conectado"
            return AgendaStatus(text: "Esperando a su móvil: " + since, tone: .waiting)
        }
        if now.timeIntervalSince(fired) > missedAfter + (cloud.knownZone == nil ? zoneUnknownMargin : 0) {
            return AgendaStatus(text: "No le llegó: revisa su móvil", tone: .problem)
        }
        return AgendaStatus(text: "Aviso de las " + clock(fired, zone) + ": esperando a su móvil", tone: .waiting)
    }

    /// «a las 9:12» (with sayToday «hoy a las 9:12»), «ayer a las 20:05», «mañana a las 20:00»,
    /// «el jue 17 a las 9:00». Same words as the Android app (AgendaRules.when).
    static func when(_ date: Date, now: Date, zone: TimeZone, sayToday: Bool = false) -> String {
        let days = LocalDay(now, in: zone).days(to: LocalDay(date, in: zone))
        let time = "a las " + clock(date, zone)
        switch days {
        case 0: return sayToday ? "hoy " + time : time
        case -1: return "ayer " + time
        case 1: return "mañana " + time
        default:
            // Beyond a week the day of the week alone is ambiguous: the month, and the year if not this one.
            let d = LocalDay(date, in: zone)
            let day = abs(days) > 6 ? AgendaFormat.dayWithMonth(d, today: LocalDay(now, in: zone))
                : AgendaFormat.weekdayAndDay(d)
            return "el " + day + " " + time
        }
    }

    /// «las 8:10», «ayer a las 8:10» or «el lun 14».
    static func whenSince(_ date: Date, now: Date, zone: TimeZone) -> String {
        let d = LocalDay(date, in: zone)
        switch d.days(to: LocalDay(now, in: zone)) {
        case 0: return "las " + clock(date, zone)
        case 1: return "ayer a las " + clock(date, zone)
        default: return "el " + AgendaFormat.weekdayAndDay(d)
        }
    }

    /// «9:05», «20:00» in that zone.
    static func clock(_ date: Date, _ zone: TimeZone) -> String {
        var c = Calendar(identifier: .gregorian)
        c.timeZone = zone
        let p = c.dateComponents([.hour, .minute], from: date)
        return String(format: "%d:%02d", p.hour ?? 0, p.minute ?? 0)
    }
}

enum AgendaFormat {
    private static func formatter(_ format: String) -> DateFormatter {
        let f = DateFormatter()
        f.locale = Locale(identifier: "es_ES")
        f.timeZone = TimeZone(identifier: "UTC")
        f.dateFormat = format
        return f
    }

    /// «jue 17 dic» (no zone: the day is a wall-clock day).
    static func shortDay(_ d: LocalDay) -> String {
        formatter("EEE d MMM").string(from: d.utcDate).replacingOccurrences(of: ".", with: "").replacingOccurrences(of: ",", with: "")
    }

    /// «jue 17».
    static func weekdayAndDay(_ d: LocalDay) -> String {
        formatter("EEE d").string(from: d.utcDate).replacingOccurrences(of: ".", with: "").replacingOccurrences(of: ",", with: "")
    }

    /// «mar 15 jun», and «mar 15 jun 2027» when it is not this year.
    static func dayWithMonth(_ d: LocalDay, today: LocalDay) -> String {
        d.year == today.year ? shortDay(d) : shortDay(d) + " \(d.year)"
    }

    /// «Jue 17 dic · 10:00» or «Jue 17 dic · Todo el día» («Jue 17 dic 2027 · …» when not this year).
    static func rowLine(_ e: ElderEvent, occ: LocalDay, today: LocalDay = LocalDay(Date(), in: .current)) -> String {
        let day = dayWithMonth(occ, today: today)
        return day.prefix(1).uppercased() + day.dropFirst() + " · " + (e.isAllDay ? "Todo el día" : e.time)
    }

    /// «Centro de salud · Cada año».
    static func subtitle(_ e: ElderEvent) -> String {
        var parts: [String] = []
        if !e.place.isEmpty { parts.append(e.place) }
        if e.repeats != .none { parts.append(e.repeats.label) }
        return parts.joined(separator: " · ")
    }
}
