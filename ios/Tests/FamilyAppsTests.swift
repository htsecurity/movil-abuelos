import XCTest
@testable import AbueloOSFamilia

final class FamilyAppsTests: XCTestCase {
    func testChurchChoiceUsesOnlyFixedSettingAndNoLocation() {
        for raw in ["on", "off", "paused"] {
            guard let setting = ChurchSetting(rawValue: raw) else { XCTFail(); return }
            let row = RemoteStore.signedRow(code: "ABCDEFGHJKLMNPQR", elderId: "test",
                                            kind: .refreshApps, target: ChurchSetting.target, label: "", args: setting.nextArgs)
            XCTAssertEqual(row["target"] as? String, "sound:churches")
            XCTAssertEqual(row["kind"] as? String, "refresh_apps")
            XCTAssertEqual(row["label"] as? String, "")
            XCTAssertEqual(row["args"] as? String, raw == "off" ? #"{"enabled":true}"# : #"{"enabled":false}"#)
            XCTAssertFalse((row["sig"] as? String ?? "").isEmpty)
        }
        XCTAssertEqual(ChurchSetting.item, "button:churches")
        let receipt = RemoteCommand(row: ["kind": "refresh_apps", "target": "sound:churches"])
        XCTAssertEqual(receipt.summary, "Silencio en iglesias")
        XCTAssertNil(ChurchSetting(rawValue: "inside"))
        XCTAssertNil(ChurchSetting(rawValue: ""))
        XCTAssertTrue(ChurchSetting.pending("pending", issued: 120, now: 125))
        XCTAssertFalse(ChurchSetting.pending("rejected", issued: 120, now: 125))
        XCTAssertFalse(ChurchSetting.pending("pending", issued: 120, now: 190_000_000))
    }

    func testOwnerAndOrderReceiptsCannotChangeTheDestinationOrAction() {
        XCTAssertTrue(FamilyAppsRules.validOwner("test.family-1_phone"))
        XCTAssertTrue(FamilyAppsRules.validOwner(String(repeating: "a", count: 128)))
        for owner in ["", "other/elder", "elder\n", "a&b", "a?b", String(repeating: "a", count: 129)] {
            XCTAssertFalse(FamilyAppsRules.validOwner(owner))
        }
        let row = ["id": UUID().uuidString.lowercased(), "kind": "add_button", "target": "com.example.clock",
                   "label": "RELOJ", "status": "running"]
        let original = RemoteCommand(row: row)
        var completed = row
        completed["status"] = "done"
        XCTAssertTrue(RemoteCommand(row: completed).isReceipt(for: original))
        for (field, invalid) in [("id", UUID().uuidString.lowercased()), ("kind", "hide_app"),
                                 ("target", "com.other.clock"), ("label", "OTRO"),
                                 ("status", "pending"), ("status", "cancelled")] {
            var changed = completed
            changed[field] = invalid
            XCTAssertFalse(RemoteCommand(row: changed).isReceipt(for: original))
        }
    }

    func testInventoryRequiresExactElderItemAndPackage() throws {
        let row: [String: Any] = ["elder_id": "test1", "item_id": "com.example.clock", "kind": "app",
                                  "package_name": "com.example.clock", "label": "Reloj"]
        let result = try FamilyAppsRules.inventory([row], elderId: "test1").get()
        XCTAssertEqual(result.map(\.packageName), ["com.example.clock"])
        XCTAssertThrowsError(try FamilyAppsRules.inventory([row], elderId: "test2").get())
        XCTAssertThrowsError(try FamilyAppsRules.inventory([row, row], elderId: "test1").get())
        for (field, bad) in [("package_name", "com.other.clock"), ("item_id", "button:radio"), ("kind", "web")] {
            var changed = row
            changed[field] = bad
            XCTAssertThrowsError(try FamilyAppsRules.inventory([changed], elderId: "test1").get())
        }
        for misleading in ["A\u{202e}B", "A\nB"] {
            var changed = row
            changed["label"] = misleading
            changed["button_label"] = misleading
            let sanitized = try FamilyAppsRules.inventory([changed], elderId: "test1").get()
            XCTAssertEqual(sanitized.first?.displayName, "com.example.clock")
            XCTAssertEqual(sanitized.first?.buttonLabel, "")
        }
    }

    func testDescriptionsAndSearchUsePackagesNotNames() {
        let clock = RemoteApp(row: ["package_name": "com.google.android.deskclock", "label": "Un nombre largo"])
        XCTAssertTrue(FamilyAppsCatalog.matches(clock, search: "alarma"))
        XCTAssertTrue(FamilyAppsCatalog.matches(clock, search: "NOMBRE"))
        XCTAssertFalse(FamilyAppsCatalog.matches(clock, search: "navegador"))
        XCTAssertNil(FamilyAppsCatalog.purpose(of: "com.example.whatsapp"))
        for pick in FamilyAppsCatalog.useful {
            XCTAssertNotNil(FamilyAppsCatalog.purpose(of: pick.package))
            XCTAssertEqual(FamilyAppsRules.playURL(for: pick.package)?.host, "play.google.com")
            XCTAssertEqual(RemoteRules.buttonLabel(pick.label), pick.label)
        }
        XCTAssertNil(FamilyAppsRules.playURL(for: "com.test&id=com.fake"))
        XCTAssertNil(FamilyAppsRules.playURL(for: "com.test\n"))
        XCTAssertTrue(FamilyAppsRules.restricted("com.android.vending"))
    }

    func testWebButtonsAndBuiltInButtonsAreNotPackages() throws {
        XCTAssertTrue(FamilyAppsRules.validWebButton("https://example.invalid/radio"))
        for link in ["http://example.invalid", "https://user:pass@example.invalid/radio",
                     "https://example.invalid/file%2EAPK?test=1", "https://example.invalid/file.apk",
                     "https://example.invalid/" + String(repeating: "x", count: 2048)] {
            XCTAssertFalse(FamilyAppsRules.validWebButton(link))
        }
        let web: [String: Any] = ["elder_id": "test1", "item_id": "web:\(UUID().uuidString)", "kind": "web",
                                  "url": "https://example.invalid", "on_home": true]
        let builtin: [String: Any] = ["elder_id": "test1", "item_id": "button:radio", "kind": "app",
                                      "is_system": true, "on_home": true, "button_label": "Inicio · Radio"]
        let items = try FamilyAppsRules.inventory([web, builtin], elderId: "test1").get()
        XCTAssertTrue(items[0].isWeb)
        XCTAssertTrue(items[1].onHome)
        XCTAssertTrue(items.allSatisfy { $0.packageName.isEmpty })
    }

    func testCancelIsScopedToElderAndChecksReturnedRow() async throws {
        let cloud = try XCTUnwrap(RemoteCloud(url: "https://apps.volume-stub.invalid", key: "not-a-key"))
        let id = UUID().uuidString.lowercased()
        URLProtocol.registerClass(VolumeCloudStub.self)
        defer { URLProtocol.unregisterClass(VolumeCloudStub.self); VolumeCloudStub.reset() }
        VolumeCloudStub.reset()
        let row: [String: Any] = ["id": id, "elder_id": "test1", "status": "cancelled"]
        VolumeCloudStub.handler = { _ in .rows([row]) }
        let cancelled = await RemoteAPI.cancel(cloud, elderId: "test1", commandId: id)
        XCTAssertTrue(try cancelled.get())
        let seen = try XCTUnwrap(VolumeCloudStub.requests.first)
        XCTAssertEqual(seen.method, "PATCH")
        let query = try XCTUnwrap(URLComponents(string: seen.path)?.queryItems)
        XCTAssertEqual(query, [URLQueryItem(name: "elder_id", value: "eq.test1"),
                               URLQueryItem(name: "id", value: "eq.\(id)"),
                               URLQueryItem(name: "status", value: "eq.pending")])
        VolumeCloudStub.handler = { _ in .rows([]) }
        let pickedUp = await RemoteAPI.cancel(cloud, elderId: "test1", commandId: id)
        XCTAssertFalse(try pickedUp.get())
        VolumeCloudStub.handler = { _ in .rows([row, row]) }
        let duplicate = await RemoteAPI.cancel(cloud, elderId: "test1", commandId: id)
        XCTAssertThrowsError(try duplicate.get())
        VolumeCloudStub.handler = { _ in .rows([row]) }
        let wrong = await RemoteAPI.cancel(cloud, elderId: "test2", commandId: id)
        XCTAssertThrowsError(try wrong.get())
    }
}

extension FamilyAppsTests {
    func testWaitingOrderSurvivesTenNewerOrdersAndAnUnreadableResponseIsNotSuccess() async throws {
        let cloud = try XCTUnwrap(RemoteCloud(url: "https://apps.volume-stub.invalid", key: "not-a-key"))
        URLProtocol.registerClass(VolumeCloudStub.self)
        defer { URLProtocol.unregisterClass(VolumeCloudStub.self); VolumeCloudStub.reset() }
        VolumeCloudStub.reset()
        let recent = (0..<10).map { _ in ["id": UUID().uuidString.lowercased(), "elder_id": "test1",
                                           "kind": "refresh_apps", "status": "done"] }
        let watched = UUID().uuidString.lowercased()
        VolumeCloudStub.handler = { seen in
            if seen.path.contains("or=") {
                return .rows([["id": watched, "elder_id": "test1", "kind": "add_button", "status": "running"]])
            }
            return .rows(recent)
        }
        let list = await RemoteAPI.commands(cloud, elderId: "test1", watching: [watched])
        XCTAssertTrue(try list.get().contains { $0.id == watched && $0.isActive })
        XCTAssertTrue(VolumeCloudStub.requests.allSatisfy { $0.path.contains("elder_id=eq.test1") })
        VolumeCloudStub.handler = { _ in .rows([]) }
        let hidden = await RemoteAPI.commands(cloud, elderId: "test1", watching: [watched])
        XCTAssertThrowsError(try hidden.get())
        VolumeCloudStub.handler = { _ in
            .rows([["id": watched, "elder_id": "test1", "kind": "add_button", "status": "other"]])
        }
        let unknown = await RemoteAPI.commands(cloud, elderId: "test1", watching: [watched])
        XCTAssertThrowsError(try unknown.get())
        VolumeCloudStub.handler = { _ in .status(200, body: "{invalid") }
        let invalid = await RemoteAPI.commands(cloud, elderId: "test1")
        XCTAssertThrowsError(try invalid.get())
    }
}
