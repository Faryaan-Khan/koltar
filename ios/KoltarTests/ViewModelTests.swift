import Foundation
import Testing
@testable import KoltarApp

// MARK: Test doubles

@MainActor
final class FakeSearch: PlaceSearching {
    var results: [PlaceItem] = []
    var error: (any Error)?
    private(set) var queries: [String] = []
    private(set) var biases: [Coordinate?] = []

    func search(_ text: String, language _: KoltarLanguage, near: Coordinate?) async throws -> [PlaceItem] {
        queries.append(text)
        biases.append(near)
        if let error { throw error }
        return results
    }
}

@MainActor
final class FakeRouteOptions: RouteOptionsProviding {
    var log: Recorder<String>

    init(log: Recorder<String>) { self.log = log }

    func routeOptions(language: KoltarLanguage) -> RouteRequestOptions {
        log.record("options-\(language.rawValue)")
        return RouteRequestOptions(profile: "auto", optionsJSON: "{\"alternates\":2}")
    }
}

@MainActor
final class FakeRoutes: RouteFetching {
    var routes: [RouteCandidate] = []
    var error: (any Error)?
    var log: Recorder<String>
    private(set) var lastOptions: RouteRequestOptions?

    init(log: Recorder<String>) { self.log = log }

    func routes(from _: Coordinate, to _: Coordinate, options: RouteRequestOptions) async throws -> [RouteCandidate] {
        log.record("routes")
        lastOptions = options
        if let error { throw error }
        return routes
    }
}

private let jumbo = PlaceItem(name: "Jumbo Phoenix", detail: "Supermarket, Phoenix", coordinate: Coordinate(latitude: -20.2833, longitude: 57.4986))
private let mahebourg = PlaceItem(name: "Mahébourg", detail: "Grand Port", coordinate: Coordinate(latitude: -20.4081, longitude: 57.7000))
private let portMathurin = PlaceItem(name: "Port Mathurin", detail: "Rodrigues", coordinate: Coordinate(latitude: -19.6833, longitude: 63.4167))

private func candidate(_ id: Int, minutes: Double) -> RouteCandidate {
    RouteCandidate(
        id: id,
        durationSeconds: minutes * 60,
        distanceMetres: 40_000,
        mainRoad: "M2",
        coordinates: [Coordinate.portLouis, mahebourg.coordinate]
    )
}

// MARK: Search

@Suite("Search as you type")
@MainActor
struct SearchViewModelTests {
    private func makeModel(_ search: FakeSearch, near: Coordinate? = nil) -> SearchViewModel {
        let name = "koltar.tests.\(UUID().uuidString)"
        return SearchViewModel(
            searcher: search,
            recents: RecentPlacesStore(defaults: UserDefaults(suiteName: name)!),
            language: .en,
            debounce: .milliseconds(10),
            near: { near }
        )
    }

    @Test("One character keeps the recent places")
    func shortQuery() {
        let search = FakeSearch()
        let model = makeModel(search)
        model.updateQuery("P")
        #expect(model.phase == .recents)
        #expect(model.pendingSearch == nil)
    }

    @Test("Typing shows progress at once, then results after the pause")
    func results() async {
        let search = FakeSearch()
        search.results = [jumbo]
        let model = makeModel(search, near: .portLouis)
        model.updateQuery("Phoenix")
        #expect(model.phase == .searching)
        await model.pendingSearch?.value
        #expect(model.phase == .results)
        #expect(model.results == [jumbo])
        #expect(search.biases == [.portLouis])
    }

    @Test("Quick typing sends one request, for the last text")
    func debounced() async {
        let search = FakeSearch()
        let model = makeModel(search)
        for text in ["Ph", "Pho", "Phoe", "Phoenix "] {
            model.updateQuery(text)
        }
        await model.pendingSearch?.value
        #expect(search.queries == ["Phoenix"])
    }

    @Test("Nothing found names the query")
    func noResults() async {
        let search = FakeSearch()
        let model = makeModel(search)
        model.updateQuery("Xyzzy")
        await model.pendingSearch?.value
        #expect(model.phase == .noResults(query: "Xyzzy"))
    }

    @Test("Offline and server failures get their own messages")
    func failures() async {
        let search = FakeSearch()
        let model = makeModel(search)
        search.error = URLError(.notConnectedToInternet)
        model.updateQuery("Caudan")
        await model.pendingSearch?.value
        #expect(model.phase == .failed(messageKey: "error.no_connection"))

        search.error = CodedError(code: "server")
        model.retry()
        await model.pendingSearch?.value
        #expect(model.phase == .failed(messageKey: "search.unavailable"))
    }

    @Test("Clearing returns to recent places")
    func clear() async {
        let search = FakeSearch()
        search.results = [jumbo]
        let model = makeModel(search)
        model.updateQuery("Jumbo")
        await model.pendingSearch?.value
        model.clear()
        #expect(model.query.isEmpty)
        #expect(model.phase == .recents)
        #expect(model.results.isEmpty)
    }
}

// MARK: Route preview

@Suite("Route preview")
@MainActor
struct RoutePreviewViewModelTests {
    private func makeModel(to destination: PlaceItem = mahebourg) -> (RoutePreviewViewModel, FakeRouteOptions, FakeRoutes, Recorder<String>) {
        let log = Recorder<String>()
        let options = FakeRouteOptions(log: log)
        let routes = FakeRoutes(log: log)
        let model = RoutePreviewViewModel(destination: destination, options: options, fetcher: routes, language: .fr)
        return (model, options, routes, log)
    }

    @Test("Port Louis to Mahébourg: options in the app language, then the route and two alternates")
    func loads() async {
        let (model, _, routes, log) = makeModel()
        routes.routes = [candidate(0, minutes: 48), candidate(1, minutes: 52), candidate(2, minutes: 55), candidate(3, minutes: 70)]
        #expect(model.phase == .loading)
        await model.load(from: .portLouis)
        #expect(log.values == ["options-fr", "routes"])
        #expect(model.phase == .loaded)
        #expect(model.routes.map(\.id) == [0, 1, 2])
        #expect(model.selected?.id == 0)
        #expect(model.canStart)
        #expect(routes.lastOptions?.profile == "auto")
    }

    @Test("Picking an alternate selects it once and counts the pulse")
    func selection() async {
        let (model, _, routes, _) = makeModel()
        routes.routes = [candidate(0, minutes: 48), candidate(1, minutes: 52)]
        await model.load(from: .portLouis)
        model.select(1)
        #expect(model.selected?.id == 1)
        #expect(model.selectionCount == 1)
        model.select(1)
        model.select(7)
        #expect(model.selectionCount == 1)
        model.select(routeID: 0)
        #expect(model.selectedIndex == 0)
        #expect(model.selectionCount == 2)
    }

    @Test("Without a position the preview explains why")
    func noOrigin() async {
        let (model, _, _, log) = makeModel()
        await model.load(from: nil)
        #expect(model.phase == .failed(messageKey: "map.waiting_for_location"))
        await model.load(from: nil, locationDenied: true)
        #expect(model.phase == .failed(messageKey: "permission.location_denied"))
        #expect(log.values.isEmpty)
    }

    @Test("No request is sent between Mauritius and Rodrigues")
    func islands() async {
        let (model, _, _, log) = makeModel(to: portMathurin)
        await model.load(from: .portLouis)
        #expect(model.phase == .failed(messageKey: "route.no_road_link"))
        #expect(log.values.isEmpty)
        #expect(!model.canStart)
    }

    @Test("Router failures map to clear messages", arguments: [
        (RouteFailure.noRoute, "route.not_found"),
        (.noRoadLink, "route.no_road_link"),
        (.network, "route.failed"),
        (.rejected(messageKey: "route.blocked_by_closure"), "route.blocked_by_closure"),
        (.rejected(messageKey: "route.outside_coverage"), "route.outside_coverage"),
    ])
    func failures(failure: RouteFailure, key: String) async {
        let (model, _, routes, _) = makeModel()
        routes.error = failure
        await model.load(from: .portLouis)
        #expect(model.phase == .failed(messageKey: key))
        #expect(model.routes.isEmpty)
    }

    @Test("An empty answer is no route")
    func empty() async {
        let (model, _, _, _) = makeModel()
        await model.load(from: .portLouis)
        #expect(model.phase == .failed(messageKey: "route.not_found"))
    }
}

@Suite("Routing gateway errors")
@MainActor
struct RouteErrorKeyTests {
    @Test("Gateway reasons map to their messages", arguments: [
        (#"{"code":"NoRoute","error_code":442,"reason":"different_islands"}"#, "route.no_road_link"),
        (#"{"code":"NoRoute","error_code":442,"reason":"blocked_by_closure","closure_ids":["c1"]}"#, "route.blocked_by_closure"),
        (#"{"code":"NoRoute","error_code":442,"reason":"outside_coverage"}"#, "route.outside_coverage"),
        (#"{"code":"NoRoute","error_code":442,"message":"No path could be found for input"}"#, "route.failed"),
        ("Bad gateway", "route.failed"),
    ])
    func reasons(body: String, key: String) {
        #expect(SharedServices.routeErrorKey(body: Data(body.utf8)) == key)
    }
}
