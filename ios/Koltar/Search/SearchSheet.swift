import SwiftUI

/// Full-height search, grown out of the home field. Keyboard up at once; results replace
/// recent places as soon as two characters are typed.
struct SearchSheet: View {
    static let transitionID = "search-field"

    @Bindable var model: SearchViewModel
    let onChoose: (PlaceItem) -> Void

    @Environment(\.dismiss) private var dismiss
    @FocusState private var fieldFocused: Bool

    var body: some View {
        NavigationStack {
            List {
                content
            }
            .listStyle(.plain)
            .scrollDismissesKeyboard(.immediately)
            .safeAreaInset(edge: .top, spacing: 0) { field }
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(L10n.string("common.back"), systemImage: "chevron.backward") { dismiss() }
                        .labelStyle(.iconOnly)
                }
                ToolbarItem(placement: .principal) {
                    Text(L10n.string("search.title")).font(.headline)
                }
            }
            .navigationBarTitleDisplayMode(.inline)
            .animation(KoltarMotion.quick, value: model.phase)
        }
        .presentationDetents([.large])
        .presentationDragIndicator(.visible)
        .onAppear { fieldFocused = true }
    }

    // MARK: Field

    private var field: some View {
        HStack(spacing: KoltarMetrics.gap) {
            Image(systemName: "magnifyingglass")
                .font(.body.weight(.semibold))
                .foregroundStyle(KoltarColor.secondaryText)
                .accessibilityHidden(true)
            TextField(
                L10n.string("map.search_hint"),
                text: Binding(get: { model.query }, set: { model.updateQuery($0) })
            )
            .font(KoltarFont.body)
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
                    Image(systemName: "xmark.circle.fill")
                        .font(.title3)
                        .foregroundStyle(KoltarColor.secondaryText)
                        .frame(width: 48, height: 48)
                        .contentShape(.rect)
                }
                .buttonStyle(.plain)
                .accessibilityLabel(L10n.string("common.clear"))
                .transition(.opacity.combined(with: .scale(scale: 0.8)))
            }
        }
        .padding(.leading, KoltarMetrics.edge)
        .frame(minHeight: KoltarMetrics.field)
        .glassEffect(.regular.interactive(), in: .capsule)
        .padding(.horizontal, KoltarMetrics.gap)
        .padding(.bottom, 8)
        .animation(KoltarMotion.quick, value: model.query.isEmpty)
    }

    // MARK: List

    @ViewBuilder
    private var content: some View {
        switch model.phase {
        case .recents:
            recentSection
        case .searching where model.results.isEmpty:
            statusRow(L10n.string("search.searching"), symbol: nil, showsProgress: true)
        case .searching, .results:
            resultsSection
        case let .noResults(query):
            statusRow(L10n.string("search.no_results", query), symbol: "mappin.slash")
        case let .failed(messageKey):
            statusRow(L10n.string(messageKey), symbol: "wifi.exclamationmark")
            Button(L10n.string("common.retry")) { model.retry() }
                .font(KoltarFont.rowTitle)
                .frame(minHeight: 48)
                .listRowSeparator(.hidden)
        }
    }

    @ViewBuilder
    private var recentSection: some View {
        if model.recents.places.isEmpty {
            statusRow(L10n.string("search.no_recent"), symbol: "clock")
        } else {
            Section {
                ForEach(model.recents.places) { place in
                    row(place, symbol: "clock.arrow.circlepath")
                        .swipeActions {
                            Button(L10n.string("search.remove_recent"), systemImage: "trash", role: .destructive) {
                                model.recents.remove(place)
                            }
                        }
                }
            } header: {
                Text(L10n.string("search.recent"))
                    .font(KoltarFont.label)
                    .foregroundStyle(KoltarColor.secondaryText)
                    .textCase(nil)
            }
        }
    }

    private var resultsSection: some View {
        ForEach(model.results) { place in
            row(place, symbol: "mappin")
        }
    }

    private func row(_ place: PlaceItem, symbol: String) -> some View {
        PlaceRow(place: place, symbol: symbol, here: model.here, language: model.language, highlight: model.query) {
            choose(place)
        }
        .listRowInsets(EdgeInsets())
        .listRowBackground(Color.clear)
    }

    private func statusRow(_ text: String, symbol: String?, showsProgress: Bool = false) -> some View {
        HStack(spacing: KoltarMetrics.gap) {
            if showsProgress {
                TarmacProgressView(label: text).frame(width: 48)
            } else if let symbol {
                Image(systemName: symbol)
                    .foregroundStyle(KoltarColor.secondaryText)
                    .accessibilityHidden(true)
            }
            Text(text)
                .font(KoltarFont.body)
                .foregroundStyle(KoltarColor.secondaryText)
                .fixedSize(horizontal: false, vertical: true)
        }
        .frame(minHeight: 48, alignment: .leading)
        .listRowSeparator(.hidden)
        .listRowBackground(Color.clear)
    }

    private func choose(_ place: PlaceItem) {
        dismiss()
        onChoose(place)
    }
}
