import Foundation

public enum PhotoMetadata {
    public static let maxSide = 2560

    /// Size after downscaling so that the longest side is at most `maxSide`. Never upscales.
    public static func fitted(width: Int, height: Int, maxSide: Int = maxSide) -> (width: Int, height: Int) {
        let longest = max(width, height)
        guard longest > maxSide, longest > 0 else { return (width, height) }
        func scale(_ side: Int) -> Int { max(1, Int((Double(side) * Double(maxSide) / Double(longest)).rounded())) }
        return (scale(width), scale(height))
    }

    /// EXIF "2026:10:10 11:05:09", with the optional offset "+01:00". Without offset the time is
    /// taken as local to `fallback`. The day is the local day where the photo was taken.
    public static func takenAt(_ exif: String, offset: String?, fallback: TimeZone) -> (millis: Int64, day: String)? {
        let parts = exif.split(whereSeparator: { $0 == ":" || $0 == " " }).compactMap { Int($0) }
        guard parts.count == 6, (0...23).contains(parts[3]), (0...59).contains(parts[4]),
              (0...59).contains(parts[5]), let day = CalendarDay(dayText(parts)), parts[0] > 1970 else { return nil }
        var zone = fallback
        if let offset, let parsed = timeZone(offset) { zone = parsed }
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = zone
        guard let date = calendar.date(from: DateComponents(
            year: day.year, month: day.month, day: day.day, hour: parts[3], minute: parts[4], second: parts[5]))
        else { return nil }
        return (Int64(date.timeIntervalSince1970 * 1000), day.text)
    }

    private static func dayText(_ parts: [Int]) -> String {
        func pad(_ value: Int, _ width: Int) -> String {
            let digits = String(value)
            return String(repeating: "0", count: max(0, width - digits.count)) + digits
        }
        return "\(pad(parts[0], 4))-\(pad(parts[1], 2))-\(pad(parts[2], 2))"
    }

    private static func timeZone(_ offset: String) -> TimeZone? {
        guard offset.count == 6, let sign = offset.first, sign == "+" || sign == "-",
              let hours = Int(offset.dropFirst().prefix(2)), let minutes = Int(offset.suffix(2))
        else { return nil }
        return TimeZone(secondsFromGMT: (sign == "-" ? -1 : 1) * (hours * 3600 + minutes * 60))
    }

    /// A position worth putting on a map: finite, in range and not the "no fix" point 0,0.
    public static func isRealPosition(lat: Double, lng: Double) -> Bool {
        // NaN is in no range, so it is rejected too.
        (-90...90).contains(lat) && (-180...180).contains(lng) && (lat != 0 || lng != 0)
    }

    /// EXIF GPS stores absolute values plus a hemisphere letter. (0, 0) means "no fix".
    public static func coordinate(lat: Double?, latRef: String?, lng: Double?, lngRef: String?)
        -> (lat: Double, lng: Double)? {
        guard let lat, let lng else { return nil }
        let latitude = latRef?.uppercased() == "S" ? -abs(lat) : abs(lat)
        let longitude = lngRef?.uppercased() == "W" ? -abs(lng) : abs(lng)
        guard isRealPosition(lat: latitude, lng: longitude) else { return nil }
        return (latitude, longitude)
    }
}
