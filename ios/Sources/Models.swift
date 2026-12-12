import Foundation
import SwiftUI
import UIKit

// MARK: - Data

struct ElderProfile: Identifiable, Codable, Equatable {
    var id: String
    var name: String
    var age: Int
    var phone: String
    var deviceName: String
    var secretFamilyWord: String
    var showRadioTile: Bool
    var showBankTile: Bool
    var showWhatsappTile: Bool
    var autoSpeakerphone: Bool
    var blockUnknownCallers: Bool
    var doctorWindowUntil: Date?

    // Live telemetry written by the phone (elder_telemetry)
    var batteryPercent: Int
    var isCharging: Bool
    var inQuietMode: Bool
    var morningCheckinDate: String
    var locationName: String
    var latitude: Double
    var longitude: Double
    var telemetryUpdatedAt: Date?
    /// True once the phone has sent a real position (optional so older saved data still decodes).
    var hasLiveLocation: Bool?
    /// True until real telemetry from the phone has been received.
    var telemetryIsSample: Bool
    /// Home screen settings of migration 012 (nil: the cloud has no such columns). Optional and
    /// last, so data saved by older versions still loads.
    var homeV2: HomeV2Settings? = nil

    var morningCheckinDone: Bool { morningCheckinDate == FamilyStore.todayString() }
    var doctorWindowOpen: Bool { (doctorWindowUntil ?? .distantPast) > Date() }
    var tint: Color { Brand.tint(for: id) }
}

struct ElderContact: Identifiable, Codable, Equatable {
    var id: String = UUID().uuidString.lowercased()
    var elderId: String
    var name: String
    var relation: String
    var phone: String
    var isSpeedDial: Bool
    var autoAnswer: Bool
    var sortOrder: Int = 0
    var hasPhoto: Bool = false
    /// Example rows that only exist on this iPhone; dropped when the cloud connects.
    var isSample: Bool = false
    /// False for a number the grandparent dictated by voice: her phone ignores it until the
    /// family approves it. Optional so contacts saved by older versions still load.
    var approved: Bool? = nil
    /// Object path of the face in the family-photos bucket as last linked (nil: none or only on
    /// this iPhone). Optional and last, so contacts saved by older versions still load.
    var photoObject: String? = nil
    /// Colour of her initials circle, 0-4 (012). Nil: none stored. Sent only when set.
    var avatarIndex: Int? = nil

    var isApproved: Bool { approved ?? true }
}

/// Something worrying the grandparent told the voice assistant (public.elder_alerts, unseen only).
struct ElderAlert: Identifiable, Equatable {
    var id: String
    var elderId: String
    /// caida, salud, perdido, estafa or otro
    var kind: String
    var message: String
    var createdAt: Date?

    var title: String {
        switch kind {
        case "caida": return "Dice que se ha caído"
        case "salud": return "Dice que no se encuentra bien"
        case "perdido": return "Dice que está perdido"
        case "estafa": return "Posible intento de estafa"
        default: return "Aviso del asistente"
        }
    }
}

struct ElderReminder: Identifiable, Codable, Equatable {
    var id: String = UUID().uuidString.lowercased()
    var elderId: String
    var timeHm: String
    var title: String
    var isFastingAlert: Bool
    var hasVoiceNote: Bool
    var hasBoxPhoto: Bool
    var confirmedDate: String = ""
    var isSample: Bool = false
    /// Object path of the box photo in the family-photos bucket as last linked. Optional and last.
    var photoObject: String? = nil

    enum Status { case taken, late, upcoming }

    var status: Status {
        if confirmedDate == FamilyStore.todayString() { return .taken }
        let now = Fmt.hourMinute(Date())
        return timeHm < now ? .late : .upcoming
    }
}

extension ElderReminder {
    /// A new row for the same medicine at another time (several times a day, «Copiar a otra
    /// hora»): new id, not confirmed yet, no box photo or voice of its own until they are set.
    func newRow(at otherTimeHm: String) -> ElderReminder {
        ElderReminder(elderId: elderId, timeHm: otherTimeHm, title: title, isFastingAlert: isFastingAlert,
                      hasVoiceNote: false, hasBoxPhoto: false)
    }

    /// The rules' view of this reminder (MedTimes).
    var medRow: MedTimes.Row { MedTimes.Row(id: id, title: title, timeHm: timeHm) }
}

/// What refresh() needs to merge the cloud's reminders without undoing newer local work.
enum ReminderMerge {
    /// The reminders held (and still waiting for the cloud) when the list was asked for.
    struct Held {
        private let fields: [String: [String]]
        private let pending: Set<String>
        private let saves: [String: Int]

        init(_ reminders: [ElderReminder], pending: Set<String>, saves: [String: Int]) {
            fields = Dictionary(reminders.map { ($0.id, Held.key($0)) }, uniquingKeysWith: { first, _ in first })
            self.pending = pending
            self.saves = saves
        }

        /// Held before, not waiting for the cloud then or now, not saved again since, and with the
        /// same cloud fields: the answer is newer than this row, so the cloud's version wins.
        func isUntouched(_ r: ElderReminder, pendingNow: Set<String>, savesNow: [String: Int]) -> Bool {
            guard let before = fields[r.id] else { return false }
            return !pending.contains(r.id) && !pendingNow.contains(r.id)
                && saves[r.id, default: 0] == savesNow[r.id, default: 0] && before == Held.key(r)
        }

        private static func key(_ r: ElderReminder) -> [String] {
            [r.title, r.timeHm, r.isFastingAlert ? "1" : "0"]
        }
    }
}

struct QuietGeofence: Identifiable, Codable, Equatable {
    var id: String = UUID().uuidString.lowercased()
    var elderId: String
    var name: String
    var kind: String // "church" | "clinic"
    var latitude: Double
    var longitude: Double
    var radiusMeters: Double
    var isSample: Bool = false

    var symbol: String { kind == "clinic" ? "cross.case.fill" : "building.columns.fill" }
    var kindLabel: String { kind == "clinic" ? "Médico" : "Iglesia" }
}

struct Toast: Identifiable, Equatable {
    enum Kind { case success, info, warning }
    let id = UUID()
    let text: String
    let kind: Kind
}

enum CloudState: Equatable {
    case notConfigured
    case untested
    case ok(Date)
    case failed(String)
}

enum SyncOutcome: Equatable {
    case local
    case sent
    case failed(String)
}

/// A pending delete that has not reached the cloud yet, so refresh() must not bring it back.
struct PendingDelete: Codable, Equatable, Hashable {
    var table: String
    var id: String
}

private struct Snapshot: Codable {
    var version: Int
    var selectedElderId: String
    var elders: [ElderProfile]
    var contacts: [ElderContact]
    var reminders: [ElderReminder]
    var geofences: [QuietGeofence]
    var pendingDeletes: [PendingDelete]
    /// Reminder ids saved here that the cloud has not taken yet. Optional: older files lack it.
    var pendingReminderUpserts: [String]?
}

// MARK: - Store

@MainActor
final class FamilyStore: ObservableObject {
    static let snapshotVersion = 3
    /// The phone pulls from the cloud every 3 minutes (AbueloCoreService.SYNC_INTERVAL_MS).
    static let phoneSyncMinutes = 3

    @Published var elders: [ElderProfile] { didSet { scheduleSave() } }
    @Published var contacts: [ElderContact] { didSet { scheduleSave() } }
    @Published var reminders: [ElderReminder] { didSet { scheduleSave() } }
    @Published var geofences: [QuietGeofence] { didSet { scheduleSave() } }
    @Published var selectedElderId: String { didSet { scheduleSave() } }
    private var pendingDeletes: Set<PendingDelete> { didSet { scheduleSave() } }
    /// Reminders saved here whose upsert the cloud has not taken yet (as Android's pendingUpserts):
    /// sent again on every refresh, and refresh() leaves their fields alone.
    private var pendingReminderUpserts: Set<String> { didSet { scheduleSave() } }
    /// How many times each reminder was saved here since launch, so refresh() can tell a row saved
    /// while the cloud's answer was on its way even when its fields did not change. Memory only.
    private var reminderSaves: [String: Int] = [:]

    @Published var toast: Toast?
    @Published private(set) var cloud: CloudState
    @Published private(set) var supabaseUrl: String
    @Published private(set) var supabaseKey: String
    @Published private(set) var isRefreshing = false
    @Published private(set) var lastElderSync: SyncOutcome?
    /// Unseen alerts from the phones; cloud only, newest first.
    @Published private(set) var alerts: [ElderAlert] = []
    /// Marked seen here, so a refresh that started before the PATCH does not bring them back.
    private var seenAlertIds: Set<String> = []
    /// Family buttons on her home (elder_apps on_home), per grandparent; cloud only.
    @Published var homeButtons: [String: [HomeButton]] = [:]
    /// Notices that left her screens in the last 7 days (012), per grandparent; nil = not read.
    @Published var expiredNotices: [String: [ExpiredNotice]] = [:]
    /// Her agenda (014) per grandparent as last read; no entry = not read yet (Agenda.swift).
    @Published var agenda: [String: AgendaCloud] = [:]
    /// Events another relative changed or deleted before a save here, by event id (Agenda.swift).
    @Published var agendaConflicts: [String: String] = [:]
    /// The cloud has no migration 014 yet.
    @Published var agendaMissing = false
    /// Per event id, the newest version this iPhone saw verify with the pairing code (Agenda.swift).
    @Published var agendaVerified: [String: ElderEvent] = [:]
    /// eventId → the newest deletion this iPhone saw verify (F5): one record per id, here or in agendaVerified.
    @Published var agendaDeletions: [String: ElderEvent] = [:]
    /// Agenda changes made without a connection, sent with the next refresh (Agenda.swift).
    @Published var agendaOutbox: [String: AgendaOutboxEntry] = [:]
    /// Where Agenda.swift keeps those two; nil in unit tests (nothing persisted).
    var agendaDefaults: UserDefaults? { persists ? defaults : nil }

    private var saveTask: Task<Void, Never>?
    private var toastTask: Task<Void, Never>?
    private var elderPushTasks: [String: Task<Void, Never>] = [:]
    /// Columns edited here and not yet sent, per grandparent. refresh() leaves them alone.
    private(set) var pendingElderFields: [String: [String: Any]] = [:]
    private var imageCache: [String: UIImage] = [:]
    private let defaults: UserDefaults
    private let session: URLSession
    /// False in unit tests: nothing is read from or written to family.json.
    private let persists: Bool

    init(defaults: UserDefaults = .standard, session: URLSession = .shared, persists: Bool = true) {
        self.defaults = defaults
        self.session = session
        self.persists = persists
        let url = defaults.string(forKey: "supabase_url") ?? ""
        let key = defaults.string(forKey: "supabase_key") ?? ""
        supabaseUrl = url
        supabaseKey = key
        cloud = (url.isEmpty || key.isEmpty) ? .notConfigured : .untested

        if persists, let snap = Self.loadSnapshot() {
            elders = snap.elders
            contacts = snap.contacts
            reminders = snap.reminders
            geofences = snap.geofences
            selectedElderId = snap.selectedElderId
            pendingDeletes = Set(snap.pendingDeletes)
            pendingReminderUpserts = Set(snap.pendingReminderUpserts ?? [])
        } else {
            elders = Seed.elders
            contacts = Seed.contacts
            reminders = Seed.reminders
            geofences = Seed.geofences
            selectedElderId = "manolo"
            pendingDeletes = []
            pendingReminderUpserts = []
        }
        // Sample telemetry should look like "today", not like the day it was seeded. Only the sample
        // family: a cloud grandparent whose phone has not reported yet must not look checked in.
        let today = Self.todayString()
        let sampleIds = Set(Seed.elders.map(\.id))
        for i in elders.indices where elders[i].telemetryIsSample && sampleIds.contains(elders[i].id) {
            elders[i].morningCheckinDate = today
        }
        loadAgendaLocal()
    }

    var isCloudConfigured: Bool { !supabaseUrl.isEmpty && !supabaseKey.isEmpty }

    /// The cloud answered at least once.
    var hasLiveData: Bool {
        if case .ok = cloud { return true }
        return false
    }

    /// Battery, GPS and check-in of this grandparent come from their phone, not from the example.
    func isLive(_ elder: ElderProfile) -> Bool {
        hasLiveData && !elder.telemetryIsSample
    }

    // MARK: Selection

    var currentElderIndex: Int {
        elders.firstIndex(where: { $0.id == selectedElderId }) ?? 0
    }

    var currentElder: ElderProfile { elders[currentElderIndex] }

    func contacts(for elderId: String) -> [ElderContact] {
        contacts.filter { $0.elderId == elderId }
            .sorted { ($0.sortOrder, $0.id) < ($1.sortOrder, $1.id) }
    }

    /// AbueloOS shows the first three contacts of the list on its home screen
    /// (HomeActivity), in sort order. `is_speed_dial` is not used by the phone.
    func speedDial(for elderId: String) -> [ElderContact] {
        // Her phone skips numbers still waiting for the family's approval.
        Array(contacts(for: elderId).filter(\.isApproved).prefix(3))
    }

    func reminders(for elderId: String) -> [ElderReminder] {
        // By normalized time: a "9:00" written elsewhere comes before "21:00".
        reminders.filter { $0.elderId == elderId }.sorted { MedTimes.normalize($0.timeHm) < MedTimes.normalize($1.timeHm) }
    }

    func geofences(for elderId: String) -> [QuietGeofence] {
        geofences.filter { $0.elderId == elderId }
    }

    // MARK: Elder settings (debounced, only the changed columns)

    /// A binding to one setting of the selected grandparent. Writes go straight into
    /// `elders` and only `column` is sent to the cloud, after a short pause.
    /// `column == nil` means the setting lives only on this iPhone.
    func binding<T>(_ keyPath: WritableKeyPath<ElderProfile, T>, column: String?) -> Binding<T> {
        Binding(
            get: { self.currentElder[keyPath: keyPath] },
            set: { newValue in
                let i = self.currentElderIndex
                self.elders[i][keyPath: keyPath] = newValue
                guard let column else { return }
                self.queueElderField(self.elders[i].id, column: column, value: newValue)
            }
        )
    }

    func queueElderField(_ elderId: String, column: String, value: Any) {
        pendingElderFields[elderId, default: [:]][column] = value
        elderPushTasks[elderId]?.cancel()
        lastElderSync = nil
        elderPushTasks[elderId] = Task { [weak self] in
            try? await Task.sleep(nanoseconds: 900_000_000)
            guard !Task.isCancelled, let self,
                  let fields = self.pendingElderFields[elderId], !fields.isEmpty else { return }
            // Taken out before sending so edits made meanwhile are kept for the next push.
            self.pendingElderFields[elderId] = nil
            // URGENCIA's contact goes in a PATCH of its own: if the cloud refuses it (the contact
            // was deleted on another device), the other settings must still land.
            var rest = fields
            let urgent = rest.removeValue(forKey: "urgent_contact_id")
            var outcomes: [SyncOutcome] = []
            if !rest.isEmpty { outcomes.append(await self.patchElder(elderId, rest) ?? .sent) }
            if let urgent, let o = await self.patchElder(elderId, ["urgent_contact_id": urgent]) { outcomes.append(o) }
            let failed = outcomes.first { if case .failed = $0 { return true } else { return false } }
            if let shown = failed ?? outcomes.first { self.lastElderSync = shown }
        }
    }

    /// One PATCH of elders columns. A failed one goes back to the queue, except a URGENCIA contact
    /// that is no longer hers here (deleted, or moved to another grandparent): that one is dropped,
    /// URGENCIA goes back to face 1 and nil is returned. A contact still here may be waiting for
    /// its own upload, so it is retried.
    private func patchElder(_ elderId: String, _ fields: [String: Any]) async -> SyncOutcome? {
        let outcome = await send("PATCH", "elders?id=eq.\(elderId)", body: fields, mustMatch: true)
        guard case .failed = outcome else { return outcome }
        if fields.count == 1, let id = fields["urgent_contact_id"] as? String,
           !contacts.contains(where: { $0.id == id && $0.elderId == elderId }) {
            if let i = elders.firstIndex(where: { $0.id == elderId }), elders[i].homeV2?.urgentContactId == id {
                elders[i].homeV2?.urgentContactId = nil
            }
            showToast("La persona elegida para Urgencia ya no está en sus contactos. Urgencia llamará a la cara 1.",
                      kind: .warning)
            return nil
        }
        for (k, v) in fields where pendingElderFields[elderId]?[k] == nil {
            pendingElderFields[elderId, default: [:]][k] = v
        }
        return outcome
    }

    func openDoctorWindow(hours: Int = 3) {
        let i = currentElderIndex
        let until = Date().addingTimeInterval(TimeInterval(hours * 3600))
        elders[i].doctorWindowUntil = until
        let (id, name) = (elders[i].id, elders[i].name)
        Task {
            let outcome = await send("PATCH", "elders?id=eq.\(id)",
                                     body: ["doctor_window_until": Self.iso.string(from: until)], mustMatch: true)
            report(outcome, what: "Ventana para el médico abierta hasta las \(Fmt.hourMinute(until))", elder: name)
        }
    }

    func closeDoctorWindow() {
        let i = currentElderIndex
        elders[i].doctorWindowUntil = nil
        let (id, name) = (elders[i].id, elders[i].name)
        Task {
            let outcome = await send("PATCH", "elders?id=eq.\(id)",
                                     body: ["doctor_window_until": NSNull()], mustMatch: true)
            report(outcome, what: "Ventana para el médico cerrada", elder: name)
        }
    }

    // MARK: Contacts

    /// Lets her phone use a number she dictated by voice.
    func approveContact(_ contact: ElderContact) {
        guard let i = contacts.firstIndex(where: { $0.id == contact.id }) else { return }
        contacts[i].approved = true
        if contacts[i].relation == "Propuesto por voz" { contacts[i].relation = "" }
        let c = contacts[i]
        let elderName = name(of: c.elderId)
        Task {
            let outcome = await upsert("elder_contacts", Self.payload(c))
            report(outcome, what: "Contacto «\(c.name)» aprobado", elder: elderName)
        }
    }

    func alerts(for elderId: String) -> [ElderAlert] {
        alerts.filter { $0.elderId == elderId }
    }

    /// Hides the alert for the whole family.
    func markAlertSeen(_ alert: ElderAlert) {
        seenAlertIds.insert(alert.id)
        alerts.removeAll { $0.id == alert.id }
        Task {
            _ = await send("PATCH", "elder_alerts?id=eq.\(alert.id)",
                           body: ["seen_at": Self.iso.string(from: Date())])
        }
    }

    func saveContact(_ contact: ElderContact, photo: UIImage?) {
        var c = contact
        c.isSample = false
        if let i = contacts.firstIndex(where: { $0.id == c.id }) {
            // The photo state belongs to the store: the editor's copy may be older than a send,
            // an adoption or «Quitar foto» that happened while it was open.
            c.photoObject = contacts[i].photoObject
            c.hasPhoto = contacts[i].hasPhoto
        }
        if let photo {
            storeImage(photo, key: "contact-\(c.id)")
            c.hasPhoto = true
            PhotoOutbox.shared.setPhoto(.contacts, rowId: c.id, elderId: c.elderId, oldPath: c.photoObject, image: photo, store: self)
        }
        if let i = contacts.firstIndex(where: { $0.id == c.id }) {
            contacts[i] = c
        } else {
            c.sortOrder = (contacts(for: c.elderId).map(\.sortOrder).max() ?? -1) + 1
            contacts.append(c)
        }
        let elderName = name(of: c.elderId)
        Task {
            let outcome = await upsert("elder_contacts", Self.payload(c))
            report(outcome, what: "Contacto «\(c.name)» guardado", elder: elderName)
        }
    }

    func deleteContacts(_ ids: [String]) {
        let removed = contacts.filter { ids.contains($0.id) }
        guard let elderId = removed.first?.elderId else { return }
        contacts.removeAll { ids.contains($0.id) }
        for c in removed {
            removeImage(key: "contact-\(c.id)")
            if !c.isSample { PhotoOutbox.shared.rowRemoved(.contacts, rowId: c.id, elderId: c.elderId, path: c.photoObject, store: self) }
        }
        let lastOne = contacts(for: elderId).isEmpty
        deleteRemote("elder_contacts", rows: removed.filter { !$0.isSample }.map(\.id),
                     what: removed.count == 1 ? "Contacto «\(removed[0].name)» quitado" : "Contactos quitados",
                     elder: name(of: elderId),
                     lastOneWarning: lastOne ? "Su móvil conservará sus contactos hasta que añadas otro." : nil)
    }

    func moveContacts(elderId: String, from: IndexSet, to: Int) {
        var list = contacts(for: elderId)
        list.move(fromOffsets: from, toOffset: to)
        var changed: [ElderContact] = []
        for (order, item) in list.enumerated() {
            if let i = contacts.firstIndex(where: { $0.id == item.id }), contacts[i].sortOrder != order {
                contacts[i].sortOrder = order
                changed.append(contacts[i])
            }
        }
        let real = changed.filter { !$0.isSample }
        guard !real.isEmpty else { return }
        let elderName = name(of: elderId)
        Task {
            var worst: SyncOutcome = .sent
            for c in real {
                let o = await upsert("elder_contacts", Self.payload(c))
                if case .failed = o { worst = o } else if o == .local { worst = .local }
            }
            if case .failed = worst { report(worst, what: "Nuevo orden guardado", elder: elderName) }
        }
    }

    private static func payload(_ c: ElderContact) -> [String: Any] {
        var body: [String: Any] = ["id": c.id, "elder_id": c.elderId, "name": c.name, "relation": c.relation,
         "phone": c.phone, "is_speed_dial": c.isSpeedDial, "auto_answer": c.autoAnswer,
         "sort_order": c.sortOrder]
        // Only to clouds that sent the column back: one without it would refuse the whole save.
        if let approved = c.approved { body["approved"] = approved }
        if let avatar = c.avatarIndex, (0...4).contains(avatar) { body["avatar_index"] = avatar }
        return body
    }

    // MARK: Reminders

    /// Adds a new reminder or replaces an existing one with the same id.
    func saveReminder(_ reminder: ElderReminder, boxPhoto: UIImage?, voiceFile: URL?) {
        let r = putReminder(reminder, boxPhoto: boxPhoto, voiceFile: voiceFile)
        sendReminders([r], what: MedTimes.savedWhat(title: r.title, times: [r.timeHm]))
    }

    /// New reminders of one medicine at several times (MedTimes): one row and one upsert each,
    /// one message for all. boxPhoto and voiceFile go to every row: a row owns its box file (deleted
    /// when that row is removed or gets another photo) and its voice file.
    func addReminders(_ rows: [ElderReminder], boxPhoto: UIImage?, voiceFile: URL?) {
        let saved = rows.map { putReminder($0, boxPhoto: boxPhoto, voiceFile: voiceFile) }
        guard let first = saved.first else { return }
        sendReminders(saved, what: MedTimes.savedWhat(title: first.title, times: saved.map(\.timeHm)))
    }

    /// «Copiar a otra hora»: saves `edited` first when the editor changed it (nil = nothing to
    /// save), then adds `copy` with its own box photo and voice; one message for both, so a failed
    /// save of the original is never hidden by the copy's message.
    func copyReminder(saving edited: ElderReminder?, boxPhoto: UIImage?, voiceFile: URL?,
                      copy: ElderReminder, copyPhoto: UIImage?, copyVoice: URL?) {
        var saved: [ElderReminder] = []
        if let edited { saved.append(putReminder(edited, boxPhoto: boxPhoto, voiceFile: voiceFile)) }
        saved.append(putReminder(copy, boxPhoto: copyPhoto, voiceFile: copyVoice))
        sendReminders(saved, what: MedTimes.copiedWhat(copy.timeHm))
    }

    /// One upsert per row and one message. A row the cloud did not take stays in
    /// pendingReminderUpserts and goes again on the next refresh; the message names its time.
    private func sendReminders(_ rows: [ElderReminder], what: String) {
        guard let first = rows.first else { return }
        let elderName = name(of: first.elderId)
        if isCloudConfigured { pendingReminderUpserts.formUnion(rows.map(\.id)) }
        Task {
            var failedTimes: [String] = []
            var why = ""
            var local = false
            for r in rows {
                switch await upsert("elder_reminders", Self.reminderBody(r)) {
                case .sent: pendingReminderUpserts.remove(r.id)
                case .local: local = true
                case .failed(let reason):
                    failedTimes.append(r.timeHm)
                    why = reason
                }
            }
            if failedTimes.isEmpty {
                report(local ? .local : .sent, what: what, elder: elderName)
            } else {
                let part = MedTimes.failedPart(failedTimes, total: rows.count)
                showToast("\(what) en este iPhone, pero \(part): \(why) Se reintentará.", kind: .warning)
            }
        }
    }

    /// Adds the reminder here or replaces the one with its id; keeps and sends boxPhoto, copies voiceFile.
    private func putReminder(_ reminder: ElderReminder, boxPhoto: UIImage?, voiceFile: URL?) -> ElderReminder {
        var r = reminder
        r.isSample = false
        reminderSaves[r.id, default: 0] += 1
        if let i = reminders.firstIndex(where: { $0.id == r.id }) {
            // As in saveContact: the store's photo state wins over the editor's copy.
            r.photoObject = reminders[i].photoObject
            r.hasBoxPhoto = reminders[i].hasBoxPhoto
        }
        if let boxPhoto {
            storeImage(boxPhoto, key: "box-\(r.id)")
            r.hasBoxPhoto = true
            PhotoOutbox.shared.setPhoto(.reminders, rowId: r.id, elderId: r.elderId, oldPath: r.photoObject, image: boxPhoto, store: self)
        }
        if let voiceFile {
            let dest = Self.fileURL("voice-\(r.id).m4a")
            if dest.standardizedFileURL != voiceFile.standardizedFileURL {
                try? FileManager.default.removeItem(at: dest)
                if (try? FileManager.default.copyItem(at: voiceFile, to: dest)) != nil {
                    r.hasVoiceNote = true
                }
            }
        }
        if let i = reminders.firstIndex(where: { $0.id == r.id }) {
            reminders[i] = r
        } else {
            reminders.append(r)
        }
        return r
    }

    private static func reminderBody(_ r: ElderReminder) -> [String: Any] {
        ["id": r.id, "elder_id": r.elderId, "time_hm": r.timeHm,
         "title": r.title, "is_fasting_alert": r.isFastingAlert, "active": true]
    }

    func deleteReminders(_ ids: [String]) {
        let removed = reminders.filter { ids.contains($0.id) }
        guard let elderId = removed.first?.elderId else { return }
        reminders.removeAll { ids.contains($0.id) }
        pendingReminderUpserts.subtract(ids)
        for r in removed {
            removeImage(key: "box-\(r.id)")
            if !r.isSample { PhotoOutbox.shared.rowRemoved(.reminders, rowId: r.id, elderId: r.elderId, path: r.photoObject, store: self) }
            try? FileManager.default.removeItem(at: Self.fileURL("voice-\(r.id).m4a"))
        }
        let lastOne = reminders(for: elderId).isEmpty
        deleteRemote("elder_reminders", rows: removed.filter { !$0.isSample }.map(\.id),
                     what: removed.count == 1 ? "Aviso \(MedTimes.ofTimes([removed[0].timeHm])) quitado" : "Avisos quitados",
                     elder: name(of: elderId),
                     lastOneWarning: lastOne ? "Ojo: su móvil seguirá avisando hasta que añadas otra medicina." : nil)
    }

    func voiceURL(for reminder: ElderReminder) -> URL? {
        let url = Self.fileURL("voice-\(reminder.id).m4a")
        return FileManager.default.fileExists(atPath: url.path) ? url : nil
    }

    // MARK: Quiet places

    func addGeofence(_ zone: QuietGeofence) {
        geofences.append(zone)
        let elderName = name(of: zone.elderId)
        Task {
            let outcome = await upsert("elder_geofences", Self.payload(zone))
            report(outcome, what: "Lugar «\(zone.name)» guardado", elder: elderName)
        }
    }

    func deleteGeofence(_ zone: QuietGeofence) {
        geofences.removeAll { $0.id == zone.id }
        deleteRemote("elder_geofences", rows: zone.isSample ? [] : [zone.id],
                     what: "Lugar «\(zone.name)» quitado", elder: name(of: zone.elderId), lastOneWarning: nil)
    }

    private static func payload(_ z: QuietGeofence) -> [String: Any] {
        ["id": z.id, "elder_id": z.elderId, "name": z.name, "kind": z.kind,
         "latitude": z.latitude, "longitude": z.longitude, "radius_m": z.radiusMeters]
    }

    // MARK: Deletes that survive failures

    private func deleteRemote(_ table: String, rows: [String], what: String, elder: String, lastOneWarning: String?) {
        guard isCloudConfigured, !rows.isEmpty else {
            showToast("\(what).", kind: .success)
            return
        }
        for id in rows { pendingDeletes.insert(PendingDelete(table: table, id: id)) }
        Task {
            var outcome: SyncOutcome = .sent
            for id in rows {
                let o = await deleteRequest(PendingDelete(table: table, id: id))
                if case .failed = o { outcome = o }
            }
            if case .failed(let why) = outcome {
                showToast("\(what) en este iPhone, pero la nube no lo aceptó: \(why) Se reintentará.", kind: .warning)
            } else if let lastOneWarning {
                showToast("\(what). \(lastOneWarning)", kind: .info)
            } else {
                report(outcome, what: what, elder: elder)
            }
        }
    }

    /// Contacts and places are deleted; reminders are switched off (the phone only pulls active ones).
    private func deleteRequest(_ d: PendingDelete) async -> SyncOutcome {
        let outcome = d.table == "elder_reminders"
            ? await send("PATCH", "elder_reminders?id=eq.\(d.id)", body: ["active": false])
            : await send("DELETE", "\(d.table)?id=eq.\(d.id)", body: nil)
        if outcome == .sent { pendingDeletes.remove(d) }
        return outcome
    }

    private func retryPendingDeletes() async {
        for d in pendingDeletes { _ = await deleteRequest(d) }
    }

    private func isPendingDelete(_ table: String, _ id: String) -> Bool {
        pendingDeletes.contains(PendingDelete(table: table, id: id))
    }

    // MARK: Images

    func image(for key: String) -> UIImage? {
        if let cached = imageCache[key] { return cached }
        guard let data = try? Data(contentsOf: Self.fileURL("\(key).jpg")),
              let img = UIImage(data: data) else { return nil }
        imageCache[key] = img
        return img
    }

    func contactImage(_ c: ElderContact) -> UIImage? {
        c.hasPhoto ? image(for: "contact-\(c.id)") : nil
    }

    private func storeImage(_ image: UIImage, key: String) {
        let resized = image.resizedToFit(maxSide: 720)
        imageCache[key] = resized
        if let data = resized.jpegData(compressionQuality: 0.85) {
            try? data.write(to: Self.fileURL("\(key).jpg"), options: .atomic)
        }
    }

    private func removeImage(key: String) {
        imageCache[key] = nil
        try? FileManager.default.removeItem(at: Self.fileURL("\(key).jpg"))
    }

    // MARK: Photos sent to her phone (PhotoOutbox)

    private static func photoKey(_ kind: PhotoKind, _ rowId: String) -> String {
        kind == .contacts ? "contact-\(rowId)" : "box-\(rowId)"
    }

    func photoObject(_ kind: PhotoKind, rowId: String) -> String? {
        kind == .contacts ? contacts.first { $0.id == rowId }?.photoObject
                          : reminders.first { $0.id == rowId }?.photoObject
    }

    func hasLocalPhoto(_ kind: PhotoKind, rowId: String) -> Bool {
        kind == .contacts ? contacts.first { $0.id == rowId }?.hasPhoto ?? false
                          : reminders.first { $0.id == rowId }?.hasBoxPhoto ?? false
    }

    /// The bytes of a face or box kept on this iPhone, for «Mandarla a su móvil».
    func localPhotoData(_ kind: PhotoKind, rowId: String) -> Data? {
        guard hasLocalPhoto(kind, rowId: rowId) else { return nil }
        return try? Data(contentsOf: Self.fileURL("\(Self.photoKey(kind, rowId)).jpg"))
    }

    private func setPhotoState(_ kind: PhotoKind, rowId: String, has: Bool, path: String?) {
        let value = (path ?? "").isEmpty ? nil : path
        if kind == .contacts, let i = contacts.firstIndex(where: { $0.id == rowId }) {
            contacts[i].hasPhoto = has
            contacts[i].photoObject = value
        } else if kind == .reminders, let i = reminders.firstIndex(where: { $0.id == rowId }) {
            reminders[i].hasBoxPhoto = has
            reminders[i].photoObject = value
        }
    }

    /// The outbox linked `path` in the cloud.
    func setPhotoObject(_ kind: PhotoKind, rowId: String, path: String?) {
        let value = (path ?? "").isEmpty ? nil : path
        if kind == .contacts, let i = contacts.firstIndex(where: { $0.id == rowId }) {
            contacts[i].photoObject = value
        } else if kind == .reminders, let i = reminders.firstIndex(where: { $0.id == rowId }) {
            reminders[i].photoObject = value
        }
    }

    /// A refresh read this row's photo column. A row without the column (a cloud without photos)
    /// is left alone; NSNull and "" mean no photo. `readToken` is the outbox's, taken when the
    /// refresh began, so an answer older than this iPhone's own change never undoes it.
    func adoptCloudPhoto(_ kind: PhotoKind, rowId: String, row: [String: Any], readToken: Int) {
        let column = kind == .contacts ? "photo_url" : "pillbox_photo_url"
        guard row.keys.contains(column),
              let elderId = row["elder_id"] as? String,
              photoObject(kind, rowId: rowId) != nil || hasLocalPhoto(kind, rowId: rowId)
                || !PhotoRules.cloudValue(row[column]).isEmpty else { return }
        PhotoOutbox.shared.adoptCloud(kind, rowId: rowId, elderId: elderId,
                                      cloudValue: PhotoRules.cloudValue(row[column]), readToken: readToken, store: self)
    }

    /// Another family device's face or box, downloaded and checked by the outbox. Written as is,
    /// never through storeImage.
    func applyCloudPhoto(_ kind: PhotoKind, rowId: String, path: String, data: Data) {
        let key = Self.photoKey(kind, rowId)
        guard (try? data.write(to: Self.fileURL("\(key).jpg"), options: .atomic)) != nil else { return }
        imageCache[key] = nil
        setPhotoState(kind, rowId: rowId, has: true, path: path)
    }

    /// Another family device removed the photo.
    func clearCloudPhoto(_ kind: PhotoKind, rowId: String) {
        removeImage(key: Self.photoKey(kind, rowId))
        setPhotoState(kind, rowId: rowId, has: false, path: nil)
    }

    /// «Quitar foto»: gone here at once, then from her phone through the outbox.
    func removePhoto(_ kind: PhotoKind, rowId: String) {
        let old = photoObject(kind, rowId: rowId)
        let elderId = kind == .contacts ? contacts.first { $0.id == rowId }?.elderId
                                        : reminders.first { $0.id == rowId }?.elderId
        removeImage(key: Self.photoKey(kind, rowId))
        setPhotoState(kind, rowId: rowId, has: false, path: nil)
        if let elderId {
            PhotoOutbox.shared.clearPhoto(kind, rowId: rowId, elderId: elderId, oldPath: old, store: self)
        }
    }

    private func name(of elderId: String) -> String {
        elders.first(where: { $0.id == elderId })?.name ?? ""
    }

    // MARK: Toasts

    func showToast(_ text: String, kind: Toast.Kind = .success) {
        toast = Toast(text: text, kind: kind)
        toastTask?.cancel()
        toastTask = Task { [weak self] in
            try? await Task.sleep(nanoseconds: 4_500_000_000)
            guard !Task.isCancelled else { return }
            self?.toast = nil
        }
    }

    /// Tells the family honestly where a change ended up.
    private func report(_ outcome: SyncOutcome, what: String, elder: String) {
        switch outcome {
        case .local:
            showToast("\(what) en este iPhone. Aún no llega al móvil de \(elder): falta conectar la nube.", kind: .info)
        case .sent:
            showToast("\(what). Enviado al móvil de \(elder) (al instante si tiene la pantalla encendida).", kind: .success)
        case .failed(let why):
            showToast("\(what) en este iPhone, pero la nube no lo aceptó: \(why)", kind: .warning)
        }
    }

    // MARK: Cloud

    /// UserDefaults key: the cloud URL the grandparents and rows on this iPhone came from. Empty
    /// when only the sample family is held (or the data predates this key). Survives «Desconectar»,
    /// so reconnecting to the same cloud uploads what was added meanwhile and another cloud never gets it.
    private static let dataCloudKey = "family_data_cloud"

    /// The local grandparents and rows came from another cloud than the one configured now.
    private var holdsOtherCloudData: Bool {
        let origin = defaults.string(forKey: Self.dataCloudKey) ?? ""
        return !origin.isEmpty && origin != supabaseUrl
    }

    func saveCloudCredentials(url: String, key: String) async {
        var trimmed = url.trimmingCharacters(in: .whitespacesAndNewlines)
        while trimmed.hasSuffix("/") { trimmed.removeLast() }
        supabaseUrl = trimmed
        supabaseKey = key.trimmingCharacters(in: .whitespacesAndNewlines)
        defaults.set(supabaseUrl, forKey: "supabase_url")
        defaults.set(supabaseKey, forKey: "supabase_key")
        guard isCloudConfigured else { cloud = .notConfigured; return }
        // The cloud's grandparents first, so only rows of grandparents it has are uploaded.
        guard case .ok = await testConnection(), let rows = await fetchCloudElders() else { return }
        if holdsOtherCloudData {
            // Never uploaded: the same ids (and so the same rows) can exist in both clouds.
            adoptCloudElders(rows)
            showToast("Conectado a otra nube. Se quitaron de este iPhone los datos de la anterior y no se subió nada.", kind: .info)
        } else {
            await uploadLocalWork(cloudIds: Set(rows.compactMap { $0["id"] as? String }))
            adoptCloudElders(rows)
        }
        await refresh()
    }

    func disconnectCloud() {
        supabaseUrl = ""
        supabaseKey = ""
        defaults.removeObject(forKey: "supabase_url")
        defaults.removeObject(forKey: "supabase_key")
        cloud = .notConfigured
    }

    /// On connection to the cloud the local data came from (or with only the sample family): the
    /// example rows never existed in the cloud, so they go away; whatever the family added is
    /// uploaded so the phone gets it. Rows of grandparents the cloud does not have (the sample
    /// family) cannot be uploaded and are dropped.
    private func uploadLocalWork(cloudIds: Set<String>) async {
        let dropped = dropRows { !cloudIds.contains($0) }

        var failures = 0
        for c in contacts { if case .failed = await upsert("elder_contacts", Self.payload(c)) { failures += 1 } }
        // Pending until the cloud takes them, so the refresh() that follows keeps a failed one.
        pendingReminderUpserts.formUnion(reminders.map(\.id))
        for r in reminders {
            if case .failed = await upsert("elder_reminders", Self.reminderBody(r)) {
                failures += 1
            } else {
                pendingReminderUpserts.remove(r.id)
            }
        }
        for z in geofences { if case .failed = await upsert("elder_geofences", Self.payload(z)) { failures += 1 } }
        await retryPendingDeletes()

        if failures > 0 {
            showToast("Conectado, pero \(failures) cosas no se pudieron subir. Revisa las reglas de acceso de Supabase.", kind: .warning)
        } else if dropped.isEmpty {
            showToast("Conectado. Se quitaron los datos de ejemplo y se subió lo que añadiste.", kind: .success)
        } else if dropped.isSubset(of: Seed.elders.map(\.id)) {
            showToast("Conectado. Se quitaron los datos de ejemplo, también lo que añadiste a los abuelos de ejemplo, que no existen en la nube.", kind: .info)
        } else {
            showToast("Conectado. Se subió lo que añadiste y se quitó de este iPhone lo de los abuelos que ya no están en la nube.", kind: .info)
        }
    }

    @discardableResult
    func testConnection() async -> CloudState {
        guard isCloudConfigured else { cloud = .notConfigured; return cloud }
        let (data, status, error) = await rawRequest("GET", "elders?select=id&limit=1", body: nil)
        if let error {
            cloud = .failed(error)
        } else if status == 401 || status == 403 {
            cloud = .failed("la clave no es válida (HTTP \(status)).")
        } else if status == 404 {
            cloud = .failed("no existe la tabla «elders»: falta aplicar la migración.")
        } else if !(200..<300).contains(status) {
            cloud = .failed("HTTP \(status).")
        } else if Self.rows(data).isEmpty {
            cloud = .failed("conecta, pero no ve a ningún abuelo. Faltan las reglas de acceso (RLS) en Supabase.")
        } else {
            cloud = .ok(Date())
        }
        return cloud
    }

    /// Pulls what the phones and other family members wrote. The cloud's grandparents replace
    /// the local list; their rows are merged by id and what is still waiting to be sent is left
    /// alone. Reminders switched off elsewhere go away here too, only on a successful answer.
    func refresh() async {
        guard isCloudConfigured else { cloud = .notConfigured; return }
        isRefreshing = true
        defer { isRefreshing = false }
        let photoReadToken = PhotoOutbox.shared.readToken()
        await retryPendingDeletes()
        // The cloud's list of grandparents replaces the local one; on failure the last one stays.
        // A list read just before the family switched clouds is not applied.
        let readFrom = supabaseUrl
        guard let elderRows = await fetchCloudElders(), readFrom == supabaseUrl else { return }
        let dropped = adoptCloudElders(elderRows)
        if !dropped.isEmpty {
            // e.g. rows added to the sample family by a build that could not upload them.
            showToast(dropped.isSubset(of: Seed.elders.map(\.id))
                      ? "Se quitó de este iPhone lo que añadiste a los abuelos de ejemplo, que no existen en la nube."
                      : "Se quitó de este iPhone lo de los abuelos que ya no están en la nube.", kind: .info)
        }
        let ids = elders.map(\.id).joined(separator: ",")

        for row in elderRows {
            guard let eid = row["id"] as? String,
                  let i = elders.firstIndex(where: { $0.id == eid }) else { continue }
            let pending = pendingElderFields[eid] ?? [:]
            func take<T>(_ column: String, _ kp: WritableKeyPath<ElderProfile, T>) {
                guard pending[column] == nil, let v = row[column] as? T else { return }
                elders[i][keyPath: kp] = v
            }
            take("name", \.name)
            take("secret_family_word", \.secretFamilyWord)
            take("show_radio_tile", \.showRadioTile)
            take("show_bank_tile", \.showBankTile)
            take("show_whatsapp_tile", \.showWhatsappTile)
            take("auto_speakerphone", \.autoSpeakerphone)
            take("block_unknown_callers", \.blockUnknownCallers)
            if pending["doctor_window_until"] == nil {
                elders[i].doctorWindowUntil = (row["doctor_window_until"] as? String).flatMap(Self.parseDate)
            }
            applyHomeV2(row, at: i, pending: pending)
        }

        let (teleData, status, error) = await rawRequest("GET", "elder_telemetry?elder_id=in.(\(ids))", body: nil)
        if let error { cloud = .failed(error); return }
        guard (200..<300).contains(status) else { cloud = .failed("HTTP \(status) al leer el estado."); return }
        // Live cloud answered: drop local demo/sample rows so they never mix with real family data.
        contacts.removeAll(where: \.isSample)
        reminders.removeAll(where: \.isSample)
        geofences.removeAll(where: \.isSample)
        for row in Self.rows(teleData) {
            guard let eid = row["elder_id"] as? String,
                  let i = elders.firstIndex(where: { $0.id == eid }) else { continue }
            if let v = row["battery_percent"] as? Int { elders[i].batteryPercent = v }
            if let v = row["is_charging"] as? Bool { elders[i].isCharging = v }
            if let v = row["in_quiet_mode"] as? Bool { elders[i].inQuietMode = v }
            elders[i].morningCheckinDate = row["morning_checkin_date"] as? String ?? ""
            if let lat = row["latitude"] as? Double, let lon = row["longitude"] as? Double {
                elders[i].latitude = lat
                elders[i].longitude = lon
                elders[i].locationName = "Última posición de su móvil"
                elders[i].hasLiveLocation = true
            } else {
                // The phone clears its position when it has none from the last 30 minutes.
                elders[i].hasLiveLocation = false
            }
            elders[i].telemetryUpdatedAt = (row["updated_at"] as? String).flatMap(Self.parseDate)
            elders[i].telemetryIsSample = false
        }

        await retryPendingReminderUpserts()
        // What this iPhone held when the list was asked for: a row saved or changed while the
        // answer was on its way is newer than the answer and is left alone.
        let heldBefore = ReminderMerge.Held(reminders, pending: pendingReminderUpserts, saves: reminderSaves)
        let (remData, remStatus, remError) = await rawRequest(
            "GET", "elder_reminders?elder_id=in.(\(ids))&active=eq.true", body: nil)
        if remError == nil, (200..<300).contains(remStatus) {
            mergeReminders(Self.rows(remData), held: heldBefore, readToken: photoReadToken)
        }

        let (conData, _, _) = await rawRequest("GET", "elder_contacts?elder_id=in.(\(ids))&order=sort_order.asc", body: nil)
        for row in Self.rows(conData) {
            guard let cid = row["id"] as? String, !isPendingDelete("elder_contacts", cid),
                  let eid = row["elder_id"] as? String else { continue }
            if let i = contacts.firstIndex(where: { $0.id == cid }) {
                contacts[i].name = row["name"] as? String ?? contacts[i].name
                contacts[i].relation = row["relation"] as? String ?? contacts[i].relation
                contacts[i].phone = row["phone"] as? String ?? contacts[i].phone
                contacts[i].isSpeedDial = row["is_speed_dial"] as? Bool ?? contacts[i].isSpeedDial
                contacts[i].autoAnswer = row["auto_answer"] as? Bool ?? contacts[i].autoAnswer
                contacts[i].sortOrder = row["sort_order"] as? Int ?? contacts[i].sortOrder
                contacts[i].approved = row["approved"] as? Bool
                contacts[i].avatarIndex = row["avatar_index"] as? Int
            } else {
                // e.g. a contact saved on the phone itself
                contacts.append(ElderContact(
                    id: cid, elderId: eid,
                    name: row["name"] as? String ?? "Contacto",
                    relation: row["relation"] as? String ?? "Familia",
                    phone: row["phone"] as? String ?? "",
                    isSpeedDial: row["is_speed_dial"] as? Bool ?? false,
                    autoAnswer: row["auto_answer"] as? Bool ?? false,
                    sortOrder: row["sort_order"] as? Int ?? 99,
                    approved: row["approved"] as? Bool,
                    avatarIndex: row["avatar_index"] as? Int))
            }
            adoptCloudPhoto(.contacts, rowId: cid, row: row, readToken: photoReadToken)
        }

        let (geoData, _, _) = await rawRequest("GET", "elder_geofences?elder_id=in.(\(ids))", body: nil)
        for row in Self.rows(geoData) {
            guard let gid = row["id"] as? String, !isPendingDelete("elder_geofences", gid),
                  !geofences.contains(where: { $0.id == gid }),
                  let eid = row["elder_id"] as? String,
                  let lat = row["latitude"] as? Double, let lon = row["longitude"] as? Double else { continue }
            geofences.append(QuietGeofence(
                id: gid, elderId: eid, name: row["name"] as? String ?? "Lugar",
                kind: row["kind"] as? String ?? "church", latitude: lat, longitude: lon,
                radiusMeters: row["radius_m"] as? Double ?? 90))
        }

        // Unseen alerts (a missing table just means none yet).
        let (alertData, alertStatus, alertError) = await rawRequest(
            "GET", "elder_alerts?elder_id=in.(\(ids))&seen_at=is.null&order=created_at.desc&limit=20", body: nil)
        if alertError == nil, (200..<300).contains(alertStatus) {
            let parser = ISO8601DateFormatter()
            parser.formatOptions = [.withInternetDateTime, .withFractionalSeconds]
            alerts = Self.rows(alertData).compactMap { row in
                guard let aid = row["id"] as? String, !seenAlertIds.contains(aid),
                      let eid = row["elder_id"] as? String else { return nil }
                let stamp = row["created_at"] as? String ?? ""
                return ElderAlert(id: aid, elderId: eid, kind: row["kind"] as? String ?? "otro",
                                  message: row["message"] as? String ?? "",
                                  createdAt: parser.date(from: stamp) ?? Self.iso.date(from: stamp))
            }
        }
        await refreshHomeV2(ids: ids)
        await refreshAgenda(ids: ids)
        cloud = .ok(Date())
        PhotoOutbox.shared.kick(self)
    }

    // MARK: Grandparents list

    /// Every grandparent the cloud lets this key see, oldest first. Nil when it cannot be read or
    /// shows nobody: `cloud` says why and the last known list stays.
    private func fetchCloudElders() async -> [[String: Any]]? {
        let (data, status, error) = await rawRequest("GET", "elders?select=*&order=created_at.asc,id.asc", body: nil)
        if let error { cloud = .failed(error); return nil }
        if status == 401 || status == 403 { cloud = .failed("la clave no es válida (HTTP \(status))."); return nil }
        guard (200..<300).contains(status) else { cloud = .failed("HTTP \(status) al leer los abuelos."); return nil }
        let rows = Self.rows(data).filter { !($0["id"] as? String ?? "").isEmpty }
        guard !rows.isEmpty else {
            cloud = .failed("conecta, pero no ve a ningún abuelo. Faltan las reglas de acceso (RLS) en Supabase.")
            return nil
        }
        return rows
    }

    /// Puts the configured cloud's grandparents in place and records that the local data is now
    /// this cloud's. Data that came from another cloud is dropped first, never mixed with it.
    /// Returns the grandparents whose rows the family added were dropped (see replaceElders).
    @discardableResult
    private func adoptCloudElders(_ rows: [[String: Any]]) -> Set<String> {
        let otherCloud = holdsOtherCloudData
        if otherCloud { forgetOtherCloudData() }
        let dropped = replaceElders(with: rows, keepProfiles: !otherCloud)
        defaults.set(supabaseUrl, forKey: Self.dataCloudKey)
        return dropped
    }

    /// Sends again the reminders the cloud did not take (same id and current fields: safe to repeat).
    private func retryPendingReminderUpserts() async {
        for id in pendingReminderUpserts {
            guard let r = reminders.first(where: { $0.id == id }), !r.isSample else {
                pendingReminderUpserts.remove(id)
                continue
            }
            if await upsert("elder_reminders", Self.reminderBody(r)) == .sent { pendingReminderUpserts.remove(id) }
        }
    }

    /// The cloud's active reminders (a 2xx answer only) merged by id, as Android's mergeReminders:
    /// rows held before the answer and untouched since take the cloud's time, title and fasting
    /// flag; such rows of a listed grandparent that the cloud no longer has were switched off
    /// elsewhere and go away here (local box image and voice only, nothing is sent).
    private func mergeReminders(_ rows: [[String: Any]], held: ReminderMerge.Held, readToken: Int) {
        var seen = Set<String>()
        for row in rows {
            guard let rid = row["id"] as? String, !isPendingDelete("elder_reminders", rid) else { continue }
            seen.insert(rid)
            let confirmed = row["confirmed_date"] as? String ?? ""
            if let i = reminders.firstIndex(where: { $0.id == rid }) {
                reminders[i].confirmedDate = confirmed
                if held.isUntouched(reminders[i], pendingNow: pendingReminderUpserts, savesNow: reminderSaves) {
                    if let v = row["time_hm"] as? String { reminders[i].timeHm = v }
                    if let v = row["title"] as? String { reminders[i].title = v }
                    if let v = row["is_fasting_alert"] as? Bool { reminders[i].isFastingAlert = v }
                }
            } else if let eid = row["elder_id"] as? String {
                reminders.append(ElderReminder(
                    id: rid, elderId: eid,
                    timeHm: row["time_hm"] as? String ?? "--:--",
                    title: row["title"] as? String ?? "Medicina",
                    isFastingAlert: row["is_fasting_alert"] as? Bool ?? false,
                    hasVoiceNote: false, hasBoxPhoto: false,
                    confirmedDate: confirmed))
            }
            adoptCloudPhoto(.reminders, rowId: rid, row: row, readToken: readToken)
        }
        let listed = Set(elders.map(\.id))
        let gone = Set(reminders.filter {
            !$0.isSample && listed.contains($0.elderId) && !seen.contains($0.id)
                && held.isUntouched($0, pendingNow: pendingReminderUpserts, savesNow: reminderSaves)
        }.map(\.id))
        guard !gone.isEmpty else { return }
        for id in gone {
            removeImage(key: "box-\(id)")
            try? FileManager.default.removeItem(at: Self.fileURL("voice-\(id).m4a"))
        }
        reminders.removeAll { gone.contains($0.id) }
    }

    /// Everything on this iPhone that came from the previous cloud: its rows, unsent changes,
    /// alerts, photos waiting to go up and the pairing codes of its phones.
    private func forgetOtherCloudData() {
        let oldIds = Set(elders.map(\.id))
        contacts = []
        reminders = []
        geofences = []
        pendingDeletes = []
        pendingReminderUpserts = []
        for task in elderPushTasks.values { task.cancel() }
        elderPushTasks = [:]
        pendingElderFields = [:]
        alerts = []
        seenAlertIds = []
        homeButtons = [:]
        expiredNotices = [:]
        forgetAgenda()
        imageCache = [:]
        PhotoOutbox.shared.forgetCloud()
        for id in oldIds { RemotePairing.remove(for: id) }
    }

    /// Drops the local rows of the grandparents `gone` matches, and the sample rows. Returns the
    /// grandparents that lost rows the family added (sample rows are not counted).
    private func dropRows(of gone: (String) -> Bool) -> Set<String> {
        let dropped = Set(contacts.filter { !$0.isSample && gone($0.elderId) }.map(\.elderId))
            .union(reminders.filter { !$0.isSample && gone($0.elderId) }.map(\.elderId))
            .union(geofences.filter { !$0.isSample && gone($0.elderId) }.map(\.elderId))
        contacts.removeAll { $0.isSample || gone($0.elderId) }
        reminders.removeAll { $0.isSample || gone($0.elderId) }
        geofences.removeAll { $0.isSample || gone($0.elderId) }
        return dropped
    }

    /// The cloud list replaces the local one, in its order (the sample family goes away, as in the
    /// Android app). With `keepProfiles`, profiles already held keep their telemetry and settings;
    /// rows of grandparents no longer listed are dropped on this iPhone only. `rows` is never empty.
    /// Returns the grandparents whose rows the family added were dropped.
    private func replaceElders(with rows: [[String: Any]], keepProfiles: Bool) -> Set<String> {
        let list = rows.compactMap { row -> ElderProfile? in
            guard let id = row["id"] as? String, !id.isEmpty else { return nil }
            let held = keepProfiles ? elders.first { $0.id == id } : nil
            return held ?? Self.cloudElder(id: id, row: row)
        }
        guard !list.isEmpty else { return [] }
        if list != elders { elders = list }
        let kept = Set(list.map(\.id))
        let dropped = dropRows { !kept.contains($0) }
        for id in Set(pendingElderFields.keys).union(elderPushTasks.keys) where !kept.contains(id) {
            elderPushTasks[id]?.cancel()
            elderPushTasks[id] = nil
            pendingElderFields[id] = nil
        }
        if !kept.contains(selectedElderId) { selectedElderId = list[0].id }
        return dropped
    }

    /// A grandparent first seen in the cloud. Its columns are merged by refresh(); its phone has
    /// not reported yet.
    private static func cloudElder(id: String, row: [String: Any]) -> ElderProfile {
        ElderProfile(
            id: id, name: row["name"] as? String ?? id, age: row["age"] as? Int ?? 0, phone: "", deviceName: "",
            secretFamilyWord: "",
            showRadioTile: true, showBankTile: false, showWhatsappTile: true,
            autoSpeakerphone: true, blockUnknownCallers: false, doctorWindowUntil: nil,
            batteryPercent: 0, isCharging: false, inQuietMode: false, morningCheckinDate: "",
            locationName: "", latitude: 0, longitude: 0,
            telemetryUpdatedAt: nil, telemetryIsSample: true
        )
    }

    // MARK: HTTP

    /// Insert-or-update by id, so rows created offline or edited later always land.
    private func upsert(_ table: String, _ body: [String: Any]) async -> SyncOutcome {
        await send("POST", "\(table)?on_conflict=id", body: body,
                   prefer: "resolution=merge-duplicates,return=minimal")
    }

    /// `mustMatch`: a PATCH that touches no row (RLS, wrong id) counts as a failure, not as "sent".
    private func send(_ method: String, _ path: String, body: [String: Any]?,
                      prefer: String? = nil, mustMatch: Bool = false) async -> SyncOutcome {
        guard isCloudConfigured else { return .local }
        let (data, status, error) = await rawRequest(method, path, body: body,
                                                     prefer: mustMatch ? "return=representation" : prefer)
        if let error { return .failed(error) }
        if status == 401 || status == 403 { return .failed("sin permiso (HTTP \(status)).") }
        guard (200..<300).contains(status) else { return .failed("HTTP \(status).") }
        if mustMatch && Self.rows(data).isEmpty {
            return .failed("la nube no encontró a esta persona (¿reglas de acceso?).")
        }
        return .sent
    }

    func rawRequest(_ method: String, _ path: String, body: [String: Any]?,
                            prefer: String? = nil) async -> (Data?, Int, String?) {
        guard let url = URL(string: "\(supabaseUrl)/rest/v1/\(path)") else {
            return (nil, 0, "la dirección de la nube no es válida.")
        }
        var req = URLRequest(url: url, timeoutInterval: 15)
        req.httpMethod = method
        req.setValue(supabaseKey, forHTTPHeaderField: "apikey")
        req.setValue("Bearer \(supabaseKey)", forHTTPHeaderField: "Authorization")
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        if let prefer { req.setValue(prefer, forHTTPHeaderField: "Prefer") }
        if let body { req.httpBody = try? JSONSerialization.data(withJSONObject: body) }
        do {
            let (data, resp) = try await session.data(for: req)
            return (data, (resp as? HTTPURLResponse)?.statusCode ?? 0, nil)
        } catch {
            return (nil, 0, "no hay conexión con la nube (\(error.localizedDescription)).")
        }
    }

    static func rows(_ data: Data?) -> [[String: Any]] {
        guard let data, let arr = try? JSONSerialization.jsonObject(with: data) as? [[String: Any]] else { return [] }
        return arr
    }

    // MARK: Persistence

    nonisolated static func todayString() -> String {
        let f = DateFormatter()
        f.locale = Locale(identifier: "en_US_POSIX")
        f.dateFormat = "yyyy-MM-dd"
        return f.string(from: Date())
    }

    private static let iso: ISO8601DateFormatter = {
        let f = ISO8601DateFormatter()
        f.formatOptions = [.withInternetDateTime]
        return f
    }()

    private static func parseDate(_ s: String) -> Date? {
        let frac = ISO8601DateFormatter()
        frac.formatOptions = [.withInternetDateTime, .withFractionalSeconds]
        return frac.date(from: s) ?? iso.date(from: s)
    }

    static var dataDirectory: URL {
        let base = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
        let dir = base.appendingPathComponent("AbueloOSFamilia", isDirectory: true)
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        return dir
    }

    static func fileURL(_ name: String) -> URL { dataDirectory.appendingPathComponent(name) }

    private static func loadSnapshot() -> Snapshot? {
        guard let data = try? Data(contentsOf: fileURL("family.json")),
              let snap = try? JSONDecoder().decode(Snapshot.self, from: data),
              snap.version == snapshotVersion, !snap.elders.isEmpty else { return nil }
        return snap
    }

    private func scheduleSave() {
        guard persists else { return }
        saveTask?.cancel()
        saveTask = Task { [weak self] in
            try? await Task.sleep(nanoseconds: 400_000_000)
            guard !Task.isCancelled, let self else { return }
            let snap = Snapshot(version: Self.snapshotVersion, selectedElderId: self.selectedElderId,
                                elders: self.elders, contacts: self.contacts,
                                reminders: self.reminders, geofences: self.geofences,
                                pendingDeletes: Array(self.pendingDeletes),
                                pendingReminderUpserts: Array(self.pendingReminderUpserts))
            if let data = try? JSONEncoder().encode(snap) {
                try? data.write(to: Self.fileURL("family.json"), options: .atomic)
            }
        }
    }

    /// Puts the sample family back (keeps the cloud connection).
    func resetToSample() {
        for name in (try? FileManager.default.contentsOfDirectory(atPath: Self.dataDirectory.path)) ?? [] {
            try? FileManager.default.removeItem(at: Self.fileURL(name))
        }
        imageCache = [:]
        pendingElderFields = [:]
        pendingDeletes = []
        forgetAgenda()
        pendingReminderUpserts = []
        defaults.removeObject(forKey: Self.dataCloudKey)
        elders = Seed.elders
        contacts = Seed.contacts
        reminders = Seed.reminders
        geofences = Seed.geofences
        selectedElderId = "manolo"
        let today = Self.todayString()
        for i in elders.indices { elders[i].morningCheckinDate = today }
        showToast("Datos de ejemplo restaurados", kind: .info)
    }
}

extension UIImage {
    func resizedToFit(maxSide: CGFloat) -> UIImage {
        let longest = max(size.width, size.height)
        guard longest > maxSide else { return self }
        let scale = maxSide / longest
        let target = CGSize(width: size.width * scale, height: size.height * scale)
        return UIGraphicsImageRenderer(size: target).image { _ in draw(in: CGRect(origin: .zero, size: target)) }
    }
}

// MARK: - Sample family (shown until the cloud sends real data)

enum Seed {
    static let elders: [ElderProfile] = [
        ElderProfile(
            id: "carmen", name: "Carmen", age: 78, phone: "", deviceName: "",
            secretFamilyWord: "",
            showRadioTile: true, showBankTile: false, showWhatsappTile: true,
            autoSpeakerphone: true, blockUnknownCallers: true, doctorWindowUntil: nil,
            batteryPercent: 88, isCharging: false, inQuietMode: false, morningCheckinDate: "",
            locationName: "En casa", latitude: 40.4153, longitude: -3.7074,
            telemetryUpdatedAt: nil, telemetryIsSample: true
        ),
        ElderProfile(
            id: "paco", name: "Paco", age: 81, phone: "", deviceName: "",
            secretFamilyWord: "",
            showRadioTile: true, showBankTile: false, showWhatsappTile: true,
            autoSpeakerphone: true, blockUnknownCallers: true, doctorWindowUntil: nil,
            batteryPercent: 94, isCharging: true, inQuietMode: false, morningCheckinDate: "",
            locationName: "En casa", latitude: 40.4166, longitude: -3.7029,
            telemetryUpdatedAt: nil, telemetryIsSample: true
        ),
        ElderProfile(
            id: "manolo", name: "Manolo", age: 83, phone: "", deviceName: "Móvil de ejemplo",
            secretFamilyWord: "",
            showRadioTile: true, showBankTile: false, showWhatsappTile: true,
            autoSpeakerphone: true, blockUnknownCallers: true, doctorWindowUntil: nil,
            batteryPercent: 100, isCharging: true, inQuietMode: false, morningCheckinDate: "",
            locationName: "En casa", latitude: 40.4161, longitude: -3.7046,
            telemetryUpdatedAt: nil, telemetryIsSample: true
        ),
        ElderProfile(
            id: "pilar", name: "Pilar", age: 80, phone: "", deviceName: "",
            secretFamilyWord: "",
            showRadioTile: true, showBankTile: false, showWhatsappTile: true,
            autoSpeakerphone: true, blockUnknownCallers: true, doctorWindowUntil: nil,
            batteryPercent: 79, isCharging: false, inQuietMode: true, morningCheckinDate: "",
            locationName: "En la parroquia (modo misa)", latitude: 40.4180, longitude: -3.7061,
            telemetryUpdatedAt: nil, telemetryIsSample: true
        )
    ]

    static let contacts: [ElderContact] = [
        ElderContact(elderId: "manolo", name: "Hijos", relation: "Hijos", phone: "+34 600 000 001", isSpeedDial: true, autoAnswer: true, sortOrder: 0, isSample: true),
        ElderContact(elderId: "manolo", name: "Nietos", relation: "Nietos", phone: "+34 600 000 002", isSpeedDial: true, autoAnswer: false, sortOrder: 1, isSample: true),
        ElderContact(elderId: "manolo", name: "Casa", relation: "Fijo de casa", phone: "+34 600 000 003", isSpeedDial: true, autoAnswer: false, sortOrder: 2, isSample: true)
    ]

    static let reminders: [ElderReminder] = [
        ElderReminder(elderId: "manolo", timeHm: "08:00", title: "Pastilla del colesterol", isFastingAlert: false, hasVoiceNote: false, hasBoxPhoto: false, isSample: true),
        ElderReminder(elderId: "manolo", timeHm: "20:00", title: "Pastilla de la tensión", isFastingAlert: false, hasVoiceNote: false, hasBoxPhoto: false, isSample: true),
        ElderReminder(elderId: "carmen", timeHm: "09:30", title: "Revisión en el centro de salud", isFastingAlert: true, hasVoiceNote: false, hasBoxPhoto: false, isSample: true)
    ]

    static let geofences: [QuietGeofence] = [
        QuietGeofence(elderId: "manolo", name: "Parroquia del barrio", kind: "church", latitude: 40.4180, longitude: -3.7061, radiusMeters: 90, isSample: true),
        QuietGeofence(elderId: "manolo", name: "Centro de salud", kind: "clinic", latitude: 40.4137, longitude: -3.7008, radiusMeters: 110, isSample: true)
    ]
}
