import CarlosCore
import Foundation
import Testing

@testable import CarlosStore

private final class Clock: @unchecked Sendable {
    private let lock = NSLock()
    private var value: Int64
    init(_ value: Int64) { self.value = value }
    var now: Int64 {
        get { lock.withLock { value } }
        set { lock.withLock { value = newValue } }
    }
}

private func temporaryDirectory() throws -> URL {
    let url = FileManager.default.temporaryDirectory.appendingPathComponent("carlos-" + newID(), isDirectory: true)
    try FileManager.default.createDirectory(at: url, withIntermediateDirectories: true)
    return url
}

private let trip = Trip(name: "Lisboa", startDate: "2026-10-09", endDate: "2026-10-12", baseCurrency: "EUR")

@Suite struct StoreTests {
    @Test func writeReadDeleteAndPersist() throws {
        let directory = try temporaryDirectory()
        defer { try? FileManager.default.removeItem(at: directory) }
        let path = directory.appendingPathComponent("db.sqlite").path
        let tripId = newID()
        let deviceId: String
        do {
            let store = try Store(path: path, now: { 1000 })
            deviceId = store.deviceId
            try store.saveProfile(Profile(name: "Ana", color: "#B01E52"))
            try store.write([
                .put(EntityType.trip, tripId: tripId, id: tripId, trip),
                .put(EntityType.member, tripId: tripId, id: "m1", Member(name: "Luis", color: "#0B5D53")),
                .put(EntityType.member, tripId: tripId, id: "m2", Member(name: "Ana", color: "#B01E52")),
                .put(EntityType.note, tripId: tripId, id: "n1",
                     Note(authorId: "m2", text: "hola", createdAt: 1, day: "2026-10-09")),
            ])
        }
        let store = try Store(path: path, now: { 500 })
        #expect(store.deviceId == deviceId)
        #expect(try store.profile()?.name == "Ana")
        var state = try #require(try store.tripState(tripId))
        #expect(state.myMemberId == "m2")
        #expect(state.notes.count == 1)
        // The wall clock went backwards: the delete must still win.
        try store.delete(EntityType.note, tripId: tripId, id: "n1")
        state = try #require(try store.tripState(tripId))
        #expect(state.notes.isEmpty)
        #expect(try store.outbox().count == 5)
        #expect(try store.outbox().map(\.hlc) == store.outbox().map(\.hlc).sorted())
        try store.delete(EntityType.trip, tripId: tripId, id: tripId)
        #expect(try store.trips().isEmpty)
        #expect(try store.tripState(tripId) == nil)
    }

    @Test func aFailedChangeSetWritesNothing() throws {
        let store = try Store()
        let good = try Change.put(EntityType.trip, tripId: "t", id: "t", trip)
        let bad = Change(entity: "note", entityId: "n", tripId: "t", data: ["x": .double(.nan)])
        #expect(throws: (any Error).self) { try store.write([good, bad]) }
        #expect(try store.trips().isEmpty)
        #expect(try store.outbox().isEmpty)
    }

    @Test func remoteEventsAreIdempotent() throws {
        let store = try Store()
        let event = Event(
            id: "e", entity: EntityType.trip, entityId: "t", tripId: "t", op: EventOp.put,
            hlc: HLC(millis: 9_000_000, counter: 0, deviceId: "other").encoded,
            data: try JSONCoding.object(trip))
        try store.applyRemote([event, event])
        try store.applyRemote([event])
        #expect(try store.trips().count == 1)
        #expect(try store.outbox().isEmpty)
        // A later local change is newer than what was received, whatever the wall clock says.
        try store.delete(EntityType.trip, tripId: "t", id: "t")
        #expect(try store.trips().isEmpty)
    }
}

@Suite struct ConvergenceTests {
    @Test func twoDevicesConverge() async throws {
        let directory = try temporaryDirectory()
        defer { try? FileManager.default.removeItem(at: directory) }
        let transport = InMemoryTransport()
        let clockA = Clock(1_000_000)
        let clockB = Clock(2_000_000)
        let a = try Store(now: { clockA.now })
        let b = try Store(now: { clockB.now })
        func engine(_ store: Store, _ folder: String) throws -> SyncEngine {
            let media = directory.appendingPathComponent(folder, isDirectory: true)
            try FileManager.default.createDirectory(at: media, withIntermediateDirectories: true)
            return SyncEngine(store: store, transport: transport) { media.appendingPathComponent($0 + ".jpg") }
        }
        let engineA = try engine(a, "a")
        let engineB = try engine(b, "b")

        let tripId = newID()
        try Data("jpeg".utf8).write(to: directory.appendingPathComponent("a/m1.jpg"))
        try a.write([
            .put(EntityType.trip, tripId: tripId, id: tripId, trip),
            .put(EntityType.photo, tripId: tripId, id: "p1",
                 Photo(mediaId: "m1", authorId: "x", takenAt: 1, day: "2026-10-09", width: 1, height: 1)),
            .put(EntityType.note, tripId: tripId, id: "n1",
                 Note(authorId: "x", text: "de A", createdAt: 1, day: "2026-10-09")),
        ])
        _ = try await engineA.sync()
        _ = try await engineB.sync()
        #expect(try b.tripState(tripId)?.notes.first?.value.text == "de A")
        #expect(try Data(contentsOf: directory.appendingPathComponent("b/m1.jpg")) == Data("jpeg".utf8))

        // Both edit the same note while offline; B's clock is ahead and wins.
        clockA.now = 3_000_000
        clockB.now = 3_000_500
        try a.put(EntityType.note, tripId: tripId, id: "n1",
                  Note(authorId: "x", text: "edición A", createdAt: 1, day: "2026-10-09"))
        try b.put(EntityType.note, tripId: tripId, id: "n1",
                  Note(authorId: "y", text: "edición B", createdAt: 1, day: "2026-10-09"))
        try a.delete(EntityType.photo, tripId: tripId, id: "p1")
        try b.put(EntityType.note, tripId: tripId, id: "n2",
                  Note(authorId: "y", text: "otra", createdAt: 2, day: "2026-10-10"))
        _ = try await engineB.sync()
        _ = try await engineA.sync()
        _ = try await engineB.sync()

        for store in [a, b] {
            let state = try #require(try store.tripState(tripId))
            #expect(state.notes.map(\.value.text) == ["edición B", "otra"])
            #expect(state.photos.isEmpty)
            #expect(try store.outbox().isEmpty)
        }
        let again = try await engineA.sync()
        #expect(again == SyncReport(sentEvents: 0, receivedBatches: 0, needsUpdate: false))
    }

    @Test func newerFormatIsKeptForLater() async throws {
        let transport = InMemoryTransport()
        let ref = BatchRef(tripId: "t", deviceId: "other", seq: 1)
        try await transport.writeBatch(ref, content: Data(#"{"v":2}"#.utf8))
        let store = try Store()
        let engine = SyncEngine(store: store, transport: transport) { URL(fileURLWithPath: "/nonexistent/\($0)") }
        #expect(try await engine.sync().needsUpdate)
        #expect(try await engine.sync().needsUpdate)
    }
}

@Suite struct FamilyStoreTests {
    @Test func familySurvivesReopeningAndTripsStay() throws {
        let path = FileManager.default.temporaryDirectory.appendingPathComponent("\(newID()).sqlite").path
        defer { try? FileManager.default.removeItem(atPath: path) }
        let tripId = newID()
        do {
            let store = try Store(path: path)
            #expect(try store.family() == nil)
            try store.put(
                EntityType.trip, tripId: tripId, id: tripId,
                Trip(name: "Viaje", startDate: "2026-01-01", endDate: "2026-01-02", baseCurrency: "EUR"))
            try store.saveFamily(Family(id: "a", name: "Casa"))
            try store.saveFamily(Family(id: "b", name: "Otra"))
        }
        let reopened = try Store(path: path)
        #expect(try reopened.family() == Family(id: "b", name: "Otra"))
        #expect(try reopened.trips().map(\.id) == [tripId])
    }
}
