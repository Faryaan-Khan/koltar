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
            case .light: "light"
            case .dark: "dark"
            }
        }
    }

    /// What a loaded style depends on. The map reloads its style when this changes.
    struct Key: Hashable, Sendable {
        var appearance: Appearance
        var language: KoltarLanguage
        /// The packs from the tiles manifest; a new manifest or a pack that has arrived loads
        /// the style again.
        var packs: [MapPack] = MapPack.defaults
        /// Bumped whenever the packs change, a pack arriving on the phone included.
        var revision = 0
    }

    enum StyleError: Error, Equatable {
        case missingResource(String)
        case invalidStyle
    }

    /// Where a style's resources come from for one build.
    struct Endpoints: Equatable, Sendable {
        /// Online map packs are read from `<tilesBase>/<file name>`.
        var tilesBase: String
        /// Glyph URL template with `{fontstack}` and `{range}`.
        var glyphs: String
        /// Sprite URL without extension; MapLibre adds `.json`, `.png` and `@2x`.
        var sprite: String
        /// Downloaded map packs by manifest id (`mu`, `rod`).
        var downloadedPacks: [String: URL]
        /// The packs and their file names, from the tiles manifest once it has been read.
        var packs: [MapPack] = MapPack.defaults

        /// File name of the pack with manifest id `id`, if the build knows that pack.
        /// Falls back to the default file name when the manifest does not list the pack.
        func fileName(forPack id: String) -> String? {
            (packs.first(where: { $0.id == id }) ?? MapPack.defaults.first(where: { $0.id == id }))?.fileName
        }
    }

    /// Sources that point at a map pack start with this in the bundled styles.
    static let packURLPrefix = "pmtiles://asset://"
    /// The styles' one vector source, which reads the Mauritius pack.
    static let baseSourceID = "base"
    /// Source the app adds for the Rodrigues pack, with a copy of every layer that reads `base`.
    static let rodriguesSourceID = "base_rod"
    /// Added to the id of each layer copied for Rodrigues.
    static let rodriguesLayerSuffix = "-rod"
    /// Which pack each pack source reads, by manifest id.
    static let packForSource: [String: String] = [
        baseSourceID: MapPack.mauritius.id,
        rodriguesSourceID: MapPack.rodrigues.id,
    ]
    /// Metadata keys that list the label layers and their text expression per language.
    static let labelLayersKey = "mu:label-layers"
    static let textFieldKey = "mu:text-field"
    static let labelLanguageKey = "mu:label-language"
    /// Metadata key naming the layer the app draws the route under.
    static let insertRouteBeforeKey = "mu:insert-route-before"

    // MARK: Pure rewriting (unit tested)

    /// Points the style's `base` source at the Mauritius pack, adds `base_rod` for the
    /// Rodrigues pack with a `-rod` copy of every layer that reads `base`, points glyphs and
    /// the sprite at `endpoints` and sets every label layer's text to the expression for
    /// `language`, the Rodrigues copies included.
    static func resolve(style: Data, endpoints: Endpoints, language: KoltarLanguage) throws -> Data {
        guard var root = (try? JSONSerialization.jsonObject(with: style)) as? [String: Any] else {
            throw StyleError.invalidStyle
        }
        addRodrigues(to: &root)
        if var sources = root["sources"] as? [String: Any] {
            for (id, pack) in packForSource {
                guard var source = sources[id] as? [String: Any],
                      let url = source["url"] as? String,
                      url.hasPrefix(packURLPrefix),
                      let resolved = packURL(pack: pack, endpoints: endpoints)
                else { continue }
                source["url"] = resolved
                sources[id] = source
            }
            root["sources"] = sources
        }
        root["glyphs"] = endpoints.glyphs
        root["sprite"] = endpoints.sprite
        applyLabelLanguage(language, to: &root)
        return try JSONSerialization.data(withJSONObject: root, options: [.withoutEscapingSlashes])
    }

    /// Adds the `base_rod` source as a copy of `base`, and right after every layer that reads
    /// `base` a copy that reads `base_rod`, so both islands draw in the same order. Label
    /// layer copies join the metadata's label list. A style that already has them is left as it is.
    static func addRodrigues(to root: inout [String: Any]) {
        guard var sources = root["sources"] as? [String: Any],
              let base = sources[baseSourceID] as? [String: Any],
              sources[rodriguesSourceID] == nil,
              let layers = root["layers"] as? [[String: Any]]
        else { return }
        sources[rodriguesSourceID] = base
        root["sources"] = sources

        let existing = Set(layers.compactMap { $0["id"] as? String })
        var copied: [String: String] = [:]
        var result: [[String: Any]] = []
        result.reserveCapacity(layers.count * 2)
        for layer in layers {
            result.append(layer)
            guard layer["source"] as? String == baseSourceID,
                  let id = layer["id"] as? String,
                  !existing.contains(id + rodriguesLayerSuffix)
            else { continue }
            var copy = layer
            copy["id"] = id + rodriguesLayerSuffix
            copy["source"] = rodriguesSourceID
            result.append(copy)
            copied[id] = id + rodriguesLayerSuffix
        }
        root["layers"] = result

        if var metadata = root["metadata"] as? [String: Any],
           let labelIDs = metadata[labelLayersKey] as? [String]
        {
            var ids: [String] = []
            for id in labelIDs {
                ids.append(id)
                if let copy = copied[id], !labelIDs.contains(copy) { ids.append(copy) }
            }
            metadata[labelLayersKey] = ids
            root["metadata"] = metadata
        }
    }

    /// The downloaded pack when there is one, otherwise the pack's release address from the
    /// manifest, otherwise the online pack under the tiles base. Nil for a pack the build does
    /// not know.
    static func packURL(pack id: String, endpoints: Endpoints) -> String? {
        if let file = endpoints.downloadedPacks[id] {
            return "pmtiles://" + file.absoluteString
        }
        if let online = endpoints.packs.first(where: { $0.id == id })?.onlineURL {
            return "pmtiles://" + online
        }
        guard let fileName = endpoints.fileName(forPack: id) else { return nil }
        return "pmtiles://\(endpoints.tilesBase)/\(fileName)"
    }

    /// Ids of the layers the style's metadata lists as label layers, for the busy-map check.
    static func labelLayerIDs(style: Data) -> [String] {
        guard let root = (try? JSONSerialization.jsonObject(with: style)) as? [String: Any],
              let metadata = root["metadata"] as? [String: Any],
              let ids = metadata[labelLayersKey] as? [String]
        else { return [] }
        return ids
    }

    /// The layer the style's metadata names for drawing the route under, when the style has
    /// such a layer; nil otherwise, and the route goes under the first symbol layer.
    static func routeInsertionLayer(style: Data) -> String? {
        guard let root = (try? JSONSerialization.jsonObject(with: style)) as? [String: Any],
              let metadata = root["metadata"] as? [String: Any],
              let id = metadata[insertRouteBeforeKey] as? String,
              let layers = root["layers"] as? [[String: Any]],
              layers.contains(where: { $0["id"] as? String == id })
        else { return nil }
        return id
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

    /// File URL of the ready style for this appearance and language. `manifest` gives the
    /// packs' file names; `packs` the downloaded files by manifest id, looked up on the phone
    /// when nil.
    static func styleURL(
        for key: Key,
        config: AppConfig,
        bundle: Bundle = .main,
        manifest: [MapPack]? = nil,
        packs: [String: URL]? = nil,
        directory: URL = FileManager.default.temporaryDirectory
    ) throws -> URL {
        let manifest = manifest ?? key.packs
        let name = key.appearance.styleName
        guard let styleFile = bundle.url(forResource: name, withExtension: "json") else {
            throw StyleError.missingResource("\(name).json")
        }
        let resolved = try resolve(
            style: Data(contentsOf: styleFile),
            endpoints: endpoints(
                config: config,
                bundle: bundle,
                manifest: manifest,
                packs: packs ?? MapPacks.downloaded(packs: manifest)
            ),
            language: key.language
        )
        // A new name when the packs change, so the map loads the new style rather than its cache.
        let output = directory.appending(path: "koltar-\(name)-\(key.language.rawValue)-\(key.revision).json")
        try resolved.write(to: output, options: .atomic)
        return output
    }

    /// Tiles and glyphs from the build configuration, the sprite from the app bundle.
    static func endpoints(
        config: AppConfig,
        bundle: Bundle,
        manifest: [MapPack] = MapPack.defaults,
        packs: [String: URL]
    ) throws -> Endpoints {
        guard let spriteJSON = bundle.url(forResource: "mu", withExtension: "json", subdirectory: "sprite") else {
            throw StyleError.missingResource("sprite/mu.json")
        }
        return Endpoints(
            tilesBase: config.tilesBase,
            glyphs: config.glyphsURL,
            sprite: spriteJSON.deletingPathExtension().absoluteString,
            downloadedPacks: packs,
            packs: manifest
        )
    }
}

/// One island's map pack: its id in the tiles manifest and the name of its file, which is
/// also its name online under the tiles base.
struct MapPack: Hashable, Sendable {
    var id: String
    var fileName: String
    /// The pack's address in the tiles release, read online until the file is on the phone.
    var onlineURL: String?

    static let mauritius = MapPack(id: "mu", fileName: "mauritius.pmtiles")
    static let rodrigues = MapPack(id: "rod", fileName: "rodrigues.pmtiles")
    /// The file names used until the tiles manifest has been read.
    static let defaults: [MapPack] = [mauritius, rodrigues]
}

/// Map packs kept on the phone for offline use, one PMTiles file per island under the
/// manifest's file name (`mauritius.pmtiles`, `rodrigues.pmtiles`) in Application Support/maps.
enum MapPacks {
    static var directory: URL {
        URL.applicationSupportDirectory.appending(path: "maps", directoryHint: .isDirectory)
    }

    static func fileURL(for pack: MapPack, in directory: URL = directory) -> URL {
        directory.appending(path: pack.fileName, directoryHint: .notDirectory)
    }

    /// Downloaded packs by manifest id. Empty when nothing has been downloaded.
    static func downloaded(packs: [MapPack] = MapPack.defaults, in directory: URL = directory) -> [String: URL] {
        var found: [String: URL] = [:]
        for pack in packs {
            let file = fileURL(for: pack, in: directory)
            if FileManager.default.fileExists(atPath: file.path(percentEncoded: false)) {
                found[pack.id] = file
            }
        }
        return found
    }
}
