import SwiftUI
import UIKit

/// Full-height search, grown out of the "Where are you going?" capsule. Keyboard up at once.
/// Empty: categories, Home and Work, recent places. Typing: results, the typed part in semibold.
struct SearchSheet: View {
    static let transitionID = "search-capsule"

    @Bindable var model: SearchViewModel
    let saved: SavedPlacesStore
    /// Set when the search picks the place for Home or Work.
    let choosing: SavedPlacesStore.Role?
    /// True when the search picks a place to add to the favourites.
    var addingFavourite = false
    let onChoose: (PlaceItem) -> Void
    let onShortcut: (SavedPlacesStore.Role) -> Void

    @Environment(\.dismiss) private var dismiss
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.locale) private var locale
    @FocusState private var fieldFocused: Bool

    var body: some View {
        VStack(spacing: 0) {
            header
            ScrollView {
                LazyVStack(alignment: .leading, spacing: 0) {
                    content
                }
                .padding(.bottom, 24)
            }
            .scrollDismissesKeyboard(.immediately)
        }
        .presentationDetents([.large])
        .presentationDragIndicator(.hidden)
        .onAppear { fieldFocused = true }
        .animation(KoltarMotion.spring(KoltarSprings.snappy, reduceMotion: reduceMotion), value: model.phase)
    }

    /// The line above the field when the search picks a place to save.
    private var titleKey: String? {
        if let choosing { return choosing.setKey }
        return addingFavourite ? "ui.cd_add_place" : nil
    }

    // MARK: Field

    private var header: some View {
        VStack(alignment: .leading, spacing: 8) {
            if let titleKey {
                Text(L10n.string(titleKey))
                    .koltarText(KoltarTypeScale.headline)
                    .foregroundStyle(KoltarColor.ink)
                    .padding(.horizontal, KoltarShape.contentInset)
            }
            HStack(spacing: 8) {
                field
                Button(L10n.string("common.cancel")) { dismiss() }
                    .koltarText(KoltarTypeScale.button)
                    .foregroundStyle(KoltarColor.ink)
                    .frame(minHeight: KoltarShape.targetMin)
                    .buttonStyle(.koltarPress)
            }
            .padding(.horizontal, KoltarShape.contentInset)
        }
        .padding(.top, 16)
        .padding(.bottom, 8)
    }

    private var field: some View {
        HStack(spacing: 10) {
            KoltarIconImage(icon: .search, size: 20)
                .foregroundStyle(KoltarColor.inkSecondary)
            TextField(
                L10n.string("search_placeholder"),
                text: Binding(get: { model.query }, set: { model.updateQuery($0) })
            )
            .koltarText(KoltarTypeScale.body)
            .foregroundStyle(KoltarColor.ink)
            .focused($fieldFocused)
            .textInputAutocapitalization(.words)
            .autocorrectionDisabled()
            .submitLabel(.search)
            .onSubmit {
                if case .results = model.phase, let first = model.results.first { choose(first) }
            }
            if !model.query.isEmpty {
                Button {
                    model.clear()
                } label: {
                    KoltarIconImage(icon: .close, size: 11)
                        .foregroundStyle(KoltarPalette.white.color)
                        .frame(width: 20, height: 20)
                        .background(KoltarColor.inkSecondary, in: .circle)
                        .frame(width: KoltarShape.targetMin, height: KoltarShape.targetMin)
                        .contentShape(.rect)
                }
                .buttonStyle(.koltarPress)
                .accessibilityLabel(L10n.string("common.clear"))
                .transition(.opacity.combined(with: .scale(scale: 0.8)))
            }
        }
        .padding(.leading, 16)
        .frame(minHeight: 56)
        .background(KoltarColor.tintedFill, in: .capsule)
        .overlay {
            Capsule().strokeBorder(KoltarColor.focusRing, lineWidth: fieldFocused ? 2 : 0)
        }
        .animation(KoltarMotion.spring(KoltarSprings.snappy, reduceMotion: reduceMotion), value: model.query.isEmpty)
    }

    // MARK: Content

    @ViewBuilder
    private var content: some View {
        switch model.phase {
        case .recents:
            categories
            if choosing == nil, !addingFavourite { shortcutRows }
            recentSection
        case .searching where model.results.isEmpty:
            statusRow(L10n.string("search.searching"), showsProgress: true)
        case .searching, .results:
            ForEach(model.results) { place in
                row(place, icon: .placePin)
            }
        case let .noResults(query):
            statusRow(L10n.string("search_no_results_in_mauritius", query))
        case let .failed(messageKey):
            statusRow(L10n.string(messageKey))
            KoltarButton(title: L10n.string("common.retry"), kind: .tinted, fillsWidth: false) { model.retry() }
                .padding(.horizontal, KoltarShape.contentInset)
        }
    }

    /// Five categories in a row of 52 discs. Labels wrap to two lines; in French a column grows
    /// to its label, and the row scrolls and rubber-bands when it no longer fits.
    private var categories: some View {
        ScrollView(.horizontal) {
            HStack(alignment: .top, spacing: 0) {
                ForEach(SearchCategory.allCases) { category in
                    Button {
                        model.updateQuery(L10n.string(category.labelKey))
                    } label: {
                        VStack(spacing: 6) {
                            KoltarIconImage(icon: category.icon, size: 24)
                                .foregroundStyle(KoltarColor.ink)
                                .frame(width: 52, height: 52)
                                .background(KoltarColor.tintedFill, in: .circle)
                            // Long French labels break with a hyphen inside their column.
                            Text(SoftHyphenation.hyphenated(L10n.string(category.labelKey), locale: locale))
                                .koltarText(KoltarTypeScale.label)
                                .foregroundStyle(KoltarColor.ink)
                                .multilineTextAlignment(.center)
                                .fixedSize(horizontal: false, vertical: true)
                        }
                        .padding(.horizontal, 4)
                        .frame(minWidth: 76, maxWidth: 96)
                        .contentShape(.rect)
                    }
                    .buttonStyle(.koltarPress)
                    .accessibilityLabel(L10n.string(category.labelKey))
                }
            }
            .padding(.horizontal, 12)
        }
        .scrollIndicators(.hidden)
        .padding(.vertical, 12)
    }

    private var shortcutRows: some View {
        ForEach(SavedPlacesStore.Role.allCases) { role in
            let place = saved.place(for: role)
            listRow(
                icon: role.icon,
                title: L10n.string(role.nameKey),
                detail: place.map(\.detail) ?? L10n.string(role.setKey),
                distance: place.flatMap(distance(to:))
            ) {
                dismiss()
                onShortcut(role)
            }
        }
    }

    @ViewBuilder
    private var recentSection: some View {
        if !model.recents.places.isEmpty {
            Text(L10n.string("recent_heading"))
                .koltarText(KoltarTypeScale.headline)
                .foregroundStyle(KoltarColor.ink)
                .padding(.horizontal, KoltarShape.contentInset)
                .padding(.top, 20)
                .padding(.bottom, 4)
                .accessibilityAddTraits(.isHeader)
            ForEach(model.recents.places) { place in
                row(place, icon: .recent)
                    .contextMenu {
                        Button(L10n.string("recent_remove"), systemImage: "trash", role: .destructive) {
                            model.recents.remove(place)
                        }
                    }
                    .accessibilityAction(named: L10n.string("recent_remove")) { model.recents.remove(place) }
            }
        }
    }

    private func row(_ place: PlaceItem, icon: KoltarIcon) -> some View {
        listRow(
            icon: icon,
            title: place.name,
            highlight: model.query,
            detail: place.detail,
            distance: distance(to: place)
        ) {
            choose(place)
        }
    }

    private func listRow(
        icon: KoltarIcon,
        title: String,
        highlight: String = "",
        detail: String,
        distance: String?,
        action: @escaping () -> Void
    ) -> some View {
        Button(action: action) {
            HStack(spacing: 12) {
                KoltarIconImage(icon: icon, size: 20)
                    .foregroundStyle(KoltarColor.ink)
                    .frame(width: 40, height: 40)
                    .background(KoltarColor.tintedFill, in: .circle)
                VStack(alignment: .leading, spacing: 2) {
                    Text(PlaceText.emphasised(title, matching: highlight))
                        .foregroundStyle(KoltarColor.ink)
                    if !detail.isEmpty {
                        Text(detail)
                            .koltarText(KoltarTypeScale.secondary)
                            .foregroundStyle(KoltarColor.inkSecondary)
                    }
                }
                .multilineTextAlignment(.leading)
                .fixedSize(horizontal: false, vertical: true)
                Spacer(minLength: 8)
                if let distance {
                    Text(distance)
                        .koltarText(KoltarTypeScale.secondary.weighted(600), tabular: true)
                        .foregroundStyle(KoltarColor.inkSecondary)
                }
            }
            .padding(.horizontal, KoltarShape.contentInset)
            .padding(.vertical, 8)
            .frame(minHeight: 64)
            .contentShape(.rect)
        }
        .buttonStyle(PressedRowStyle())
    }

    private func statusRow(_ text: String, showsProgress: Bool = false) -> some View {
        HStack(spacing: 12) {
            if showsProgress {
                TarmacLoadingStrip(label: text).frame(width: 48)
            }
            Text(text)
                .koltarText(KoltarTypeScale.body)
                .foregroundStyle(KoltarColor.inkSecondary)
                .fixedSize(horizontal: false, vertical: true)
        }
        .padding(.horizontal, KoltarShape.contentInset)
        .frame(minHeight: 56, alignment: .leading)
    }

    private func distance(to place: PlaceItem) -> String? {
        guard let here = model.here else { return nil }
        return DistanceText.string(metres: RouteGeometry.distance(here, place.coordinate), language: model.language)
    }

    private func choose(_ place: PlaceItem) {
        dismiss()
        onChoose(place)
    }
}

/// The five search categories, in the spec's order; never more than six.
enum SearchCategory: String, CaseIterable, Identifiable {
    case petrol, parking, hospital, pharmacy, supermarket

    var id: String { rawValue }
    var labelKey: String { "cat_\(rawValue)" }

    var icon: KoltarIcon {
        switch self {
        case .petrol: .petrol
        case .parking: .parking
        case .hospital: .hospital
        case .pharmacy: .pharmacy
        case .supermarket: .supermarket
        }
    }
}

/// Place names in lists: the typed part in semibold, the rest regular.
enum PlaceText {
    static func emphasised(_ name: String, matching query: String) -> AttributedString {
        var text = AttributedString(name)
        let body = Font.system(.body)
        text.font = body
        let trimmed = query.trimmingCharacters(in: .whitespaces)
        guard !trimmed.isEmpty,
              let range = text.range(of: trimmed, options: [.caseInsensitive, .diacriticInsensitive])
        else {
            text.font = body.weight(.semibold)
            return text
        }
        text[range].font = body.weight(.semibold)
        return text
    }
}

/// A list row that shows a tinted fill for the length of the press.
struct PressedRowStyle: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .background(configuration.isPressed ? KoltarColor.tintedFill : Color.clear)
            .animation(KoltarMotion.press, value: configuration.isPressed)
    }
}
