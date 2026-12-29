import Foundation

/// Which page of the diary a photo being added goes to. The same rules as on Android.
public enum PhotoDay {
    public struct Landing: Sendable, Equatable {
        public var day: String
        public var takenAt: Int64
        public var outsideTrip: Bool

        public init(day: String, takenAt: Int64, outsideTrip: Bool) {
            self.day = day
            self.takenAt = takenAt
            self.outsideTrip = outsideTrip
        }
    }

    /// The date the photo carries, if the trip was happening then, with a day of margin on each
    /// side for night flights and late returns. Otherwise the page being looked at, keeping the
    /// time of day: a camera with a wrong clock must not add a page years away from the trip.
    public static func of(
        photoDay: String?, takenAt: Int64?, start: String, end: String, openDay: String, now: Int64,
        timeZone: TimeZone = .current
    ) -> Landing {
        func onOpenDay(_ millis: Int64, _ outside: Bool) -> Landing {
            Landing(day: openDay, takenAt: CalendarDay.moving(millis, to: openDay, timeZone: timeZone),
                    outsideTrip: outside)
        }
        guard let photoDay, let takenAt else { return onOpenDay(takenAt ?? now, false) }
        if photoDay == openDay || within(photoDay, start, end) {
            return Landing(day: photoDay, takenAt: takenAt, outsideTrip: false)
        }
        return onOpenDay(takenAt, true)
    }

    private static func within(_ day: String, _ start: String, _ end: String) -> Bool {
        // Without readable trip dates there is nothing to compare with.
        guard let date = CalendarDay(day), let first = CalendarDay(start), let last = CalendarDay(end) else {
            return true
        }
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = TimeZone(identifier: "UTC") ?? .gmt
        func instant(_ value: CalendarDay) -> Date {
            calendar.date(from: DateComponents(year: value.year, month: value.month, day: value.day)) ?? .distantPast
        }
        return instant(date) >= instant(first).addingTimeInterval(-86_400)
            && instant(date) <= instant(last).addingTimeInterval(86_400)
    }
}
