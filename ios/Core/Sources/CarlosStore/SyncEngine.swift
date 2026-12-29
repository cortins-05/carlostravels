import CarlosCore
import Foundation

public struct SyncReport: Sendable, Equatable {
    public var sentEvents: Int
    public var receivedBatches: Int
    /// True when some batch was written by a newer version of the app.
    public var needsUpdate: Bool
    /// A file that could not be sent while the rest went through.
    public var problem: Problem?

    public init(sentEvents: Int, receivedBatches: Int, needsUpdate: Bool, problem: Problem? = nil) {
        self.sentEvents = sentEvents
        self.receivedBatches = receivedBatches
        self.needsUpdate = needsUpdate
        self.problem = problem
    }
}

/// One device's side of the mailbox. Every step is recorded only once the mailbox has confirmed
/// it, so a run cut at any point is simply run again. The same rules as on Android.
///
/// `destination` names where the mailbox is. When it changes, or the mailbox says it lost its
/// history, everything held on this phone is uploaded again.
public struct SyncEngine: Sendable {
    private static let seqKey = "batchSeq"
    private static let epochKey = "syncEpoch"
    private static let historyKey = "syncHistory"
    private static let cursorKey = "syncCursor"
    private static let destinationKey = "syncDestination"
    /// Room for the batch around its events.
    private static let envelopeBytes = 200

    private let store: Store
    private let transport: any SyncTransport
    private let mediaURL: @Sendable (String) -> URL
    private let originalURL: @Sendable (String, String) -> URL
    private let destination: String
    private let tracker: SyncTracker
    private let group: String?

    /// `group` limits the run to the trips of one group, both ways, and keeps its own place in
    /// the mailbox. Nil takes the whole phone as one, which only the tests of the mailboxes do.
    public init(
        store: Store, transport: any SyncTransport, mediaURL: @escaping @Sendable (String) -> URL,
        originalURL: (@Sendable (String, String) -> URL)? = nil, destination: String = "",
        tracker: SyncTracker = SyncTracker(), group: String? = nil
    ) {
        self.group = group
        self.store = store
        self.transport = transport
        self.mediaURL = mediaURL
        self.originalURL = originalURL ?? { mediaId, ext in mediaURL(mediaId + "-original-" + ext) }
        self.destination = destination
        self.tracker = tracker
    }

    private func key(_ name: String) -> String { group.map { Store.groupKey($0, name) } ?? name }

    private func trips() throws -> [CarlosCore.Record<Trip>] {
        try group.map { try store.trips(group: $0) } ?? store.trips()
    }

    /// Takes note of a new destination. Needs no network.
    public func prepare() throws {
        if destination.isEmpty { return }
        if try store.meta(key(Self.destinationKey)) == destination { return }
        try forgetUploads()
        try store.setMeta(key(Self.historyKey), "")
        try store.setMeta(key(Self.destinationKey), destination)
    }

    /// Originals go last, and only when `originals` allows it (by default, on wifi).
    public func sync(originals: Bool = false) async throws -> SyncReport {
        try prepare()
        let known = try store.meta(key(Self.historyKey)).flatMap { $0.isEmpty ? nil : $0 }
        if let history = try await transport.history(known: known), history != known {
            if known != nil { try forgetUploads() }
            try store.setMeta(key(Self.historyKey), history)
        }
        do {
            return try await run(originals)
        } catch is CursorReset {
            try forgetUploads()
            return try await run(originals)
        }
    }

    private func forgetUploads() throws {
        try store.requeueAll(group: group)
        // Markers carry the epoch, so the old ones simply stop counting.
        try store.setMetas([key(Self.epochKey): String(try store.nextEpoch()), key(Self.cursorKey): ""])
    }

    private func epoch() throws -> Int { try store.meta(key(Self.epochKey)).flatMap { Int($0) } ?? 0 }

    private func prefix() throws -> String {
        let value = try epoch()
        return value == 0 ? "" : "\(value):"
    }

    private func run(_ originals: Bool) async throws -> SyncReport {
        let prefix = try prefix()
        tracker.include(try remaining())
        let (sent, tooLarge) = try await push(prefix)
        var received = 0
        var needsUpdate = false
        var early = false

        /// False when the batch has to be offered again later.
        func take(_ ref: BatchRef, _ read: () async throws -> Data) async throws -> Bool {
            let key = appliedKey(prefix, ref)
            if try store.meta(key) != nil { return true }
            switch EventCodec.decode(try await read()) {
            case .ok(let batch):
                // Events from the future keep the batch unmarked: it is read again later.
                if try store.applyRemote(batch.events, group: group) != 0 {
                    early = true
                    return false
                }
                try store.setMeta(key, "1")
                received += 1
                return true
            case .needsUpdate:
                // Left unmarked so that an updated app applies it later.
                needsUpdate = true
                return false
            case .invalid:
                return true
            }
        }

        var page = try await transport.pull(cursor: try store.meta(key(Self.cursorKey)) ?? "")
        if page == nil {
            for tripId in try await transport.trips() {
                for ref in try await transport.batches(tripId: tripId).sorted(by: { $0.name < $1.name }) {
                    _ = try await take(ref) { try await transport.readBatch(ref) }
                }
            }
        } else {
            var complete = true
            while let current = page {
                for batch in current.batches {
                    if try await !take(batch.ref, { batch.content }) { complete = false }
                }
                // Never moved past a batch that still has to be read.
                if complete { try store.setMeta(key(Self.cursorKey), current.cursor) }
                page = current.more ? try await transport.pull(cursor: current.cursor) : nil
            }
        }
        // Now that the news are in, it is known what has to come down.
        tracker.include(try remaining())
        try await downloadMissingMedia(prefix)
        try await uploadMedia(prefix)
        var problem: Problem?
        if originals { problem = try await uploadOriginals(prefix) }
        return SyncReport(
            sentEvents: sent, receivedBatches: received, needsUpdate: needsUpdate,
            problem: problem ?? tooLarge ?? (early ? .clock : nil))
    }

    private func push(_ prefix: String) async throws -> (Int, Problem?) {
        var sent = 0
        var problem: Problem?
        let limit = try await transport.maxBatchBytes()
        let outbox = try store.outbox(group: group)
        var tripIds: [String] = []
        var byTrip: [String: [Event]] = [:]
        for event in outbox {
            if byTrip[event.tripId] == nil { tripIds.append(event.tripId) }
            byTrip[event.tripId, default: []].append(event)
        }
        for tripId in tripIds {
            let (chunks, oversized) = try chunks(byTrip[tripId] ?? [], limit: limit)
            if oversized { problem = .tooLarge }
            for chunk in chunks {
                // Media first: whoever reads the batch should find the files.
                for event in chunk {
                    if case .string(let mediaId)? = event.data["mediaId"] {
                        try await sendMedia(prefix, tripId, mediaId)
                    }
                }
                let ref = try await writeBatch(tripId, chunk)
                // Our own batches are never read back.
                try store.setMeta(appliedKey(prefix, ref), "1")
                try store.markSent(chunk.map(\.id))
                sent += chunk.count
                for event in chunk { tracker.done(up: true, .changes, changeKey(event)) }
            }
        }
        return (sent, problem)
    }

    /// Groups that fit in a batch. An event too large on its own stays queued and is reported.
    private func chunks(_ events: [Event], limit: Int) throws -> ([[Event]], Bool) {
        let room = limit - Self.envelopeBytes
        var result: [[Event]] = []
        var size = 0
        var oversized = false
        for event in events {
            let bytes = try JSONCoding.encode(event).count + 1
            if bytes > room {
                oversized = true
                continue
            }
            if result.isEmpty || size + bytes > room {
                result.append([])
                size = 0
            }
            result[result.count - 1].append(event)
            size += bytes
        }
        return (result, oversized)
    }

    private func writeBatch(_ tripId: String, _ events: [Event]) async throws -> BatchRef {
        var seq = (try store.meta(Self.seqKey).flatMap { Int64($0) } ?? 0) + 1
        var attempt: Int64 = 0
        while true {
            // The sequence number is taken before uploading, so a retry never reuses a name.
            try store.setMeta(Self.seqKey, String(seq))
            let ref = BatchRef(tripId: tripId, deviceId: store.deviceId, seq: seq)
            let batch = EventBatch(deviceId: store.deviceId, seq: seq, events: events)
            do {
                try await transport.writeBatch(ref, content: try EventCodec.encode(batch))
                return ref
            } catch let error as SyncError where error.problem == .conflict && attempt < 60 {
                // The number is taken: this phone lost its count (its database was replaced).
                attempt += 1
                seq += attempt * attempt
            }
        }
    }

    private func exists(_ url: URL) -> Bool { FileManager.default.fileExists(atPath: url.path) }

    private func sendMedia(_ prefix: String, _ tripId: String, _ mediaId: String) async throws {
        let key = mediaKey(prefix, tripId, mediaId)
        let file = mediaURL(mediaId)
        if try store.meta(key) != nil || !exists(file) { return }
        let item = "\(tripId)/\(mediaId)"
        tracker.include([SyncItem(up: true, load: .photos, key: item, bytes: (try? fileSize(file)) ?? 0)])
        let tracker = tracker
        try await SentBytes.$at.withValue({ tracker.sent(.photos, item, offset: $0) }) {
            if try await !transport.hasMedia(tripId: tripId, mediaId: mediaId) {
                try await transport.writeMedia(tripId: tripId, mediaId: mediaId, source: file)
            }
        }
        try store.setMeta(key, "1")
        tracker.done(up: true, .photos, item)
    }

    private func pictures(_ state: TripState) -> [String] {
        state.photos.map(\.value.mediaId) + state.receipts.map(\.value.mediaId)
    }

    /// Pictures the mailbox does not have yet although no event is waiting for them.
    private func uploadMedia(_ prefix: String) async throws {
        for trip in try trips() {
            guard let state = try store.tripState(trip.id) else { continue }
            for mediaId in pictures(state) { try await sendMedia(prefix, trip.id, mediaId) }
        }
    }

    private func downloadMissingMedia(_ prefix: String) async throws {
        let files = FileManager.default
        for trip in try trips() {
            guard let state = try store.tripState(trip.id) else { continue }
            for mediaId in pictures(state) {
                let url = mediaURL(mediaId)
                if exists(url) { continue }
                try files.createDirectory(at: url.deletingLastPathComponent(), withIntermediateDirectories: true)
                // Only a whole picture ever appears under its final name.
                let part = MediaFiles.partial(url)
                try? files.removeItem(at: part)
                defer { try? files.removeItem(at: part) }
                guard try await transport.readMedia(tripId: trip.id, mediaId: mediaId, target: part),
                      try MediaFiles.looksWhole(part)
                else { continue }
                try files.moveItem(at: part, to: url)
                try store.setMeta(mediaKey(prefix, trip.id, mediaId), "1")
                tracker.done(up: false, .photos, "\(trip.id)/\(mediaId)")
            }
        }
    }

    private func uploadOriginals(_ prefix: String) async throws -> Problem? {
        var problem: Problem?
        for trip in try trips() {
            guard let state = try store.tripState(trip.id) else { continue }
            for photo in state.photos {
                guard let original = photo.value.original else { continue }
                let mediaId = photo.value.mediaId
                let key = originalKey(prefix, trip.id, mediaId)
                let file = originalURL(mediaId, original.ext)
                if try store.meta(key) != nil || !exists(file) { continue }
                do {
                    let ext = MediaFiles.safeExtension(original.ext)
                    let item = "\(trip.id)/\(mediaId)"
                    tracker.include([SyncItem(
                        up: true, load: .originals, key: item, bytes: (try? fileSize(file)) ?? 0)])
                    let tracker = tracker
                    try await SentBytes.$at.withValue({ tracker.sent(.originals, item, offset: $0) }) {
                        if try await !transport.hasOriginal(tripId: trip.id, mediaId: mediaId, ext: ext) {
                            try await transport.writeOriginal(
                                tripId: trip.id, mediaId: mediaId, ext: ext, source: file)
                        }
                    }
                    try store.setMeta(key, "1")
                    tracker.done(up: true, .originals, item)
                } catch let error as SyncError {
                    switch error.problem {
                    // One file that cannot go must not hold back the others.
                    case .conflict, .tooLarge, .corrupt: problem = error.problem
                    case .waitingWifi: return problem
                    default: throw error
                    }
                }
            }
        }
        return problem
    }

    /// Downloads one original on demand. It is only kept when size and hash match what the author
    /// recorded; false means it is not available.
    public func fetchOriginal(tripId: String, mediaId: String, original: PhotoOriginal) async throws -> Bool {
        let files = FileManager.default
        let target = originalURL(mediaId, original.ext)
        if exists(target) { return true }
        try files.createDirectory(at: target.deletingLastPathComponent(), withIntermediateDirectories: true)
        let part = MediaFiles.partial(target)
        try? files.removeItem(at: part)
        defer { try? files.removeItem(at: part) }
        guard try await transport.readOriginal(
            tripId: tripId, mediaId: mediaId, ext: MediaFiles.safeExtension(original.ext), target: part)
        else { return false }
        let found = try MediaFiles.digest(of: part)
        guard found.bytes == original.bytes, found.sha256 == original.sha256 else { return false }
        try files.moveItem(at: part, to: target)
        // It came from there, so it is there.
        try store.setMeta(originalKey(try prefix(), tripId, mediaId), "1")
        return true
    }

    /// What this phone has that the mailbox has not confirmed: things changed, plus originals
    /// whose photo is not among them. Needs no network; call `prepare` first.
    public func pending() throws -> Int {
        let prefix = try prefix()
        // An entity is its trip, type and id: the built in categories repeat ids in every trip.
        let things = Set(try store.outbox(group: group).map { [$0.tripId, $0.entity, $0.entityId] })
        var count = things.count
        for trip in try trips() {
            guard let state = try store.tripState(trip.id) else { continue }
            for photo in state.photos {
                guard let original = photo.value.original else { continue }
                let mediaId = photo.value.mediaId
                if !things.contains([trip.id, EntityType.photo, photo.id]),
                   try store.meta(originalKey(prefix, trip.id, mediaId)) == nil,
                   exists(originalURL(mediaId, original.ext)) {
                    count += 1
                }
            }
        }
        return count
    }

    /// Everything known to be still to travel, both ways. Needs no network; call `prepare` first.
    public func remaining() throws -> [SyncItem] {
        let prefix = try prefix()
        var items = Set(try store.outbox(group: group).map { SyncItem(up: true, load: .changes, key: changeKey($0)) })
        for trip in try trips() {
            guard let state = try store.tripState(trip.id) else { continue }
            for mediaId in pictures(state) {
                let file = mediaURL(mediaId)
                let key = "\(trip.id)/\(mediaId)"
                if !exists(file) {
                    items.insert(SyncItem(up: false, load: .photos, key: key))
                } else if try store.meta(mediaKey(prefix, trip.id, mediaId)) == nil {
                    items.insert(SyncItem(up: true, load: .photos, key: key, bytes: (try? fileSize(file)) ?? 0))
                }
            }
            for photo in state.photos {
                guard let original = photo.value.original else { continue }
                let mediaId = photo.value.mediaId
                let file = originalURL(mediaId, original.ext)
                if exists(file), try store.meta(originalKey(prefix, trip.id, mediaId)) == nil {
                    items.insert(SyncItem(
                        up: true, load: .originals, key: "\(trip.id)/\(mediaId)", bytes: (try? fileSize(file)) ?? 0))
                }
            }
        }
        return Array(items)
    }

    private func changeKey(_ event: Event) -> String { "\(event.tripId)/\(event.entity)/\(event.entityId)" }

    private func appliedKey(_ prefix: String, _ ref: BatchRef) -> String { "applied:\(prefix)\(ref.tripId)/\(ref.name)" }
    private func mediaKey(_ prefix: String, _ tripId: String, _ mediaId: String) -> String {
        "up:\(prefix)m:\(tripId)/\(mediaId)"
    }
    private func originalKey(_ prefix: String, _ tripId: String, _ mediaId: String) -> String {
        "up:\(prefix)o:\(tripId)/\(mediaId)"
    }
}
