import CarlosCore
import CoreLocation

/// One-off position, only while the app is in use.
@MainActor
final class LocationProvider {
    private let manager = CLLocationManager()

    func requestPermission() {
        if manager.authorizationStatus == .notDetermined { manager.requestWhenInUseAuthorization() }
    }

    /// The person said no, or the iPhone does not allow it.
    var refused: Bool { manager.authorizationStatus == .denied || manager.authorizationStatus == .restricted }

    /// Nil when there is no permission or no fix within a few seconds.
    func current() async -> (lat: Double, lng: Double)? {
        requestPermission()
        let search = Task { () -> (lat: Double, lng: Double)? in
            do {
                for try await update in CLLocationUpdate.liveUpdates() {
                    if let location = update.location, PhotoMetadata.isRealPosition(
                        lat: location.coordinate.latitude, lng: location.coordinate.longitude) {
                        return (location.coordinate.latitude, location.coordinate.longitude)
                    }
                    if update.authorizationDenied { return nil }
                }
            } catch {}
            return nil
        }
        let timeout = Task {
            try await Task.sleep(for: .seconds(12))
            search.cancel()
        }
        let result = await search.value
        timeout.cancel()
        return result
    }
}
