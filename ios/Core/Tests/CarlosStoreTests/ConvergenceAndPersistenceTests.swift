import CarlosCore
import Foundation
import Testing

@testable import CarlosStore

private struct Seeded: RandomNumberGenerator {
    var state: UInt64
    init(_ seed: Int) { state = UInt64(seed) &* 0x9E37_79B9_7F4A_7C15 &+ 1 }
    mutating func next() -> UInt64 {
        state &+= 0x9E37_79B9_7F4A_7C15
        var z = state
        z = (z ^ (z >> 30)) &* 0xBF58_476D_1CE4_E5B9
        z = (z ^ (z >> 27)) &* 0x94D0_49BB_1331_11EB
        return z ^ (z >> 31)
    }
}

private final class Time: @unchecked Sendable {
    private let lock = NSLock()
    private var value: Int64
    init(_ value: Int64) { self.value = value }
    var now: Int64 {
        get { lock.withLock { value } }
        set { lock.withLock { value = newValue } }
    }
}

private struct Lost: Error {}

/// A mailbox that hides, duplicates, truncates and fails like a network does.
private actor Mailbox: SyncTransport {
    var batchFiles: [BatchRef: Data] = [:]
    var media: [String: Data] = [:]
    var hidden: Set<BatchRef> = []
    var truncated: Set<BatchRef> = []
    var failWrite = false
    var loseAnswer = false
    var cutMedia = false
    private var copies: Int64 = 1_000

    func hide(_ refs: Set<BatchRef>, truncate: Set<BatchRef> = []) {
        hidden = refs
        truncated = truncate
    }
    func setFailWrite(_ value: Bool) { failWrite = value }
    func setLoseAnswer(_ value: Bool) { loseAnswer = value }
    func setCutMedia(_ value: Bool) { cutMedia = value }
    func refs() -> [BatchRef] { batchFiles.keys.sorted { ($0.deviceId, $0.seq) < ($1.deviceId, $1.seq) } }
    func duplicate(_ ref: BatchRef) {
        copies += 1
        batchFiles[BatchRef(tripId: ref.tripId, deviceId: ref.deviceId, seq: copies)] = batchFiles[ref]
    }

    func trips() -> [String] { Set(batchFiles.keys.map(\.tripId)).sorted() }
    func batches(tripId: String) -> [BatchRef] { refs().filter { $0.tripId == tripId && !hidden.contains($0) } }
    func readBatch(_ ref: BatchRef) throws -> Data {
        guard let data = batchFiles[ref] else { throw Lost() }
        return truncated.contains(ref) ? data.prefix(data.count / 2) : data
    }
    func writeBatch(_ ref: BatchRef, content: Data) throws {
        if failWrite { throw Lost() }
        guard batchFiles[ref] == nil else { throw Lost() }
        batchFiles[ref] = content
        if loseAnswer { throw Lost() }
    }
    func hasMedia(tripId: String, mediaId: String) -> Bool { media["\(tripId)/\(mediaId)"] != nil }
    func writeMedia(tripId: String, mediaId: String, source: URL) throws {
        media["\(tripId)/\(mediaId)"] = try Data(contentsOf: source)
    }
    func readMedia(tripId: String, mediaId: String, target: URL) throws -> Bool {
        guard let data = media["\(tripId)/\(mediaId)"] else { return false }
        if cutMedia {
            try data.prefix(data.count / 2).write(to: target)
            throw Lost()
        }
        try data.write(to: target)
        return true
    }
}

private let trip = Trip(name: "Viaje", startDate: "2026-10-09", endDate: "2026-10-12", baseCurrency: "EUR")

private func temporaryDirectory() throws -> URL {
    let url = FileManager.default.temporaryDirectory.appendingPathComponent("carlos-" + newID(), isDirectory: true)
    try FileManager.default.createDirectory(at: url, withIntermediateDirectories: true)
    return url
}

private func engine(_ store: Store, _ mailbox: Mailbox, _ directory: URL) -> SyncEngine {
    SyncEngine(store: store, transport: mailbox) { directory.appendingPathComponent($0 + ".jpg") }
}

private func note(_ text: String) -> Note { Note(authorId: "a", text: text, createdAt: 1, day: "2026-10-09") }

private func snapshot(_ store: Store) throws -> String {
    guard let state = try store.tripState("t") else { return "no trip" }
    return """
        \(state.notes.map { "\($0.id):\($0.value.text):\($0.hlc)" }.sorted())
        \(state.expenses.map { "\($0.id):\($0.value.amountMinor):\($0.hlc)" }.sorted())
        \(state.receipts.map { "\($0.id):\($0.hlc)" }.sorted())
        \(Ledger.totals(state.expenses.map(\.value), baseCurrency: "EUR", memberIds: []).totalMinor)
        """
}

private func hlc(_ store: Store, _ id: String) throws -> String? {
    guard let state = try store.tripState("t") else { return nil }
    return state.notes.first { $0.id == id }?.hlc ?? state.expenses.first { $0.id == id }?.hlc
        ?? state.receipts.first { $0.id == id }?.hlc
}

@Suite struct RandomConvergence {
    @Test func threeDevicesWithWrongClocks() async throws {
        let directory = try temporaryDirectory()
        defer { try? FileManager.default.removeItem(at: directory) }
        let kinds = [EntityType.note, EntityType.expense, EntityType.receipt]
        let hour: Int64 = 3_600_000
        for seed in 0..<25 {
            var random = Seeded(seed)
            let mailbox = Mailbox()
            let times = [0, -3, 5].map { Time(1_800_000_000_000 + Int64($0) * hour) }
            let stores = try times.map { time in try Store(now: { time.now }) }
            try stores[0].put(EntityType.trip, tripId: "t", id: "t", trip)
            for store in stores { _ = try await engine(store, mailbox, directory).sync() }

            for step in 0..<70 {
                let index = Int.random(in: 0..<3, using: &random)
                let store = stores[index]
                times[index].now += Int64.random(in: 0..<5_000, using: &random)
                switch Int.random(in: 0..<9, using: &random) {
                case 0...4:
                    let kind = kinds.randomElement(using: &random)!
                    let id = "\(kind)-\(Int.random(in: 0..<3, using: &random))"
                    let before = try hlc(store, id)
                    if Int.random(in: 0..<4, using: &random) == 0 {
                        try store.delete(kind, tripId: "t", id: id)
                    } else if kind == EntityType.note {
                        try store.put(kind, tripId: "t", id: id, note("v\(step)"))
                    } else if kind == EntityType.expense {
                        try store.put(kind, tripId: "t", id: id, Expense(
                            authorId: "a", payerId: "a", title: "v", amountMinor: Int64(step + 1), currency: "EUR",
                            day: "2026-10-09", participantIds: ["a", "b"]))
                    } else {
                        try store.put(kind, tripId: "t", id: id, Receipt(
                            mediaId: "media-\(id)", authorId: "a", createdAt: Int64(step), day: "2026-10-09"))
                    }
                    // Whatever its clock says, the edit beats everything this phone had already seen.
                    let after = try hlc(store, id)
                    if let before, let after { #expect(HLC.isNewer(after, than: before), "seed \(seed) step \(step)") }
                case 5:
                    times[index].now -= Int64.random(in: 0..<(2 * hour), using: &random)
                case 6:
                    if let ref = await mailbox.refs().randomElement(using: &random) { await mailbox.duplicate(ref) }
                default:
                    let refs = await mailbox.refs()
                    let hidden = refs.filter { _ in Int.random(in: 0..<3, using: &random) == 0 }
                    let truncated = refs.filter { _ in Int.random(in: 0..<8, using: &random) == 0 }
                    await mailbox.hide(Set(hidden), truncate: Set(truncated))
                    _ = try await engine(store, mailbox, directory).sync()
                    await mailbox.hide([])
                }
            }
            for _ in 0..<2 {
                for store in stores { _ = try await engine(store, mailbox, directory).sync() }
            }
            // On the same calendar as the others: stamps more than a day ahead are not accepted.
            let late = try Store(now: { times[0].now })
            _ = try await engine(late, mailbox, directory).sync()
            let expected = try snapshot(stores[0])
            for store in [stores[1], stores[2], late] {
                #expect(try snapshot(store) == expected, "seed \(seed)")
            }
        }
    }

    @Test func interruptedBatchIsAppliedLater() async throws {
        let directory = try temporaryDirectory()
        defer { try? FileManager.default.removeItem(at: directory) }
        let mailbox = Mailbox()
        let a = try Store()
        let b = try Store()
        try a.put(EntityType.trip, tripId: "t", id: "t", trip)
        try a.put(EntityType.note, tripId: "t", id: "n", note("uno"))
        _ = try await engine(a, mailbox, directory).sync()
        await mailbox.hide([], truncate: Set(await mailbox.refs()))
        _ = try await engine(b, mailbox, directory).sync()
        #expect(try b.tripState("t") == nil)
        await mailbox.hide([])
        _ = try await engine(b, mailbox, directory).sync()
        #expect(try b.tripState("t")?.notes.count == 1)
    }

    @Test func failedOrUnacknowledgedUploadLosesNothing() async throws {
        let directory = try temporaryDirectory()
        defer { try? FileManager.default.removeItem(at: directory) }
        let mailbox = Mailbox()
        let a = try Store()
        let b = try Store()
        try a.put(EntityType.trip, tripId: "t", id: "t", trip)
        try a.put(EntityType.note, tripId: "t", id: "n", note("uno"))
        await mailbox.setFailWrite(true)
        _ = try? await engine(a, mailbox, directory).sync()
        #expect(try a.outbox().count == 2)
        await mailbox.setFailWrite(false)
        await mailbox.setLoseAnswer(true)
        _ = try? await engine(a, mailbox, directory).sync()
        #expect(try a.outbox().count == 2)
        await mailbox.setLoseAnswer(false)
        _ = try await engine(a, mailbox, directory).sync()
        #expect(try a.outbox().isEmpty)
        _ = try await engine(b, mailbox, directory).sync()
        #expect(try b.tripState("t")?.notes.map(\.value.text) == ["uno"])
    }

    @Test func photoDownloadCutHalfWayIsNotKept() async throws {
        let directory = try temporaryDirectory()
        defer { try? FileManager.default.removeItem(at: directory) }
        let first = directory.appendingPathComponent("a")
        let second = directory.appendingPathComponent("b")
        for folder in [first, second] {
            try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        }
        let bytes = Data((0..<4_000).map { UInt8($0 % 251) })
        try bytes.write(to: first.appendingPathComponent("m1.jpg"))
        let mailbox = Mailbox()
        let a = try Store()
        let b = try Store()
        try a.put(EntityType.trip, tripId: "t", id: "t", trip)
        try a.put(EntityType.photo, tripId: "t", id: "p",
                  Photo(mediaId: "m1", authorId: "a", takenAt: 1, day: "2026-10-09", width: 1, height: 1))
        _ = try await engine(a, mailbox, first).sync()
        await mailbox.setCutMedia(true)
        _ = try? await engine(b, mailbox, second).sync()
        await mailbox.setCutMedia(false)
        _ = try await engine(b, mailbox, second).sync()
        #expect(try Data(contentsOf: second.appendingPathComponent("m1.jpg")) == bytes)
    }
}

@Suite struct EveryEntityPersists {
    @Test func closeAndReopen() throws {
        let directory = try temporaryDirectory()
        defer { try? FileManager.default.removeItem(at: directory) }
        let path = directory.appendingPathComponent("db.sqlite").path
        let expense = Expense(
            authorId: "m", payerId: "m", title: "Cena 🌊 «ñ»", amountMinor: 999_999_999_999_999, currency: "KWD",
            rateToBase: "0.000000000001", category: "food", day: "2026-10-10", participantIds: ["m"],
            receiptMediaId: "ticket")
        let photo = Photo(
            mediaId: "media", authorId: "m", takenAt: 7, day: "2026-10-09", lat: -33.86, lng: 151.2,
            caption: "pie", width: 2560, height: 1920,
            original: PhotoOriginal(ext: "heic", mime: "image/heic", bytes: 5_000_000_000, sha256: "ab"))
        let before: TripState
        do {
            let store = try Store(path: path, now: { 1_800_000_000_000 })
            try store.write([
                .put(EntityType.trip, tripId: "t", id: "t", trip),
                .put(EntityType.member, tripId: "t", id: "m", Member(name: "Ana", color: "#0B5D53")),
                .put(EntityType.expense, tripId: "t", id: "e", expense),
                .put(EntityType.photo, tripId: "t", id: "p", photo),
                .put(EntityType.note, tripId: "t", id: "n", note("uno")),
                .put(EntityType.place, tripId: "t", id: "pl",
                     Place(authorId: "m", name: "Torre", lat: 38.6916, lng: -9.216, visitedAt: 8, day: "2026-10-10")),
                .put(EntityType.receipt, tripId: "t", id: "r",
                     Receipt(mediaId: "t2", authorId: "m", createdAt: 9, day: "2026-10-10")),
                .put(EntityType.receiptReading, tripId: "t", id: "rr",
                     ReceiptReading(receiptId: "r", readerDeviceId: "o", readAt: 10, ok: false)),
            ])
            try store.setMyMember(tripId: "t", memberId: "m")
            before = try #require(try store.tripState("t"))
        }
        // Two days earlier by the wall clock: later edits must still win.
        let store = try Store(path: path, now: { 1_799_827_200_000 })
        let state = try #require(try store.tripState("t"))
        // Values, not their descriptions: a dictionary prints in a different order each time.
        #expect(state == before)
        #expect(state.expenses.first?.value == expense)
        #expect(state.photos.first?.value == photo)
        #expect(try store.outbox().count == 8)
        try store.put(EntityType.note, tripId: "t", id: "n", note("editada"))
        try store.delete(EntityType.expense, tripId: "t", id: "e")
        let again = try Store(path: path)
        #expect(try again.tripState("t")?.notes.first?.value.text == "editada")
        #expect(try again.tripState("t")?.expenses.isEmpty == true)
    }
}
