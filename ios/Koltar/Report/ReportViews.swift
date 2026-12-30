import SwiftUI

/// "What do you see?": seven badges in a grid, grown out of the Report button. One tap on a
/// badge sends the report; the detail is added afterwards on the Undo bar.
struct ReportSheet: View {
    let onPick: (ReportKind) -> Void
    let onClose: () -> Void

    @Environment(\.locale) private var locale
    @State private var drained = false

    private let columns = Array(repeating: GridItem(.flexible(), spacing: 8, alignment: .top), count: 3)

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            HStack(alignment: .top, spacing: 8) {
                VStack(alignment: .leading, spacing: 4) {
                    Text(L10n.string("report_title"))
                        .koltarText(KoltarTypeScale.sheetTitle)
                        .foregroundStyle(KoltarColor.ink)
                    Text(L10n.string("report_safety"))
                        .koltarText(KoltarTypeScale.secondary)
                        .foregroundStyle(KoltarColor.inkSecondary)
                }
                .fixedSize(horizontal: false, vertical: true)
                Spacer(minLength: 0)
                GlassCircleButton(icon: .close, label: L10n.string("common.close"), action: onClose)
            }
            .padding(.leading, KoltarShape.contentInset)
            .padding(.trailing, 8)
            .padding(.top, 12)

            LazyVGrid(columns: columns, spacing: 8) {
                ForEach(ReportKind.allCases) { kind in
                    Button { onPick(kind) } label: { tile(kind) }
                        .buttonStyle(BadgeTileStyle())
                        .accessibilityLabel(L10n.string(kind.nameKey))
                }
            }
            .padding(KoltarShape.contentInset)
        }
        .fixedSize(horizontal: false, vertical: true)
        .background {
            // The yellow of the Report button drains to the sheet surface as it grows.
            RoundedRectangle(cornerRadius: KoltarShape.radiusSheetTop)
                .fill(KoltarColor.paintYellow)
                .opacity(drained ? 0 : 1)
        }
        .koltarGlass(.thick, in: .rect(cornerRadius: KoltarShape.radiusSheetTop))
        .onAppear {
            withAnimation(KoltarEasing.out.animation(milliseconds: 120)) { drained = true }
        }
    }

    private func tile(_ kind: ReportKind) -> some View {
        VStack(spacing: 8) {
            ReportBadge(kind: kind, size: 56)
            Text(label(kind))
                .koltarText(KoltarTypeScale.headline)
                .foregroundStyle(KoltarColor.ink)
                .multilineTextAlignment(.center)
                .fixedSize(horizontal: false, vertical: true)
        }
        .padding(.vertical, 10)
        .padding(.horizontal, 4)
        .frame(maxWidth: .infinity, minHeight: 108)
        .contentShape(.rect(cornerRadius: KoltarShape.radiusBadgeTilePressed))
    }

    /// French labels are hyphenated so "Embouteillage" breaks inside its column.
    private func label(_ kind: ReportKind) -> String {
        let text = L10n.string(kind.nameKey)
        return SoftHyphenation.hyphenated(text, locale: locale)
    }
}

/// A badge tile: a 16-corner tinted fill shows for the length of the press.
private struct BadgeTileStyle: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .background(
                configuration.isPressed ? KoltarColor.tintedFill : Color.clear,
                in: .rect(cornerRadius: KoltarShape.radiusBadgeTilePressed)
            )
            .scaleEffect(configuration.isPressed ? 0.96 : 1)
            .animation(KoltarMotion.press, value: configuration.isPressed)
    }
}

/// The bar that shows the moment a report is tapped: what was sent and where, Undo, and the
/// question whose chips refine it, with the timer shortening under a mask until the edit
/// window ends.
struct ReportSentBar: View {
    let model: ReportFlowModel
    let bar: ReportFlowModel.Bar

    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.locale) private var locale

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack(alignment: .center, spacing: 12) {
                ReportBadge(kind: bar.kind, size: 40)
                Text(headline)
                    .koltarText(KoltarTypeScale.headline)
                    .foregroundStyle(KoltarColor.ink)
                    .fixedSize(horizontal: false, vertical: true)
                Spacer(minLength: 8)
                if bar.phase == .failed {
                    KoltarButton(title: L10n.string("common.retry"), kind: .strong, height: KoltarShape.targetMin, fillsWidth: false) {
                        model.retry()
                    }
                } else if model.offersUndo {
                    KoltarButton(title: L10n.string("common.undo"), kind: .strong, height: KoltarShape.targetMin, fillsWidth: false) {
                        model.undo()
                    }
                    .frame(minWidth: 64)
                } else {
                    KoltarButton(title: L10n.string("common.close"), kind: .strong, height: KoltarShape.targetMin, fillsWidth: false) {
                        model.dismiss()
                    }
                    .frame(minWidth: 64)
                }
            }
            if bar.offersChoices {
                if let problem = bar.problem {
                    Text(text(for: problem))
                        .koltarText(KoltarTypeScale.secondary)
                        .foregroundStyle(KoltarColor.ink)
                        .fixedSize(horizontal: false, vertical: true)
                } else if let question = ReportText.questionKey(for: bar.kind) {
                    Text(L10n.string(question))
                        .koltarText(KoltarTypeScale.secondary)
                        .foregroundStyle(KoltarColor.inkSecondary)
                        .fixedSize(horizontal: false, vertical: true)
                }
                choices
            }
            if bar.phase != .failed {
                timer
            }
        }
        .padding(KoltarShape.contentInset)
        .koltarGlass(.thick, in: .rect(cornerRadius: KoltarShape.radiusSheetTop))
        .accessibilityElement(children: .contain)
    }

    private var headline: String {
        if bar.phase == .failed, let problem = bar.problem { return text(for: problem) }
        let line = ReportText.headline(for: bar)
        return L10n.format(line.key, line.arguments)
    }

    /// error.report_cooldown names the time the next report is taken.
    private func text(for problem: ReportFlowModel.Problem) -> String {
        guard let retryAt = problem.retryAt else { return L10n.string(problem.key) }
        let now = Date.now
        return L10n.string(problem.key, ArrivalText.time(after: retryAt.timeIntervalSince(now), from: now, locale: locale))
    }

    /// Capsules for the chips. Two or three share the row, four make a two-by-two grid and
    /// more go three to a row. Labels wrap inside their capsule instead of being cut.
    private var choices: some View {
        let options = bar.choices
        let perRow = switch options.count {
        case 4: 2
        case 0...3: max(options.count, 1)
        default: 3
        }
        let columns = Array(repeating: GridItem(.flexible(), spacing: 8), count: perRow)
        return LazyVGrid(columns: columns, spacing: 8) {
            ForEach(options) { choice in
                let chosen = bar.isChosen(choice)
                let label = L10n.format(choice.labelKey, choice.labelArguments)
                Button { model.choose(choice) } label: {
                    Text(SoftHyphenation.hyphenated(label, locale: locale))
                        .koltarText(KoltarTypeScale.button)
                        .foregroundStyle(chosen ? Color(light: KoltarPalette.white.light, dark: KoltarPalette.koltar900.dark) : KoltarColor.ink)
                        .multilineTextAlignment(.center)
                        .fixedSize(horizontal: false, vertical: true)
                        .padding(.horizontal, 10)
                        .padding(.vertical, 8)
                        .frame(maxWidth: .infinity, minHeight: 56)
                        .background(
                            chosen
                                ? Color(light: KoltarPalette.koltar900.light, dark: KoltarPalette.white.dark)
                                : KoltarColor.tintedFill,
                            in: .capsule
                        )
                        .contentShape(.capsule)
                }
                .buttonStyle(.koltarPress)
                .confirmPulse(trigger: model.refinedCount, peak: 1.06, isActive: chosen)
                .accessibilityLabel(label)
                .accessibilityAddTraits(chosen ? .isSelected : [])
            }
        }
    }

    /// Dashed timer that shortens from right to left, linear, until the bar's end: the server's
    /// edit deadline once it has answered.
    private var timer: some View {
        TimelineView(.animation) { context in
            let total = max(0.001, bar.endsAt.timeIntervalSince(bar.shownAt))
            let left = bar.endsAt.timeIntervalSince(context.date)
            let remaining = min(1, max(0, left / total))
            Canvas { canvas, size in
                var line = Path()
                line.move(to: CGPoint(x: 0, y: size.height / 2))
                line.addLine(to: CGPoint(x: size.width * remaining, y: size.height / 2))
                canvas.stroke(
                    line,
                    with: .color(colorScheme == .dark ? KoltarPalette.paintYellow.color : KoltarPalette.koltar900.color),
                    style: StrokeStyle(lineWidth: 3, lineCap: .butt, dash: [7, 7])
                )
            }
        }
        .frame(height: 3)
        .accessibilityHidden(true)
    }
}
