import CarlosCore
import CarlosStore
import Foundation
import Testing

@Suite struct CategoryStoreTests {
    private func trip(_ store: Store, _ id: String) throws {
        try store.put(EntityType.trip, tripId: id, id: id, Trip(
            name: "Viaje", startDate: "2026-10-09", endDate: "2026-10-12", baseCurrency: "EUR"))
    }

    @Test func theSameBuiltInIsOneEntityPerTrip() throws {
        let store = try Store()
        try trip(store, "t1")
        try trip(store, "t2")
        let renamed = TripCategory(name: "Comer", icon: "food", color: "#A34E0E")
        let deleted = TripCategory(name: "Cenas", icon: "food", color: "#A34E0E", replacedBy: "other")
        try store.put(EntityType.category, tripId: "t1", id: "food", renamed)
        try store.put(EntityType.category, tripId: "t2", id: "food", deleted)
        #expect(try store.tripState("t1")?.categories.stored == ["food": renamed])
        #expect(try store.tripState("t2")?.categories.stored == ["food": deleted])
        #expect(try store.outbox().filter { $0.entity == EntityType.category }.map(\.entityId) == ["food", "food"])

        // And again from another phone, into a fresh store, in the opposite order.
        let other = try Store()
        try other.applyRemote(try store.outbox().reversed())
        #expect(try other.tripState("t1")?.categories.stored == ["food": renamed])
        #expect(try other.tripState("t2")?.categories.stored == ["food": deleted])
    }
}
