import SwiftUI

/// Bottom of the route preview: arrival time first, then the summary, the route choice
/// and Start. While routes load, the tarmac strip rolls; on failure one clear message.
struct RoutePanel: View {
    let model: RoutePreviewViewModel
    let onStart: () -> Void
    let onRetry: () -> Void

    @State private var startTaps = 0

    var body: some View {
        VStack(alignment: .leading, spacing: KoltarMetrics.gap) {
            switch model.phase {
            case .loading:
                loading
            case let .failed(messageKey):
                failure(messageKey)
            case .loaded:
                if let route = model.selected {
                    summary(route)
                        .transition(.opacity.combined(with: .move(edge: .bottom)))
                }
            }
        }
        .padding(KoltarMetrics.edge)
        .frame(maxWidth: .infinity, alignment: .leading)
        .animation(KoltarMotion.expand, value: model.phase)
        .sensoryFeedback(.selection, trigger: model.selectionCount)
        .sensoryFeedback(.impact(weight: .medium), trigger: startTaps)
    }

    private var loading: some View {
        VStack(alignment: .leading, spacing: KoltarMetrics.gap) {
            Text(model.destination.name)
                .font(KoltarFont.sheetTitle)
                .foregroundStyle(KoltarColor.primaryText)
                .fixedSize(horizontal: false, vertical: true)
            TarmacProgressView(label: L10n.string("route.calculating"))
            Text(L10n.string("route.calculating"))
                .font(KoltarFont.body)
                .foregroundStyle(KoltarColor.secondaryText)
        }
    }

    private func failure(_ key: String) -> some View {
        VStack(alignment: .leading, spacing: KoltarMetrics.gap) {
            Text(model.destination.name)
                .font(KoltarFont.sheetTitle)
                .foregroundStyle(KoltarColor.primaryText)
                .fixedSize(horizontal: false, vertical: true)
            Label {
                Text(L10n.string(key))
                    .fixedSize(horizontal: false, vertical: true)
            } icon: {
                Image(systemName: Self.symbol(forMessage: key))
            }
            .font(KoltarFont.body)
            .foregroundStyle(KoltarColor.primaryText)
            // A closure can lift and a network can come back, so those get a retry.
            if ["route.failed", "route.blocked_by_closure", "map.waiting_for_location"].contains(key) {
                SecondaryActionButton(title: L10n.string("common.retry"), action: onRetry)
            }
        }
    }

    private static func symbol(forMessage key: String) -> String {
        switch key {
        case "route.no_road_link": "water.waves"
        case "route.blocked_by_closure": "xmark.octagon"
        case "route.outside_coverage": "map"
        default: "exclamationmark.triangle"
        }
    }

    private func summary(_ route: RouteCandidate) -> some View {
        VStack(alignment: .leading, spacing: KoltarMetrics.gap) {
            VStack(alignment: .leading, spacing: 4) {
                Text(ArrivalText.string(after: route.durationSeconds, language: model.language))
                    .font(KoltarFont.arrival)
                    .foregroundStyle(KoltarColor.primaryText)
                    .contentTransition(.numericText())
                Text(summaryLine(route))
                    .font(KoltarFont.summary)
                    .foregroundStyle(KoltarColor.primaryText)
                    .contentTransition(.numericText())
                Text(L10n.string(route.id == model.routes.first?.id ? "route.fastest" : "route.alternative"))
                    .font(KoltarFont.body)
                    .foregroundStyle(KoltarColor.secondaryText)
            }
            .fixedSize(horizontal: false, vertical: true)

            if model.routes.count > 1 {
                RouteChoiceBar(model: model)
            }

            PrimaryActionButton(title: L10n.string("route.start"), isEnabled: model.canStart) {
                startTaps += 1
                onStart()
            }
        }
    }

    /// "25 min, 31,4 km" with "Via M1" when the main road is known.
    private func summaryLine(_ route: RouteCandidate) -> String {
        let time = DurationText.string(seconds: route.durationSeconds)
        let distance = DistanceText.string(metres: route.distanceMetres, language: model.language)
        var parts = [time, distance]
        if let road = route.mainRoad { parts.append(L10n.string("route.via", road)) }
        return parts.joined(separator: ", ")
    }
}

/// Up to three routes side by side, each with its time. The chosen one is filled dark and
/// pulses when picked; the map strip moves to it at the same moment.
private struct RouteChoiceBar: View {
    let model: RoutePreviewViewModel

    var body: some View {
        HStack(spacing: 8) {
            ForEach(Array(model.routes.enumerated()), id: \.element.id) { index, route in
                let chosen = index == model.selectedIndex
                Button {
                    withAnimation(KoltarMotion.quick) { model.select(index) }
                } label: {
                    Text(DurationText.compact(seconds: route.durationSeconds))
                        .font(KoltarFont.rowTitle.monospacedDigit())
                        .foregroundStyle(chosen ? Color.white : KoltarColor.primaryText)
                        .frame(maxWidth: .infinity, minHeight: 48)
                        .background(
                            chosen ? KoltarColor.koltar900 : KoltarColor.disc,
                            in: .rect(cornerRadius: 12)
                        )
                        .contentShape(.rect(cornerRadius: 12))
                }
                .buttonStyle(.plain)
                .scaleEffect(chosen ? 1 : 0.97)
                .phaseAnimator([false, true], trigger: chosen ? model.selectionCount : 0) { content, pulsing in
                    content.scaleEffect(pulsing ? 1.04 : 1)
                } animation: { _ in KoltarMotion.pulse }
                .accessibilityLabel(L10n.string(index == 0 ? "route.fastest" : "route.alternative"))
                .accessibilityValue(DurationText.string(seconds: route.durationSeconds))
                .accessibilityAddTraits(chosen ? .isSelected : [])
            }
        }
    }
}
