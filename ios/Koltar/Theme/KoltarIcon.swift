import SwiftUI
import UIKit

/// Every glyph the app draws, named by its file in design/icons (without .svg), which is also
/// its asset name once `scripts/import-icons` has built the catalogue. Until the asset is in the
/// app, an SF Symbol stands in with the same meaning.
enum KoltarIcon: String, Sendable, CaseIterable {
    // Map and search
    case menu, search, locate, layers, close, back, plus, check, list, map, clock, recent, star, share
    case home, work, settings, info, help, language, bell
    case placePin = "place-pin"
    case petrol, parking, hospital, pharmacy, supermarket, food, bus, town, roundabout
    case shoppingBag = "shopping-bag"
    case noSignal = "no-signal"
    case locationOff = "location-off"
    case overview
    /// Follow mode of Locate. Not in the icon set yet; the stand-in is used until it is.
    case locateFollow = "locate-follow"
    case volumeOn = "volume-on"
    case volumeOff = "volume-off"
    case chevronRight = "chevron-right"

    // Reports
    case report
    case reportJam = "report-jam"
    case reportPolice = "report-police"
    case reportAccident = "report-accident"
    case reportHazard = "report-hazard"
    case reportFlood = "report-flood"
    case reportClosed = "report-closed"
    case reportSignal = "report-signal"

    // Manoeuvres (48 grid, white)
    case turnLeft = "turn-left"
    case turnRight = "turn-right"
    case slightLeft = "slight-left"
    case slightRight = "slight-right"
    case sharpLeft = "sharp-left"
    case sharpRight = "sharp-right"
    case straight, uturn, merge, arrive
    case keepLeft = "keep-left"
    case keepRight = "keep-right"
    case roundaboutExit1 = "roundabout-exit-1"
    case roundaboutExit2 = "roundabout-exit-2"
    case roundaboutExit3 = "roundabout-exit-3"
    case roundaboutExit4 = "roundabout-exit-4"
    case roundaboutExit5 = "roundabout-exit-5"

    /// The asset name, which is the design file name without its extension.
    var assetName: String { rawValue }

    /// SF Symbol used while the icon set is not in the app yet.
    var placeholderSymbol: String {
        switch self {
        case .menu: "line.3.horizontal"
        case .search: "magnifyingglass"
        case .locate: "location"
        case .layers: "square.3.layers.3d"
        case .close: "xmark"
        case .back: "chevron.backward"
        case .plus: "plus"
        case .check: "checkmark"
        case .list: "list.bullet"
        case .map: "map"
        case .clock: "clock"
        case .recent: "clock.arrow.circlepath"
        case .star: "star"
        case .share: "square.and.arrow.up"
        case .home: "house"
        case .work: "briefcase"
        case .settings: "gearshape"
        case .info: "info.circle"
        case .help: "questionmark.circle"
        case .language: "globe"
        case .bell: "bell"
        case .placePin: "mappin"
        case .petrol: "fuelpump"
        case .parking: "parkingsign"
        case .hospital: "cross.case"
        case .pharmacy: "cross"
        case .supermarket: "cart"
        case .food: "fork.knife"
        case .bus: "bus"
        case .town: "building.2"
        case .roundabout: "arrow.triangle.2.circlepath"
        case .shoppingBag: "bag"
        case .noSignal: "antenna.radiowaves.left.and.right.slash"
        case .locationOff: "location.slash"
        case .overview: "point.topleft.down.to.point.bottomright.curvepath"
        case .locateFollow: "location.north.line"
        case .volumeOn: "speaker.wave.2.fill"
        case .volumeOff: "speaker.slash.fill"
        case .chevronRight: "chevron.forward"
        case .report: "exclamationmark.triangle"
        case .reportJam: "car.2"
        case .reportPolice: "shield"
        case .reportAccident: "car.side.rear.and.collision.and.car.side.front"
        case .reportHazard: "exclamationmark.triangle"
        case .reportFlood: "water.waves"
        case .reportClosed: "xmark.octagon"
        case .reportSignal: "lightbulb.slash"
        case .turnLeft: "arrow.turn.up.left"
        case .turnRight: "arrow.turn.up.right"
        case .slightLeft, .keepLeft: "arrow.up.left"
        case .slightRight, .keepRight: "arrow.up.right"
        case .sharpLeft: "arrow.turn.down.left"
        case .sharpRight: "arrow.turn.down.right"
        case .straight: "arrow.up"
        case .uturn: "arrow.uturn.right"
        case .merge: "arrow.triangle.merge"
        case .arrive: "flag.checkered"
        case .roundaboutExit1, .roundaboutExit2, .roundaboutExit3, .roundaboutExit4, .roundaboutExit5: "arrow.clockwise"
        }
    }
}

/// One Koltar glyph, tinted with the foreground style. The design asset when the app has it,
/// otherwise its SF Symbol stand-in.
struct KoltarIconImage: View {
    let icon: KoltarIcon
    var size: CGFloat = 24

    var body: some View {
        Group {
            if UIImage(named: icon.assetName) != nil {
                Image(icon.assetName)
                    .renderingMode(.template)
                    .resizable()
                    .scaledToFit()
            } else {
                Image(systemName: icon.placeholderSymbol)
                    .resizable()
                    .scaledToFit()
                    .fontWeight(.semibold)
            }
        }
        .frame(width: size, height: size)
        .accessibilityHidden(true)
    }
}

/// The seven report kinds, in the report sheet's order.
enum ReportKind: String, Sendable, CaseIterable, Identifiable {
    case jam, police, accident, hazard, flood, closed, signal

    var id: String { rawValue }

    var glyph: KoltarIcon {
        switch self {
        case .jam: .reportJam
        case .police: .reportPolice
        case .accident: .reportAccident
        case .hazard: .reportHazard
        case .flood: .reportFlood
        case .closed: .reportClosed
        case .signal: .reportSignal
        }
    }

    /// Asset name of the badge (40 circle with its glyph).
    var badgeAsset: String { "badge-\(rawValue)" }

    /// Badge fill and glyph colours, from the icon set.
    var badgeFill: KoltarColorToken {
        switch self {
        case .jam: KoltarPalette.trafficSlow
        case .police: KoltarPalette.reportPolice
        case .accident: KoltarPalette.flamboyant
        case .hazard: KoltarPalette.paintYellow
        case .flood: KoltarPalette.lagoon
        case .closed: KoltarPalette.koltar900
        case .signal: KoltarPalette.reportSignal
        }
    }

    var badgeGlyph: KoltarColorToken {
        switch self {
        case .jam, .hazard: KoltarPalette.koltar900
        default: KoltarPalette.white
        }
    }

    /// The report's name in the report sheet.
    var nameKey: String {
        switch self {
        case .jam: "report.jam"
        case .police: "report.police"
        case .accident: "report.accident"
        case .hazard: "report.type.hazard"
        case .flood: "report.flood"
        case .closed: "report.type.closure"
        case .signal: "report_signal"
        }
    }
}

/// A report badge: the design asset when present, otherwise the badge drawn from its tokens.
struct ReportBadge: View {
    let kind: ReportKind
    var size: CGFloat = 40

    var body: some View {
        Group {
            if UIImage(named: kind.badgeAsset) != nil {
                Image(kind.badgeAsset)
                    .renderingMode(.original)
                    .resizable()
                    .scaledToFit()
            } else {
                ZStack {
                    Circle().fill(kind.badgeFill.color)
                    if kind == .closed {
                        Circle().strokeBorder(KoltarPalette.white.color, lineWidth: 2 * size / 40)
                    }
                    KoltarIconImage(icon: kind.glyph, size: size * 0.55)
                        .foregroundStyle(kind.badgeGlyph.color)
                }
            }
        }
        .frame(width: size, height: size)
        .accessibilityHidden(true)
    }
}
