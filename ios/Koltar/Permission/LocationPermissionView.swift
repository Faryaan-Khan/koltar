import SwiftUI

/// Explains why Koltar needs location before iOS asks. Continue shows the system prompt;
/// Not now opens the map on Port Louis and asks again on the first Locate or Start tap.
struct LocationPermissionView: View {
    let onAllow: () -> Void
    let onNotNow: () -> Void

    /// Onboarding heading, 28/34 bold, as the menu spec proposes it.
    private static let heading = KoltarTypeStyle(size: 28, lineHeight: 34, weight: 700, anchor: .title, maxScale: nil)

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            Spacer(minLength: 24)

            KoltarIconImage(icon: .locate, size: 32)
                .foregroundStyle(KoltarColor.ink)
                .frame(width: 64, height: 64)
                .background(Color(light: KoltarPalette.koltar100.light, dark: KoltarPalette.koltar700.dark), in: .circle)
                .padding(.bottom, 24)

            VStack(alignment: .leading, spacing: 12) {
                Text(L10n.string("loc_title"))
                    .koltarText(Self.heading)
                    .foregroundStyle(KoltarColor.ink)
                    .accessibilityAddTraits(.isHeader)
                Text(L10n.string("permission.location_body", L10n.appName))
                    .koltarText(KoltarTypeScale.body)
                    .foregroundStyle(KoltarColor.inkSecondary)
                Text(L10n.string("permission.location_background"))
                    .koltarText(KoltarTypeScale.body)
                    .foregroundStyle(KoltarColor.inkSecondary)
                Text(L10n.string("loc_hint_ios"))
                    .koltarText(KoltarTypeScale.body)
                    .foregroundStyle(KoltarColor.ink)
            }
            .fixedSize(horizontal: false, vertical: true)

            Spacer(minLength: 32)

            VStack(spacing: 8) {
                KoltarButton(title: L10n.string("permission.continue"), kind: .strong, action: onAllow)
                Button(action: onNotNow) {
                    Text(L10n.string("permission.not_now"))
                        .koltarText(KoltarTypeScale.button)
                        .foregroundStyle(KoltarColor.ink)
                        .frame(maxWidth: .infinity, minHeight: 56)
                        .contentShape(.rect)
                }
                .buttonStyle(.koltarPress)
            }
        }
        .padding(.horizontal, 24)
        .padding(.bottom, 16)
        .frame(maxWidth: 560)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(KoltarColor.page.ignoresSafeArea())
    }
}
