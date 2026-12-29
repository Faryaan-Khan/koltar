import Foundation
import Testing
@testable import KoltarApp

/// Collects values from main-actor closures.
@MainActor
final class Recorder<Value> {
    var values: [Value] = []
    func record(_ value: Value) { values.append(value) }
}

@Suite("Debounce")
@MainActor
struct DebouncerTests {
    @Test("Only the last of several quick calls runs")
    func lastCallWins() async {
        let debouncer = Debouncer(delay: .milliseconds(20))
        let runs = Recorder<Int>()
        debouncer.schedule { runs.record(1) }
        debouncer.schedule { runs.record(2) }
        let last = debouncer.schedule { runs.record(3) }
        await last.value
        #expect(runs.values == [3])
    }

    @Test("Cancel drops the pending call")
    func cancel() async {
        let debouncer = Debouncer(delay: .milliseconds(20))
        let runs = Recorder<Bool>()
        let task = debouncer.schedule { runs.record(true) }
        debouncer.cancel()
        await task.value
        #expect(runs.values.isEmpty)
    }
}

@Suite("Recent places")
@MainActor
struct RecentPlacesStoreTests {
    private func freshDefaults() -> UserDefaults {
        let name = "koltar.tests.\(UUID().uuidString)"
        let defaults = UserDefaults(suiteName: name)!
        defaults.removePersistentDomain(forName: name)
        return defaults
    }

    private func place(_ name: String, _ lat: Double = -20.2, _ lng: Double = 57.5) -> PlaceItem {
        PlaceItem(name: name, detail: "Phoenix", coordinate: Coordinate(latitude: lat, longitude: lng))
    }

    @Test("Newest first, without duplicates")
    func ordering() {
        let store = RecentPlacesStore(defaults: freshDefaults())
        store.add(place("Caudan"))
        store.add(place("Jumbo Phoenix"))
        store.add(place("Caudan"))
        #expect(store.places.map(\.name) == ["Caudan", "Jumbo Phoenix"])
    }

    @Test("The list is capped")
    func cap() {
        let store = RecentPlacesStore(defaults: freshDefaults())
        for index in 0..<(RecentPlacesStore.limit + 5) {
            store.add(place("Place \(index)", -20.0 - Double(index) * 0.01))
        }
        #expect(store.places.count == RecentPlacesStore.limit)
        #expect(store.places.first?.name == "Place \(RecentPlacesStore.limit + 4)")
    }

    @Test("Places survive a restart and can be removed")
    func persistence() {
        let defaults = freshDefaults()
        let first = RecentPlacesStore(defaults: defaults)
        first.add(place("Mahébourg waterfront", -20.408, 57.700))
        first.add(place("Port Louis"))
        let second = RecentPlacesStore(defaults: defaults)
        #expect(second.places.map(\.name) == ["Port Louis", "Mahébourg waterfront"])
        second.remove(second.places[0])
        #expect(RecentPlacesStore(defaults: defaults).places.map(\.name) == ["Mahébourg waterfront"])
        second.removeAll()
        #expect(RecentPlacesStore(defaults: defaults).places.isEmpty)
    }
}

@Suite("Configuration and errors")
struct ConfigTests {
    private var info: [String: Any] { [
        "KoltarTilesURL": "https://tiles.example.org/mauritius.pmtiles",
        "KoltarAPIURL": "https://api.example.org",
        "KoltarRoutingURL": "https://routing.example.org",
        "KoltarSearchURL": "https://search.example.org",
        "KoltarGlyphsURL": "https://fonts.example.org/{fontstack}/{range}.pbf",
    ] }

    @Test("Endpoints are read from Info.plist values")
    func reads() throws {
        let config = try AppConfig(info: info)
        #expect(config.valhallaRouteEndpoint == "https://routing.example.org/route")
        #expect(config.pmtilesSourceURL == "pmtiles://https://tiles.example.org/mauritius.pmtiles")
        #expect(!config.usesPlaceholders)
    }

    @Test("A pmtiles:// URL is kept as it is")
    func pmtilesScheme() throws {
        var values = info
        values["KoltarTilesURL"] = "pmtiles://file:///tiles/mauritius.pmtiles"
        #expect(try AppConfig(info: values).pmtilesSourceURL == "pmtiles://file:///tiles/mauritius.pmtiles")
    }

    @Test("Missing or unexpanded build settings are rejected")
    func missing() {
        var values = info
        values["KoltarRoutingURL"] = "$(ROUTING_URL)"
        #expect(throws: AppConfig.LoadError.missing("KoltarRoutingURL")) { try AppConfig(info: values) }
        values = info
        values.removeValue(forKey: "KoltarGlyphsURL")
        #expect(throws: AppConfig.LoadError.missing("KoltarGlyphsURL")) { try AppConfig(info: values) }
    }

    @Test("The xcconfig placeholders are recognised")
    func placeholders() throws {
        var values = info
        values["KoltarAPIURL"] = "https://api.example.invalid"
        #expect(try AppConfig(info: values).usesPlaceholders)
    }

    @Test("Error codes map to string keys, unknown ones to a generic message")
    func errorKeys() {
        let known: Set<String> = ["error.rate_limited", "error.unknown", "error.no_connection"]
        #expect(ErrorMessage.key(forCode: "rate_limited", hasKey: known.contains) == "error.rate_limited")
        #expect(ErrorMessage.key(forCode: "brand_new_code", hasKey: known.contains) == "error.unknown")
        #expect(ErrorMessage.key(forCode: nil, hasKey: known.contains) == "error.unknown")
        #expect(ErrorMessage.key(for: CodedError(code: "rate_limited"), hasKey: known.contains) == "error.rate_limited")
        #expect(ErrorMessage.key(for: URLError(.notConnectedToInternet), hasKey: known.contains) == "error.no_connection")
        #expect(ErrorMessage.key(for: CancellationError(), hasKey: known.contains) == "error.unknown")
    }
}

@Suite("Map style")
struct MapStyleTests {
    private let template = Data("""
    {"version":8,"glyphs":"{GLYPHS_URL}","sources":{"base":{"type":"vector","url":"{TILES_URL}"}},
     "layers":[{"id":"l","type":"symbol","source":"base","source-layer":"places",
     "layout":{"text-field":["coalesce",["get","name:{LANG}"],["get","name"]]}}]}
    """.utf8)

    @Test("Tiles, glyphs and label language are filled in")
    func resolves() throws {
        let data = try MapStyleProvider.resolve(
            template: template,
            pmtilesURL: "pmtiles://https://tiles.example.org/mu.pmtiles",
            glyphsURL: "https://fonts.example.org/{fontstack}/{range}.pbf",
            language: .fr
        )
        let text = try #require(String(data: data, encoding: .utf8))
        #expect(text.contains("\"url\":\"pmtiles://https://tiles.example.org/mu.pmtiles\""))
        #expect(text.contains("https://fonts.example.org/{fontstack}/{range}.pbf"))
        #expect(text.contains("name:fr"))
        #expect(!text.contains("{TILES_URL}") && !text.contains("{LANG}"))
    }

    @Test("A URL that would break the JSON is refused")
    func rejectsBrokenJSON() {
        #expect(throws: MapStyleProvider.StyleError.invalidTemplate) {
            try MapStyleProvider.resolve(template: template, pmtilesURL: "pmtiles://x\"y", glyphsURL: "g", language: .en)
        }
    }

    @Test("Both bundled styles resolve, with the base source and attribution", arguments: ["koltar-light", "koltar-dark"])
    func bundledStyles(name: String) throws {
        let url = try #require(Bundle.main.url(forResource: name, withExtension: "json"))
        let data = try MapStyleProvider.resolve(
            template: Data(contentsOf: url),
            pmtilesURL: "pmtiles://https://tiles.example.org/mu.pmtiles",
            glyphsURL: "https://fonts.example.org/{fontstack}/{range}.pbf",
            language: .en
        )
        let style = try #require(try JSONSerialization.jsonObject(with: data) as? [String: Any])
        let sources = try #require(style["sources"] as? [String: Any])
        let base = try #require(sources["base"] as? [String: Any])
        #expect(base["url"] as? String == "pmtiles://https://tiles.example.org/mu.pmtiles")
        #expect(base["attribution"] as? String == "© OpenStreetMap contributors")
    }
}
