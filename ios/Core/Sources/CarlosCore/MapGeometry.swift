import Foundation

/// The arithmetic of the trip map, without the map library: the curved route, the camera that
/// frames some points and which stickers are too close to tell apart. Android has the same rules.
public enum MapGeometry {
    /// Width of the whole world at zoom 0, in points.
    private static let tile = 512.0
    private static let maxLat = 85.0511
    private static let bend = 0.16
    /// Segments of each curve of the route.
    public static let steps = 24

    /// Stops closer than this on screen share one sticker.
    public static let groupDistance = 52.0
    /// Closest the camera goes to tell grouped stops apart.
    public static let separateZoom = 17.0

    public struct Camera: Sendable, Equatable {
        public let lat: Double
        public let lng: Double
        public let zoom: Double
    }

    /// Web Mercator, the whole world in 0..1 both ways.
    private static func x(_ lng: Double) -> Double { (lng + 180) / 360 }

    private static func y(_ lat: Double) -> Double {
        let clamped = min(max(lat, -maxLat), maxLat)
        return (1 - log(tan(.pi / 4 + clamped * .pi / 360)) / .pi) / 2
    }

    private static func latitude(_ y: Double) -> Double {
        (2 * atan(exp((1 - 2 * y) * .pi)) - .pi / 2) * 180 / .pi
    }

    private static func wrapped(_ x: Double) -> Double { x - x.rounded(.down) }

    /// One gentle curve from each point to the next, going the short way round: across the date
    /// line the longitudes run past 180 and do not jump. Repeated points add nothing.
    public static func route(_ points: [GeoPoint]) -> [[GeoPoint]] {
        zip(points, points.dropFirst()).compactMap { from, to in
            let lng = to.lng - 360 * ((to.lng - from.lng) / 360).rounded()
            if from.lat == to.lat && from.lng == lng { return nil }
            let ax = x(from.lng), ay = y(from.lat), bx = x(lng), by = y(to.lat)
            let cx = (ax + bx) / 2 - (by - ay) * bend
            let cy = (ay + by) / 2 + (bx - ax) * bend
            var curve = [from]
            for step in 1..<steps {
                let t = Double(step) / Double(steps)
                let u = 1 - t
                curve.append(GeoPoint(
                    lat: latitude(u * u * ay + 2 * u * t * cy + t * t * by),
                    lng: (u * u * ax + 2 * u * t * cx + t * t * bx) * 360 - 180))
            }
            curve.append(GeoPoint(lat: to.lat, lng: lng))
            return curve
        }
    }

    /// The camera that shows every point in a view of `width` by `height`, leaving `padding` on
    /// each side. It takes the smallest arc that holds all the longitudes, so that a trip across
    /// the date line is not framed as the rest of the world. Points on one spot get `closeZoom`.
    public static func frame(
        _ points: [GeoPoint], width: Double, height: Double, padding: Double = 56,
        closeZoom: Double = 13, maxZoom: Double = 15
    ) -> Camera? {
        guard !points.isEmpty else { return nil }
        let xs = points.map { wrapped(x($0.lng)) }.sorted()
        // The widest empty stretch of longitudes is what stays out of view.
        var gap = xs[0] + 1 - xs[xs.count - 1]
        var west = xs[0]
        for index in 1..<xs.count where xs[index] - xs[index - 1] > gap {
            gap = xs[index] - xs[index - 1]
            west = xs[index]
        }
        let spanX = 1 - gap
        let ys = points.map { y($0.lat) }
        let north = ys.min()!, south = ys.max()!
        let spanY = south - north
        var zoom = closeZoom
        if spanX >= 1e-9 || spanY >= 1e-9 {
            let freeWidth = max(width - 2 * padding, 40)
            let freeHeight = max(height - 2 * padding, 40)
            zoom = log2(min(freeWidth / (spanX * tile), freeHeight / (spanY * tile)))
            zoom = min(max(zoom, 0), maxZoom)
        }
        return Camera(
            lat: latitude((south + north) / 2), lng: wrapped(west + spanX / 2) * 360 - 180, zoom: zoom)
    }

    private static func apart(_ a: GeoPoint, _ b: GeoPoint, zoom: Double) -> Double {
        let dx = wrapped(x(a.lng) - x(b.lng))
        return hypot(min(dx, 1 - dx), y(a.lat) - y(b.lat)) * tile * pow(2, zoom)
    }

    /// Indices of `points` that share a sticker at `zoom`. A group forms around the first of its
    /// members, so `order` decides which one shows its picture.
    public static func group(_ points: [GeoPoint], zoom: Double, order: [Int]? = nil) -> [[Int]] {
        var groups: [[Int]] = []
        for index in order ?? Array(points.indices) {
            if let near = groups.firstIndex(where: {
                apart(points[$0[0]], points[index], zoom: zoom) < groupDistance
            }) {
                groups[near].append(index)
            } else {
                groups.append([index])
            }
        }
        return groups
    }

    /// True when coming closer than `zoom` splits these points into more than one sticker.
    public static func separable(_ points: [GeoPoint], zoom: Double) -> Bool {
        zoom < separateZoom - 0.5 && group(points, zoom: separateZoom).count > 1
    }
}
