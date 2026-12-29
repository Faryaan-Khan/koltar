import Foundation

/// Picks the glyph for a manoeuvre. Mauritius drives on the left: roundabouts turn clockwise
/// and a U-turn swings to the right. Takes the router's own names ("turn", "slightLeft").
enum ManeuverSymbol {
    static func icon(type: String?, modifier: String?, roundaboutDegrees: Double? = nil) -> KoltarIcon {
        switch type {
        case "arrive":
            return .arrive
        case "roundabout", "rotary", "roundaboutTurn", "exitRoundabout", "exitRotary":
            return RoundaboutExit.icon(forDegrees: roundaboutDegrees)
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
