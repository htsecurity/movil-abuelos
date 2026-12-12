import SwiftUI

/// «Volumen de su móvil» in Su móvil, right under «A distancia»: the minimum level of three groups
/// of sounds of their phone, sent as a signed set_volume order (docs/REMOTE_ORDERS.md §3). Shows the
/// args of the newest done order as the last level put, never as live. Same card as familia-android
/// RemoteVolumeCard.
struct RemoteVolumeSection: View {
    @EnvironmentObject var store: FamilyStore
    @StateObject private var volume = RemoteVolumeStore()
    @Environment(\.scenePhase) private var scenePhase
    @Environment(\.phoneTabVisit) private var visit

    var body: some View {
        let look = look(now: Date())
        Section {
            ForEach(VolumeArgs.Group.allCases) { group in
                VolumeGroupRow(group: group, value: look.shown?[group], canEdit: look.canEdit) { delta in
                    volume.step(group, by: delta)
                }
                .modifier(anchor("group.\(group)"))
            }
            // Re-drawn every 30 s so «hace X», «Aún sin recoger» and «Hecho en su móvil» age on their own.
            TimelineView(.periodic(from: .now, by: 30)) { context in
                VolumeStatusView(look: self.look(now: context.date))
            }
            .modifier(anchor("status"))

            Button {
                Task { await volume.send() }
            } label: {
                Text(look.sendLabel)
                    .font(.headline)
                    .multilineTextAlignment(.center)
                    .frame(maxWidth: .infinity, minHeight: 44)
            }
            .buttonStyle(.borderedProminent)
            .tint(Brand.photosBlue)
            .disabled(!look.canSend)
            .accessibilityIdentifier("volume.send")
            .modifier(anchor("send"))

            if look.canDiscard {
                Button("Descartar cambios") { volume.discard() }
                    .frame(minHeight: 44)
                    .tint(Brand.photosBlue)
                    .accessibilityIdentifier("volume.discard")
            }
            Button("Elegir todo al máximo") { volume.chooseAllMax() }
                .frame(minHeight: 44)
                .tint(Brand.photosBlue)
                .disabled(!look.canMax)
                .accessibilityIdentifier("volume.max")
        } header: {
            Text("Volumen de su móvil")
        } footer: {
            Text("Su móvil mantiene como mínimo este volumen: puede subirlo con el botón de subir del lateral"
                 + " (también en una llamada o con la radio), pero nunca baja de aquí. Los recordatorios de"
                 + " medicinas suenan siempre al máximo. Hay un mínimo para que nunca deje de oír las llamadas;"
                 + " para silenciarlo del todo, usa «Lugares en silencio».")
        }
    }

    private func anchor(_ key: String) -> VolumeRowAnchor {
        VolumeRowAnchor(key: key, volume: volume, family: store, active: scenePhase == .active, visit: visit,
                        // A value, so the anchor's body (and its onChange) runs again when it changes.
                        who: "\(store.selectedElderId)|\(store.isCloudConfigured)|\(store.supabaseUrl)")
    }

    private func look(now: Date) -> VolumeCardLook {
        volume.state.look(cloud: store.isCloudConfigured, paired: volume.isPaired, now: now, relative: Fmt.relative)
    }
}

/// How many times «Su móvil» was left (ContentView counts them): a new visit drops the volume
/// choices not sent yet, as familia-android does.
private struct PhoneTabVisitKey: EnvironmentKey {
    static let defaultValue = 0
}

extension EnvironmentValues {
    var phoneTabVisit: Int {
        get { self[PhoneTabVisitKey.self] }
        set { self[PhoneTabVisitKey.self] = newValue }
    }
}

/// Tells the store which rows of the card are on screen: Form rows are lazy, so the card reads when
/// any of its rows appears and follows its order only while one stays visible and the app is in front.
private struct VolumeRowAnchor: ViewModifier {
    let key: String
    let volume: RemoteVolumeStore
    let family: FamilyStore
    let active: Bool
    let visit: Int
    /// Grandparent and cloud: the card reads again when either changes.
    let who: String

    func body(content: Content) -> some View {
        content
            .onAppear { volume.rowAppeared(key, family: family, visit: visit) }
            .onDisappear { volume.rowDisappeared(key) }
            .onChange(of: who) { _, _ in volume.refresh(family) }
            .onChange(of: visit) { _, newVisit in volume.startVisit(newVisit) }
            .onChange(of: active, initial: true) { _, isActive in volume.setActive(isActive, family: family) }
            // Another cloud removes the pairing codes after its first answers, so the URL alone is too early.
            .onReceive(NotificationCenter.default.publisher(for: RemotePairing.didChange)) { _ in
                volume.pairingChanged()
            }
    }
}

/// Icon, name, value and the − / + buttons with a 10-step bar between them.
private struct VolumeGroupRow: View {
    let group: VolumeArgs.Group
    /// nil until the first read answered.
    let value: Int?
    let canEdit: Bool
    let onStep: (Int) -> Void

    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            header
                .accessibilityElement(children: .ignore)
                .accessibilityLabel(group.title)
                .accessibilityValue(value.map { "\($0) por ciento" } ?? "comprobando")
                .accessibilityHint("\(group.subtitle). Como mínimo \(group.floor) por ciento.")

            HStack(spacing: 12) {
                VolumeStepButton(symbol: "minus", label: "Bajar \(group.spoken)",
                                 enabled: canEdit && value.map { VolumeArgs.canLower(group, $0) } == true) { onStep(-1) }
                    .accessibilityIdentifier("volume.\(group).lower")
                VolumeLevelBar(value: value, tint: group.tint)
                VolumeStepButton(symbol: "plus", label: "Subir \(group.spoken)",
                                 enabled: canEdit && value.map(VolumeArgs.canRaise) == true) { onStep(1) }
                    .accessibilityIdentifier("volume.\(group).raise")
            }
        }
        .padding(.vertical, 4)
    }

    /// Icon, name and value in one line; at accessibility text sizes the name gets the whole width.
    @ViewBuilder private var header: some View {
        if typeSize.isAccessibilitySize {
            VStack(alignment: .leading, spacing: 4) {
                HStack {
                    icon
                    Spacer(minLength: 8)
                    valueText
                }
                titles
            }
        } else {
            HStack(alignment: .center, spacing: 12) {
                icon
                titles
                Spacer(minLength: 8)
                valueText
            }
        }
    }

    private var icon: some View {
        Image(systemName: group.symbol)
            .font(.title3)
            .foregroundStyle(group.tint)
            .frame(minWidth: 28)
    }

    private var titles: some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(group.title).font(.headline)
            Text("\(group.subtitle) · mínimo\u{00A0}\(group.floor)\u{00A0}%")
                .font(.caption)
                .foregroundStyle(.secondary)
        }
        .fixedSize(horizontal: false, vertical: true)
    }

    private var valueText: some View {
        Text(value.map { "\($0)\u{00A0}%" } ?? "…")
            .font(.title3.weight(.bold))
            .monospacedDigit()
            .fixedSize()
    }
}

private struct VolumeStepButton: View {
    let symbol: String
    let label: String
    let enabled: Bool
    let action: () -> Void
    /// 44 pt at the default text size, growing with it but capped so the bar keeps room.
    @ScaledMetric(relativeTo: .title3) private var scaledSize: CGFloat = 44
    private var size: CGFloat { min(scaledSize, 64) }

    var body: some View {
        Button(action: action) {
            Image(systemName: symbol)
                .font(.title3.weight(.bold))
                .foregroundStyle(Brand.accent)
                .frame(width: size, height: size)
                .background(Brand.accent.opacity(0.08), in: Circle())
                .contentShape(Circle())
        }
        // Several buttons in one Form row: each must take only its own taps.
        .buttonStyle(.borderless)
        .disabled(!enabled)
        .opacity(enabled ? 1 : 0.3)
        .accessibilityLabel(label)
    }
}

/// Ten small blocks, filled up to the value (nil = unknown, all empty).
private struct VolumeLevelBar: View {
    let value: Int?
    let tint: Color

    var body: some View {
        let filled = (value ?? 0) / VolumeArgs.step
        HStack(spacing: 3) {
            ForEach(0..<(VolumeArgs.max / VolumeArgs.step), id: \.self) { i in
                RoundedRectangle(cornerRadius: 3, style: .continuous)
                    .fill(i < filled ? tint : Color(.systemFill))
                    .frame(height: 12)
            }
        }
        .frame(maxWidth: .infinity)
        .accessibilityHidden(true)
    }
}

/// Pills and lines under the three groups: cloud, pairing, the order in flight and the last level put.
private struct VolumeStatusView: View {
    let look: VolumeCardLook

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            if !look.cloud {
                line("Conecta la nube para cambiar su volumen.")
            } else {
                if !look.paired {
                    Pill(text: "Sin vincular", systemImage: "exclamationmark.triangle.fill", tint: .orange)
                    line("Primero vincula su móvil en «Apps de su móvil», justo encima. Después podrás cambiar su"
                         + " volumen desde aquí.")
                }
                if let pill = look.pill {
                    Pill(text: pill.text, systemImage: pill.symbol, tint: pill.tint)
                }
                if let draftLine = look.draftLine { line(draftLine) }
                if let detail = look.detail { line(detail) }
                if let lastPut = look.lastPut { line(lastPut) }
            }
        }
        .padding(.vertical, 4)
        .frame(maxWidth: .infinity, alignment: .leading)
        .accessibilityElement(children: .combine)
        .accessibilityIdentifier("volume.status")
    }

    private func line(_ text: String) -> some View {
        Text(text)
            .font(.footnote)
            .foregroundStyle(.secondary)
            .fixedSize(horizontal: false, vertical: true)
    }
}

private extension VolumeArgs.Group {
    var symbol: String {
        switch self {
        case .ring: return "bell.fill"
        case .call: return "phone.fill"
        case .media: return "speaker.wave.2.fill"
        }
    }

    var tint: Color {
        switch self {
        case .ring: return .orange
        case .call: return Brand.callGreen
        case .media: return Brand.radioWarm
        }
    }
}

private extension VolumePill {
    var symbol: String {
        switch self {
        case .sendFailed, .expired, .failed: return "exclamationmark.triangle.fill"
        case .sending, .waiting, .late: return "clock.fill"
        case .draft: return "info.circle.fill"
        case .done: return "checkmark.circle.fill"
        }
    }

    var tint: Color {
        switch self {
        case .sendFailed, .failed: return Brand.danger
        case .sending, .waiting: return Brand.photosBlue
        case .draft, .expired, .late: return .orange
        case .done: return Brand.callGreen
        }
    }
}
