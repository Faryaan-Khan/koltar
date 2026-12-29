import SwiftUI

/// Bottom of the home map: the search field, then at most two recent places.
/// The field is the source of the search sheet's zoom transition, so it grows into the sheet.
struct HomePanel: View {
    let recents: [PlaceItem]
    let here: Coordinate?
    let language: KoltarLanguage
    let transitionNamespace: Namespace.ID
    let onSearch: () -> Void
    let onPick: (PlaceItem) -> Void

    var body: some View {
        VStack(spacing: 0) {
            Button(action: onSearch) {
                HStack(spacing: KoltarMetrics.gap) {
                    Image(systemName: "magnifyingglass")
                        .font(.body.weight(.semibold))
                        .accessibilityHidden(true)
                    Text(L10n.string("map.search_hint"))
                        .font(KoltarFont.body)
                        .multilineTextAlignment(.leading)
                    Spacer(minLength: 0)
                }
                .foregroundStyle(KoltarColor.secondaryText)
                .padding(.horizontal, KoltarMetrics.edge)
                .frame(minHeight: KoltarMetrics.field)
                .background(KoltarColor.disc.opacity(0.7), in: .capsule)
                .contentShape(.capsule)
            }
            .buttonStyle(.plain)
            .matchedTransitionSource(id: SearchSheet.transitionID, in: transitionNamespace)
            .padding(KoltarMetrics.gap)

            ForEach(recents) { place in
                if place.id != recents.first?.id {
                    Divider().overlay(KoltarColor.divider).padding(.leading, 68)
                }
                PlaceRow(place: place, symbol: "clock.arrow.circlepath", here: here, language: language) {
                    onPick(place)
                }
            }
        }
        .padding(.bottom, recents.isEmpty ? 0 : 4)
    }
}

/// A place in a list: glyph in a disc, name, area, and distance from here on the right.
struct PlaceRow: View {
    let place: PlaceItem
    let symbol: String
    let here: Coordinate?
    let language: KoltarLanguage
    var highlight: String = ""
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            HStack(spacing: KoltarMetrics.gap) {
                Image(systemName: symbol)
                    .font(.body.weight(.semibold))
                    .foregroundStyle(KoltarColor.primaryText)
                    .frame(width: KoltarMetrics.disc, height: KoltarMetrics.disc)
                    .background(KoltarColor.disc, in: .circle)
                    .accessibilityHidden(true)
                VStack(alignment: .leading, spacing: 2) {
                    Text(PlaceRow.emphasised(place.name, matching: highlight))
                        .font(KoltarFont.body)
                        .foregroundStyle(KoltarColor.primaryText)
                    if !place.detail.isEmpty {
                        Text(place.detail)
                            .font(KoltarFont.detail)
                            .foregroundStyle(KoltarColor.secondaryText)
                    }
                }
                .multilineTextAlignment(.leading)
                Spacer(minLength: 8)
                if let here {
                    Text(DistanceText.string(metres: RouteGeometry.distance(here, place.coordinate), language: language))
                        .font(KoltarFont.label.monospacedDigit())
                        .foregroundStyle(KoltarColor.secondaryText)
                }
            }
            .padding(.horizontal, KoltarMetrics.edge)
            .frame(minHeight: KoltarMetrics.row)
            .contentShape(.rect)
        }
        .buttonStyle(.plain)
    }

    /// The typed part of the name in bold, the rest regular.
    static func emphasised(_ name: String, matching query: String) -> AttributedString {
        var text = AttributedString(name)
        text.font = KoltarFont.body
        let trimmed = query.trimmingCharacters(in: .whitespaces)
        guard !trimmed.isEmpty,
              let range = text.range(of: trimmed, options: [.caseInsensitive, .diacriticInsensitive])
        else {
            text.font = KoltarFont.rowTitle
            return text
        }
        text[range].font = KoltarFont.body.weight(.bold)
        return text
    }
}
