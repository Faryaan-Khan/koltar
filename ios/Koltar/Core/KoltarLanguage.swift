import Foundation

/// The two languages Koltar speaks. It follows the app language chosen in iOS Settings.
enum KoltarLanguage: String, Sendable, CaseIterable {
    case en
    case fr

    /// French for any French localisation, English for everything else.
    init(localization: String?) {
        let code = localization?
            .lowercased()
            .split(whereSeparator: { $0 == "-" || $0 == "_" })
            .first
        self = code == "fr" ? .fr : .en
    }

    /// The language iOS picked for this app from the user's preferences.
    static var current: KoltarLanguage {
        KoltarLanguage(localization: Bundle.main.preferredLocalizations.first)
    }

    /// Locale for numbers, distances and times. Mauritian region; keeps the user's 12/24-hour choice.
    var locale: Locale {
        var components = Locale.Components(locale: .autoupdatingCurrent)
        components.languageComponents = Locale.Language.Components(identifier: rawValue)
        components.region = Locale.Region("MU")
        return Locale(components: components)
    }

    /// Voice used for spoken guidance. Mauritian English follows British usage.
    var voiceLanguage: String {
        switch self {
        case .en: "en-GB"
        case .fr: "fr-FR"
        }
    }
}
