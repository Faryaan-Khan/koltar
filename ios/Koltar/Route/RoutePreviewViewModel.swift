import Foundation
import Observation

/// Route preview: fetch closures, ask for the route and up to two alternates, let the user pick.
@MainActor
@Observable
final class RoutePreviewViewModel {
    enum Phase: Equatable {
        case loading
        case loaded
        case failed(messageKey: String)
    }

    let destination: PlaceItem
    private(set) var origin: Coordinate?
    private(set) var phase: Phase = .loading
    private(set) var routes: [RouteCandidate] = []
    private(set) var selectedIndex = 0
    /// False when the closures list could not be fetched, so the route may cross a closed road.
    private(set) var closuresApplied = true
    /// Bumped on every selection so the view can pulse to confirm it.
    private(set) var selectionCount = 0

    @ObservationIgnored private let options: RouteOptionsProviding
    @ObservationIgnored private let fetcher: RouteFetching
    let language: KoltarLanguage

    init(destination: PlaceItem, options: RouteOptionsProviding, fetcher: RouteFetching, language: KoltarLanguage) {
        self.destination = destination
        self.options = options
        self.fetcher = fetcher
        self.language = language
    }

    var selected: RouteCandidate? {
        routes.indices.contains(selectedIndex) ? routes[selectedIndex] : nil
    }

    var canStart: Bool {
        phase == .loaded && selected != nil
    }

    /// Loads routes from `origin`. With no origin, explains why instead of asking the server.
    func load(from origin: Coordinate?, locationDenied: Bool = false) async {
        self.origin = origin
        phase = .loading
        guard let origin else {
            phase = .failed(messageKey: locationDenied ? "permission.location_denied" : "map.waiting_for_location")
            return
        }
        if Island.separates(origin, destination.coordinate) {
            phase = .failed(messageKey: "route.no_road_link")
            return
        }

        // Closures first, so every request avoids reported closed and flooded roads.
        let request = await options.routeOptions(language: language)
        closuresApplied = request.closuresApplied
        do {
            let found = try await fetcher.routes(from: origin, to: destination.coordinate, options: request)
            // The router lists the fastest first; keep it there and cap at two alternates.
            routes = Array(found.prefix(3))
            selectedIndex = 0
            phase = routes.isEmpty ? .failed(messageKey: "route.not_found") : .loaded
        } catch {
            routes = []
            phase = .failed(messageKey: Self.messageKey(for: error))
        }
    }

    func select(_ index: Int) {
        guard routes.indices.contains(index), index != selectedIndex else { return }
        selectedIndex = index
        selectionCount += 1
    }

    func select(routeID: Int) {
        guard let index = routes.firstIndex(where: { $0.id == routeID }) else { return }
        select(index)
    }

    static func messageKey(for error: any Error) -> String {
        guard let failure = error as? RouteFailure else { return "route.failed" }
        switch failure {
        case .noRoute: return "route.not_found"
        case .noRoadLink: return "route.no_road_link"
        case .network, .server: return "route.failed"
        }
    }
}
