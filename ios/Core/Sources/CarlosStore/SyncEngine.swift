import CarlosCore
import Foundation

public struct SyncReport: Sendable, Equatable {
    public var sentEvents: Int
    public var receivedBatches: Int
    /// True when some batch was written by a newer version of the app.
    public var needsUpdate: Bool
}

public struct SyncEngine: Sendable {
    private let store: Store
    private let transport: any SyncTransport
    private let mediaURL: @Sendable (String) -> URL

    public init(store: Store, transport: any SyncTransport, mediaURL: @escaping @Sendable (String) -> URL) {
        self.store = store
        self.transport = transport
        self.mediaURL = mediaURL
    }

    public func sync() async throws -> SyncReport {
        let sent = try await push()
        var received = 0
        var needsUpdate = false
        for tripId in try await transport.trips() {
            for ref in try await transport.batches(tripId: tripId).sorted(by: { $0.name < $1.name }) {
                if ref.deviceId == store.deviceId { continue }
                let key = "applied:\(tripId)/\(ref.name)"
                if try store.meta(key) != nil { continue }
                switch EventCodec.decode(try await transport.readBatch(ref)) {
                case .ok(let batch):
                    // Events from the future keep the batch unmarked: it is read again later.
                    if try store.applyRemote(batch.events) == 0 {
                        try store.setMeta(key, "1")
                        received += 1
                    }
                case .needsUpdate:
                    // Left unmarked so that an updated app applies it later.
                    needsUpdate = true
                case .invalid:
                    break
                }
            }
        }
        try await downloadMissingMedia()
        return SyncReport(sentEvents: sent, receivedBatches: received, needsUpdate: needsUpdate)
    }

    private func push() async throws -> Int {
        var sent = 0
        for (tripId, events) in Dictionary(grouping: try store.outbox(), by: \.tripId) {
            // Media first: whoever reads the batch should find the files.
            for event in events {
                guard case .string(let mediaId)? = event.data["mediaId"] else { continue }
                let url = mediaURL(mediaId)
                if FileManager.default.fileExists(atPath: url.path),
                   try await !transport.hasMedia(tripId: tripId, mediaId: mediaId) {
                    try await transport.writeMedia(tripId: tripId, mediaId: mediaId, source: url)
                }
            }
            // The sequence number is taken before uploading, so a retry never reuses a name.
            let seq = (Int64(try store.meta("batchSeq") ?? "0") ?? 0) + 1
            try store.setMeta("batchSeq", String(seq))
            let batch = EventBatch(deviceId: store.deviceId, seq: seq, events: events)
            try await transport.writeBatch(
                BatchRef(tripId: tripId, deviceId: store.deviceId, seq: seq),
                content: try EventCodec.encode(batch))
            try store.markSent(events.map(\.id))
            sent += events.count
        }
        return sent
    }

    private func downloadMissingMedia() async throws {
        for trip in try store.trips() {
            guard let state = try store.tripState(trip.id) else { continue }
            let wanted = state.photos.map(\.value.mediaId) + state.receipts.map(\.value.mediaId)
            for mediaId in wanted {
                let url = mediaURL(mediaId)
                if !FileManager.default.fileExists(atPath: url.path) {
                    try await download(mediaId, tripId: trip.id, to: url)
                }
            }
        }
    }

    /// Only a whole picture ever appears under its final name.
    private func download(_ mediaId: String, tripId: String, to url: URL) async throws {
        let files = FileManager.default
        try files.createDirectory(at: url.deletingLastPathComponent(), withIntermediateDirectories: true)
        let part = MediaFiles.partial(url)
        try? files.removeItem(at: part)
        defer { try? files.removeItem(at: part) }
        guard try await transport.readMedia(tripId: tripId, mediaId: mediaId, target: part),
              try MediaFiles.looksWhole(part)
        else { return }
        try files.moveItem(at: part, to: url)
    }
}
