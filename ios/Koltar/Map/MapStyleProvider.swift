import Foundation

/// Fills Koltar's bundled MapLibre styles with the build's tile and glyph URLs and the
/// label language, then writes them where MapLibre can load them by file URL.
enum MapStyleProvider {
    enum Appearance: String, Sendable {
        case light
        case dark
    }

    enum StyleError: Error, Equatable {
        case missingTemplate(String)
        case invalidTemplate
    }

    static let tilesToken = "{TILES_URL}"
    static let glyphsToken = "{GLYPHS_URL}"
    static let languageToken = "{LANG}"

    /// Replaces the placeholders in a style template. Pure, so it is unit tested.
    static func resolve(template: Data, pmtilesURL: String, glyphsURL: String, language: KoltarLanguage) throws -> Data {
        guard var text = String(data: template, encoding: .utf8) else { throw StyleError.invalidTemplate }
        text = text
            .replacingOccurrences(of: tilesToken, with: pmtilesURL)
            .replacingOccurrences(of: glyphsToken, with: glyphsURL)
            .replacingOccurrences(of: languageToken, with: language.rawValue)
        let data = Data(text.utf8)
        // Reject anything that is no longer valid JSON (a URL with a quote in it, for example).
        guard (try? JSONSerialization.jsonObject(with: data)) is [String: Any] else {
            throw StyleError.invalidTemplate
        }
        return data
    }

    /// File URL of the ready style for this appearance and language.
    static func styleURL(
        appearance: Appearance,
        language: KoltarLanguage,
        config: AppConfig,
        bundle: Bundle = .main,
        directory: URL = FileManager.default.temporaryDirectory
    ) throws -> URL {
        let name = "koltar-\(appearance.rawValue)"
        guard let templateURL = bundle.url(forResource: name, withExtension: "json") else {
            throw StyleError.missingTemplate(name)
        }
        let resolved = try resolve(
            template: Data(contentsOf: templateURL),
            pmtilesURL: config.pmtilesSourceURL,
            glyphsURL: config.glyphsURL,
            language: language
        )
        let output = directory.appending(path: "\(name)-\(language.rawValue).json")
        try resolved.write(to: output, options: .atomic)
        return output
    }
}
