import Foundation
import Testing
@testable import KoltarApp

@Suite("Islands and route geometry")
struct GeometryTests {
    private let portLouis = Coordinate(latitude: -20.1609, longitude: 57.5012)
    private let mahebourg = Coordinate(latitude: -20.4081, longitude: 57.7000)
    private let portMathurin = Coordinate(latitude: -19.6833, longitude: 63.4167)

    @Test("Mauritius and Rodrigues are told apart")
    func islands() {
        #expect(Island.of(portLouis) == .mauritius)
        #expect(Island.of(mahebourg) == .mauritius)
        #expect(Island.of(portMathurin) == .rodrigues)
        #expect(Island.of(Coordinate(latitude: -4.6, longitude: 55.45)) == nil)
    }

    @Test("Only two known islands separate a trip")
    func separation() {
        #expect(Island.separates(portLouis, portMathurin))
        #expect(!Island.separates(portLouis, mahebourg))
        #expect(!Island.separates(portLouis, Coordinate(latitude: 0, longitude: 0)))
    }

    @Test("The road with the most distance names the route")
    func mainRoad() {
        let steps: [(road: String?, metres: Double)] = [
            ("Royal Road", 800), ("M1", 12_000), (nil, 300), ("M2", 5_000), ("M1", 9_000), (" ", 4_000),
        ]
        #expect(RouteGeometry.mainRoad(of: steps) == "M1")
        #expect(RouteGeometry.mainRoad(of: [(nil, 100)]) == nil)
    }

    @Test("Ties go to the first road")
    func mainRoadTie() {
        #expect(RouteGeometry.mainRoad(of: [("A1", 500), ("B2", 500)]) == "A1")
    }

    @Test("Port Louis to Mahébourg is about 34 km as the crow flies")
    func distance() {
        let metres = RouteGeometry.distance(portLouis, mahebourg)
        #expect((33_000...35_000).contains(metres))
        #expect(RouteGeometry.distance(portLouis, portLouis) == 0)
    }

    @Test("Points along a line")
    func pointAlong() throws {
        let line = [
            Coordinate(latitude: 0, longitude: 0),
            Coordinate(latitude: 0, longitude: 1),
            Coordinate(latitude: 0, longitude: 2),
        ]
        let middle = try #require(RouteGeometry.point(along: line, fraction: 0.5))
        #expect(abs(middle.longitude - 1) < 1e-9)
        #expect(RouteGeometry.point(along: line, fraction: 0) == line[0])
        #expect(RouteGeometry.point(along: line, fraction: 2) == line[2])
        #expect(RouteGeometry.point(along: [], fraction: 0.5) == nil)
        #expect(RouteGeometry.point(along: [line[1]], fraction: 0.5) == line[1])
    }

    @Test("Bounds wrap every line")
    func bounds() throws {
        let box = try #require(RouteGeometry.bounds(of: [[portLouis, mahebourg], [portMathurin]]))
        #expect(box.southWest == Coordinate(latitude: mahebourg.latitude, longitude: portLouis.longitude))
        #expect(box.northEast == Coordinate(latitude: portMathurin.latitude, longitude: portMathurin.longitude))
        #expect(RouteGeometry.bounds(of: []) == nil)
    }

    @Test("Route time labels are spread along their lines")
    func labelFractions() {
        #expect(RouteGeometry.labelFraction(forRouteAt: 0) == 0.5)
        #expect(RouteGeometry.labelFraction(forRouteAt: 1) != RouteGeometry.labelFraction(forRouteAt: 2))
    }
}

@Suite("Manoeuvre glyphs for left-hand traffic")
struct ManeuverSymbolTests {
    @Test("Roundabouts turn clockwise")
    func roundabouts() {
        for type in ["roundabout", "rotary", "roundaboutTurn", "exitRoundabout", "exitRotary"] {
            #expect(ManeuverSymbol.name(type: type, modifier: "right") == "arrow.clockwise")
        }
    }

    @Test("A U-turn swings to the right")
    func uTurn() {
        #expect(ManeuverSymbol.name(type: "turn", modifier: "uTurn") == "arrow.uturn.right")
    }

    @Test("Turns follow the modifier")
    func turns() {
        #expect(ManeuverSymbol.name(type: "turn", modifier: "left") == "arrow.turn.up.left")
        #expect(ManeuverSymbol.name(type: "turn", modifier: "slightRight") == "arrow.up.right")
        #expect(ManeuverSymbol.name(type: "continue", modifier: "straight") == "arrow.up")
        #expect(ManeuverSymbol.name(type: "arrive", modifier: nil) == "flag.checkered")
        #expect(ManeuverSymbol.name(type: nil, modifier: nil) == "arrow.up")
    }
}

@Suite("Closures on the map")
@MainActor
struct ClosureLayerTests {
    private let caudan = ClosureDrawing(id: "c1", ring: [
        Coordinate(latitude: -20.1610, longitude: 57.4960),
        Coordinate(latitude: -20.1610, longitude: 57.4990),
        Coordinate(latitude: -20.1635, longitude: 57.4990),
        Coordinate(latitude: -20.1610, longitude: 57.4960),
    ])

    @Test("Nothing is drawn without closures")
    func empty() {
        #expect(KoltarClosureLayers(closures: [], dark: false).layers.isEmpty)
    }

    @Test("A closed area gets a fill and an edge")
    func fillAndEdge() {
        let ids = KoltarClosureLayers(closures: [caudan], dark: true).layers.map(\.identifier)
        #expect(ids == ["koltar-closures-fill", "koltar-closures-outline"])
    }

    @Test("A ring with fewer than three corners is skipped")
    func brokenRing() {
        let line = ClosureDrawing(id: "c2", ring: Array(caudan.ring.prefix(3)))
        #expect(KoltarClosureLayers(closures: [line], dark: false).layers.isEmpty)
    }
}
