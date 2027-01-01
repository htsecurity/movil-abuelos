import SwiftUI

/// A signed choice, independent of the phone's local permission to use location.
enum ChurchSetting: String {
    case on, off, paused
    static let target = "sound:churches"
    static let item = "button:churches"
    var enabled: Bool { self != .off }
    var nextArgs: String { enabled ? #"{"enabled":false}"# : #"{"enabled":true}"# }
    var message: String {
        switch self {
        case .on: return "Activado"
        case .off: return "Desactivado"
        case .paused: return "En pausa. En su móvil tiene que autorizar la ubicación precisa para Familia."
        }
    }
    static func pending(_ status: String, issued: Int64, now: Int64) -> Bool {
        (status == "pending" || status == "running") && issued > 0
            && issued >= now - 48 * 3_600_000 && issued <= now + 600_000
    }
}

struct ChurchCard: View {
    @EnvironmentObject private var store: FamilyStore
    @Environment(\.scenePhase) private var phase
    let elderID: String
    let cloud: RemoteCloud

    @State private var choice: ChurchSetting?
    @State private var status = "Consultando el móvil…"
    @State private var refresh = UUID()
    @State private var sending = false
    @State private var retry = false
    @State private var paired = false
    @State private var sent: String?
    @State private var previous: ChurchSetting?

    private var current: Bool {
        phase == .active && !Task.isCancelled && store.isCloudConfigured
            && RemoteCloud(url: store.supabaseUrl, key: store.supabaseKey) == cloud
            && store.currentElder.id == elderID && store.isLive(store.currentElder)
            && FamilyAppsRules.validOwner(elderID)
    }

    var body: some View {
        Card {
            CardHeader(title: "Silencio en iglesias",
                       subtitle: "A 300 m de una iglesia del mapa de España, silencia el timbre, los avisos y los vídeos. Al salir, el timbre y el altavoz vuelven al 100 % si no hay otro silencio activo.",
                       systemImage: "bell.slash.fill", tint: Brand.quiet)
            Text(status).font(.body.weight(.semibold))
                .frame(maxWidth: .infinity, alignment: .leading).accessibilityIdentifier("iglesias.estado")
            if let choice, paired {
                Button {
                    guard !sending, current else { return }
                    sending = true
                    status = "Enviando el cambio…"
                    Task { await send(choice) }
                } label: {
                    Text(choice.enabled ? "Desactivar" : "Activar")
                        .frame(maxWidth: .infinity, minHeight: 44)
                }
                .buttonStyle(.borderedProminent).tint(Brand.quiet).disabled(sending)
                .accessibilityLabel(choice.enabled ? "Desactivar silencio en iglesias" : "Activar silencio en iglesias")
                .accessibilityIdentifier("iglesias.cambiar")
            } else if retry {
                Button("Comprobar de nuevo") { refresh = UUID() }.frame(minHeight: 44)
            } else if choice != nil {
                Text("Vincula su móvil en «Su móvil» → «Apps de su móvil».").font(.callout)
            }
            Text("Necesita ubicación precisa autorizada en su móvil. También puede silenciarlo cerca de casa. Las alarmas siguen sonando.")
                .font(.footnote).foregroundStyle(.secondary)
        }
        .task(id: refresh) { await read() }
        .onChange(of: cloud) { _, _ in
            sent = nil
            previous = nil
            choice = nil
            refresh = UUID()
        }
        .onChange(of: phase) { _, value in
            if value == .active && !sending { refresh = UUID() }
        }
        .onReceive(NotificationCenter.default.publisher(for: RemotePairing.didChange)) { _ in
            if !sending { refresh = UUID() }
        }
    }

    @MainActor private func problem(_ message: String) {
        choice = nil
        status = message
        retry = true
    }

    @MainActor private func send(_ was: ChurchSetting) async {
        defer { sending = false }
        guard current, choice == was, let code = RemotePairing.code(for: elderID) else {
            problem("Comprueba que este iPhone siga vinculado a su móvil.")
            return
        }
        let row = RemoteStore.signedRow(code: code, elderId: elderID, kind: .refreshApps,
                                        target: ChurchSetting.target, label: "", args: was.nextArgs)
        let result = await RemoteAPI.insert(cloud, row: row)
        guard current else { return }
        guard case .success = result else { problem("No se pudo confirmar el envío."); return }
        sent = row["id"] as? String
        previous = was
        choice = nil
        status = "Cambio enviado. Falta la confirmación del móvil."
        refresh = UUID()
    }

    @MainActor private func read() async {
        guard current, !sending else { return }
        let request = refresh
        choice = nil
        retry = false
        let key = "elder_id=eq." + RemoteAPI.esc(elderID)
        let filter = sent.map { "&id=eq." + RemoteAPI.esc($0) } ?? ""
        let orderPath = "elder_commands?" + key + "&kind=eq.refresh_apps&target=eq."
            + RemoteAPI.esc(ChurchSetting.target) + filter + "&select=status,issued_at&order=created_at.desc&limit=1"
        let itemPath = "elder_apps?" + key + "&item_id=eq." + RemoteAPI.esc(ChurchSetting.item)
            + "&select=version_name&limit=1"
        for delay: UInt64 in [0, 2, 4, 8, 15, 15, 15] {
            if delay > 0 { try? await Task.sleep(nanoseconds: delay * 1_000_000_000) }
            guard current, refresh == request else { return }
            let orders = await RemoteAPI.rows(cloud, orderPath)
            guard current, refresh == request else { return }
            let items = await RemoteAPI.rows(cloud, itemPath)
            guard current, refresh == request else { return }
            guard case .success(let list) = orders, case .success(let rows) = items else {
                problem("No se pudo consultar el ajuste.")
                return
            }
            let value = ChurchSetting(rawValue: rows.first?["version_name"] as? String ?? "")
            let state = list.first?["status"] as? String ?? ""
            let stamp = (list.first?["issued_at"] as? NSNumber)?.int64Value ?? 0
            if ChurchSetting.pending(state, issued: stamp, now: Int64(Date().timeIntervalSince1970 * 1000))
                || (sent != nil && (list.isEmpty || state == "done" && (value == nil || value?.enabled == previous?.enabled))) {
                status = "Cambio enviado. Falta la confirmación del móvil."
                continue
            }
            let failed = sent != nil && state != "done"
            sent = nil
            guard let value else {
                problem("El móvil aún no informa de este ajuste. Comprueba que esté actualizado y conectado.")
                return
            }
            choice = value
            paired = RemotePairing.code(for: elderID) != nil
            status = (failed ? "El cambio no se aplicó. " : "") + value.message
            return
        }
        problem("Aún falta la confirmación del móvil.")
    }
}
