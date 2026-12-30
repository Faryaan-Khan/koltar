import SwiftUI
import UIKit

/// Colour roles built from the tokens in `KoltarTokens.swift`. Views use these roles;
/// map layers use the UIKit values with an explicit theme.
enum KoltarColor {
    // Brand
    static var koltar900: Color { KoltarPalette.koltar900.color }
    static var koltar700: Color { KoltarPalette.koltar700.color }
    static var paintYellow: Color { KoltarPalette.paintYellow.color }
    static var paintYellowInk: Color { KoltarPalette.paintYellowInk.color }
    static var flamboyantInk: Color { KoltarPalette.flamboyantInk.color }

    // Text and glyphs on glass and on light or dark pages. Neutral only: accent text goes on solid surfaces.
    /// koltar-900 on light, white on dark.
    static var ink: Color { Color(light: KoltarPalette.koltar900.light, dark: KoltarPalette.white.dark) }
    /// koltar-500 on light, koltar-200 on dark.
    static var inkSecondary: Color { Color(light: KoltarPalette.koltar500.light, dark: KoltarPalette.koltar200.dark) }
    /// Glyphs only: koltar-300 in both themes.
    static var outline: Color { KoltarPalette.koltar300.color }

    // Pages and lists
    /// koltar-050 on light, koltar-900 on dark.
    static var page: Color { Color(light: KoltarPalette.koltar050.light, dark: KoltarPalette.koltar900.dark) }
    /// White on light, koltar-700 on dark: rows, and the solid twin of every glass surface.
    static var surface: Color { Color(light: KoltarPalette.white.light, dark: KoltarPalette.koltar700.dark) }
    /// koltar-100 on light, koltar-600 on dark.
    static var divider: Color { Color(light: KoltarPalette.koltar100.light, dark: KoltarPalette.koltar600.dark) }
    /// Tinted fill inside glass: koltar-900 at 7% on light, white at 12% on dark.
    static var tintedFill: Color {
        Color(uiColor: UIColor { traits in
            traits.userInterfaceStyle == .dark
                ? UIColor(hex: KoltarPalette.white.dark, alpha: 0.12)
                : UIColor(hex: KoltarPalette.koltar900.light, alpha: 0.07)
        })
    }

    /// Selected state and links: lagoon-ink on light, lagoon-300 on dark (solid surfaces only).
    static var selection: Color { Color(light: KoltarPalette.lagoonInk.light, dark: KoltarPalette.lagoon300.dark) }
    /// Errors and the over-limit figure: flamboyant-ink on light, flamboyant-300 on dark.
    static var alert: Color { Color(light: KoltarPalette.flamboyantInk.light, dark: KoltarPalette.flamboyant300.dark) }

    /// Focus ring: koltar-900 on light (16.73:1), paint-yellow on dark (9.22:1).
    static var focusRing: Color { Color(light: KoltarPalette.koltar900.light, dark: KoltarPalette.paintYellow.dark) }

    /// Plate behind the attribution: white 85% on light, #14171A 85% on dark.
    static var attributionPlate: Color {
        Color(uiColor: UIColor { traits in
            traits.userInterfaceStyle == .dark
                ? UIColor(hex: KoltarPalette.mapLand.dark, alpha: 0.85)
                : UIColor(hex: KoltarPalette.white.light, alpha: 0.85)
        })
    }

    static var mapLand: Color { KoltarPalette.mapLand.color }

    // Route drawing (UIKit colours for MapLibre layers)
    /// koltar-900 strip on the light map, koltar-600 on the dark map.
    static func routeStrip(dark: Bool) -> UIColor {
        dark ? KoltarPalette.koltar600.uiColor(dark: true) : KoltarPalette.koltar900.uiColor(dark: false)
    }

    /// koltar-200 casing on the dark map; the light map needs none.
    static func routeCasing(dark: Bool) -> UIColor? { dark ? KoltarPalette.koltar200.uiColor(dark: true) : nil }
    static var routeCentreLine: UIColor { KoltarPalette.paintYellow.uiColor(dark: false) }
    static var alternativeRoute: UIColor { KoltarPalette.koltar300.uiColor(dark: false) }
    static var alternativeEdge: UIColor { KoltarPalette.white.uiColor(dark: false) }

    // Closures on the map (flamboyant, graphics only)
    static var closureFill: UIColor { KoltarPalette.flamboyant.uiColor(dark: false) }
    /// Edge of a closed area: flamboyant on the light map, flamboyant-300 on the dark map.
    static func closureEdge(dark: Bool) -> UIColor {
        dark ? KoltarPalette.flamboyant300.uiColor(dark: true) : KoltarPalette.flamboyant.uiColor(dark: false)
    }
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
