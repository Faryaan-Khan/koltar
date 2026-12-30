import CoreLocation
import Foundation

/// A WGS84 position. Codable and Sendable, unlike CLLocationCoordinate2D.
struct Coordinate: Hashable, Sendable, Codable {
    var latitude: Double
    var longitude: Double

    init(latitude: Double, longitude: Double) {
        self.latitude = latitude
        self.longitude = longitude
    }

    init(_ coordinate: CLLocationCoordinate2D) {
        self.init(latitude: coordinate.latitude, longitude: coordinate.longitude)
    }

    var clCoordinate: CLLocationCoordinate2D {
        CLLocationCoordinate2D(latitude: latitude, longitude: longitude)
    }

    /// Port Louis waterfront, used to frame the map before the first location fix.
    static let portLouis = Coordinate(latitude: -20.1609, longitude: 57.5012)
}

/// The two islands Koltar covers. No road joins them.
enum Island: Sendable, Equatable {
    case mauritius
    case rodrigues

    // Starting boxes from the tiles contract; Routing confirms them from the data.
    private static let mauritiusBox = (minLat: -20.6, maxLat: -19.9, minLng: 56.5, maxLng: 57.9)
    private static let rodriguesBox = (minLat: -19.8, maxLat: -19.6, minLng: 63.3, maxLng: 63.5)

    /// The island a position is on, or nil when it is outside both.
    static func of(_ coordinate: Coordinate) -> Island? {
        func inside(_ box: (minLat: Double, maxLat: Double, minLng: Double, maxLng: Double)) -> Bool {
            (box.minLat...box.maxLat).contains(coordinate.latitude)
                && (box.minLng...box.maxLng).contains(coordinate.longitude)
        }
        if inside(mauritiusBox) { return .mauritius }
        if inside(rodriguesBox) { return .rodrigues }
        return nil
    }

    /// True when both ends are known and on different islands.
    static func separates(_ a: Coordinate, _ b: Coordinate) -> Bool {
        guard let first = of(a), let second = of(b) else { return false }
        return first != second
    }
}
