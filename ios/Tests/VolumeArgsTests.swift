import XCTest
@testable import AbueloOSFamilia

/// The set_volume order (docs/REMOTE_ORDERS.md §3): same cases as familia-android
/// tools/VolumeArgsSelfTest, plus the signature and what the volume card says in each state.
final class VolumeArgsTests: XCTestCase {
    private typealias Levels = VolumeArgs.Levels

    // MARK: format

    func testFormatIsTheExactText() {
        XCTAssertEqual(VolumeArgs.format(Levels(ring: 70, call: 100, media: 60)), "{\"ring\":70,\"call\":100,\"media\":60}")
        XCTAssertEqual(VolumeArgs.format(VolumeArgs.defaultLevels), "{\"ring\":100,\"call\":100,\"media\":100}")
        XCTAssertEqual(VolumeArgs.format(Levels(ring: 30, call: 30, media: 10)), "{\"ring\":30,\"call\":30,\"media\":10}")
    }

    func testFormatRefusesLevelsThePhoneWouldReject() {
        XCTAssertNil(VolumeArgs.format(Levels(ring: 20, call: 100, media: 100)), "below floor")
        XCTAssertNil(VolumeArgs.format(Levels(ring: 75, call: 100, media: 100)), "not x10")
        XCTAssertNil(VolumeArgs.format(Levels(ring: 100, call: 110, media: 100)), "over 100")
        XCTAssertNil(VolumeArgs.format(Levels(ring: 100, call: 100, media: 0)), "media 0")
    }

    // MARK: parse

    func testParseAcceptsOnlyTheExactText() {
        XCTAssertEqual(VolumeArgs.parse("{\"ring\":70,\"call\":100,\"media\":60}"), Levels(ring: 70, call: 100, media: 60))
        let round = Levels(ring: 40, call: 50, media: 10)
        XCTAssertEqual(VolumeArgs.parse(VolumeArgs.format(round)), round, "round trip")
        XCTAssertEqual(VolumeArgs.parse("{\"ring\":30,\"call\":30,\"media\":10}"), Levels(ring: 30, call: 30, media: 10))
        let refused = [
            "{\"ring\": 70,\"call\":100,\"media\":60}",  // spaces
            "{\"call\":100,\"ring\":70,\"media\":60}",  // key order
            "{\"ring\":70,\"call\":100,\"media\":60,\"x\":1}",  // extra key
            "{\"ring\":70,\"call\":100}",  // missing key
            "{\"ring\":70.0,\"call\":100,\"media\":60}",  // decimal
            "{\"ring\":\"70\",\"call\":100,\"media\":60}",  // quoted
            "{\"ring\":070,\"call\":100,\"media\":60}",  // leading zero
            "{\"ring\":-70,\"call\":100,\"media\":60}",  // negative
            "{\"ring\":20,\"call\":100,\"media\":60}",  // below ring floor
            "{\"ring\":30,\"call\":20,\"media\":60}",  // below call floor
            "{\"ring\":75,\"call\":100,\"media\":60}",  // not x10
            "{\"ring\":110,\"call\":100,\"media\":60}",  // over 100
            "{\"ring\":1000,\"call\":100,\"media\":60}",  // four digits
            "{}",
            "{\"ring\":70,\"call\":100,\"media\":60} ",  // trailing space
            "{\"ring\":70,\"call\":100,\"media\":60}\n",  // trailing newline
            "{\"ring\":７0,\"call\":100,\"media\":60}",  // full-width digit
        ]
        for text in refused { XCTAssertNil(VolumeArgs.parse(text), text) }
        XCTAssertNil(VolumeArgs.parse(nil))
    }

    // MARK: floors and steps

    func testFloorsAndSteps() {
        XCTAssertEqual(VolumeArgs.Group.ring.floor, 30)
        XCTAssertEqual(VolumeArgs.Group.call.floor, 30)
        XCTAssertEqual(VolumeArgs.Group.media.floor, 10)
        XCTAssertEqual(VolumeArgs.step(.ring, 70, by: -1), 60)
        XCTAssertEqual(VolumeArgs.step(.ring, 70, by: 1), 80)
        XCTAssertEqual(VolumeArgs.step(.call, 100, by: 1), 100, "stops at 100")
        XCTAssertEqual(VolumeArgs.step(.ring, 30, by: -1), 30, "stops at ring floor")
        XCTAssertEqual(VolumeArgs.step(.media, 10, by: -1), 10, "stops at media floor")
        XCTAssertEqual(VolumeArgs.step(.media, 73, by: 1), 80, "snaps to grid")
        XCTAssertFalse(VolumeArgs.canLower(.ring, 30))
        XCTAssertTrue(VolumeArgs.canLower(.ring, 40))
        XCTAssertTrue(VolumeArgs.canLower(.media, 20))
        XCTAssertFalse(VolumeArgs.canRaise(100))
        XCTAssertTrue(VolumeArgs.canRaise(90))
        XCTAssertEqual(Levels(ring: 70, call: 100, media: 60).with(.call, 50), Levels(ring: 70, call: 50, media: 60))
        XCTAssertEqual(VolumeArgs.describe(Levels(ring: 70, call: 100, media: 60)),
                       "timbre 70 %, llamadas 100 %, radio y voz 60 %")
        XCTAssertEqual(VolumeArgs.describe(VolumeArgs.defaultLevels), "todo al máximo")
    }

    // MARK: picking

    func testPickingCurrentAndWaiting() {
        let rows = [
            VolumeOrder(status: "pending", args: "{\"ring\":50,\"call\":100,\"media\":40}"),
            VolumeOrder(status: "rejected", args: "{\"ring\":50,\"call\":100,\"media\":40}"),
            VolumeOrder(status: "done", args: "{\"ring\":70,\"call\":100,\"media\":60}"),
            VolumeOrder(status: "done", args: "{\"ring\":40,\"call\":40,\"media\":40}"),
        ]
        XCTAssertEqual(VolumeArgs.currentIndex(rows), 2, "current = newest done")
        XCTAssertEqual(VolumeArgs.waitingIndex(rows), 0, "waiting = newest pending")
        let bad = [
            VolumeOrder(status: "done", args: "{\"ring\":5,\"call\":100,\"media\":40}"),
            VolumeOrder(status: "done", args: "{\"ring\":80,\"call\":90,\"media\":40}"),
        ]
        XCTAssertEqual(VolumeArgs.currentIndex(bad), 1, "done with bad args skipped")
        XCTAssertNil(VolumeArgs.waitingIndex(bad), "nothing waiting")
        XCTAssertEqual(VolumeArgs.waitingIndex([VolumeOrder(status: "running", args: "{}")]), 0, "running waits")
        XCTAssertNil(VolumeArgs.waitingIndex([VolumeOrder(status: "cancelled", args: "{}")]), "cancelled does not wait")
        XCTAssertNil(VolumeArgs.currentIndex([]), "none set")
    }

    // MARK: waiting and refused

    func testWaitingAndRefusedTexts() {
        let now = Date(timeIntervalSince1970: 1_800_000_000)
        let min: TimeInterval = 60
        let hour = 60 * min
        XCTAssertEqual(VolumeArgs.failedText("Orden desconocida: este móvil no sabe hacer eso."), VolumeArgs.needsPhoneUpdate)
        XCTAssertEqual(VolumeArgs.failedText("Volumen no válido: el timbre va de 10 en 10."),
                       "No se pudo: Volumen no válido: el timbre va de 10 en 10.")
        XCTAssertEqual(VolumeArgs.failedText(""), "No se pudo: su móvil no lo aceptó.")
        XCTAssertEqual(VolumeArgs.failedText(nil), "No se pudo: su móvil no lo aceptó.")
        XCTAssertFalse(VolumeArgs.tooOld(createdAt: now - 47 * hour, now: now))
        XCTAssertTrue(VolumeArgs.tooOld(createdAt: now - 49 * hour, now: now))
        XCTAssertFalse(VolumeArgs.tooOld(createdAt: nil, now: now), "unknown age is not too old")
        // iPhone clock 5 minutes ahead of the cloud: an order sent here seconds ago.
        XCTAssertFalse(VolumeArgs.isLate(createdAt: now - 5 * min, now: now, watchOver: false, sentHere: true))
        XCTAssertTrue(VolumeArgs.isLate(createdAt: now - 5 * min, now: now, watchOver: true, sentHere: true))
        XCTAssertTrue(VolumeArgs.isLate(createdAt: now - 5 * min, now: now, watchOver: false, sentHere: false))
        XCTAssertFalse(VolumeArgs.isLate(createdAt: now - min, now: now, watchOver: false, sentHere: false))
        XCTAssertTrue(VolumeArgs.isLate(createdAt: now - min, now: now, watchOver: true, sentHere: false))
    }

    // MARK: signature

    /// Same signature as scripts/remote_order.py sign for this row (code ABCD-EFGH-JKLM-NPQR).
    func testSetVolumeSignatureMatchesTheReferenceScript() throws {
        let key = try XCTUnwrap(RemoteSigner.normalizedCode("ABCD-EFGH-JKLM-NPQR"))
        let args = try XCTUnwrap(VolumeArgs.format(Levels(ring: 70, call: 100, media: 60)))
        let sig = RemoteSigner.sign(key: key, id: "5c1d2e3f-4a5b-4c6d-8e7f-a0b1c2d3e4f5", elderId: "demo",
                                    kind: RemoteKind.setVolume.rawValue, target: "", label: "", args: args,
                                    issuedAt: 1_765_200_000_000)
        XCTAssertEqual(sig, "PMzQ37GYiA6KFnnN4k65SXV8o2RJUmdah6Du5q9gcKY=")
        // Sorted keys (RemoteRules.argsJSON) would sign another text, which the phone rejects.
        XCTAssertNotEqual(RemoteRules.argsJSON(["ring": 70, "call": 100, "media": 60]), args)
        XCTAssertEqual(RemoteKind.setVolume.title, "Volumen")
        XCTAssertEqual(RemoteKind(rawValue: "set_volume"), .setVolume)
    }

    /// A cloud without migration 013 refuses set_volume with a CHECK error (HTTP 400, code 23514).
    func testCloudWithoutTheVolumeKindAsksForAnUpdate() {
        let body = Data("{\"code\":\"23514\",\"message\":\"new row violates check constraint\"}".utf8)
        let result = RemoteAPI.check(RemoteAPI.Response(data: body, status: 400, error: nil))
        XCTAssertEqual(result.map { _ in true }, .failure(.bad(RemoteAPI.needsCloudUpdate)))
        XCTAssertEqual(RemoteAPIError.bad(RemoteAPI.needsCloudUpdate).message,
                       "La nube de la familia aún no tiene esta función. Hay que actualizarla.")
        let other = RemoteAPI.check(RemoteAPI.Response(data: Data("{}".utf8), status: 400, error: nil))
        XCTAssertEqual(other.map { _ in true }, .failure(.http(400, "")))
    }

    // MARK: the card

    private let now = Date(timeIntervalSince1970: 1_800_000_000)
    private let args70 = "{\"ring\":70,\"call\":100,\"media\":60}"
    private let args50 = "{\"ring\":50,\"call\":100,\"media\":40}"

    private func look(_ state: VolumeCardState, cloud: Bool = true, paired: Bool = true) -> VolumeCardLook {
        state.look(cloud: cloud, paired: paired, now: now, relative: { _ in "hace 5 minutos" })
    }

    func testCardBeforeTheFirstReadIsChecking() {
        let l = look(VolumeCardState())
        XCTAssertNil(l.shown)
        XCTAssertFalse(l.canEdit)
        XCTAssertFalse(l.canSend)
        XCTAssertEqual(l.detail, "Comprobando…")
        XCTAssertNil(l.lastPut)
    }

    func testCardNeverChangedIsAllAtMax() {
        let l = look(VolumeCardState(rows: []))
        XCTAssertEqual(l.shown, VolumeArgs.defaultLevels)
        XCTAssertEqual(l.lastPut, "Último volumen puesto: todo al máximo (nunca se ha cambiado).")
        XCTAssertEqual(l.sendLabel, "Poner este volumen")
        XCTAssertFalse(l.canMax)
        XCTAssertNil(l.pill)
    }

    func testCardShowsTheLastLevelPutAndCanPutItAgain() {
        let done = VolumeOrder(id: "a", status: "done", args: args70, createdAt: now - 600, updatedAt: now - 300)
        let l = look(VolumeCardState(rows: [done]))
        XCTAssertEqual(l.shown, Levels(ring: 70, call: 100, media: 60))
        XCTAssertEqual(l.lastPut, "Último volumen puesto: timbre 70 %, llamadas 100 %, radio y voz 60 % (hace 5 minutos).")
        XCTAssertEqual(l.sendLabel, "Volver a poner este volumen")
        XCTAssertTrue(l.canSend)
        XCTAssertTrue(l.canMax)
        XCTAssertNil(l.pill, "not followed here: no «Hecho»")
    }

    func testDraftIsUnsentUntilItMatchesThePhoneAgain() {
        let state = VolumeCardState(rows: []).stepping(.ring, by: -1)
        XCTAssertEqual(state.draft, Levels(ring: 90, call: 100, media: 100))
        let l = look(state)
        XCTAssertEqual(l.pill, .draft)
        XCTAssertEqual(l.pill?.text, "Sin enviar")
        XCTAssertTrue(l.canDiscard)
        XCTAssertNotNil(l.draftLine)
        XCTAssertNil(state.stepping(.ring, by: 1).draft, "back to what the phone has")
        XCTAssertNil(state.discarding().draft)
        XCTAssertNil(state.choosing(VolumeArgs.defaultLevels).draft)
    }

    func testFreshOrderSentHereIsOnItsWayThenLate() {
        let pending = VolumeOrder(id: "p", status: "pending", args: args50, createdAt: now - 10)
        var state = VolumeCardState(rows: [pending]).watching("p", now: now - 10)
        state.sentId = "p"
        XCTAssertTrue(state.isFollowing(now: now))
        var l = look(state)
        XCTAssertEqual(l.pill, .waiting)
        XCTAssertEqual(l.detail, "Lo recoge en menos de un minuto.")
        XCTAssertEqual(l.shown, Levels(ring: 50, call: 100, media: 40), "shows what it is getting")
        XCTAssertFalse(l.canSend, "the same levels are not sent twice")
        state.watchUntil = now - 1
        XCTAssertFalse(state.isFollowing(now: now))
        l = look(state)
        XCTAssertEqual(l.pill?.text, "Aún sin recoger")
        XCTAssertEqual(l.detail, "Su móvil aún no lo ha recogido. Se pondrá en cuanto tenga internet.")
    }

    func testOrderOlderThanTwoDaysIsExpiredAndCanBeSentAgain() {
        let old = VolumeOrder(id: "p", status: "pending", args: args50, createdAt: now - 49 * 3600)
        let l = look(VolumeCardState(rows: [old]))
        XCTAssertEqual(l.pill?.text, "Caducado")
        XCTAssertEqual(l.sendLabel, "Enviar otra vez")
        XCTAssertTrue(l.canSend)
    }

    func testAnsweredOrderShowsThePhoneTextForTenMinutes() {
        let done = VolumeOrder(id: "p", status: "done", args: args50,
                               result: "Volumen puesto: timbre 50 %, llamadas 100 %, radio y voz 40 %.",
                               createdAt: now - 60, updatedAt: now - 30)
        let state = VolumeCardState(rows: [done], watchedId: "p")
        XCTAssertEqual(look(state).pill?.text, "Hecho en su móvil")
        XCTAssertEqual(look(state).detail, done.result)
        let later = state.look(cloud: true, paired: true, now: now + 11 * 60, relative: { _ in "" })
        XCTAssertNil(later.pill)
        XCTAssertNil(later.detail)
    }

    func testOldPhoneAppIsAskedToUpdate() {
        let refused = VolumeOrder(id: "p", status: "rejected", args: args50,
                                  result: "Orden desconocida: este móvil no sabe hacer eso.", createdAt: now - 60)
        let l = look(VolumeCardState(rows: [refused]))
        XCTAssertEqual(l.pill?.text, "No se pudo")
        XCTAssertEqual(l.detail, VolumeArgs.needsPhoneUpdate)
    }

    func testWithoutCloudOrPairingNothingCanBeSent() {
        let state = VolumeCardState(rows: [])
        XCTAssertFalse(look(state, cloud: false).canEdit)
        XCTAssertFalse(look(state, paired: false).canSend)
        XCTAssertFalse(look(state, paired: false).canMax)
    }

    func testReplacingAndCancellingKeepTheOrder() {
        let a = VolumeOrder(id: "a", status: "pending", args: args50)
        let b = VolumeOrder(id: "b", status: "done", args: args70)
        let state = VolumeCardState(rows: [a, b])
        XCTAssertEqual(state.replacing(a.with(status: "done")).rows?.map(\.status), ["done", "done"])
        XCTAssertEqual(state.replacing(VolumeOrder(id: "c", status: "pending", args: args50)).rows?.map(\.id), ["c", "a", "b"])
        XCTAssertEqual(state.cancelling(["a"]).rows?.map(\.status), ["cancelled", "done"])
    }
}
