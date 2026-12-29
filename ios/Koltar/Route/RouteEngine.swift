import AVFoundation
import Combine
import CoreLocation
@preconcurrency import FerrostarCore
@preconcurrency import FerrostarCoreFFI
import Foundation
import Observation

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
    case server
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

    init(config: AppConfig, language: KoltarLanguage, locationProvider: LocationProviding) {
        self.config = config
        self.locationProvider = locationProvider
        speech = SpokenInstructionObserver(
            synthesizer: VoiceSynthesizer(language: language),
            isMuted: false
        )
    }

    // MARK: Routes

    func routes(from origin: Coordinate, to destination: Coordinate, options: RouteRequestOptions) async throws -> [RouteCandidate] {
        if Island.separates(origin, destination) { throw RouteFailure.noRoadLink }

        // Ferrostar takes the extra Valhalla options when the core is built, and the
        // closures change between requests, so each request gets a fresh core.
        let core = try FerrostarCore(
            wellKnownRouteProvider: .valhalla(
                endpointUrl: config.valhallaRouteEndpoint,
                profile: options.profile,
                optionsJson: options.optionsJSON
            ),
            locationProvider: locationProvider,
            navigationControllerConfig: Self.navigationConfig,
            spokenInstructionObserver: speech
        )

        let routes: [Route]
        do {
            routes = try await core.getRoutes(
                initialLocation: UserLocation(clCoordinateLocation2D: origin.clCoordinate),
                waypoints: [Waypoint(coordinate: GeographicCoordinate(cl: destination.clCoordinate), kind: .break)]
            )
        } catch {
            throw Self.failure(for: error)
        }
        guard !routes.isEmpty else { throw RouteFailure.noRoute }

        if !isNavigating { self.core = core }
        return routes.enumerated().map { index, route in
            RouteCandidate(
                id: index,
                durationSeconds: route.steps.reduce(0) { $0 + $1.duration },
                distanceMetres: route.distance,
                mainRoad: RouteGeometry.mainRoad(of: route.steps.map { ($0.roadName, $0.distance) }),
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

    private static func failure(for error: any Error) -> RouteFailure {
        if let coreError = error as? FerrostarCoreError {
            switch coreError {
            case let .httpStatusCode(code):
                // Valhalla answers 400 when no path joins the two points.
                return (400..<500).contains(code) ? .noRoute : .server
            default:
                return .server
            }
        }
        if error is URLError { return .network }
        return .noRoute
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
    private let voice: AVSpeechSynthesisVoice?

    init(language: KoltarLanguage) {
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
