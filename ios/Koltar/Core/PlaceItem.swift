import Foundation

/// A place the user can route to: a search result, a recent place or a map pick.
struct PlaceItem: Hashable, Sendable, Codable, Identifiable {
    var name: String
    var detail: String
    var coordinate: Coordinate

    /// Stable within a few metres, so the same place found twice is stored once.
    var id: String {
        let lat = (coordinate.latitude * 10_000).rounded() / 10_000
        let lng = (coordinate.longitude * 10_000).rounded() / 10_000
        return "\(name.lowercased())|\(lat)|\(lng)"
    }
}
