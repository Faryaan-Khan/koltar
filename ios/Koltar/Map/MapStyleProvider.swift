import Foundation

/// Loads the day and night MapLibre styles from the app bundle and points them at this
/// build's map packs, glyphs and sprite, with labels in the app language, then writes the
/// result where MapLibre can load it by file URL.
enum MapStyleProvider {
    enum Appearance: String, Sendable {
        case light
        case dark

        /// Name of the bundled style file.
        var styleName: String {
            switch self {
            case .light: "day"
            case .dark: "night"
            }
        }
    }

    /// What a loaded style depends on. The map reloads its style when this changes.
    struct Key: Hashable, Sendable {
        var appearance: Appearance
        var language: KoltarLanguage
    }

    enum StyleError: Error, Equatable {
        case missingResource(String)
        case invalidStyle
    }

    /// Where a style's resources come from for one build.
    struct Endpoints: Equatable, Sendable {
        /// Online map packs are read from `<tilesBase>/<id>.pmtiles`.
        var tilesBase: String
        /// Glyph URL template with `{fontstack}` and `{range}`.
        var glyphs: String
        /// Sprite URL without extension; MapLibre adds `.json`, `.png` and `@2x`.
        var sprite: String
        /// Downloaded map packs by source id (`mu`, `rod`).
        var downloadedPacks: [String: URL]
    }

    /// Sources that point at a map pack start with this in the bundled styles.
    static let packURLPrefix = "pmtiles://asset://"
    /// Metadata keys that list the label layers and their text expression per language.
    static let labelLayersKey = "mu:label-layers"
    static let textFieldKey = "mu:text-field"
    static let labelLanguageKey = "mu:label-language"

    // MARK: Pure rewriting (unit tested)

    /// Points the style's pack sources, glyphs and sprite at `endpoints` and sets every
    /// label layer's text to the expression for `language`.
    static func resolve(style: Data, endpoints: Endpoints, language: KoltarLanguage) throws -> Data {
        guard var root = (try? JSONSerialization.jsonObject(with: style)) as? [String: Any] else {
            throw StyleError.invalidStyle
        }
        if var sources = root["sources"] as? [String: Any] {
            for (id, value) in sources {
                guard var source = value as? [String: Any],
                      let url = source["url"] as? String,
                      url.hasPrefix(packURLPrefix)
                else { continue }
                source["url"] = packURL(id: id, endpoints: endpoints)
                sources[id] = source
            }
            root["sources"] = sources
        }
        root["glyphs"] = endpoints.glyphs
        root["sprite"] = endpoints.sprite
        applyLabelLanguage(language, to: &root)
        return try JSONSerialization.data(withJSONObject: root, options: [.withoutEscapingSlashes])
    }

    /// The downloaded pack when there is one, otherwise the online pack.
    static func packURL(id: String, endpoints: Endpoints) -> String {
        if let file = endpoints.downloadedPacks[id] {
            return "pmtiles://" + file.absoluteString
        }
        return "pmtiles://\(endpoints.tilesBase)/\(id).pmtiles"
    }

    /// Ids of the layers the style's metadata lists as label layers, for the busy-map check.
    static func labelLayerIDs(style: Data) -> [String] {
        guard let root = (try? JSONSerialization.jsonObject(with: style)) as? [String: Any],
              let metadata = root["metadata"] as? [String: Any],
              let ids = metadata[labelLayersKey] as? [String]
        else { return [] }
        return ids
    }

    /// Sets `text-field` on the layers the style's metadata lists as label layers.
    static func applyLabelLanguage(_ language: KoltarLanguage, to root: inout [String: Any]) {
        guard var metadata = root["metadata"] as? [String: Any],
              let layerIDs = metadata[labelLayersKey] as? [String],
              let fields = metadata[textFieldKey] as? [String: Any],
              let expression = fields[language.rawValue],
              var layers = root["layers"] as? [[String: Any]]
        else { return }
        let targets = Set(layerIDs)
        for index in layers.indices {
            guard let id = layers[index]["id"] as? String, targets.contains(id) else { continue }
            var layout = layers[index]["layout"] as? [String: Any] ?? [:]
            layout["text-field"] = expression
            layers[index]["layout"] = layout
        }
        root["layers"] = layers
        metadata[labelLanguageKey] = language.rawValue
        root["metadata"] = metadata
    }

    // MARK: Loading

    /// File URL of the ready style for this appearance and language.
    static func styleURL(
        for key: Key,
        config: AppConfig,
        bundle: Bundle = .main,
        packs: [String: URL] = MapPacks.downloaded(),
        directory: URL = FileManager.default.temporaryDirectory
    ) throws -> URL {
        let name = key.appearance.styleName
        guard let styleFile = bundle.url(forResource: name, withExtension: "json") else {
            throw StyleError.missingResource("\(name).json")
        }
        let resolved = try resolve(
            style: Data(contentsOf: styleFile),
            endpoints: endpoints(config: config, bundle: bundle, packs: packs),
            language: key.language
        )
        let output = directory.appending(path: "koltar-\(name)-\(key.language.rawValue).json")
        try resolved.write(to: output, options: .atomic)
        return output
    }

    /// Tiles and glyphs from the build configuration, the sprite from the app bundle.
    static func endpoints(config: AppConfig, bundle: Bundle, packs: [String: URL]) throws -> Endpoints {
        guard let spriteJSON = bundle.url(forResource: "mu", withExtension: "json", subdirectory: "sprite") else {
            throw StyleError.missingResource("sprite/mu.json")
        }
        return Endpoints(
            tilesBase: config.tilesBase,
            glyphs: config.glyphsURL,
            sprite: spriteJSON.deletingPathExtension().absoluteString,
            downloadedPacks: packs
        )
    }
}

/// Map packs kept on the phone for offline use, one PMTiles file per island
/// (`mu.pmtiles`, `rod.pmtiles`) in Application Support/maps.
enum MapPacks {
    static var directory: URL {
        URL.applicationSupportDirectory.appending(path: "maps", directoryHint: .isDirectory)
    }

    static func fileURL(id: String, in directory: URL = directory) -> URL {
        directory.appending(path: "\(id).pmtiles", directoryHint: .notDirectory)
    }

    /// Downloaded packs by id. Empty when nothing has been downloaded.
    static func downloaded(in directory: URL = directory) -> [String: URL] {
        let files = (try? FileManager.default.contentsOfDirectory(
            at: directory,
            includingPropertiesForKeys: nil,
            options: [.skipsHiddenFiles]
        )) ?? []
        var packs: [String: URL] = [:]
        for file in files where file.pathExtension == "pmtiles" {
            packs[file.deletingPathExtension().lastPathComponent] = file
        }
        return packs
    }
}
