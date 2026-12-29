import Foundation
import Observation

/// Places the user picked, newest first, kept on this phone only.
@MainActor
@Observable
final class RecentPlacesStore {
    static let storageKey = "recent.places.v1"
    static let limit = 12

    private(set) var places: [PlaceItem]

    @ObservationIgnored private let defaults: UserDefaults

    init(defaults: UserDefaults = .standard) {
        self.defaults = defaults
        if let data = defaults.data(forKey: Self.storageKey),
           let stored = try? JSONDecoder().decode([PlaceItem].self, from: data)
        {
            places = stored
        } else {
            places = []
        }
    }

    /// Moves the place to the top, without duplicates, and trims the list.
    func add(_ place: PlaceItem) {
        var updated = places.filter { $0.id != place.id }
        updated.insert(place, at: 0)
        places = Array(updated.prefix(Self.limit))
        save()
    }

    func remove(_ place: PlaceItem) {
        places.removeAll { $0.id == place.id }
        save()
    }

    func removeAll() {
        places = []
        save()
    }

    private func save() {
        if let data = try? JSONEncoder().encode(places) {
            defaults.set(data, forKey: Self.storageKey)
        }
    }
}
