import SwiftUI
import UIKit

/// Explains why Koltar needs location before iOS asks. Two choices only, both at thumb height.
struct LocationPermissionView: View {
    let onAllow: () -> Void
    let onNotNow: () -> Void

    @State private var stage = 0
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            Spacer(minLength: 24)

            puck
                .opacity(stage >= 1 ? 1 : 0)
                .scaleEffect(stage >= 1 ? 1 : 0.85, anchor: .bottomLeading)
                .padding(.bottom, 28)
                .accessibilityHidden(true)

            VStack(alignment: .leading, spacing: KoltarMetrics.gap) {
                Text(L10n.string("permission.location_title"))
                    .font(KoltarFont.sheetTitle)
                    .foregroundStyle(KoltarColor.primaryText)
                    .fixedSize(horizontal: false, vertical: true)
                    .accessibilityAddTraits(.isHeader)
                Text(L10n.string("permission.location_body", L10n.appName))
                    .font(KoltarFont.body)
                    .foregroundStyle(KoltarColor.secondaryText)
                    .fixedSize(horizontal: false, vertical: true)
                Text(L10n.string("permission.location_background"))
                    .font(KoltarFont.detail)
                    .foregroundStyle(KoltarColor.secondaryText)
                    .fixedSize(horizontal: false, vertical: true)
            }
            .opacity(stage >= 2 ? 1 : 0)
            .offset(y: stage >= 2 ? 0 : 12)

            Spacer(minLength: 32)

            GlassEffectContainer(spacing: KoltarMetrics.gap) {
                VStack(spacing: KoltarMetrics.gap) {
                    PrimaryActionButton(title: L10n.string("permission.allow"), action: onAllow)
                    SecondaryActionButton(title: L10n.string("permission.not_now"), action: onNotNow)
                        .frame(maxWidth: .infinity)
                }
            }
            .opacity(stage >= 3 ? 1 : 0)
        }
        .padding(.horizontal, 24)
        .padding(.bottom, 16)
        .frame(maxWidth: 560)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(KoltarColor.appBackground.ignoresSafeArea())
        .task { await reveal() }
    }

    /// The puck in Koltar's colours: dark disc, yellow chevron.
    private var puck: some View {
        Image(systemName: "location.north.fill")
            .font(.system(size: 34, weight: .bold))
            .foregroundStyle(KoltarColor.paintYellow)
            .frame(width: 88, height: 88)
            .background(KoltarColor.koltar900, in: .circle)
            .overlay(Circle().strokeBorder(.white, lineWidth: 3))
    }

    /// One element takes focus at a time: the puck, then the reason, then the choices.
    private func reveal() async {
        if reduceMotion {
            stage = 3
            return
        }
        for next in 1...3 {
            withAnimation(KoltarMotion.expand) { stage = next }
            try? await Task.sleep(for: .seconds(KoltarMotion.stageDelay))
        }
    }
}

/// Shown on the map after location was refused: what still works, and the way back.
struct LocationDeniedBanner: View {
    var body: some View {
        HStack(alignment: .center, spacing: KoltarMetrics.gap) {
            Image(systemName: "location.slash")
                .font(.title3.weight(.semibold))
                .foregroundStyle(KoltarColor.primaryText)
                .accessibilityHidden(true)
            Text(L10n.string("permission.location_denied"))
                .font(KoltarFont.detail)
                .foregroundStyle(KoltarColor.primaryText)
                .fixedSize(horizontal: false, vertical: true)
            Spacer(minLength: 0)
            Button(L10n.string("permission.open_settings")) {
                if let url = URL(string: UIApplication.openSettingsURLString) {
                    UIApplication.shared.open(url)
                }
            }
            .font(KoltarFont.label)
            .buttonStyle(.glass)
            .frame(minHeight: 48)
        }
        .padding(KoltarMetrics.gap)
        .glassEffect(.regular, in: .rect(cornerRadius: KoltarMetrics.buttonCorner))
    }
}
