import Foundation
#if canImport(FoundationNetworking)
import FoundationNetworking
#endif
#if canImport(CryptoKit)
import CryptoKit
#else
import Crypto
#endif

public struct ServerInfo: Decodable, Sendable {
    public var service: String
    public var apiVersion: Int
    public var minApiVersion: Int
    public var maxBatchBytes: Int
    public var maxChunkBytes: Int
}

public struct Paired: Decodable, Sendable {
    public var token: String
    public var familyId: String
    public var familyName: String
}

public struct ServerFamily: Decodable, Sendable {
    public var familyId: String
    public var name: String
    public var usedBytes: Int64
    public var quotaBytes: Int64
    public var historyId: String
}

public struct ServerDevice: Decodable, Sendable, Identifiable, Equatable {
    public var deviceId: String
    public var name: String
    public var revokedAt: Int64?
    public var current: Bool?
    public var id: String { deviceId }
}

public struct ServerInvite: Decodable, Sendable {
    public var code: String
    public var expiresAt: Int64
}

/// The HTTP API of server/openapi.yaml. `token` is sent only to `base` and is never logged.
public struct ServerAPI: Sendable {
    static let apiVersion = 1
    let base: URL
    let http: any HTTPClient
    let token: String?

    public init(base: URL, http: any HTTPClient, token: String? = nil) {
        self.base = base
        self.http = http
        self.token = token
    }

    func request(_ path: [String], method: String = "GET", query: [String: String] = [:], body: Data? = nil,
                 headers: [String: String] = [:]) -> URLRequest {
        var components = URLComponents(url: base, resolvingAgainstBaseURL: false)!
        // An identifier comes from other phones: it must not be able to name another path.
        let allowed = CharacterSet(charactersIn: "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_")
        components.percentEncodedPath = "/" + path.map {
            $0.addingPercentEncoding(withAllowedCharacters: allowed) ?? ""
        }.joined(separator: "/")
        if !query.isEmpty {
            components.queryItems = query.sorted { $0.key < $1.key }.map { URLQueryItem(name: $0.key, value: $0.value) }
        }
        var request = URLRequest(url: components.url!)
        request.httpMethod = method
        request.httpBody = body
        if let token { request.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization") }
        if body != nil { request.setValue("application/json; charset=utf-8", forHTTPHeaderField: "Content-Type") }
        for (name, value) in headers { request.setValue(value, forHTTPHeaderField: name) }
        return request
    }

    func failure(_ response: HTTPResponse, method: String) -> any Error {
        var error: String?
        if case .string(let text)? = response.json?["error"] { error = text }
        if error == "cursor_reset" { return CursorReset() }
        let problem: Problem = switch error {
        case "unauthorized": .unauthorized
        case "invalid_invitation": .badCode
        case "bad_request": .badRequest
        case "rate_limited", "too_many_invitations", "too_many_uploads": .rateLimited
        case "family_exists": .familyExists
        case "device_exists": .deviceExists
        case "too_many_devices": .tooManyDevices
        case "quota_exceeded", "disk_full": .noSpace
        case "too_large": .tooLarge
        case "conflict": .conflict
        case "checksum_mismatch": .corrupt
        case "forbidden": .permissionDenied
        // HEAD answers carry no body.
        case nil:
            if response.status == 401 && method == "HEAD" {
                .unauthorized
            } else if response.status == 413 {
                .tooLarge
            } else if response.status >= 500 {
                .serverError
            } else {
                .notOurServer
            }
        default: .serverError
        }
        return SyncError(problem)
    }

    /// The body of a successful answer; anything else becomes the matching problem.
    func parse<T: Decodable>(_ type: T.Type, _ response: HTTPResponse, method: String = "GET") throws -> T {
        guard response.status == 200 || response.status == 201 else { throw failure(response, method: method) }
        guard let value = try? JSONDecoder().decode(type, from: response.body) else { throw SyncError(.notOurServer) }
        return value
    }

    func call<T: Decodable>(_ type: T.Type, _ request: URLRequest) async throws -> T {
        try parse(type, try await http.send(request), method: request.httpMethod ?? "GET")
    }

    /// Also what "Probar conexión" asks first: is this the right kind of server?
    @discardableResult
    public func info() async throws -> ServerInfo {
        let response = try await http.send(request(["v1", "info"]))
        if response.status == 404 { throw SyncError(.notOurServer) }
        let info = try parse(ServerInfo.self, response)
        if info.service != "carlostravels" { throw SyncError(.notOurServer) }
        if info.minApiVersion > Self.apiVersion { throw SyncError(.appTooOld) }
        return info
    }

    public func pair(code: String, deviceId: String, deviceName: String, family: Family?) async throws -> Paired {
        var body = ["code": code, "deviceId": deviceId, "deviceName": deviceName]
        if let family {
            body["familyId"] = family.id
            body["familyName"] = family.name
        }
        return try await call(Paired.self, request(["v1", "pair"], method: "POST", body: try JSONCoding.encode(body)))
    }

    public func family() async throws -> ServerFamily {
        try await call(ServerFamily.self, request(["v1", "family"]))
    }

    public func invite() async throws -> ServerInvite {
        try await call(ServerInvite.self, request(["v1", "invites"], method: "POST"))
    }

    public func devices() async throws -> [ServerDevice] {
        struct Devices: Decodable { let devices: [ServerDevice] }
        return try await call(Devices.self, request(["v1", "devices"])).devices
    }

    public func revoke(_ deviceId: String) async throws {
        let response = try await http.send(request(["v1", "devices", deviceId], method: "DELETE"))
        if response.status != 204 && response.status != 404 { throw failure(response, method: "DELETE") }
    }
}

/// The mailbox on the family's own server. `mayContinueOriginal` is asked before each piece of
/// an original, so that leaving wifi pauses it where it is.
public actor ServerTransport: SyncTransport {
    private static let digestHeader = "x-content-sha256"
    private let api: ServerAPI
    private let mayContinueOriginal: @Sendable () -> Bool
    private let chunkBytes: Int
    private let retryNanoseconds: UInt64
    private var cached: ServerInfo?

    public init(
        api: ServerAPI, mayContinueOriginal: @escaping @Sendable () -> Bool = { true },
        chunkBytes: Int = 8 * 1024 * 1024, retryNanoseconds: UInt64 = 1_000_000_000
    ) {
        self.api = api
        self.mayContinueOriginal = mayContinueOriginal
        self.chunkBytes = chunkBytes
        self.retryNanoseconds = retryNanoseconds
    }

    private func info() async throws -> ServerInfo {
        if let cached { return cached }
        let info = try await api.info()
        cached = info
        return info
    }

    public func maxBatchBytes() async throws -> Int { try await info().maxBatchBytes }
    public func history(known: String?) async throws -> String? { try await api.family().historyId }

    public func space() async throws -> Space? {
        let family = try await api.family()
        return Space(used: family.usedBytes, total: family.quotaBytes)
    }

    private struct StoredBatch: Decodable {
        let tripId: String
        let deviceId: String
        let seq: Int64
        let content: String?
        let sha256: String?
        var ref: BatchRef { BatchRef(tripId: tripId, deviceId: deviceId, seq: seq) }
    }

    public func pull(cursor: String) async throws -> Pull? {
        struct Changes: Decodable { let batches: [StoredBatch]; let cursor: String; let more: Bool }
        let page = try await api.call(
            Changes.self, api.request(["v1", "changes"], query: ["after": cursor, "limit": "200"]))
        let batches = try page.batches.map { batch -> (ref: BatchRef, content: Data) in
            let content = Data((batch.content ?? "").utf8)
            // Damaged on the way: better to ask again than to skip it for ever.
            if let digest = batch.sha256, !digest.isEmpty, digest != Digest256.hex(content) {
                throw SyncError(.corrupt)
            }
            return (batch.ref, content)
        }
        // A server that says "more" without moving would be asked for ever.
        return Pull(batches: batches, cursor: page.cursor, more: page.more && page.cursor != cursor)
    }

    public func trips() async throws -> [String] {
        struct Trips: Decodable { let trips: [String] }
        return try await api.call(Trips.self, api.request(["v1", "trips"])).trips
    }

    public func batches(tripId: String) async throws -> [BatchRef] {
        struct Batches: Decodable { let batches: [StoredBatch] }
        return try await api.call(Batches.self, api.request(["v1", "trips", tripId, "batches"])).batches.map(\.ref)
    }

    private func batchPath(_ ref: BatchRef) -> [String] {
        ["v1", "trips", ref.tripId, "batches", ref.deviceId, String(ref.seq)]
    }

    public func readBatch(_ ref: BatchRef) async throws -> Data {
        let response = try await api.http.send(api.request(batchPath(ref)))
        if response.status != 200 { throw api.failure(response, method: "GET") }
        return response.body
    }

    public func writeBatch(_ ref: BatchRef, content: Data) async throws {
        let response = try await api.http.send(api.request(batchPath(ref), method: "PUT", body: content))
        // 201 stored, 200 it was already there. Anything else is not a confirmation.
        if response.status != 200 && response.status != 201 { throw api.failure(response, method: "PUT") }
        if response.json?["created"] == nil { throw SyncError(.notOurServer) }
    }

    private func mediaPath(_ tripId: String, _ mediaId: String) -> [String] {
        ["v1", "trips", tripId, "media", mediaId]
    }

    private func originalPath(_ tripId: String, _ mediaId: String, _ ext: String) -> [String] {
        ["v1", "trips", tripId, "originals", mediaId, ext]
    }

    /// False for a 404 of ours, which only means that it is not there yet.
    private func stored(_ response: HTTPResponse, method: String) throws -> Bool {
        if response.status == 404 && (method == "HEAD" || response.json?["error"] != nil) { return false }
        if response.status != 200 { throw api.failure(response, method: method) }
        if response.headers[Self.digestHeader] == nil { throw SyncError(.notOurServer) }
        return true
    }

    private func exists(_ path: [String]) async throws -> Bool {
        try stored(try await api.http.send(api.request(path, method: "HEAD")), method: "HEAD")
    }

    public func hasMedia(tripId: String, mediaId: String) async throws -> Bool {
        try await exists(mediaPath(tripId, mediaId))
    }

    public func hasOriginal(tripId: String, mediaId: String, ext: String) async throws -> Bool {
        try await exists(originalPath(tripId, mediaId, ext))
    }

    private func download(_ path: [String], to target: URL) async throws -> Bool {
        let response = try await api.http.send(api.request(path), download: target, followRedirects: false)
        guard try stored(response, method: "GET") else { return false }
        if try Digest256.file(target, using: SHA256.self) != response.headers[Self.digestHeader] {
            throw SyncError(.corrupt)
        }
        return true
    }

    public func readMedia(tripId: String, mediaId: String, target: URL) async throws -> Bool {
        try await download(mediaPath(tripId, mediaId), to: target)
    }

    public func readOriginal(tripId: String, mediaId: String, ext: String, target: URL) async throws -> Bool {
        try await download(originalPath(tripId, mediaId, ext), to: target)
    }

    public func writeMedia(tripId: String, mediaId: String, source: URL) async throws {
        do {
            try await upload(tripId, "media", mediaId, "jpg", source) { true }
        } catch let error as SyncError where error.problem == .conflict {
            // Another copy of this picture is already there.
        }
    }

    public func writeOriginal(tripId: String, mediaId: String, ext: String, source: URL) async throws {
        try await upload(tripId, "originals", mediaId, ext, source, mayContinueOriginal)
    }

    private struct Upload: Decodable {
        var uploadId: String?
        var offset: Int64
        var size: Int64
        var complete: Bool
    }

    private struct Declaration: Encodable {
        let tripId, kind, mediaId, ext: String
        let size: Int64
        let sha256: String
    }

    /// Sends a file in pieces and returns only once the server says it has all of it with the
    /// right digest. Starting again continues where the server got to.
    private func upload(
        _ tripId: String, _ kind: String, _ mediaId: String, _ ext: String, _ source: URL,
        _ mayContinue: @Sendable () -> Bool
    ) async throws {
        let size = try fileSize(source)
        let declaration = try JSONCoding.encode(Declaration(
            tripId: tripId, kind: kind, mediaId: mediaId, ext: ext, size: size,
            sha256: try Digest256.file(source, using: SHA256.self)))
        let piece = max(1, min(chunkBytes, try await info().maxChunkBytes))
        var failures = 0
        var corrupt = 0
        while true {
            if !mayContinue() { throw SyncError(.waitingWifi) }
            var state = try await api.call(
                Upload.self, api.request(["v1", "uploads"], method: "POST", body: declaration))
            while !state.complete {
                if !mayContinue() { throw SyncError(.waitingWifi) }
                let offset = min(max(state.offset, 0), size)
                SentBytes.at?(offset)
                let length = Int(min(Int64(piece), size - offset))
                let body = length == 0 ? Data() : try slice(source, offset: offset, length: length)
                var request = api.request(
                    ["v1", "uploads", state.uploadId ?? ""], method: "PATCH", body: body,
                    headers: ["Upload-Offset": String(offset)])
                request.setValue("application/octet-stream", forHTTPHeaderField: "Content-Type")
                let response = try await api.http.send(request)
                var reason: String?
                if case .string(let text)? = response.json?["error"] { reason = text }
                var next: Upload?
                if response.status == 409 && reason == "wrong_offset" {
                    var moved = state
                    moved.offset = 0
                    if case .int(let value)? = response.json?["offset"] { moved.offset = value }
                    next = moved
                } else if (response.status == 404 && response.json != nil)
                    || (response.status == 409 && reason == "upload_busy") {
                    // Gone or busy: declare the file again.
                } else if response.status == 422 {
                    // Damaged on the way.
                    corrupt += 1
                } else {
                    next = try api.parse(Upload.self, response, method: "PATCH")
                }
                // Every answer must move forward; otherwise give up and let the next run resume.
                if next == nil || (next?.complete == false && (next?.offset ?? 0) <= offset) { failures += 1 }
                if failures > 5 { throw SyncError(.serverError) }
                if corrupt > 1 { throw SyncError(.corrupt) }
                guard let next else {
                    try await Task.sleep(nanoseconds: retryNanoseconds)
                    break
                }
                state = next
            }
            if state.complete { return }
        }
    }
}
