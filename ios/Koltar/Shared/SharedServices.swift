import Foundation
@preconcurrency import KoltarShared

// Swift face of the KoltarShared framework (Kotlin Multiplatform, package mu.koltar.shared).
// View models talk to the protocols below so they can be tested without the framework.

/// Place search limited to Mauritius and Rodrigues.
@MainActor
protocol PlaceSearching: AnyObject {
    func search(_ text: String, language: KoltarLanguage, near: Coordinate?) async throws -> [PlaceItem]
}

/// What the route request needs besides the two ends.
struct RouteRequestOptions: Equatable, Sendable {
    /// Valhalla costing model, e.g. "auto".
    var profile: String
    /// Extra Valhalla options as a JSON object string.
    var optionsJSON: String
    /// False when closures could not be fetched and the route ignores them.
    var closuresApplied: Bool
}

/// Builds route options, with reported closures and floods to avoid.
@MainActor
protocol RouteOptionsProviding: AnyObject {
    func routeOptions(language: KoltarLanguage) async -> RouteRequestOptions
}

/// One instance per app, created at start-up from the build configuration.
@MainActor
final class SharedServices: PlaceSearching, RouteOptionsProviding {
    private let koltar: Koltar

    init(config: AppConfig) {
        koltar = Koltar(
            config: KoltarConfig(
                apiUrl: config.apiURL.absoluteString,
                routingUrl: config.routingURL.absoluteString,
                searchUrl: config.searchURL.absoluteString
            )
        )
    }

    func search(_ text: String, language: KoltarLanguage, near: Coordinate?) async throws -> [PlaceItem] {
        let bias = near.map { GeoPoint(lat: $0.latitude, lon: $0.longitude) }
        do {
            let places = try await koltar.search.search(text: text, language: language.shared, near: bias)
            return places.map { place in
                PlaceItem(
                    name: place.name,
                    detail: place.detail,
                    coordinate: Coordinate(latitude: place.position.lat, longitude: place.position.lon)
                )
            }
        } catch {
            throw Self.translate(error)
        }
    }

    func routeOptions(language: KoltarLanguage) async -> RouteRequestOptions {
        let costing = Costing.auto
        let profile = RouteOptions.shared.costingName(costing: costing)
        do {
            let closures = try await koltar.closures.fetch()
            let json = RouteOptions.shared.valhallaOptionsJson(language: language.shared, costing: costing, closures: closures)
            return RouteRequestOptions(profile: profile, optionsJSON: json, closuresApplied: true)
        } catch {
            // Closures come from the backend; without them the route is still worth showing.
            let json = RouteOptions.shared.valhallaOptionsJson(language: language.shared, costing: costing, closures: [])
            return RouteRequestOptions(profile: profile, optionsJSON: json, closuresApplied: false)
        }
    }

    /// Turns a KoltarException into a CodedError so the UI can show `error.<code>`.
    private static func translate(_ error: any Error) -> any Error {
        if let kotlin = (error as NSError).kotlinException as? KoltarException {
            return CodedError(code: kotlin.code)
        }
        return error
    }
}

extension KoltarLanguage {
    /// The shared module's language enum.
    var shared: AppLanguage {
        switch self {
        case .en: AppLanguage.en
        case .fr: AppLanguage.fr
        }
    }
}
