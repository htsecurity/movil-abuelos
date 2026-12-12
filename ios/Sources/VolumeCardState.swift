import Foundation

/// A short state label of the volume card. The view picks the icon and colour.
enum VolumePill: Equatable {
    case sendFailed, sending, draft, expired, late, waiting, failed, done

    var text: String {
        switch self {
        case .sendFailed: return "No se pudo enviar"
        case .sending, .waiting: return "Enviando a su móvil…"
        case .draft: return "Sin enviar"
        case .expired: return "Caducado"
        case .late: return "Aún sin recoger"
        case .failed: return "No se pudo"
        case .done: return "Hecho en su móvil"
        }
    }
}

/// Everything the volume card shows, worked out once per redraw from VolumeCardState.
struct VolumeCardLook: Equatable {
    let cloud: Bool
    let paired: Bool
    let canEdit: Bool
    /// The levels on the bars; nil until the first read answered.
    let shown: VolumeArgs.Levels?
    let pill: VolumePill?
    let draftLine: String?
    let detail: String?
    let lastPut: String?
    let sendLabel: String
    let canSend: Bool
    let canDiscard: Bool
    let canMax: Bool
}

/// What the volume card knows about one grandparent (familia-android RemoteVolumeCard.State).
/// A value: RemoteVolumeStore replaces it on every change. Everything that depends on the clock
/// takes `now`, so the tests can pin it.
struct VolumeCardState: Equatable {
    /// How long «Hecho en su móvil» stays after their phone answered.
    static let doneShown: TimeInterval = 10 * 60

    /// Newest set_volume orders, newest first; nil until the first read answered.
    var rows: [VolumeOrder]?
    var readError: String?
    var readAt: Date?
    var sending = false
    var sendError: String?
    /// Levels chosen here and not sent yet; nil = show what their phone has or is getting.
    var draft: VolumeArgs.Levels?
    /// The waiting order this card follows, and until when.
    var watchedId: String?
    var watchUntil: Date = .distantPast
    /// The last order this card sent itself (its age is told by the local clock only).
    var sentId: String?

    // MARK: Orders

    /// Newest done order with valid args, or nil (then their phone is at 100/100/100).
    var currentOrder: VolumeOrder? {
        guard let rows, let i = VolumeArgs.currentIndex(rows) else { return nil }
        return rows[i]
    }

    /// The newest order when it is still pending or running, else nil.
    var waitingOrder: VolumeOrder? {
        guard let rows, let i = VolumeArgs.waitingIndex(rows) else { return nil }
        return rows[i]
    }

    var current: VolumeArgs.Levels {
        currentOrder.flatMap { VolumeArgs.parse($0.args) } ?? VolumeArgs.defaultLevels
    }

    /// What their phone has, or is about to get when an order waits. nil until the first read.
    var target: VolumeArgs.Levels? {
        guard rows != nil else { return nil }
        return waitingOrder.flatMap { VolumeArgs.parse($0.args) } ?? current
    }

    var shown: VolumeArgs.Levels? { draft ?? target }

    /// The card keeps re-reading this order (every few seconds) while this is true.
    func isFollowing(now: Date) -> Bool {
        guard let watchedId, let waiting = waitingOrder else { return false }
        return waiting.id == watchedId && now < watchUntil
    }

    // MARK: Choices

    /// A choice equal to what their phone has (or is getting) is no longer a draft.
    func choosing(_ levels: VolumeArgs.Levels) -> VolumeCardState {
        var next = self
        next.draft = levels == target ? nil : levels
        next.sendError = nil
        return next
    }

    func stepping(_ group: VolumeArgs.Group, by delta: Int) -> VolumeCardState {
        guard let shown else { return self }
        return choosing(shown.with(group, VolumeArgs.step(group, shown[group], by: delta)))
    }

    /// «Descartar cambios»: the choice and the message about it go.
    func discarding() -> VolumeCardState {
        var next = droppingDraft()
        next.sendError = nil
        return next
    }

    /// Leaving the tab or switching grandparent: only the choice goes; a send error stays, so
    /// «El cambio anterior que esperaba también se ha retirado…» is not lost (as on Android).
    func droppingDraft() -> VolumeCardState {
        var next = self
        next.draft = nil
        return next
    }

    /// Follows a waiting order for 2 minutes from the first time this card sees it.
    func watching(_ orderId: String, now: Date) -> VolumeCardState {
        guard orderId != watchedId else { return self }
        var next = self
        next.watchedId = orderId
        next.watchUntil = now.addingTimeInterval(VolumeArgs.watchDuration)
        return next
    }

    /// A copy with `order` in place of the row with its id, or first when it is not there.
    func replacing(_ order: VolumeOrder) -> VolumeCardState {
        var next = self
        let list = rows ?? []
        next.rows = list.contains { $0.id == order.id }
            ? list.map { $0.id == order.id ? order : $0 }
            : [order] + list
        return next
    }

    /// A copy where the orders with these ids read as cancelled.
    func cancelling(_ ids: [String]) -> VolumeCardState {
        var next = self
        next.rows = rows?.map { ids.contains($0.id) ? $0.with(status: "cancelled") : $0 }
        return next
    }

    // MARK: What the card shows

    func look(cloud: Bool, paired: Bool, now: Date, relative: (Date) -> String) -> VolumeCardLook {
        let shown = self.shown
        let canEdit = cloud && paired && shown != nil && !sending
        return VolumeCardLook(
            cloud: cloud,
            paired: paired,
            canEdit: canEdit,
            shown: shown,
            pill: pill(now: now),
            draftLine: draft != nil && !sending
                ? "Aún no se ha enviado: pulsa «Poner este volumen» para que se ponga en su móvil." : nil,
            detail: detail(now: now),
            lastPut: lastPutLine(relative: relative),
            sendLabel: sendLabel(now: now),
            canSend: canEdit && (draft != nil || !waitingActive(now: now)),
            canDiscard: draft != nil && !sending,
            canMax: canEdit && !(shown?.isAllMax ?? true))
    }

    /// Short state of the choice or order in flight or of the newest one, or nil when nothing is new.
    func pill(now: Date) -> VolumePill? {
        if sendError != nil { return .sendFailed }
        if sending { return .sending }
        if draft != nil { return .draft }
        guard let newest = rows?.first else { return nil }
        if VolumeArgs.isWaiting(newest.status) {
            if VolumeArgs.tooOld(createdAt: newest.createdAt, now: now) { return .expired }
            return isLate(newest, now: now) ? .late : .waiting
        }
        if VolumeArgs.isRefused(newest.status) { return .failed }
        return justDone(newest, now: now) ? .done : nil
    }

    func detail(now: Date) -> String? {
        if let sendError { return sendError }
        if sending { return nil }
        guard let rows else { return readError ?? "Comprobando…" }
        if let readError { return readError }
        guard let newest = rows.first else { return nil }
        if VolumeArgs.isWaiting(newest.status) {
            if VolumeArgs.tooOld(createdAt: newest.createdAt, now: now) {
                return "Su móvil lleva más de 2 días sin recogerlo y ya no lo pondrá. Envíalo otra vez con el"
                    + " botón azul cuando su móvil tenga internet."
            }
            return isLate(newest, now: now) ? "Su móvil aún no lo ha recogido. Se pondrá en cuanto tenga internet."
                : "Lo recoge en menos de un minuto."
        }
        if VolumeArgs.isRefused(newest.status) { return VolumeArgs.failedText(newest.result) }
        if justDone(newest, now: now) && !newest.result.isEmpty { return newest.result }
        return nil
    }

    /// "Último volumen puesto: timbre 70 %, llamadas 100 %, radio y voz 60 % (hace 5 minutos)."
    func lastPutLine(relative: (Date) -> String) -> String? {
        guard rows != nil else { return nil }
        guard let order = currentOrder else { return "Último volumen puesto: todo al máximo (nunca se ha cambiado)." }
        let when = order.settledAt.map { " (\(relative($0)))" } ?? ""
        return "Último volumen puesto: \(VolumeArgs.describe(current))\(when)."
    }

    /// What the main button says: a new choice, sending an old order again, or the same level again.
    func sendLabel(now: Date) -> String {
        if sending { return "Enviando…" }
        if draft != nil { return "Poner este volumen" }
        if waitingOrder != nil { return waitingActive(now: now) ? "Poner este volumen" : "Enviar otra vez" }
        return currentOrder != nil ? "Volver a poner este volumen" : "Poner este volumen"
    }

    /// The order this card followed, answered done a few minutes ago.
    func justDone(_ newest: VolumeOrder, now: Date) -> Bool {
        guard newest.status == "done", newest.id == watchedId, let at = newest.settledAt else { return false }
        return now.timeIntervalSince(at) < Self.doneShown
    }

    /// Waiting longer than the card follows it: their phone is probably off or without internet.
    func isLate(_ waiting: VolumeOrder, now: Date) -> Bool {
        let watchOver = waiting.id == watchedId && now >= watchUntil
        return VolumeArgs.isLate(createdAt: waiting.createdAt, now: now, watchOver: watchOver,
                                 sentHere: waiting.id == sentId)
    }

    /// An order is on its way and can still be put: then the same levels are not sent twice.
    func waitingActive(now: Date) -> Bool {
        guard let waiting = waitingOrder else { return false }
        return !VolumeArgs.tooOld(createdAt: waiting.createdAt, now: now)
    }
}
