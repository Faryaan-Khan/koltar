@preconcurrency import FerrostarCoreFFI
import SwiftUI

/// The next manoeuvre on a floating solid koltar-900 panel under the status bar, the one large
/// object while driving: glyph, distance (largest), the instruction, and lanes when known.
/// The Then row slides down from under it when the next manoeuvre is within 500 m.
struct InstructionPanel: View {
    let summary: GuidanceSummary
    let arrived: Bool
    let rerouting: Bool
    let language: KoltarLanguage
    /// The smaller panel of the route overview.
    var compact = false

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @ScaledMetric(relativeTo: .largeTitle) private var glyphSize: CGFloat = 56

    var body: some View {
        VStack(spacing: 0) {
            main
                .background(KoltarPalette.koltar900.color, in: .rect(cornerRadius: KoltarShape.radiusFloatingPanel))
                .zIndex(1)
            if let then = summary.then, !compact, !arrived {
                thenRow(then)
                    .transition(.move(edge: .top).combined(with: .opacity))
            }
        }
        .koltarShadow(dark: true)
        .dynamicTypeSize(...DynamicTypeSize.accessibility1)
        .animation(KoltarMotion.spring(KoltarSprings.driving, reduceMotion: reduceMotion), value: summary.then)
        .animation(KoltarMotion.spring(KoltarSprings.driving, reduceMotion: reduceMotion), value: compact)
    }

    private var main: some View {
        VStack(alignment: .leading, spacing: 10) {
            ViewThatFits(in: .horizontal) {
                HStack(alignment: .center, spacing: 16) {
                    glyph
                    distanceAndInstruction
                }
                // Distance and street no longer fit side by side: the distance gets its own line.
                VStack(alignment: .leading, spacing: 8) {
                    HStack(spacing: 16) {
                        glyph
                        distance
                    }
                    instruction
                }
            }
            if !summary.lanes.isEmpty, !compact, !arrived {
                LaneRow(lanes: summary.lanes)
            }
        }
        .foregroundStyle(KoltarPalette.white.color)
        .padding(.horizontal, 20)
        .padding(.vertical, compact ? 12 : 16)
        .frame(maxWidth: .infinity, alignment: .leading)
        .accessibilityElement(children: .combine)
    }

    /// What the glyph shows, so a change crossfades.
    private enum GlyphContent: Hashable {
        case icon(KoltarIcon)
        case roundabout(degrees: Int)
    }

    private var glyphContent: GlyphContent {
        if !arrived, let degrees = summary.roundaboutDegrees {
            return .roundabout(degrees: Int(degrees.rounded()))
        }
        return .icon(arrived ? .arrive : summary.glyph)
    }

    /// Roundabouts are drawn for the exit's own angle when the router gives it; every other
    /// manoeuvre, and a roundabout without the angle, uses the icon set.
    @ViewBuilder
    private var glyphImage: some View {
        let size = compact ? glyphSize * 0.6 : glyphSize
        switch glyphContent {
        case let .roundabout(degrees):
            RoundaboutGlyph(degrees: Double(degrees), size: size)
        case let .icon(icon):
            KoltarIconImage(icon: icon, size: size)
        }
    }

    private var glyph: some View {
        glyphImage
            .blurCrossfade(on: glyphContent)
            .foregroundStyle(KoltarPalette.white.color)
    }

    private var distanceAndInstruction: some View {
        VStack(alignment: .leading, spacing: 4) {
            distance
            instruction
        }
    }

    @ViewBuilder
    private var distance: some View {
        if !arrived, let metres = summary.distanceMetres {
            Text(DistanceText.string(metres: metres, language: language))
                .koltarText(compact ? KoltarTypeScale.etaFigure : KoltarTypeScale.manoeuvreDistance, tabular: true)
                .contentTransition(.numericText())
                .fixedSize()
        }
    }

    private var instruction: some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(arrived ? L10n.string("ar_title") : (summary.instruction ?? L10n.string("nav.unnamed_road")))
                .koltarText(compact ? KoltarTypeScale.headline : KoltarTypeScale.instruction)
                .fixedSize(horizontal: false, vertical: true)
            if rerouting {
                Text(L10n.string("nav.rerouting"))
                    .koltarText(KoltarTypeScale.secondary)
                    .foregroundStyle(KoltarPalette.koltar200.color)
            }
        }
    }

    private func thenRow(_ then: String) -> some View {
        Text(L10n.string("then_instruction", then))
            .koltarText(KoltarTypeScale.headline)
            .foregroundStyle(KoltarPalette.white.color)
            .fixedSize(horizontal: false, vertical: true)
            .padding(.horizontal, 20)
            .padding(.top, 10 + KoltarShape.radiusFloatingPanel / 2)
            .padding(.bottom, 10)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(
                KoltarPalette.koltar700.color,
                in: UnevenRoundedRectangle(bottomLeadingRadius: 22, bottomTrailingRadius: 22)
            )
            .padding(.horizontal, 12)
            .padding(.top, -KoltarShape.radiusFloatingPanel / 2)
    }
}

/// Lanes for the next manoeuvre: the lanes to use on koltar-600 tiles with a white glyph,
/// the others with a koltar-300 glyph.
private struct LaneRow: View {
    let lanes: [LaneInfo]

    var body: some View {
        HStack(spacing: 6) {
            ForEach(Array(lanes.enumerated()), id: \.offset) { _, lane in
                let direction = lane.active ? (lane.activeDirection ?? lane.directions.first) : lane.directions.first
                KoltarIconImage(icon: LaneGlyph.icon(for: direction ?? "straight"), size: 22)
                    .foregroundStyle(lane.active ? KoltarPalette.white.color : KoltarPalette.koltar300.color)
                    .frame(width: 40, height: 40)
                    .background(
                        lane.active ? KoltarPalette.koltar600.color : Color.clear,
                        in: .rect(cornerRadius: 12)
                    )
                    .overlay {
                        if lane.active {
                            RoundedRectangle(cornerRadius: 12).strokeBorder(KoltarPalette.paintYellow.color, lineWidth: 2)
                        }
                    }
            }
        }
        .accessibilityHidden(true)
    }
}
