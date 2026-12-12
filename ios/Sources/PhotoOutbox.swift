import Foundation
import Network
import UIKit

/// Sends faces, medicine boxes and album photos to her phone. One serial Task works through
/// the jobs, apart from FamilyStore's own saves and refresh, so a photo never delays them.
/// Jobs and their bytes survive restarts (dataDirectory/photo_outbox).
@MainActor
final class PhotoOutbox: ObservableObject {
    static let shared = PhotoOutbox()

    @Published private(set) var jobs: [PhotoJob] = []
    /// When this iPhone linked a face or box ("kind/rowId"), for «La verá cuando su móvil se conecte.».
    @Published private(set) var linkedAt: [String: Date] = [:]
    /// The last R4 answer per elder.
    @Published private(set) var albums: [String: AlbumState] = [:]
    /// Album photos still being prepared, per elder.
    @Published private(set) var preparing: [String: Int] = [:]
    /// The cloud has no photo table or bucket yet (011 not applied).
    @Published private(set) var cloudNotReady = false
    /// Elders with an album photo landed and «Fotos enviadas a su móvil.» not said yet.
    private var sentOwed: Set<String> = []

    struct AlbumState: Equatable {
        var rows: [PhotoCloud.AlbumRow]
        var result: PhotoRules.RestResult
    }

    private struct Adoption {
        var kind: PhotoKind
        var rowId: String
        var elderId: String
        var path: String
        /// The read token of the refresh that saw this path.
        var readToken: Int
    }

    private struct Saved: Codable {
        var jobs: [PhotoJob]
        var linkedAt: [String: Date]
    }

    /// Lets a picked UIImage reach the encoder off the main thread; it is only read there.
    private struct PickedImage: @unchecked Sendable { let image: UIImage }

    private weak var store: FamilyStore?
    private var loop: Task<Void, Never>?
    private var runAgain = false
    private var wake: Task<Void, Never>?
    private var chain: Task<Void, Never>?
    private var adoptions: [String: Adoption] = [:]
    private var rejectedPaths: Set<String> = []
    private var monitor: NWPathMonitor?
    private var serverOffset: TimeInterval = 0
    private var thumbs: [String: UIImage] = [:]
    private var thumbLoads: [String: Task<UIImage?, Never>] = [:]
    /// Counts local face and box changes; `touched` keeps the count of each row's last one
    /// ("kind/rowId"). In memory only: a refresh never outlives the app.
    private var changeCount = 0
    private var touched: [String: Int] = [:]

    private init() { load() }

    // MARK: Files

    private static func dir(_ name: String, caches: Bool = false) -> URL {
        let base = caches
            ? FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask)[0]
            : FamilyStore.dataDirectory
        let url = base.appendingPathComponent(name, isDirectory: true)
        try? FileManager.default.createDirectory(at: url, withIntermediateDirectories: true)
        return url
    }

    private static var outboxDir: URL { dir("photo_outbox") }
    private static var sentDir: URL { dir("album_sent") }
    private static var thumbsDir: URL { dir("album_thumbs", caches: true) }

    private static func bytesURL(_ job: PhotoJob) -> URL { outboxDir.appendingPathComponent("\(job.jobId).jpg") }

    private static let coder: (JSONEncoder, JSONDecoder) = {
        let e = JSONEncoder()
        e.dateEncodingStrategy = .millisecondsSince1970
        let d = JSONDecoder()
        d.dateDecodingStrategy = .millisecondsSince1970
        return (e, d)
    }()

    private func load() {
        let url = Self.outboxDir.appendingPathComponent("outbox.json")
        guard let data = try? Data(contentsOf: url),
              let saved = try? Self.coder.1.decode(Saved.self, from: data) else { return }
        jobs = saved.jobs
        linkedAt = saved.linkedAt
    }

    private func save() {
        let url = Self.outboxDir.appendingPathComponent("outbox.json")
        if let data = try? Self.coder.0.encode(Saved(jobs: jobs, linkedAt: linkedAt)) {
            try? data.write(to: url, options: .atomic)
        }
    }

    // MARK: Queries for the screens

    /// The newest face or box job of a row that is not finished.
    func job(_ kind: PhotoKind, rowId: String) -> PhotoJob? {
        jobs.last { ($0.op == .set || $0.op == .clear) && $0.kind == kind && $0.rowId == rowId && $0.state != .done }
    }

    func note(_ kind: PhotoKind, rowId: String, elderId: String, picked: Bool, store: FamilyStore) -> PhotoNote {
        PhotoRules.note(picked: picked, job: job(kind, rowId: rowId),
                        hasLocalPhoto: store.hasLocalPhoto(kind, rowId: rowId),
                        photoObject: store.photoObject(kind, rowId: rowId),
                        cloudConfigured: store.isCloudConfigured,
                        linkedAt: linkedAt["\(kind.rawValue)/\(rowId)"],
                        phoneSeenAt: store.elders.first { $0.id == elderId }?.telemetryUpdatedAt)
    }

    func albumJobs(_ elderId: String) -> [PhotoJob] {
        jobs.filter { $0.op == .albumAdd && $0.elderId == elderId && $0.state != .done }
    }

    /// Faces and boxes kept only on this iPhone (saved before photos were sent, or with no cloud).
    func localOnly(_ elderId: String, store: FamilyStore) -> [(PhotoKind, String)] {
        let faces = store.contacts(for: elderId)
            .filter { $0.hasPhoto && !$0.isSample && ($0.photoObject ?? "").isEmpty && job(.contacts, rowId: $0.id) == nil }
            .map { (PhotoKind.contacts, $0.id) }
        let boxes = store.reminders(for: elderId)
            .filter { $0.hasBoxPhoto && !$0.isSample && ($0.photoObject ?? "").isEmpty && job(.reminders, rowId: $0.id) == nil }
            .map { (PhotoKind.reminders, $0.id) }
        return faces + boxes
    }

    // MARK: Faces and boxes

    /// A cloud whose address PhotoCloud refuses (not https) queues nothing, so no job can wait forever.
    private func canQueue(_ store: FamilyStore, _ elderId: String) -> Bool {
        store.isCloudConfigured && cloud(store) != nil && PhotoRules.isValidElderId(elderId)
    }

    /// Taken by refresh() before its first GET; see PhotoRules.isStaleCloudRead.
    func readToken() -> Int { changeCount }

    /// This device changed the face or box of a row: refreshes that started earlier, and the
    /// adoptions they queued, no longer decide it.
    private func touch(_ kind: PhotoKind, _ rowId: String) {
        let key = "\(kind.rawValue)/\(rowId)"
        changeCount += 1
        touched[key] = changeCount
        adoptions[key] = nil
    }

    private func isStale(_ kind: PhotoKind, _ rowId: String, readToken: Int) -> Bool {
        PhotoRules.isStaleCloudRead(touched: touched["\(kind.rawValue)/\(rowId)"], readToken: readToken)
    }

    /// Runs queue changes one after the other, so a later change always lands after an earlier one
    /// even while that one is still being encoded.
    private func enqueue(_ work: @escaping @MainActor () async -> Void) {
        let previous = chain
        chain = Task { @MainActor in
            await previous?.value
            await work()
        }
    }

    /// A face or box picked in an editor. Nothing is queued without a cloud: the photo then stays
    /// on this iPhone until «Mandarla a su móvil».
    func setPhoto(_ kind: PhotoKind, rowId: String, elderId: String, oldPath: String?, image: UIImage,
                  store: FamilyStore) {
        guard canQueue(store, elderId) else { return }
        self.store = store
        touch(kind, rowId)
        let picked = PickedImage(image: image)
        enqueue { [weak self] in
            let result = await Task.detached(priority: .userInitiated) {
                PhotoEncoder.encode(image: picked.image, kind: kind)
            }.value
            self?.addSetJob(kind, rowId: rowId, elderId: elderId, oldPath: oldPath, encoded: result)
        }
    }

    /// «Mandarla a su móvil» for a photo kept only on this iPhone, re-encoded from its local file.
    func sendLocal(_ kind: PhotoKind, rowId: String, elderId: String, store: FamilyStore) {
        guard canQueue(store, elderId), let data = store.localPhotoData(kind, rowId: rowId) else { return }
        self.store = store
        touch(kind, rowId)
        enqueue { [weak self] in
            let result = await Task.detached(priority: .userInitiated) {
                PhotoEncoder.encode(data: data, kind: kind)
            }.value
            self?.addSetJob(kind, rowId: rowId, elderId: elderId, oldPath: nil, encoded: result)
        }
    }

    /// «Mandarlas a su móvil» on the Estado card.
    func sendLocalOnly(_ elderId: String, store: FamilyStore) {
        for (kind, rowId) in localOnly(elderId, store: store) {
            sendLocal(kind, rowId: rowId, elderId: elderId, store: store)
        }
    }

    private func addSetJob(_ kind: PhotoKind, rowId: String, elderId: String, oldPath: String?,
                           encoded: Result<Data, PhotoEncoder.Failure>) {
        switch encoded {
        case .failure(let failure):
            store?.showToast(PhotoCopy.refusal(failure), kind: .warning)
        case .success(let bytes):
            let uuid = PhotoRules.newUUID()
            guard let path = PhotoRules.objectPath(elderId: elderId, kind: kind, uuid: uuid) else { return }
            let now = Date()
            let job = PhotoJob(op: .set, kind: kind, rowId: rowId, elderId: elderId, path: path,
                               oldPath: oldPath ?? "", createdAt: now, nextAt: now)
            guard (try? bytes.write(to: Self.bytesURL(job), options: .atomic)) != nil else { return }
            replaceJobs(PhotoRules.supersede(jobs, with: job, now: now))
            kickStored()
        }
    }

    /// «Quitar foto»: unlink in the cloud, then delete the old file.
    func clearPhoto(_ kind: PhotoKind, rowId: String, elderId: String, oldPath: String?, store: FamilyStore) {
        guard canQueue(store, elderId) else { return }
        self.store = store
        touch(kind, rowId)
        enqueue { [weak self] in
            guard let self else { return }
            // A set job may have linked while earlier queue work ran and written its path back onto
            // the cleared row: that path is the one to unlink now.
            let relinked = store.photoObject(kind, rowId: rowId) ?? ""
            if !relinked.isEmpty { store.setPhotoObject(kind, rowId: rowId, path: nil) }
            let old = relinked.isEmpty ? (oldPath ?? "") : relinked
            let hadJob = self.job(kind, rowId: rowId) != nil
            guard hadJob || !old.isEmpty else { return }
            let now = Date()
            let job = PhotoJob(op: .clear, kind: kind, rowId: rowId, elderId: elderId, path: "",
                               oldPath: old, createdAt: now, nextAt: now)
            self.replaceJobs(PhotoRules.supersede(self.jobs, with: job, now: now))
            self.linkedAt["\(kind.rawValue)/\(rowId)"] = nil
            self.kickStored()
        }
    }

    /// A contact or reminder was deleted: its face or box goes too. Contacts lose their row, so
    /// only the file is deleted; reminders are switched off, so their column is cleared first.
    func rowRemoved(_ kind: PhotoKind, rowId: String, elderId: String, path: String?, store: FamilyStore) {
        guard canQueue(store, elderId) else { return }
        if kind == .reminders {
            clearPhoto(kind, rowId: rowId, elderId: elderId, oldPath: path, store: store)
            return
        }
        self.store = store
        touch(kind, rowId)
        enqueue { [weak self] in
            guard let self else { return }
            let now = Date()
            // A clear of the gone row only to retire its pending jobs, then drop the clear itself.
            let marker = PhotoJob(op: .clear, kind: kind, rowId: rowId, elderId: elderId, path: "",
                                  createdAt: now, nextAt: now)
            var next = PhotoRules.supersede(self.jobs, with: marker, now: now).filter { $0.jobId != marker.jobId }
            if let path, !path.isEmpty {
                next.append(PhotoJob(op: .deleteObject, kind: kind, rowId: rowId, elderId: elderId, path: path,
                                     createdAt: now, nextAt: now))
            }
            self.replaceJobs(next)
            self.linkedAt["\(kind.rawValue)/\(rowId)"] = nil
            self.kickStored()
        }
    }

    /// The local change always wins: a cloud value is used only when no job of this row waits and
    /// this device changed nothing on the row since the refresh that read it began.
    func adoptCloud(_ kind: PhotoKind, rowId: String, elderId: String, cloudValue: String, readToken: Int,
                    store: FamilyStore) {
        let key = "\(kind.rawValue)/\(rowId)"
        if job(kind, rowId: rowId) != nil || isStale(kind, rowId, readToken: readToken) { return }
        var value = cloudValue
        if !value.isEmpty && !PhotoRules.isValidPath(value, elderId: elderId, kind: kind) {
            PhotoCloud.log.info("adopt \(kind.rawValue, privacy: .public) invalid path ignored")
            value = ""
        }
        let local = store.photoObject(kind, rowId: rowId) ?? ""
        if value == local { adoptions[key] = nil; return }
        if value.isEmpty {
            adoptions[key] = nil
            // Another device removed the photo. A photo kept only here (no path) stays.
            if !local.isEmpty { store.clearCloudPhoto(kind, rowId: rowId) }
            return
        }
        if rejectedPaths.contains(value) { return }
        adoptions[key] = Adoption(kind: kind, rowId: rowId, elderId: elderId, path: value, readToken: readToken)
    }

    /// «Reintentar».
    func retry(_ jobId: String) {
        guard let i = jobs.firstIndex(where: { $0.jobId == jobId }) else { return }
        jobs[i] = PhotoRules.requeued(jobs[i], now: Date())
        save()
        kickStored()
    }

    // MARK: Album

    /// «Mandar fotos»: each picked photo is encoded in turn and queued.
    func sendAlbum(_ elderId: String, photos: [Data], store: FamilyStore) {
        guard canQueue(store, elderId), !photos.isEmpty else { return }
        self.store = store
        let sender = PhotoRules.cleanSender(UserDefaults.standard.string(forKey: "photoSenderName") ?? "")
        preparing[elderId, default: 0] += photos.count
        for data in photos {
            enqueue { [weak self] in
                let result = await Task.detached(priority: .userInitiated) {
                    PhotoEncoder.encode(data: data, kind: .album)
                }.value
                guard let self else { return }
                self.preparing[elderId] = max(0, (self.preparing[elderId] ?? 1) - 1)
                self.addAlbumJob(elderId, sender: sender, encoded: result)
            }
        }
    }

    private func addAlbumJob(_ elderId: String, sender: String, encoded: Result<Data, PhotoEncoder.Failure>) {
        switch encoded {
        case .failure(let failure):
            // The last photo of the pick was refused: what landed before is said first, so the
            // refusal is the toast that stays.
            announceSent()
            store?.showToast(PhotoCopy.refusal(failure), kind: .warning)
        case .success(let bytes):
            let uuid = PhotoRules.newUUID()
            guard let path = PhotoRules.objectPath(elderId: elderId, kind: .album, uuid: uuid) else { return }
            let now = Date()
            let job = PhotoJob(op: .albumAdd, kind: .album, rowId: uuid, elderId: elderId, path: path,
                               sender: sender, createdAt: now, nextAt: now)
            guard (try? bytes.write(to: Self.bytesURL(job), options: .atomic)) != nil else { return }
            if let thumb = PhotoEncoder.thumbnail(bytes) {
                try? thumb.write(to: Self.sentDir.appendingPathComponent("\(uuid).jpg"), options: .atomic)
            }
            replaceJobs(jobs + [job])
            kickStored()
        }
    }

    /// «Quitar» in the album sheet.
    func removeAlbum(_ elderId: String, uuid: String, store: FamilyStore) {
        guard canQueue(store, elderId),
              let path = PhotoRules.objectPath(elderId: elderId, kind: .album, uuid: uuid) else { return }
        self.store = store
        let add = jobs.first { $0.op == .albumAdd && $0.rowId == uuid }
        if let add { dropJob(add) }
        albums[elderId]?.rows.removeAll { $0.id == uuid }
        thumbs[uuid] = nil
        try? FileManager.default.removeItem(at: Self.sentDir.appendingPathComponent("\(uuid).jpg"))
        try? FileManager.default.removeItem(at: Self.thumbsDir.appendingPathComponent("\(uuid).jpg"))
        if let add, PhotoRules.albumJobLeftNothing(add) {
            store.showToast(PhotoCopy.toastRemoved)
            return
        }
        let now = Date()
        replaceJobs(jobs + [PhotoJob(op: .albumRemove, kind: .album, rowId: uuid, elderId: elderId, path: path,
                                     createdAt: now, nextAt: now)])
        kickStored()
    }

    /// R4, when the card or the sheet shows and after album work.
    func refreshAlbum(_ elderId: String, store: FamilyStore) async {
        guard let cloud = cloud(store) else { return }
        let (result, rows) = await cloud.album(elderId: elderId)
        guard result == .ok || result == .notReady else { return }
        let removing = Set(jobs.filter { $0.op == .albumRemove }.map(\.rowId))
        albums[elderId] = AlbumState(rows: rows.filter { !removing.contains($0.id) }, result: result)
        cloudNotReady = result == .notReady
        if result == .ok && !PhotoRules.albumIsFull(rowCount: rows.count) { requeueFull(elderId) }
    }

    /// Album jobs stopped at full try again: her album has room (R4) or a photo was just removed.
    private func requeueFull(_ elderId: String) {
        guard jobs.contains(where: { $0.op == .albumAdd && $0.elderId == elderId && $0.state == .full }) else { return }
        jobs = PhotoRules.requeueFull(jobs, elderId: elderId, now: Date())
        save()
        kickStored()
    }

    /// A grid thumbnail: this iPhone's own copy, the cache, or one capped download.
    func thumbnail(elderId: String, uuid: String, store: FamilyStore) async -> UIImage? {
        if let img = thumbs[uuid] { return img }
        for dir in [Self.sentDir, Self.thumbsDir] {
            if let data = try? Data(contentsOf: dir.appendingPathComponent("\(uuid).jpg")),
               let img = UIImage(data: data) {
                thumbs[uuid] = img
                return img
            }
        }
        if let running = thumbLoads[uuid] { return await running.value }
        guard let cloud = cloud(store),
              let path = PhotoRules.objectPath(elderId: elderId, kind: .album, uuid: uuid) else { return nil }
        let target = Self.thumbsDir.appendingPathComponent("\(uuid).jpg")
        let task = Task { () -> UIImage? in
            guard case .ok(let data) = await cloud.download(path) else { return nil }
            let thumb = await Task.detached { PhotoEncoder.thumbnail(data) }.value
            guard let thumb else { return nil }
            try? thumb.write(to: target, options: .atomic)
            return UIImage(data: thumb)
        }
        thumbLoads[uuid] = task
        let img = await task.value
        thumbLoads[uuid] = nil
        thumbs[uuid] = img
        return img
    }

    // MARK: Kicks

    /// Called once from the root view: starts the network watch and the first run.
    func attach(_ store: FamilyStore) {
        self.store = store
        if monitor == nil {
            let m = NWPathMonitor()
            m.pathUpdateHandler = { path in
                guard path.status == .satisfied else { return }
                Task { @MainActor in PhotoOutbox.shared.networkBack() }
            }
            m.start(queue: DispatchQueue(label: "familia-photos-net"))
            monitor = m
        }
        kick(store)
    }

    private func networkBack() {
        let now = Date()
        for i in jobs.indices where jobs[i].isPending && jobs[i].error == PhotoRules.StorageResult.offline.rawValue {
            jobs[i].nextAt = min(jobs[i].nextAt, now)
        }
        kickStored()
    }

    /// On enqueue, at the end of refresh(), when the app comes to the front and when the network returns.
    func kick(_ store: FamilyStore) {
        self.store = store
        guard store.isCloudConfigured, cloud(store) != nil else { return }
        if loop != nil {
            runAgain = true
            return
        }
        loop = Task { [weak self] in await self?.drain() }
    }

    private func kickStored() {
        if let store { kick(store) }
    }

    private func drain() async {
        repeat {
            runAgain = false
            await runOnce()
        } while runAgain
        loop = nil
        // No usable cloud: no wake either, so nothing spins once a second.
        if let store, cloud(store) != nil { scheduleWake() }
    }

    /// Wakes the loop for the next backoff, since refresh() is not periodic.
    private func scheduleWake() {
        wake?.cancel()
        guard let next = jobs.filter(\.isPending).map(\.nextAt).min() else { return }
        let delay = max(1, next.timeIntervalSinceNow)
        wake = Task { [weak self] in
            try? await Task.sleep(nanoseconds: UInt64(delay * 1_000_000_000))
            guard !Task.isCancelled else { return }
            self?.kickStored()
        }
    }

    private func cloud(_ store: FamilyStore) -> PhotoCloud? {
        PhotoCloud(baseURL: store.supabaseUrl, key: store.supabaseKey)
    }

    private var serverNow: Date { Date().addingTimeInterval(serverOffset) }

    private func noteServer(_ date: Date?) {
        if let date { serverOffset = date.timeIntervalSinceNow }
    }

    // MARK: The loop

    private func runOnce() async {
        guard let store, let cloud = cloud(store) else { return }
        var albumElders = Set<String>()
        // Album jobs that found her album full: R4 is read again, so the card says so even when
        // its last R4 is older than the rows that filled it.
        var fullElders = Set<String>()
        for job in PhotoRules.dueJobs(jobs, now: Date()) {
            guard current(job) != nil else { continue }
            switch job.op {
            case .set, .clear: await runFaceOrBox(job, cloud)
            case .albumAdd:
                if await runAlbumAdd(job, cloud) {
                    albumElders.insert(job.elderId)
                } else if let latest = current(job), PhotoRules.stoppedAtFullAlbum(latest) {
                    fullElders.insert(job.elderId)
                }
            case .albumRemove: await runAlbumRemove(job, cloud)
            case .deleteObject: await runDelete(job, cloud)
            }
        }
        await runAdoptions(cloud)
        await sweepIfDue(cloud)
        for elderId in fullElders.subtracting(albumElders) {
            await refreshAlbum(elderId, store: store)
        }
        for elderId in albumElders {
            await refreshAlbum(elderId, store: store)
            sentOwed.insert(elderId)
        }
        announceSent()
    }

    /// «Fotos enviadas a su móvil.» once, when an elder owed it has nothing left preparing or queued.
    /// A photo that lands while others of the same pick are still being prepared only owes it.
    private func announceSent() {
        let settled = sentOwed.filter { albumJobs($0).isEmpty && (preparing[$0] ?? 0) == 0 }
        guard !settled.isEmpty else { return }
        sentOwed.subtract(settled)
        store?.showToast(PhotoCopy.toastSent)
    }

    private func current(_ job: PhotoJob) -> PhotoJob? {
        jobs.first { $0.jobId == job.jobId }
    }

    private func update(_ jobId: String, _ change: (inout PhotoJob) -> Void) {
        guard let i = jobs.firstIndex(where: { $0.jobId == jobId }) else { return }
        change(&jobs[i])
        save()
    }

    private func replaceJobs(_ next: [PhotoJob]) {
        let kept = Set(next.map(\.jobId))
        for gone in jobs where !kept.contains(gone.jobId) {
            try? FileManager.default.removeItem(at: Self.bytesURL(gone))
        }
        jobs = next
        save()
    }

    /// The family switched to another cloud: every queued photo, album answer and pending adoption
    /// belongs to the previous one, and the same grandparent ids can exist in both.
    func forgetCloud() {
        replaceJobs([])
        albums = [:]
        adoptions = [:]
        sentOwed = []
        cloudNotReady = false
    }

    private func dropJob(_ job: PhotoJob) {
        replaceJobs(jobs.filter { $0.jobId != job.jobId })
    }

    /// Any answer that is not a success. Album refusals mean full; refusals of deletes are silent.
    private func fail(_ job: PhotoJob, _ error: String) {
        let now = Date()
        let storage = PhotoRules.StorageResult(rawValue: error)
        let silent = job.op == .clear || job.op == .deleteObject || job.op == .albumRemove
        switch storage {
        case .offline, .notReady:
            if storage == .notReady { cloudNotReady = true }
            update(job.jobId) { j in
                j.attempts += 1
                j.error = error
                j.state = j.uploadedAt != nil || j.state == .waitingRow ? .waitingRow : .queued
                j.nextAt = now.addingTimeInterval(storage == .notReady
                                                  ? PhotoRules.notReadyRetry : PhotoRules.backoff(attempts: j.attempts))
                if PhotoRules.hasExpired(createdAt: j.createdAt, now: now) { j.state = .failed }
            }
            if silent, current(job)?.state == .failed { dropJob(job) }
        case .refused where silent:
            dropJob(job)
        case .refused where job.op == .albumAdd:
            update(job.jobId) { $0.state = .full; $0.error = error }
        default:
            if silent { dropJob(job); return }
            update(job.jobId) { $0.state = .failed; $0.error = error }
        }
    }

    private func restError(_ r: PhotoRules.RestResult) -> String {
        switch r {
        case .notReady: return PhotoRules.StorageResult.notReady.rawValue
        case .badKey: return PhotoRules.StorageResult.badKey.rawValue
        case .badValue: return "badValue"
        default: return PhotoRules.StorageResult.offline.rawValue
        }
    }

    /// S1 with this job's bytes; one TOO_BIG re-encode. True once the file is in the bucket.
    private func upload(_ job: PhotoJob, _ cloud: PhotoCloud) async -> Bool {
        guard var bytes = try? Data(contentsOf: Self.bytesURL(job)) else {
            // The bytes are gone (for example after «Restaurar datos de ejemplo»): nothing to send.
            dropJob(job)
            return false
        }
        update(job.jobId) { $0.state = .uploading }
        var (result, date) = await cloud.upload(job.path, jpeg: bytes)
        if result == .tooBig, job.shrunk != true, let smaller = PhotoEncoder.shrink(jpeg: bytes) {
            bytes = smaller
            try? smaller.write(to: Self.bytesURL(job), options: .atomic)
            update(job.jobId) { $0.shrunk = true }
            (result, date) = await cloud.upload(job.path, jpeg: bytes)
        }
        if result == .alreadyThere {
            // There from an earlier try whose answer was lost: its age is unknown, so it is
            // deleted and sent again once, and storage writes a fresh created_at.
            let gone = await cloud.deleteObject(job.path)
            guard gone == .ok else { fail(job, gone.rawValue); return false }
            update(job.jobId) { $0.uploadedAt = nil }
            (result, date) = await cloud.upload(job.path, jpeg: bytes)
            if result == .alreadyThere { result = .offline }
        }
        noteServer(date)
        switch result {
        case .ok:
            update(job.jobId) { $0.uploadedAt = date ?? self.serverNow; $0.state = .waitingRow; $0.error = "" }
            return current(job) != nil
        default:
            fail(job, result.rawValue)
            return false
        }
    }

    /// Re-sends a file uploaded long ago, so the sweep of another device cannot take it first.
    private func freshUpload(_ job: PhotoJob, _ cloud: PhotoCloud) async -> Bool {
        let uploaded = job.state == .waitingRow || job.uploadedAt != nil
        if uploaded && !PhotoRules.needsReupload(uploadedAt: job.uploadedAt, serverNow: serverNow) {
            return true
        }
        if uploaded {
            let gone = await cloud.deleteObject(job.path)
            guard gone == .ok else { fail(job, gone.rawValue); return false }
            update(job.jobId) { $0.uploadedAt = nil; $0.state = .queued }
        }
        guard let fresh = current(job) else { return false }
        return await upload(fresh, cloud)
    }

    private func runFaceOrBox(_ job: PhotoJob, _ cloud: PhotoCloud) async {
        if job.op == .set {
            guard await freshUpload(job, cloud), current(job) != nil else { return }
        }
        let target: String? = job.op == .set ? job.path : nil
        let (result, date) = await cloud.link(job.kind, rowId: job.rowId, elderId: job.elderId, path: target)
        noteServer(date)
        // Superseded while the call ran: the newer job decides.
        guard current(job) != nil else { return }
        // A clear of a row that is already gone has nothing left to unlink.
        let linked = result == .ok || (result == .rowMissing && job.op == .clear)
        switch result {
        case _ where linked:
            touch(job.kind, job.rowId)
            if job.op == .set {
                store?.setPhotoObject(job.kind, rowId: job.rowId, path: job.path)
                linkedAt[job.rowKey] = Date()
            } else {
                store?.setPhotoObject(job.kind, rowId: job.rowId, path: nil)
            }
            dropJob(job)
            await deleteOld(job, cloud)
        case .rowMissing:
            // The row's own save has not landed yet: try again shortly.
            let now = Date()
            update(job.jobId) { j in
                j.attempts += 1
                j.state = .waitingRow
                j.nextAt = now.addingTimeInterval(PhotoRules.backoff(attempts: j.attempts))
                if PhotoRules.hasExpired(createdAt: j.createdAt, now: now) {
                    j.state = .failed
                    j.error = PhotoRules.StorageResult.offline.rawValue
                }
            }
        default:
            fail(job, restError(result))
        }
    }

    private func deleteOld(_ job: PhotoJob, _ cloud: PhotoCloud) async {
        guard !job.oldPath.isEmpty, job.oldPath != job.path else { return }
        let r = await cloud.deleteObject(job.oldPath)
        guard r != .ok && r != .refused else { return }
        let now = Date()
        replaceJobs(jobs + [PhotoJob(op: .deleteObject, kind: job.kind, rowId: job.rowId, elderId: job.elderId,
                                     path: job.oldPath, createdAt: now, nextAt: now)])
    }

    /// Returns true when the photo reached her album.
    private func runAlbumAdd(_ job: PhotoJob, _ cloud: PhotoCloud) async -> Bool {
        let uploaded = job.state == .waitingRow || job.uploadedAt != nil
        if !uploaded {
            // A full album gets no new file, so no orphan uses up the file cap.
            let (r, total) = await cloud.albumRowCount(elderId: job.elderId)
            guard r == .ok else { fail(job, restError(r)); return false }
            if let total, total >= PhotoRules.capAlbumRows {
                switch await cloud.albumRowExists(id: job.rowId) {
                case true?: break
                case false?:
                    update(job.jobId) { $0.state = .full; $0.error = "full" }
                    return false
                case nil:
                    fail(job, PhotoRules.StorageResult.offline.rawValue)
                    return false
                }
            }
        }
        guard await freshUpload(job, cloud), let job = current(job) else { return false }
        var sender = job.sender
        var reuploaded = false
        var senderRetried = false
        while true {
            let r = await cloud.addAlbumRow(id: job.rowId, elderId: job.elderId, sender: sender)
            guard current(job) != nil else { return false }
            switch r {
            case .ok:
                dropJob(job)
                return true
            case .badValue where !senderRetried:
                // The database refused the name: clean it again, or send none.
                senderRetried = true
                let again = PhotoRules.cleanSender(sender)
                sender = again == sender ? "" : again
            case .refused:
                if await cloud.albumRowExists(id: job.rowId) == true {
                    dropJob(job)
                    return true
                }
                let (cr, total) = await cloud.albumRowCount(elderId: job.elderId)
                if cr == .ok, let total, total >= PhotoRules.capAlbumRows {
                    _ = await cloud.deleteObject(job.path)
                    update(job.jobId) { $0.state = .full; $0.error = "full"; $0.uploadedAt = nil }
                    return false
                }
                // The file is missing (swept or deleted): upload it again once.
                guard cr == .ok, !reuploaded, await upload(job, cloud) else {
                    fail(job, restError(cr == .ok ? .offline : cr))
                    return false
                }
                reuploaded = true
            default:
                fail(job, restError(r))
                return false
            }
        }
    }

    private func runAlbumRemove(_ job: PhotoJob, _ cloud: PhotoCloud) async {
        let r = await cloud.removeAlbumRow(id: job.rowId)
        guard r == .ok else {
            if job.attempts == 0 && r == .offline { store?.showToast(PhotoCopy.toastRemoveOffline, kind: .info) }
            fail(job, restError(r))
            return
        }
        let s = await cloud.deleteObject(job.path)
        guard s == .ok || s == .refused else {
            // The row is gone, so her phone drops the photo; the file is left to a delete job.
            fail(job, s.rawValue)
            if current(job) != nil { update(job.jobId) { $0.op = .deleteObject } }
            return
        }
        if job.attempts == 0 { store?.showToast(PhotoCopy.toastRemoved) }
        dropJob(job)
        requeueFull(job.elderId)
    }

    private func runDelete(_ job: PhotoJob, _ cloud: PhotoCloud) async {
        let r = await cloud.deleteObject(job.path)
        if r == .ok || r == .refused { dropJob(job) } else { fail(job, r.rawValue) }
    }

    // MARK: Adoption and sweep

    private func runAdoptions(_ cloud: PhotoCloud) async {
        let pending = adoptions
        adoptions = [:]
        for (_, a) in pending {
            guard job(a.kind, rowId: a.rowId) == nil, !isStale(a.kind, a.rowId, readToken: a.readToken),
                  store?.photoObject(a.kind, rowId: a.rowId) != a.path else { continue }
            switch await cloud.download(a.path) {
            case .ok(let data):
                guard job(a.kind, rowId: a.rowId) == nil, !isStale(a.kind, a.rowId, readToken: a.readToken) else { continue }
                store?.applyCloudPhoto(a.kind, rowId: a.rowId, path: a.path, data: data)
            case .rejected:
                rejectedPaths.insert(a.path)
            case .failed:
                break // tried again after the next refresh
            }
        }
    }

    /// Once a day per elder: delete files no row points to, older than SWEEP_GRACE on the server
    /// clock and unknown to the outbox. Any failed read stops it.
    private func sweepIfDue(_ cloud: PhotoCloud) async {
        guard let store else { return }
        for elder in store.elders where PhotoRules.isValidElderId(elder.id) {
            let key = "photoSweepAt.\(elder.id)"
            let last = UserDefaults.standard.double(forKey: key)
            guard PhotoRules.sweepDue(last: last, now: Date().timeIntervalSince1970),
                  !jobs.contains(where: { $0.elderId == elder.id && $0.state == .uploading }) else { continue }
            // A failed read stops the sweep and it is tried again in an hour, not at every kick.
            let abort = {
                UserDefaults.standard.set(PhotoRules.sweepStampAfterAbort(now: Date().timeIntervalSince1970), forKey: key)
            }
            var listed: [PhotoRules.ListedObject] = []
            var serverNow: Date?
            for kind in PhotoKind.allCases {
                guard let answer = await cloud.list(elderId: elder.id, kind: kind),
                      let date = answer.serverDate else { abort(); return }
                listed += answer.objects
                serverNow = max(serverNow ?? date, date)
            }
            guard let serverNow, let refs = await cloud.references(elderId: elder.id) else { abort(); return }
            var pending = Set(jobs.filter { $0.state != .done }.flatMap(\.paths))
            pending.formUnion(adoptions.values.map(\.path))
            pending.formUnion(store.contacts(for: elder.id).compactMap(\.photoObject))
            pending.formUnion(store.reminders(for: elder.id).compactMap(\.photoObject))
            var removed = 0
            for path in PhotoRules.sweepCandidates(listed: listed, referenced: refs, pending: pending,
                                                   serverNow: serverNow) {
                // Checked again: a job may have started on this path while the sweep ran.
                if jobs.contains(where: { $0.paths.contains(path) }) { continue }
                if await cloud.deleteObject(path) == .ok { removed += 1 }
            }
            PhotoCloud.log.info("sweep \(listed.count) listed \(removed) removed")
            UserDefaults.standard.set(Date().timeIntervalSince1970, forKey: key)
        }
    }
}
