import SwiftUI

/// Settings: Language, then Driving (Map display, Voice and sound), then Help and information.
/// Lists are content, never glass. Every row and footer wraps; nothing is cut.
struct SettingsScreen: View {
    let model: AppModel

    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            List {
                Section {
                    NavigationLink {
                        LanguageScreen(model: model)
                    } label: {
                        SettingsLabel(icon: .language, title: L10n.string("settings.language"), value: L10n.string(model.language.nameKey))
                    }
                    .listRowBackground(KoltarColor.surface)
                }
                Section {
                    NavigationLink {
                        MapDisplayScreen(settings: model.settings)
                    } label: {
                        SettingsLabel(icon: .map, title: L10n.string("settings_map_display"))
                    }
                    .listRowBackground(KoltarColor.surface)
                    NavigationLink {
                        VoiceSoundScreen(model: model)
                    } label: {
                        SettingsLabel(icon: .volumeOn, title: L10n.string("settings_voice_sound"), value: L10n.string(model.settings.sound.titleKey))
                    }
                    .listRowBackground(KoltarColor.surface)
                } header: {
                    SectionHeading(L10n.string("group_driving"))
                }
                Section {
                    NavigationLink {
                        AboutScreen(model: model)
                    } label: {
                        SettingsLabel(icon: .info, title: L10n.string("menu_about"))
                    }
                    .listRowBackground(KoltarColor.surface)
                } header: {
                    SectionHeading(L10n.string("group_help_info"))
                } footer: {
                    SectionFooter(L10n.string("map.attribution"))
                }
            }
            .koltarList()
            .navigationTitle(L10n.string("settings.title"))
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(L10n.string("common.close"), systemImage: KoltarIcon.close.placeholderSymbol) { dismiss() }
                        .labelStyle(.iconOnly)
                }
            }
        }
    }
}

/// Theme and Solid controls.
struct MapDisplayScreen: View {
    @Bindable var settings: AppSettings

    var body: some View {
        List {
            Section {
                Picker(L10n.string("theme"), selection: $settings.theme) {
                    ForEach(ThemeChoice.allCases) { choice in
                        Text(L10n.string(choice.titleKey)).tag(choice)
                    }
                }
                .pickerStyle(.segmented)
                .frame(minHeight: 48)
                .listRowBackground(KoltarColor.surface)
            } header: {
                SectionHeading(L10n.string("theme"))
            } footer: {
                SectionFooter(L10n.string("theme_footer"))
            }
            Section {
                Toggle(isOn: $settings.solidControls) {
                    Text(L10n.string("solid_controls"))
                        .koltarText(KoltarTypeScale.body)
                        .foregroundStyle(KoltarColor.ink)
                }
                .tint(KoltarColor.selection)
                .frame(minHeight: 52)
                .listRowBackground(KoltarColor.surface)
            } footer: {
                SectionFooter(L10n.string("solid_controls_footer"))
            }
        }
        .koltarList()
        .navigationTitle(L10n.string("settings_map_display"))
        .animation(KoltarMotion.snappy, value: settings.solidControls)
    }
}

/// The voice choice, the voice language and what it follows.
struct VoiceSoundScreen: View {
    let model: AppModel

    var body: some View {
        List {
            Section {
                ForEach(SoundMode.allCases) { mode in
                    Button {
                        model.setSoundMode(mode)
                    } label: {
                        HStack {
                            VStack(alignment: .leading, spacing: 2) {
                                Text(L10n.string(mode.titleKey))
                                    .koltarText(KoltarTypeScale.body)
                                    .foregroundStyle(KoltarColor.ink)
                                if mode == .alertsOnly {
                                    Text(L10n.string(mode.subtitleKey))
                                        .koltarText(KoltarTypeScale.secondary)
                                        .foregroundStyle(KoltarColor.inkSecondary)
                                }
                            }
                            .fixedSize(horizontal: false, vertical: true)
                            Spacer()
                            if model.settings.sound == mode {
                                KoltarIconImage(icon: .check, size: 22)
                                    .foregroundStyle(KoltarColor.selection)
                                    .transition(.blurReplace)
                            }
                        }
                        .frame(minHeight: 52)
                        .contentShape(.rect)
                    }
                    .buttonStyle(.plain)
                    .accessibilityAddTraits(model.settings.sound == mode ? .isSelected : [])
                    .listRowBackground(KoltarColor.surface)
                }
            } header: {
                SectionHeading(L10n.string("voice"))
            }
            Section {
                SettingsLabel(icon: nil, title: L10n.string("voice_language"), value: L10n.string(model.language.nameKey))
                    .listRowBackground(KoltarColor.surface)
            } footer: {
                SectionFooter(L10n.string("voice_language_footer"))
            }
        }
        .koltarList()
        .navigationTitle(L10n.string("settings_voice_sound"))
        .animation(KoltarMotion.crossfadeBlur, value: model.settings.sound)
    }
}

/// English or Français, each in its own language. The app switches at once.
struct LanguageScreen: View {
    let model: AppModel

    var body: some View {
        List {
            Section {
                ForEach(KoltarLanguage.allCases, id: \.self) { language in
                    Button {
                        model.setLanguage(language == .system ? nil : language)
                    } label: {
                        HStack {
                            Text(L10n.string(language.nameKey))
                                .koltarText(KoltarTypeScale.body)
                                .foregroundStyle(KoltarColor.ink)
                            Spacer()
                            if model.language == language {
                                KoltarIconImage(icon: .check, size: 22)
                                    .foregroundStyle(KoltarColor.selection)
                            }
                        }
                        .frame(minHeight: 52)
                        .contentShape(.rect)
                    }
                    .buttonStyle(.plain)
                    .accessibilityAddTraits(model.language == language ? .isSelected : [])
                    .listRowBackground(KoltarColor.surface)
                }
            } footer: {
                SectionFooter(L10n.string("language_footer"))
            }
        }
        .koltarList()
        .navigationTitle(L10n.string("settings.language"))
    }
}

/// Version, map data and its licence, and the open-source parts of the app.
struct AboutScreen: View {
    let model: AppModel

    private var version: String {
        Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? ""
    }

    var body: some View {
        List {
            Section {
                VStack(alignment: .leading, spacing: 2) {
                    Text(L10n.appName)
                        .koltarText(KoltarTypeScale.sheetTitle)
                        .foregroundStyle(KoltarColor.ink)
                    Text(L10n.string("about.version", version))
                        .koltarText(KoltarTypeScale.secondary, tabular: true)
                        .foregroundStyle(KoltarColor.inkSecondary)
                }
                .listRowBackground(Color.clear)
            }
            Section {
                VStack(alignment: .leading, spacing: 2) {
                    Text(L10n.string("map.attribution"))
                        .koltarText(KoltarTypeScale.body)
                        .foregroundStyle(KoltarColor.ink)
                    Text(L10n.string("osm_licence"))
                        .koltarText(KoltarTypeScale.secondary)
                        .foregroundStyle(KoltarColor.inkSecondary)
                }
                .fixedSize(horizontal: false, vertical: true)
                .frame(minHeight: 52, alignment: .leading)
                .listRowBackground(KoltarColor.surface)
            } header: {
                SectionHeading(L10n.string("about.map_data"))
            }
            Section {
                ForEach(Licence.inApp) { licence in
                    SettingsLabel(icon: nil, title: licence.name, value: licence.licence)
                        .listRowBackground(KoltarColor.surface)
                }
            } header: {
                SectionHeading(L10n.string("about.licences"))
            }
            Section {
                ForEach(Licence.onServers) { licence in
                    SettingsLabel(icon: nil, title: licence.name, value: licence.licence)
                        .listRowBackground(KoltarColor.surface)
                }
            } header: {
                SectionHeading(L10n.string("on_our_servers"))
            } footer: {
                SectionFooter(L10n.string("about_footer"))
            }
        }
        .koltarList()
        .navigationTitle(L10n.string("menu_about"))
    }
}

/// Open-source parts named in the About page. Product and licence names are not translated.
struct Licence: Identifiable {
    let name: String
    let licence: String
    var id: String { name }

    static let inApp = [
        Licence(name: "Ferrostar", licence: "BSD-3-Clause"),
        Licence(name: "MapLibre Native", licence: "BSD-2-Clause"),
        Licence(name: "MapLibre SwiftUI DSL", licence: "BSD-3-Clause"),
        Licence(name: "Protomaps basemaps", licence: "BSD-3-Clause"),
    ]

    static let onServers = [
        Licence(name: "Valhalla", licence: "MIT"),
        Licence(name: "Photon", licence: "Apache-2.0"),
    ]
}

// MARK: List parts

/// A row label: glyph, title and an optional value on the right. Wraps at large text.
struct SettingsLabel: View {
    let icon: KoltarIcon?
    let title: String
    var value: String?

    var body: some View {
        HStack(spacing: 12) {
            if let icon {
                KoltarIconImage(icon: icon, size: 24)
                    .foregroundStyle(KoltarColor.ink)
            }
            Text(title)
                .koltarText(KoltarTypeScale.body)
                .foregroundStyle(KoltarColor.ink)
                .fixedSize(horizontal: false, vertical: true)
            Spacer(minLength: 8)
            if let value {
                Text(value)
                    .koltarText(KoltarTypeScale.body)
                    .foregroundStyle(KoltarColor.inkSecondary)
                    .multilineTextAlignment(.trailing)
                    .fixedSize(horizontal: false, vertical: true)
            }
        }
        .frame(minHeight: 52)
    }
}

/// Group heading: 13/18 semibold, sentence case, never capitals.
struct SectionHeading: View {
    let text: String
    init(_ text: String) { self.text = text }

    var body: some View {
        Text(text)
            .koltarText(KoltarTypeScale.label)
            .foregroundStyle(KoltarColor.inkSecondary)
            .textCase(nil)
    }
}

struct SectionFooter: View {
    let text: String
    init(_ text: String) { self.text = text }

    var body: some View {
        Text(text)
            .koltarText(KoltarTypeScale.label.weighted(400))
            .foregroundStyle(KoltarColor.inkSecondary)
            .fixedSize(horizontal: false, vertical: true)
    }
}

extension View {
    /// Inset grouped list on the koltar-050 page (koltar-900 in dark), rows on white (koltar-700).
    func koltarList() -> some View {
        listStyle(.insetGrouped)
            .scrollContentBackground(.hidden)
            .background(KoltarColor.page)
            .listRowBackground(KoltarColor.surface)
    }
}
