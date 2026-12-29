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
        "KoltarTilesURL": "https://tiles.example.org/packs/",
        "KoltarAPIURL": "https://api.example.org",
        "KoltarRoutingURL": "https://routing.example.org",
        "KoltarSearchURL": "https://search.example.org",
    ] }

    @Test("Endpoints are read from Info.plist values")
    func reads() throws {
        let config = try AppConfig(info: info)
        #expect(config.valhallaRouteEndpoint == "https://routing.example.org/route")
        #expect(config.tilesBase == "https://tiles.example.org/packs")
        #expect(config.glyphsURL == "https://routing.example.org/fonts/{fontstack}/{range}.pbf")
        #expect(!config.usesPlaceholders)
    }

    @Test("A pmtiles:// prefix on the tiles URL is dropped from the base")
    func pmtilesScheme() throws {
        var values = info
        values["KoltarTilesURL"] = "pmtiles://https://tiles.example.org"
        #expect(try AppConfig(info: values).tilesBase == "https://tiles.example.org")
    }

    @Test("Missing or unexpanded build settings are rejected")
    func missing() {
        var values = info
        values["KoltarRoutingURL"] = "$(ROUTING_URL)"
        #expect(throws: AppConfig.LoadError.missing("KoltarRoutingURL")) { try AppConfig(info: values) }
        values = info
        values.removeValue(forKey: "KoltarTilesURL")
        #expect(throws: AppConfig.LoadError.missing("KoltarTilesURL")) { try AppConfig(info: values) }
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
    /// The shape of the routing workspace's styles: two pack sources, label layers listed in
    /// the metadata with one text expression per language.
    private let style = Data("""
    {"version":8,"glyphs":"https://example.org/{fontstack}/{range}.pbf","sprite":"asset://map/sprite/mu",
     "metadata":{"mu:label-language":"en","mu:label-layers":["label-places-mu","label-places-rod"],
      "mu:text-field":{"en":["coalesce",["get","name:en"],["get","name"]],
                       "fr":["coalesce",["get","name:fr"],["get","name"]]}},
     "sources":{"mu":{"type":"vector","url":"pmtiles://asset://map/mu.pmtiles"},
                "rod":{"type":"vector","url":"pmtiles://asset://map/rod.pmtiles"},
                "pins":{"type":"geojson","data":{"type":"FeatureCollection","features":[]}}},
     "layers":[{"id":"land","type":"background"},
               {"id":"label-places-mu","type":"symbol","source":"mu","source-layer":"places",
                "layout":{"text-field":["get","name"],"text-size":14}},
               {"id":"label-places-rod","type":"symbol","source":"rod","source-layer":"places"},
               {"id":"road-shields","type":"symbol","source":"mu","source-layer":"roads",
                "layout":{"text-field":["get","ref"]}}]}
    """.utf8)

    private let endpoints = MapStyleProvider.Endpoints(
        tilesBase: "https://tiles.example.org",
        glyphs: "https://routing.example.org/fonts/{fontstack}/{range}.pbf",
        sprite: "file:///app/Koltar.app/sprite/mu",
        downloadedPacks: ["mu": URL(filePath: "/data/Application Support/maps/mu.pmtiles")]
    )

    private func object(_ data: Data) throws -> [String: Any] {
        try #require(try JSONSerialization.jsonObject(with: data) as? [String: Any])
    }

    private func layer(_ id: String, in style: [String: Any]) throws -> [String: Any] {
        let layers = try #require(style["layers"] as? [[String: Any]])
        return try #require(layers.first { $0["id"] as? String == id })
    }

    private func sourceURL(_ id: String, in style: [String: Any]) throws -> String? {
        let sources = try #require(style["sources"] as? [String: Any])
        return (sources[id] as? [String: Any])?["url"] as? String
    }

    @Test("A downloaded pack is read from the phone, the other one online")
    func packs() throws {
        let resolved = try object(MapStyleProvider.resolve(style: style, endpoints: endpoints, language: .en))
        #expect(try sourceURL("mu", in: resolved) == "pmtiles://file:///data/Application%20Support/maps/mu.pmtiles")
        #expect(try sourceURL("rod", in: resolved) == "pmtiles://https://tiles.example.org/rod.pmtiles")
        #expect(try sourceURL("pins", in: resolved) == nil)
    }

    @Test("Glyphs come from the routing gateway and the sprite from the bundle")
    func glyphsAndSprite() throws {
        let resolved = try object(MapStyleProvider.resolve(style: style, endpoints: endpoints, language: .en))
        #expect(resolved["glyphs"] as? String == "https://routing.example.org/fonts/{fontstack}/{range}.pbf")
        #expect(resolved["sprite"] as? String == "file:///app/Koltar.app/sprite/mu")
    }

    @Test("Label layers take the expression for the app language, other layers stay as they are")
    func labels() throws {
        let data = try MapStyleProvider.resolve(style: style, endpoints: endpoints, language: .fr)
        let resolved = try object(data)
        let expected: [Any] = ["coalesce", ["get", "name:fr"], ["get", "name"]]
        let french = try JSONSerialization.data(withJSONObject: expected)
        for id in ["label-places-mu", "label-places-rod"] {
            let layout = try #require(try layer(id, in: resolved)["layout"] as? [String: Any])
            let field = try #require(layout["text-field"])
            #expect(try JSONSerialization.data(withJSONObject: field) == french)
        }
        let placesLayout = try #require(try layer("label-places-mu", in: resolved)["layout"] as? [String: Any])
        #expect(placesLayout["text-size"] as? Int == 14)
        let shields = try #require(try layer("road-shields", in: resolved)["layout"] as? [String: Any])
        #expect(shields["text-field"] as? [String] == ["get", "ref"])
        let metadata = try #require(resolved["metadata"] as? [String: Any])
        #expect(metadata["mu:label-language"] as? String == "fr")
    }

    @Test("Something that is not a style is refused")
    func rejectsBrokenJSON() {
        #expect(throws: MapStyleProvider.StyleError.invalidStyle) {
            try MapStyleProvider.resolve(style: Data("[1,2".utf8), endpoints: endpoints, language: .en)
        }
    }

    @Test("Both bundled styles load with the island packs, the sprite and French labels", arguments: [
        MapStyleProvider.Appearance.light, .dark,
    ])
    func bundledStyles(appearance: MapStyleProvider.Appearance) throws {
        let config = try AppConfig(info: [
            "KoltarTilesURL": "https://tiles.example.org",
            "KoltarAPIURL": "https://api.example.org",
            "KoltarRoutingURL": "https://routing.example.org",
            "KoltarSearchURL": "https://search.example.org",
        ])
        let directory = FileManager.default.temporaryDirectory.appending(path: "koltar-style-tests-\(UUID().uuidString)")
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: directory) }

        let url = try MapStyleProvider.styleURL(
            for: MapStyleProvider.Key(appearance: appearance, language: .fr),
            config: config,
            packs: [:],
            directory: directory
        )
        let resolved = try object(Data(contentsOf: url))
        #expect(try sourceURL("mu", in: resolved) == "pmtiles://https://tiles.example.org/mu.pmtiles")
        #expect(try sourceURL("rod", in: resolved) == "pmtiles://https://tiles.example.org/rod.pmtiles")
        #expect(resolved["glyphs"] as? String == "https://routing.example.org/fonts/{fontstack}/{range}.pbf")

        let sprite = try #require(resolved["sprite"] as? String)
        let spriteJSON = try #require(URL(string: sprite + ".json"))
        #expect(spriteJSON.isFileURL)
        #expect(FileManager.default.fileExists(atPath: spriteJSON.path(percentEncoded: false)))

        let metadata = try #require(resolved["metadata"] as? [String: Any])
        let labelLayers = try #require(metadata["mu:label-layers"] as? [String])
        #expect(!labelLayers.isEmpty)
        for id in labelLayers {
            let layout = try #require(try layer(id, in: resolved)["layout"] as? [String: Any])
            let field = try JSONSerialization.data(withJSONObject: try #require(layout["text-field"]))
            #expect(String(decoding: field, as: UTF8.self).contains("name:fr"))
        }
    }
}
