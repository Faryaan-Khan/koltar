import SwiftUI

/// "Where are you going?" floating over the home map, with the Menu target in its right end
/// behind a hairline. The capsule grows into the search sheet; the Menu target opens the menu.
struct SearchCapsule: View {
    let transitionNamespace: Namespace.ID
    let onSearch: () -> Void
    let onMenu: () -> Void

    @ScaledMetric(relativeTo: .headline) private var height: CGFloat = 56

    var body: some View {
        HStack(spacing: 0) {
            Button(action: onSearch) {
                HStack(spacing: 12) {
                    KoltarIconImage(icon: .search, size: 22)
                    Text(L10n.string("where_to"))
                        .koltarText(KoltarTypeScale.headline)
                        .multilineTextAlignment(.leading)
                        .fixedSize(horizontal: false, vertical: true)
                    Spacer(minLength: 0)
                }
                .foregroundStyle(KoltarColor.ink)
                .padding(.leading, 20)
                .padding(.trailing, 12)
                .frame(maxWidth: .infinity, minHeight: height, alignment: .leading)
                .contentShape(.rect)
            }
            .buttonStyle(.koltarPress)
            .matchedTransitionSource(id: SearchSheet.transitionID, in: transitionNamespace)

            Rectangle()
                .fill(KoltarColor.outline.opacity(0.35))
                .frame(width: 1, height: 28)
                .accessibilityHidden(true)

            Button(action: onMenu) {
                KoltarIconImage(icon: .menu, size: 22)
                    .foregroundStyle(KoltarColor.ink)
                    .frame(width: KoltarShape.targetMin, height: max(KoltarShape.targetMin, height))
                    .padding(.trailing, 4)
                    .contentShape(.rect)
            }
            .buttonStyle(.koltarPress)
            .accessibilityLabel(L10n.string("cd_open_menu"))
        }
    }
}

/// Home and Work side by side. A place not set yet shows a plus in place of its time. When
/// the text is too wide, each capsule drops its glyph first, then its time; the time stays in
/// the accessibility label.
struct ShortcutCapsules: View {
    let saved: SavedPlacesStore
    let minutes: [SavedPlacesStore.Role: Int]
    let probe: MapBusyProbe
    let onTap: (SavedPlacesStore.Role) -> Void

    var body: some View {
        HStack(spacing: KoltarShape.edgeInset) {
            ForEach(SavedPlacesStore.Role.allCases) { role in
                ShortcutCapsule(
                    role: role,
                    isSet: saved.place(for: role) != nil,
                    minutes: minutes[role],
                    action: { onTap(role) }
                )
                .mapControlFrame("shortcut-\(role.rawValue)", probe: probe)
            }
        }
    }
}

private struct ShortcutCapsule: View {
    let role: SavedPlacesStore.Role
    let isSet: Bool
    let minutes: Int?
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            ViewThatFits(in: .horizontal) {
                content(glyph: true, time: true)
                content(glyph: false, time: true)
                content(glyph: false, time: false)
            }
            .foregroundStyle(KoltarColor.ink)
            .padding(.horizontal, 16)
            .frame(maxWidth: .infinity, minHeight: 48)
            .contentShape(.capsule)
        }
        .buttonStyle(.koltarPress)
        .koltarGlass(.regular, in: Capsule(), controlID: "shortcut-\(role.rawValue)", interactive: true)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(accessibilityText)
    }

    private func content(glyph: Bool, time: Bool) -> some View {
        HStack(spacing: 8) {
            if glyph { KoltarIconImage(icon: role.icon, size: 20) }
            Text(L10n.string(role.nameKey))
                .koltarText(KoltarTypeScale.headline)
                .fixedSize()
            if time {
                if !isSet {
                    KoltarIconImage(icon: .plus, size: 16)
                        .foregroundStyle(KoltarColor.inkSecondary)
                } else if let minutes {
                    Text(DurationText.string(seconds: Double(minutes) * 60))
                        .koltarText(KoltarTypeScale.secondary, tabular: true)
                        .foregroundStyle(KoltarColor.inkSecondary)
                        .fixedSize()
                }
            }
        }
    }

    private var accessibilityText: String {
        guard isSet else { return L10n.string(role.setKey) }
        let name = L10n.string(role.nameKey)
        guard let minutes else { return name }
        return L10n.string("list_and", name, DurationText.string(seconds: Double(minutes) * 60))
    }
}

/// Floating banner under the status bar: thick glass, 28 corners, a glyph, a title and its text.
struct MapBanner<Action: View>: View {
    let icon: KoltarIcon
    let title: String
    let message: String
    @ViewBuilder var action: () -> Action

    var body: some View {
        HStack(alignment: .top, spacing: 12) {
            KoltarIconImage(icon: icon, size: 24)
                .foregroundStyle(KoltarColor.ink)
                .padding(.top, 2)
            VStack(alignment: .leading, spacing: 4) {
                Text(title)
                    .koltarText(KoltarTypeScale.headline)
                    .foregroundStyle(KoltarColor.ink)
                Text(message)
                    .koltarText(KoltarTypeScale.secondary)
                    .foregroundStyle(KoltarColor.inkSecondary)
                action()
                    .padding(.top, 4)
            }
            .fixedSize(horizontal: false, vertical: true)
            Spacer(minLength: 0)
        }
        .padding(KoltarShape.contentInset)
        .frame(maxWidth: .infinity, alignment: .leading)
        .koltarGlass(.thick, in: .rect(cornerRadius: KoltarShape.radiusFloatingPanel))
        .accessibilityElement(children: .combine)
    }
}

extension MapBanner where Action == EmptyView {
    init(icon: KoltarIcon, title: String, message: String) {
        self.init(icon: icon, title: title, message: message) { EmptyView() }
    }
}

/// A one-line message over the map that goes away on a tap.
struct MapSnackbar: View {
    let text: String
    let onDismiss: () -> Void

    var body: some View {
        Button(action: onDismiss) {
            Text(text)
                .koltarText(KoltarTypeScale.secondary)
                .foregroundStyle(KoltarColor.ink)
                .multilineTextAlignment(.leading)
                .fixedSize(horizontal: false, vertical: true)
                .padding(.horizontal, KoltarShape.contentInset)
                .padding(.vertical, 12)
                .frame(maxWidth: .infinity, minHeight: KoltarShape.targetMin, alignment: .leading)
                .contentShape(.rect)
        }
        .buttonStyle(.koltarPress)
        .koltarGlass(.regular, in: .rect(cornerRadius: KoltarShape.radiusSnackbar))
    }
}
