@preconcurrency import FerrostarCore
@preconcurrency import FerrostarCoreFFI
import Foundation

/// The speed limit of the road under the car, from the annotation Valhalla sends with each
/// segment. Nil when the map has no limit for it.
enum SpeedLimitReading {
    static func kmh(annotationJSON: String?) -> Int? {
        guard let data = annotationJSON?.data(using: .utf8),
              let annotation = try? JSONDecoder().decode(ValhallaExtendedOSRMAnnotation.self, from: data),
              let limit = annotation.speedLimit
        else { return nil }
        switch limit {
        case let .speed(value, unit: .kilometersPerHour):
            return Int(value.rounded())
        case let .speed(value, unit: .milesPerHour):
            return Int((value * 1.609_344).rounded())
        case .speed, .noLimit, .unknown:
            return nil
        }
    }
}

/// Lane glyphs from the router's lane directions ("left", "slight right", "straight").
enum LaneGlyph {
    static func icon(for direction: String) -> KoltarIcon {
        switch direction.lowercased().replacingOccurrences(of: "_", with: " ") {
        case "left": .turnLeft
        case "slight left": .slightLeft
        case "sharp left": .sharpLeft
        case "right": .turnRight
        case "slight right": .slightRight
        case "sharp right": .sharpRight
        case "uturn", "u turn": .uturn
        default: .straight
        }
    }
}

/// The lane row shows only when the step carries lane data the router read from OSM
/// `turn:lanes`: two lanes or more, each with its direction, one of them to use. Anything less
/// hides the row rather than show a guess.
enum LaneHint {
    static func lanes(_ lanes: [LaneInfo]?) -> [LaneInfo] {
        guard let lanes, lanes.count >= 2,
              lanes.contains(where: { $0.active }),
              lanes.allSatisfy({ !$0.directions.isEmpty })
        else { return [] }
        return lanes
    }
}

/// What the instruction panel shows for the current step.
struct GuidanceSummary: Equatable {
    /// The Then row appears only when the next manoeuvre is this close.
    static let thenRowDistance: Double = 500

    var glyph: KoltarIcon
    var distanceMetres: Double?
    var instruction: String?
    /// The manoeuvre after the next one, for the Then row.
    var then: String?
    var lanes: [LaneInfo]
    /// Degrees round the ring to the exit, clockwise from the entry, when the next manoeuvre
    /// is a roundabout and the router gives the angle; the panel then draws the glyph from it.
    var roundaboutDegrees: Double?

    init(state: NavigationState?) {
        let content = state?.currentVisualInstruction?.primaryContent
        let type = content?.maneuverType.map { String(describing: $0) }
        let degrees = content?.roundaboutExitDegrees.map(Double.init)
        // The banner describes the manoeuvre that starts the next step, which carries its exit
        // number; inside the ring the current step still has it.
        let steps = state?.remainingSteps ?? []
        let exitNumber = (steps.count > 1 ? steps[1].roundaboutExitNumber : nil) ?? steps.first?.roundaboutExitNumber
        glyph = ManeuverSymbol.icon(
            type: type,
            modifier: content?.maneuverModifier.map { String(describing: $0) },
            roundaboutDegrees: degrees,
            roundaboutExit: exitNumber.map(Int.init)
        )
        roundaboutDegrees = ManeuverSymbol.isRoundabout(type: type) ? degrees : nil
        distanceMetres = state?.currentProgress?.distanceToNextManeuver
        instruction = content?.text
        lanes = LaneHint.lanes(state?.currentVisualInstruction?.subContent?.laneInfo)
        // A step's visual instruction describes the manoeuvre at its end, so the one after the
        // current manoeuvre is the first instruction of the next step.
        let following = state?.remainingSteps.flatMap { $0.count > 1 ? $0[1] : nil }
        let next = following?.visualInstructions.first?.primaryContent.text
        if let distanceMetres, distanceMetres <= Self.thenRowDistance, let next, !next.isEmpty {
            then = ThenText.lowercasingFirstWord(next)
        } else {
            then = nil
        }
    }
}
