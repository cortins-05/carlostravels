import CarlosCore
import Foundation
#if canImport(FoundationNetworking)
import FoundationNetworking
#endif
#if canImport(CryptoKit)
import CryptoKit
#else
import Crypto
#endif

/// A stand-in for the part of Drive API v3 the app uses, with the same faults as the one of the
/// Android tests. It is not Google.
final class FakeDrive: HTTPClient, @unchecked Sendable {
    struct Item {
        var id: String
        var name: String
        var properties: [String: String]
        var description: String?
        var created: Int
        var content: Data
        var folder: Bool
        var parents: [String]
        var trashed = false
    }

    private struct Session {
        var metadata: [String: Any]
        var size: Int
        var data = Data()
    }

    private let lock = NSLock()
    var items: [String: Item] = [:]
    private var sessions: [String: Session] = [:]
    private var counter = 0
    var validTokens: Set<String> = ["token-1"]
    var email = "familia@example.org"
    var permissionId = "permission-family"
    /// Answers given, in order, instead of the next requests: status and reason.
    var failures: [(Int, String)] = []
    var full = false
    var apiDisabled = false
    var pageSize = 1000
    /// The connection drops after this many pieces of resumable uploads.
    var dropAfterPieces = Int.max
    var pieces = 0

    func forgetSessions() { sessions = [:] }

    func send(_ request: URLRequest, download: URL?, followRedirects: Bool) async throws -> HTTPResponse {
        let response = try lock.withLock { try answer(request) }
        if let download, response.status == 200 {
            try response.body.write(to: download)
            return HTTPResponse(status: 200, headers: response.headers)
        }
        return response
    }

    private func error(_ status: Int, _ reason: String) -> HTTPResponse {
        HTTPResponse(status: status, body: Data(
            #"{"error":{"code":\#(status),"message":"\#(reason)","errors":[{"reason":"\#(reason)"}]}}"#.utf8))
    }

    private func json(_ object: Any, headers: [String: String] = [:]) throws -> HTTPResponse {
        HTTPResponse(status: 200, headers: headers, body: try JSONSerialization.data(withJSONObject: object))
    }

    private static func md5(_ data: Data) -> String {
        Insecure.MD5.hash(data: data).map { String(format: "%02x", $0) }.joined()
    }

    private func describe(_ item: Item) -> [String: Any] {
        var result: [String: Any] = [
            "id": item.id, "name": item.name, "createdTime": String(format: "2026-10-09T00:00:%09d", item.created),
            "trashed": gone(item), "appProperties": item.properties,
        ]
        if let description = item.description { result["description"] = description }
        if !item.folder {
            result["size"] = String(item.content.count)
            result["md5Checksum"] = Self.md5(item.content)
        }
        return result
    }

    /// What is inside a folder in the bin is in the bin too.
    func gone(_ item: Item) -> Bool { item.trashed || item.parents.contains { items[$0].map(gone) == true } }

    private func create(_ metadata: [String: Any], _ content: Data) -> Item {
        counter += 1
        let properties = metadata["appProperties"] as? [String: String] ?? [:]
        // Drive's own limit for each property.
        precondition(properties.allSatisfy { $0.key.utf8.count + $0.value.utf8.count <= 124 })
        let parents = metadata["parents"] as? [String] ?? []
        precondition(parents.allSatisfy { items[$0] != nil })
        let item = Item(
            id: "file\(counter)", name: metadata["name"] as? String ?? "", properties: properties,
            description: metadata["description"] as? String, created: counter, content: content,
            folder: metadata["mimeType"] as? String == "application/vnd.google-apps.folder", parents: parents)
        items[item.id] = item
        return item
    }

    private func object(_ data: Data) throws -> [String: Any] {
        try JSONSerialization.jsonObject(with: data) as? [String: Any] ?? [:]
    }

    private func answer(_ request: URLRequest) throws -> HTTPResponse {
        let url = request.url!
        let path = url.path
        let query = Dictionary(
            (URLComponents(url: url, resolvingAgainstBaseURL: false)?.queryItems ?? [])
                .map { ($0.name, $0.value ?? "") }, uniquingKeysWith: { first, _ in first })
        let method = request.httpMethod ?? "GET"
        let body = request.httpBody ?? Data()
        let token = request.value(forHTTPHeaderField: "Authorization")?.replacingOccurrences(of: "Bearer ", with: "")
        if !validTokens.contains(token ?? "") { return error(401, "authError") }
        if !failures.isEmpty {
            let next = failures.removeFirst()
            return error(next.0, next.1)
        }
        if apiDisabled { return error(403, "accessNotConfigured") }
        if path == "/drive/v3/about" { return try json(["user": ["permissionId": permissionId, "emailAddress": email]]) }
        if path == "/drive/v3/files" && method == "GET" { return try list(query) }
        if path == "/drive/v3/files" { return try json(describe(create(try object(body), Data()))) }
        if path.hasPrefix("/drive/v3/files/") {
            guard var item = items[url.lastPathComponent] else { return error(404, "notFound") }
            if method == "PATCH" {
                item.trashed = try object(body)["trashed"] as? Bool == true
                items[item.id] = item
            }
            return query["alt"] == "media" ? HTTPResponse(status: 200, body: item.content) : try json(describe(item))
        }
        if path == "/upload/drive/v3/files" && query["uploadType"] == "multipart" {
            if full { return error(403, "storageQuotaExceeded") }
            return try multipart(request, body)
        }
        if path == "/upload/drive/v3/files" {
            if full { return error(403, "storageQuotaExceeded") }
            counter += 1
            let id = "s\(counter)"
            sessions[id] = Session(
                metadata: try object(body),
                size: Int(request.value(forHTTPHeaderField: "X-Upload-Content-Length") ?? "") ?? 0)
            return HTTPResponse(
                status: 200, headers: ["location": "\(url.scheme!)://\(url.host!)/session/\(id)"])
        }
        if path.hasPrefix("/session/") { return try piece(request, url.lastPathComponent, body) }
        return error(404, "notFound")
    }

    private func list(_ query: [String: String]) throws -> HTTPResponse {
        let parts = (query["q"] ?? "").components(separatedBy: "key='").dropFirst()
        let wanted = parts.map { part -> (String, String) in
            let key = part.components(separatedBy: "'")[0]
            let value = part.components(separatedBy: "value='")[1].components(separatedBy: "'")[0]
            return (key, value)
        }
        let found = items.values.filter { item in !gone(item) && wanted.allSatisfy { item.properties[$0.0] == $0.1 } }
            .sorted { $0.created < $1.created }
        let from = Int(query["pageToken"] ?? "") ?? 0
        let page = found.dropFirst(from).prefix(pageSize)
        var result: [String: Any] = ["files": page.map(describe)]
        if from + page.count < found.count { result["nextPageToken"] = String(from + page.count) }
        return try json(result)
    }

    private func multipart(_ request: URLRequest, _ body: Data) throws -> HTTPResponse {
        let type = request.value(forHTTPHeaderField: "Content-Type")!
        let boundary = Data("--\(type.components(separatedBy: "boundary=")[1])".utf8)
        var parts: [Data] = []
        var rest = body[...]
        while let range = rest.range(of: boundary) {
            let chunk = rest[rest.startIndex..<range.lowerBound]
            if let header = chunk.range(of: Data("\r\n\r\n".utf8)) {
                parts.append(Data(chunk[header.upperBound..<chunk.endIndex].dropLast(2)))
            }
            rest = rest[range.upperBound...]
        }
        precondition(parts.count == 2)
        return try json(describe(create(try object(parts[0]), parts[1])))
    }

    private func piece(_ request: URLRequest, _ id: String, _ body: Data) throws -> HTTPResponse {
        guard var session = sessions[id] else { return error(404, "notFound") }
        let range = request.value(forHTTPHeaderField: "Content-Range")!.replacingOccurrences(of: "bytes ", with: "")
        if !range.hasPrefix("*") {
            if pieces >= dropAfterPieces { throw SyncError(.unreachable) }
            pieces += 1
            if Int(range.components(separatedBy: "-")[0]) == session.data.count { session.data += body }
        }
        sessions[id] = session
        if session.data.count == session.size {
            sessions[id] = nil
            return try json(describe(create(session.metadata, session.data)))
        }
        return HTTPResponse(
            status: 308, headers: session.data.isEmpty ? [:] : ["range": "bytes=0-\(session.data.count - 1)"])
    }
}
