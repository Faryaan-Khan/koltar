import Foundation
import Network
import Observation

/// Whether the phone has a usable connection. The map keeps working offline from its tiles.
@MainActor
@Observable
final class Connectivity {
    private(set) var isOffline = false

    @ObservationIgnored private let monitor = NWPathMonitor()
    @ObservationIgnored private var started = false

    func start() {
        guard !started else { return }
        started = true
        monitor.pathUpdateHandler = { [weak self] path in
            let offline = path.status != .satisfied
            Task { @MainActor in self?.isOffline = offline }
        }
        monitor.start(queue: DispatchQueue(label: "mu.koltar.connectivity"))
    }
}
