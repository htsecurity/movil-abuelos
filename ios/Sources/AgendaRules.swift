import CryptoKit
import Foundation

// Her agenda's shared rules (docs/AGENDA.md §3, §5, §7), Foundation + CryptoKit only: the signed
// text, the text rule and the notice times. Same verdicts as the phone's EventSigning, EventText
// and EventRules (shared vectors and samples in AgendaRulesTests and EventRulesSelfTest).

// MARK: - Wall-clock days and times (no zone, like a paper calendar)

/// A calendar day with no zone (event_date). Arithmetic runs in UTC so no zone can shift it.
struct LocalDay: Hashable, Comparable, CustomStringConvertible {
    let year: Int
    let month: Int
    let day: Int

    private static let utc: Calendar = {
        var c = Calendar(identifier: .gregorian)
        c.timeZone = TimeZone(identifier: "UTC")!
        return c
    }()

    init(year: Int, month: Int, day: Int) {
        self.year = year
        self.month = month
        self.day = day
    }

    /// Strict YYYY-MM-DD of a real day, else nil (2026-02-30 is nil).
    init?(_ text: String) {
        let parts = text.split(separator: "-", omittingEmptySubsequences: false)
        guard text.count == 10, parts.count == 3, parts[0].count == 4, parts[1].count == 2, parts[2].count == 2,
              parts.allSatisfy({ $0.allSatisfy(\.isASCII) && $0.allSatisfy(\.isNumber) }),
              let y = Int(parts[0]), let m = Int(parts[1]), let d = Int(parts[2]),
              let date = Self.utc.date(from: DateComponents(year: y, month: m, day: d)) else { return nil }
        let back = Self.utc.dateComponents([.year, .month, .day], from: date)
        guard back.year == y, back.month == m, back.day == d else { return nil }
        self.init(year: y, month: m, day: d)
    }

    /// The wall day of an instant in a zone.
    init(_ instant: Date, in zone: TimeZone) {
        var c = Calendar(identifier: .gregorian)
        c.timeZone = zone
        let p = c.dateComponents([.year, .month, .day], from: instant)
        self.init(year: p.year ?? 1970, month: p.month ?? 1, day: p.day ?? 1)
    }

    var description: String { String(format: "%04d-%02d-%02d", year, month, day) }

    /// Midnight UTC of this day: only for arithmetic and zone-free formatting.
    var utcDate: Date { Self.utc.date(from: DateComponents(year: year, month: month, day: day)) ?? Date(timeIntervalSince1970: 0) }

    func adding(days: Int) -> LocalDay {
        let d = Self.utc.date(byAdding: .day, value: days, to: utcDate) ?? utcDate
        let p = Self.utc.dateComponents([.year, .month, .day], from: d)
        return LocalDay(year: p.year ?? year, month: p.month ?? month, day: p.day ?? day)
    }

    func days(to other: LocalDay) -> Int {
        Self.utc.dateComponents([.day], from: utcDate, to: other.utcDate).day ?? 0
    }

    static func isLeap(_ y: Int) -> Bool { (y % 4 == 0 && y % 100 != 0) || y % 400 == 0 }

    /// This month and day in another year; 29 February falls on 28 February in other years.
    func sameDay(inYear y: Int) -> LocalDay {
        if month == 2 && day == 29 && !Self.isLeap(y) { return LocalDay(year: y, month: 2, day: 28) }
        return LocalDay(year: y, month: month, day: day)
    }

    static func < (a: LocalDay, b: LocalDay) -> Bool {
        (a.year, a.month, a.day) < (b.year, b.month, b.day)
    }
}

/// A wall-clock moment: a day and the minute of that day.
struct WallTime: Hashable, Comparable, CustomStringConvertible {
    let day: LocalDay
    let minute: Int

    init(_ day: LocalDay, _ minute: Int) {
        let shift = Int((Double(minute) / 1440).rounded(.down))
        self.day = shift == 0 ? day : day.adding(days: shift)
        self.minute = minute - shift * 1440
    }

    func adding(minutes: Int) -> WallTime { WallTime(day, minute + minutes) }

    var hm: String { String(format: "%02d:%02d", minute / 60, minute % 60) }
    var description: String { "\(day)T\(hm)" }

    /// The instant on a clock in this zone. A time in a DST gap moves forward.
    func instant(in zone: TimeZone) -> Date {
        var c = Calendar(identifier: .gregorian)
        c.timeZone = zone
        return c.date(from: DateComponents(year: day.year, month: day.month, day: day.day,
                                           hour: minute / 60, minute: minute % 60)) ?? day.utcDate
    }

    static func < (a: WallTime, b: WallTime) -> Bool { (a.day, a.minute) < (b.day, b.minute) }
}

// MARK: - Signature (docs/AGENDA.md §3)

enum AgendaSigner {
    /// First line of the signed text: an event signature never passes as a remote order.
    static let magic = "agenda-v1"

    static func canonical(elderId: String, id: String, title: String, place: String, date: String, time: String,
                          repeats: String, dayBefore: Bool, sameDay: Bool, lead: Int, signedAt: Int64) -> String {
        [magic, elderId, id, title, place, date, time, repeats, String(dayBefore), String(sameDay),
         String(lead), String(signedAt)].joined(separator: "\n")
    }

    /// Standard Base64 (padded) HMAC-SHA256 keyed with the normalized pairing code; nil for an invalid code.
    static func sign(code raw: String, canonical: String) -> String? {
        guard let code = RemoteSigner.normalizedCode(raw) else { return nil }
        let mac = HMAC<SHA256>.authenticationCode(for: Data(canonical.utf8), using: SymmetricKey(data: Data(code.utf8)))
        return Data(mac).base64EncodedString()
    }

    /// First line of a deletion's signed text (docs/AGENDA.md §3, «Firma de un borrado»).
    static let deleteMagic = "agenda-delete-v1"

    /// The signed text of a deletion: magic, elder, id, signed_at (a tombstone's content is not signed).
    static func deletionCanonical(elderId: String, id: String, signedAt: Int64) -> String {
        [deleteMagic, elderId, id, String(signedAt)].joined(separator: "\n")
    }

    static func signDeletion(code: String, elderId: String, id: String, signedAt: Int64) -> String? {
        sign(code: code, canonical: deletionCanonical(elderId: elderId, id: id, signedAt: signedAt))
    }

    static func verifiesDeletion(code: String?, elderId: String, id: String, signedAt: Int64, sig: String) -> Bool {
        guard let code, !sig.isEmpty, let s = signDeletion(code: code, elderId: elderId, id: id, signedAt: signedAt)
        else { return false }
        return s == sig
    }

    /// An event id bound to its elder (014's elder_events_id_ok): the first 16 hex digits of
    /// sha256(elder + "/" + the id's last 17 characters), then the id's last 18 characters. Idempotent.
    static func bindId(elderId: String, _ uuid: String) -> String {
        let x = uuid.lowercased()
        guard x.count == 36 else { return x }
        let rest = String(x.suffix(17))
        let hex = SHA256.hash(data: Data((elderId + "/" + rest).utf8)).map { String(format: "%02x", $0) }.joined()
        let h = Array(hex)
        return String(h[0..<8]) + "-" + String(h[8..<12]) + "-" + String(h[12..<16]) + String(x.suffix(18))
    }

    /// signed_at of a new version: max(now, the highest signed_at known + 1). Her phone and 014 refuse
    /// a version older than one they took, and another relative's clock may run ahead of this one
    /// (even by more than a day, if this iPhone's clock is behind). 014 keeps every signed_at in the
    /// cloud within a day of its clock; the +1 saturates anyway (Int64.max + 1 would trap).
    /// previous: only versions that reached the cloud or may still reach it, never a refused save.
    static func nextSignedAt(now: Date, previous: Int64?) -> Int64 {
        let ms = Int64((now.timeIntervalSince1970 * 1000).rounded(.down))
        guard let previous else { return ms }
        return max(ms, previous == .max ? .max : previous + 1)
    }

    /// The time line: HH:MM, "" for all day. The cloud sends «10:00:00»; seconds other than 00 are nil.
    static func timeText(_ raw: String?) -> String? {
        guard let raw, !raw.isEmpty else { return "" }
        let p = raw.split(separator: ":", omittingEmptySubsequences: false)
        guard p.count == 2 || p.count == 3, p.allSatisfy({ $0.count == 2 && $0.allSatisfy { $0.isASCII && $0.isNumber } }),
              let h = Int(p[0]), let m = Int(p[1]), h < 24, m < 60, p.count == 2 || p[2] == "00" else { return nil }
        return "\(p[0]):\(p[1])"
    }
}

// MARK: - Text rule (docs/AGENDA.md §5)

enum AgendaText {
    static let titleMax = 40
    static let placeMax = 40

    enum Problem: String { case tooLong = "too long", empty, oddChar = "invisible", link, number }

    /// 011's invisible list, C1 controls, and digits that are not 0-9 (full-width, circled...).
    private static let odd = rx(#"[\p{Cntrl}\u0080-\u009F­͏؜ᅟᅠ឴឵᠎​-‏"#
        + #"  ‪-‮⁠-⁯⠀ㅤ﻿ﾠ￹-￻"#
        + #"\x{E0000}-\x{E007F}²³¹٠-٩۰-۹०-९"#
        + #"⁰-⁹₀-₉①-⒛⓪-⓿❶-➓０-９"#
        + #"\x{1D7CE}-\x{1D7FF}]"#)
    /// A gap between the digits of one number: anything but a digit or a Latin letter (º and ª count as letters).
    private static let gap = #"[^0-9A-Za-z\u00AA\u00BA\u00C0-\u00D6\u00D8-\u00F6\u00F8-\u024F]"#
    /// The dot of a domain, also full-width and ideographic.
    private static let dot = #"[.\u3002\uFF0E\uFF61]"#
    private static let space = #"[ \u00A0\u202F]"#
    /// Endings that are never Spanish words: a link even with spaces around the dot («caixabank. com»).
    private static let strongEndings = "com|net|org|xyz|io|eu|gd|tk|ws|biz|icu|buzz|ru|cn|uk|ly|cf|gq|support"
        + "|help|shop|store|click|bank|secure|services"
    /// Every known ending: a link glued after the dot, or with spaces after it at the end of the text («bbva. es»).
    private static let endings = "com|net|org|es|info|xyz|top|ly|me|io|eu|gd|co|cc|tk|ws|biz|pro|click|link"
        + "|online|site|app|shop|store|live|vip|bank|cat|gal|eus|fr|pt|uk|de|it|ru|cn|us|tv|to|be|ch|nl|ml|ga|cf|gq"
        + "|buzz|icu|fun|club|bit|lat|mx|ar|cl|support|help|page|web|tech|center|services|secure|pay|cash|email|mobi"
        + "|digital|cloud|news|today|space|website"
    /// A scheme, www., a domain with a path, a known ending (docs/AGENDA.md §5). Run on ASCII-lowered text,
    /// as the phone's Java (?i) folds ASCII letters only.
    private static let link = rx("([a-z]{2,10}://|www" + space + "{0,2}" + dot
        + "|[a-z0-9-]" + dot + "[a-z]{2,}/"
        + "|[a-z0-9-]" + space + "{0,2}" + dot + space + "{0,2}(" + strongEndings + ")(?![a-z0-9])"
        + "|[a-z0-9-]" + space + "{0,2}" + dot + "(" + endings + ")(?![a-z0-9])"
        + "|[a-z0-9-]" + space + "{0,2}" + dot + space + "{1,2}(" + endings + #")(?![a-z0-9 \u00A0\u202F]))"#)
    /// A date that is not glued to more digits (taken out before the phone check).
    private static let date = rx("(?<![0-9])(?<![0-9]" + gap + "{1,3})("
        + "(19|20)[0-9]{2}[./-](0?[1-9]|1[0-2])[./-](0?[1-9]|[12][0-9]|3[01])"
        + "|(0?[1-9]|[12][0-9]|3[01])[./-](0?[1-9]|1[0-2])[./-]((19|20)[0-9]{2}|[0-9]{2})"
        + "|(0?[1-9]|[12][0-9]|3[01])/(0?[1-9]|1[0-2]))(?![0-9])(?!" + gap + "{1,3}[0-9]{3})")
    /// A time (10:30, 10.30, 10h30) that is not glued to more digits.
    private static let time = rx("(?<![0-9])(?<![0-9]" + gap + "{1,3})"
        + "([01]?[0-9]|2[0-3])[.:hH][0-5][0-9](?![0-9])(?!" + gap + "{1,3}[0-9]{3})")
    /// 9 or more digits joined by anything but letters (spaces, dots, commas, dashes, brackets, emoji...).
    private static let phone = rx("[0-9](?:" + gap + "*[0-9]){8,}")

    private static func rx(_ pattern: String) -> NSRegularExpression {
        // swiftlint:disable:next force_try
        try! NSRegularExpression(pattern: pattern)
    }

    private static func found(_ re: NSRegularExpression, _ s: String) -> Bool {
        re.firstMatch(in: s, range: NSRange(s.startIndex..., in: s)) != nil
    }

    private static func replaced(_ re: NSRegularExpression, _ s: String) -> String {
        re.stringByReplacingMatches(in: s, range: NSRange(s.startIndex..., in: s), withTemplate: " # ")
    }

    /// Lowers A-Z only (Unicode folding would also match «ſ» or the Kelvin sign as letters).
    private static func asciiLowered(_ s: String) -> String {
        var out = String.UnicodeScalarView()
        for u in s.unicodeScalars {
            out.append((65...90).contains(u.value) ? Unicode.Scalar(u.value + 32)! : u)
        }
        return String(out)
    }

    /// Characters as Postgres and Java count them: code points, so «🎂» is one.
    static func length(_ s: String) -> Int { s.unicodeScalars.count }

    static func hasOddChar(_ s: String) -> Bool { found(odd, s) }
    static func hasLink(_ s: String) -> Bool { found(link, asciiLowered(s)) }

    /// A phone-shaped run of digits, once the dates and then the times are taken out.
    static func hasPhone(_ s: String) -> Bool { found(phone, replaced(time, replaced(date, oneUnitPerCharacter(s)))) }

    /// Postgres counts an emoji as one character, NSRegularExpression as two UTF-16 units: the gaps
    /// of the phone check ({1,3}) count characters, so each character above U+FFFF becomes one «#»
    /// (it is a gap either way: not a digit, not a Latin letter).
    private static func oneUnitPerCharacter(_ s: String) -> String {
        var out = String.UnicodeScalarView()
        for u in s.unicodeScalars { out.append(u.value > 0xFFFF ? "#" : u) }
        return String(out)
    }

    /// nil when the text passes (agenda_text_ok(t, min, max)).
    static func problem(_ s: String, min: Int, max: Int) -> Problem? {
        if length(s) > max { return .tooLong }
        if length(trimSpaces(s)) < min { return .empty }
        if hasOddChar(s) { return .oddChar }
        if hasLink(s) { return .link }
        if hasPhone(s) { return .number }
        return nil
    }

    /// The whole rule for one event: title, place, and a number cut in two between them.
    static func eventProblem(title: String, place: String) -> Problem? {
        if let p = problem(title, min: 1, max: titleMax) { return p }
        if let p = problem(place, min: 0, max: placeMax) { return p }
        return hasPhone(title + " " + place) ? .number : nil
    }

    /// Postgres btrim(): spaces only, at both ends.
    private static func trimSpaces(_ s: String) -> String {
        var scalars = Array(s.unicodeScalars)
        while scalars.first == " " { scalars.removeFirst() }
        while scalars.last == " " { scalars.removeLast() }
        return String(String.UnicodeScalarView(scalars))
    }

    /// What the family reads under the form (docs/AGENDA.md; design §7).
    static func message(_ p: Problem, place: Bool) -> String {
        switch p {
        case .tooLong, .empty:
            return place ? "El sitio puede tener hasta 40 letras." : "Escribe qué es (hasta 40 letras)."
        case .link:
            return "Quita la dirección web: su móvil no lee enlaces. Si es un punto sin espacio, pon un espacio detrás."
        case .number:
            return "Quita el número de teléfono: su móvil no lee números largos."
        case .oddChar:
            return "Hay un carácter raro; escríbelo de nuevo."
        }
    }
}

// MARK: - Occurrences and notice times (docs/AGENDA.md §7; the phone's EventRules)

enum AgendaRepeat: String, CaseIterable, Identifiable, Codable {
    case none, weekly, yearly
    var id: String { rawValue }

    var label: String {
        switch self {
        case .none: return "No"
        case .weekly: return "Cada semana"
        case .yearly: return "Cada año"
        }
    }
}

struct AgendaNotice: Equatable {
    enum Kind { case dayBefore, sameDay }
    let kind: Kind
    let fire: WallTime
    /// Its card leaves her screen then (unless she opened it earlier).
    let until: WallTime
    /// Its own time is in the night because the event is (a 05:00 taxi): it speaks then.
    let speaksAtNight: Bool
    /// The start, and minutes before it on the real clock (nil: the notice is at a wall time).
    var start: WallTime? = nil
    var leadBeforeStart: Int? = nil

    /// When her phone gives it, in zone: as the phone's EventRules, a lead is counted on the real
    /// clock from the start (03:30 on the spring-forward night, 1 h before: 01:30, not 03:30).
    func fireInstant(in zone: TimeZone) -> Date {
        if let start, let leadBeforeStart {
            return start.instant(in: zone).addingTimeInterval(-Double(leadBeforeStart) * 60)
        }
        return fire.instant(in: zone)
    }
}

enum AgendaTimes {
    static let evening = 20 * 60
    static let eveningCardEnd = 22 * 60
    static let allDayNotice = 10 * 60
    static let allDayCardEnd = 13 * 60
    static let nightStart = 22 * 60
    static let nightEnd = 7 * 60
    static let shiftedMinLead = 5
    static let timedCardAfterStart = 60
    static let nightMaxLead = 60
    static let leads = [15, 30, 60, 120, 180]
    static let maxEvents = 300

    static func inNight(_ minute: Int) -> Bool { minute >= nightStart || minute < nightEnd }

    /// "HH:MM" as minutes of the day.
    static func minutes(_ hm: String) -> Int? {
        let p = hm.split(separator: ":")
        guard p.count == 2, let h = Int(p[0]), let m = Int(p[1]) else { return nil }
        return h * 60 + m
    }

    /// First occurrence on or after `from`; nil when a one-off event is already past.
    static func occurrence(date: LocalDay, repeats: AgendaRepeat, onOrAfter from: LocalDay) -> LocalDay? {
        if !(date < from) { return date }
        switch repeats {
        case .weekly:
            let days = date.days(to: from)
            return date.adding(days: (days + 6) / 7 * 7)
        case .yearly:
            let d = date.sameDay(inYear: from.year)
            return d < from ? date.sameDay(inYear: from.year + 1) : d
        case .none:
            return nil
        }
    }

    static func isOccurrence(date: LocalDay, repeats: AgendaRepeat, day: LocalDay) -> Bool {
        occurrence(date: date, repeats: repeats, onOrAfter: day) == day
    }

    /// The notices of one occurrence. `time` nil = all day.
    static func notices(occ: LocalDay, time: Int?, lead: Int, dayBefore: Bool, sameDay: Bool) -> [AgendaNotice] {
        let sameFire: WallTime
        let sameUntil: WallTime
        var startWall: WallTime?
        var leadBeforeStart: Int?
        if let time {
            let start = WallTime(occ, time)
            startWall = start
            leadBeforeStart = lead
            var fire = start.adding(minutes: -lead)
            if inNight(fire.minute) {
                if inNight(time) {
                    // A night event (05:00 taxi): never woken more than an hour before it.
                    leadBeforeStart = min(lead, nightMaxLead)
                    fire = start.adding(minutes: -min(lead, nightMaxLead))
                } else {
                    // A day event whose lead reaches into the night: told at 07:00 (or 5 min before).
                    leadBeforeStart = nil
                    fire = min(WallTime(occ, nightEnd), start.adding(minutes: -shiftedMinLead))
                }
            }
            sameFire = fire
            sameUntil = start.adding(minutes: timedCardAfterStart)
        } else {
            sameFire = WallTime(occ, allDayNotice)
            sameUntil = WallTime(occ, allDayCardEnd)
        }
        var out: [AgendaNotice] = []
        if dayBefore {
            let eve = occ.adding(days: -1)
            let fire = WallTime(eve, evening)
            var until = WallTime(eve, eveningCardEnd)
            if sameDay && sameFire < until { until = sameFire }
            if fire < until { out.append(AgendaNotice(kind: .dayBefore, fire: fire, until: until, speaksAtNight: false)) }
        }
        if sameDay {
            let speaks = time != nil && inNight(sameFire.minute)
            out.append(AgendaNotice(kind: .sameDay, fire: sameFire, until: sameUntil, speaksAtNight: speaks,
                                    start: startWall, leadBeforeStart: leadBeforeStart))
        }
        return out
    }
}
