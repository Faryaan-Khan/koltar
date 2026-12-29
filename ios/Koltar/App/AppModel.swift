import CoreLocation
@preconcurrency import FerrostarCore
@preconcurrency import FerrostarCoreFFI
import Foundation
import Observation

/// App-wide state: which screen is showing, the services, and the flow from search to guidance.
@MainActor
@Observable
final class AppModel {
    /// System sheets. The route preview is a panel over the map, not a sheet, so the map,
    /// its attribution and the route labels stay in view.
    enum Sheet: String, Identifiable {
        case search
        var id: String { rawValue }
    }

    let config: AppConfig
    let language: KoltarLanguage
    let permission: LocationAuthorization
    let recents: RecentPlacesStore

    var sheet: Sheet?
    private(set) var search: SearchViewModel?
    private(set) var preview: RoutePreviewViewModel?
    private(set) var engine: RouteEngine?
    private(set) var isNavigating = false
    /// Reported closures and flooded areas, drawn on the map. Empty when they could not be fetched.
    private(set) var closures: [ClosureDrawing] = []
    /// Message shown over the map when something could not start, as a string key.
    var notice: String?

    @ObservationIgnored private let shared: SharedServices
    @ObservationIgnored private let simulateDrive: Bool

    init(config: AppConfig, language: KoltarLanguage = .current, defaults: UserDefaults = .standard) {
        self.config = config
        self.language = language
        permission = LocationAuthorization()
        recents = RecentPlacesStore(defaults: defaults)
        shared = SharedServices(config: config)
        #if DEBUG
        // Launch argument "-KoltarSimulatedDrive YES" drives a simulated car from Port Louis.
        simulateDrive = defaults.bool(forKey: "KoltarSimulatedDrive")
        #else
        simulateDrive = false
        #endif
    }

    // MARK: Location

    var canUseLocation: Bool {
        simulateDrive || permission.status == .allowed
    }

    /// Builds the routing engine once location may be used.
    func prepareEngineIfAllowed() {
        guard engine == nil, canUseLocation else { return }
        let provider: LocationProviding
        if simulateDrive {
            let simulated = SimulatedLocationProvider(coordinate: Coordinate.portLouis.clCoordinate)
            simulated.warpFactor = 2
            provider = simulated
        } else {
            provider = CoreLocationProvider(activityType: .automotiveNavigation, allowBackgroundLocationUpdates: true)
        }
        engine = RouteEngine(
            config: config,
            language: language,
            locationProvider: provider,
            explainRejection: { SharedServices.routeErrorKey(body: $0) }
        )
    }

    var currentCoordinate: Coordinate? {
        if let location = engine?.locationProvider.lastLocation {
            return Coordinate(latitude: location.coordinates.lat, longitude: location.coordinates.lng)
        }
        return permission.lastKnownCoordinate
    }

    /// Waits up to three seconds for a first fix when none is known yet.
    private func originForRoute() async -> Coordinate? {
        if let known = currentCoordinate { return known }
        guard let engine else { return nil }
        engine.locationProvider.startUpdating()
        defer { if !isNavigating { engine.locationProvider.stopUpdating() } }
        for _ in 0..<15 {
            try? await Task.sleep(for: .milliseconds(200))
            if let coordinate = currentCoordinate { return coordinate }
        }
        return nil
    }

    // MARK: Closures

    /// Fetches the closures to draw. Routes do not depend on this list: the routing
    /// gateway avoids closures itself.
    func refreshClosures() async {
        closures = await shared.closureAreas()
    }

    // MARK: Search

    func openSearch() {
        if search == nil {
            search = SearchViewModel(
                searcher: shared,
                recents: recents,
                language: language,
                near: { [weak self] in self?.currentCoordinate }
            )
        }
        sheet = .search
    }

    // MARK: Route preview

    func showRoute(to place: PlaceItem) {
        recents.add(place)
        search?.clear()
        prepareEngineIfAllowed()
        let fetcher: RouteFetching = engine ?? UnavailableRouteFetcher()
        let model = RoutePreviewViewModel(destination: place, options: shared, fetcher: fetcher, language: language)
        preview = model
        sheet = nil
        Task {
            let origin = await originForRoute()
            await model.load(from: origin, locationDenied: permission.status == .denied)
        }
        Task { await refreshClosures() }
    }

    func retryRoute() {
        guard let place = preview?.destination else { return }
        showRoute(to: place)
    }

    func closeRoute() {
        preview = nil
    }

    // MARK: Guidance

    func startNavigation() {
        guard let engine, let route = preview?.selected else { return }
        do {
            try engine.startNavigation(on: route)
            sheet = nil
            isNavigating = true
        } catch {
            notice = "route.failed"
        }
    }

    func endNavigation() {
        engine?.stopNavigation()
        isNavigating = false
        preview = nil
    }
}

/// Used when location is off: the preview explains why instead of fetching.
@MainActor
private final class UnavailableRouteFetcher: RouteFetching {
    func routes(from _: Coordinate, to _: Coordinate, options _: RouteRequestOptions) async throws -> [RouteCandidate] {
        throw RouteFailure.noRoute
    }
}
