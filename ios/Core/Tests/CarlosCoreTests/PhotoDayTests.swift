import Foundation
import Testing

@testable import CarlosCore

@Suite struct PhotoDayTests {
    private let zone = TimeZone(identifier: "UTC")!
    private let noon: Int64 = 1_791_633_600_000  // 2026-10-10 12:00 UTC

    private func landing(_ day: String?, _ takenAt: Int64?) -> PhotoDay.Landing {
        PhotoDay.of(photoDay: day, takenAt: takenAt, start: "2026-10-09", end: "2026-10-12",
                    openDay: "2026-10-10", now: noon, timeZone: zone)
    }

    @Test func theMarginIsOneDayOnEachSide() {
        #expect(landing("2026-10-08", noon).day == "2026-10-08")
        #expect(landing("2026-10-13", noon).day == "2026-10-13")
        #expect(landing("2026-10-07", noon).outsideTrip)
        #expect(landing("2026-10-14", noon).outsideTrip)
    }

    @Test func farAwayGoesToTheOpenDayKeepingTheTime() {
        let old = noon - 400 * 86_400_000 + 3_600_000
        #expect(landing("2025-09-05", old)
            == PhotoDay.Landing(day: "2026-10-10", takenAt: noon + 3_600_000, outsideTrip: true))
        #expect(landing(nil, nil) == PhotoDay.Landing(day: "2026-10-10", takenAt: noon, outsideTrip: false))
    }

    @Test func aPlaceKeepsItsPhotosOnlyOnItsDay() {
        let place = Record(id: "p", tripId: "t", value: Place(
            authorId: "a", name: "Faro", lat: 1, lng: 1, visitedAt: 1, day: "2026-10-09"), hlc: "")
        var photo = Photo(mediaId: "m", authorId: "a", takenAt: 1, day: "2026-10-09", width: 1, height: 1,
                          placeId: "p")
        #expect(Photo.place(of: photo, among: [place]) == "p")
        photo.day = "2026-10-10"
        #expect(Photo.place(of: photo, among: [place]) == nil)
        #expect(Photo.place(of: photo, among: []) == nil)
    }
}
