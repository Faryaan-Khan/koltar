import SwiftUI

/// Springs and timed curves from the motion tokens. With Reduce Motion every spring becomes a
/// 150 ms linear crossfade.
enum KoltarMotion {
    static func spring(_ token: KoltarSpringToken, reduceMotion: Bool) -> Animation {
        reduceMotion ? reduceMotionFade : token.animation
    }

    static var snappy: Animation { KoltarSprings.snappy.animation }
    static var standard: Animation { KoltarSprings.standard.animation }
    static var morph: Animation { KoltarSprings.morph.animation }
    static var confirm: Animation { KoltarSprings.confirm.animation }
    static var driving: Animation { KoltarSprings.driving.animation }

    static var press: Animation { KoltarEasing.out.animation(milliseconds: KoltarDurations.press) }
    static var crossfadeBlur: Animation { KoltarEasing.inOut.animation(milliseconds: KoltarDurations.crossfadeBlur) }
    static var focusShift: Animation { KoltarEasing.inOut.animation(milliseconds: KoltarDurations.focusShift) }
    static var sheetMask: Animation { KoltarEasing.out.animation(milliseconds: KoltarDurations.sheetMask) }
    static var reduceMotionFade: Animation { .linear(duration: Double(KoltarDurations.reduceMotionFade) / 1000) }

    /// Seconds for a duration token.
    static func seconds(_ milliseconds: Int) -> Double { Double(milliseconds) / 1000 }
}

/// Rubber band past the end of a drag: the further past the edge, the less the view follows.
enum RubberBand {
    /// `offset = (1 - 1 / (x * c / d + 1)) * d` for a finger `overshoot` points past the edge,
    /// with `dimension` the view's size along the drag. Keeps the sign of the overshoot.
    static func offset(overshoot: CGFloat, dimension: CGFloat, coefficient: CGFloat = KoltarRubberBandToken.coefficient) -> CGFloat {
        guard dimension > 0, overshoot != 0 else { return 0 }
        let x = abs(overshoot)
        let value = (1 - 1 / (x * coefficient / dimension + 1)) * dimension
        return overshoot < 0 ? -value : value
    }

    /// The offset for a drag of `translation` inside `range`; past either end it rubber-bands.
    static func clamp(_ translation: CGFloat, to range: ClosedRange<CGFloat>, dimension: CGFloat) -> CGFloat {
        if translation > range.upperBound {
            return range.upperBound + offset(overshoot: translation - range.upperBound, dimension: dimension)
        }
        if translation < range.lowerBound {
            return range.lowerBound + offset(overshoot: translation - range.lowerBound, dimension: dimension)
        }
        return translation
    }
}

extension View {
    /// Swaps content in place with a blurred crossfade when `value` changes: the old view blurs
    /// out as the new one blurs in. Reduce Motion gives a plain crossfade.
    func blurCrossfade<Value: Hashable>(on value: Value) -> some View {
        modifier(BlurCrossfade(value: value))
    }

    /// One pulse when `trigger` changes: scales to `peak` and back with the confirm spring,
    /// with a success haptic. Only while `isActive`; Reduce Motion keeps the haptic only.
    func confirmPulse<Trigger: Equatable>(
        trigger: Trigger,
        peak: CGFloat = 1.12,
        anchor: UnitPoint = .center,
        isActive: Bool = true
    ) -> some View {
        modifier(ConfirmPulse(trigger: trigger, peak: peak, anchor: anchor, isActive: isActive))
    }
}

private struct BlurCrossfade<Value: Hashable>: ViewModifier {
    let value: Value
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    func body(content: Content) -> some View {
        ZStack {
            content
                .id(value)
                .transition(reduceMotion ? AnyTransition.opacity : AnyTransition(.blurReplace))
        }
        .animation(reduceMotion ? KoltarMotion.reduceMotionFade : KoltarMotion.crossfadeBlur, value: value)
    }
}

private struct ConfirmPulse<Trigger: Equatable>: ViewModifier {
    let trigger: Trigger
    let peak: CGFloat
    let anchor: UnitPoint
    let isActive: Bool
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    func body(content: Content) -> some View {
        let animates = isActive && !reduceMotion
        let active = isActive
        let anchor = anchor
        let peak = peak
        let spring = Spring(response: KoltarSprings.confirm.response, dampingRatio: KoltarSprings.confirm.dampingFraction)
        content
            .keyframeAnimator(initialValue: CGFloat(1), trigger: trigger) { view, scale in
                view.scaleEffect(animates ? scale : 1, anchor: anchor)
            } keyframes: { _ in
                KeyframeTrack {
                    SpringKeyframe(peak, duration: KoltarSprings.confirm.response / 2, spring: spring)
                    SpringKeyframe(1, duration: KoltarSprings.confirm.response, spring: spring)
                }
            }
            .sensoryFeedback(.success, trigger: trigger) { _, _ in active }
    }
}

/// Pressed state within 80 ms: the control scales to 0.96, then springs back with snappy.
struct KoltarPressStyle: ButtonStyle {
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .scaleEffect(configuration.isPressed && !reduceMotion ? 0.96 : 1)
            .opacity(configuration.isPressed && reduceMotion ? 0.8 : 1)
            .animation(configuration.isPressed ? KoltarMotion.press : KoltarMotion.snappy, value: configuration.isPressed)
    }
}

extension ButtonStyle where Self == KoltarPressStyle {
    static var koltarPress: KoltarPressStyle { KoltarPressStyle() }
}
