import SwiftUI

/// «Agenda»: what the family wrote in her agenda (014), grouped by when it comes, with what her
/// phone did about each one. Writing needs this iPhone paired with her phone (docs/AGENDA.md §4).
struct AgendaTab: View {
    @EnvironmentObject var store: FamilyStore
    /// Only for the pairing section and its state; «Su móvil» keeps its own instance.
    @StateObject private var remote = RemoteStore()
    @State private var editing: ElderEvent?
    /// A listed tombstone whose sheet is open (F2/F6): read-only, «Borrar de su agenda» only.
    @State private var tombShown: ElderEvent?
    /// The clock the status lines are worded for: kept current every minute and on coming back.
    @State private var now = Date()
    @Environment(\.scenePhase) private var scenePhase
    private let minute = Timer.publish(every: 60, on: .main, in: .common).autoconnect()

    private var canEdit: Bool { store.isCloudConfigured && !store.agendaMissing && remote.isPaired }

    var body: some View {
        let elder = store.currentElder
        List {
            if !store.isCloudConfigured {
                ContentUnavailableView {
                    Label("Agenda", systemImage: "calendar")
                } description: {
                    Text("Conecta la nube para apuntar citas, cumpleaños o visitas en su móvil.")
                }
            } else if store.agendaMissing {
                Section {
                    Label(FamilyStore.agendaMissingText, systemImage: "exclamationmark.icloud")
                        .foregroundStyle(.orange)
                }
            } else {
                if !remote.isPaired {
                    Section {
                        Label("Para apuntar o cambiar citas, vincula este iPhone con su móvil. Su móvil solo enseña lo que lleva la firma de su código.",
                              systemImage: "lock.shield")
                            .font(.subheadline)
                    }
                    RemotePairingSection().environmentObject(remote)
                }
                eventSections(elder)
            }
        }
        .safeAreaInset(edge: .bottom) {
            if canEdit {
                AddButton(title: "Añadir a la agenda") {
                    let zone = store.agenda[elder.id]?.zone ?? .current
                    editing = .draft(elderId: elder.id, day: LocalDay(Date(), in: zone).adding(days: 1))
                }
            }
        }
        .sheet(item: $editing) { e in
            // The base is the version the form was filled from, never a newer one read meanwhile:
            // a stale form then meets zero rows instead of reverting another relative's change.
            AgendaEditor(event: e, base: e.isInCloud ? e : nil)
        }
        .alert(tombShown.map { tombTitle($0) } ?? "", isPresented: Binding(get: { tombShown != nil },
                                                                           set: { if !$0 { tombShown = nil } }),
               presenting: tombShown) { t in
            Button("Borrar de su agenda", role: .destructive) {
                Task {
                    let result = await store.deleteEvent(t)
                    switch result {
                    case .saved: store.showToast("«\(t.title)» borrada en la nube.", kind: .success)
                    case .queued: store.showToast("Guardado en este iPhone. Se mandará en cuanto haya conexión.", kind: .info)
                    case .conflict: store.showToast(store.agendaConflicts[t.id] ?? FamilyStore.agendaConflictText, kind: .warning)
                    case .failed(let why): store.showToast(why, kind: .warning)
                    }
                }
            }
            Button("Cancelar", role: .cancel) {}
        } message: { t in
            Text(tombMessage(t))
        }
        .task(id: store.selectedElderId) { remote.attach(store) }
        .onAppear {
            remote.attach(store)
            now = Date()
        }
        .refreshable {
            await store.refresh()
            now = Date()
        }
        .onReceive(minute) { now = $0 }
        .onChange(of: scenePhase) { _, phase in
            if phase == .active { now = Date() }
        }
    }

    private func tombState(_ t: ElderEvent) -> AgendaTrust.Tomb {
        store.agendaTombs(t.elderId).first { $0.0.id == t.id }?.1 ?? .unconfirmed
    }

    private func tombTitle(_ t: ElderEvent) -> String {
        let state = tombState(t)
        return state == .unconfirmed ? AgendaTrust.unconfirmedTitle : AgendaTrust.tombPill(state)
    }

    private func tombMessage(_ t: ElderEvent) -> String {
        AgendaTrust.tombSheet(tombState(t), refusedThis: store.agendaTombRefusedHere(t))
    }

    @ViewBuilder private func eventSections(_ elder: ElderProfile) -> some View {
        let groups = Self.groups(store.agendaEvents(elder.id), zone: store.agenda[elder.id]?.zone ?? .current, now: now,
                                 review: { store.agendaReview($0) })
        let tombs = store.agendaTombs(elder.id)
        if store.agenda[elder.id]?.incomplete == true {
            Section {
                Label(AgendaTrust.incompleteText, systemImage: "exclamationmark.triangle").foregroundStyle(.orange)
            }
        }
        if !tombs.isEmpty && !groups.contains(where: { $0.title == AgendaTrust.reviewTitle }) {
            Section {
                tombRows(tombs)
            } header: {
                Text(AgendaTrust.reviewTitle)
            }
        }
        if groups.isEmpty && tombs.isEmpty {
            ContentUnavailableView {
                Label("Aún no hay nada en su agenda.", systemImage: "calendar")
            } description: {
                Text("Apunta una cita, un cumpleaños o una visita. Su móvil se lo dirá la tarde antes y el mismo día.")
            }
        }
        ForEach(groups, id: \.title) { group in
            Section {
                ForEach(group.items, id: \.event.id) { item in
                    Button {
                        // Opening it shows the cloud's version: the conflict note has done its job.
                        store.agendaConflicts[item.event.id] = nil
                        // A cloud row no relative signed is never the start of an edit (§4.3).
                        editing = store.agendaEditable(item.event)
                    } label: {
                        VStack(alignment: .leading, spacing: 2) {
                            AgendaRow(event: item.event, occ: item.occ, status: store.agendaStatus(item.event, now: now),
                                      conflict: store.agendaConflicts[item.event.id])
                            if group.title == AgendaTrust.reviewTitle {
                                Text(AgendaTrust.cloudDate(item.event, today: LocalDay(now, in: .current)))
                                    .font(.footnote).foregroundStyle(.secondary)
                            }
                        }
                    }
                    .buttonStyle(.plain)
                    .disabled(!canEdit)
                    .accessibilityIdentifier("agenda.row")
                }
                if group.title == AgendaTrust.reviewTitle { tombRows(tombs) }
            } header: {
                Text(group.title)
            } footer: {
                if group.title == groups.last?.title {
                    Text("Quien tenga la clave de la nube de la familia puede leer la agenda. Si algo es delicado, escribe algo neutro («Cita de las 10»).")
                }
            }
        }
    }

    @ViewBuilder private func tombRows(_ tombs: [(ElderEvent, AgendaTrust.Tomb)]) -> some View {
        ForEach(tombs, id: \.0.id) { t, state in
            Button {
                tombShown = t
            } label: {
                VStack(alignment: .leading, spacing: 4) {
                    Text(t.title.isEmpty ? "Sin título" : t.title).font(.body).strikethrough()
                    Text(AgendaTrust.tombPill(state)).font(.subheadline).foregroundStyle(.red)
                }
            }
            .buttonStyle(.plain)
            .disabled(!canEdit)
            .accessibilityIdentifier("agenda.tomb")
        }
    }

    struct Item {
        let event: ElderEvent
        let occ: LocalDay
    }

    struct Group {
        let title: String
        let items: [Item]
    }

    /// «Para revisar» (F7), «Hoy», «Mañana», «Esta semana», «Más adelante», «Pasadas (7 días)», each in
    /// date and time order. A one-off older than 7 days, or with an unreadable date, is hidden when
    /// review says this iPhone can vouch for it, else it goes to «Para revisar».
    static func groups(_ events: [ElderEvent], zone: TimeZone, now: Date,
                       review: (ElderEvent) -> Bool = { _ in false }) -> [Group] {
        let today = LocalDay(now, in: zone)
        let titles = [AgendaTrust.reviewTitle, "Hoy", "Mañana", "Esta semana", "Más adelante", "Pasadas (7 días)"]
        var buckets: [String: [Item]] = [:]
        for e in events {
            let occ = AgendaStatusRules.occurrence(e, today: today)
            guard let occ, today.days(to: occ) >= -7 else {
                if review(e) { buckets[titles[0], default: []].append(Item(event: e, occ: occ ?? today)) }
                continue
            }
            let days = today.days(to: occ)
            let title = days < 0 ? titles[5] : days == 0 ? titles[1] : days == 1 ? titles[2] : days < 7 ? titles[3] : titles[4]
            buckets[title, default: []].append(Item(event: e, occ: occ))
        }
        return titles.compactMap { title in
            guard let items = buckets[title] else { return nil }
            return Group(title: title, items: items.sorted {
                ($0.occ, $0.event.minuteOfDay ?? -1, $0.event.title) < ($1.occ, $1.event.minuteOfDay ?? -1, $1.event.title)
            })
        }
    }
}

struct AgendaRow: View {
    let event: ElderEvent
    let occ: LocalDay
    let status: AgendaStatus
    let conflict: String?

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(AgendaFormat.rowLine(event, occ: occ))
                .font(.subheadline.weight(.semibold).monospacedDigit())
                .foregroundStyle(.secondary)
            Text(event.title)
                .font(.body.weight(.semibold))
                .fixedSize(horizontal: false, vertical: true)
            let subtitle = AgendaFormat.subtitle(event)
            if !subtitle.isEmpty {
                Text(subtitle).font(.footnote).foregroundStyle(.secondary)
            }
            if let conflict { AgendaStatusLine(status: AgendaStatus(text: conflict, tone: .problem)) }
            AgendaStatusLine(status: status)
        }
        .padding(.vertical, 4)
        .frame(maxWidth: .infinity, alignment: .leading)
        .contentShape(Rectangle())
        .accessibilityElement(children: .combine)
    }
}

/// The status of an event; long texts (a refusal) wrap instead of being cut.
struct AgendaStatusLine: View {
    let status: AgendaStatus

    var body: some View {
        Label {
            Text(status.text).fixedSize(horizontal: false, vertical: true)
        } icon: {
            Image(systemName: icon)
        }
        .font(.caption.weight(.semibold))
        .foregroundStyle(tint)
        .accessibilityIdentifier("agenda.status")
    }

    private var icon: String {
        switch status.tone {
        case .good: return "checkmark.circle.fill"
        case .info: return "bell.fill"
        case .waiting: return "clock"
        case .problem: return "exclamationmark.triangle.fill"
        case .neutral: return "bell.slash"
        }
    }

    private var tint: Color {
        switch status.tone {
        case .good: return Brand.callGreen
        case .info: return Brand.photosBlue
        case .waiting, .neutral: return .secondary
        case .problem: return Brand.danger
        }
    }
}
