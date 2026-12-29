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

    func show(_ annotation: StopAnnotation, thumbnail: URL?) {
        setUp()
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
    @Binding var selected: Int?
    @Binding var failed: Bool

    @MainActor
    final class Coordinator: NSObject, @preconcurrency MLNMapViewDelegate {
        var parent: TripMap
        var shownStops: [Stop] = []
        var shownFocus: String?
        private var annotations: [StopAnnotation] = []
        private var routeSource: MLNShapeSource?

        init(_ parent: TripMap) { self.parent = parent }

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
                routeSource?.shape = route()
                frame(map)
            } else if parent.focusDay != shownFocus {
                frame(map)
            }
        }

        private func route() -> MLNPolyline? {
            var points = shownStops.map { CLLocationCoordinate2D(latitude: $0.lat, longitude: $0.lng) }
            guard points.count > 1 else { return nil }
            return MLNPolyline(coordinates: &points, count: UInt(points.count))
        }

        func frame(_ map: MLNMapView) {
            shownFocus = parent.focusDay
            let numbers = Set(shownStops.filter { parent.focusDay == nil || $0.day == parent.focusDay }.map(\.number))
            let targets = annotations.filter { numbers.contains($0.number) }
            // After layout: framing a map without size does nothing useful.
            Task {
                if targets.count == 1 {
                    map.setCenter(targets[0].coordinate, zoomLevel: 14, animated: false)
                } else if targets.count > 1 {
                    map.showAnnotations(
                        targets, edgePadding: UIEdgeInsets(top: 50, left: 45, bottom: 50, right: 45),
                        animated: false, completionHandler: nil)
                }
            }
        }

        func mapView(_ mapView: MLNMapView, didFinishLoading style: MLNStyle) {
            parent.failed = false
            MapStyle.adapt(style)
            let source = MLNShapeSource(identifier: "route", shape: route(), options: nil)
            let layer = MLNLineStyleLayer(identifier: "route-line", source: source)
            layer.lineColor = NSExpression(forConstantValue: UIColor(hex: "#B01E52"))
            layer.lineWidth = NSExpression(forConstantValue: 3)
            layer.lineDashPattern = NSExpression(forConstantValue: [2, 1.5])
            style.addSource(source)
            style.addLayer(layer)
            routeSource = source
            frame(mapView)
        }

        func mapViewDidFailLoadingMap(_ mapView: MLNMapView, withError error: any Error) {
            parent.failed = true
        }

        func mapView(_ mapView: MLNMapView, viewFor annotation: any MLNAnnotation) -> MLNAnnotationView? {
            guard let stop = annotation as? StopAnnotation else { return nil }
            let view = (mapView.dequeueReusableAnnotationView(withIdentifier: "stop") as? PinView)
                ?? PinView(reuseIdentifier: "stop")
            view.show(stop, thumbnail: stop.mediaId.map(parent.thumbnail))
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
        // Somewhere sensible before there is anything to show.
        map.setCenter(CLLocationCoordinate2D(latitude: 40, longitude: -4), zoomLevel: 4, animated: false)
        return map
    }

    func updateUIView(_ map: MLNMapView, context: Context) {
        context.coordinator.parent = self
        context.coordinator.update(map)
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
