import CoreGraphics
import Foundation
import SwiftUI
import UIKit

/// One colour token: its design name and its sRGB value in the light and dark themes.
struct KoltarColorToken: Sendable, Hashable {
    let name: String
    let light: UInt32
    let dark: UInt32

    /// Follows the interface style when the two values differ.
    var color: Color {
        light == dark ? Color(hex: light) : Color(light: light, dark: dark)
    }

    var uiColor: UIColor {
        light == dark ? UIColor(hex: light) : UIColor { UIColor(hex: $0.userInterfaceStyle == .dark ? self.dark : self.light) }
    }

    func value(dark isDark: Bool) -> UInt32 { isDark ? dark : light }

    func color(dark isDark: Bool) -> Color { Color(hex: value(dark: isDark)) }

    func uiColor(dark isDark: Bool) -> UIColor { UIColor(hex: value(dark: isDark)) }
}

/// A foreground and background pair with the contrast ratio the design system recorded.
struct KoltarContrastPair: Sendable, Hashable {
    let foreground: UInt32
    let background: UInt32
    let ratio: Double
}

/// WCAG 2.x contrast, computed from sRGB values.
enum KoltarContrast {
    static func relativeLuminance(_ hex: UInt32) -> Double {
        func channel(_ value: UInt32) -> Double {
            let c = Double(value) / 255
            return c <= 0.040_45 ? c / 12.92 : pow((c + 0.055) / 1.055, 2.4)
        }
        let r = channel((hex >> 16) & 0xFF)
        let g = channel((hex >> 8) & 0xFF)
        let b = channel(hex & 0xFF)
        return 0.2126 * r + 0.7152 * g + 0.0722 * b
    }

    static func ratio(_ a: UInt32, _ b: UInt32) -> Double {
        let la = relativeLuminance(a)
        let lb = relativeLuminance(b)
        return (max(la, lb) + 0.05) / (min(la, lb) + 0.05)
    }

    /// The colour seen when `top` at `alpha` covers `bottom`.
    static func composite(_ top: UInt32, alpha: Double, over bottom: UInt32) -> UInt32 {
        func mix(_ shift: UInt32) -> UInt32 {
            let t = Double((top >> shift) & 0xFF)
            let b = Double((bottom >> shift) & 0xFF)
            return UInt32((t * alpha + b * (1 - alpha)).rounded()) << shift
        }
        return mix(16) | mix(8) | mix(0)
    }
}

/// One step of the type scale.
struct KoltarTypeStyle: Sendable, Hashable {
    /// The Dynamic Type style a size scales with.
    enum Anchor: Sendable, Hashable {
        case largeTitle, title, title2, title3, headline, body, callout, subheadline, footnote, caption, caption2

        var textStyle: Font.TextStyle {
            switch self {
            case .largeTitle: .largeTitle
            case .title: .title
            case .title2: .title2
            case .title3: .title3
            case .headline: .headline
            case .body: .body
            case .callout: .callout
            case .subheadline: .subheadline
            case .footnote: .footnote
            case .caption: .caption
            case .caption2: .caption2
            }
        }
    }

    let size: CGFloat
    let lineHeight: CGFloat
    let weight: Int
    let anchor: Anchor
    /// Largest Dynamic Type factor before the size stops growing; nil scales freely.
    let maxScale: CGFloat?

    var fontWeight: Font.Weight {
        switch weight {
        case ..<350: .light
        case ..<450: .regular
        case ..<550: .medium
        case ..<650: .semibold
        case ..<750: .bold
        default: .heavy
        }
    }

    /// The size to draw at, given the size Dynamic Type scaled it to.
    func cappedSize(scaled: CGFloat) -> CGFloat {
        guard let maxScale else { return scaled }
        return min(scaled, size * maxScale)
    }

    /// Line height for a drawn size, keeping the token's ratio.
    func lineHeight(forSize drawn: CGFloat) -> CGFloat {
        lineHeight * drawn / size
    }
}

/// Glass tint values for one level.
struct KoltarGlassToken: Sendable, Hashable {
    let blurRadius: CGFloat
    let saturation: CGFloat
    let lightTint: UInt32
    let lightAlpha: Double
    let darkTint: UInt32
    let darkAlpha: Double
}

/// A spring as iOS response and damping fraction.
struct KoltarSpringToken: Sendable, Hashable {
    let response: Double
    let dampingFraction: Double

    var animation: Animation {
        .spring(response: response, dampingFraction: dampingFraction)
    }

    /// Stiffness for mass 1, as the Compose side uses it: (2 pi / response)^2.
    var stiffness: Double {
        let omega = 2 * Double.pi / response
        return omega * omega
    }
}

/// Control points of a cubic bezier timing curve.
struct KoltarBezier: Sendable, Hashable {
    let x1: Double
    let y1: Double
    let x2: Double
    let y2: Double

    func animation(milliseconds: Int) -> Animation {
        .timingCurve(x1, y1, x2, y2, duration: Double(milliseconds) / 1000)
    }
}

extension KoltarBezier {
    /// Progress at time `t` (0...1) along the curve, for animations driven frame by frame.
    func value(at t: Double) -> Double {
        let t = min(max(t, 0), 1)
        func coordinate(_ s: Double, _ p1: Double, _ p2: Double) -> Double {
            let inverse = 1 - s
            return 3 * inverse * inverse * s * p1 + 3 * inverse * s * s * p2 + s * s * s
        }
        func slope(_ s: Double, _ p1: Double, _ p2: Double) -> Double {
            let inverse = 1 - s
            return 3 * inverse * inverse * p1 + 6 * inverse * s * (p2 - p1) + 3 * s * s * (1 - p2)
        }
        // Solve x(s) = t: Newton first, bisection when the slope is too flat.
        var s = t
        for _ in 0..<8 {
            let error = coordinate(s, x1, x2) - t
            if abs(error) < 1e-6 { return coordinate(s, y1, y2) }
            let d = slope(s, x1, x2)
            if abs(d) < 1e-6 { break }
            s = min(max(s - error / d, 0), 1)
        }
        var low = 0.0
        var high = 1.0
        s = t
        for _ in 0..<40 {
            let x = coordinate(s, x1, x2)
            if abs(x - t) < 1e-6 { break }
            if x < t { low = s } else { high = s }
            s = (low + high) / 2
        }
        return coordinate(s, y1, y2)
    }
}

extension KoltarTypeStyle {
    /// The same size and line height at another weight, for the emphasised words the specs
    /// call for ("Fastest" in semibold at the secondary size).
    func weighted(_ weight: Int) -> KoltarTypeStyle {
        KoltarTypeStyle(size: size, lineHeight: lineHeight, weight: weight, anchor: anchor, maxScale: maxScale)
    }
}
