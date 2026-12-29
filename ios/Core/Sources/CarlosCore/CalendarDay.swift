import Foundation

/// A calendar date without time zone, written "YYYY-MM-DD".
public struct CalendarDay: Sendable, Hashable, Comparable {
    public let year: Int
    public let month: Int
    public let day: Int

    private static let utcZone = TimeZone(secondsFromGMT: 0)!

    private static func calendar(_ zone: TimeZone) -> Calendar {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = zone
        return calendar
    }

    public init?(_ text: String) {
        let parts = text.split(separator: "-", omittingEmptySubsequences: false)
        guard parts.count == 3, parts[0].count == 4, parts[1].count == 2, parts[2].count == 2,
              let year = Int(parts[0]), let month = Int(parts[1]), let day = Int(parts[2]),
              (1...12).contains(month), day >= 1
        else { return nil }
        let utc = Self.calendar(Self.utcZone)
        guard let date = utc.date(from: DateComponents(year: year, month: month, day: day, hour: 12))
        else { return nil }
        let back = utc.dateComponents([.year, .month, .day], from: date)
        guard back.year == year, back.month == month, back.day == day else { return nil }
        self.year = year
        self.month = month
        self.day = day
    }

    public init(date: Date, timeZone: TimeZone) {
        let parts = Self.calendar(timeZone).dateComponents([.year, .month, .day], from: date)
        year = parts.year!
        month = parts.month!
        day = parts.day!
    }

    /// The same time of day as `millis`, on `day`: what keeps the order of a moved entry.
    public static func moving(_ millis: Int64, to day: String, timeZone: TimeZone = .current) -> Int64 {
        guard let date = CalendarDay(day) else { return millis }
        let calendar = calendar(timeZone)
        let old = Date(timeIntervalSince1970: Double(millis) / 1000)
        var parts = calendar.dateComponents([.hour, .minute, .second, .nanosecond], from: old)
        parts.year = date.year
        parts.month = date.month
        parts.day = date.day
        guard let moved = calendar.date(from: parts) else { return millis }
        return Int64((moved.timeIntervalSince1970 * 1000).rounded())
    }

    public var text: String {
        func pad(_ value: Int, _ width: Int) -> String {
            let digits = String(value)
            return String(repeating: "0", count: max(0, width - digits.count)) + digits
        }
        return "\(pad(year, 4))-\(pad(month, 2))-\(pad(day, 2))"
    }

    public static func < (lhs: CalendarDay, rhs: CalendarDay) -> Bool {
        (lhs.year, lhs.month, lhs.day) < (rhs.year, rhs.month, rhs.day)
    }

    /// Noon of this day, so that shifting time zones never changes the date.
    public func date(in timeZone: TimeZone = .current) -> Date {
        Self.calendar(timeZone).date(from: DateComponents(year: year, month: month, day: day, hour: 12))!
    }

    /// 0 is Monday.
    private var weekdayIndex: Int {
        (Self.calendar(Self.utcZone).component(.weekday, from: date(in: Self.utcZone)) + 5) % 7
    }

    private static let shortWeekdays = ["Lun", "Mar", "Mié", "Jue", "Vie", "Sáb", "Dom"]
    private static let longWeekdays = [
        "Lunes", "Martes", "Miércoles", "Jueves", "Viernes", "Sábado", "Domingo",
    ]
    private static let months = [
        "ene", "feb", "mar", "abr", "may", "jun", "jul", "ago", "sept", "oct", "nov", "dic",
    ]

    /// "Vie 9"
    public var short: String { "\(Self.shortWeekdays[weekdayIndex]) \(day)" }
    public var weekday: String { Self.longWeekdays[weekdayIndex] }
    /// "9 oct 2026"
    public var full: String { "\(day) \(Self.months[month - 1]) \(year)" }

    public static func short(_ text: String) -> String { CalendarDay(text)?.short ?? text }
    public static func weekday(_ text: String) -> String { CalendarDay(text)?.weekday ?? text }
    public static func full(_ text: String) -> String { CalendarDay(text)?.full ?? text }

    /// "9–12 oct 2026"
    public static func range(_ start: String, _ end: String) -> String {
        guard let a = CalendarDay(start) else { return start }
        guard let b = CalendarDay(end) else { return a.full }
        if a == b { return a.full }
        if a.year == b.year && a.month == b.month { return "\(a.day)–\(b.full)" }
        if a.year == b.year { return "\(a.day) \(months[a.month - 1]) – \(b.full)" }
        return "\(a.full) – \(b.full)"
    }

    /// Every day from start to end, both included, at most a year.
    public static func days(from start: String, to end: String) -> [String] {
        guard let first = CalendarDay(start), let last = CalendarDay(end) else { return [] }
        var result: [String] = []
        var date = first.date(in: utcZone)
        var current = first
        while current <= last && result.count < 366 {
            result.append(current.text)
            date = date.addingTimeInterval(86_400)
            current = CalendarDay(date: date, timeZone: utcZone)
        }
        return result
    }
}
