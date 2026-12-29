import Foundation

/// One route the user can pick in the preview. `payload` holds the routing SDK's own
/// route object, which navigation needs; tests leave it nil.
struct RouteCandidate: Identifiable {
    let id: Int
    let durationSeconds: Double
    let distanceMetres: Double
    /// The road that carries most of the route, for "Via M1".
    let mainRoad: String?
    let coordinates: [Coordinate]
    let payload: AnyObject?

    init(
        id: Int,
        durationSeconds: Double,
        distanceMetres: Double,
        mainRoad: String?,
        coordinates: [Coordinate],
        payload: AnyObject? = nil
    ) {
        self.id = id
        self.durationSeconds = durationSeconds
        self.distanceMetres = distanceMetres
        self.mainRoad = mainRoad
        self.coordinates = coordinates
        self.payload = payload
    }
}

/// Pure helpers for describing and drawing routes.
enum RouteGeometry {
    /// The named road with the most distance on it.
    static func mainRoad(of steps: [(road: String?, metres: Double)]) -> String? {
        var totals: [String: Double] = [:]
        var order: [String] = []
        for step in steps {
            guard let road = step.road?.trimmingCharacters(in: .whitespaces), !road.isEmpty else { continue }
            if totals[road] == nil { order.append(road) }
            totals[road, default: 0] += step.metres
        }
        // Ties go to the road met first along the route.
        return order.max { (totals[$0] ?? 0) < (totals[$1] ?? 0) }
    }

    /// Great-circle distance in metres.
    static func distance(_ a: Coordinate, _ b: Coordinate) -> Double {
        let earthRadius = 6_371_008.8
        let lat1 = a.latitude * .pi / 180
        let lat2 = b.latitude * .pi / 180
        let dLat = lat2 - lat1
        let dLng = (b.longitude - a.longitude) * .pi / 180
        let h = sin(dLat / 2) * sin(dLat / 2) + cos(lat1) * cos(lat2) * sin(dLng / 2) * sin(dLng / 2)
        return 2 * earthRadius * asin(min(1, sqrt(h)))
    }

    /// The point at `fraction` (0...1) of the line's length. Used to pin time labels.
    static func point(along line: [Coordinate], fraction: Double) -> Coordinate? {
        guard let first = line.first else { return nil }
        guard line.count > 1 else { return first }
        let segments = zip(line, line.dropFirst()).map { distance($0, $1) }
        let total = segments.reduce(0, +)
        guard total > 0 else { return first }
        var remaining = min(max(fraction, 0), 1) * total
        for (index, length) in segments.enumerated() {
            if remaining <= length {
                let t = length == 0 ? 0 : remaining / length
                let a = line[index]
                let b = line[index + 1]
                return Coordinate(
                    latitude: a.latitude + (b.latitude - a.latitude) * t,
                    longitude: a.longitude + (b.longitude - a.longitude) * t
                )
            }
            remaining -= length
        }
        return line.last
    }

    /// The first `fraction` (0...1) of the line by length, ending at an interpolated point.
    /// Used to draw the route along the road as it is revealed.
    static func prefix(of line: [Coordinate], fraction: Double) -> [Coordinate] {
        guard line.count > 1 else { return line }
        let fraction = min(max(fraction, 0), 1)
        if fraction >= 1 { return line }
        let segments = zip(line, line.dropFirst()).map { distance($0, $1) }
        let total = segments.reduce(0, +)
        guard total > 0 else { return line }
        var remaining = fraction * total
        var result = [line[0]]
        for (index, length) in segments.enumerated() {
            if remaining <= length {
                let t = length == 0 ? 0 : remaining / length
                let a = line[index]
                let b = line[index + 1]
                result.append(Coordinate(
                    latitude: a.latitude + (b.latitude - a.latitude) * t,
                    longitude: a.longitude + (b.longitude - a.longitude) * t
                ))
                return result
            }
            remaining -= length
            result.append(line[index + 1])
        }
        return line
    }

    /// South-west and north-east corners around all the lines.
    static func bounds(of lines: [[Coordinate]]) -> (southWest: Coordinate, northEast: Coordinate)? {
        let all = lines.flatMap { $0 }
        guard let first = all.first else { return nil }
        var minLat = first.latitude, maxLat = first.latitude
        var minLng = first.longitude, maxLng = first.longitude
        for point in all {
            minLat = min(minLat, point.latitude)
            maxLat = max(maxLat, point.latitude)
            minLng = min(minLng, point.longitude)
            maxLng = max(maxLng, point.longitude)
        }
        return (Coordinate(latitude: minLat, longitude: minLng), Coordinate(latitude: maxLat, longitude: maxLng))
    }

    /// Where each route's time label sits, spread out so labels on shared roads do not stack.
    static func labelFraction(forRouteAt index: Int) -> Double {
        switch index {
        case 0: 0.5
        case 1: 0.32
        default: 0.68
        }
    }
}
