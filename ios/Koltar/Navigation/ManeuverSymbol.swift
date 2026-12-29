import Foundation

/// Picks the glyph for a manoeuvre. Mauritius drives on the left: roundabouts turn clockwise
/// and a U-turn swings to the right. Takes the router's own names ("turn", "slightLeft").
enum ManeuverSymbol {
    static func name(type: String?, modifier: String?) -> String {
        switch type {
        case "arrive":
            return "flag.checkered"
        case "roundabout", "rotary", "roundaboutTurn", "exitRoundabout", "exitRotary":
            return "arrow.clockwise"
        case "fork":
            return modifier?.lowercased().contains("left") == true ? "arrow.up.left" : "arrow.triangle.branch"
        case "merge":
            return "arrow.triangle.merge"
        default:
            break
        }
        switch modifier {
        case "uTurn": return "arrow.uturn.right"
        case "sharpRight": return "arrow.turn.down.right"
        case "right": return "arrow.turn.up.right"
        case "slightRight": return "arrow.up.right"
        case "slightLeft": return "arrow.up.left"
        case "left": return "arrow.turn.up.left"
        case "sharpLeft": return "arrow.turn.down.left"
        default: return "arrow.up"
        }
    }
}
