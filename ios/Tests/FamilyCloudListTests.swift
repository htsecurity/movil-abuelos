import XCTest
@testable import AbueloOSFamilia

/// The family's list of grandparents comes from the cloud (GET elders?select=*), as in the
/// Android app. No network: a URLProtocol stub answers every request of an injected session,
/// and the store neither reads nor writes family.json or the app's UserDefaults.
@MainActor
final class FamilyCloudListTests: XCTestCase {
    private let base = "http://familia-stub.invalid"
    /// Another family cloud, seeded with the same grandparent ids as every stack.
    private let otherBase = "http://familia-stub-otra.invalid"
    private let suiteName = "FamilyCloudListTests"
    private var defaults: UserDefaults!

    override func setUp() async throws {
        defaults = UserDefaults(suiteName: suiteName)
        defaults.removePersistentDomain(forName: suiteName)
        ElderListStub.reset()
    }

    override func tearDown() async throws {
        defaults.removePersistentDomain(forName: suiteName)
        ElderListStub.reset()
        RemotePairing.remove(for: "aurelio")
    }

    private func makeStore(connected: Bool) -> FamilyStore {
        if connected {
            defaults.set(base, forKey: "supabase_url")
            defaults.set("sb_publishable_stub", forKey: "supabase_key")
        }
        let config = URLSessionConfiguration.ephemeral
        config.protocolClasses = [ElderListStub.self]
        return FamilyStore(defaults: defaults, session: URLSession(configuration: config), persists: false)
    }

    private func isFailed(_ state: CloudState) -> Bool {
        if case .failed = state { return true }
        return false
    }

    private static let aurelio: [String: Any] = ["id": "aurelio", "name": "Aurelio", "age": 84]
    private static let rosa: [String: Any] = ["id": "rosa", "name": "Rosa"]

    func testNotConnectedKeepsTheSampleFamilyAndAsksNothing() async {
        let store = makeStore(connected: false)
        await store.refresh()
        XCTAssertEqual(store.elders.map(\.id), Seed.elders.map(\.id))
        XCTAssertEqual(store.selectedElderId, "manolo")
        XCTAssertEqual(store.contacts, Seed.contacts)
        XCTAssertTrue(ElderListStub.requests.isEmpty)
    }

    func testCloudListReplacesTheSampleFamily() async throws {
        ElderListStub.elders = .rows([Self.aurelio, Self.rosa])
        let store = makeStore(connected: true)
        await store.refresh()

        XCTAssertEqual(store.elders.map(\.id), ["aurelio", "rosa"])
        XCTAssertEqual(store.elders.map(\.name), ["Aurelio", "Rosa"])
        XCTAssertEqual(store.currentElder.age, 84)
        XCTAssertEqual(store.selectedElderId, "aurelio", "manolo is gone: the first cloud grandparent is selected")
        XCTAssertTrue(store.contacts.isEmpty)
        XCTAssertTrue(store.reminders.isEmpty)
        XCTAssertTrue(store.geofences.isEmpty)
        XCTAssertFalse(store.isLive(store.currentElder), "no telemetry yet, so nothing looks live")
        guard case .ok = store.cloud else { return XCTFail("cloud \(store.cloud)") }

        let gets = ElderListStub.requests.filter { $0.method == "GET" }.map(\.path)
        XCTAssertEqual(gets.first, "/rest/v1/elders?select=*&order=created_at.asc,id.asc")
        XCTAssertTrue(gets.contains("/rest/v1/elder_telemetry?elder_id=in.(aurelio,rosa)"), "\(gets)")
        XCTAssertFalse(gets.contains { $0.contains("manolo") || $0.contains("carmen") }, "\(gets)")
        let first = try XCTUnwrap(ElderListStub.requests.first)
        XCTAssertEqual(first.apikey, "sb_publishable_stub")
        XCTAssertEqual(first.authorization, "Bearer sb_publishable_stub")
    }

    func testSelectionIsKeptWhileTheGrandparentIsStillListed() async {
        ElderListStub.elders = .rows([Self.rosa, ["id": "manolo", "name": "Manolo García"]])
        let store = makeStore(connected: true)
        await store.refresh()
        XCTAssertEqual(store.elders.map(\.id), ["rosa", "manolo"], "cloud order")
        XCTAssertEqual(store.selectedElderId, "manolo")
        XCTAssertEqual(store.currentElder.name, "Manolo García")

        ElderListStub.elders = .rows([Self.rosa])
        await store.refresh()
        XCTAssertEqual(store.elders.map(\.id), ["rosa"])
        XCTAssertEqual(store.selectedElderId, "rosa", "falls back to the first cloud grandparent")
    }

    func testFailuresKeepTheLastKnownList() async {
        ElderListStub.elders = .rows([Self.aurelio])
        let store = makeStore(connected: true)
        await store.refresh()
        XCTAssertEqual(store.elders.map(\.id), ["aurelio"])

        for answer in [ElderListStub.Answer.offline, .status(500), .rows([])] {
            ElderListStub.elders = answer
            await store.refresh()
            XCTAssertEqual(store.elders.map(\.id), ["aurelio"], "\(answer)")
            XCTAssertEqual(store.selectedElderId, "aurelio")
            XCTAssertTrue(isFailed(store.cloud), "\(answer): \(store.cloud)")
        }
    }

    func testAnEmptyCloudNeverShowsTheSampleFamilyAsLive() async {
        ElderListStub.elders = .rows([])
        let store = makeStore(connected: true)
        await store.refresh()
        XCTAssertEqual(store.elders.map(\.id), Seed.elders.map(\.id), "nothing to replace it with")
        XCTAssertFalse(store.hasLiveData)
        XCTAssertTrue(isFailed(store.cloud))
        XCTAssertFalse(ElderListStub.requests.contains { $0.path.contains("elder_telemetry") })
    }

    func testSampleRowsAreNeverUploadedAfterSwitching() async throws {
        ElderListStub.elders = .rows([Self.aurelio])
        let store = makeStore(connected: false)
        // Added while trying the app on the sample family, then on the real grandparent.
        store.contacts.append(ElderContact(elderId: "manolo", name: "Vecina", relation: "Vecina",
                                           phone: "+34 600 000 009", isSpeedDial: false, autoAnswer: false))
        store.reminders.append(ElderReminder(elderId: "carmen", timeHm: "10:00", title: "Gotas",
                                             isFastingAlert: false, hasVoiceNote: false, hasBoxPhoto: false))
        store.contacts.append(ElderContact(id: "11111111-2222-4333-8444-555555555555", elderId: "aurelio",
                                           name: "Hija", relation: "Hija", phone: "+34 600 000 010",
                                           isSpeedDial: true, autoAnswer: false))

        await store.saveCloudCredentials(url: base, key: "sb_publishable_stub")
        XCTAssertEqual(store.toast?.kind, .info)
        XCTAssertTrue(store.toast?.text.contains("abuelos de ejemplo") == true, store.toast?.text ?? "no toast")
        await store.refresh()

        let uploads = ElderListStub.requests.filter { $0.method != "GET" }
        let elderIds = uploads.compactMap { $0.body?["elder_id"] as? String }
        XCTAssertEqual(elderIds, ["aurelio"], "only the real grandparent's contact: \(uploads.map(\.path))")
        XCTAssertTrue(uploads.allSatisfy { $0.path.hasPrefix("/rest/v1/elder_contacts") }, "\(uploads.map(\.path))")
        XCTAssertEqual(store.contacts.map(\.id), ["11111111-2222-4333-8444-555555555555"])
        XCTAssertTrue(store.reminders.isEmpty)
        XCTAssertEqual(store.elders.map(\.id), ["aurelio"])
        XCTAssertEqual(defaults.string(forKey: "supabase_url"), base, "credentials go to the injected defaults")
        XCTAssertEqual(defaults.string(forKey: "family_data_cloud"), base)
    }

    func testSwitchingCloudsDropsTheOldCloudsDataAndUploadsNothing() async throws {
        ElderListStub.elders = .rows([Self.aurelio])
        let store = makeStore(connected: true)
        await store.refresh()
        XCTAssertEqual(defaults.string(forKey: "family_data_cloud"), base)
        // What the first cloud's phone reported, what the family added there and its pairing code.
        store.elders[0].batteryPercent = 64
        store.elders[0].morningCheckinDate = "2026-12-11"
        store.elders[0].telemetryIsSample = false
        store.contacts.append(ElderContact(id: "11111111-2222-4333-8444-555555555555", elderId: "aurelio",
                                           name: "Hija", relation: "Hija", phone: "+34 600 000 010",
                                           isSpeedDial: true, autoAnswer: false))
        store.reminders.append(ElderReminder(elderId: "aurelio", timeHm: "09:00", title: "Pastilla",
                                             isFastingAlert: false, hasVoiceNote: false, hasBoxPhoto: false))
        XCTAssertTrue(RemotePairing.save("ABCD-EFGH-JKLM-NPQR", for: "aurelio"))

        // The other cloud lists the same id.
        ElderListStub.elders = .rows([Self.aurelio, Self.rosa])
        let before = ElderListStub.requests.count
        await store.saveCloudCredentials(url: otherBase, key: "sb_publishable_otra")

        let sent = ElderListStub.requests.dropFirst(before)
        XCTAssertFalse(sent.isEmpty)
        XCTAssertTrue(sent.allSatisfy { $0.method == "GET" }, "nothing uploaded: \(sent.map { "\($0.method) \($0.path)" })")
        XCTAssertTrue(sent.allSatisfy { $0.host == "familia-stub-otra.invalid" }, "\(sent.map(\.host))")
        XCTAssertEqual(store.toast?.kind, .info)
        XCTAssertTrue(store.toast?.text.contains("otra nube") == true, store.toast?.text ?? "no toast")
        XCTAssertEqual(store.elders.map(\.id), ["aurelio", "rosa"])
        XCTAssertTrue(store.contacts.isEmpty)
        XCTAssertTrue(store.reminders.isEmpty)
        let aurelio = store.elders[0]
        XCTAssertTrue(aurelio.telemetryIsSample, "the old cloud's battery and check-in are not this one's")
        XCTAssertEqual(aurelio.batteryPercent, 0)
        XCTAssertEqual(aurelio.morningCheckinDate, "")
        XCTAssertFalse(store.isLive(aurelio))
        XCTAssertNil(RemotePairing.code(for: "aurelio"), "the old phone's pairing code is not reused")
        XCTAssertEqual(defaults.string(forKey: "family_data_cloud"), otherBase)
    }

    func testReconnectingToTheSameCloudUploadsWhatWasAddedMeanwhile() async {
        ElderListStub.elders = .rows([Self.aurelio])
        let store = makeStore(connected: true)
        await store.refresh()
        store.disconnectCloud()
        store.contacts.append(ElderContact(id: "11111111-2222-4333-8444-555555555555", elderId: "aurelio",
                                           name: "Hija", relation: "Hija", phone: "+34 600 000 010",
                                           isSpeedDial: true, autoAnswer: false))

        let before = ElderListStub.requests.count
        await store.saveCloudCredentials(url: base + "/", key: "sb_publishable_stub")

        let uploads = ElderListStub.requests.dropFirst(before).filter { $0.method != "GET" }
        XCTAssertEqual(uploads.compactMap { $0.body?["elder_id"] as? String }, ["aurelio"], "\(uploads.map(\.path))")
        XCTAssertEqual(store.toast?.kind, .success, store.toast?.text ?? "no toast")
        XCTAssertEqual(store.contacts.map(\.id), ["11111111-2222-4333-8444-555555555555"])
    }

    func testAnInterruptedSwitchIsFinishedByTheNextRefresh() async {
        // The app stopped after saving the new address and before replacing the old cloud's data.
        defaults.set(otherBase, forKey: "family_data_cloud")
        ElderListStub.elders = .rows([Self.aurelio])
        let store = makeStore(connected: true)
        store.contacts.append(ElderContact(id: "11111111-2222-4333-8444-555555555555", elderId: "aurelio",
                                           name: "Hija", relation: "Hija", phone: "+34 600 000 010",
                                           isSpeedDial: true, autoAnswer: false))
        await store.refresh()
        XCTAssertEqual(store.elders.map(\.id), ["aurelio"])
        XCTAssertTrue(store.contacts.isEmpty)
        XCTAssertTrue(ElderListStub.requests.allSatisfy { $0.method == "GET" })
        XCTAssertEqual(defaults.string(forKey: "family_data_cloud"), base)
    }

    func testRowsAddedToTheSampleFamilyAreReportedWhenTheCloudListArrives() async {
        // Connected, but still holding the sample family (as the first TestFlight build left it).
        ElderListStub.elders = .rows([Self.aurelio])
        let store = makeStore(connected: true)
        store.reminders.append(ElderReminder(elderId: "carmen", timeHm: "10:00", title: "Gotas",
                                             isFastingAlert: false, hasVoiceNote: false, hasBoxPhoto: false))
        await store.refresh()

        XCTAssertTrue(store.reminders.isEmpty)
        XCTAssertEqual(store.toast?.kind, .info)
        XCTAssertTrue(store.toast?.text.contains("abuelos de ejemplo") == true, store.toast?.text ?? "no toast")

        store.toast = nil
        await store.refresh()
        XCTAssertNil(store.toast, "said once")
    }

    // MARK: Reminders: retry of failed saves and the cloud's edits and removals

    private func reminder(_ time: String, _ title: String = "Sintrom") -> ElderReminder {
        ElderReminder(elderId: "aurelio", timeHm: time, title: title, isFastingAlert: false,
                      hasVoiceNote: false, hasBoxPhoto: false)
    }

    private static func cloudRow(_ r: ElderReminder, time: String? = nil, title: String? = nil) -> [String: Any] {
        ["id": r.id, "elder_id": r.elderId, "time_hm": time ?? r.timeHm, "title": title ?? r.title,
         "is_fasting_alert": r.isFastingAlert, "active": true, "confirmed_date": ""]
    }

    /// The store sends in a Task; its one message says the sends are over.
    private func waitForToast(_ store: FamilyStore) async throws -> Toast {
        for _ in 0..<200 {
            if let toast = store.toast { return toast }
            try await Task.sleep(nanoseconds: 10_000_000)
        }
        throw NSError(domain: "FamilyCloudListTests", code: 1,
                      userInfo: [NSLocalizedDescriptionKey: "no message after 2 s"])
    }

    private func connectedStoreWithAurelio() async -> FamilyStore {
        ElderListStub.elders = .rows([Self.aurelio])
        let store = makeStore(connected: true)
        await store.refresh()
        store.toast = nil
        return store
    }

    private func reminderPosts(since start: Int) -> [String] {
        ElderListStub.requests.dropFirst(start)
            .filter { $0.method == "POST" && $0.path.hasPrefix("/rest/v1/elder_reminders") }
            .compactMap { $0.body?["time_hm"] as? String }
    }

    func testAPartlyFailedSaveNamesTheMissingTimeAndIsSentAgain() async throws {
        let store = await connectedStoreWithAurelio()
        let rows = ["09:00", "14:00", "21:00"].map { reminder($0) }
        ElderListStub.failReminderTimes = ["21:00"]
        store.addReminders(rows, boxPhoto: nil, voiceFile: nil)
        let toast = try await waitForToast(store)
        XCTAssertEqual(toast.kind, .warning)
        XCTAssertTrue(toast.text.hasPrefix("3 avisos de «Sintrom» guardados (09:00, 14:00 y 21:00) en este iPhone, "
                                           + "pero no llegó a la nube el aviso de las 21:00: HTTP 500."), toast.text)
        XCTAssertTrue(toast.text.hasSuffix("Se reintentará."), toast.text)

        // Still refused: the cloud lacks it, but it stays here, waiting.
        ElderListStub.reminders = .rows(rows.prefix(2).map { Self.cloudRow($0) })
        var start = ElderListStub.requests.count
        await store.refresh()
        XCTAssertEqual(reminderPosts(since: start), ["21:00"], "only the failed row is sent again")
        XCTAssertEqual(store.reminders(for: "aurelio").map(\.timeHm), ["09:00", "14:00", "21:00"])

        // Taken this time: sent once more, then never again.
        ElderListStub.failReminderTimes = []
        ElderListStub.reminders = .rows(rows.map { Self.cloudRow($0) })
        start = ElderListStub.requests.count
        await store.refresh()
        XCTAssertEqual(reminderPosts(since: start), ["21:00"])
        start = ElderListStub.requests.count
        await store.refresh()
        XCTAssertEqual(reminderPosts(since: start), [], "nothing left to send")
        XCTAssertEqual(store.reminders(for: "aurelio").map(\.timeHm), ["09:00", "14:00", "21:00"])
    }

    func testRefreshTakesTheCloudsEditsAndRemovals() async throws {
        let store = await connectedStoreWithAurelio()
        let sintrom = reminder("09:00")
        let gotas = reminder("14:00", "Gotas")
        store.addReminders([sintrom], boxPhoto: nil, voiceFile: nil)
        _ = try await waitForToast(store)
        store.toast = nil
        store.addReminders([gotas], boxPhoto: nil, voiceFile: nil)
        _ = try await waitForToast(store)

        // Another family member moved Sintrom to 08:00 and switched Gotas off.
        ElderListStub.reminders = .rows([Self.cloudRow(sintrom, time: "08:00", title: "Sintrom retard")])
        await store.refresh()
        XCTAssertEqual(store.reminders(for: "aurelio").map(\.id), [sintrom.id])
        XCTAssertEqual(store.reminders(for: "aurelio").first?.timeHm, "08:00")
        XCTAssertEqual(store.reminders(for: "aurelio").first?.title, "Sintrom retard")
        // So the duplicate check sees what her phone really has.
        XCTAssertNil(MedTimes.saveProblem(store.reminders(for: "aurelio").map(\.medRow), title: "Gotas",
                                          times: ["14:00"], fasting: false, ignoreId: nil))
    }

    func testAFailedListKeepsTheRemindersHeld() async throws {
        let store = await connectedStoreWithAurelio()
        let sintrom = reminder("09:00")
        store.addReminders([sintrom], boxPhoto: nil, voiceFile: nil)
        _ = try await waitForToast(store)
        for answer in [ElderListStub.Answer.status(500), .offline] {
            ElderListStub.reminders = answer
            await store.refresh()
            XCTAssertEqual(store.reminders(for: "aurelio").map(\.id), [sintrom.id], "\(answer)")
        }
    }

    func testACopyTellsOnceAndNamesTheOriginalWhenItFails() async throws {
        let store = await connectedStoreWithAurelio()
        let sintrom = reminder("09:00")
        store.addReminders([sintrom], boxPhoto: nil, voiceFile: nil)
        _ = try await waitForToast(store)
        store.toast = nil

        // The editor moved the original to 08:00, then copied it to 14:00; the cloud refuses 08:00.
        ElderListStub.failReminderTimes = ["08:00"]
        var moved = sintrom
        moved.timeHm = "08:00"
        let start = ElderListStub.requests.count
        store.copyReminder(saving: moved, boxPhoto: nil, voiceFile: nil,
                           copy: moved.newRow(at: "14:00"), copyPhoto: nil, copyVoice: nil)
        let toast = try await waitForToast(store)
        XCTAssertEqual(toast.kind, .warning)
        XCTAssertEqual(toast.text, "Aviso copiado a las 14:00 en este iPhone, pero no llegó a la nube el aviso "
                       + "de las 08:00: HTTP 500. Se reintentará.")
        XCTAssertEqual(reminderPosts(since: start), ["08:00", "14:00"])
        XCTAssertEqual(store.reminders(for: "aurelio").map(\.timeHm), ["08:00", "14:00"])
    }

    func testARowSavedWhileTheListWasOnItsWayIsNotTouched() {
        let r = reminder("09:00")
        let held = ReminderMerge.Held([r], pending: [], saves: [r.id: 1])
        XCTAssertTrue(held.isUntouched(r, pendingNow: [], savesNow: [r.id: 1]))
        XCTAssertFalse(held.isUntouched(r, pendingNow: [], savesNow: [r.id: 2]), "saved again, same fields")
        XCTAssertFalse(held.isUntouched(r, pendingNow: [r.id], savesNow: [r.id: 1]), "waiting for the cloud")
        var moved = r
        moved.timeHm = "10:00"
        XCTAssertFalse(held.isUntouched(moved, pendingNow: [], savesNow: [r.id: 1]), "changed here")
        XCTAssertFalse(held.isUntouched(reminder("11:00"), pendingNow: [], savesNow: [:]), "not held before")
        XCTAssertFalse(ReminderMerge.Held([r], pending: [r.id], saves: [:]).isUntouched(r, pendingNow: [], savesNow: [:]),
                       "was waiting when the list was asked for")
    }

    func testRemindersSortByTheirNormalizedTime() async {
        let store = makeStore(connected: false)
        store.reminders = [reminder("21:00"), reminder("9:00", "Gotas"), reminder("14:00", "Tensión")]
        XCTAssertEqual(store.reminders(for: "aurelio").map(\.timeHm), ["9:00", "14:00", "21:00"])
    }

    func testSampleRowsAloneAreDroppedSilently() async {
        ElderListStub.elders = .rows([Self.aurelio])
        let store = makeStore(connected: true)
        await store.refresh()
        XCTAssertTrue(store.contacts.isEmpty)
        XCTAssertNil(store.toast, "the example rows were never the family's")
    }
}

/// Answers the REST calls of FamilyStore: `elders` (list and connection test) as configured,
/// every other GET with an empty list and every write with 201.
final class ElderListStub: URLProtocol {
    enum Answer { case rows([[String: Any]]), status(Int), offline }

    struct Seen {
        let method: String
        let host: String
        let path: String
        let apikey: String?
        let authorization: String?
        let body: [String: Any]?
    }

    private static let lock = NSLock()
    nonisolated(unsafe) private static var _elders: Answer = .rows([])
    nonisolated(unsafe) private static var _reminders: Answer = .rows([])
    nonisolated(unsafe) private static var _failReminderTimes: Set<String> = []
    nonisolated(unsafe) private static var _requests: [Seen] = []

    static var elders: Answer {
        get { lock.withLock { _elders } }
        set { lock.withLock { _elders = newValue } }
    }

    /// The answer to GET elder_reminders (an empty list by default).
    static var reminders: Answer {
        get { lock.withLock { _reminders } }
        set { lock.withLock { _reminders = newValue } }
    }

    /// Reminder writes with these time_hm values get HTTP 500.
    static var failReminderTimes: Set<String> {
        get { lock.withLock { _failReminderTimes } }
        set { lock.withLock { _failReminderTimes = newValue } }
    }

    static var requests: [Seen] { lock.withLock { _requests } }

    static func reset() {
        lock.withLock {
            _elders = .rows([])
            _reminders = .rows([])
            _failReminderTimes = []
            _requests = []
        }
    }

    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }

    override func startLoading() {
        let url = request.url!
        let path = url.path + (url.query.map { "?\($0)" } ?? "")
        let method = request.httpMethod ?? "GET"
        let body = Self.body(of: request)
        Self.lock.withLock {
            Self._requests.append(Seen(method: method, host: url.host ?? "", path: path,
                                       apikey: request.value(forHTTPHeaderField: "apikey"),
                                       authorization: request.value(forHTTPHeaderField: "Authorization"),
                                       body: body))
        }
        let failedWrite = url.path == "/rest/v1/elder_reminders"
            && (body?["time_hm"] as? String).map { Self.failReminderTimes.contains($0) } == true
        let answer: Answer = method == "GET" && url.path == "/rest/v1/elders" ? Self.elders
            : method == "GET" && url.path == "/rest/v1/elder_reminders" ? Self.reminders
            : method == "GET" ? .rows([]) : failedWrite ? .status(500) : .status(201)
        switch answer {
        case .offline:
            client?.urlProtocol(self, didFailWithError: URLError(.notConnectedToInternet))
            return
        case .status(let code):
            reply(code, Data("[]".utf8))
        case .rows(let rows):
            reply(200, (try? JSONSerialization.data(withJSONObject: rows)) ?? Data("[]".utf8))
        }
    }

    override func stopLoading() {}

    private func reply(_ status: Int, _ data: Data) {
        let response = HTTPURLResponse(url: request.url!, statusCode: status, httpVersion: "HTTP/1.1",
                                       headerFields: ["Content-Type": "application/json"])!
        client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
        client?.urlProtocol(self, didLoad: data)
        client?.urlProtocolDidFinishLoading(self)
    }

    /// Inside a URLProtocol the body arrives as a stream, not as httpBody.
    private static func body(of request: URLRequest) -> [String: Any]? {
        var data = request.httpBody
        if data == nil, let stream = request.httpBodyStream {
            var read = Data()
            stream.open()
            defer { stream.close() }
            var buffer = [UInt8](repeating: 0, count: 4096)
            while stream.hasBytesAvailable {
                let n = stream.read(&buffer, maxLength: buffer.count)
                if n <= 0 { break }
                read.append(buffer, count: n)
            }
            data = read
        }
        guard let data else { return nil }
        return try? JSONSerialization.jsonObject(with: data) as? [String: Any]
    }
}
