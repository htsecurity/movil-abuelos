import Foundation

/// Rules for one medicine at several times of the day (Android MedTimes.java). Each time is its
/// own elder_reminders row with the same title; her phone rings and confirms each row on its own.
/// Pure Swift: MedTimesTests runs the same vectors as familia-android/tools/MedTimesSelfTest.java.
enum MedTimes {
    /// Most times one medicine can have in all (one row each), counting its rows already there.
    static let maxTimes = 6
    /// A fasting alert's time is the time of the test, so it has exactly one.
    static let fastingMaxTimes = 1
    /// Time of a new reminder, and of a text that is not a time.
    static let defaultTime = "09:00"
    /// «Añadir otra hora» suggests this hour first, then the next whole hours that fit.
    static let firstExtraHour = 12
    /// Least time between two doses of one medicine. Her phone shows a dose without an alarm from
    /// 30 min before to 90 min after its time (abueloos ReminderScheduler CONTEXT_BEFORE_MIN +
    /// CONTEXT_AFTER_MIN), so two doses closer than this could come up one right after the other.
    static let minGapMinutes = 120

    private static let hoursPerDay = 24
    private static let minutesPerHour = 60
    private static let minutesPerDay = hoursPerDay * minutesPerHour
    private static let defaultHour = 9
    /// atTimes and ofTimes say «la 01:00» (one o'clock) and «las» for every other hour.
    private static let singularHour = 1

    /// One quick option of the editor: a meal and its usual time.
    struct Meal: Equatable {
        let label: String
        let timeHm: String
    }

    /// The quick options, in the order of the day. Each time can be changed in the editor.
    static let meals = [
        Meal(label: "Desayuno", timeHm: "09:00"),
        Meal(label: "Comida", timeHm: "14:00"),
        Meal(label: "Cena", timeHm: "21:00"),
    ]

    /// What the rules need of a reminder already in the list.
    struct Row: Equatable {
        let id: String
        let title: String
        let timeHm: String
    }

    // MARK: Times

    /// "HH:mm" → (h, m); defaultTime when the text is not a time.
    static func parse(_ hm: String?) -> (hour: Int, minute: Int) {
        var h = defaultHour
        var m = 0
        if let hm {
            let parts = hm.trimmingCharacters(in: .whitespaces).components(separatedBy: ":")
            let hp = parts.first.map { Int($0.trimmingCharacters(in: .whitespaces)) } ?? nil
            let mp = parts.count > 1 ? Int(parts[1].trimmingCharacters(in: .whitespaces)) : 0
            if let hp, let mp {
                h = hp
                m = mp
            }
        }
        if h < 0 || h >= hoursPerDay { h = defaultHour }
        if m < 0 || m >= minutesPerHour { m = 0 }
        return (h, m)
    }

    static func format(_ hour: Int, _ minute: Int) -> String {
        String(format: "%02d:%02d", hour, minute)
    }

    /// Always "HH:mm" (zero-padded, 24 h), so times sort as text: "9:5" → "09:05".
    static func normalize(_ hm: String?) -> String {
        let t = parse(hm)
        return format(t.hour, t.minute)
    }

    /// Normalized, without repeats, in the order of the day.
    static func sortedUnique(_ times: [String]) -> [String] {
        var out: [String] = []
        for t in times.map(normalize) where !out.contains(t) { out.append(t) }
        return out.sorted()
    }

    /// True when the list holds the same time twice ("9:00" and "09:00" count as the same).
    static func hasRepeats(_ times: [String]) -> Bool {
        sortedUnique(times).count < times.count
    }

    static func maxTimes(fasting: Bool) -> Int {
        fasting ? fastingMaxTimes : maxTimes
    }

    /// Whether one more time fits.
    static func canAddTime(count: Int, fasting: Bool) -> Bool {
        count < maxTimes(fasting: fasting)
    }

    /// Minutes since midnight of "HH:mm".
    static func minutesOf(_ hm: String) -> Int {
        let t = parse(hm)
        return t.hour * minutesPerHour + t.minute
    }

    /// Minutes between two times of the day, the short way round midnight (23:30 to 00:30 = 60).
    static func gapMinutes(_ a: String, _ b: String) -> Int {
        let d = abs(minutesOf(a) - minutesOf(b))
        return min(d, minutesPerDay - d)
    }

    /// The first whole hour from firstExtraHour on (wrapping at midnight) at least minGapMinutes
    /// from every taken time; when none is, the middle of the longest stretch between two of them.
    static func suggestedExtraTime(_ taken: [String]) -> String {
        let used = sortedUnique(taken)
        for i in 0..<hoursPerDay {
            let t = format((firstExtraHour + i) % hoursPerDay, 0)
            if used.allSatisfy({ gapMinutes(t, $0) >= minGapMinutes }) { return t }
        }
        return middleOfLongestGap(used)
    }

    /// Middle of the longest stretch between consecutive times (round midnight too).
    private static func middleOfLongestGap(_ sorted: [String]) -> String {
        guard let first = sorted.first else { return format(firstExtraHour, 0) }
        var bestStart = 0
        var bestLength = -1
        for (i, t) in sorted.enumerated() {
            let start = minutesOf(t)
            let end = i + 1 < sorted.count ? minutesOf(sorted[i + 1]) : minutesOf(first) + minutesPerDay
            if end - start > bestLength {
                bestLength = end - start
                bestStart = start
            }
        }
        let mid = (bestStart + bestLength / 2) % minutesPerDay
        return format(mid / minutesPerHour, mid % minutesPerHour)
    }

    /// Two times, sorted, one of them from mine, that are less than minGapMinutes apart (the other
    /// from mine or from others); empty when there are none. Equal times are left to the repeat
    /// and clash checks.
    static func tooClose(_ mine: [String], _ others: [String]) -> [String] {
        let a = sortedUnique(mine)
        let all = sortedUnique(a + others)
        for t in a {
            for o in all where o != t && gapMinutes(t, o) < minGapMinutes {
                return [t, o].sorted()
            }
        }
        return []
    }

    // MARK: Same medicine

    /// Title compared without case, outer spaces or repeated inner spaces. Any Unicode space counts
    /// (a non-breaking space too), as in Android's MedTimes.titleKey.
    static func titleKey(_ title: String) -> String {
        title.split(whereSeparator: { $0.isWhitespace }).joined(separator: " ").lowercased()
    }

    static func sameMedicine(_ a: String, _ b: String) -> Bool {
        let ka = titleKey(a)
        return !ka.isEmpty && ka == titleKey(b)
    }

    /// The times among `times` at which another row (any id but ignoreId) already has this
    /// title, sorted. Saving there would make her phone ring twice for the same dose.
    static func clashes(_ rows: [Row], title: String, times: [String], ignoreId: String?) -> [String] {
        let wanted = sortedUnique(times)
        var out: [String] = []
        for r in rows where r.id != ignoreId && sameMedicine(r.title, title) {
            let t = normalize(r.timeHm)
            if wanted.contains(t) && !out.contains(t) { out.append(t) }
        }
        return out.sorted()
    }

    /// The times of the other rows (any id but ignoreId) with this title, sorted, without repeats.
    static func timesOf(_ rows: [Row], title: String, ignoreId: String?) -> [String] {
        sortedUnique(rows.filter { $0.id != ignoreId && sameMedicine($0.title, title) }.map(\.timeHm))
    }

    /// The other times of the same medicine as `row`, sorted, without its own time.
    static func otherTimes(_ rows: [Row], of row: Row) -> [String] {
        let own = normalize(row.timeHm)
        var out: [String] = []
        for r in rows where r.id != row.id && sameMedicine(r.title, row.title) {
            let t = normalize(r.timeHm)
            if t != own && !out.contains(t) { out.append(t) }
        }
        return out.sorted()
    }

    /// rows with `row` in place of the one with its id (added when there is none).
    static func withRow(_ rows: [Row], _ row: Row) -> [Row] {
        guard rows.contains(where: { $0.id == row.id }) else { return rows + [row] }
        return rows.map { $0.id == row.id ? row : $0 }
    }

    // MARK: What to tell the family

    /// Why these rows cannot be saved, in Spanish, or nil when they can. title and times are what
    /// the editor holds; ignoreId is the row being edited (nil for new rows).
    static func saveProblem(_ rows: [Row], title: String, times: [String], fasting: Bool, ignoreId: String?) -> String? {
        if titleKey(title).isEmpty { return "Escribe qué tiene que tomar." }
        if times.isEmpty { return "Elige al menos una hora." }
        if hasRepeats(times) { return "Has puesto dos veces la misma hora. Quita una." }
        if fasting && times.count > fastingMaxTimes {
            return "Un aviso en ayunas lleva una sola hora: la del análisis. Deja solo esa."
        }
        if times.count > maxTimes { return "Como mucho \(maxTimes) horas por medicina." }
        let clash = clashes(rows, title: title, times: times, ignoreId: ignoreId)
        if !clash.isEmpty {
            return "«\(trimmed(title))» ya suena \(atTimes(clash)). Quita esa hora para no avisarle dos veces."
        }
        let others = timesOf(rows, title: title, ignoreId: ignoreId)
        if !fasting && others.count + times.count > maxTimes { return tooMany(title, others) }
        let close = tooClose(times, others)
        if !close.isEmpty { return tooCloseText(title, close) }
        return nil
    }

    /// Why an existing row cannot be saved with these fields, or nil. Only what the edit itself
    /// changes is checked: a row whose title and time stay as they are saves even when another
    /// device already left a duplicate or a close time of it.
    static func editProblem(_ rows: [Row], id: String, title: String, time: String, fasting: Bool) -> String? {
        if let before = rows.first(where: { $0.id == id }), !titleKey(title).isEmpty,
           titleKey(before.title) == titleKey(title), normalize(before.timeHm) == normalize(time) {
            return nil
        }
        return saveProblem(rows, title: title, times: [time], fasting: fasting, ignoreId: id)
    }

    private static func tooMany(_ title: String, _ others: [String]) -> String {
        "«\(trimmed(title))» ya suena \(atTimes(others)). Como mucho \(maxTimes) horas por medicina."
    }

    private static func tooCloseText(_ title: String, _ pair: [String]) -> String {
        "«\(trimmed(title))» \(atTimes(pair)) son dos tomas demasiado seguidas. Deja al menos "
            + "\(minGapMinutes / minutesPerHour) horas entre una y otra: su móvil enseña cada aviso desde "
            + "media hora antes hasta hora y media después, y se podrían juntar."
    }

    /// Why `title` cannot be copied to `time`, in Spanish, or nil when it can.
    static func copyProblem(_ rows: [Row], title: String, time: String, fasting: Bool) -> String? {
        if fasting { return "Un aviso en ayunas lleva una sola hora: la del análisis. No se copia." }
        let one = [normalize(time)]
        let clash = clashes(rows, title: title, times: one, ignoreId: nil)
        if !clash.isEmpty { return "«\(trimmed(title))» ya suena \(atTimes(clash)). Elige otra hora." }
        let others = timesOf(rows, title: title, ignoreId: nil)
        if others.count + 1 > maxTimes { return tooMany(title, others) }
        let close = tooClose(one, others)
        if !close.isEmpty { return tooCloseText(title, close) }
        return nil
    }

    /// "a las 09:00", "a la 01:30", "a las 09:00 y 14:00", "a las 09:00, 14:00 y 21:00".
    static func atTimes(_ times: [String]) -> String {
        let t = sortedUnique(times)
        guard !t.isEmpty else { return "" }
        return (singular(t) ? "a la " : "a las ") + joinTimes(t)
    }

    /// "de las 09:00", "de la 01:30", "de las 14:00 y 21:00".
    static func ofTimes(_ times: [String]) -> String {
        let t = sortedUnique(times)
        guard !t.isEmpty else { return "" }
        return (singular(t) ? "de la " : "de las ") + joinTimes(t)
    }

    private static func singular(_ sorted: [String]) -> Bool {
        sorted.count == 1 && parse(sorted[0]).hour == singularHour
    }

    /// "09:00", "09:00 y 14:00", "09:00, 14:00 y 21:00".
    static func joinTimes(_ times: [String]) -> String {
        guard times.count > 1, let last = times.last else { return times.first ?? "" }
        return times.dropLast().joined(separator: ", ") + " y " + last
    }

    /// Caption under a row whose medicine also rings at other times; "" when it does not.
    static func alsoAtCaption(_ otherTimes: [String]) -> String {
        otherTimes.isEmpty ? "" : "También " + atTimes(otherTimes)
    }

    /// What the family reads once the rows are saved, before the cloud part of the message.
    static func savedWhat(title: String, times: [String]) -> String {
        let t = sortedUnique(times)
        if t.count == 1 { return "Aviso \(ofTimes(t)) guardado" }
        return "\(t.count) avisos de «\(trimmed(title))» guardados (\(joinTimes(t)))"
    }

    /// What the family reads once a copy is saved, before the cloud part of the message.
    static func copiedWhat(_ time: String) -> String {
        "Aviso copiado " + atTimes([time])
    }

    /// The part of the message that says which saved rows the cloud did not take: all of them
    /// ("la nube no lo aceptó") or only some ("no llegó a la nube el aviso de las 21:00").
    static func failedPart(_ failedTimes: [String], total: Int) -> String {
        let t = sortedUnique(failedTimes)
        if t.isEmpty || t.count >= total { return "la nube no lo aceptó" }
        if t.count == 1 { return "no llegó a la nube el aviso " + ofTimes(t) }
        return "no llegaron a la nube los avisos " + ofTimes(t)
    }

    private static func trimmed(_ s: String) -> String {
        s.trimmingCharacters(in: .whitespacesAndNewlines)
    }
}
