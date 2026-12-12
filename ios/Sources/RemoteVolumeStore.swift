import Foundation
import SwiftUI

/// State and cloud work of the «Volumen de su móvil» card (docs/REMOTE_ORDERS.md §3, set_volume),
/// like familia-android RemoteVolumeCard: one VolumeCardState per grandparent, a read at most
/// every 15 s, and a re-read of the order it follows every 3 s while the card is on screen, the
/// app is in front and for at most 2 minutes (RemoteVolumeSection reports its visible rows).
@MainActor
final class RemoteVolumeStore: ObservableObject {
    @Published private(set) var elderId = ""
    @Published private(set) var state = VolumeCardState()
    @Published private(set) var isPaired = false

    private weak var family: FamilyStore?
    /// The other grandparents' states (drafts dropped), so switching back shows their rows at once.
    private var others: [String: VolumeCardState] = [:]
    /// Reads in flight, as "cloudEpoch elderId".
    private var reading: Set<String> = []
    /// The cloud the states above came from (nil before the first attach); another one starts over.
    private var cloudUrl: String?
    /// Bumped on each cloud change: answers that left for the old cloud are dropped.
    private var cloudEpoch = 0
    /// The visit of «Su móvil» the drafts belong to (ContentView counts them); nil before the first.
    private var visit: Int?
    /// Rows of the card on screen now, and whether the app is in front.
    private var visibleRows: Set<String> = []
    private var isActive = true
    private var followTask: Task<Void, Never>?
    private var followToken = 0

    private let pollNanoseconds: UInt64
    private static let readTTL: TimeInterval = 15

    /// `pollNanoseconds` is the pause between re-reads (3 s; the tests shorten it).
    init(pollNanoseconds: UInt64 = 3_000_000_000) {
        self.pollNanoseconds = pollNanoseconds
    }

    var cloud: RemoteCloud? { family.flatMap { RemoteCloud(url: $0.supabaseUrl, key: $0.supabaseKey) } }

    /// Each time the card appears: the selected grandparent and whether this iPhone is paired with
    /// their phone (the pairing happens in «Apps de su móvil», pushed on top of this screen).
    func attach(_ family: FamilyStore) {
        self.family = family
        if family.supabaseUrl != cloudUrl {
            if cloudUrl != nil { startOver() }
            cloudUrl = family.supabaseUrl
        }
        let id = family.currentElder.id
        if id != elderId {
            if !elderId.isEmpty { others[elderId] = state.droppingDraft() }
            state = others.removeValue(forKey: id) ?? VolumeCardState()
            elderId = id
            stopFollowing()
        }
        pairingChanged()
    }

    /// A code was saved or removed (RemotePairing.didChange), or the card looks again.
    func pairingChanged() {
        isPaired = !elderId.isEmpty && RemotePairing.code(for: elderId) != nil
    }

    /// Another cloud (or none): the orders read and the answers still on their way are not this one's.
    private func startOver() {
        cloudEpoch += 1
        others = [:]
        reading = []
        state = VolumeCardState()
        stopFollowing()
    }

    /// A new visit of the tab drops the choices not sent yet, as familia-android does when the tab
    /// is built again; scrolling the card away or opening «Apps de su móvil» keeps them.
    func startVisit(_ visit: Int) {
        guard visit != self.visit else { return }
        if self.visit != nil { state = state.droppingDraft() }
        self.visit = visit
    }

    // MARK: Visibility

    func rowAppeared(_ key: String, family: FamilyStore, visit: Int) {
        startVisit(visit)
        visibleRows.insert(key)
        refresh(family)
    }

    func rowDisappeared(_ key: String) {
        visibleRows.remove(key)
        updateFollowing()
    }

    func setActive(_ active: Bool, family: FamilyStore) {
        isActive = active
        if active && !visibleRows.isEmpty { refresh(family) } else { updateFollowing() }
    }

    /// The card is (still) on screen: who it is for, a read if the last one is older than 15 s, and
    /// the follow loop when an order waits.
    func refresh(_ family: FamilyStore) {
        attach(family)
        updateFollowing()
        Task { await readIfStale() }
    }

    // MARK: Choices

    func step(_ group: VolumeArgs.Group, by delta: Int) { state = state.stepping(group, by: delta) }

    func chooseAllMax() { state = state.choosing(VolumeArgs.defaultLevels) }

    func discard() { state = state.discarding() }

    // MARK: Reads and polling

    func readIfStale() async {
        let elder = elderId
        let epoch = cloudEpoch
        let key = "\(epoch) \(elder)"
        guard let cloud, !elder.isEmpty, !reading.contains(key), !state.sending else { return }
        if state.rows != nil, let at = state.readAt, Date().timeIntervalSince(at) < Self.readTTL { return }
        reading.insert(key)
        defer { reading.remove(key) }
        let result = await RemoteAPI.volumeOrders(cloud, elderId: elder)
        update(elder, epoch) { s in
            s.readAt = Date()
            switch result {
            case .success(let rows): s.rows = rows; s.readError = nil
            case .failure(let error): s.readError = error.message
            }
            if let waiting = s.waitingOrder { s = s.watching(waiting.id, now: Date()) }
        }
        updateFollowing()
    }

    /// Runs the follow loop while the card is on screen, the app is in front and an order is followed.
    private func updateFollowing() {
        let wanted = !visibleRows.isEmpty && isActive && state.isFollowing(now: Date())
        if !wanted { stopFollowing(); return }
        guard followTask == nil else { return }
        followToken += 1
        let token = followToken
        followTask = Task { [weak self] in
            await self?.follow()
            guard let self, self.followToken == token else { return }
            self.followTask = nil
        }
    }

    private func stopFollowing() {
        followTask?.cancel()
        followTask = nil
        followToken += 1
    }

    /// Re-reads the followed order every 3 s until it settles or 2 minutes passed.
    private func follow() async {
        let elder = elderId
        let epoch = cloudEpoch
        while !Task.isCancelled, elder == elderId, state.isFollowing(now: Date()), let id = state.watchedId {
            try? await Task.sleep(nanoseconds: pollNanoseconds)
            guard !Task.isCancelled, elder == elderId else { return }
            guard Date() < state.watchUntil, let cloud else { break }
            let result = await RemoteAPI.volumeOrder(cloud, id: id)
            // Left the card meanwhile: the cancelled request is no news ("cancelled" is not offline).
            guard !Task.isCancelled, elder == elderId else { return }
            update(elder, epoch) { s in
                switch result {
                case .success(.some(let order)): s = s.replacing(order); s.readError = nil
                case .success(.none):
                    s.readError = nil
                    if s.watchedId == id { s.watchUntil = .distantPast }
                case .failure(let error): s.readError = error.message
                }
            }
        }
        // The follow time ran out: redraw, so a waiting order now reads «Aún sin recoger».
        if !Task.isCancelled { objectWillChange.send() }
    }

    // MARK: Sending: cancel any earlier set_volume still pending, then sign and queue the new one

    func send() async {
        let elder = elderId
        let epoch = cloudEpoch
        guard let cloud, !elder.isEmpty, !state.sending,
              let levels = state.shown, let args = VolumeArgs.format(levels) else { return }
        guard let code = RemotePairing.code(for: elder) else {
            // Unpaired meanwhile (another cloud removes the codes): say so, as RemoteStore.send does.
            isPaired = false
            family?.showToast("Primero vincula este iPhone con su móvil.", kind: .warning)
            return
        }
        update(elder, epoch) { s in s.sending = true; s.sendError = nil }

        let rows: [VolumeOrder]
        switch await RemoteAPI.volumeOrders(cloud, elderId: elder) {
        case .success(let list): rows = list
        case .failure(let error): finishSend(elder, epoch, error: error.message); return
        }
        update(elder, epoch) { s in s.rows = rows; s.readAt = Date() }

        var withdrawn: [String] = []
        for pending in rows where pending.status == "pending" {
            switch await RemoteAPI.cancel(cloud, commandId: pending.id) {
            // false = their phone took it meanwhile: the new order still goes after it and wins.
            case .success(let cancelled): if cancelled { withdrawn.append(pending.id) }
            case .failure(let error): finishSend(elder, epoch, error: error.message, withdrawn: withdrawn); return
            }
        }

        let row = RemoteStore.signedRow(code: code, elderId: elder, kind: .setVolume, target: "", label: "", args: args)
        if case .failure(let error) = await RemoteAPI.insert(cloud, row: row) {
            finishSend(elder, epoch, error: error.message, withdrawn: withdrawn)
            return
        }
        let id = row["id"] as? String ?? ""
        let sent = VolumeOrder(id: id, status: "pending", args: args, createdAt: Date())
        update(elder, epoch) { s in
            s = s.replacing(sent).watching(id, now: Date())
            s.draft = nil
            s.sentId = id
        }
        finishSend(elder, epoch, error: nil)
        updateFollowing()
    }

    /// When earlier orders were cancelled and the new one did not go out, the card shows them as
    /// cancelled (and re-reads on the next visit), and the family is told nothing is on its way.
    private func finishSend(_ elder: String, _ epoch: Int, error: String?, withdrawn: [String] = []) {
        update(elder, epoch) { s in
            s.sending = false
            guard let error else { s.sendError = nil; return }
            guard !withdrawn.isEmpty else { s.sendError = error; return }
            s = s.cancelling(withdrawn)
            s.readAt = nil
            s.sendError = error + " El cambio anterior que esperaba también se ha retirado: envíalo otra vez con el"
                + " botón azul."
        }
    }

    /// Applies a change to this grandparent's state, also when the family switched to another one
    /// meanwhile; dropped when the cloud changed since the work started.
    private func update(_ elder: String, _ epoch: Int, _ change: (inout VolumeCardState) -> Void) {
        guard epoch == cloudEpoch else { return }
        if elder == elderId {
            var next = state
            change(&next)
            state = next
        } else if var other = others[elder] {
            change(&other)
            others[elder] = other
        }
    }
}
