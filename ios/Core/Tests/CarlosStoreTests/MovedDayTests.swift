import CarlosCore
import CarlosStore
import Foundation
import Testing

/// Changing the day of an entry moves it everywhere the day is used: diary, map, recap and PDF.
@Suite struct MovedDayTests {
    private let madrid = TimeZone(identifier: "Europe/Madrid")!

    private func millis(_ day: String, hour: Int) -> Int64 {
        // Madrid was an hour ahead of UTC in 1970.
        CalendarDay.moving(Int64(hour - 1) * 3_600_000, to: day, timeZone: madrid)
    }

    @Test func theTimeOfDayStays() {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = madrid
        // Across the change of clocks of October.
        let start = millis("2026-10-24", hour: 13)
        let moved = CalendarDay.moving(start, to: "2026-10-26", timeZone: madrid)
        let date = Date(timeIntervalSince1970: Double(moved) / 1000)
        let parts = calendar.dateComponents([.year, .month, .day, .hour], from: date)
        let hourBefore = calendar.component(.hour, from: Date(timeIntervalSince1970: Double(start) / 1000))
        #expect(parts.day == 26 && parts.month == 10 && parts.hour == hourBefore)
        #expect(CalendarDay.moving(start, to: "not a day", timeZone: madrid) == start)
    }

    @Test func aMovedPhotoIsOnItsNewDayEverywhere() throws {
        let store = try Store()
        try store.put(EntityType.trip, tripId: "t", id: "t", Trip(
            name: "Viaje", startDate: "2026-10-09", endDate: "2026-10-11", baseCurrency: "EUR"))
        let original = PhotoOriginal(ext: "heic", mime: "image/heic", bytes: 10, sha256: "00")
        func photo(_ id: String, _ day: String, hour: Int) -> Photo {
            Photo(mediaId: id, authorId: "a", takenAt: millis(day, hour: hour), day: day, lat: 38.7, lng: -9.1,
                  width: 1, height: 1, original: original)
        }
        try store.put(EntityType.photo, tripId: "t", id: "early", photo("m1", "2026-10-10", hour: 9))
        try store.put(EntityType.photo, tripId: "t", id: "moved", photo("m2", "2026-10-09", hour: 11))
        try store.put(EntityType.photo, tripId: "t", id: "late", photo("m3", "2026-10-10", hour: 15))

        var value = try #require(try store.tripState("t")?.photos.first { $0.id == "moved" }?.value)
        value.move(to: "2026-10-10", timeZone: madrid)
        try store.put(EntityType.photo, tripId: "t", id: "moved", value)

        let state = try #require(try store.tripState("t"))
        #expect(state.photos(on: "2026-10-09").isEmpty)
        // Diary and PDF: between the two, by its time of day.
        #expect(state.photos(on: "2026-10-10").map(\.id) == ["early", "moved", "late"])
        // Map and its day cards.
        #expect(Stops.of(state).allSatisfy { $0.day == "2026-10-10" })
        #expect(Stops.of(state).flatMap(\.photoMediaIds) == ["m1", "m2", "m3"])
        #expect(state.highlights(6).map(\.id) == ["early", "moved", "late"])
        #expect(value.original == original && value.mediaId == "m2")
    }
}
