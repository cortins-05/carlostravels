import Foundation
import Testing

@testable import CarlosCore

@Suite struct FormattingTests {
    @Test func money() {
        #expect(Money.formatNumber(90240, currency: "EUR") == "902,40")
        #expect(Money.formatNumber(123456, currency: "EUR") == "1234,56")
        #expect(Money.formatNumber(1_234_567, currency: "EUR") == "12.345,67")
        #expect(Money.formatNumber(100_000_000, currency: "JPY") == "100.000.000")
        #expect(Money.formatNumber(-5, currency: "EUR") == "-0,05")
        #expect(Money.format(7280, currency: "EUR") == "72,80\u{00a0}€")
        #expect(Money.input(1234, currency: "KWD") == "1,234")
    }

    @Test func days() {
        #expect(CalendarDay.short("2026-10-09") == "Vie 9")
        #expect(CalendarDay.weekday("2026-10-10") == "Sábado")
        #expect(CalendarDay.range("2026-10-09", "2026-10-12") == "9–12 oct 2026")
        #expect(CalendarDay.range("2026-09-30", "2026-10-02") == "30 sept – 2 oct 2026")
        #expect(CalendarDay.days(from: "2026-03-28", to: "2026-03-30") == ["2026-03-28", "2026-03-29", "2026-03-30"])
        #expect(CalendarDay("2026-02-29") == nil)
        #expect(CalendarDay("2026-13-01") == nil)
        #expect(CalendarDay.days(from: "2026-10-02", to: "2026-10-01").isEmpty)
    }

    @Test func exif() {
        let madrid = TimeZone(identifier: "Europe/Madrid")!
        let parsed = PhotoMetadata.takenAt("2026:10:10 11:05:09", offset: "+01:00", fallback: madrid)
        #expect(parsed?.millis == 1_791_626_709_000)
        #expect(parsed?.day == "2026-10-10")
        #expect(PhotoMetadata.takenAt("0000:00:00 00:00:00", offset: nil, fallback: madrid) == nil)
        #expect(PhotoMetadata.coordinate(lat: 38.69, latRef: "N", lng: 9.21, lngRef: "W")?.lng == -9.21)
        #expect(PhotoMetadata.coordinate(lat: 0, latRef: "N", lng: 0, lngRef: "E") == nil)
        #expect(PhotoMetadata.fitted(width: 5712, height: 4284) == (2560, 1920))
        #expect(PhotoMetadata.fitted(width: 800, height: 600) == (800, 600))
    }
}

@Suite struct ProposalTests {
    private func proposal(total: String, text: String, currency: String? = "EUR") -> ReceiptProposal {
        .validated(
            merchant: " Casa ", date: "2026-10-10", total: total, currency: currency, category: "FOOD",
            recognizedText: text, baseCurrency: "EUR")
    }

    @Test func keepsWhatIsInTheText() {
        let result = proposal(total: "72.80", text: "CASA\nTOTAL 72,80 €\n10/10/2026")
        #expect(result.amountMinor == 7280)
        #expect(result.merchant == "Casa")
        #expect(result.category == "food")
        #expect(result.ok)
    }

    @Test func dropsInventedOrDoubtfulValues() {
        #expect(proposal(total: "72.80", text: "TOTAL 12,80").amountMinor == nil)
        #expect(proposal(total: "0", text: "0").amountMinor == nil)
        #expect(proposal(total: "null", text: "TOTAL 1,00").amountMinor == nil)
        let bad = ReceiptProposal.validated(
            merchant: "null", date: "10/10/2026", total: nil, currency: "XXQ", category: "bebidas",
            recognizedText: "", baseCurrency: "EUR")
        #expect(bad == ReceiptProposal())
        #expect(!bad.ok)
    }

    @Test func groupedAmountInText() {
        #expect(proposal(total: "1234.50", text: "Importe: 1.234,50.").amountMinor == 123450)
    }
}

@Suite struct StateTests {
    @Test func daysStopsAndDecoding() {
        let trip = Record(
            id: "t", tripId: "t",
            value: Trip(name: "L", startDate: "2026-10-09", endDate: "2026-10-10", baseCurrency: "EUR"))
        func place(_ id: String, _ lat: Double, _ time: Int64, _ day: String) -> Record<Place> {
            Record(id: id, tripId: "t", value: Place(
                authorId: "a", name: id, lat: lat, lng: -9.2, visitedAt: time, day: day))
        }
        let state = TripState(
            trip: trip,
            places: [place("Torre", 38.6916, 1, "2026-10-10"), place("Cerca", 38.6920, 2, "2026-10-10"),
                     place("Lejos", 38.72, 3, "2026-10-10"), place("Extra", 38.6916, 4, "2026-10-12")])
        #expect(state.days == ["2026-10-09", "2026-10-10", "2026-10-12"])
        let stops = Stops.of(state)
        #expect(stops.map(\.name) == ["Torre", "Lejos", "Extra"])
        #expect(stops.map(\.dayNumber) == [2, 2, 3])
    }

    @Test func unknownFieldsIgnoredAndOriginalRoundTrips() throws {
        let photo = Photo(
            mediaId: "m", authorId: "a", takenAt: 5, day: "2026-10-10", lat: 38, width: 10, height: 20,
            original: PhotoOriginal(ext: "heic", mime: "image/heic", bytes: 12, sha256: "ab"))
        var object = try JSONCoding.object(photo)
        object["futuro"] = .bool(true)
        #expect(JSONCoding.entity(Photo.self, from: object) == photo)
        object["original"] = nil
        #expect(JSONCoding.entity(Photo.self, from: object)?.original == nil)
        #expect(JSONCoding.entity(Photo.self, from: ["mediaId": .string("m")]) == nil)
    }

    @Test func batchNames() {
        #expect(BatchRef(tripId: "t", deviceId: "d", seq: 12).name == "d-00000012.json")
    }
}
