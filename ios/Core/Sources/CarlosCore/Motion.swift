/// Lengths in seconds from docs/animaciones.md. The curves live in the app.
public enum MotionTiming {
    public static let photo = 0.45
    public static let tape = 0.15
    public static let note = 0.35
    public static let stamp = 0.30
    public static let expense = 0.40
    public static let page = 0.30
    public static let route = 1.2
    public static let camera = 0.70
    public static let field = 0.12
    public static let recap = 0.9
    public static let recapDrop = 0.40
    public static let card = 0.40
    public static let press = 0.15
    public static let remove = 0.25
    /// Lets a closing sheet uncover what has just been added.
    public static let afterSheet = 0.30
}

public enum Stagger {
    /// Start of the item `index` of `count`, so that the first starts at once and the last one,
    /// which lasts `item`, ends exactly at `total`.
    public static func delay(index: Int, count: Int, total: Double, item: Double) -> Double {
        guard count > 1, total > item else { return 0 }
        let position = min(max(index, 0), count - 1)
        return (total - item) * Double(position) / Double(count - 1)
    }
}

public enum CountUp {
    /// The amount to show while an animation moves `animated` towards `target`. It is the exact
    /// target as soon as the two are less than half a unit apart.
    public static func display(_ animated: Double, target: Int64) -> Int64 {
        guard animated.isFinite, abs(animated - Double(target)) >= 0.5, abs(animated) < 9e15 else { return target }
        return Int64(animated.rounded())
    }
}

/// What has already been animated during the current visit to a trip, so that nothing replays
/// on scroll, rotation or return.
public struct MotionMemory: Sendable {
    /// False shows every final state at once (screenshots).
    public var enabled = true
    private var fresh: Set<String> = []
    private var played: Set<String> = []
    private var totals: [String: Int64] = [:]

    public init() {}

    public mutating func startVisit() {
        fresh = []
        played = []
        totals = [:]
    }

    /// Entries that exist now and did not before are waiting for their entrance.
    public mutating func added(before: Set<String>, after: Set<String>) {
        fresh.formUnion(after.subtracting(before))
        fresh.formIntersection(after)
    }

    public func isFresh(_ id: String) -> Bool { enabled && fresh.contains(id) }

    public mutating func entered(_ id: String) { fresh.remove(id) }

    public func shouldPlay(_ key: String) -> Bool { enabled && !played.contains(key) }

    public mutating func markPlayed(_ key: String) { played.insert(key) }

    /// The total shown last time, or `current` when there is nothing to count from.
    public func previousTotal(_ key: String, current: Int64) -> Int64 {
        enabled ? totals[key] ?? current : current
    }

    public mutating func showTotal(_ key: String, _ value: Int64) { totals[key] = value }

    /// The things of a trip that have an entrance.
    public static func entryIds(_ state: TripState) -> Set<String> {
        var ids = Set(state.photos.map(\.id))
        ids.formUnion(state.notes.map(\.id))
        ids.formUnion(state.places.map(\.id))
        ids.formUnion(state.expenses.map(\.id))
        return ids
    }
}

public struct GeoPoint: Sendable, Hashable {
    public var lat: Double
    public var lng: Double

    public init(lat: Double, lng: Double) {
        self.lat = lat
        self.lng = lng
    }
}

/// A route drawn progressively at constant speed. Flat distances are enough for drawing.
public struct RouteReveal: Sendable {
    public let points: [GeoPoint]
    /// Distance from the start to each point.
    private let travelled: [Double]

    public init(points: [GeoPoint]) {
        self.points = points
        var total = 0.0
        var sums: [Double] = []
        for (index, point) in points.enumerated() {
            if index > 0 {
                let last = points[index - 1]
                let lat = point.lat - last.lat
                let lng = point.lng - last.lng
                total += (lat * lat + lng * lng).squareRoot()
            }
            sums.append(total)
        }
        travelled = sums
    }

    /// When, from 0 to 1, the line reaches the point `index`.
    public func arrival(_ index: Int) -> Double {
        guard points.indices.contains(index), let total = travelled.last, total > 0 else { return 0 }
        return travelled[index] / total
    }

    /// The part of the route drawn at `fraction`: whole points and the tip of the current leg.
    public func path(_ fraction: Double) -> [GeoPoint] {
        guard let total = travelled.last, total > 0, fraction < 1 else { return points }
        let distance = max(fraction, 0) * total
        var result = [points[0]]
        for index in 1..<points.count {
            if travelled[index] <= distance {
                result.append(points[index])
                continue
            }
            let leg = travelled[index] - travelled[index - 1]
            let part = leg > 0 ? (distance - travelled[index - 1]) / leg : 0
            let from = points[index - 1]
            let to = points[index]
            result.append(GeoPoint(
                lat: from.lat + (to.lat - from.lat) * part, lng: from.lng + (to.lng - from.lng) * part))
            break
        }
        return result
    }
}
