import Foundation
@preconcurrency import KoltarShared

// Swift face of the KoltarShared framework (Kotlin Multiplatform, package mu.koltar.shared).
// View models talk to the protocols below so they can be tested without the framework.

/// Place search limited to Mauritius and Rodrigues.
@MainActor
protocol PlaceSearching: AnyObject {
    func search(_ text: String, language: KoltarLanguage, near: Coordinate?) async throws -> [PlaceItem]
}

/// What the route request needs besides the two ends. The routing gateway adds every
/// active closure and flooded road to the request itself.
struct RouteRequestOptions: Equatable, Sendable {
    /// Valhalla costing model, e.g. "auto".
    var profile: String
    /// Extra Valhalla options as a JSON object string.
    var optionsJSON: String
}

/// Builds the extra Valhalla options for a route request.
@MainActor
protocol RouteOptionsProviding: AnyObject {
    func routeOptions(language: KoltarLanguage) -> RouteRequestOptions
}

/// A closed or flooded area to draw on the map.
struct ClosureDrawing: Equatable, Identifiable, Sendable {
    let id: String
    /// Exterior ring, closed (the first point is repeated at the end).
    let ring: [Coordinate]
}

/// Closures for the map only; routes already avoid them through the routing gateway.
@MainActor
protocol ClosuresProviding: AnyObject {
    /// Active closures, or an empty list when they could not be fetched.
    func closureAreas() async -> [ClosureDrawing]
}

/// One instance per app, created at start-up from the build configuration.
@MainActor
final class SharedServices: PlaceSearching, RouteOptionsProviding, ClosuresProviding {
    private let koltar: Koltar

    /// Sends reports and refines them from the Undo bar.
    let reportSender: SharedReportSender

    init(config: AppConfig) {
        koltar = Koltar(
            config: KoltarConfig(
                apiUrl: config.apiURL.absoluteString,
                routingUrl: config.routingURL.absoluteString,
                searchUrl: config.searchURL.absoluteString
            ),
            credentials: SignedOutDriverCredentials()
        )
        reportSender = SharedReportSender(reports: koltar.reports)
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

    func routeOptions(language: KoltarLanguage) -> RouteRequestOptions {
        // Kotlin/Native renames the AUTO entry because `auto` is a C keyword, so go through the wire id.
        let costing = Costing.Companion.shared.fromWireId(id: "auto")
        return RouteRequestOptions(
            profile: RouteOptions.shared.costingName(costing: costing),
            optionsJSON: RouteOptions.shared.valhallaOptionsJson(language: language.shared, costing: costing)
        )
    }

    func closureAreas() async -> [ClosureDrawing] {
        do {
            return try await koltar.closures.fetch().map { area in
                ClosureDrawing(
                    id: area.id,
                    ring: area.ring.map { Coordinate(latitude: $0.lat, longitude: $0.lon) }
                )
            }
        } catch {
            // Only the map uses closures, so without them it simply shows none.
            return []
        }
    }

    /// String key for a failed answer from the routing gateway: route.no_road_link,
    /// route.blocked_by_closure, route.outside_coverage, or route.failed for anything else.
    static func routeErrorKey(body: Data) -> String {
        let text = String(decoding: body, as: UTF8.self)
        return RouteError.companion.parse(body: text)?.stringKey ?? "route.failed"
    }

    /// Turns a KoltarException into a CodedError so the UI can show `error.<code>`, with the
    /// time a throttled request would be taken again.
    static func translate(_ error: any Error) -> any Error {
        if let kotlin = (error as NSError).kotlinException as? KoltarException {
            let nowMs = Int64((Date().timeIntervalSince1970 * 1_000).rounded())
            let retryAt = kotlin.retryAtOrNull(nowMs: nowMs).map { Date(timeIntervalSince1970: Double($0.int64Value) / 1_000) }
            return CodedError(code: kotlin.code, retryAt: retryAt)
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

/// Road numbers for route steps. OSRM answers put a road known only by number, such as the M1,
/// in the step's `ref` with an empty `name`, and Ferrostar's step keeps only the name.
enum RouteRoads {
    /// For each route of an OSRM answer, the road of every step: its name, else its number.
    static func fromOSRM(_ body: Data) -> [[String]] {
        StepRoads.shared.fromOsrm(body: String(decoding: body, as: UTF8.self))
    }

    /// `names` with each empty one filled from `roads` (one route of `fromOSRM`). Left as they
    /// are when the counts differ.
    static func filling(_ names: [String?], from roads: [String]?) -> [String?] {
        guard let roads, roads.count == names.count else { return names }
        return zip(names, roads).map { name, road in
            let trimmed = name?.trimmingCharacters(in: .whitespaces) ?? ""
            return trimmed.isEmpty && !road.isEmpty ? road : name
        }
    }
}

extension SharedServices {
    /// The packs of the tiles manifest at `url`, the current map release's by default. Only
    /// packs with a real address in this repository's releases are listed.
    func tilesManifest(url: URL) async throws -> [ReleasePack] {
        let manifest: MapPackManifest
        do {
            manifest = try await koltar.mapPacks.manifest(url: url.absoluteString)
        } catch {
            throw SharedServices.translate(error)
        }
        return manifest.packs.compactMap { pack -> ReleasePack? in
            guard pack.isDownloadable, KoltarShared.MapPacks.shared.isReleaseUrl(url: pack.url) else { return nil }
            return ReleasePack(id: pack.id, fileName: pack.fileName, url: pack.url, sha256: pack.sha256, bytes: pack.bytes)
        }
    }
}
