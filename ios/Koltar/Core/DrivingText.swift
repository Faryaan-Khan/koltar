import Foundation

/// Road names in French sentences: a road number takes the article ("par la M1"), a named
/// road does not ("par Moka").
enum RoadName {
    /// True for road numbers such as M1, A1, B12 or M2A.
    static func isNumber(_ road: String) -> Bool {
        road.range(of: #"^[A-Z]{1,2}[0-9]{1,3}[A-Z]?$"#, options: .regularExpression) != nil
    }

    /// The key for a sentence about `road`: the plain key for road numbers, `<key>_named` otherwise.
    static func key(_ base: String, for road: String) -> String {
        isNumber(road) ? base : base + "_named"
    }
}

/// Turns an instruction into the second half of "Then ...": the first word loses its capital
/// unless it is a road number or a name written in capitals.
enum ThenText {
    static func lowercasingFirstWord(_ instruction: String) -> String {
        let trimmed = instruction.trimmingCharacters(in: .whitespaces)
        guard let first = trimmed.first else { return trimmed }
        let firstWord = trimmed.prefix { !$0.isWhitespace }
        if firstWord.contains(where: \.isNumber) || (firstWord.count > 1 && firstWord == firstWord.uppercased()) {
            return trimmed
        }
        return first.lowercased() + trimmed.dropFirst()
    }
}

/// Picks the roundabout glyph for an exit. Roundabouts in Mauritius turn clockwise; entering
/// from the bottom, the first exit is on the left (90 degrees round) and the fifth on the right.
enum RoundaboutExit {
    static let exitAngles: [Double] = [90, 135, 180, 225, 270]

    /// The exit (1 to 5) closest to `degrees` travelled round the ring, 180 being straight on.
    static func exit(forDegrees degrees: Double) -> Int {
        let closest = exitAngles.enumerated().min { abs($0.element - degrees) < abs($1.element - degrees) }
        return (closest?.offset ?? 2) + 1
    }

    /// The static glyph: from the angle round the ring when the router gives it, otherwise
    /// from the exit number (counted clockwise from the entry), otherwise straight on.
    static func icon(forDegrees degrees: Double?, exitNumber: Int? = nil) -> KoltarIcon {
        if let degrees { return icon(forExit: exit(forDegrees: degrees)) }
        if let exitNumber, exitNumber >= 1 { return icon(forExit: min(exitNumber, exitAngles.count)) }
        return .roundaboutExit3
    }

    private static func icon(forExit exit: Int) -> KoltarIcon {
        switch exit {
        case 1: .roundaboutExit1
        case 2: .roundaboutExit2
        case 3: .roundaboutExit3
        case 4: .roundaboutExit4
        default: .roundaboutExit5
        }
    }
}

/// Moving or parked, from the speed the phone reports. Above 10 km/h the car is moving; it
/// counts as parked again once it has been stopped for five seconds.
struct DriveMotion: Equatable, Sendable {
    static let movingSpeed = 10 / 3.6
    static let stoppedSpeed = 1.5
    static let parkedDelay: TimeInterval = 5

    private(set) var isMoving = false
    private(set) var stoppedSince: Date?

    /// Feeds a speed in metres per second. Unknown speeds keep the current state.
    mutating func update(speed: Double?, at now: Date) {
        guard let speed, speed >= 0 else { return }
        if speed > Self.movingSpeed {
            isMoving = true
            stoppedSince = nil
        } else if speed < Self.stoppedSpeed {
            let since = stoppedSince ?? now
            stoppedSince = since
            if now.timeIntervalSince(since) >= Self.parkedDelay { isMoving = false }
        } else {
            stoppedSince = nil
        }
    }

    /// True once the car has been stopped for at least five seconds (or never moved).
    func isParked(at now: Date) -> Bool {
        if !isMoving { return true }
        guard let stoppedSince else { return false }
        return now.timeIntervalSince(stoppedSince) >= Self.parkedDelay
    }
}

/// Speeds as whole km/h, and whether the driver is over the limit.
enum SpeedText {
    static func kmh(metresPerSecond: Double) -> Int {
        Int((max(0, metresPerSecond) * 3.6).rounded())
    }

    /// Over the limit from `tolerance` km/h above it (the Speedometer setting; 0 by default).
    static func isOver(speedKmh: Int, limitKmh: Int?, tolerance: Int = 0) -> Bool {
        guard let limitKmh, limitKmh > 0 else { return false }
        return speedKmh > limitKmh + tolerance
    }
}
