import Foundation

/// Endpoints from the build configuration (Config/Koltar.xcconfig, through Info.plist).
struct AppConfig: Equatable, Sendable {
    var tilesURL: URL
    var apiURL: URL
    var routingURL: URL
    var searchURL: URL
    var glyphsURL: String

    enum LoadError: Error, Equatable {
        case missing(String)
        case invalid(String)
    }

    static let infoKeys = (
        tiles: "KoltarTilesURL",
        api: "KoltarAPIURL",
        routing: "KoltarRoutingURL",
        search: "KoltarSearchURL",
        glyphs: "KoltarGlyphsURL"
    )

    init(tilesURL: URL, apiURL: URL, routingURL: URL, searchURL: URL, glyphsURL: String) {
        self.tilesURL = tilesURL
        self.apiURL = apiURL
        self.routingURL = routingURL
        self.searchURL = searchURL
        self.glyphsURL = glyphsURL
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
        guard let glyphs = info[Self.infoKeys.glyphs] as? String, glyphs.contains("{fontstack}") else {
            throw LoadError.missing(Self.infoKeys.glyphs)
        }
        glyphsURL = glyphs
    }

    static func load(from bundle: Bundle = .main) throws -> AppConfig {
        try AppConfig(info: bundle.infoDictionary ?? [:])
    }

    /// Ferrostar's Valhalla adapter posts the route request to this URL.
    var valhallaRouteEndpoint: String {
        routingURL.appending(path: "route").absoluteString
    }

    /// MapLibre reads PMTiles archives through the pmtiles:// scheme.
    var pmtilesSourceURL: String {
        let raw = tilesURL.absoluteString
        return raw.hasPrefix("pmtiles://") ? raw : "pmtiles://\(raw)"
    }

    /// True while the xcconfig still holds the example.invalid placeholders.
    var usesPlaceholders: Bool {
        [tilesURL, apiURL, routingURL, searchURL].contains { $0.host()?.hasSuffix(".invalid") ?? false }
    }
}
