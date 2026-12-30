import SwiftUI

/// Home, Work and the favourites. A tap drives there, or picks the place when Home or Work is
/// not set; a swipe deletes; touch and hold moves a favourite.
struct SavedPlacesScreen: View {
    let model: AppModel

    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            List {
                Section {
                    ForEach(SavedPlacesStore.Role.allCases) { role in
                        shortcutRow(role)
                    }
                    ForEach(model.saved.favourites) { place in
                        favouriteRow(place)
                    }
                    .onMove { model.saved.moveFavourites(from: $0, to: $1) }
                    Button {
                        model.openSearch(addingFavourite: true)
                    } label: {
                        SettingsLabel(icon: .plus, title: L10n.string("ui.cd_add_place"))
                            .contentShape(.rect)
                    }
                    .buttonStyle(.plain)
                    .listRowBackground(KoltarColor.surface)
                } footer: {
                    SectionFooter(L10n.string("ui.saved_footer"))
                }
            }
            .koltarList()
            .navigationTitle(L10n.string("ui.saved_places_title"))
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(L10n.string("common.close"), systemImage: KoltarIcon.close.placeholderSymbol) { dismiss() }
                        .labelStyle(.iconOnly)
                }
            }
        }
    }

    private func shortcutRow(_ role: SavedPlacesStore.Role) -> some View {
        let place = model.saved.place(for: role)
        return Button {
            model.openShortcut(role)
        } label: {
            PlaceLabel(icon: role.icon, title: L10n.string(role.nameKey), detail: place?.name ?? L10n.string(role.setKey))
        }
        .buttonStyle(.plain)
        .listRowBackground(KoltarColor.surface)
        .swipeActions(edge: .trailing) {
            if place != nil {
                Button(role: .destructive) {
                    model.saved.set(nil, for: role)
                } label: {
                    Label(L10n.string("ui.action_delete"), systemImage: "trash")
                }
            }
        }
    }

    private func favouriteRow(_ place: PlaceItem) -> some View {
        Button {
            model.showRoute(to: place)
        } label: {
            PlaceLabel(icon: .star, title: place.name, detail: place.detail.isEmpty ? nil : place.detail)
        }
        .buttonStyle(.plain)
        .listRowBackground(KoltarColor.surface)
        .swipeActions(edge: .trailing) {
            Button(role: .destructive) {
                if let index = model.saved.favourites.firstIndex(of: place) {
                    model.saved.removeFavourites(at: IndexSet(integer: index))
                }
            } label: {
                Label(L10n.string("ui.action_delete"), systemImage: "trash")
            }
        }
    }
}

/// A saved place: its icon, its name and a second line.
private struct PlaceLabel: View {
    let icon: KoltarIcon
    let title: String
    let detail: String?

    var body: some View {
        HStack(spacing: 12) {
            KoltarIconImage(icon: icon, size: 24)
                .foregroundStyle(KoltarColor.ink)
            VStack(alignment: .leading, spacing: 2) {
                Text(title)
                    .koltarText(KoltarTypeScale.body)
                    .foregroundStyle(KoltarColor.ink)
                if let detail {
                    Text(detail)
                        .koltarText(KoltarTypeScale.secondary)
                        .foregroundStyle(KoltarColor.inkSecondary)
                }
            }
            .fixedSize(horizontal: false, vertical: true)
            Spacer(minLength: 8)
        }
        .frame(minHeight: 52)
        .contentShape(.rect)
    }
}
