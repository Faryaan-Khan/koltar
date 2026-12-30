import CoreLocation
@preconcurrency import FerrostarCore
@preconcurrency import FerrostarCoreFFI
import Foundation
import Observation

/// App-wide state: which screen is showing, the services, and the flow from search to guidance.
@MainActor
@Observable
final class AppModel {
    /// Full-height sheets over the map. The route preview and the menu are panels over the
    /// map, not sheets, so the map, its attribution and the route labels stay in view.
    enum Sheet: String, Identifiable {
        case search
        case savedPlaces
        case settings
        case help
        case about
        case routeList
        var id: String { rawValue }
    }

    let config: AppConfig
    let permission: LocationAuthorization
    let recents: RecentPlacesStore
    let saved: SavedPlacesStore
    let settings: AppSettings
    let connectivity = Connectivity()
    let glassConditions = GlassConditionsMonitor()
    /// The current tiles release's map packs, kept on the phone over Wi-Fi.
    let mapPacks = MapPackStore()
    /// Nil while no report sender is configured; Report is then not offered.
    let reports: ReportFlowModel?

    private(set) var language: KoltarLanguage
    var sheet: Sheet?
    var isMenuOpen = false
    private(set) var search: SearchViewModel?
    /// Set while search is picking the place for Home or Work.
    private(set) var choosingShortcut: SavedPlacesStore.Role?
    /// Set while search is picking a place to add to the favourites.
    private(set) var addingFavourite = false
    private(set) var preview: RoutePreviewViewModel?
    private(set) var engine: RouteEngine?
    private(set) var isNavigating = false
    /// Drive times to Home and Work from here, in minutes, when they could be worked out.
    private(set) var shortcutMinutes: [SavedPlacesStore.Role: Int] = [:]
    /// Reported closures and flooded areas, drawn on the map. Empty when they could not be fetched.
    private(set) var closures: [ClosureDrawing] = []
    /// Message shown over the map when something could not start, as a string key.
    var notice: String?

    @ObservationIgnored private let shared: SharedServices
    @ObservationIgnored private let simulateDrive: Bool
    @ObservationIgnored private var shortcutsCheckedAt: Date?

    init(config: AppConfig, defaults: UserDefaults = .standard) {
        self.config = config
        permission = LocationAuthorization()
        recents = RecentPlacesStore(defaults: defaults)
        saved = SavedPlacesStore(defaults: defaults)
        let settings = AppSettings(defaults: defaults)
        self.settings = settings
        language = settings.languageOverride ?? .system
        L10n.use(settings.languageOverride)
        let shared = SharedServices(config: config)
        self.shared = shared
        #if DEBUG
        // Launch argument "-KoltarSimulatedDrive YES" drives a simulated car from Port Louis.
        simulateDrive = defaults.bool(forKey: "KoltarSimulatedDrive")
        // Launch argument "-KoltarPreviewReports YES" offers Report with a sender that keeps
        // everything on the phone; otherwise Report goes to the backend when one is configured.
        if defaults.bool(forKey: "KoltarPreviewReports") {
            reports = ReportFlowModel(sender: PreviewReportSender())
        } else if !config.usesPlaceholders {
            reports = ReportFlowModel(sender: shared.reportSender)
        } else {
            reports = nil
        }
        #else
        simulateDrive = false
        // Release builds offer Report once driver sign-in gives the backend its tokens.
        reports = nil
        #endif
    }

    // MARK: Map packs

    /// Reads the current tiles release and fetches its packs when they are out of date.
    func refreshMapPacks() async {
        let shared = shared
        let url = config.tilesManifestURL
        await mapPacks.update { try await shared.tilesManifest(url: url) }
    }

    // MARK: Language

    /// Switches the app's text, map labels and voice to `language` (nil follows iOS).
    func setLanguage(_ choice: KoltarLanguage?) {
        settings.languageOverride = choice
        L10n.use(choice)
        language = choice ?? .system
        search = nil
        engine?.setLanguage(language)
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
        let engine = RouteEngine(
            config: config,
            language: language,
            locationProvider: provider,
            explainRejection: { SharedServices.routeErrorKey(body: $0) }
        )
        engine.setSoundMode(settings.sound)
        self.engine = engine
    }

    var currentCoordinate: Coordinate? {
        if let location = engine?.locationProvider.lastLocation {
            return Coordinate(latitude: location.coordinates.lat, longitude: location.coordinates.lng)
        }
        return permission.lastKnownCoordinate
    }

    /// Minutes since the last position fix, when there is one.
    func fixAgeMinutes(now: Date = .now) -> Int? {
        let timestamp = engine?.locationProvider.lastLocation?.timestamp ?? permission.lastFixDate
        guard let timestamp else { return nil }
        return Int(now.timeIntervalSince(timestamp) / 60)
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

    func openSearch(choosing role: SavedPlacesStore.Role? = nil, addingFavourite: Bool = false) {
        if search == nil {
            search = SearchViewModel(
                searcher: shared,
                recents: recents,
                language: language,
                near: { [weak self] in self?.currentCoordinate }
            )
        }
        choosingShortcut = role
        self.addingFavourite = role == nil && addingFavourite
        isMenuOpen = false
        sheet = .search
    }

    /// Opens a full-height sheet from the menu.
    func openFromMenu(_ sheet: Sheet) {
        isMenuOpen = false
        self.sheet = sheet
    }

    /// A place picked in search: saved as Home or Work, or added to the favourites, when search
    /// was opened for that, otherwise the route preview opens.
    func choose(_ place: PlaceItem) {
        if let role = choosingShortcut {
            saved.set(place, for: role)
            choosingShortcut = nil
            sheet = nil
            shortcutsCheckedAt = nil
            Task { await refreshShortcutTimes() }
            return
        }
        if addingFavourite {
            saved.addFavourite(place)
            addingFavourite = false
            sheet = .savedPlaces
            return
        }
        showRoute(to: place)
    }

    /// Home or Work tapped on the map: the route when it is set, otherwise search to set it.
    func openShortcut(_ role: SavedPlacesStore.Role) {
        if let place = saved.place(for: role) {
            showRoute(to: place)
        } else {
            openSearch(choosing: role)
        }
    }

    /// Works out the drive time to Home and Work, at most every five minutes.
    func refreshShortcutTimes(now: Date = .now) async {
        if let checked = shortcutsCheckedAt, now.timeIntervalSince(checked) < 300 { return }
        guard !connectivity.isOffline, let origin = currentCoordinate else { return }
        prepareEngineIfAllowed()
        guard let engine else { return }
        shortcutsCheckedAt = now
        let options = shared.routeOptions(language: language)
        for role in SavedPlacesStore.Role.allCases {
            guard let place = saved.place(for: role) else {
                shortcutMinutes[role] = nil
                continue
            }
            let fastest = try? await engine.routes(from: origin, to: place.coordinate, options: options).first
            shortcutMinutes[role] = fastest.map { Int(($0.durationSeconds / 60).rounded()) }
        }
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
        isMenuOpen = false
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

    func setSoundMode(_ mode: SoundMode) {
        settings.sound = mode
        engine?.setSoundMode(mode)
    }

    // MARK: Reports

    /// Sends a report from the car's latest fix, with the road it is on when known.
    func report(_ kind: ReportKind) {
        guard let reports else { return }
        guard let fix = reportFix() else {
            notice = "nogps_report_needs_fix"
            return
        }
        reports.send(kind, fix: fix, road: engine?.navigationState?.currentRoadName)
    }

    /// The fix a report goes out with: the engine's last position, else the last one iOS has.
    /// The heading comes from the course, or from the route when the phone gives none.
    private func reportFix() -> ReportFix? {
        var fix: ReportFix
        if let location = engine?.locationProvider.lastLocation ?? engine?.navigationState?.preferredUserLocation {
            fix = ReportFix(
                coordinate: Coordinate(latitude: location.coordinates.lat, longitude: location.coordinates.lng),
                accuracyMeters: location.horizontalAccuracy,
                speedKph: location.speed.map { $0.value * 3.6 },
                headingDegrees: location.courseOverGround.map { Double($0.degrees) },
                takenAt: location.timestamp
            )
        } else if let location = permission.lastLocation, location.horizontalAccuracy >= 0 {
            fix = ReportFix(
                coordinate: Coordinate(location.coordinate),
                accuracyMeters: location.horizontalAccuracy,
                speedKph: location.speed >= 0 ? location.speed * 3.6 : nil,
                headingDegrees: location.course >= 0 ? location.course : nil,
                takenAt: location.timestamp
            )
        } else {
            return nil
        }
        if fix.headingDegrees == nil, isNavigating, let line = preview?.selected?.coordinates {
            fix.headingDegrees = TowardsPlaces.heading(along: line, near: fix.coordinate)
        }
        return fix
    }
}

/// Used when location is off: the preview explains why instead of fetching.
@MainActor
private final class UnavailableRouteFetcher: RouteFetching {
    func routes(from _: Coordinate, to _: Coordinate, options _: RouteRequestOptions) async throws -> [RouteCandidate] {
        throw RouteFailure.noRoute
    }
}
