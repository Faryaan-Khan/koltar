import Foundation

/// Looks up user-facing text in the String Catalog generated from shared/strings.
///
/// Keys are the shared keys ("route.start"). Named placeholders in the shared catalogue
/// become `%@` (or `%1$@`, `%2$@`) here, and every argument is passed as text.
enum L10n {
    static func string(_ key: String, _ arguments: String..., bundle: Bundle = .main) -> String {
        format(key, arguments, bundle: bundle)
    }

    static func format(_ key: String, _ arguments: [String], bundle: Bundle = .main) -> String {
        let template = bundle.localizedString(forKey: key, value: nil, table: nil)
        guard !arguments.isEmpty else { return template }
        return String(format: template, arguments: arguments.map { $0 as CVarArg })
    }

    /// True when the catalogue has a value for the key.
    static func hasKey(_ key: String, bundle: Bundle = .main) -> Bool {
        let missing = "\u{1}missing\u{1}"
        return bundle.localizedString(forKey: key, value: missing, table: nil) != missing
    }

    /// The app name as the catalogue spells it, for strings with an {app_name} placeholder.
    static var appName: String { string("app_name") }
}
