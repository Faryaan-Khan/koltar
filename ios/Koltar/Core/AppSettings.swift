import Foundation
import Observation

/// What the voice says while driving.
enum SoundMode: String, Sendable, CaseIterable, Identifiable {
    /// Every turn and every alert.
    case voiceOn
    /// Reports, cameras and warnings, without the turns.
    case alertsOnly
    /// No sound until it is turned back on.
    case mute

    var id: String { rawValue }

    var titleKey: String {
        switch self {
        case .voiceOn: "voice_on"
        case .alertsOnly: "voice_alerts_only"
        case .mute: "voice_mute"
        }
    }

    var subtitleKey: String {
        switch self {
        case .voiceOn: "snd_on_sub"
        case .alertsOnly: "voice_alerts_only_sub"
        case .mute: "snd_mute_sub"
        }
    }

    var icon: KoltarIcon {
        switch self {
        case .voiceOn: .volumeOn
        case .alertsOnly: .bell
        case .mute: .volumeOff
        }
    }

    /// Turn instructions are spoken in this mode.
    var speaksTurns: Bool { self == .voiceOn }
}

/// Light, dark, or following the phone's own light or dark setting.
enum ThemeChoice: String, Sendable, CaseIterable, Identifiable {
    case auto
    case light
    case dark

    var id: String { rawValue }

    var titleKey: String {
        switch self {
        case .auto: "theme_auto"
        case .light: "theme_light"
        case .dark: "theme_dark"
        }
    }
}

/// Choices kept on this phone.
@MainActor
@Observable
final class AppSettings {
    enum Key {
        static let theme = "settings.theme"
        static let solidControls = "settings.solid_controls"
        static let sound = "settings.sound"
        static let language = "settings.language"
    }

    var theme: ThemeChoice {
        didSet { defaults.set(theme.rawValue, forKey: Key.theme) }
    }

    /// Draws every glass surface as its solid twin.
    var solidControls: Bool {
        didSet { defaults.set(solidControls, forKey: Key.solidControls) }
    }

    var sound: SoundMode {
        didSet { defaults.set(sound.rawValue, forKey: Key.sound) }
    }

    /// The language picked in Settings, or nil for the language iOS chose for the app.
    var languageOverride: KoltarLanguage? {
        didSet { defaults.set(languageOverride?.rawValue, forKey: Key.language) }
    }

    @ObservationIgnored private let defaults: UserDefaults

    init(defaults: UserDefaults = .standard) {
        self.defaults = defaults
        theme = defaults.string(forKey: Key.theme).flatMap(ThemeChoice.init(rawValue:)) ?? .auto
        solidControls = defaults.bool(forKey: Key.solidControls)
        sound = defaults.string(forKey: Key.sound).flatMap(SoundMode.init(rawValue:)) ?? .voiceOn
        languageOverride = defaults.string(forKey: Key.language).flatMap(KoltarLanguage.init(rawValue:))
    }
}
