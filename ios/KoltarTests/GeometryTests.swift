import CoreGraphics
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

@Suite("Route on the map")
struct RouteLayerTests {
    @Test("The dark map draws a 2 pt casing each side of the strip; the light map none")
    func casing() throws {
        for scale in [KoltarRouteLayers.Scale.overview, .driving] {
            let strip = KoltarRouteLayers.stripWidths(scale: scale)
            let casing = try #require(KoltarRouteLayers.casingWidths(scale: scale, dark: true))
            #expect(Set(casing.keys) == Set(strip.keys))
            for (zoom, width) in strip {
                #expect(casing[zoom] == width + 4)
            }
            #expect(KoltarRouteLayers.casingWidths(scale: scale, dark: false) == nil)
        }
        #expect(KoltarRouteLayers.stripWidths(scale: .overview)[14] == 8)
        #expect(KoltarRouteLayers.stripWidths(scale: .driving)[14] == 16)
        #expect(KoltarPalette.koltar200.dark == 0xC9D0D7)
    }
}

@Suite("Manoeuvre glyphs for left-hand traffic")
struct ManeuverSymbolTests {
    @Test("Roundabouts turn clockwise and pick the exit from the angle round the ring")
    func roundabouts() {
        for type in ["roundabout", "rotary", "roundaboutTurn", "exitRoundabout", "exitRotary"] {
            #expect(ManeuverSymbol.icon(type: type, modifier: "right", roundaboutDegrees: 180) == .roundaboutExit3)
        }
        #expect(ManeuverSymbol.icon(type: "roundabout", modifier: nil, roundaboutDegrees: 90) == .roundaboutExit1)
        #expect(ManeuverSymbol.icon(type: "roundabout", modifier: nil, roundaboutDegrees: 270) == .roundaboutExit5)
        #expect(ManeuverSymbol.icon(type: "roundabout", modifier: nil) == .roundaboutExit3)
    }

    @Test("Without the angle the static glyph follows the exit number, counted clockwise")
    func roundaboutExitNumbers() {
        #expect(ManeuverSymbol.icon(type: "rotary", modifier: "left", roundaboutExit: 2) == .roundaboutExit2)
        #expect(ManeuverSymbol.icon(type: "roundabout", modifier: nil, roundaboutExit: 1) == .roundaboutExit1)
        #expect(ManeuverSymbol.icon(type: "roundabout", modifier: nil, roundaboutExit: 7) == .roundaboutExit5)
        #expect(ManeuverSymbol.icon(type: "roundabout", modifier: nil, roundaboutExit: 0) == .roundaboutExit3)
        // The angle wins when both are known.
        #expect(ManeuverSymbol.icon(type: "roundabout", modifier: nil, roundaboutDegrees: 90, roundaboutExit: 3) == .roundaboutExit1)
        #expect(ManeuverSymbol.isRoundabout(type: "exitRotary"))
        #expect(!ManeuverSymbol.isRoundabout(type: "turn"))
        #expect(!ManeuverSymbol.isRoundabout(type: nil))
    }

    @Test("The drawn roundabout enters from the bottom and goes round clockwise")
    func drawnRoundabout() throws {
        let centre = RoundaboutGlyphGeometry.centre
        let left = RoundaboutGlyphGeometry(degrees: 90)
        #expect(left.exitEnd.x < centre.x - 0.3)
        #expect(abs(left.exitEnd.y - centre.y) < 0.001)

        let straight = RoundaboutGlyphGeometry(degrees: 180)
        #expect(straight.exitEnd.y < centre.y - 0.3)
        #expect(abs(straight.exitEnd.x - centre.x) < 0.001)

        let right = RoundaboutGlyphGeometry(degrees: 270)
        #expect(right.exitEnd.x > centre.x + 0.3)

        // On the way round to a right exit the car passes the left of the ring first.
        let path = right.path
        let entry = try #require(path.first)
        #expect(entry.y > centre.y)
        let ringBottom = path[1]
        #expect(abs(ringBottom.x - centre.x) < 0.001 && ringBottom.y > centre.y)
        let firstStep = path[2]
        #expect(firstStep.x < centre.x)

        for geometry in [left, straight, right, RoundaboutGlyphGeometry(degrees: 355)] {
            for point in geometry.path + geometry.arrowHead {
                #expect((0...1).contains(point.x) && (0...1).contains(point.y))
            }
        }
        #expect(RoundaboutGlyphGeometry(degrees: 400).degrees == 340)
        #expect(RoundaboutGlyphGeometry(degrees: .nan).degrees == 180)
    }

    @Test("A U-turn swings to the right")
    func uTurn() {
        #expect(ManeuverSymbol.icon(type: "turn", modifier: "uTurn") == .uturn)
    }

    @Test("Turns follow the modifier, forks keep to a side")
    func turns() {
        #expect(ManeuverSymbol.icon(type: "turn", modifier: "left") == .turnLeft)
        #expect(ManeuverSymbol.icon(type: "turn", modifier: "slightRight") == .slightRight)
        #expect(ManeuverSymbol.icon(type: "continue", modifier: "straight") == .straight)
        #expect(ManeuverSymbol.icon(type: "arrive", modifier: nil) == .arrive)
        #expect(ManeuverSymbol.icon(type: "fork", modifier: "slightLeft") == .keepLeft)
        #expect(ManeuverSymbol.icon(type: "fork", modifier: "right") == .keepRight)
        #expect(ManeuverSymbol.icon(type: nil, modifier: nil) == .straight)
    }

    @Test("Every glyph names a design file and has a stand-in")
    func iconNames() {
        for icon in KoltarIcon.allCases {
            #expect(icon.assetName.range(of: "^[a-z0-9]+(-[a-z0-9]+)*$", options: .regularExpression) != nil)
            #expect(!icon.placeholderSymbol.isEmpty)
        }
        #expect(KoltarIcon.roundaboutExit2.assetName == "roundabout-exit-2")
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
