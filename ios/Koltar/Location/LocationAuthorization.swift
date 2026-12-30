import CoreLocation
import Observation

/// Tracks location permission. The iOS permission alert only appears after the user taps
/// Allow on Koltar's own explanation screen.
@MainActor
@Observable
final class LocationAuthorization: NSObject {
    enum Status: Equatable, Sendable {
        case notDetermined
        case allowed
        case denied
        case restricted

        init(_ status: CLAuthorizationStatus) {
            switch status {
            case .authorizedAlways, .authorizedWhenInUse: self = .allowed
            case .denied: self = .denied
            case .restricted: self = .restricted
            case .notDetermined: self = .notDetermined
            @unknown default: self = .notDetermined
            }
        }
    }

    private(set) var status: Status
    /// Set once the user has seen Koltar's explanation, so "Not now" is remembered for this launch.
    var hasAnsweredExplanation = false

    @ObservationIgnored private let manager: CLLocationManager

    override init() {
        let manager = CLLocationManager()
        self.manager = manager
        status = Status(manager.authorizationStatus)
        super.init()
        manager.delegate = self
    }

    var needsExplanation: Bool {
        status == .notDetermined && !hasAnsweredExplanation
    }

    func requestWhenInUse() {
        hasAnsweredExplanation = true
        manager.requestWhenInUseAuthorization()
    }

    func declineForNow() {
        hasAnsweredExplanation = true
    }

    /// Last position iOS knows, used to bias search before navigation starts.
    var lastKnownCoordinate: Coordinate? {
        guard status == .allowed, let location = manager.location else { return nil }
        return Coordinate(location.coordinate)
    }

    /// The last fix iOS has for the phone, with its accuracy, speed and course.
    var lastLocation: CLLocation? {
        guard status == .allowed else { return nil }
        return manager.location
    }

    /// When iOS last had a position for the phone.
    var lastFixDate: Date? {
        guard status == .allowed else { return nil }
        return manager.location?.timestamp
    }
}

extension LocationAuthorization: CLLocationManagerDelegate {
    nonisolated func locationManagerDidChangeAuthorization(_ manager: CLLocationManager) {
        let newStatus = Status(manager.authorizationStatus)
        // The manager was created on the main thread, so its delegate is called there.
        MainActor.assumeIsolated {
            status = newStatus
        }
    }
}
