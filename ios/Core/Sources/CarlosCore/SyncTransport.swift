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

/// The mailbox shared by all phones. Google Drive will implement this. Originals are not part
/// of it yet: they stay on the phone that added the photo.
public protocol SyncTransport: Sendable {
    func trips() async throws -> [String]
    func batches(tripId: String) async throws -> [BatchRef]
    func readBatch(_ ref: BatchRef) async throws -> Data
    /// Batches are immutable: a device never writes the same ref twice.
    func writeBatch(_ ref: BatchRef, content: Data) async throws
    func hasMedia(tripId: String, mediaId: String) async throws -> Bool
    func writeMedia(tripId: String, mediaId: String, source: URL) async throws
    /// False when the file is not in the mailbox yet.
    func readMedia(tripId: String, mediaId: String, target: URL) async throws -> Bool
}

public actor InMemoryTransport: SyncTransport {
    public enum Failure: Error { case missing, alreadyWritten }

    private var files: [String: [BatchRef: Data]] = [:]
    private var media: [String: Data] = [:]

    public init() {}

    public func trips() -> [String] { files.keys.sorted() }

    public func batches(tripId: String) -> [BatchRef] {
        (files[tripId] ?? [:]).keys.sorted { $0.name < $1.name }
    }

    public func readBatch(_ ref: BatchRef) throws -> Data {
        guard let data = files[ref.tripId]?[ref] else { throw Failure.missing }
        return data
    }

    public func writeBatch(_ ref: BatchRef, content: Data) throws {
        guard files[ref.tripId]?[ref] == nil else { throw Failure.alreadyWritten }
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
}
