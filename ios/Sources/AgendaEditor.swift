import SwiftUI

/// Adds or changes one event of her agenda. Saving signs it with her phone's pairing code; the form
/// stays open, with the reason, when it cannot be saved (no connection, text refused).
struct AgendaEditor: View {
    @EnvironmentObject var store: FamilyStore
    @Environment(\.dismiss) private var dismiss
    let event: ElderEvent
    /// The cloud version being changed; nil for a new event.
    let base: ElderEvent?

    @State private var title: String
    @State private var place: String
    @State private var day: Date
    @State private var allDay: Bool
    @State private var time: Date
    @State private var repeats: AgendaRepeat
    @State private var dayBefore: Bool
    @State private var sameDay: Bool
    @State private var lead: Int
    @State private var error: String?
    @State private var saving = false
    @State private var confirmDelete = false

    private static let suggestions = ["Médico de cabecera", "Análisis de sangre", "Peluquería", "Viene la fisio",
                                      "Comida familiar", "Cumpleaños de "]
    private static let leadLabels = [15: "15 min antes", 30: "30 min antes", 60: "1 hora antes",
                                     120: "2 horas antes", 180: "3 horas antes"]

    init(event: ElderEvent, base: ElderEvent?) {
        self.event = event
        self.base = base
        _title = State(initialValue: event.title)
        _place = State(initialValue: event.place)
        let d = event.day ?? LocalDay(Date(), in: .current)
        _day = State(initialValue: Calendar.current.date(from: DateComponents(year: d.year, month: d.month, day: d.day,
                                                                               hour: 12)) ?? Date())
        _allDay = State(initialValue: event.isAllDay)
        let minute = event.minuteOfDay ?? 10 * 60
        _time = State(initialValue: Calendar.current.date(bySettingHour: minute / 60, minute: minute % 60, second: 0,
                                                          of: Date()) ?? Date())
        _repeats = State(initialValue: event.repeats)
        _dayBefore = State(initialValue: event.remindDayBefore)
        _sameDay = State(initialValue: event.remindSameDay)
        _lead = State(initialValue: event.leadMinutes)
    }

    private var edited: ElderEvent {
        var e = event
        e.title = title.trimmingCharacters(in: .whitespacesAndNewlines)
        e.place = place.trimmingCharacters(in: .whitespacesAndNewlines)
        e.date = LocalDay(day, in: .current).description
        let hm = Calendar.current.dateComponents([.hour, .minute], from: time)
        e.time = allDay ? "" : String(format: "%02d:%02d", hm.hour ?? 10, hm.minute ?? 0)
        e.repeats = repeats
        e.remindDayBefore = dayBefore
        e.remindSameDay = sameDay
        e.leadMinutes = lead
        return e
    }

    /// The text rule while typing (only once there is a title).
    private var textProblem: String? {
        let e = edited
        guard !e.title.isEmpty else { return nil }
        if let p = AgendaText.problem(e.place, min: 0, max: AgendaText.placeMax) { return AgendaText.message(p, place: true) }
        return AgendaText.eventProblem(title: e.title, place: e.place).map { AgendaText.message($0, place: false) }
    }

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    TextField("Médico de cabecera", text: $title)
                        .accessibilityIdentifier("agenda.title")
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack {
                            ForEach(Self.suggestions, id: \.self) { s in
                                Button(s.trimmingCharacters(in: .whitespaces)) { title = s }
                                    .buttonStyle(.bordered)
                                    .font(.footnote)
                            }
                        }
                    }
                } header: {
                    HStack {
                        Text("Qué es")
                        Spacer()
                        Text("\(AgendaText.length(title))/\(AgendaText.titleMax)")
                            .foregroundStyle(AgendaText.length(title) > AgendaText.titleMax ? Brand.danger : .secondary)
                    }
                } footer: {
                    if let textProblem {
                        Text(textProblem).foregroundStyle(Brand.danger)
                    } else {
                        Text("Su móvil se lo enseñará y se lo leerá en voz alta. Sin teléfonos ni enlaces.")
                    }
                }

                Section("Dónde (opcional)") {
                    TextField("Centro de salud", text: $place)
                }

                Section {
                    DatePicker("Día", selection: $day, displayedComponents: .date)
                    Toggle("Todo el día", isOn: $allDay)
                    if !allDay {
                        DatePicker("Hora", selection: $time, displayedComponents: .hourAndMinute)
                    }
                    Picker("Se repite", selection: $repeats) {
                        ForEach(AgendaRepeat.allCases) { r in Text(r.label).tag(r) }
                    }
                }

                Section {
                    Toggle("La tarde antes, a las 20:00", isOn: $dayBefore)
                    Toggle(allDay ? "El mismo día, a las 10:00" : "El mismo día", isOn: $sameDay)
                    if sameDay && !allDay {
                        ScrollView(.horizontal, showsIndicators: false) {
                            HStack {
                                ForEach(AgendaTimes.leads, id: \.self) { m in
                                    leadChip(m)
                                }
                            }
                        }
                    }
                } header: {
                    Text("Avisarle")
                } footer: {
                    if !dayBefore && !sameDay {
                        Text("Sin avisos, su móvil solo se lo dirá si toca el reloj o pregunta qué tiene.")
                    } else {
                        Text("Su móvil le pone una tarjeta amarilla bajo el reloj y se lo dice en voz alta. De 22:00 a 7:00 no habla.")
                    }
                }

                if base != nil, [.older, .cameBack].contains(store.agendaTrust(event)) {
                    Section {
                        Label(store.agendaTrust(event) == .older
                              ? AgendaTrust.olderEditText + store.agendaLastKnownText(event.id)
                              : AgendaTrust.cameBackEditText,
                              systemImage: "exclamationmark.triangle.fill")
                            .foregroundStyle(.orange)
                            .accessibilityIdentifier("agenda.older")
                    }
                }

                if base != nil, store.agendaTrust(event) == .tampered {
                    Section {
                        Label(AgendaTrust.editorWarning(familyVersionKnown: store.agendaHasFamilyVersion(event.id),
                                                        oldCodeHere: store.agendaOldCodeHere(event.elderId),
                                                        cloud: store.agendaCloudRow(event),
                                                        today: LocalDay(Date(), in: .current)),
                              systemImage: "exclamationmark.shield.fill")
                            .foregroundStyle(Brand.danger)
                            .accessibilityIdentifier("agenda.tampered")
                    }
                }

                if let error {
                    Section {
                        Label(error, systemImage: "exclamationmark.triangle.fill")
                            .foregroundStyle(Brand.danger)
                            .accessibilityIdentifier("agenda.error")
                    }
                }

                if base != nil || store.agendaOutbox[event.id] != nil {
                    Section {
                        Button("Borrar de la agenda", role: .destructive) { confirmDelete = true }
                    }
                }
            }
            .navigationTitle(base == nil && store.agendaOutbox[event.id] == nil ? "Añadir a la agenda" : "Cambiar")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Cancelar") { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    if saving {
                        ProgressView()
                    } else {
                        Button("Guardar") { save() }
                            .disabled(edited.title.isEmpty)
                            .accessibilityIdentifier("agenda.save")
                    }
                }
            }
            .confirmationDialog(AgendaTrust.deleteQuestion(formTitle: event.title,
                                                           cloudTitle: store.agendaCloudRow(event)?.title ?? ""),
                                isPresented: $confirmDelete, titleVisibility: .visible) {
                Button("Borrar", role: .destructive) { remove() }
                Button("Cancelar", role: .cancel) {}
            }
            .interactiveDismissDisabled(saving)
        }
    }

    private func leadChip(_ minutes: Int) -> some View {
        let label = Self.leadLabels[minutes] ?? "\(minutes) min antes"
        return Group {
            if lead == minutes {
                Button(label) { lead = minutes }.buttonStyle(.borderedProminent)
            } else {
                Button(label) { lead = minutes }.buttonStyle(.bordered)
            }
        }
        .font(.footnote)
        .accessibilityAddTraits(lead == minutes ? .isSelected : [])
    }

    private var elderName: String {
        store.elders.first { $0.id == event.elderId }?.name ?? ""
    }

    private func save() {
        saving = true
        error = nil
        let e = edited
        Task {
            let result = await store.saveEvent(e, base: base)
            saving = false
            finish(result, done: "Guardado en la agenda de \(elderName). Su móvil lo tendrá en unos \(FamilyStore.phoneSyncMinutes) minutos.")
        }
    }

    private func remove() {
        // A change still waiting here: deleteEvent finds the cloud version it started on (if any).
        let target = base ?? event
        saving = true
        error = nil
        Task {
            let result = await store.deleteEvent(target)
            saving = false
            finish(result, done: "«\(target.title)» borrada en la nube.")
        }
    }

    private func finish(_ result: AgendaSaveResult, done: String) {
        switch result {
        case .saved:
            store.showToast(done, kind: .success)
            dismiss()
        case .queued:
            store.showToast("Guardado en este iPhone. Se mandará en cuanto haya conexión.", kind: .info)
            dismiss()
        case .conflict:
            store.showToast("Cambió en la nube antes de que llegara tu cambio. Tu cambio no se ha guardado: mira cómo"
                + " está y decide.", kind: .warning)
            dismiss()
        case .failed(let why):
            error = why
        }
    }
}
