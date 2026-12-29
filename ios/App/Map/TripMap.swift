import CarlosCore
import MapLibre
import SwiftUI
import UIKit

private enum MapStyle {
    static let url = URL(string: "https://tiles.openfreemap.org/styles/liberty")!

    /// Liberty with the app's paper and water. Layers that the style does not have are skipped.
    @MainActor
    static func adapt(_ style: MLNStyle) {
        if let layer = style.layer(withIdentifier: "background") as? MLNBackgroundStyleLayer {
            layer.backgroundColor = NSExpression(forConstantValue: UIColor(hex: "#EAF2EE"))
        }
        if let layer = style.layer(withIdentifier: "water") as? MLNFillStyleLayer {
            layer.fillColor = NSExpression(forConstantValue: UIColor(hex: "#A9D4E6"))
        }
    }
}

private final class StopAnnotation: MLNPointAnnotation {
    var number = 0
    var mediaId: String?
}

private final class PinView: MLNAnnotationView {
    private let picture = UIImageView(frame: CGRect(x: 0, y: 0, width: 52, height: 52))
    private let badge = UILabel(frame: CGRect(x: 34, y: 34, width: 24, height: 24))

    // No initialiser of its own: MapLibre's `init(reuseIdentifier:)` calls another one, which
    // would be missing in a subclass that declares designated initialisers.
    private func setUp() {
        guard picture.superview == nil else { return }
        frame = CGRect(x: 0, y: 0, width: 58, height: 58)
        picture.contentMode = .scaleAspectFill
        picture.clipsToBounds = true
        picture.layer.cornerRadius = 26
        picture.layer.borderWidth = 3
        picture.layer.borderColor = UIColor.white.cgColor
        picture.tintColor = .white
        picture.backgroundColor = UIColor(hex: "#0B5D53")
        badge.textAlignment = .center
        badge.font = .boldSystemFont(ofSize: 13)
        badge.textColor = .white
        badge.backgroundColor = UIColor(hex: "#B01E52")
        badge.layer.cornerRadius = 12
        badge.clipsToBounds = true
        addSubview(picture)
        addSubview(badge)
        isAccessibilityElement = true
        accessibilityTraits = .button
    }

    /// Invisible until the route reaches this stop.
    func hide() {
        for view in [picture, badge] {
            view.alpha = 0
            view.transform = CGAffineTransform(scaleX: 0.3, y: 0.3)
        }
    }

    func appear(after delay: TimeInterval) {
        UIView.animate(
            springDuration: 0.2, bounce: 0.2, initialSpringVelocity: 0, delay: delay,
            options: [.allowUserInteraction]
        ) {
            for view in [self.picture, self.badge] {
                view.alpha = 1
                view.transform = .identity
            }
        }
    }

    func show(_ annotation: StopAnnotation, thumbnail: URL?) {
        setUp()
        for view in [picture, badge] {
            view.layer.removeAllAnimations()
            view.alpha = 1
            view.transform = .identity
        }
        badge.text = "\(annotation.number)"
        accessibilityLabel = "Parada \(annotation.number). \(annotation.title ?? "")"
        picture.contentMode = .center
        picture.image = UIImage(systemName: "mappin")
        guard let thumbnail else { return }
        let number = annotation.number
        Task {
            guard let image = await ImageLoader.load(thumbnail, maxPixel: 180), badge.text == "\(number)" else { return }
            picture.contentMode = .scaleAspectFill
            picture.image = image
        }
    }
}

/// The trip's route: numbered photo pins joined by a dashed line.
struct TripMap: UIViewRepresentable {
    let stops: [Stop]
    /// Stops of this day are framed; nil frames the whole trip.
    let focusDay: String?
    let thumbnail: (String) -> URL
    /// False with Reduce Motion: no drawing, no camera flight.
    let animated: Bool
    /// Draw the route and drop the pins in order: the first time of each visit.
    let reveal: Bool
    let revealed: () -> Void
    @Binding var selected: Int?
    @Binding var failed: Bool

    /// Line first, then the last pin: 1.2 s in all.
    private static let lineSeconds = MotionTiming.route - 0.2

    @MainActor
    final class Coordinator: NSObject, @preconcurrency MLNMapViewDelegate, UIGestureRecognizerDelegate {
        var parent: TripMap
        var shownStops: [Stop] = []
        var shownFocus: String?
        private var annotations: [StopAnnotation] = []
        private var routeSource: MLNShapeSource?
        /// The reveal has not finished: pins not reached yet are hidden.
        private var waiting = false
        private var started: Date?
        private var revealTask: Task<Void, Never>?

        init(_ parent: TripMap) { self.parent = parent }

        /// Called once, before the map has anything.
        func prepareReveal() {
            guard parent.reveal, !parent.stops.isEmpty else { return }
            waiting = true
            parent.revealed()
            // Without a map style (no connection, slow network) the pins still show up soon.
            revealTask = Task { [weak self] in
                try? await Task.sleep(for: .seconds(1.5))
                if !Task.isCancelled { self?.finishReveal() }
            }
        }

        private var geography: RouteReveal {
            RouteReveal(points: shownStops.map { GeoPoint(lat: $0.lat, lng: $0.lng) })
        }

        private func startReveal(_ map: MLNMapView) {
            revealTask?.cancel()
            let start = Date()
            started = start
            let route = geography
            for annotation in annotations {
                (map.view(for: annotation) as? PinView)?.appear(after: delay(of: annotation, in: route))
            }
            revealTask = Task { [weak self] in
                while !Task.isCancelled {
                    let elapsed = Date().timeIntervalSince(start)
                    if elapsed >= TripMap.lineSeconds { break }
                    self?.routeSource?.shape = Self.line(route.path(elapsed / TripMap.lineSeconds))
                    try? await Task.sleep(for: .milliseconds(16))
                }
                if Task.isCancelled { return }
                self?.routeSource?.shape = Self.line(route.points)
                // The last pin lands after the line.
                try? await Task.sleep(for: .seconds(MotionTiming.route - TripMap.lineSeconds))
                if !Task.isCancelled { self?.waiting = false }
            }
        }

        private func delay(of annotation: StopAnnotation, in route: RouteReveal) -> TimeInterval {
            guard let index = shownStops.firstIndex(where: { $0.number == annotation.number }) else { return 0 }
            let elapsed = started.map { Date().timeIntervalSince($0) } ?? 0
            return max(route.arrival(index) * TripMap.lineSeconds - elapsed, 0)
        }

        /// Shows everything at once.
        func finishReveal() {
            guard waiting else { return }
            waiting = false
            revealTask?.cancel()
            routeSource?.shape = route()
            for annotation in annotations {
                (map?.view(for: annotation) as? PinView)?.appear(after: 0)
            }
        }

        func cancel() {
            revealTask?.cancel()
        }

        /// A touch completes the entrance; the map still receives it.
        @objc func touched(_ gesture: UIGestureRecognizer) {
            finishReveal()
        }

        func gestureRecognizer(
            _ gestureRecognizer: UIGestureRecognizer,
            shouldRecognizeSimultaneouslyWith otherGestureRecognizer: UIGestureRecognizer
        ) -> Bool {
            true
        }

        weak var map: MLNMapView?

        func update(_ map: MLNMapView) {
            if parent.stops != shownStops {
                if !annotations.isEmpty { map.removeAnnotations(annotations) }
                shownStops = parent.stops
                annotations = shownStops.map { stop in
                    let annotation = StopAnnotation()
                    annotation.coordinate = CLLocationCoordinate2D(latitude: stop.lat, longitude: stop.lng)
                    annotation.number = stop.number
                    annotation.mediaId = stop.photoMediaIds.first
                    annotation.title = stop.name ?? CalendarDay.short(stop.day)
                    return annotation
                }
                if !annotations.isEmpty { map.addAnnotations(annotations) }
                routeSource?.shape = waiting ? nil : route()
                frame(map, animated: false)
            } else if parent.focusDay != shownFocus {
                finishReveal()
                frame(map, animated: parent.animated)
            }
        }

        private static func line(_ path: [GeoPoint]) -> MLNPolyline? {
            var points = path.map { CLLocationCoordinate2D(latitude: $0.lat, longitude: $0.lng) }
            guard points.count > 1 else { return nil }
            return MLNPolyline(coordinates: &points, count: UInt(points.count))
        }

        private func route() -> MLNPolyline? { Self.line(geography.points) }

        /// Frames the stops of the chosen day; flies there when `animated`.
        func frame(_ map: MLNMapView, animated: Bool) {
            shownFocus = parent.focusDay
            let targets = shownStops.filter { parent.focusDay == nil || $0.day == parent.focusDay }
            guard let first = targets.first else { return }
            var south = first.lat, north = first.lat, west = first.lng, east = first.lng
            for stop in targets {
                south = min(south, stop.lat)
                north = max(north, stop.lat)
                west = min(west, stop.lng)
                east = max(east, stop.lng)
            }
            // A single stop, or stops on top of each other, still need some surroundings.
            let margin = max(0.008 - (north - south), 0) / 2
            let bounds = MLNCoordinateBoundsMake(
                CLLocationCoordinate2D(latitude: south - margin, longitude: west - margin),
                CLLocationCoordinate2D(latitude: north + margin, longitude: east + margin))
            // After layout: framing a map without size does nothing useful.
            Task {
                let camera = map.cameraThatFitsCoordinateBounds(
                    bounds, edgePadding: UIEdgeInsets(top: 50, left: 45, bottom: 50, right: 45))
                if animated {
                    map.fly(to: camera, withDuration: MotionTiming.camera, completionHandler: nil)
                } else {
                    map.setCamera(camera, animated: false)
                }
            }
        }

        func mapView(_ mapView: MLNMapView, didFinishLoading style: MLNStyle) {
            parent.failed = false
            MapStyle.adapt(style)
            let source = MLNShapeSource(identifier: "route", shape: waiting ? nil : route(), options: nil)
            let layer = MLNLineStyleLayer(identifier: "route-line", source: source)
            layer.lineColor = NSExpression(forConstantValue: UIColor(hex: "#B01E52"))
            layer.lineWidth = NSExpression(forConstantValue: 3)
            layer.lineDashPattern = NSExpression(forConstantValue: [2, 1.5])
            style.addSource(source)
            style.addLayer(layer)
            routeSource = source
            frame(mapView, animated: false)
            if waiting { startReveal(mapView) }
        }

        func mapViewDidFailLoadingMap(_ mapView: MLNMapView, withError error: any Error) {
            parent.failed = true
            finishReveal()
        }

        func mapView(_ mapView: MLNMapView, viewFor annotation: any MLNAnnotation) -> MLNAnnotationView? {
            guard let stop = annotation as? StopAnnotation else { return nil }
            let view = (mapView.dequeueReusableAnnotationView(withIdentifier: "stop") as? PinView)
                ?? PinView(reuseIdentifier: "stop")
            view.show(stop, thumbnail: stop.mediaId.map(parent.thumbnail))
            if waiting {
                view.hide()
                if started != nil { view.appear(after: delay(of: stop, in: geography)) }
            }
            return view
        }

        func mapView(_ mapView: MLNMapView, didSelect annotation: any MLNAnnotation) {
            parent.selected = (annotation as? StopAnnotation)?.number
        }
    }

    func makeCoordinator() -> Coordinator { Coordinator(self) }

    func makeUIView(context: Context) -> MLNMapView {
        let map = MLNMapView(frame: CGRect(x: 0, y: 0, width: 300, height: 300), styleURL: MapStyle.url)
        map.delegate = context.coordinator
        context.coordinator.map = map
        // Somewhere sensible before there is anything to show.
        map.setCenter(CLLocationCoordinate2D(latitude: 40, longitude: -4), zoomLevel: 4, animated: false)
        context.coordinator.prepareReveal()
        for gesture in [UITapGestureRecognizer(), UIPanGestureRecognizer()] {
            gesture.addTarget(context.coordinator, action: #selector(Coordinator.touched(_:)))
            gesture.cancelsTouchesInView = false
            gesture.delegate = context.coordinator
            map.addGestureRecognizer(gesture)
        }
        return map
    }

    func updateUIView(_ map: MLNMapView, context: Context) {
        context.coordinator.parent = self
        context.coordinator.update(map)
    }

    static func dismantleUIView(_ map: MLNMapView, coordinator: Coordinator) {
        coordinator.cancel()
    }
}

/// Tap to choose a point.
struct PointPickerMap: UIViewRepresentable {
    @Binding var coordinate: CLLocationCoordinate2D?
    let start: CLLocationCoordinate2D?
    let recentre: Int

    @MainActor
    final class Coordinator: NSObject, @preconcurrency MLNMapViewDelegate {
        var parent: PointPickerMap
        var recentred = 0
        private var marker: MLNPointAnnotation?

        init(_ parent: PointPickerMap) { self.parent = parent }

        @objc func tapped(_ gesture: UITapGestureRecognizer) {
            guard let map = gesture.view as? MLNMapView else { return }
            let point = map.convert(gesture.location(in: map), toCoordinateFrom: map)
            parent.coordinate = point
            place(point, on: map)
        }

        func place(_ point: CLLocationCoordinate2D?, on map: MLNMapView) {
            if let marker { map.removeAnnotation(marker) }
            marker = nil
            guard let point else { return }
            let annotation = MLNPointAnnotation()
            annotation.coordinate = point
            map.addAnnotation(annotation)
            marker = annotation
        }

        func mapView(_ mapView: MLNMapView, didFinishLoading style: MLNStyle) {
            MapStyle.adapt(style)
        }
    }

    func makeCoordinator() -> Coordinator { Coordinator(self) }

    func makeUIView(context: Context) -> MLNMapView {
        let map = MLNMapView(frame: CGRect(x: 0, y: 0, width: 300, height: 280), styleURL: MapStyle.url)
        map.delegate = context.coordinator
        if let start {
            map.setCenter(start, zoomLevel: 14, animated: false)
        } else {
            map.setCenter(CLLocationCoordinate2D(latitude: 40, longitude: -4), zoomLevel: 4, animated: false)
        }
        let tap = UITapGestureRecognizer(target: context.coordinator, action: #selector(Coordinator.tapped(_:)))
        for case let existing as UITapGestureRecognizer in map.gestureRecognizers ?? []
        where existing.numberOfTapsRequired > 1 {
            tap.require(toFail: existing)
        }
        map.addGestureRecognizer(tap)
        map.accessibilityLabel = "Mapa para elegir el punto"
        context.coordinator.place(coordinate, on: map)
        return map
    }

    func updateUIView(_ map: MLNMapView, context: Context) {
        context.coordinator.parent = self
        if context.coordinator.recentred != recentre, let coordinate {
            context.coordinator.recentred = recentre
            context.coordinator.place(coordinate, on: map)
            map.setCenter(coordinate, zoomLevel: 15, animated: true)
        }
    }
}
