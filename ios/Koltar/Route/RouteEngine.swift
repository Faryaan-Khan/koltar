import AVFoundation
import Combine
import CoreLocation
@preconcurrency import FerrostarCore
@preconcurrency import FerrostarCoreFFI
import Foundation
import Observation
import os

/// Fetches routes between two points.
@MainActor
protocol RouteFetching: AnyObject {
    func routes(from origin: Coordinate, to destination: Coordinate, options: RouteRequestOptions) async throws -> [RouteCandidate]
}

/// Why a route request failed, mapped to a message in the preview.
enum RouteFailure: Error, Equatable {
    case noRoute
    case noRoadLink
    case network
    /// The routing gateway answered with an error; the key says why (route.blocked_by_closure,
    /// route.outside_coverage, route.no_road_link or route.failed).
    case rejected(messageKey: String)
}

/// Wraps Ferrostar: route requests against Koltar's Valhalla, then turn-by-turn guidance
/// with spoken instructions in the app language.
@MainActor
@Observable
final class RouteEngine: RouteFetching {
    private(set) var navigationState: NavigationState?
    private(set) var isNavigating = false
    private(set) var isMuted = false

    @ObservationIgnored let locationProvider: LocationProviding
    @ObservationIgnored private let config: AppConfig
    @ObservationIgnored private var core: FerrostarCore?
    @ObservationIgnored private var subscriptions = Set<AnyCancellable>()
    @ObservationIgnored private let speech: SpokenInstructionObserver
    @ObservationIgnored private let synthesizer: VoiceSynthesizer
    /// Reads a failed route answer and returns the string key that explains it.
    @ObservationIgnored private let explainRejection: @MainActor (Data) -> String

    init(
        config: AppConfig,
        language: KoltarLanguage,
        locationProvider: LocationProviding,
        explainRejection: @escaping @MainActor (Data) -> String
    ) {
        self.config = config
        self.locationProvider = locationProvider
        self.explainRejection = explainRejection
        let synthesizer = VoiceSynthesizer(language: language)
        self.synthesizer = synthesizer
        speech = SpokenInstructionObserver(synthesizer: synthesizer, isMuted: false)
    }

    // MARK: Routes

    func routes(from origin: Coordinate, to destination: Coordinate, options: RouteRequestOptions) async throws -> [RouteCandidate] {
        if Island.separates(origin, destination) { throw RouteFailure.noRoadLink }

        // Ferrostar takes the extra Valhalla options when the core is built, so each request
        // gets a fresh core with the options of the moment, and its own session, which keeps
        // the answer to read the road numbers from.
        let session = RouteRequestSession()
        let core = try FerrostarCore(
            wellKnownRouteProvider: .valhalla(
                endpointUrl: config.valhallaRouteEndpoint,
                profile: options.profile,
                optionsJson: options.optionsJSON
            ),
            locationProvider: locationProvider,
            navigationControllerConfig: Self.navigationConfig,
            networkSession: session,
            spokenInstructionObserver: speech
        )

        let routes: [Route]
        do {
            routes = try await core.getRoutes(
                initialLocation: UserLocation(clCoordinateLocation2D: origin.clCoordinate),
                waypoints: [Waypoint(coordinate: GeographicCoordinate(cl: destination.clCoordinate), kind: .break)]
            )
        } catch {
            throw failure(for: error)
        }
        guard !routes.isEmpty else { throw RouteFailure.noRoute }
        let roads = session.takeLastBody().map(RouteRoads.fromOSRM) ?? []

        if !isNavigating { self.core = core }
        return routes.enumerated().map { index, route in
            RouteCandidate(
                id: index,
                durationSeconds: route.steps.reduce(0) { $0 + $1.duration },
                distanceMetres: route.distance,
                mainRoad: RouteGeometry.mainRoad(of: zip(
                    RouteRoads.filling(route.steps.map(\.roadName), from: index < roads.count ? roads[index] : nil),
                    route.steps
                ).map { (road: $0, metres: $1.distance) }),
                coordinates: route.geometry.map { Coordinate(latitude: $0.lat, longitude: $0.lng) },
                payload: RouteBox(route)
            )
        }
    }

    // MARK: Guidance

    func startNavigation(on candidate: RouteCandidate) throws {
        guard let core, let route = (candidate.payload as? RouteBox)?.route else { throw RouteFailure.noRoute }
        subscriptions.removeAll()
        core.$state
            .receive(on: DispatchQueue.main)
            .sink { [weak self] state in
                MainActor.assumeIsolated { self?.navigationState = state }
            }
            .store(in: &subscriptions)

        if let simulated = locationProvider as? SimulatedLocationProvider {
            try simulated.setSimulatedRoute(route, resampleDistance: 10)
        }
        try core.startNavigation(route: route)
        isNavigating = true
    }

    func stopNavigation() {
        core?.stopNavigation()
        subscriptions.removeAll()
        navigationState = nil
        isNavigating = false
    }

    func toggleMute() {
        speech.toggleMute()
        isMuted = speech.isMuted
    }

    /// Turn instructions are spoken only in Voice on; Alerts only and Mute keep them silent.
    func setSoundMode(_ mode: SoundMode) {
        let muted = !mode.speaksTurns
        if speech.isMuted != muted { speech.toggleMute() }
        isMuted = speech.isMuted
    }

    /// The voice speaks the app language.
    func setLanguage(_ language: KoltarLanguage) {
        synthesizer.setLanguage(language)
    }

    // MARK: Helpers

    private static var navigationConfig: SwiftNavigationControllerConfig {
        SwiftNavigationControllerConfig(
            waypointAdvance: .waypointWithinRange(100.0),
            stepAdvanceCondition: stepAdvanceDistanceEntryAndExit(
                distanceToEndOfStep: 30,
                distanceAfterEndOfStep: 5,
                minimumHorizontalAccuracy: 32
            ),
            arrivalStepAdvanceCondition: stepAdvanceDistanceToEndOfStep(
                distance: 10,
                minimumHorizontalAccuracy: 32
            ),
            routeDeviationTracking: .staticThreshold(minimumHorizontalAccuracy: 25, maxAcceptableDeviation: 50),
            snappedLocationCourseFiltering: .snapToRoute
        )
    }

    private func failure(for error: any Error) -> RouteFailure {
        if let rejected = error as? RouteRequestSession.Rejected {
            return .rejected(messageKey: explainRejection(rejected.body))
        }
        if error is URLError { return .network }
        // Anything else is an answer Ferrostar could not read as a route.
        return .noRoute
    }
}

/// Loads route requests like URLSession, but turns an answer outside 2xx into an error that
/// keeps the body. Ferrostar's own error for that case carries only the status code, and the
/// body is where the routing gateway says why there is no route.
final class RouteRequestSession: URLRequestLoading, Sendable {
    struct Rejected: Error {
        let statusCode: Int
        let body: Data
    }

    private let session: URLSession
    private let lastBody = OSAllocatedUnfairLock<Data?>(initialState: nil)

    init(session: URLSession = .shared) {
        self.session = session
    }

    func loadData(with urlRequest: URLRequest) async throws -> (Data, URLResponse) {
        let (data, response) = try await session.data(for: urlRequest)
        if let http = response as? HTTPURLResponse, !(200..<300).contains(http.statusCode) {
            throw Rejected(statusCode: http.statusCode, body: data)
        }
        lastBody.withLock { $0 = data }
        return (data, response)
    }

    /// The last route answer this session took, once.
    func takeLastBody() -> Data? {
        lastBody.withLock { body in
            defer { body = nil }
            return body
        }
    }
}

/// Keeps Ferrostar's route value behind a reference so view models stay SDK-free.
final class RouteBox {
    let route: Route
    init(_ route: Route) { self.route = route }
}

/// Speaks Ferrostar's instructions with a voice in the app language, whatever the phone language.
final class VoiceSynthesizer: SpeechSynthesizer {
    private let synthesizer = AVSpeechSynthesizer()
    private var voice: AVSpeechSynthesisVoice?

    init(language: KoltarLanguage) {
        voice = AVSpeechSynthesisVoice(language: language.voiceLanguage)
    }

    func setLanguage(_ language: KoltarLanguage) {
        voice = AVSpeechSynthesisVoice(language: language.voiceLanguage)
    }

    var isSpeaking: Bool { synthesizer.isSpeaking }

    func speak(_ utterance: AVSpeechUtterance) {
        if utterance.voice == nil { utterance.voice = voice }
        synthesizer.speak(utterance)
    }

    @discardableResult
    func stopSpeaking(at boundary: AVSpeechBoundary) -> Bool {
        synthesizer.stopSpeaking(at: boundary)
    }
}
