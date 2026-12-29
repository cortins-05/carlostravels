import Foundation

/// A batch file as listed by the mailbox.
public struct BatchRef: Sendable, Hashable {
    public var tripId: String
    public var deviceId: String
    public var seq: Int64

    public init(tripId: String, deviceId: String, seq: Int64) {
        self.tripId = tripId
        self.deviceId = deviceId
        self.seq = seq
    }

    public var name: String {
        let digits = String(seq)
        return "\(deviceId)-\(String(repeating: "0", count: max(0, 8 - digits.count)))\(digits).json"
    }
}

/// Why talking to the mailbox failed, in the terms a person can act on. The raw values are kept
/// on disk and are the names Android uses.
public enum Problem: String, Sendable, CaseIterable {
    case noInternet = "NO_INTERNET"
    case unreachable = "UNREACHABLE"
    case badAddress = "BAD_ADDRESS"
    case badCertificate = "BAD_CERTIFICATE"
    /// The answer was not the service's: typically a hotel wifi asking to sign in.
    case notOurServer = "NOT_OUR_SERVER"
    case serverError = "SERVER_ERROR"
    case rateLimited = "RATE_LIMITED"
    /// Originals paused because the phone left wifi.
    case waitingWifi = "WAITING_WIFI"
    /// Changes dated in the future are waiting: some phone's clock is wrong.
    case clock = "CLOCK"
    case appTooOld = "APP_TOO_OLD"
    case badCode = "BAD_CODE"
    case badRequest = "BAD_REQUEST"
    /// The code creates the family on the server, and this phone has none yet.
    case needsFamily = "NEEDS_FAMILY"
    case familyExists = "FAMILY_EXISTS"
    case deviceExists = "DEVICE_EXISTS"
    case tooManyDevices = "TOO_MANY_DEVICES"
    case unauthorized = "UNAUTHORIZED"
    case signInNeeded = "SIGN_IN_NEEDED"
    case permissionDenied = "PERMISSION_DENIED"
    case apiDisabled = "API_DISABLED"
    case googleSetup = "GOOGLE_SETUP"
    case googleUnavailable = "GOOGLE_UNAVAILABLE"
    case noSpace = "NO_SPACE"
    case tooLarge = "TOO_LARGE"
    case conflict = "CONFLICT"
    case corrupt = "CORRUPT"
    case phoneFull = "PHONE_FULL"
    case unknown = "UNKNOWN"

    /// Trying again later, without anyone doing anything, can work.
    public var isTemporary: Bool {
        switch self {
        case .noInternet, .unreachable, .badAddress, .badCertificate, .notOurServer, .serverError,
             .rateLimited, .waitingWifi, .clock, .unknown: true
        default: false
        }
    }
}

public struct SyncError: Error, Equatable {
    public var problem: Problem
    public init(_ problem: Problem) { self.problem = problem }
}

/// The mailbox no longer knows the cursor: read everything and upload everything again.
public struct CursorReset: Error { public init() {} }

/// Batches that arrived after a cursor, each with its exact bytes.
public struct Pull: Sendable {
    public var batches: [(ref: BatchRef, content: Data)]
    public var cursor: String
    public var more: Bool

    public init(batches: [(ref: BatchRef, content: Data)], cursor: String, more: Bool) {
        self.batches = batches
        self.cursor = cursor
        self.more = more
    }
}

/// How much of the destination is used; `total` is nil when it has no limit of its own.
public struct Space: Sendable, Equatable {
    public var used: Int64
    public var total: Int64?

    public init(used: Int64, total: Int64?) {
        self.used = used
        self.total = total
    }
}

/// The mailbox shared by all phones: Google Drive or the family's own server.
public protocol SyncTransport: Sendable {
    /// The largest batch the mailbox takes, in bytes.
    func maxBatchBytes() async throws -> Int
    /// Identity of what the mailbox holds; it changes when what was uploaded may be gone. `known`
    /// is the value seen last. Nil when the mailbox cannot tell.
    func history(known: String?) async throws -> String?
    /// Incremental read in arrival order, or nil when the mailbox can only list.
    func pull(cursor: String) async throws -> Pull?
    func space() async throws -> Space?
    func trips() async throws -> [String]
    func batches(tripId: String) async throws -> [BatchRef]
    func readBatch(_ ref: BatchRef) async throws -> Data
    /// Batches are immutable: a device never writes the same ref twice.
    func writeBatch(_ ref: BatchRef, content: Data) async throws
    func hasMedia(tripId: String, mediaId: String) async throws -> Bool
    func writeMedia(tripId: String, mediaId: String, source: URL) async throws
    /// False when the file is not in the mailbox yet.
    func readMedia(tripId: String, mediaId: String, target: URL) async throws -> Bool
    func hasOriginal(tripId: String, mediaId: String, ext: String) async throws -> Bool
    func writeOriginal(tripId: String, mediaId: String, ext: String, source: URL) async throws
    /// False when the original has not been uploaded yet.
    func readOriginal(tripId: String, mediaId: String, ext: String, target: URL) async throws -> Bool
}

extension SyncTransport {
    public func maxBatchBytes() async throws -> Int { 4 * 1024 * 1024 }
    public func history(known: String?) async throws -> String? { nil }
    public func pull(cursor: String) async throws -> Pull? { nil }
    public func space() async throws -> Space? { nil }
    public func hasOriginal(tripId: String, mediaId: String, ext: String) async throws -> Bool { false }
    public func writeOriginal(tripId: String, mediaId: String, ext: String, source: URL) async throws {
        // Never pretends to have kept a file.
        throw SyncError(.unknown)
    }
    public func readOriginal(tripId: String, mediaId: String, ext: String, target: URL) async throws -> Bool { false }
}

public actor InMemoryTransport: SyncTransport {
    private var files: [String: [BatchRef: Data]] = [:]
    private var media: [String: Data] = [:]
    private var originals: [String: Data] = [:]

    public init() {}

    public func trips() -> [String] { files.keys.sorted() }

    public func batches(tripId: String) -> [BatchRef] {
        (files[tripId] ?? [:]).keys.sorted { $0.name < $1.name }
    }

    public func readBatch(_ ref: BatchRef) throws -> Data {
        guard let data = files[ref.tripId]?[ref] else { throw SyncError(.serverError) }
        return data
    }

    public func writeBatch(_ ref: BatchRef, content: Data) throws {
        guard files[ref.tripId]?[ref] == nil else { throw SyncError(.conflict) }
        files[ref.tripId, default: [:]][ref] = content
    }

    public func hasMedia(tripId: String, mediaId: String) -> Bool { media["\(tripId)/\(mediaId)"] != nil }

    public func writeMedia(tripId: String, mediaId: String, source: URL) throws {
        media["\(tripId)/\(mediaId)"] = try Data(contentsOf: source)
    }

    public func readMedia(tripId: String, mediaId: String, target: URL) throws -> Bool {
        guard let data = media["\(tripId)/\(mediaId)"] else { return false }
        try data.write(to: target)
        return true
    }

    public func hasOriginal(tripId: String, mediaId: String, ext: String) -> Bool {
        originals["\(tripId)/\(mediaId)"] != nil
    }

    public func writeOriginal(tripId: String, mediaId: String, ext: String, source: URL) throws {
        originals["\(tripId)/\(mediaId)"] = try Data(contentsOf: source)
    }

    public func readOriginal(tripId: String, mediaId: String, ext: String, target: URL) throws -> Bool {
        guard let data = originals["\(tripId)/\(mediaId)"] else { return false }
        try data.write(to: target)
        return true
    }
}
