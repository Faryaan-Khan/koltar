import SwiftUI

/// Draws text in one step of the type scale: the system font at the token size, scaled by
/// Dynamic Type with the style's anchor and capped at the style's largest factor.
private struct KoltarTextModifier: ViewModifier {
    let style: KoltarTypeStyle
    let tabular: Bool
    @ScaledMetric private var scaledSize: CGFloat

    init(style: KoltarTypeStyle, tabular: Bool) {
        self.style = style
        self.tabular = tabular
        _scaledSize = ScaledMetric(wrappedValue: style.size, relativeTo: style.anchor.textStyle)
    }

    func body(content: Content) -> some View {
        let size = style.cappedSize(scaled: scaledSize)
        let base = Font.system(size: size, weight: style.fontWeight)
        content
            .font(tabular ? base.monospacedDigit() : base)
            .lineHeight(.exact(points: style.lineHeight(forSize: size)))
    }
}

extension View {
    /// Text in a Koltar type style. Pass `tabular` for every time, distance and speed.
    func koltarText(_ style: KoltarTypeStyle, tabular: Bool = false) -> some View {
        modifier(KoltarTextModifier(style: style, tabular: tabular))
    }
}
