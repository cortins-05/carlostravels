import CarlosCore
import Foundation
import Testing

@testable import CarlosStore

private let now: Int64 = 1_800_000_000_000
private let other = "bbbbbbbb-0000-4000-8000-000000000002"

private func event(_ id: String, millis: Int64, stamp: String? = nil) -> Event {
    Event(
        id: id, entity: EntityType.note, entityId: id, tripId: "t", op: EventOp.put,
        hlc: stamp ?? HLC(millis: millis, counter: 0, deviceId: other).encoded,
        data: ["authorId": .string("a"), "text": .string(id), "createdAt": .int(1), "day": .string("2026-10-09")])
}

private let trip = Trip(name: "Viaje", startDate: "2026-10-09", endDate: "2026-10-12", baseCurrency: "EUR")

@Suite struct EventsFromOtherPhones {
    @Test func malformedIsIgnoredAndTheFutureWaits() throws {
        let store = try Store(now: { now })
        try store.put(EntityType.trip, tripId: "t", id: "t", trip)
        let deferred = try store.applyRemote([
            event("mala", millis: 0, stamp: "zzz"),
            event("futura", millis: now + HLC.maxAheadMillis + 1),
            event("buena", millis: now),
        ])
        #expect(deferred == 1)
        #expect(try store.tripState("t")?.notes.map(\.id) == ["buena"])
        // The local clock did not jump with the event from the future.
        try store.put(EntityType.note, tripId: "t", id: "mia", Note(authorId: "a", text: "x", createdAt: 2, day: "2026-10-09"))
        let mine = try #require(try store.tripState("t")?.notes.first { $0.id == "mia" })
        #expect(HLC(mine.hlc)?.millis == now)
    }

    @Test func aBatchFromTheFutureIsReadAgain() async throws {
        let clock = Clock()
        let transport = InMemoryTransport()
        let batch = EventBatch(deviceId: other, seq: 1, events: [event("futura", millis: now + HLC.maxAheadMillis + 1)])
        try await transport.writeBatch(
            BatchRef(tripId: "t", deviceId: other, seq: 1), content: try EventCodec.encode(batch))
        let store = try Store(now: { clock.now })
        try store.put(EntityType.trip, tripId: "t", id: "t", trip)
        let engine = SyncEngine(store: store, transport: transport) {
            FileManager.default.temporaryDirectory.appendingPathComponent($0)
        }
        #expect(try await engine.sync().receivedBatches == 0)
        #expect(try store.tripState("t")?.notes.isEmpty == true)
        clock.now = now + 2
        #expect(try await engine.sync().receivedBatches == 1)
        #expect(try store.tripState("t")?.notes.count == 1)
    }
}

private final class Clock: @unchecked Sendable {
    private let lock = NSLock()
    private var value: Int64 = 1_800_000_000_000
    var now: Int64 {
        get { lock.withLock { value } }
        set { lock.withLock { value = newValue } }
    }
}
