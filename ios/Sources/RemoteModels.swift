import Foundation
import SwiftUI
import UIKit

/// Order kinds the phone understands (docs/REMOTE_ORDERS.md). A struct, not an enum, so a
/// kind this app does not know still decodes and shows up by its raw name.
struct RemoteKind: RawRepresentable, Hashable, Codable {
    let rawValue: String

    init(rawValue: String) { self.rawValue = rawValue }

    static let hideApp = RemoteKind(rawValue: "hide_app")
    static let showApp = RemoteKind(rawValue: "show_app")
    static let openApp = RemoteKind(rawValue: "open_app")
    static let addButton = RemoteKind(rawValue: "add_button")
    static let removeButton = RemoteKind(rawValue: "remove_button")
    static let refreshApps = RemoteKind(rawValue: "refresh_apps")
    static let setVolume = RemoteKind(rawValue: VolumeArgs.kind)

    /// Short Spanish description for "Últimas órdenes".
    var title: String {
        switch self {
        case .hideApp: return "Ocultar"
        case .showApp: return "Mostrar"
        case .openApp: return "Abrir"
        case .addButton: return "Poner botón"
        case .removeButton: return "Quitar botón"
        case .refreshApps: return "Actualizar lista"
        case .setVolume: return "Volumen"
        default: break
        }
        return rawValue
    }
}

/// One row of elder_apps (written only by the phone).
struct RemoteApp: Identifiable, Equatable {
    var id: String { itemId }
    let itemId: String
    let kind: String
    let label: String
    let packageName: String
    let url: String
    let versionName: String
    let isSystem: Bool
    let hidden: Bool
    let approved: Bool
    let onHome: Bool
    let buttonLabel: String
    let iconPNG: Data?

    var isWeb: Bool { kind == "web" }
    var displayName: String { label.isEmpty ? (packageName.isEmpty ? url : packageName) : label }
    var icon: UIImage? { iconPNG.flatMap(UIImage.init(data:)) }
    var isProtected: Bool { !isWeb && RemoteRules.isProtected(packageName) }

    init(row: [String: Any]) {
        itemId = row["item_id"] as? String ?? ""
        kind = row["kind"] as? String ?? "app"
        label = row["label"] as? String ?? ""
        packageName = row["package_name"] as? String ?? ""
        url = row["url"] as? String ?? ""
        versionName = row["version_name"] as? String ?? ""
        isSystem = row["is_system"] as? Bool ?? false
        hidden = row["hidden"] as? Bool ?? false
        approved = row["approved"] as? Bool ?? false
        onHome = row["on_home"] as? Bool ?? false
        buttonLabel = row["button_label"] as? String ?? ""
        let b64 = row["icon_png"] as? String ?? ""
        iconPNG = b64.isEmpty ? nil : Data(base64Encoded: b64, options: .ignoreUnknownCharacters)
    }
}

/// One row of elder_commands, as shown in "Últimas órdenes".
struct RemoteCommand: Identifiable, Equatable {
    let id: String
    let kind: String
    let target: String
    let label: String
    let status: String
    let result: String
    let createdAt: Date?

    var isPending: Bool { status == "pending" }

    var summary: String {
        if kind == RemoteKind.refreshApps.rawValue && target == ChurchSetting.target {
            return "Silencio en iglesias"
        }
        let what = RemoteKind(rawValue: kind).title
        let name = RemoteRules.quickPickName(target) ?? (label.isEmpty ? target : label)
        return name.isEmpty ? what : "\(what) · \(name)"
    }

    var statusText: String {
        switch status {
        case "pending": return "Esperando a su móvil"
        case "running": return "Su móvil lo está haciendo"
        case "done": return "Hecho"
        case "failed": return "No se pudo"
        case "rejected": return "Su móvil no lo aceptó"
        case "cancelled": return "Cancelada"
        default: return status
        }
    }

    var statusColor: Color {
        switch status {
        case "done": return Brand.callGreen
        case "failed", "rejected": return Brand.danger
        case "cancelled": return .secondary
        default: return Brand.photosBlue
        }
    }

    init(row: [String: Any]) {
        id = row["id"] as? String ?? ""
        kind = row["kind"] as? String ?? ""
        target = row["target"] as? String ?? ""
        label = row["label"] as? String ?? ""
        status = row["status"] as? String ?? ""
        result = row["result"] as? String ?? ""
        createdAt = RemoteRules.parseDate(row["created_at"] as? String ?? "")
    }
}

/// Client-side copies of the phone's rules, so the family never sends an order the phone
/// would only reject. The phone still checks everything itself.
enum RemoteRules {
    /// Her home pill fits 10 characters (spec §5.4, graft A5).
    static let maxButtonLabel = FamilyLabels.max
    static let createdBy = "AbueloOS Familia (iPhone)"

    struct QuickPick: Identifiable {
        var id: String { package }
        let name: String
        let package: String
        let symbol: String
        /// Her home button text: whole words, at most 10 characters (cutting «Google Fotos» gives
        /// «GOOGLE FOT»). Not «FOTOS»: her home already has a FOTOS button, her family album.
        let label: String
    }

    static let quickPicks = [
        QuickPick(name: "WhatsApp", package: "com.whatsapp", symbol: "message.fill", label: "WHATSAPP"),
        QuickPick(name: "YouTube", package: "com.google.android.youtube", symbol: "play.rectangle.fill", label: "YOUTUBE"),
        QuickPick(name: "Google Fotos", package: "com.google.android.apps.photos", symbol: "photo.on.rectangle", label: "GALERÍA"),
        QuickPick(name: "Google Maps", package: "com.google.android.apps.maps", symbol: "map.fill", label: "MAPAS"),
        QuickPick(name: "Google Meet", package: "com.google.android.apps.tachyon", symbol: "video.fill", label: "MEET"),
    ]

    static func quickPickName(_ package: String) -> String? {
        quickPicks.first { $0.package == package }?.name
    }

    private static let protectedExact: Set<String> = [
        "org.abueloos.os", "com.android.vending", "com.google.android.gms", "com.google.android.gsf",
        "com.android.phone", "com.android.server.telecom", "com.google.android.dialer", "com.android.dialer",
        "com.android.settings", "com.android.systemui", "com.google.android.permissioncontroller",
        "com.android.permissioncontroller", "com.google.android.tts",
    ]

    /// Never hide these (docs/REMOTE_ORDERS.md). The phone also protects its factory launcher.
    static func isProtected(_ package: String) -> Bool {
        protectedExact.contains(package)
            || package.hasPrefix("com.android.providers.")
            || package.hasPrefix("com.google.android.providers.")
    }

    static func isHTTPS(_ raw: String) -> Bool {
        guard let url = URL(string: raw.trimmingCharacters(in: .whitespacesAndNewlines)) else { return false }
        return url.scheme?.lowercased() == "https" && !(url.host ?? "").isEmpty
    }

    /// Button text as the phone shows it: upper case, at most 10 characters, no emoji, single line.
    /// Button text to suggest for an app: the quick pick's own, else its name cleaned, in capitals.
    static func suggestedLabel(package: String, name: String) -> String {
        quickPicks.first { $0.package == package }?.label ?? buttonLabel(name)
    }

    static func buttonLabel(_ raw: String) -> String {
        FamilyLabels.clean(raw).uppercased()
    }

    /// While the family types: like buttonLabel but keeps spaces, because a trailing space is
    /// where the next word starts. buttonLabel trims it when the order is sent.
    static func typedButtonLabel(_ raw: String) -> String {
        FamilyLabels.filterInput(raw.replacingOccurrences(of: "\n", with: " ")).uppercased()
    }

    /// args are signed byte for byte, so build the text once (sorted keys, no escaped slashes).
    static func argsJSON(_ dict: [String: Any]) -> String {
        guard !dict.isEmpty,
              let data = try? JSONSerialization.data(withJSONObject: dict, options: [.sortedKeys, .withoutEscapingSlashes]),
              let text = String(data: data, encoding: .utf8) else { return "{}" }
        return text
    }

    static func parseDate(_ s: String) -> Date? {
        let frac = ISO8601DateFormatter()
        frac.formatOptions = [.withInternetDateTime, .withFractionalSeconds]
        if let d = frac.date(from: s) { return d }
        let plain = ISO8601DateFormatter()
        plain.formatOptions = [.withInternetDateTime]
        return plain.date(from: s)
    }
}
