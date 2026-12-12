import XCTest
@testable import AbueloOSFamilia

/// The cloud work of the «Volumen de su móvil» card (RemoteVolumeStore): the re-read loop and
/// leaving the card, another cloud, sending without a code, cancel-then-send and the withdrawn
/// path. No network: RemoteAPI uses URLSession.shared, so a URLProtocol registered for two stub
/// hosts answers; FamilyStore gets the same stub in its own session.
@MainActor
final class VolumeCardStoreTests: XCTestCase {
    private let cloudA = "http://a.volume-stub.invalid"
    private let cloudB = "http://b.volume-stub.invalid"
    private let suiteName = "VolumeCardStoreTests"
    private let elder = "manolo"
    private let code = "ABCD-EFGH-JKLM-NPQR"
    private let argsA = "{\"ring\":70,\"call\":100,\"media\":60}"
    private let argsB = "{\"ring\":40,\"call\":50,\"media\":10}"
    private let offline = RemoteAPIError.offline("").message
    private var defaults: UserDefaults!
    private var pairingObserver: NSObjectProtocol?

    override func setUp() async throws {
        defaults = UserDefaults(suiteName: suiteName)
        defaults.removePersistentDomain(forName: suiteName)
        VolumeCloudStub.reset()
        URLProtocol.registerClass(VolumeCloudStub.self)
        RemotePairing.remove(for: elder)
    }

    override func tearDown() async throws {
        if let pairingObserver { NotificationCenter.default.removeObserver(pairingObserver) }
        URLProtocol.unregisterClass(VolumeCloudStub.self)
        VolumeCloudStub.reset()
        RemotePairing.remove(for: elder)
        defaults.removePersistentDomain(forName: suiteName)
    }

    // MARK: Helpers

    private func makeFamily(cloud: String) -> FamilyStore {
        defaults.set(cloud, forKey: "supabase_url")
        defaults.set("sb_publishable_stub", forKey: "supabase_key")
        // The sample family's rows count as this cloud's, so another cloud forgets them.
        defaults.set(cloud, forKey: "family_data_cloud")
        let config = URLSessionConfiguration.ephemeral
        config.protocolClasses = [VolumeCloudStub.self]
        return FamilyStore(defaults: defaults, session: URLSession(configuration: config), persists: false)
    }

    nonisolated private static func row(_ id: String, _ status: String, _ args: String, result: String = "",
                            createdAt: Date = Date()) -> [String: Any] {
        let at = ISO8601DateFormatter().string(from: createdAt)
        return ["id": id, "status": status, "args": args, "result": result, "created_at": at, "updated_at": at]
    }

    /// Polls `condition` every 20 ms until it holds or `seconds` passed.
    private func waitFor(_ what: String, seconds: Double = 5, until condition: () -> Bool) async {
        let end = Date().addingTimeInterval(seconds)
        while !condition() && Date() < end { try? await Task.sleep(nanoseconds: 20_000_000) }
        XCTAssertTrue(condition(), "timed out waiting for \(what)")
    }

    private func pause(_ seconds: Double) async {
        try? await Task.sleep(nanoseconds: UInt64(seconds * 1_000_000_000))
    }

    private func volumeListPath(_ path: String) -> Bool { path.contains("elder_id=eq.\(elder)") }

    // MARK: Re-read loop

    func testLeavingTheCardDuringAReReadShowsNoOfflineError() async {
        VolumeCloudStub.handler = { [elder, argsA] seen in
            guard seen.path.contains("elder_commands") else { return .rows([]) }
            if seen.path.contains("elder_id=eq.\(elder)") { return .rows([Self.row("p1", "pending", argsA)]) }
            return .rows([Self.row("p1", "pending", argsA)], delay: 2)
        }
        let family = makeFamily(cloud: cloudA)
        let volume = RemoteVolumeStore(pollNanoseconds: 50_000_000)
        volume.rowAppeared("status", family: family, visit: 0)
        await waitFor("the re-read of p1") { VolumeCloudStub.requests.contains { $0.path.contains("id=eq.p1") } }

        volume.rowDisappeared("status")
        await pause(0.5)

        XCTAssertNil(volume.state.readError, "a cancelled request is not «no connection»")
        XCTAssertNotEqual(volume.state.detail(now: Date()), offline)
    }

    func testAnOrderGoneFromTheCloudClearsAnEarlierReadError() async {
        VolumeCloudStub.handler = { [elder, argsA] seen in
            guard seen.path.contains("elder_commands") else { return .rows([]) }
            if seen.path.contains("elder_id=eq.\(elder)") { return .rows([Self.row("p1", "pending", argsA)]) }
            let reReads = VolumeCloudStub.requests.filter { $0.path.contains("id=eq.p1") }.count
            return reReads <= 1 ? .status(500) : .rows([])
        }
        let family = makeFamily(cloud: cloudA)
        let volume = RemoteVolumeStore(pollNanoseconds: 50_000_000)
        volume.rowAppeared("status", family: family, visit: 0)

        await waitFor("the failed re-read") { volume.state.readError != nil }
        await waitFor("the empty re-read") { volume.state.readError == nil }
        XCTAssertFalse(volume.state.isFollowing(now: Date()))
        volume.rowDisappeared("status")
    }

    // MARK: Another cloud

    func testAnotherCloudStartsOverUnpairsAndDropsTheOldCloudsLateAnswer() async {
        XCTAssertTrue(RemotePairing.save(code, for: elder))
        let hostA = "a.volume-stub.invalid"
        VolumeCloudStub.handler = { [elder, argsA, argsB] seen in
            if seen.method == "GET" && seen.path.hasPrefix("/rest/v1/elders") {
                return .rows([["id": elder, "name": "Manolo"]])
            }
            guard seen.path.contains("elder_commands"), seen.method == "GET" else {
                return seen.method == "GET" ? .rows([]) : .status(201)
            }
            if seen.host == hostA {
                // Still on its way when the cloud changes.
                return .rows([Self.row("a1", "done", argsA)], delay: 1.5)
            }
            return .rows([Self.row("b1", "done", argsB)])
        }
        let family = makeFamily(cloud: cloudA)
        let volume = RemoteVolumeStore(pollNanoseconds: 50_000_000)
        // What VolumeRowAnchor does on RemotePairing.didChange.
        pairingObserver = NotificationCenter.default.addObserver(forName: RemotePairing.didChange, object: nil,
                                                                 queue: .main) { _ in
            MainActor.assumeIsolated { volume.pairingChanged() }
        }
        volume.attach(family)
        XCTAssertTrue(volume.isPaired)
        let late = Task { await volume.readIfStale() }
        await waitFor("the read of cloud A") {
            VolumeCloudStub.requests.contains { $0.host == hostA && $0.path.contains("elder_commands") }
        }

        await family.saveCloudCredentials(url: cloudB, key: "sb_publishable_stub")
        XCTAssertEqual(family.supabaseUrl, cloudB)
        XCTAssertFalse(volume.isPaired, "another cloud removed the pairing code")
        volume.refresh(family)   // the anchor's onChange of the cloud URL

        XCTAssertFalse(volume.isPaired)
        await waitFor("cloud B's rows") { volume.state.rows?.map(\.id) == ["b1"] }
        await late.value
        XCTAssertEqual(volume.state.rows?.map(\.id), ["b1"], "cloud A's late answer is dropped")
        XCTAssertEqual(volume.state.current, VolumeArgs.parse(argsB))
    }

    func testSendingWithoutACodeSaysToPairAndSendsNothing() async {
        VolumeCloudStub.handler = { [argsA] seen in
            seen.path.contains("elder_commands") ? .rows([Self.row("d1", "done", argsA)]) : .rows([])
        }
        let family = makeFamily(cloud: cloudA)
        let volume = RemoteVolumeStore()
        volume.attach(family)
        await volume.readIfStale()
        volume.step(.ring, by: -1)
        let before = VolumeCloudStub.requests.count

        await volume.send()

        XCTAssertEqual(VolumeCloudStub.requests.count, before, "no request without a code")
        XCTAssertFalse(volume.isPaired)
        XCTAssertEqual(family.toast?.text, "Primero vincula este iPhone con su móvil.")
        XCTAssertFalse(volume.state.sending)
        XCTAssertNotNil(volume.state.draft, "the choice stays for after pairing")
    }

    // MARK: Sending

    func testSendCancelsTheEarlierPendingOrderThenQueuesTheNewOne() async throws {
        XCTAssertTrue(RemotePairing.save(code, for: elder))
        VolumeCloudStub.handler = { [argsA] seen in
            switch seen.method {
            case "GET" where seen.path.contains("elder_commands"):
                return .rows([Self.row("p1", "pending", argsA), Self.row("d1", "done", VolumeArgs.format(VolumeArgs.defaultLevels)!)])
            case "PATCH": return .rows([Self.row("p1", "cancelled", argsA)])
            case "POST": return .status(201)
            default: return .rows([])
            }
        }
        let family = makeFamily(cloud: cloudA)
        let volume = RemoteVolumeStore()
        volume.attach(family)
        await volume.readIfStale()
        volume.step(.media, by: -1)   // 60 → 50
        let start = VolumeCloudStub.requests.count

        await volume.send()

        let sent = Array(VolumeCloudStub.requests.dropFirst(start))
        XCTAssertEqual(sent.map(\.method), ["GET", "PATCH", "POST"])
        XCTAssertTrue(sent[1].path.contains("id=eq.p1") && sent[1].path.contains("status=eq.pending"))
        let body = try XCTUnwrap(sent[2].body)
        XCTAssertEqual(body["kind"] as? String, "set_volume")
        XCTAssertEqual(body["args"] as? String, "{\"ring\":70,\"call\":100,\"media\":50}")
        XCTAssertEqual(body["elder_id"] as? String, elder)

        let state = volume.state
        XCTAssertFalse(state.sending)
        XCTAssertNil(state.sendError)
        XCTAssertNil(state.draft)
        XCTAssertEqual(state.sentId, body["id"] as? String)
        XCTAssertEqual(state.waitingOrder?.id, state.sentId)
        XCTAssertEqual(state.watchedId, state.sentId)
    }

    func testAFailedSendAfterWithdrawingSaysTheEarlierChangeIsGone() async throws {
        XCTAssertTrue(RemotePairing.save(code, for: elder))
        VolumeCloudStub.handler = { [argsA] seen in
            switch seen.method {
            case "GET" where seen.path.contains("elder_commands"): return .rows([Self.row("p1", "pending", argsA)])
            case "PATCH": return .rows([Self.row("p1", "cancelled", argsA)])
            case "POST": return .status(400, body: "{\"code\":\"23514\",\"message\":\"violates check constraint\"}")
            default: return .rows([])
            }
        }
        let family = makeFamily(cloud: cloudA)
        let volume = RemoteVolumeStore()
        volume.attach(family)
        await volume.readIfStale()
        volume.step(.ring, by: -1)

        await volume.send()

        let state = volume.state
        XCTAssertFalse(state.sending)
        XCTAssertEqual(state.sendError, RemoteAPI.needsCloudUpdate
            + " El cambio anterior que esperaba también se ha retirado: envíalo otra vez con el botón azul.")
        XCTAssertEqual(state.rows?.first?.status, "cancelled")
        XCTAssertNil(state.readAt, "the next visit reads again")
        XCTAssertEqual(state.pill(now: Date()), .sendFailed)

        // Another grandparent and back: the message stays (only a draft would go).
        let other = try XCTUnwrap(family.elders.map(\.id).first { $0 != elder })
        family.selectedElderId = other
        volume.attach(family)
        XCTAssertEqual(volume.elderId, other)
        XCTAssertNil(volume.state.sendError)
        family.selectedElderId = elder
        volume.attach(family)
        XCTAssertEqual(volume.state.sendError, state.sendError)
    }

    // MARK: Drafts

    func testADraftLivesThroughScrollingButNotANewVisitOfTheTab() async {
        VolumeCloudStub.handler = { [argsA] seen in
            seen.path.contains("elder_commands") ? .rows([Self.row("d1", "done", argsA)]) : .rows([])
        }
        let family = makeFamily(cloud: cloudA)
        let volume = RemoteVolumeStore()
        volume.rowAppeared("status", family: family, visit: 1)
        await waitFor("the first read") { volume.state.rows != nil }
        volume.step(.ring, by: -1)
        XCTAssertNotNil(volume.state.draft)

        volume.rowDisappeared("status")
        volume.rowAppeared("status", family: family, visit: 1)
        XCTAssertNotNil(volume.state.draft, "scrolled away and back, or back from «Apps de su móvil»")

        volume.rowDisappeared("status")
        volume.rowAppeared("status", family: family, visit: 2)
        XCTAssertNil(volume.state.draft, "the tab was opened again")
        volume.rowDisappeared("status")
    }

    func testDroppingADraftKeepsTheSendErrorButDiscardingClearsIt() {
        var state = VolumeCardState()
        state.rows = []
        state.draft = VolumeArgs.Levels(ring: 70, call: 100, media: 100)
        state.sendError = "No se pudo."
        XCTAssertNil(state.droppingDraft().draft)
        XCTAssertEqual(state.droppingDraft().sendError, "No se pudo.")
        XCTAssertNil(state.discarding().draft)
        XCTAssertNil(state.discarding().sendError)
    }
}

/// Answers the two stub clouds: a handler picks the reply of each request, optionally late.
final class VolumeCloudStub: URLProtocol {
    enum Reply {
        case rows([[String: Any]], delay: Double = 0)
        case status(Int, body: String = "[]")
    }

    struct Seen {
        let method: String
        let host: String
        let path: String
        let body: [String: Any]?
    }

    private static let lock = NSLock()
    nonisolated(unsafe) private static var _handler: (Seen) -> Reply = { _ in .rows([]) }
    nonisolated(unsafe) private static var _requests: [Seen] = []
    private let stopped = NSLock()
    nonisolated(unsafe) private var isStopped = false

    static var handler: (Seen) -> Reply {
        get { lock.withLock { _handler } }
        set { lock.withLock { _handler = newValue } }
    }

    static var requests: [Seen] { lock.withLock { _requests } }

    static func reset() {
        lock.withLock {
            _handler = { _ in .rows([]) }
            _requests = []
        }
    }

    override class func canInit(with request: URLRequest) -> Bool {
        request.url?.host?.hasSuffix(".volume-stub.invalid") == true
    }

    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }

    override func startLoading() {
        let url = request.url!
        let seen = Seen(method: request.httpMethod ?? "GET", host: url.host ?? "",
                        path: url.path + (url.query.map { "?\($0)" } ?? ""), body: Self.body(of: request))
        Self.lock.withLock { Self._requests.append(seen) }
        switch Self.handler(seen) {
        case .status(let code, let body):
            reply(code, Data(body.utf8))
        case .rows(let rows, let delay):
            let data = (try? JSONSerialization.data(withJSONObject: rows)) ?? Data("[]".utf8)
            if delay <= 0 { reply(200, data); return }
            DispatchQueue.global().asyncAfter(deadline: .now() + delay) { [self] in
                guard !stopped.withLock({ isStopped }) else { return }
                reply(200, data)
            }
        }
    }

    override func stopLoading() { stopped.withLock { isStopped = true } }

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
