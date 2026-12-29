import Foundation
import Observation

/// Search as you type: debounced, biased to the user's position, recent places when empty.
@MainActor
@Observable
final class SearchViewModel {
    enum Phase: Equatable {
        /// Field empty or too short: show recent places.
        case recents
        case searching
        case results
        case noResults(query: String)
        case failed(messageKey: String)
    }

    static let minimumQueryLength = 2
    static let debounceDelay: Duration = .milliseconds(250)

    private(set) var query = ""
    private(set) var phase: Phase = .recents
    /// Last results; kept on screen while the next query runs so the list does not flash.
    private(set) var results: [PlaceItem] = []

    let recents: RecentPlacesStore

    @ObservationIgnored private let searcher: PlaceSearching
    let language: KoltarLanguage
    @ObservationIgnored private let near: @MainActor () -> Coordinate?
    @ObservationIgnored private let debouncer: Debouncer
    @ObservationIgnored private(set) var pendingSearch: Task<Void, Never>?

    init(
        searcher: PlaceSearching,
        recents: RecentPlacesStore,
        language: KoltarLanguage,
        debounce: Duration = SearchViewModel.debounceDelay,
        near: @escaping @MainActor () -> Coordinate? = { nil }
    ) {
        self.searcher = searcher
        self.recents = recents
        self.language = language
        self.near = near
        debouncer = Debouncer(delay: debounce)
    }

    /// Called on every keystroke. The phase changes at once, the network call waits for a pause.
    func updateQuery(_ text: String) {
        query = text
        let trimmed = Self.normalised(text)
        guard trimmed.count >= Self.minimumQueryLength else {
            debouncer.cancel()
            pendingSearch = nil
            results = []
            phase = .recents
            return
        }
        phase = .searching
        pendingSearch = debouncer.schedule { [weak self] in
            await self?.run(trimmed)
        }
    }

    func clear() {
        updateQuery("")
    }

    func retry() {
        updateQuery(query)
    }

    /// Where the user is, for the distance shown on each row.
    var here: Coordinate? { near() }

    private func run(_ text: String) async {
        do {
            let places = try await searcher.search(text, language: language, near: near())
            // A newer query may have started while this one was in flight.
            guard text == Self.normalised(query), !Task.isCancelled else { return }
            results = places
            phase = places.isEmpty ? .noResults(query: text) : .results
        } catch is CancellationError {
            return
        } catch {
            guard text == Self.normalised(query) else { return }
            results = []
            let key = ErrorMessage.key(for: error)
            phase = .failed(messageKey: key == "error.no_connection" ? key : "search.unavailable")
        }
    }

    private static func normalised(_ text: String) -> String {
        text.trimmingCharacters(in: .whitespacesAndNewlines)
    }
}
