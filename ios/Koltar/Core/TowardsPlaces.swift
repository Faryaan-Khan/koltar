import Foundation

/// Towns a closed direction can be named after ("Towards Curepipe"): the nearest one ahead of
/// the driver and the nearest one behind, as road signs name them.
enum TowardsPlaces {
    struct Town: Equatable, Sendable {
        var name: String
        var coordinate: Coordinate
    }

    /// A town picked for a closure chip, with the bearing from the driver to it in degrees.
    struct Pick: Equatable, Sendable {
        var name: String
        var bearingDegrees: Double
    }

    /// Towns on the main roads of Mauritius and Rodrigues, as signed.
    static let towns: [Town] = [
        Town(name: "Port Louis", coordinate: Coordinate(latitude: -20.1619, longitude: 57.4989)),
        Town(name: "Pamplemousses", coordinate: Coordinate(latitude: -20.1030, longitude: 57.5750)),
        Town(name: "Triolet", coordinate: Coordinate(latitude: -20.0570, longitude: 57.5480)),
        Town(name: "Grand Baie", coordinate: Coordinate(latitude: -20.0170, longitude: 57.5800)),
        Town(name: "Goodlands", coordinate: Coordinate(latitude: -20.0360, longitude: 57.6430)),
        Town(name: "Centre de Flacq", coordinate: Coordinate(latitude: -20.1890, longitude: 57.7180)),
        Town(name: "Bel Air", coordinate: Coordinate(latitude: -20.2560, longitude: 57.7490)),
        Town(name: "Moka", coordinate: Coordinate(latitude: -20.2190, longitude: 57.4960)),
        Town(name: "Rose-Hill", coordinate: Coordinate(latitude: -20.2440, longitude: 57.4700)),
        Town(name: "Quatre Bornes", coordinate: Coordinate(latitude: -20.2640, longitude: 57.4790)),
        Town(name: "Vacoas", coordinate: Coordinate(latitude: -20.2980, longitude: 57.4780)),
        Town(name: "Curepipe", coordinate: Coordinate(latitude: -20.3150, longitude: 57.5200)),
        Town(name: "Rose-Belle", coordinate: Coordinate(latitude: -20.4000, longitude: 57.6000)),
        Town(name: "Mahébourg", coordinate: Coordinate(latitude: -20.4080, longitude: 57.7000)),
        Town(name: "Souillac", coordinate: Coordinate(latitude: -20.5170, longitude: 57.5170)),
        Town(name: "Chemin Grenier", coordinate: Coordinate(latitude: -20.4870, longitude: 57.4660)),
        Town(name: "Tamarin", coordinate: Coordinate(latitude: -20.3260, longitude: 57.3710)),
        Town(name: "Flic en Flac", coordinate: Coordinate(latitude: -20.2740, longitude: 57.3630)),
        Town(name: "Bambous", coordinate: Coordinate(latitude: -20.2570, longitude: 57.4060)),
        Town(name: "Port Mathurin", coordinate: Coordinate(latitude: -19.6830, longitude: 63.4200)),
        Town(name: "La Ferme", coordinate: Coordinate(latitude: -19.7340, longitude: 63.3670)),
    ]

    /// Towns closer than this are where the driver already is.
    static let minimumMetres = 1_500.0
    /// Towns further than this say little about the road the driver is on.
    static let maximumMetres = 40_000.0
    /// How far off the heading (or its opposite) a town may lie and still count as ahead (behind).
    static let coneDegrees = 60.0

    /// The nearest town ahead and the nearest town behind, in that order, leaving out either
    /// when none fits. Empty when the heading is unknown or the driver is off both islands.
    static func pick(from position: Coordinate, heading: Double?, towns: [Town] = TowardsPlaces.towns) -> [Pick] {
        guard let heading, let island = Island.of(position) else { return [] }
        var ahead: (pick: Pick, metres: Double)?
        var behind: (pick: Pick, metres: Double)?
        for town in towns where Island.of(town.coordinate) == island {
            let metres = RouteGeometry.distance(position, town.coordinate)
            guard metres >= minimumMetres, metres <= maximumMetres else { continue }
            let bearing = bearing(from: position, to: town.coordinate)
            let off = angle(between: bearing, and: heading)
            let pick = Pick(name: town.name, bearingDegrees: bearing)
            if off <= coneDegrees, metres < (ahead?.metres ?? .infinity) {
                ahead = (pick, metres)
            } else if off >= 180 - coneDegrees, metres < (behind?.metres ?? .infinity) {
                behind = (pick, metres)
            }
        }
        return [ahead?.pick, behind?.pick].compactMap { $0 }
    }

    /// Initial great-circle bearing from `a` to `b`, 0 to 360 degrees clockwise from north.
    static func bearing(from a: Coordinate, to b: Coordinate) -> Double {
        let lat1 = a.latitude * .pi / 180
        let lat2 = b.latitude * .pi / 180
        let dLng = (b.longitude - a.longitude) * .pi / 180
        let y = sin(dLng) * cos(lat2)
        let x = cos(lat1) * sin(lat2) - sin(lat1) * cos(lat2) * cos(dLng)
        let degrees = atan2(y, x) * 180 / .pi
        return (degrees + 360).truncatingRemainder(dividingBy: 360)
    }

    /// Smallest angle between two bearings, 0 to 180 degrees.
    static func angle(between a: Double, and b: Double) -> Double {
        let diff = abs((a - b).truncatingRemainder(dividingBy: 360))
        return diff > 180 ? 360 - diff : diff
    }

    /// Direction of travel along `line` at the point nearest `position`, for when the phone
    /// gives no course. Nil for a line with fewer than two distinct points.
    static func heading(along line: [Coordinate], near position: Coordinate) -> Double? {
        guard line.count >= 2 else { return nil }
        var nearest = 0
        var best = Double.infinity
        for (index, point) in line.enumerated() {
            let metres = RouteGeometry.distance(point, position)
            if metres < best {
                best = metres
                nearest = index
            }
        }
        let start = min(nearest, line.count - 2)
        for index in start..<(line.count - 1) where line[index] != line[index + 1] {
            return bearing(from: line[index], to: line[index + 1])
        }
        return nil
    }
}
