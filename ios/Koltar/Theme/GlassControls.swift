import SwiftUI

/// Round glass button on the right edge of the map. The icon crossfades when it changes
/// and bounces once when tapped, so the press is confirmed even before the map moves.
struct MapCircleButton: View {
    let systemImage: String
    let label: String
    var size: CGFloat = KoltarMetrics.mapButton
    let action: () -> Void

    @State private var taps = 0

    var body: some View {
        Button {
            taps += 1
            action()
        } label: {
            Image(systemName: systemImage)
                .font(.system(size: size * 0.38, weight: .semibold))
                .contentTransition(.symbolEffect(.replace))
                .symbolEffect(.bounce, value: taps)
                .foregroundStyle(KoltarColor.primaryText)
                .frame(width: size, height: size)
                .contentShape(.circle)
        }
        .buttonStyle(.plain)
        .glassEffect(.regular.interactive(), in: .circle)
        .accessibilityLabel(label)
    }
}

/// Paint-yellow action (Start). Full width, 56 pt tall, yellow-tinted glass with dark text.
struct PrimaryActionButton: View {
    let title: String
    var isEnabled = true
    var height: CGFloat = KoltarMetrics.primaryButton
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            Text(title)
                .font(.headline)
                .foregroundStyle(KoltarColor.paintYellowInk)
                .multilineTextAlignment(.center)
                .frame(maxWidth: .infinity, minHeight: height)
                .contentShape(.rect(cornerRadius: KoltarMetrics.buttonCorner))
        }
        .buttonStyle(.plain)
        .glassEffect(
            .regular.tint(KoltarColor.paintYellow).interactive(),
            in: .rect(cornerRadius: KoltarMetrics.buttonCorner)
        )
        .opacity(isEnabled ? 1 : 0.45)
        .disabled(!isEnabled)
    }
}

/// Secondary action on plain glass, same height as the primary one.
struct SecondaryActionButton: View {
    let title: String
    var height: CGFloat = KoltarMetrics.primaryButton
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            Text(title)
                .font(.headline)
                .foregroundStyle(KoltarColor.primaryText)
                .multilineTextAlignment(.center)
                .padding(.horizontal, 20)
                .frame(minHeight: height)
                .contentShape(.rect(cornerRadius: KoltarMetrics.buttonCorner))
        }
        .buttonStyle(.plain)
        .glassEffect(.regular.interactive(), in: .rect(cornerRadius: KoltarMetrics.buttonCorner))
    }
}

/// "© OpenStreetMap contributors", always on screen over the map.
struct MapAttributionLabel: View {
    var body: some View {
        Text(L10n.string("map.attribution"))
            .font(.caption2.weight(.semibold))
            .foregroundStyle(KoltarColor.secondaryText)
            .padding(.horizontal, 8)
            .padding(.vertical, 4)
            .glassEffect(.regular, in: .capsule)
            .accessibilityAddTraits(.isStaticText)
    }
}

/// Loading state drawn as Koltar's tarmac strip, with the centre line rolling forward.
struct TarmacProgressView: View {
    let label: String
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        TimelineView(.animation(minimumInterval: nil, paused: reduceMotion)) { context in
            let phase = reduceMotion
                ? 0
                : CGFloat(context.date.timeIntervalSinceReferenceDate * 28).truncatingRemainder(dividingBy: 14)
            Canvas { canvas, size in
                let strip = Capsule().path(in: CGRect(origin: .zero, size: size))
                canvas.fill(strip, with: .color(KoltarColor.koltar900))
                var centre = Path()
                centre.move(to: CGPoint(x: size.height / 2, y: size.height / 2))
                centre.addLine(to: CGPoint(x: size.width - size.height / 2, y: size.height / 2))
                canvas.stroke(
                    centre,
                    with: .color(KoltarColor.paintYellow),
                    style: StrokeStyle(lineWidth: 2.5, dash: [7, 7], dashPhase: -phase)
                )
            }
        }
        .frame(height: 8)
        .accessibilityElement()
        .accessibilityLabel(label)
        .accessibilityAddTraits(.updatesFrequently)
    }
}
