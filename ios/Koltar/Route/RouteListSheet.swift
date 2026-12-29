import SwiftUI

/// Routes as a list: one row per route with its time, arrival, main road and distance, the
/// fastest marked. Selecting a row moves the strip on the map; Start stays at the bottom.
struct RouteListSheet: View {
    let model: RoutePreviewViewModel
    let onStart: () -> Void

    @Environment(\.dismiss) private var dismiss
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        VStack(spacing: 0) {
            HStack(alignment: .firstTextBaseline) {
                Text(L10n.string("routes_to", model.destination.name))
                    .koltarText(KoltarTypeScale.sheetTitle)
                    .foregroundStyle(KoltarColor.ink)
                    .fixedSize(horizontal: false, vertical: true)
                Spacer(minLength: 12)
                KoltarButton(title: L10n.string("route_map"), kind: .tinted, height: KoltarShape.targetMin, fillsWidth: false) {
                    dismiss()
                }
            }
            .padding(KoltarShape.contentInset)

            ScrollView {
                LazyVStack(spacing: 0) {
                    ForEach(Array(model.routes.enumerated()), id: \.element.id) { index, route in
                        if index > 0 {
                            Rectangle().fill(KoltarColor.divider).frame(height: 1).padding(.leading, 60)
                        }
                        row(route, index: index)
                    }
                }
            }

            KoltarButton(title: L10n.string("route.start"), isEnabled: model.canStart) {
                dismiss()
                onStart()
            }
            .padding(KoltarShape.contentInset)
        }
        .presentationDetents([.large])
        .presentationDragIndicator(.visible)
        .sensoryFeedback(.selection, trigger: model.selectionCount)
    }

    private func row(_ route: RouteCandidate, index: Int) -> some View {
        let chosen = index == model.selectedIndex
        return Button {
            withAnimation(KoltarMotion.spring(KoltarSprings.snappy, reduceMotion: reduceMotion)) { model.select(index) }
        } label: {
            HStack(alignment: .top, spacing: 16) {
                SelectionMark(selected: chosen)
                    .padding(.top, 2)
                VStack(alignment: .leading, spacing: 4) {
                    HStack(alignment: .firstTextBaseline, spacing: 8) {
                        Text(DurationText.string(seconds: route.durationSeconds))
                            .koltarText(KoltarTypeScale.sheetTitle, tabular: true)
                            .foregroundStyle(KoltarColor.ink)
                        if index == 0 {
                            Text(L10n.string("route_fastest_short"))
                                .koltarText(KoltarTypeScale.secondary.weighted(600))
                                .foregroundStyle(KoltarColor.ink)
                        }
                    }
                    Text(L10n.string(
                        "list_and",
                        L10n.string("route_arrive_at", ArrivalText.time(after: route.durationSeconds, from: .now, locale: model.language.locale)),
                        RouteText.viaDistance(route, language: model.language)
                    ))
                    .koltarText(KoltarTypeScale.secondary, tabular: true)
                    .foregroundStyle(KoltarColor.inkSecondary)
                }
                .multilineTextAlignment(.leading)
                .fixedSize(horizontal: false, vertical: true)
                Spacer(minLength: 0)
            }
            .padding(.horizontal, KoltarShape.contentInset)
            .padding(.vertical, 16)
            .frame(minHeight: 96, alignment: .top)
            .contentShape(.rect)
        }
        .buttonStyle(.koltarPress)
        .accessibilityAddTraits(chosen ? .isSelected : [])
    }
}

/// 28 selection mark: koltar-900 disc with a white check when selected, a koltar-300 ring otherwise.
struct SelectionMark: View {
    let selected: Bool

    var body: some View {
        ZStack {
            if selected {
                Circle().fill(Color(light: KoltarPalette.koltar900.light, dark: KoltarPalette.white.dark))
                KoltarIconImage(icon: .check, size: 14)
                    .foregroundStyle(Color(light: KoltarPalette.white.light, dark: KoltarPalette.koltar900.dark))
            } else {
                Circle().strokeBorder(KoltarColor.outline, lineWidth: 2)
            }
        }
        .frame(width: 28, height: 28)
        .blurCrossfade(on: selected)
        .accessibilityHidden(true)
    }
}
