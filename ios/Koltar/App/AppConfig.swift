import Foundation

/// Endpoints from the build configuration (Config/Koltar.xcconfig, through Info.plist).
struct AppConfig: Equatable, Sendable {
    var tilesURL: URL
    var apiURL: URL
    var routingURL: URL
    var searchURL: URL
    /// The rolling tiles-current release's manifest, which lists the packs and their release
    /// addresses.
    var tilesManifestURL: URL = Self.defaultTilesManifestURL

    /// Until the rolling release exists, the app finds the newest dated tiles release itself.
    static let defaultTilesManifestURL = URL(string: "https://github.com/Faryaan-Khan/koltar/releases/download/tiles-current/manifest.json")!

    enum LoadError: Error, Equatable {
        case missing(String)
        case invalid(String)
    }

    static let infoKeys = (
        tiles: "KoltarTilesURL",
        api: "KoltarAPIURL",
        routing: "KoltarRoutingURL",
        search: "KoltarSearchURL",
        tilesManifest: "KoltarTilesManifestURL"
    )

    init(tilesURL: URL, apiURL: URL, routingURL: URL, searchURL: URL) {
        self.tilesURL = tilesURL
        self.apiURL = apiURL
        self.routingURL = routingURL
        self.searchURL = searchURL
    }

    init(info: [String: Any]) throws {
        func url(_ key: String) throws -> URL {
            guard let raw = info[key] as? String, !raw.isEmpty, !raw.hasPrefix("$(") else {
                throw LoadError.missing(key)
            }
            guard let url = URL(string: raw), url.scheme != nil else {
                throw LoadError.invalid(key)
            }
            return url
        }
        tilesURL = try url(Self.infoKeys.tiles)
        apiURL = try url(Self.infoKeys.api)
        routingURL = try url(Self.infoKeys.routing)
        searchURL = try url(Self.infoKeys.search)
        // Optional: an empty or unexpanded value keeps the tiles-current manifest.
        if let raw = info[Self.infoKeys.tilesManifest] as? String, !raw.isEmpty, !raw.hasPrefix("$(") {
            guard let manifest = URL(string: raw), manifest.scheme == "https" else {
                throw LoadError.invalid(Self.infoKeys.tilesManifest)
            }
            tilesManifestURL = manifest
        }
    }

    static func load(from bundle: Bundle = .main) throws -> AppConfig {
        try AppConfig(info: bundle.infoDictionary ?? [:])
    }

    /// Ferrostar's Valhalla adapter posts the route request to this URL.
    var valhallaRouteEndpoint: String {
        routingURL.appending(path: "route").absoluteString
    }

    /// Base of the online map packs, without pmtiles:// or a trailing slash; a pack is read
    /// from `<tilesBase>/<file name>`, the file name coming from the tiles manifest.
    var tilesBase: String {
        var raw = tilesURL.absoluteString
        if raw.hasPrefix("pmtiles://") { raw.removeFirst("pmtiles://".count) }
        while raw.hasSuffix("/") { raw.removeLast() }
        return raw
    }

    /// Map label glyphs, served by the routing gateway.
    var glyphsURL: String {
        var base = routingURL.absoluteString
        while base.hasSuffix("/") { base.removeLast() }
        return base + "/fonts/{fontstack}/{range}.pbf"
    }

    /// True while the xcconfig still holds the example.invalid placeholders.
    var usesPlaceholders: Bool {
        [tilesURL, apiURL, routingURL, searchURL].contains { $0.host()?.hasSuffix(".invalid") ?? false }
    }
}
