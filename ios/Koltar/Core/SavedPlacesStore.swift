import Foundation
import Observation

/// Home, Work and favourite places, kept on this phone only.
@MainActor
@Observable
final class SavedPlacesStore {
    enum Role: String, Sendable, CaseIterable, Identifiable {
        case home
        case work

        var id: String { rawValue }

        var nameKey: String { self == .home ? "shortcut_home" : "shortcut_work" }
        var setKey: String { self == .home ? "cd_set_home" : "cd_set_work" }
        var icon: KoltarIcon { self == .home ? .home : .work }
    }

    static let storageKey = "saved.places.v1"
    static let favouritesKey = "saved.favourites.v1"

    private(set) var places: [Role: PlaceItem]
    /// Favourite places in the order the user keeps them.
    private(set) var favourites: [PlaceItem]

    @ObservationIgnored private let defaults: UserDefaults

    init(defaults: UserDefaults = .standard) {
        self.defaults = defaults
        if let data = defaults.data(forKey: Self.storageKey),
           let stored = try? JSONDecoder().decode([String: PlaceItem].self, from: data)
        {
            var decoded: [Role: PlaceItem] = [:]
            for (key, place) in stored {
                if let role = Role(rawValue: key) { decoded[role] = place }
            }
            places = decoded
        } else {
            places = [:]
        }
        if let data = defaults.data(forKey: Self.favouritesKey),
           let stored = try? JSONDecoder().decode([PlaceItem].self, from: data)
        {
            favourites = stored
        } else {
            favourites = []
        }
    }

    func place(for role: Role) -> PlaceItem? { places[role] }

    func set(_ place: PlaceItem?, for role: Role) {
        places[role] = place
        let stored = Dictionary(uniqueKeysWithValues: places.map { ($0.key.rawValue, $0.value) })
        if let data = try? JSONEncoder().encode(stored) {
            defaults.set(data, forKey: Self.storageKey)
        }
    }

    /// Adds a favourite at the end; a place already there is not added twice.
    func addFavourite(_ place: PlaceItem) {
        guard !favourites.contains(where: { $0.id == place.id }) else { return }
        favourites.append(place)
        saveFavourites()
    }

    func removeFavourites(at offsets: IndexSet) {
        for index in offsets.sorted(by: >) where favourites.indices.contains(index) {
            favourites.remove(at: index)
        }
        saveFavourites()
    }

    /// Moves the favourites at `source` to stand before the one at `destination`, as a list's
    /// drag reports it (`destination` counts the places before the move).
    func moveFavourites(from source: IndexSet, to destination: Int) {
        let moving = source.filter { favourites.indices.contains($0) }.map { favourites[$0] }
        var rest = favourites.enumerated().filter { !source.contains($0.offset) }.map(\.element)
        let before = source.filter { $0 < destination }.count
        rest.insert(contentsOf: moving, at: min(max(destination - before, 0), rest.count))
        favourites = rest
        saveFavourites()
    }

    private func saveFavourites() {
        if let data = try? JSONEncoder().encode(favourites) {
            defaults.set(data, forKey: Self.favouritesKey)
        }
    }
}
