import SwiftUI

/// The resting route sheet: arrival time first, then time, distance and main road, and Start.
/// While routes load, the tarmac strip rolls, and after 3 s one line says it is still looking.
struct RoutePanel: View {
    let model: RoutePreviewViewModel
    let onStart: () -> Void
    let onRetry: () -> Void

    @State private var startTaps = 0
    @State private var slowLoading = false
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            SheetHandle()
                .frame(maxWidth: .infinity)
            Group {
                switch model.phase {
                case .loading:
                    loading
                case let .failed(messageKey):
                    failure(messageKey)
                case .loaded:
                    if let route = model.selected {
                        summary(route)
                    }
                }
            }
            .transition(.opacity)
        }
        .padding(.horizontal, KoltarShape.contentInset)
        .padding(.bottom, KoltarShape.contentInset)
        .frame(maxWidth: .infinity, alignment: .leading)
        .animation(KoltarMotion.spring(KoltarSprings.standard, reduceMotion: reduceMotion), value: model.phase)
        .sensoryFeedback(.selection, trigger: model.selectionCount)
        .task(id: model.phase) {
            slowLoading = false
            guard model.phase == .loading else { return }
            try? await Task.sleep(for: .seconds(3))
            if !Task.isCancelled { withAnimation(KoltarMotion.focusShift) { slowLoading = true } }
        }
    }

    private var loading: some View {
        VStack(alignment: .leading, spacing: 12) {
            Text(model.destination.name)
                .koltarText(KoltarTypeScale.sheetTitle)
                .foregroundStyle(KoltarColor.ink)
                .fixedSize(horizontal: false, vertical: true)
            TarmacLoadingStrip(label: L10n.string("route.calculating"))
                .frame(maxWidth: 160)
            if slowLoading || reduceMotion {
                Text(L10n.string("route_loading_slow"))
                    .koltarText(KoltarTypeScale.secondary)
                    .foregroundStyle(KoltarColor.inkSecondary)
                    .fixedSize(horizontal: false, vertical: true)
            }
        }
    }

    private func failure(_ key: String) -> some View {
        VStack(alignment: .leading, spacing: 12) {
            Text(model.destination.name)
                .koltarText(KoltarTypeScale.sheetTitle)
                .foregroundStyle(KoltarColor.ink)
                .fixedSize(horizontal: false, vertical: true)
            Text(L10n.string(key))
                .koltarText(KoltarTypeScale.body)
                .foregroundStyle(KoltarColor.ink)
                .fixedSize(horizontal: false, vertical: true)
            // A closure can lift and a network can come back, so those get a retry.
            if ["route.failed", "route.blocked_by_closure", "map.waiting_for_location"].contains(key) {
                KoltarButton(title: L10n.string("common.retry"), kind: .tinted, action: onRetry)
            }
        }
    }

    private func summary(_ route: RouteCandidate) -> some View {
        VStack(alignment: .leading, spacing: 14) {
            VStack(alignment: .leading, spacing: 2) {
                HStack(alignment: .firstTextBaseline, spacing: 6) {
                    Text(ArrivalText.time(after: route.durationSeconds, from: .now, locale: model.language.locale))
                        .koltarText(KoltarTypeScale.etaFigure, tabular: true)
                        .contentTransition(.numericText())
                    Text(L10n.string("arrival_label"))
                        .koltarText(KoltarTypeScale.secondary)
                        .foregroundStyle(KoltarColor.inkSecondary)
                }
                .foregroundStyle(KoltarColor.ink)
                .accessibilityElement(children: .combine)
                Text(RouteText.summary(route, language: model.language))
                    .koltarText(KoltarTypeScale.body, tabular: true)
                    .foregroundStyle(KoltarColor.ink)
                    .contentTransition(.numericText())
                    .fixedSize(horizontal: false, vertical: true)
            }

            KoltarButton(title: L10n.string("route.start"), isEnabled: model.canStart) {
                startTaps += 1
                onStart()
            }
            .confirmPulse(trigger: startTaps, peak: 1.06)
        }
    }
}

/// Route lines in the app language.
enum RouteText {
    /// "21 min, 11.2 km, via M1"; French takes the article for road numbers only.
    static func summary(_ route: RouteCandidate, language: KoltarLanguage) -> String {
        let time = DurationText.string(seconds: route.durationSeconds)
        let distance = DistanceText.string(metres: route.distanceMetres, language: language)
        guard let road = route.mainRoad else { return L10n.string("list_and", time, distance) }
        return L10n.string(RoadName.key("route_summary", for: road), time, distance, road)
    }

    /// "via M1, 11.2 km" under a route in the list.
    static func viaDistance(_ route: RouteCandidate, language: KoltarLanguage) -> String {
        let distance = DistanceText.string(metres: route.distanceMetres, language: language)
        guard let road = route.mainRoad else { return distance }
        return L10n.string(RoadName.key("route_via_distance", for: road), road, distance)
    }
}
