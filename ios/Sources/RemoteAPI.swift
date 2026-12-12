import Foundation

/// The family's Supabase (same URL and anon key as FamilyStore). FamilyStore keeps its HTTP
/// helpers to itself: this is a small client of our own for the remote-order tables
/// (docs/REMOTE_ORDERS.md).
struct RemoteCloud {
    let url: String
    let key: String

    init?(url: String, key: String) {
        guard !url.isEmpty, !key.isEmpty else { return nil }
        self.url = url
        self.key = key
    }
}

enum RemoteAPIError: Error, Equatable {
    case offline(String)
    case http(Int, String)
    case missingTable
    case bad(String)

    /// Friendly Spanish sentence for the family.
    var message: String {
        switch self {
        case .offline: return "No hay conexión con la nube. Prueba otra vez en un momento."
        case .http(401, _), .http(403, _): return "La nube no deja hacer esto (sin permiso)."
        case .http(let code, _): return "La nube respondió con un error (HTTP \(code))."
        case .missingTable: return "Falta la tabla en la nube: ejecuta las migraciones de backend/supabase/migrations."
        case .bad(let why): return why
        }
    }
}

enum RemoteAPI {
    private static let timeout: TimeInterval = 20
    static let needsCloudUpdate = "La nube de la familia aún no tiene esta función. Hay que actualizarla."

    // MARK: Tables

    static func apps(_ cloud: RemoteCloud, elderId: String) async -> Result<[RemoteApp], RemoteAPIError> {
        let path = "elder_apps?elder_id=eq.\(esc(elderId))&order=label.asc"
        return await rows(cloud, path).map { $0.map(RemoteApp.init(row:)).filter { !$0.itemId.isEmpty } }
    }

    static func commands(_ cloud: RemoteCloud, elderId: String) async -> Result<[RemoteCommand], RemoteAPIError> {
        let path = "elder_commands?elder_id=eq.\(esc(elderId))&order=created_at.desc&limit=10"
            + "&select=id,kind,target,label,status,result,created_at"
        return await rows(cloud, path).map { $0.map(RemoteCommand.init(row:)) }
    }

    static func insert(_ cloud: RemoteCloud, row: [String: Any]) async -> Result<Void, RemoteAPIError> {
        let r = await request(cloud, "POST", "rest/v1/elder_commands", json: row, prefer: "return=minimal")
        return check(r).map { _ in () }
    }

    /// Only while still pending. Ok(false): the phone had already picked it up.
    static func cancel(_ cloud: RemoteCloud, commandId: String) async -> Result<Bool, RemoteAPIError> {
        let path = "rest/v1/elder_commands?id=eq.\(esc(commandId))&status=eq.pending"
        let r = await request(cloud, "PATCH", path, json: ["status": "cancelled"], prefer: "return=representation")
        return check(r).map { !decodeRows($0).isEmpty }
    }

    // MARK: Volume orders (RemoteVolumeSection)

    private static let volumeRows = 5
    private static let volumeColumns = "id,status,args,result,created_at,updated_at"

    /// The newest set_volume orders of this grandparent, newest first. When none of them is done,
    /// the newest done one is appended too, so the card always knows the last level put.
    static func volumeOrders(_ cloud: RemoteCloud, elderId: String) async -> Result<[VolumeOrder], RemoteAPIError> {
        let base = "elder_commands?elder_id=eq.\(esc(elderId))&kind=eq.\(VolumeArgs.kind)"
        let orders: [VolumeOrder]
        switch await rows(cloud, base + "&order=created_at.desc&limit=\(volumeRows)&select=\(volumeColumns)") {
        case .success(let list): orders = list.map(VolumeOrder.init(row:))
        case .failure(let error): return .failure(error)
        }
        guard orders.count == volumeRows, !orders.contains(where: { $0.status == "done" }) else { return .success(orders) }
        // Without it the card would claim «nunca se ha cambiado»: a failure is reported as not checked.
        let last = await rows(cloud, base + "&status=eq.done&order=created_at.desc&limit=1&select=\(volumeColumns)")
        return last.map { orders + $0.map(VolumeOrder.init(row:)) }
    }

    /// One order by id (the volume card follows the one it sent). Ok(nil) when it is gone.
    static func volumeOrder(_ cloud: RemoteCloud, id: String) async -> Result<VolumeOrder?, RemoteAPIError> {
        await rows(cloud, "elder_commands?id=eq.\(esc(id))&select=\(volumeColumns)")
            .map { $0.first.map(VolumeOrder.init(row:)) }
    }

    // MARK: HTTP

    struct Response {
        let data: Data?
        let status: Int
        let error: String?
    }

    static func rows(_ cloud: RemoteCloud, _ path: String) async -> Result<[[String: Any]], RemoteAPIError> {
        check(await request(cloud, "GET", "rest/v1/\(path)", json: nil, prefer: nil)).map(decodeRows)
    }

    static func check(_ r: Response) -> Result<Data?, RemoteAPIError> {
        if let error = r.error { return .failure(.offline(error)) }
        if (200..<300).contains(r.status) { return .success(r.data) }
        let text = r.data.flatMap { String(data: $0, encoding: .utf8) } ?? ""
        if r.status == 404 || text.contains("PGRST205") || text.contains("42P01") { return .failure(.missingTable) }
        // CHECK of elder_commands.kind: the cloud does not know this order kind yet (docs/REMOTE_ORDERS.md §1).
        if r.status == 400 && (text.contains("\"23514\"") || text.contains("check constraint")) {
            return .failure(.bad(needsCloudUpdate))
        }
        return .failure(.http(r.status, ""))
    }

    static func decodeRows(_ data: Data?) -> [[String: Any]] {
        guard let data, let list = try? JSONSerialization.jsonObject(with: data) as? [[String: Any]] else { return [] }
        return list
    }

    static func request(_ cloud: RemoteCloud, _ method: String, _ path: String,
                        json: Any?, prefer: String?) async -> Response {
        guard let url = URL(string: "\(cloud.url)/\(path)") else {
            return Response(data: nil, status: 0, error: "dirección no válida")
        }
        var req = URLRequest(url: url, timeoutInterval: timeout)
        req.httpMethod = method
        req.setValue(cloud.key, forHTTPHeaderField: "apikey")
        req.setValue("Bearer \(cloud.key)", forHTTPHeaderField: "Authorization")
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        if let prefer { req.setValue(prefer, forHTTPHeaderField: "Prefer") }
        if let json { req.httpBody = try? JSONSerialization.data(withJSONObject: json) }
        do {
            let (data, resp) = try await URLSession.shared.data(for: req)
            return Response(data: data, status: (resp as? HTTPURLResponse)?.statusCode ?? 0, error: nil)
        } catch {
            return Response(data: nil, status: 0, error: error.localizedDescription)
        }
    }

    static func esc(_ value: String) -> String {
        value.addingPercentEncoding(withAllowedCharacters: .alphanumerics) ?? value
    }
}
