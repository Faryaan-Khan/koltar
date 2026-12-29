import SwiftUI
import UIKit

/// Koltar colour tokens (design brief, Dec 30). Glass surfaces use the system materials;
/// these colours tint them and fill the brand elements.
enum KoltarColor {
    // Brand neutrals
    static let koltar900 = Color(hex: 0x1B1E22)
    static let koltar700 = Color(hex: 0x2C3137)
    static let koltar500 = Color(hex: 0x4B535C)
    static let koltar300 = Color(hex: 0x8C959E)
    static let koltar100 = Color(hex: 0xE6E9EC)
    static let koltar050 = Color(hex: 0xF4F6F7)

    // Accents
    static let paintYellow = Color(hex: 0xF4B400)
    static let paintYellowInk = Color(hex: 0x1B1E22)
    static let lagoon = Color(hex: 0x0E8A8C)
    /// Text-safe lagoon on light surfaces (5.6:1 on white).
    static let lagoonInk = Color(hex: 0x0B7476)
    static let flamboyant = Color(hex: 0xD8432A)
    /// Text-safe flamboyant for white text (5.3:1).
    static let flamboyantInk = Color(hex: 0xC4381F)
    static let trafficSlow = Color(hex: 0xF07A1A)
    static let trafficStop = Color(hex: 0xD8432A)

    // Adaptive roles
    static let appBackground = Color(light: 0xF4F6F7, dark: 0x14171A)
    static let primaryText = Color(light: 0x1B1E22, dark: 0xFFFFFF)
    static let secondaryText = Color(light: 0x4B535C, dark: 0xC9D0D7)
    static let divider = Color(light: 0xE6E9EC, dark: 0x3A4149)
    static let disc = Color(light: 0xF4F6F7, dark: 0x3A4149)

    // Route drawing (UIKit colours for MapLibre layers)
    static func routeStrip(dark: Bool) -> UIColor { dark ? UIColor(hex: 0x3A4149) : UIColor(hex: 0x1B1E22) }
    static func routeCasing(dark: Bool) -> UIColor? { dark ? UIColor(hex: 0xC9D0D7) : nil }
    static var routeCentreLine: UIColor { UIColor(hex: 0xF4B400) }
    static var alternativeRoute: UIColor { UIColor(hex: 0x8C959E) }
    static var alternativeEdge: UIColor { .white }

    // Closures on the map (flamboyant, graphics only)
    static var closureFill: UIColor { UIColor(hex: 0xD8432A) }
    /// Edge of a closed area: flamboyant on the light map, flamboyant-300 on the dark map.
    static func closureEdge(dark: Bool) -> UIColor { dark ? UIColor(hex: 0xFF8A70) : UIColor(hex: 0xD8432A) }
}

extension Color {
    init(hex: UInt32, opacity: Double = 1) {
        self.init(
            .sRGB,
            red: Double((hex >> 16) & 0xFF) / 255,
            green: Double((hex >> 8) & 0xFF) / 255,
            blue: Double(hex & 0xFF) / 255,
            opacity: opacity
        )
    }

    /// A colour that follows light and dark mode.
    init(light: UInt32, dark: UInt32) {
        self.init(uiColor: UIColor { traits in
            UIColor(hex: traits.userInterfaceStyle == .dark ? dark : light)
        })
    }
}

extension UIColor {
    convenience init(hex: UInt32, alpha: CGFloat = 1) {
        self.init(
            red: CGFloat((hex >> 16) & 0xFF) / 255,
            green: CGFloat((hex >> 8) & 0xFF) / 255,
            blue: CGFloat(hex & 0xFF) / 255,
            alpha: alpha
        )
    }
}
