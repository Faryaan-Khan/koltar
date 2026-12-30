import SwiftUI

/// Help: short answers on using the app, and the emergency numbers.
struct HelpScreen: View {
    struct Topic: Identifiable {
        var titleKey: String
        var bodyKey: String
        var id: String { titleKey }
    }

    struct EmergencyNumber: Identifiable {
        var titleKey: String
        var number: String
        var id: String { number }
    }

    /// The topics in order. Reports are explained only where Report is offered.
    static func topics(reportsOffered: Bool) -> [Topic] {
        var topics = [
            Topic(titleKey: "ui.help_getting_started", bodyKey: "help_start_body"),
            Topic(titleKey: "ui.help_routes_traffic", bodyKey: "help_routes_body"),
        ]
        if reportsOffered {
            topics.append(Topic(titleKey: "ui.help_reports", bodyKey: "ui.ob2_body"))
        }
        topics.append(Topic(titleKey: "ui.help_no_signal", bodyKey: "offline_body"))
        return topics
    }

    /// Emergency services in Mauritius and Rodrigues.
    static let emergencyNumbers = [
        EmergencyNumber(titleKey: "ui.call_samu", number: "114"),
        EmergencyNumber(titleKey: "ui.call_fire", number: "115"),
    ]

    let reportsOffered: Bool

    @Environment(\.dismiss) private var dismiss
    @Environment(\.openURL) private var openURL

    var body: some View {
        NavigationStack {
            List {
                Section {
                    ForEach(Self.topics(reportsOffered: reportsOffered)) { topic in
                        NavigationLink {
                            HelpTopicScreen(topic: topic)
                        } label: {
                            SettingsLabel(icon: nil, title: L10n.string(topic.titleKey))
                        }
                        .listRowBackground(KoltarColor.surface)
                    }
                } header: {
                    SectionHeading(L10n.string("ui.help_using"))
                }
                Section {
                    ForEach(Self.emergencyNumbers) { entry in
                        Button {
                            if let url = URL(string: "tel:\(entry.number)") { openURL(url) }
                        } label: {
                            SettingsLabel(icon: nil, title: L10n.string(entry.titleKey), value: entry.number)
                                .contentShape(.rect)
                        }
                        .buttonStyle(.plain)
                        .accessibilityHint(L10n.string("ui.call_number", entry.number))
                        .listRowBackground(KoltarColor.surface)
                    }
                } header: {
                    SectionHeading(L10n.string("ui.help_emergency"))
                } footer: {
                    SectionFooter(L10n.string("ui.help_emergency_footer"))
                }
            }
            .koltarList()
            .navigationTitle(L10n.string("ui.menu_help"))
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(L10n.string("common.close"), systemImage: KoltarIcon.close.placeholderSymbol) { dismiss() }
                        .labelStyle(.iconOnly)
                }
            }
        }
    }
}

/// One help topic as a short page.
private struct HelpTopicScreen: View {
    let topic: HelpScreen.Topic

    var body: some View {
        List {
            Text(L10n.string(topic.bodyKey))
                .koltarText(KoltarTypeScale.body)
                .foregroundStyle(KoltarColor.ink)
                .fixedSize(horizontal: false, vertical: true)
                .padding(.vertical, 8)
                .listRowBackground(KoltarColor.surface)
        }
        .koltarList()
        .navigationTitle(L10n.string(topic.titleKey))
    }
}
