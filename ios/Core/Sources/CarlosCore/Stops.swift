import Foundation

/// A spot on the map: photos and places of one day that are close to each other.
public struct Stop: Sendable, Hashable, Identifiable {
    public var number: Int
    public var dayNumber: Int
    public var day: String
    public var lat: Double
    public var lng: Double
    public var name: String?
    public var photoMediaIds: [String]
    public var time: Int64
    public var id: Int { number }
}

public enum Stops {
    static let sameStopMetres = 350.0
    private static let earthRadiusMetres = 6_371_000.0

    private struct Point {
        var day: String
        var time: Int64
        var lat: Double
        var lng: Double
        var mediaId: String?
        var name: String?
    }

    /// Stops in chronological order, which is also the order of the route line.
    public static func of(_ state: TripState) -> [Stop] {
        var points: [Point] = state.photos.compactMap { record in
            let photo = record.value
            guard let lat = photo.lat, let lng = photo.lng else { return nil }
            return Point(day: photo.day, time: photo.takenAt, lat: lat, lng: lng, mediaId: photo.mediaId)
        }
        points += state.places.map {
            Point(day: $0.value.day, time: $0.value.visitedAt, lat: $0.value.lat, lng: $0.value.lng,
                  name: $0.value.name)
        }
        // Another phone may send positions that no map can show.
        points.removeAll { !PhotoMetadata.isRealPosition(lat: $0.lat, lng: $0.lng) }
        var result: [Stop] = []
        for (day, ofDay) in Dictionary(grouping: points, by: \.day).sorted(by: { $0.key < $1.key }) {
            var groups: [[Point]] = []
            for point in ofDay.sorted(by: { $0.time < $1.time }) {
                if let index = groups.firstIndex(where: { metres($0[0], point) <= sameStopMetres }) {
                    groups[index].append(point)
                } else {
                    groups.append([point])
                }
            }
            for group in groups {
                result.append(Stop(
                    number: result.count + 1,
                    dayNumber: (state.days.firstIndex(of: day) ?? 0) + 1,
                    day: day, lat: group[0].lat, lng: group[0].lng,
                    name: group.lazy.compactMap(\.name).first,
                    photoMediaIds: group.compactMap(\.mediaId),
                    time: group[0].time))
            }
        }
        return result
    }

    private static func metres(_ a: Point, _ b: Point) -> Double {
        let lat1 = a.lat * .pi / 180
        let lat2 = b.lat * .pi / 180
        let dLat = lat2 - lat1
        let dLng = (b.lng - a.lng) * .pi / 180
        let h = sin(dLat / 2) * sin(dLat / 2) + cos(lat1) * cos(lat2) * sin(dLng / 2) * sin(dLng / 2)
        return 2 * earthRadiusMetres * asin(min(1, sqrt(h)))
    }
}
