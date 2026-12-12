import Foundation

/// The args text of a "set_volume" order (docs/REMOTE_ORDERS.md §3): exactly
/// {"ring":R,"call":C,"media":M}, keys in that order, no spaces, each value a multiple of 10 between
/// its floor and 100. It is signed byte for byte, so it is built with a fixed format and never with
/// JSONSerialization (RemoteRules.argsJSON sorts the keys). Same rules as familia-android VolumeArgs.
enum VolumeArgs {
    static let kind = "set_volume"
    static let max = 100
    static let step = 10

    /// The three groups of sounds of their phone.
    enum Group: Int, CaseIterable, Identifiable {
        case ring, call, media

        var id: Int { rawValue }

        /// Lowest level: below it they could stop hearing calls or the radio.
        var floor: Int {
            switch self {
            case .ring, .call: return 30
            case .media: return 10
            }
        }

        var title: String {
            switch self {
            case .ring: return "Timbre y avisos"
            case .call: return "Llamadas"
            case .media: return "Radio y voz"
            }
        }

        var subtitle: String {
            switch self {
            case .ring: return "Llamadas que entran y avisos"
            case .call: return "Lo que oye al hablar"
            case .media: return "La radio, la voz del móvil y vídeos"
            }
        }

        /// How VoiceOver names it inside a sentence («Bajar timbre y avisos»).
        var spoken: String { title.lowercased() }
    }

    /// Three percents.
    struct Levels: Equatable, CustomStringConvertible {
        let ring: Int
        let call: Int
        let media: Int

        subscript(group: Group) -> Int {
            switch group {
            case .ring: return ring
            case .call: return call
            case .media: return media
            }
        }

        /// A copy with one group changed.
        func with(_ group: Group, _ value: Int) -> Levels {
            Levels(ring: group == .ring ? value : ring,
                   call: group == .call ? value : call,
                   media: group == .media ? value : media)
        }

        var isAllMax: Bool { ring == VolumeArgs.max && call == VolumeArgs.max && media == VolumeArgs.max }

        var description: String { "\(ring)/\(call)/\(media)" }
    }

    /// What their phone does when the family never set a level: everything at 100.
    static let defaultLevels = Levels(ring: max, call: max, media: max)

    static func isValid(_ group: Group, _ value: Int) -> Bool {
        value >= group.floor && value <= max && value % step == 0
    }

    static func isValid(_ levels: Levels?) -> Bool {
        guard let levels else { return false }
        return Group.allCases.allSatisfy { isValid($0, levels[$0]) }
    }

    /// The exact args text that is signed and sent, or nil for levels the phone would reject.
    static func format(_ levels: Levels) -> String? {
        guard isValid(levels) else { return nil }
        return "{\"ring\":\(levels.ring),\"call\":\(levels.call),\"media\":\(levels.media)}"
    }

    /// Levels of an args text, or nil when it is not exactly the format above with valid values.
    static func parse(_ args: String?) -> Levels? {
        guard let args else { return nil }
        var scanner = StrictScanner(Array(args.utf8))
        guard scanner.expect("{\"ring\":"), let ring = scanner.number(),
              scanner.expect(",\"call\":"), let call = scanner.number(),
              scanner.expect(",\"media\":"), let media = scanner.number(),
              scanner.expect("}"), scanner.atEnd else { return nil }
        let levels = Levels(ring: ring, call: call, media: media)
        return isValid(levels) ? levels : nil
    }

    /// value moved by delta steps of 10, kept between the group's floor and 100 on the 10 grid.
    static func step(_ group: Group, _ value: Int, by delta: Int) -> Int {
        let snapped = Int((Double(value) / Double(step)).rounded(.toNearestOrAwayFromZero)) * step
        return Swift.max(group.floor, Swift.min(max, snapped + delta * step))
    }

    static func canLower(_ group: Group, _ value: Int) -> Bool { value > group.floor }

    static func canRaise(_ value: Int) -> Bool { value >= 0 && value < max }

    /// "timbre 70 %, llamadas 100 %, radio y voz 60 %", or "todo al máximo".
    static func describe(_ levels: Levels) -> String {
        if levels.isAllMax { return "todo al máximo" }
        return "timbre \(levels.ring) %, llamadas \(levels.call) %, radio y voz \(levels.media) %"
    }

    // MARK: Picking from the latest orders (newest first)

    static func isWaiting(_ status: String) -> Bool { status == "pending" || status == "running" }

    static func isRefused(_ status: String) -> Bool { status == "failed" || status == "rejected" }

    /// Index of the newest done row with valid args, or nil (then their phone is at defaultLevels).
    static func currentIndex(_ newestFirst: [VolumeOrder]) -> Int? {
        newestFirst.firstIndex { $0.status == "done" && parse($0.args) != nil }
    }

    /// 0 when the newest row is still pending or running, else nil.
    static func waitingIndex(_ newestFirst: [VolumeOrder]) -> Int? {
        guard let newest = newestFirst.first, isWaiting(newest.status) else { return nil }
        return 0
    }

    // MARK: How a waiting or refused order is told to the family

    /// Their phone refuses orders older than this (docs/REMOTE_ORDERS.md §4, point 4).
    static let orderMaxAge: TimeInterval = 48 * 60 * 60
    /// How long the card follows a fresh order before calling it late.
    static let watchDuration: TimeInterval = 120
    /// How an older phone app answers an order kind it does not know.
    static let unknownOrderPrefix = "Orden desconocida"
    static let needsPhoneUpdate = "Su móvil necesita actualizar su app para poder cambiar el volumen."

    /// The phone's reason for a refused order, or a plain request to update an older phone app.
    static func failedText(_ result: String?) -> String {
        let reason = result ?? ""
        if reason.hasPrefix(unknownOrderPrefix) { return needsPhoneUpdate }
        return "No se pudo: " + (reason.isEmpty ? "su móvil no lo aceptó." : reason)
    }

    /// Older than their phone accepts (cloud created_at; a few minutes of clock skew do not matter).
    static func tooOld(createdAt: Date?, now: Date) -> Bool {
        guard let createdAt else { return false }
        return now.timeIntervalSince(createdAt) > orderMaxAge
    }

    /// A waiting order is late once the card stopped following it (watchOver). One this card sent
    /// goes by that local clock only, so an iPhone whose clock runs ahead of the cloud never calls a
    /// fresh order late; any other one is also late when its cloud age passed watchDuration.
    static func isLate(createdAt: Date?, now: Date, watchOver: Bool, sentHere: Bool) -> Bool {
        if sentHere { return watchOver }
        guard let createdAt else { return watchOver }
        return watchOver || now.timeIntervalSince(createdAt) > watchDuration
    }
}

/// One set_volume row of elder_commands, as the volume card reads it.
struct VolumeOrder: Equatable, Identifiable {
    let id: String
    let status: String
    let args: String
    let result: String
    let createdAt: Date?
    let updatedAt: Date?

    init(id: String = "", status: String, args: String, result: String = "",
         createdAt: Date? = nil, updatedAt: Date? = nil) {
        self.id = id
        self.status = status
        self.args = args
        self.result = result
        self.createdAt = createdAt
        self.updatedAt = updatedAt
    }

    init(row: [String: Any]) {
        self.init(id: row["id"] as? String ?? "",
                  status: row["status"] as? String ?? "",
                  args: row["args"] as? String ?? "",
                  result: row["result"] as? String ?? "",
                  createdAt: RemoteRules.parseDate(row["created_at"] as? String ?? ""),
                  updatedAt: RemoteRules.parseDate(row["updated_at"] as? String ?? ""))
    }

    /// When their phone answered, or when it was created if the cloud has no answer time.
    var settledAt: Date? { updatedAt ?? createdAt }

    func with(status newStatus: String) -> VolumeOrder {
        VolumeOrder(id: id, status: newStatus, args: args, result: result, createdAt: createdAt, updatedAt: updatedAt)
    }
}

/// Byte scanner for VolumeArgs.parse: literal text and numbers written as 0 or 1-3 digits
/// without a leading zero. Anything else (spaces, signs, decimals, quotes) fails.
private struct StrictScanner {
    private let bytes: [UInt8]
    private var index = 0

    init(_ bytes: [UInt8]) { self.bytes = bytes }

    var atEnd: Bool { index == bytes.count }

    mutating func expect(_ literal: String) -> Bool {
        let wanted = Array(literal.utf8)
        guard bytes.count - index >= wanted.count, Array(bytes[index..<index + wanted.count]) == wanted else {
            return false
        }
        index += wanted.count
        return true
    }

    mutating func number() -> Int? {
        let zero = UInt8(ascii: "0"), nine = UInt8(ascii: "9")
        var digits: [UInt8] = []
        while index < bytes.count, bytes[index] >= zero, bytes[index] <= nine, digits.count <= 3 {
            digits.append(bytes[index])
            index += 1
        }
        guard !digits.isEmpty, digits.count <= 3, digits.count == 1 || digits[0] != zero else { return nil }
        return digits.reduce(0) { $0 * 10 + Int($1 - zero) }
    }
}
