import SwiftUI
import PhotosUI
import AVFoundation

struct RemindersTab: View {
    @EnvironmentObject var store: FamilyStore
    @State private var editing: ElderReminder?

    var body: some View {
        let elder = store.currentElder
        let live = store.isLive(elder)
        let list = store.reminders(for: elder.id)
        let taken = list.filter { $0.status == .taken }.count
        let rows = list.map(\.medRow)

        List {
            if !list.isEmpty {
                Section {
                    HStack(spacing: 14) {
                        if live {
                            Gauge(value: Double(taken), in: 0...Double(max(list.count, 1))) {
                                EmptyView()
                            } currentValueLabel: {
                                Text("\(taken)/\(list.count)").font(.caption.bold())
                            }
                            .gaugeStyle(.accessoryCircularCapacity)
                            .tint(Brand.callGreen)
                        } else {
                            Image(systemName: "pills.fill")
                                .font(.title2)
                                .foregroundStyle(.white)
                                .frame(width: 52, height: 52)
                                .background(Brand.callGreen.gradient, in: Circle())
                        }
                        VStack(alignment: .leading, spacing: 2) {
                            Text(list.count == 1 ? "1 aviso al día" : "\(list.count) avisos al día").font(.headline)
                            Text(live
                                 ? "\(taken) de \(list.count) tomas confirmadas en su móvil"
                                 : "Cuando su móvil esté conectado verás aquí si las confirma")
                                .font(.footnote)
                                .foregroundStyle(.secondary)
                        }
                    }
                    .padding(.vertical, 4)
                }
            }

            Section {
                if list.isEmpty {
                    ContentUnavailableView {
                        Label("Sin avisos", systemImage: "pills")
                    } description: {
                        Text("Su móvil le avisará a pantalla completa y en voz alta a la hora de cada medicina.")
                    }
                }
                ForEach(list) { r in
                    Button { editing = r } label: {
                        ReminderRow(reminder: r, live: live && !r.isSample,
                                    also: MedTimes.alsoAtCaption(MedTimes.otherTimes(rows, of: r.medRow)),
                                    boxImage: r.hasBoxPhoto ? store.image(for: "box-\(r.id)") : nil,
                                    voiceURL: store.voiceURL(for: r))
                    }
                    .buttonStyle(.plain)
                }
                .onDelete { offsets in
                    store.deleteReminders(offsets.map { list[$0].id })
                }
            } header: {
                if !list.isEmpty { Text("Avisos de \(elder.name)") }
            } footer: {
                if !list.isEmpty { Text("Toca un aviso para cambiarlo. Desliza a la izquierda para quitarlo.") }
            }
        }
        .safeAreaInset(edge: .bottom) {
            AddButton(title: "Añadir medicina") {
                editing = ElderReminder(elderId: elder.id, timeHm: MedTimes.defaultTime, title: "",
                                        isFastingAlert: false, hasVoiceNote: false, hasBoxPhoto: false)
            }
        }
        .sheet(item: $editing) { r in
            ReminderEditor(reminder: r, isNew: !store.reminders.contains(where: { $0.id == r.id }))
        }
    }
}

struct ReminderRow: View {
    let reminder: ElderReminder
    let live: Bool
    /// "También a las 14:00 y 21:00" when the same medicine rings at other times, or "".
    let also: String
    let boxImage: UIImage?
    let voiceURL: URL?
    @StateObject private var player = VoicePlayer()

    var body: some View {
        HStack(alignment: .top, spacing: 12) {
            Text(reminder.timeHm)
                .font(.title3.weight(.bold).monospacedDigit())
                .frame(width: 62, alignment: .leading)

            VStack(alignment: .leading, spacing: 6) {
                VStack(alignment: .leading, spacing: 2) {
                    Text(reminder.title).font(.body.weight(.semibold))
                    if !also.isEmpty {
                        Text(also).font(.footnote).foregroundStyle(.secondary)
                    }
                }
                HStack(spacing: 6) {
                    if reminder.isFastingAlert {
                        Pill(text: "En ayunas", systemImage: "fork.knife", tint: .orange)
                    }
                    if let voiceURL {
                        Button {
                            player.toggle(voiceURL)
                        } label: {
                            Pill(text: player.isPlaying ? "Parar" : "Tu voz",
                                 systemImage: player.isPlaying ? "stop.fill" : "play.fill",
                                 tint: Brand.photosBlue)
                        }
                        .buttonStyle(.plain)
                    }
                    if live { statusPill }
                }
            }

            Spacer(minLength: 0)

            if let boxImage {
                Image(uiImage: boxImage)
                    .resizable()
                    .scaledToFill()
                    .frame(width: 48, height: 48)
                    .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
                    .accessibilityLabel("Foto de la caja")
            }
        }
        .padding(.vertical, 4)
    }

    @ViewBuilder private var statusPill: some View {
        switch reminder.status {
        case .taken: Pill(text: "Tomada", systemImage: "checkmark", tint: Brand.callGreen)
        case .late: Pill(text: "Sin confirmar", systemImage: "exclamationmark", tint: Brand.danger)
        case .upcoming: Pill(text: "Pendiente", systemImage: "clock", tint: .secondary)
        }
    }
}

struct ReminderEditor: View {
    @EnvironmentObject var store: FamilyStore
    @Environment(\.dismiss) private var dismiss
    let reminder: ElderReminder
    let isNew: Bool

    @State private var time: Date
    @State private var title: String
    @State private var fasting: Bool
    @State private var confirmDelete = false
    /// «¿A qué horas?» of a new medicine (MedTimes): the meals and the extra times.
    @State private var choices: [TimeChoice]
    /// Why Guardar or Copiar did not go ahead, in Spanish.
    @State private var problem: String?
    @State private var copying = false
    @State private var copyTime = Date()
    @State private var copyProblem: String?
    @State private var copyNotice: String?

    init(reminder: ElderReminder, isNew: Bool) {
        self.reminder = reminder
        self.isNew = isNew
        let parts = reminder.timeHm.split(separator: ":").compactMap { Int($0) }
        let date = Calendar.current.date(bySettingHour: parts.first ?? 9, minute: parts.count > 1 ? parts[1] : 0,
                                         second: 0, of: Date()) ?? Date()
        _time = State(initialValue: date)
        _title = State(initialValue: reminder.title)
        _fasting = State(initialValue: reminder.isFastingAlert)
        _choices = State(initialValue: MedTimes.meals.enumerated().map { i, meal in
            TimeChoice(label: meal.label, time: Self.date(meal.timeHm), selected: i == Self.preselectedMeal, extra: false)
        })
    }

    /// The first meal (Desayuno) starts chosen, like the single 09:00 of before.
    private static let preselectedMeal = 0

    private static func date(_ hm: String) -> Date {
        let t = MedTimes.parse(hm)
        return Calendar.current.date(bySettingHour: t.hour, minute: t.minute, second: 0, of: Date()) ?? Date()
    }

    private var trimmedTitle: String { title.trimmingCharacters(in: .whitespacesAndNewlines) }

    /// The chosen times of a new medicine, as the family set them (repeats included).
    private var chosenTimes: [String] { choices.filter(\.selected).map { Fmt.hourMinute($0.time) } }

    private var otherRows: [MedTimes.Row] { store.reminders(for: reminder.elderId).map(\.medRow) }

    private var timesFooter: String {
        let chosen = chosenTimes
        if fasting { return "En ayunas: elige una sola hora, la del análisis." }
        if chosen.isEmpty { return "Elige al menos una hora." }
        let when = "Su móvil le avisará \(MedTimes.atTimes(chosen))."
        if chosen.count == 1 { return when }
        let each = " Se crea un aviso por cada hora y cada toma se confirma por separado."
        return chosen.count >= MedTimes.maxTimes ? when + each + " Como mucho \(MedTimes.maxTimes) horas." : when + each
    }

    private var limitText: String {
        fasting ? "Un aviso en ayunas lleva una sola hora: la del análisis."
                : "Como mucho \(MedTimes.maxTimes) horas por medicina."
    }

    private func toggle(_ id: UUID) {
        guard let i = choices.firstIndex(where: { $0.id == id }) else { return }
        if !choices[i].selected && !MedTimes.canAddTime(count: chosenTimes.count, fasting: fasting) {
            problem = limitText
            return
        }
        choices[i].selected.toggle()
    }

    /// A new time of a meal chooses it, when it still fits.
    private func timeChanged(_ id: UUID) {
        guard let i = choices.firstIndex(where: { $0.id == id }), !choices[i].selected,
              MedTimes.canAddTime(count: chosenTimes.count, fasting: fasting) else { return }
        choices[i].selected = true
    }

    private func addExtra() {
        guard MedTimes.canAddTime(count: chosenTimes.count, fasting: fasting) else {
            problem = limitText
            return
        }
        let t = MedTimes.suggestedExtraTime(chosenTimes)
        choices.append(TimeChoice(label: "Otra hora", time: Self.date(t), selected: true, extra: true))
    }

    private func save() {
        recorder.stop()
        if isNew {
            let chosen = chosenTimes
            if let p = MedTimes.saveProblem(otherRows, title: trimmedTitle, times: chosen, fasting: fasting, ignoreId: nil) {
                problem = p
                return
            }
            var base = reminder
            base.title = trimmedTitle
            base.isFastingAlert = fasting
            store.addReminders(MedTimes.sortedUnique(chosen).map { base.newRow(at: $0) },
                               boxPhoto: boxImage, voiceFile: recorder.recordedURL)
        } else {
            let hm = Fmt.hourMinute(time)
            if let p = MedTimes.editProblem(otherRows, id: reminder.id, title: trimmedTitle, time: hm, fasting: fasting) {
                problem = p
                return
            }
            store.saveReminder(edited(), boxPhoto: boxImage, voiceFile: recorder.recordedURL)
        }
        dismiss()
    }

    /// The reminder with the editor's time, title and fasting flag.
    private func edited() -> ElderReminder {
        var r = reminder
        r.timeHm = Fmt.hourMinute(time)
        r.title = trimmedTitle
        r.isFastingAlert = fasting
        return r
    }

    /// «Copiar a otra hora»: checks the editor's own changes first, then asks for the new time.
    private func startCopy() {
        let hm = Fmt.hourMinute(time)
        var p = MedTimes.editProblem(otherRows, id: reminder.id, title: trimmedTitle, time: hm, fasting: fasting)
        if p == nil && fasting { p = MedTimes.copyProblem(otherRows, title: trimmedTitle, time: hm, fasting: true) }
        if let p {
            problem = p
            return
        }
        let taken = MedTimes.withRow(otherRows, edited().medRow)
            .filter { MedTimes.sameMedicine($0.title, trimmedTitle) }.map(\.timeHm)
        copyTime = Self.date(MedTimes.suggestedExtraTime(taken))
        copying = true
    }

    /// Saves the editor's changes (when there are any), then adds the same medicine at copyTime as
    /// a new row with its own copy of the box photo and of the voice, with one message for both.
    private func finishCopy() {
        let t = Fmt.hourMinute(copyTime)
        let r = edited()
        // Again here, on the list as it is now: the editor's own fields are what gets saved with the copy.
        if let p = MedTimes.editProblem(otherRows, id: r.id, title: r.title, time: r.timeHm, fasting: fasting) {
            copyProblem = p
            return
        }
        if let p = MedTimes.copyProblem(MedTimes.withRow(otherRows, r.medRow), title: r.title, time: t, fasting: fasting) {
            copyProblem = p
            return
        }
        recorder.stop()
        let stored = store.reminders.first { $0.id == r.id }
        let mustSave = stored == nil || boxImage != nil || recorder.recordedURL != nil || stored?.title != r.title
            || stored?.timeHm != r.timeHm || stored?.isFastingAlert != r.isFastingAlert
        // What the original holds once saved: the store keeps its own photo state (putReminder).
        let source = stored ?? r
        let photo = boxImage ?? (source.hasBoxPhoto ? store.image(for: "box-\(source.id)") : nil)
        let voice = recorder.recordedURL ?? store.voiceURL(for: source)
        store.copyReminder(saving: mustSave ? r : nil, boxPhoto: boxImage, voiceFile: recorder.recordedURL,
                           copy: r.newRow(at: t), copyPhoto: photo, copyVoice: voice)
        if photo == nil && (source.hasBoxPhoto || source.photoObject != nil) {
            copyNotice = "La foto de la caja aún no ha llegado a este iPhone. Ponla en el aviso \(MedTimes.ofTimes([t])) si quieres."
        } else {
            copying = false
            dismiss()
        }
    }
    @State private var boxItem: PhotosPickerItem?
    @State private var boxImage: UIImage?
    @StateObject private var recorder = VoiceRecorder()

    /// «Quitar foto»: removed in the store; saveReminder then keeps the store's state.
    private func removeBoxPhoto() {
        if store.reminders.contains(where: { $0.id == reminder.id }) { store.removePhoto(.reminders, rowId: reminder.id) }
        boxItem = nil
        boxImage = nil
    }

    private let suggestions = ["Pastilla de la tensión", "Pastilla del azúcar", "Sintrom", "Gotas de los ojos", "Análisis de sangre"]

    var body: some View {
        NavigationStack {
            Form {
                if isNew {
                    Section {
                        ForEach($choices) { $choice in
                            TimeChoiceRow(choice: $choice,
                                          onToggle: { toggle(choice.id) },
                                          onTimeChanged: { timeChanged(choice.id) },
                                          onRemove: { choices.removeAll { $0.id == choice.id } })
                        }
                        Button(action: addExtra) {
                            Label("Añadir otra hora", systemImage: "plus.circle.fill")
                                .frame(minHeight: 44)
                        }
                        .disabled(!MedTimes.canAddTime(count: chosenTimes.count, fasting: fasting))
                    } header: {
                        Text("¿A qué horas?")
                    } footer: {
                        Text(timesFooter)
                    }
                } else {
                    Section {
                        DatePicker("Hora", selection: $time, displayedComponents: .hourAndMinute)
                            .datePickerStyle(.wheel)
                            .labelsHidden()
                            .frame(maxWidth: .infinity)
                    }
                }

                Section {
                    TextField("¿Qué tiene que tomar?", text: $title, axis: .vertical)
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack {
                            ForEach(suggestions, id: \.self) { s in
                                Button(s) { title = s }
                                    .buttonStyle(.bordered)
                                    .font(.footnote)
                            }
                        }
                    }
                } footer: {
                    Text("Escríbelo como se lo dirías tú: «la pastilla pequeña de la mañana». Su móvil se lo leerá en voz alta.")
                }

                Section {
                    Toggle(isOn: $fasting) {
                        Label("Es en ayunas", systemImage: "fork.knife")
                    }
                } footer: {
                    Text(fasting
                         ? "Su móvil le dirá «HOY NO DESAYUNES» todas las mañanas mientras este aviso exista. Quítalo después del análisis."
                         : "Para análisis: su móvil le dirá «No desayunes».")
                }

                Section {
                    PhotosPicker(selection: $boxItem, matching: .images) {
                        HStack {
                            Label(boxImage == nil ? "Foto de la caja" : "Cambiar foto de la caja", systemImage: "camera.viewfinder")
                            Spacer()
                            if let boxImage {
                                Image(uiImage: boxImage)
                                    .resizable().scaledToFill()
                                    .frame(width: 40, height: 40)
                                    .clipShape(RoundedRectangle(cornerRadius: 8))
                            }
                        }
                    }
                    let stored = store.reminders.first { $0.id == reminder.id }
                    if boxImage != nil || stored?.hasBoxPhoto == true || stored?.photoObject != nil {
                        PhotoStatusView(kind: .reminders, rowId: reminder.id, elderId: reminder.elderId,
                                        picked: boxImage != nil,
                                        removeTitle: PhotoCopy.removeBoxTitle,
                                        removeMessage: PhotoCopy.removeBoxMessage,
                                        onRemove: removeBoxPhoto)
                    }
                    VoiceRecorderRow(recorder: recorder)
                } header: {
                    Text("Ayudas (opcional)")
                } footer: {
                    Text(PhotoCopy.boxFooter)
                }

                if !isNew {
                    Section {
                        Button(action: startCopy) {
                            Label("Copiar a otra hora", systemImage: "plus.square.on.square")
                                .frame(minHeight: 44)
                        }
                    } footer: {
                        Text("Crea otro aviso igual (nombre, foto de la caja y tu voz) a la hora que elijas, para que suene varias veces al día.")
                    }

                    Section {
                        Button("Quitar este aviso", role: .destructive) { confirmDelete = true }
                    }
                }
            }
            .navigationTitle(isNew ? "Nueva medicina" : "Cambiar medicina")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Cancelar") {
                        recorder.discard()
                        dismiss()
                    }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Guardar", action: save)
                        .disabled(trimmedTitle.isEmpty)
                }
            }
            .confirmationDialog("¿Quitar el aviso \(MedTimes.ofTimes([reminder.timeHm]))?", isPresented: $confirmDelete, titleVisibility: .visible) {
                Button("Quitar", role: .destructive) {
                    recorder.discard()
                    store.deleteReminders([reminder.id])
                    dismiss()
                }
            }
            .alert("No se puede guardar", isPresented: Binding(get: { problem != nil }, set: { if !$0 { problem = nil } })) {
                Button("Vale", role: .cancel) {}
            } message: {
                Text(problem ?? "")
            }
            .sheet(isPresented: $copying) { copySheet }
            .onChange(of: boxItem) { _, item in
                Task {
                    if let data = try? await item?.loadTransferable(type: Data.self),
                       let img = UIImage(data: data) {
                        boxImage = img
                    }
                }
            }
        }
    }
}

extension ReminderEditor {
    /// The time picker of «Copiar a otra hora».
    var copySheet: some View {
        NavigationStack {
            Form {
                Section {
                    DatePicker("Hora", selection: $copyTime, displayedComponents: .hourAndMinute)
                        .datePickerStyle(.wheel)
                        .labelsHidden()
                        .frame(maxWidth: .infinity)
                } footer: {
                    Text("Otro aviso de «\(trimmedTitle)» a esta hora. Cada toma se confirma por separado.")
                }
            }
            .navigationTitle("Copiar a otra hora")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Cancelar") { copying = false }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Copiar", action: finishCopy)
                }
            }
            .alert("No se puede copiar", isPresented: Binding(get: { copyProblem != nil }, set: { if !$0 { copyProblem = nil } })) {
                Button("Vale", role: .cancel) {}
            } message: {
                Text(copyProblem ?? "")
            }
            .alert("Copiado sin la foto de la caja", isPresented: Binding(get: { copyNotice != nil }, set: { if !$0 { copyNotice = nil } })) {
                Button("Vale", role: .cancel) {
                    copying = false
                    dismiss()
                }
            } message: {
                Text(copyNotice ?? "")
            }
        }
        .presentationDetents([.medium, .large])
    }
}

/// One time of a new medicine: a meal (tap to choose) or an extra time (always chosen, removable).
struct TimeChoice: Identifiable, Equatable {
    let id = UUID()
    let label: String
    var time: Date
    var selected: Bool
    let extra: Bool
}

struct TimeChoiceRow: View {
    @Binding var choice: TimeChoice
    let onToggle: () -> Void
    let onTimeChanged: () -> Void
    let onRemove: () -> Void

    var body: some View {
        HStack(spacing: 12) {
            if choice.extra {
                // Always chosen: a mark to read, not a button (its time and «Quitar» follow).
                mark.accessibilityHidden(true)
            } else {
                Button(action: onToggle) { mark }
                    .buttonStyle(.plain)
                    .accessibilityLabel("\(choice.label), \(choice.selected ? "elegida" : "sin elegir")")
            }
            Spacer(minLength: 0)
            DatePicker(choice.label, selection: $choice.time, displayedComponents: .hourAndMinute)
                .labelsHidden()
                .onChange(of: choice.time) { _, _ in onTimeChanged() }
            if choice.extra {
                Button(role: .destructive, action: onRemove) {
                    Image(systemName: "minus.circle.fill")
                        .font(.title2)
                        .foregroundStyle(Brand.danger)
                        .frame(minWidth: 44, minHeight: 44)
                }
                .buttonStyle(.borderless)
                .accessibilityLabel("Quitar la hora \(Fmt.hourMinute(choice.time))")
            }
        }
    }

    private var mark: some View {
        HStack(spacing: 12) {
            Image(systemName: choice.selected ? "checkmark.circle.fill" : "circle")
                .font(.title2)
                .foregroundStyle(choice.selected ? Brand.callGreen : Color.secondary)
            Text(choice.label).font(.body.weight(.semibold))
        }
        .frame(minHeight: 44)
        .contentShape(Rectangle())
    }
}

// MARK: - Voice

struct VoiceRecorderRow: View {
    @ObservedObject var recorder: VoiceRecorder
    @StateObject private var player = VoicePlayer()

    var body: some View {
        HStack {
            Button {
                Task { await recorder.toggle() }
            } label: {
                Label(label, systemImage: recorder.isRecording ? "stop.circle.fill" : "mic.circle.fill")
                    .foregroundStyle(recorder.isRecording ? Brand.danger : Color.accentColor)
            }
            .buttonStyle(.borderless)
            Spacer()
            if recorder.isRecording {
                Text("\(recorder.elapsed) s")
                    .font(.subheadline.monospacedDigit())
                    .foregroundStyle(Brand.danger)
            } else if let url = recorder.recordedURL {
                Button {
                    player.toggle(url)
                } label: {
                    Image(systemName: player.isPlaying ? "stop.fill" : "play.fill")
                }
                .buttonStyle(.bordered)
                .accessibilityLabel(player.isPlaying ? "Parar" : "Escuchar")
            }
        }
        if let problem = recorder.problem {
            Text(problem).font(.footnote).foregroundStyle(Brand.danger)
        }
    }

    private var label: String {
        if recorder.isRecording { return "Grabando… toca para parar" }
        return recorder.recordedURL == nil ? "Grabar el aviso con tu voz" : "Volver a grabar"
    }
}

@MainActor
final class VoiceRecorder: ObservableObject {
    @Published private(set) var isRecording = false
    @Published private(set) var recordedURL: URL?
    @Published private(set) var elapsed = 0
    @Published private(set) var problem: String?

    private var recorder: AVAudioRecorder?
    private var timer: Timer?
    private let maxSeconds = 15
    private let url = FileManager.default.temporaryDirectory.appendingPathComponent("family_voice.m4a")

    func toggle() async {
        if isRecording { stop(); return }
        let allowed = await AVAudioApplication.requestRecordPermission()
        guard allowed else {
            problem = "Sin permiso para el micrófono. Actívalo en Ajustes › AbueloOS Familia."
            return
        }
        do {
            let session = AVAudioSession.sharedInstance()
            try session.setCategory(.playAndRecord, mode: .default, options: [.defaultToSpeaker])
            try session.setActive(true)
            let rec = try AVAudioRecorder(url: url, settings: [
                AVFormatIDKey: Int(kAudioFormatMPEG4AAC),
                AVSampleRateKey: 22050,
                AVNumberOfChannelsKey: 1,
                AVEncoderAudioQualityKey: AVAudioQuality.high.rawValue
            ])
            guard rec.record(forDuration: TimeInterval(maxSeconds)) else {
                problem = "No se pudo empezar a grabar."
                return
            }
            recorder = rec
            problem = nil
            recordedURL = nil
            elapsed = 0
            isRecording = true
            timer = Timer.scheduledTimer(withTimeInterval: 1, repeats: true) { [weak self] _ in
                Task { @MainActor in
                    guard let self else { return }
                    self.elapsed += 1
                    if self.elapsed >= self.maxSeconds || self.recorder?.isRecording == false { self.stop() }
                }
            }
        } catch {
            problem = "No se pudo grabar: \(error.localizedDescription)"
        }
    }

    func stop() {
        guard isRecording else { return }
        recorder?.stop()
        timer?.invalidate()
        timer = nil
        isRecording = false
        try? AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation)
        if FileManager.default.fileExists(atPath: url.path), elapsed > 0 {
            recordedURL = url
        }
    }

    func discard() {
        stop()
        recordedURL = nil
        try? FileManager.default.removeItem(at: url)
    }
}

@MainActor
final class VoicePlayer: NSObject, ObservableObject, AVAudioPlayerDelegate {
    @Published private(set) var isPlaying = false
    private var player: AVAudioPlayer?

    func toggle(_ url: URL) {
        if isPlaying {
            player?.stop()
            isPlaying = false
            try? AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation)
            return
        }
        try? AVAudioSession.sharedInstance().setCategory(.playback)
        player = try? AVAudioPlayer(contentsOf: url)
        player?.delegate = self
        isPlaying = player?.play() ?? false
    }

    nonisolated func audioPlayerDidFinishPlaying(_ player: AVAudioPlayer, successfully flag: Bool) {
        Task { @MainActor in
            self.isPlaying = false
            try? AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation)
        }
    }
}
