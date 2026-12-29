import SwiftUI

/// Round map control: 52 circle (64 while driving), 24 glyph, clear glass that steps up when the
/// route or labels pass under it. The glyph swaps with a blurred crossfade.
struct MapButton: View {
    let icon: KoltarIcon
    let label: String
    var size: CGFloat = KoltarShape.mapButton
    var level: KoltarGlassLevel = .clear
    var controlID: String?
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            KoltarIconImage(icon: icon, size: size >= KoltarShape.targetDriving ? 28 : 24)
                .blurCrossfade(on: icon)
                .foregroundStyle(KoltarColor.ink)
                .frame(width: size, height: size)
                .contentShape(.circle)
        }
        .buttonStyle(.koltarPress)
        .koltarGlass(level, in: Circle(), controlID: controlID, carriesText: false, interactive: true)
        .accessibilityLabel(label)
    }
}

/// The Report button: a 64 paint-yellow circle low on the right edge, solid, with the glass
/// shadow. It pulses once when a report lands.
struct ReportButton: View {
    let pulse: Int
    var isEnabled = true
    let action: () -> Void

    @Environment(\.colorScheme) private var colorScheme

    var body: some View {
        Button(action: action) {
            KoltarIconImage(icon: .report, size: 28)
                .foregroundStyle(KoltarColor.paintYellowInk)
                .frame(width: KoltarShape.reportButton, height: KoltarShape.reportButton)
                .background(KoltarColor.paintYellow, in: .circle)
                .contentShape(.circle)
        }
        .buttonStyle(.koltarPress)
        .koltarShadow(dark: colorScheme == .dark)
        .confirmPulse(trigger: pulse)
        .opacity(isEnabled ? 1 : 0.45)
        .accessibilityLabel(L10n.string("report.button"))
    }
}

/// Solid capsule buttons. Paint-yellow is kept for driving actions (Go, Start, Report).
struct KoltarButton: View {
    enum Kind {
        /// Paint-yellow fill, koltar-900 text: Go and Start only.
        case primary
        /// koltar-900 fill, white text.
        case strong
        /// Tinted fill inside glass, neutral text.
        case tinted
        /// flamboyant-ink fill, white text: End.
        case destructive
    }

    let title: String
    var kind: Kind = .primary
    var height: CGFloat = 56
    var fillsWidth = true
    var isEnabled = true
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            Text(title)
                .koltarText(height >= KoltarShape.targetDriving ? KoltarTypeScale.drivingButton : KoltarTypeScale.button)
                .foregroundStyle(foreground)
                .multilineTextAlignment(.center)
                .fixedSize(horizontal: false, vertical: true)
                .padding(.horizontal, 20)
                .padding(.vertical, 8)
                .frame(maxWidth: fillsWidth ? .infinity : nil, minHeight: height)
                .background(fill, in: .capsule)
                .contentShape(.capsule)
        }
        .buttonStyle(.koltarPress)
        .opacity(isEnabled ? 1 : 0.45)
        .disabled(!isEnabled)
    }

    private var foreground: Color {
        switch kind {
        case .primary: KoltarColor.paintYellowInk
        case .strong: Color(light: KoltarPalette.white.light, dark: KoltarPalette.koltar900.dark)
        case .tinted: KoltarColor.ink
        case .destructive: KoltarPalette.white.color
        }
    }

    private var fill: Color {
        switch kind {
        case .primary: KoltarColor.paintYellow
        case .strong: Color(light: KoltarPalette.koltar900.light, dark: KoltarPalette.white.dark)
        case .tinted: KoltarColor.tintedFill
        case .destructive: KoltarColor.flamboyantInk
        }
    }
}

/// Close and Back: a 44 circle of regular glass inside a 48 target.
struct GlassCircleButton: View {
    let icon: KoltarIcon
    let label: String
    var diameter: CGFloat = 44
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            KoltarIconImage(icon: icon, size: 20)
                .foregroundStyle(KoltarColor.ink)
                .frame(width: diameter, height: diameter)
                .koltarGlass(.regular, in: Circle(), carriesText: false, interactive: true)
                .frame(width: max(diameter, KoltarShape.targetMin), height: max(diameter, KoltarShape.targetMin))
                .contentShape(.rect)
        }
        .buttonStyle(.koltarPress)
        .accessibilityLabel(label)
    }
}

/// "© OpenStreetMap contributors" on an 85% plate, not glass, on every map.
struct MapAttribution: View {
    var body: some View {
        Text(L10n.string("map.attribution"))
            .koltarText(KoltarTypeScale.caption)
            .foregroundStyle(KoltarColor.inkSecondary)
            .padding(.horizontal, 8)
            .padding(.vertical, 3)
            .background(KoltarColor.attributionPlate, in: .capsule)
            .accessibilityAddTraits(.isStaticText)
    }
}

/// Drag handle on resting sheets: 36 by 5.
struct SheetHandle: View {
    var body: some View {
        Capsule()
            .fill(KoltarColor.inkSecondary.opacity(0.45))
            .frame(width: 36, height: 5)
            .padding(.top, 8)
            .accessibilityHidden(true)
    }
}

/// Loading state drawn as a short strip of koltar-900 tarmac whose dashed yellow centre line
/// slides along. Static with Reduce Motion.
struct TarmacLoadingStrip: View {
    let label: String
    var height: CGFloat = 8
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        TimelineView(.animation(minimumInterval: nil, paused: reduceMotion)) { context in
            let phase = reduceMotion
                ? 0
                : CGFloat(context.date.timeIntervalSinceReferenceDate * 28).truncatingRemainder(dividingBy: 14)
            Canvas { canvas, size in
                let strip = Capsule().path(in: CGRect(origin: .zero, size: size))
                canvas.fill(strip, with: .color(KoltarPalette.koltar900.color))
                var centre = Path()
                centre.move(to: CGPoint(x: size.height / 2, y: size.height / 2))
                centre.addLine(to: CGPoint(x: size.width - size.height / 2, y: size.height / 2))
                canvas.stroke(
                    centre,
                    with: .color(KoltarPalette.paintYellow.color),
                    style: StrokeStyle(lineWidth: 2.5, dash: [7, 7], dashPhase: -phase)
                )
            }
        }
        .frame(height: height)
        .accessibilityElement()
        .accessibilityLabel(label)
        .accessibilityAddTraits(.updatesFrequently)
    }
}

/// A row in a glass sheet: glyph, text, optional second line and trailing content, at least 56 tall.
struct SheetRow<Trailing: View>: View {
    let icon: KoltarIcon?
    let title: String
    var subtitle: String?
    var minHeight: CGFloat = 56
    let action: () -> Void
    @ViewBuilder var trailing: () -> Trailing

    var body: some View {
        Button(action: action) {
            HStack(spacing: 14) {
                if let icon {
                    KoltarIconImage(icon: icon, size: 24)
                        .foregroundStyle(KoltarColor.ink)
                }
                VStack(alignment: .leading, spacing: 2) {
                    Text(title)
                        .koltarText(KoltarTypeScale.headline)
                        .foregroundStyle(KoltarColor.ink)
                    if let subtitle {
                        Text(subtitle)
                            .koltarText(KoltarTypeScale.secondary)
                            .foregroundStyle(KoltarColor.inkSecondary)
                    }
                }
                .multilineTextAlignment(.leading)
                .fixedSize(horizontal: false, vertical: true)
                Spacer(minLength: 8)
                trailing()
            }
            .padding(.horizontal, KoltarShape.contentInset)
            .frame(minHeight: minHeight)
            .contentShape(.rect)
        }
        .buttonStyle(.koltarPress)
    }
}

extension SheetRow where Trailing == EmptyView {
    init(icon: KoltarIcon?, title: String, subtitle: String? = nil, minHeight: CGFloat = 56, action: @escaping () -> Void) {
        self.init(icon: icon, title: title, subtitle: subtitle, minHeight: minHeight, action: action) { EmptyView() }
    }
}
