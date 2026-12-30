import Foundation

/// Looks up user-facing text in the String Catalog generated from shared/strings.
///
/// Keys are the shared keys ("route.start", "where_to"). Named placeholders in the shared
/// catalogue become `%@` (or `%1$@`, `%2$@`) here, and every argument is passed as text.
/// When the user picks a language in Settings, lookups use that language's table at once.
enum L10n {
    static func string(_ key: String, _ arguments: String..., bundle: Bundle? = nil) -> String {
        format(key, arguments, bundle: bundle)
    }

    static func format(_ key: String, _ arguments: [String], bundle: Bundle? = nil) -> String {
        let template = (bundle ?? LanguageTable.shared.bundle).localizedString(forKey: key, value: nil, table: nil)
        guard !arguments.isEmpty else { return template }
        return String(format: template, arguments: arguments.map { $0 as CVarArg })
    }

    /// True when the catalogue has a value for the key.
    static func hasKey(_ key: String, bundle: Bundle? = nil) -> Bool {
        let missing = "\u{1}missing\u{1}"
        return (bundle ?? LanguageTable.shared.bundle).localizedString(forKey: key, value: missing, table: nil) != missing
    }

    /// The app name as the catalogue spells it, for strings with an {app_name} placeholder.
    static var appName: String { string("app_name") }

    /// Reads strings in `language` from now on, or in the language iOS chose when nil.
    static func use(_ language: KoltarLanguage?, in main: Bundle = .main) {
        LanguageTable.shared.select(language, in: main)
    }
}

/// The table strings are read from. Lookups can come from any thread, so the bundle is kept
/// behind a lock.
private final class LanguageTable: @unchecked Sendable {
    static let shared = LanguageTable()

    private let lock = NSLock()
    private var current: Bundle = .main

    var bundle: Bundle {
        lock.withLock { current }
    }

    func select(_ language: KoltarLanguage?, in main: Bundle) {
        let chosen = language
            .flatMap { main.path(forResource: $0.rawValue, ofType: "lproj") }
            .flatMap(Bundle.init(path:)) ?? main
        lock.withLock { current = chosen }
    }
}
