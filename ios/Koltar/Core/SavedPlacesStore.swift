import Foundation
import Observation

/// Home and Work, kept on this phone only.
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

    private(set) var places: [Role: PlaceItem]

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
    }

    func place(for role: Role) -> PlaceItem? { places[role] }

    func set(_ place: PlaceItem?, for role: Role) {
        places[role] = place
        let stored = Dictionary(uniqueKeysWithValues: places.map { ($0.key.rawValue, $0.value) })
        if let data = try? JSONEncoder().encode(stored) {
            defaults.set(data, forKey: Self.storageKey)
        }
    }
}
