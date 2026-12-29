import Foundation

/// Picks the glyph for a manoeuvre. Mauritius drives on the left: roundabouts turn clockwise
/// and a U-turn swings to the right. Takes the router's own names ("turn", "slightLeft").
enum ManeuverSymbol {
    /// Manoeuvre types that enter, go round or leave a roundabout.
    static let roundaboutTypes: Set<String> = ["roundabout", "rotary", "roundaboutTurn", "exitRoundabout", "exitRotary"]

    static func isRoundabout(type: String?) -> Bool {
        type.map { roundaboutTypes.contains($0) } ?? false
    }

    static func icon(
        type: String?,
        modifier: String?,
        roundaboutDegrees: Double? = nil,
        roundaboutExit: Int? = nil
    ) -> KoltarIcon {
        if isRoundabout(type: type) {
            return RoundaboutExit.icon(forDegrees: roundaboutDegrees, exitNumber: roundaboutExit)
        }
        switch type {
        case "arrive":
            return .arrive
        case "fork":
            return modifier?.lowercased().contains("left") == true ? .keepLeft : .keepRight
        case "merge":
            return .merge
        default:
            break
        }
        switch modifier {
        case "uTurn": return .uturn
        case "sharpRight": return .sharpRight
        case "right": return .turnRight
        case "slightRight": return .slightRight
        case "slightLeft": return .slightLeft
        case "left": return .turnLeft
        case "sharpLeft": return .sharpLeft
        default: return .straight
        }
    }
}
