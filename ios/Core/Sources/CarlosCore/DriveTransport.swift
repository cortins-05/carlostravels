import Foundation
#if canImport(FoundationNetworking)
import FoundationNetworking
#endif
#if canImport(CryptoKit)
import CryptoKit
#else
import Crypto
#endif

/// Short lived access tokens for the family's Google account.
public protocol TokenProvider: Sendable {
    /// Throws `signInNeeded` when a person has to agree first.
    func token() async throws -> String
    /// Forgets a token that the API no longer accepts.
    func invalidate(_ token: String) async
}

struct DriveFile: Decodable, Sendable {
    var id: String
    var name: String?
    var size: String?
    var md5Checksum: String?
    var createdTime: String?
    var appProperties: [String: String]?
    var description: String?
    var trashed: Bool?

    subscript(_ key: String) -> String? { appProperties?[key] }
}

/// Drive API v3 over REST, with the retries its documentation asks for.
public struct DriveAPI: Sendable {
    static let fields = "id,name,size,md5Checksum,createdTime,appProperties"
    let http: any HTTPClient
    let tokens: any TokenProvider
    let base: URL
    let backoffNanoseconds: UInt64

    public init(
        http: any HTTPClient, tokens: any TokenProvider, base: URL = URL(string: "https://www.googleapis.com/")!,
        backoffNanoseconds: UInt64 = 1_000_000_000
    ) {
        self.http = http
        self.tokens = tokens
        self.base = base
        self.backoffNanoseconds = backoffNanoseconds
    }

    func url(_ path: String, _ query: [(String, String)] = []) -> URL {
        var components = URLComponents(url: base, resolvingAgainstBaseURL: false)!
        components.path = "/" + path
        if !query.isEmpty { components.queryItems = query.map { URLQueryItem(name: $0.0, value: $0.1) } }
        return components.url!
    }

    func request(_ url: URL, method: String = "GET", body: Data? = nil, type: String? = nil,
                 headers: [String: String] = [:]) -> URLRequest {
        var request = URLRequest(url: url)
        request.httpMethod = method
        request.httpBody = body
        if let type { request.setValue(type, forHTTPHeaderField: "Content-Type") }
        for (name, value) in headers { request.setValue(value, forHTTPHeaderField: name) }
        return request
    }

    /// Sends a request with a token. An expired token is renewed once; rate limits and server
    /// errors are retried with growing pauses. `accept` lists the statuses the caller understands.
    func send(_ request: URLRequest, accept: Set<Int> = [200, 201], download: URL? = nil,
              isDownload: Bool = false) async throws -> HTTPResponse {
        var renewed = false
        var attempt = 0
        while true {
            let token = try await tokens.token()
            var authorised = request
            authorised.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization")
            // Only a download may be sent elsewhere.
            let response = try await http.send(
                authorised, download: download, followRedirects: download != nil || isDownload)
            if accept.contains(response.status) { return response }
            let failure = Self.failure(response)
            if failure.expired && !renewed {
                renewed = true
                await tokens.invalidate(token)
                continue
            }
            attempt += 1
            if !failure.retry || attempt > 5 { throw SyncError(failure.problem) }
            let jitter = UInt64.random(in: 0...backoffNanoseconds)
            try await Task.sleep(nanoseconds: backoffNanoseconds << UInt64(attempt - 1) + jitter)
        }
    }

    private static func failure(_ response: HTTPResponse) -> (problem: Problem, retry: Bool, expired: Bool) {
        var error: [String: JSONValue]?
        if case .object(let value)? = response.json?["error"] { error = value }
        var reason: String?
        if case .array(let errors)? = error?["errors"], case .object(let first)? = errors.first,
           case .string(let text)? = first["reason"] {
            reason = text
        }
        var message = ""
        if case .string(let text)? = error?["message"] { message = text }
        let code = response.status
        if code >= 500 { return (.serverError, true, false) }
        if code == 429 { return (.rateLimited, true, false) }
        // Not Google's answer at all.
        if error == nil { return (.notOurServer, false, false) }
        if code == 401 { return (.signInNeeded, false, true) }
        if reason == "userRateLimitExceeded" || reason == "rateLimitExceeded" { return (.rateLimited, true, false) }
        if reason == "dailyLimitExceeded" { return (.rateLimited, false, false) }
        if reason == "storageQuotaExceeded" { return (.noSpace, false, false) }
        if reason == "accessNotConfigured" || message.contains("has not been used") || message.contains("is disabled") {
            return (.apiDisabled, false, false)
        }
        return (code == 403 ? .permissionDenied : .serverError, false, false)
    }

    func parse<T: Decodable>(_ type: T.Type, _ response: HTTPResponse) throws -> T {
        guard let value = try? JSONDecoder().decode(type, from: response.body) else { throw SyncError(.notOurServer) }
        return value
    }

    /// Every page of the files matching the query.
    func list(_ query: String) async throws -> [DriveFile] {
        struct FileList: Decodable { let nextPageToken: String?; let files: [DriveFile]? }
        var files: [DriveFile] = []
        var page: String?
        repeat {
            var parameters = [
                ("q", query), ("spaces", "drive"), ("pageSize", "1000"),
                ("fields", "nextPageToken,files(\(Self.fields),description)"),
            ]
            if let page { parameters.append(("pageToken", page)) }
            let result = try parse(FileList.self, try await send(request(url("drive/v3/files", parameters))))
            files += result.files ?? []
            page = result.nextPageToken
        } while page != nil
        return files
    }

    /// Nil when there is no such file.
    func file(_ id: String) async throws -> DriveFile? {
        let response = try await send(
            request(url("drive/v3/files/\(id)", [("fields", "\(Self.fields),trashed")])), accept: [200, 404])
        return response.status == 404 ? nil : try parse(DriveFile.self, response)
    }

    /// The account the token belongs to, to check that every phone uses the family's one.
    public func account() async throws -> DriveAccount {
        struct About: Decodable {
            struct User: Decodable {
                let permissionId: String?
                let emailAddress: String?
            }
            let user: User?
        }
        let response = try await send(request(url("drive/v3/about", [("fields", "user(permissionId,emailAddress)")])))
        let user = try parse(About.self, response).user
        return DriveAccount(id: user?.permissionId, email: user?.emailAddress)
    }
}

/// Who a Google sign-in belongs to.
public struct DriveAccount: Sendable, Equatable {
    public var id: String?
    public var email: String?

    public init(id: String? = nil, email: String? = nil) {
        self.id = id
        self.email = email
    }

    /// By the identifier when both have one, else by the address. With nothing known before,
    /// any account will do; with nothing to compare, none does.
    public func isSame(as known: DriveAccount) -> Bool {
        if let id, let other = known.id { return id == other }
        guard let other = known.email else { return known.id == nil }
        return email?.caseInsensitiveCompare(other) == .orderedSame
    }
}

/// Where an unfinished resumable upload is remembered, so that a restart continues it.
public protocol UploadSessions: Sendable {
    func load(_ key: String) async throws -> String?
    func save(_ key: String, _ value: String) async throws
}

/// The mailbox in the family's Google Drive, with the drive.file permission only. Files are found
/// by their appProperties, never by name or folder: Drive allows repeated names, and two phones
/// can create the same folder at once. The layout is the one in docs/arquitectura.md.
///
/// One instance serves one synchronisation: the listing is read once.
public actor DriveTransport: SyncTransport {
    private static let folderType = "application/vnd.google-apps.folder"
    private let api: DriveAPI
    private let family: Family
    private let sessions: any UploadSessions
    private let mayContinueOriginal: @Sendable () -> Bool
    private let chunkBytes: Int
    private var cached: [DriveFile]?

    public init(
        api: DriveAPI, family: Family, sessions: any UploadSessions,
        mayContinueOriginal: @escaping @Sendable () -> Bool = { true }, chunkBytes: Int = 8 * 1024 * 1024
    ) {
        self.api = api
        self.family = family
        self.sessions = sessions
        self.mayContinueOriginal = mayContinueOriginal
        self.chunkBytes = chunkBytes
    }

    private static func has(_ key: String, _ value: String) -> String {
        func quoted(_ text: String) -> String {
            "'" + text.replacingOccurrences(of: "\\", with: "\\\\").replacingOccurrences(of: "'", with: "\\'") + "'"
        }
        return "appProperties has { key=\(quoted(key)) and value=\(quoted(value)) }"
    }

    private var ownQuery: String {
        "trashed = false and \(Self.has("app", "carlostravels")) and \(Self.has("familyId", family.id))"
    }

    private func index() async throws -> [DriveFile] {
        if let cached { return cached }
        let files = try await api.list(ownQuery)
        cached = files
        return files
    }

    private func remember(_ files: [DriveFile]) async throws {
        var all = try await index()
        var known = Set(all.map(\.id))
        for file in files where known.insert(file.id).inserted { all.append(file) }
        cached = all
    }

    /// The oldest of the files with these properties, so that every phone picks the same one.
    private func find(_ properties: [(String, String)]) async throws -> DriveFile? {
        try await index()
            .filter { file in properties.allSatisfy { file[$0.0] == $0.1 } }
            .min { ($0.createdTime ?? "", $0.id) < ($1.createdTime ?? "", $1.id) }
    }

    public func space() async throws -> Space? {
        Space(used: try await index().reduce(0) { $0 + (Int64($1.size ?? "") ?? 0) }, total: nil)
    }

    /// The root folder stands for what was uploaded: if a person deletes it, it all goes again.
    public func history(known: String?) async throws -> String? {
        if let known, try await api.file(known)?.trashed == false { return known }
        return try await folder("root", "CarlosTravels", parent: nil)
    }

    public func trips() async throws -> [String] {
        Set(try await index().filter { $0["kind"] == "batch" }.compactMap { $0["tripId"] }).sorted()
    }

    public func batches(tripId: String) async throws -> [BatchRef] {
        let refs = try await index().filter { $0["kind"] == "batch" && $0["tripId"] == tripId }
            .compactMap { file -> BatchRef? in
                guard let device = file["deviceId"], let seq = file["seq"].flatMap({ Int64($0) }) else { return nil }
                return BatchRef(tripId: tripId, deviceId: device, seq: seq)
            }
        return Set(refs).sorted { $0.name < $1.name }
    }

    private func batch(_ ref: BatchRef) async throws -> DriveFile? {
        try await find([("kind", "batch"), ("tripId", ref.tripId), ("deviceId", ref.deviceId), ("seq", String(ref.seq))])
    }

    private func content(_ file: DriveFile) -> URLRequest {
        api.request(api.url("drive/v3/files/\(file.id)", [("alt", "media")]))
    }

    public func readBatch(_ ref: BatchRef) async throws -> Data {
        guard let file = try await batch(ref) else { throw SyncError(.serverError) }
        let response = try await api.send(content(file), isDownload: true)
        if let digest = file.md5Checksum, digest != Self.md5(response.body) { throw SyncError(.corrupt) }
        return response.body
    }

    public func writeBatch(_ ref: BatchRef, content: Data) async throws {
        let digest = Self.md5(content)
        if let existing = try await batch(ref) {
            // A retry of an upload whose answer was lost, or a number already used.
            if existing.md5Checksum == digest { return }
            throw SyncError(.conflict)
        }
        let metadata = try metadata(
            ref.name, parent: try await tripFolder(ref.tripId, "events"),
            [("kind", "batch"), ("tripId", ref.tripId), ("deviceId", ref.deviceId), ("seq", String(ref.seq))])
        let boundary = "carlos-" + newID()
        var body = Data()
        for part in [metadata, content] {
            body += Data("--\(boundary)\r\nContent-Type: application/json; charset=utf-8\r\n\r\n".utf8)
            body += part
            body += Data("\r\n".utf8)
        }
        body += Data("--\(boundary)--\r\n".utf8)
        let url = api.url("upload/drive/v3/files", [("uploadType", "multipart"), ("fields", DriveAPI.fields)])
        let response = try await api.send(api.request(
            url, method: "POST", body: body, type: "multipart/related; boundary=\(boundary)"))
        try await confirm(try api.parse(DriveFile.self, response), digest)
    }

    private func media(_ kind: String, _ tripId: String, _ mediaId: String) -> [(String, String)] {
        [("kind", kind), ("tripId", tripId), ("mediaId", mediaId)]
    }

    public func hasMedia(tripId: String, mediaId: String) async throws -> Bool {
        try await find(media("media", tripId, mediaId)) != nil
    }

    public func hasOriginal(tripId: String, mediaId: String, ext: String) async throws -> Bool {
        try await find(media("original", tripId, mediaId)) != nil
    }

    public func writeMedia(tripId: String, mediaId: String, source: URL) async throws {
        try await upload(
            source, "\(mediaId).jpg", "image/jpeg", parent: try await tripFolder(tripId, "media"),
            media("media", tripId, mediaId)) { true }
    }

    public func writeOriginal(tripId: String, mediaId: String, ext: String, source: URL) async throws {
        try await upload(
            source, "\(mediaId).\(ext)", "application/octet-stream",
            parent: try await tripFolder(tripId, "originals"), media("original", tripId, mediaId), mayContinueOriginal)
    }

    private func download(_ file: DriveFile?, to target: URL) async throws -> Bool {
        guard let file else { return false }
        let response = try await api.send(content(file), accept: [200, 404], download: target)
        if response.status == 404 { return false }
        if let digest = file.md5Checksum, try Digest256.file(target, using: Insecure.MD5.self) != digest {
            throw SyncError(.corrupt)
        }
        return true
    }

    public func readMedia(tripId: String, mediaId: String, target: URL) async throws -> Bool {
        try await download(try await find(media("media", tripId, mediaId)), to: target)
    }

    public func readOriginal(tripId: String, mediaId: String, ext: String, target: URL) async throws -> Bool {
        try await download(try await find(media("original", tripId, mediaId)), to: target)
    }

    /// A file only counts as uploaded when Drive reports the digest of what was sent.
    private func confirm(_ file: DriveFile, _ digest: String) async throws {
        if file.md5Checksum != digest {
            // Our own damaged upload: to the bin, so that it is not taken for the real one.
            _ = try await api.send(api.request(
                api.url("drive/v3/files/\(file.id)"), method: "PATCH", body: Data(#"{"trashed":true}"#.utf8),
                type: "application/json; charset=utf-8"))
            throw SyncError(.corrupt)
        }
        try await remember([file])
    }

    private enum Progress {
        case offset(Int64)
        case done(DriveFile)
        case expired
    }

    private func progress(_ response: HTTPResponse) throws -> Progress {
        switch response.status {
        case 200, 201: return .done(try api.parse(DriveFile.self, response))
        // 308 "resume incomplete": Range says how much arrived, and its absence means nothing.
        case 308:
            let last = response.headers["range"]?.split(separator: "-").last.flatMap { Int64($0) }
            return .offset(last.map { $0 + 1 } ?? 0)
        default: return .expired
        }
    }

    private func upload(
        _ source: URL, _ name: String, _ mime: String, parent: String, _ properties: [(String, String)],
        _ mayContinue: @Sendable () -> Bool
    ) async throws {
        let answers: Set<Int> = [200, 201, 308, 404, 410]
        let size = try fileSize(source)
        let digest = try Digest256.file(source, using: Insecure.MD5.self)
        // A session ends in the folder and account it was opened for: one deleted meanwhile, or
        // that of another account, must not receive the rest.
        let mark = "\(digest):\(parent)"
        let key = "driveUpload:" + properties.map(\.1).joined(separator: "/")
        var expired = 0
        while true {
            if !mayContinue() { throw SyncError(.waitingWifi) }
            var session: URL?
            let saved = try await sessions.load(key)?.split(separator: " ", maxSplits: 1).map(String.init)
            if let saved, saved.count == 2, saved[0] == mark { session = URL(string: saved[1]) }
            var state: Progress
            if let session {
                state = try progress(try await api.send(
                    api.request(session, method: "PUT", body: Data(), headers: ["Content-Range": "bytes */\(size)"]),
                    accept: answers))
            } else {
                let url = api.url("upload/drive/v3/files", [("uploadType", "resumable"), ("fields", DriveAPI.fields)])
                let response = try await api.send(api.request(
                    url, method: "POST", body: try metadata(name, parent: parent, properties),
                    type: "application/json; charset=utf-8",
                    headers: ["X-Upload-Content-Type": mime, "X-Upload-Content-Length": String(size)]))
                // The token travels to this address: it has to be the API itself.
                guard let location = response.headers["location"].flatMap({ URL(string: $0, relativeTo: url) }),
                      location.host == api.base.host, location.scheme == api.base.scheme
                else { throw SyncError(.notOurServer) }
                session = location.absoluteURL
                try await sessions.save(key, "\(mark) \(location.absoluteString)")
                state = .offset(0)
            }
            var stuck = 0
            while case .offset(let value) = state {
                if !mayContinue() { throw SyncError(.waitingWifi) }
                let offset = min(max(value, 0), size)
                SentBytes.at?(offset)
                let length = Int(min(Int64(chunkBytes), size - offset))
                if length == 0 {
                    state = .expired
                    break
                }
                state = try progress(try await api.send(
                    api.request(
                        session!, method: "PUT", body: try slice(source, offset: offset, length: length),
                        headers: ["Content-Range": "bytes \(offset)-\(offset + Int64(length) - 1)/\(size)"]),
                    accept: answers))
                if case .offset(let next) = state, next <= offset {
                    stuck += 1
                    if stuck > 3 { throw SyncError(.serverError) }
                }
            }
            try await sessions.save(key, "")
            if case .done(let file) = state {
                try await confirm(file, digest)
                return
            }
            expired += 1
            if expired > 2 { throw SyncError(.serverError) }
        }
    }

    private struct Metadata: Encodable {
        let name: String
        var mimeType: String?
        var parents: [String]?
        var description: String?
        let appProperties: [String: String]
    }

    private func properties(_ more: [(String, String)]) -> [String: String] {
        var result = ["app": "carlostravels", "familyId": family.id]
        for (key, value) in more { result[key] = value }
        return result
    }

    private func metadata(_ name: String, parent: String, _ more: [(String, String)]) throws -> Data {
        try JSONCoding.encode(Metadata(name: name, parents: [parent], appProperties: properties(more)))
    }

    private func tripFolder(_ tripId: String, _ leaf: String) async throws -> String {
        let root = try await folder("root", "CarlosTravels", parent: nil)
        let trips = try await folder("trips", "trips", parent: root)
        let trip = try await folder("trip", tripId, parent: trips, [("tripId", tripId)])
        return try await folder(leaf, leaf, parent: trip, [("tripId", tripId)])
    }

    private func folder(_ role: String, _ name: String, parent: String?,
                        _ more: [(String, String)] = []) async throws -> String {
        let wanted = [("kind", "folder"), ("folder", role)] + more
        if let found = try await find(wanted) { return found.id }
        // The family's name is too long for a property, and needed to recover it on a new phone.
        let body = try JSONCoding.encode(Metadata(
            name: name, mimeType: Self.folderType, parents: parent.map { [$0] },
            description: role == "root" ? family.name : nil, appProperties: properties(wanted)))
        let created = try api.parse(DriveFile.self, try await api.send(api.request(
            api.url("drive/v3/files", [("fields", DriveAPI.fields)]), method: "POST", body: body,
            type: "application/json; charset=utf-8")))
        // Another phone may have created it at the same moment: everyone keeps the oldest.
        let query = ([ownQuery] + wanted.map { Self.has($0.0, $0.1) }).joined(separator: " and ")
        try await remember(try await api.list(query) + [created])
        return try await find(wanted)?.id ?? created.id
    }

    private static func md5(_ data: Data) -> String { Digest256.hex(Insecure.MD5.hash(data: data)) }

    /// The families that already have something in this Drive, with their names.
    public static func families(_ api: DriveAPI) async throws -> [Family] {
        let query = "trashed = false and \(has("app", "carlostravels")) and \(has("folder", "root"))"
        var seen: Set<String> = []
        return try await api.list(query)
            .sorted { ($0.createdTime ?? "") < ($1.createdTime ?? "") }
            .compactMap { file in
                guard let id = file["familyId"], let name = file.description, seen.insert(id).inserted
                else { return nil }
                return Family(id: id, name: name)
            }
    }
}
