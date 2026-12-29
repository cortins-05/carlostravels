import Foundation
#if canImport(FoundationNetworking)
import FoundationNetworking
#endif
#if canImport(CryptoKit)
import CryptoKit
#else
import Crypto
#endif

public struct HTTPResponse: Sendable {
    public var status: Int
    /// Names in lowercase.
    public var headers: [String: String]
    public var body: Data

    public init(status: Int, headers: [String: String] = [:], body: Data = Data()) {
        self.status = status
        self.headers = headers
        self.body = body
    }

    var json: [String: JSONValue]? { try? JSONDecoder().decode([String: JSONValue].self, from: body) }
}

/// What both transports use to reach the network.
public protocol HTTPClient: Sendable {
    /// With `download`, the body of a 200 goes to that file. Redirects are only followed when
    /// asked, to HTTPS, and without the credentials when the host changes.
    func send(_ request: URLRequest, download: URL?, followRedirects: Bool) async throws -> HTTPResponse
}

extension HTTPClient {
    func send(_ request: URLRequest) async throws -> HTTPResponse {
        try await send(request, download: nil, followRedirects: false)
    }
}

/// Certificates are checked by the system, as always: there is no way to turn that off. No call
/// has a total limit, only a limit on silence, so a slow roaming connection still finishes.
public final class URLSessionHTTP: NSObject, HTTPClient, URLSessionTaskDelegate, @unchecked Sendable {
    private let lock = NSLock()
    /// Tasks that may be redirected.
    private var following: Set<Int> = []
    private var session: URLSession!

    public override init() {
        super.init()
        let configuration = URLSessionConfiguration.ephemeral
        configuration.timeoutIntervalForRequest = 60
        configuration.urlCache = nil
        session = URLSession(configuration: configuration, delegate: self, delegateQueue: nil)
    }

    private final class Running: @unchecked Sendable {
        let lock = NSLock()
        var task: URLSessionTask?
        var cancelled = false

        func start(_ task: URLSessionTask) {
            lock.lock()
            self.task = task
            let cancel = cancelled
            lock.unlock()
            task.resume()
            if cancel { task.cancel() }
        }

        func cancel() {
            lock.lock()
            cancelled = true
            let task = self.task
            lock.unlock()
            task?.cancel()
        }
    }

    public func send(_ request: URLRequest, download: URL?, followRedirects: Bool) async throws -> HTTPResponse {
        let running = Running()
        return try await withTaskCancellationHandler {
            try await withCheckedThrowingContinuation { continuation in
                let finish: @Sendable (Data?, URL?, URLResponse?, (any Error)?) -> Void = { data, file, response, error in
                    if let error {
                        continuation.resume(throwing: Self.problem(of: error))
                        return
                    }
                    guard let response = response as? HTTPURLResponse else {
                        continuation.resume(throwing: SyncError(.unreachable))
                        return
                    }
                    var headers: [String: String] = [:]
                    for (name, value) in response.allHeaderFields {
                        headers["\(name)".lowercased()] = "\(value)"
                    }
                    var body = data ?? Data()
                    if let download, let file {
                        do {
                            if response.statusCode == 200 {
                                try? FileManager.default.removeItem(at: download)
                                try FileManager.default.moveItem(at: file, to: download)
                            } else {
                                body = (try? Data(contentsOf: file)) ?? Data()
                            }
                        } catch {
                            continuation.resume(throwing: SyncError(.phoneFull))
                            return
                        }
                    }
                    continuation.resume(returning: HTTPResponse(
                        status: response.statusCode, headers: headers, body: body))
                }
                let task: URLSessionTask = if download == nil {
                    session.dataTask(with: request) { finish($0, nil, $1, $2) }
                } else {
                    // The temporary file only lives until this closure returns.
                    session.downloadTask(with: request) { finish(nil, $0, $1, $2) }
                }
                if followRedirects { mark(task.taskIdentifier, true) }
                running.start(task)
            }
        } onCancel: {
            running.cancel()
        }
    }

    private func mark(_ task: Int, _ follows: Bool) {
        lock.lock()
        defer { lock.unlock() }
        if follows { following.insert(task) } else { following.remove(task) }
    }

    private func follows(_ task: Int) -> Bool {
        lock.lock()
        defer { lock.unlock() }
        return following.contains(task)
    }

    public func urlSession(
        _ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse,
        newRequest request: URLRequest, completionHandler: @escaping @Sendable (URLRequest?) -> Void
    ) {
        // A redirect from a mailbox is never right: it is a captive portal or a wrong address.
        // Only a download from Google may be sent elsewhere.
        guard follows(task.taskIdentifier), request.url?.scheme == "https" else { return completionHandler(nil) }
        var next = request
        if next.url?.host != task.originalRequest?.url?.host { next.setValue(nil, forHTTPHeaderField: "Authorization") }
        completionHandler(next)
    }

    static func problem(of error: any Error) -> any Error {
        guard let error = error as? URLError else { return SyncError(.unreachable) }
        switch error.code {
        case .cancelled: return CancellationError()
        case .notConnectedToInternet: return SyncError(.noInternet)
        case .cannotFindHost, .dnsLookupFailed: return SyncError(.badAddress)
        case .serverCertificateUntrusted, .serverCertificateHasBadDate, .serverCertificateHasUnknownRoot,
             .serverCertificateNotYetValid, .clientCertificateRejected:
            return SyncError(.badCertificate)
        case .cannotWriteToFile, .cannotCreateFile: return SyncError(.phoneFull)
        default: return SyncError(.unreachable)
        }
    }
}

// MARK: Digests

enum Digest256 {
    static func hex(_ data: Data) -> String { hex(SHA256.hash(data: data)) }

    static func hex(_ bytes: some Sequence<UInt8>) -> String {
        bytes.map { String($0 >> 4, radix: 16) + String($0 & 0xF, radix: 16) }.joined()
    }

    /// Reads the file a piece at a time.
    static func file<H: HashFunction>(_ url: URL, using: H.Type) throws -> String {
        let handle = try FileHandle(forReadingFrom: url)
        defer { try? handle.close() }
        var hasher = H()
        while let piece = try handle.read(upToCount: 256 * 1024), !piece.isEmpty {
            hasher.update(data: piece)
        }
        return hex(hasher.finalize())
    }
}

public func fileSize(_ url: URL) throws -> Int64 {
    let attributes = try FileManager.default.attributesOfItem(atPath: url.path)
    return (attributes[.size] as? NSNumber)?.int64Value ?? 0
}

func slice(_ url: URL, offset: Int64, length: Int) throws -> Data {
    let handle = try FileHandle(forReadingFrom: url)
    defer { try? handle.close() }
    try handle.seek(toOffset: UInt64(offset))
    guard let data = try handle.read(upToCount: length), data.count == length else { throw SyncError(.unknown) }
    return data
}
