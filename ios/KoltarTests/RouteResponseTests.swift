// The fixture is the routing gateway's own `format: osrm` answer from Valhalla, kept in
// routing/test/fixtures and bundled from there by project.yml: a 12.1 km drive in British
// English that turns onto the M1 and goes round a roundabout, with banner and voice
// instructions.
import FerrostarCoreFFI
import Foundation
import Testing
@testable import KoltarApp

@Suite("Route answers")
struct RouteResponseTests {
    private func answer() throws -> Data {
        let url = try #require(
            Bundle(for: FixtureBundleToken.self).url(
                forResource: "route-port-louis-mahebourg.osrm",
                withExtension: "json"
            )
        )
        return try Data(contentsOf: url)
    }

    private func parse() throws -> [Route] {
        // Valhalla encodes geometry as polyline6.
        try createOsrmResponseParser(polylinePrecision: 6).parseResponse(response: answer())
    }

    @Test("The gateway answers in British English")
    func voiceLocale() throws {
        let root = try #require(try JSONSerialization.jsonObject(with: answer()) as? [String: Any])
        let routes = try #require(root["routes"] as? [[String: Any]])
        #expect(root["code"] as? String == "Ok")
        #expect(routes.count == 1)
        #expect(routes.first?["voiceLocale"] as? String == "en-GB")
    }

    @Test("Ferrostar reads the five steps, every banner and the voice instructions")
    func parsesSteps() throws {
        let routes = try parse()
        #expect(routes.count == 1)
        let route = try #require(routes.first)
        #expect(route.steps.count == 5)
        #expect(abs(route.distance - 12_074) < 1)
        #expect((route.distance / 100).rounded() / 10 == 12.1)
        // The gateway sends no banner for the arrival step, so every step but the last has one.
        #expect(route.steps.dropLast().allSatisfy { !$0.visualInstructions.isEmpty })
        #expect(route.steps.last?.visualInstructions.isEmpty == true)
        // Every step but the arrival announces something.
        #expect(route.steps.dropLast().allSatisfy { !$0.spokenInstructions.isEmpty })
        #expect(route.steps.last?.spokenInstructions.isEmpty == true)
        #expect(route.steps.allSatisfy { $0.drivingSide == .left })
        #expect(route.steps.last?.roadName == "La Chaussée Street")
    }

    @Test("The first banner and announcements describe the right turn onto the M1")
    func firstStep() throws {
        let route = try #require(try parse().first)
        let first = try #require(route.steps.first)
        #expect(first.roadName == "Church Street")

        let banner = try #require(first.visualInstructions.first)
        #expect(banner.primaryContent.text == "M1")
        #expect(banner.primaryContent.maneuverType == .turn)
        #expect(banner.primaryContent.maneuverModifier == .right)

        #expect(first.spokenInstructions.map(\.text) == [
            "Drive north on Church Street.",
            "In 400 metres, Turn right onto M1.",
            "Turn right onto M1.",
        ])
        #expect(first.spokenInstructions.allSatisfy { $0.ssml?.hasPrefix("<speak>") == true })
    }

    @Test("A road known only by its number is named by it, and names the route")
    func roadNumbers() throws {
        let route = try #require(try parse().first)
        let roads = RouteRoads.fromOSRM(try answer())
        #expect(roads == [["Church Street", "M1", "La Chaussée Street", "La Chaussée Street", "La Chaussée Street"]])
        let names = RouteRoads.filling(route.steps.map(\.roadName), from: roads.first)
        #expect(names[1] == "M1")
        #expect(names[0] == "Church Street")
        let main = RouteGeometry.mainRoad(of: zip(names, route.steps).map { (road: $0, metres: $1.distance) })
        #expect(main == "M1")
        #expect(RouteRoads.filling(["A"], from: ["B", "C"]) == ["A"])
    }

    @Test("The roundabout comes with its angle, its exit number and a clockwise glyph")
    func roundabout() throws {
        let route = try #require(try parse().first)
        try #require(route.steps.count == 5)
        let onM1 = route.steps[1]
        // "M1" is the road's ref, not its name, so the step itself has no road name.
        #expect((onM1.roadName ?? "").isEmpty)
        let banner = try #require(onM1.visualInstructions.first?.primaryContent)
        #expect(banner.maneuverType == .rotary)
        #expect(banner.roundaboutExitDegrees == 180)
        #expect(banner.text == "La Chaussée Street")
        #expect(onM1.spokenInstructions.last?.text
            == "Enter Place d'Armes Roundabout and take the 2nd exit onto La Chaussée Street.")

        // The step that goes round the ring carries the exit number.
        #expect(route.steps[2].roundaboutExitNumber == 2)

        let type = banner.maneuverType.map { String(describing: $0) }
        #expect(ManeuverSymbol.isRoundabout(type: type))
        #expect(ManeuverSymbol.icon(type: type, modifier: nil, roundaboutDegrees: 180, roundaboutExit: 2) == .roundaboutExit3)
        #expect(ManeuverSymbol.icon(type: type, modifier: nil, roundaboutExit: 2) == .roundaboutExit2)
    }

    @Test("The geometry is decoded at polyline6 precision and stays on Mauritius")
    func geometry() throws {
        let route = try #require(try parse().first)
        #expect(route.geometry.count == 12)
        let start = try #require(route.geometry.first)
        #expect(abs(start.lat - -20.263566) < 1e-6)
        #expect(abs(start.lng - 57.45) < 1e-6)
        let end = try #require(route.geometry.last)
        #expect(abs(end.lat - -20.25) < 1e-6)
        #expect(abs(end.lng - 57.550537) < 1e-6)
        #expect(route.geometry.allSatisfy {
            Island.of(Coordinate(latitude: $0.lat, longitude: $0.lng)) == .mauritius
        })
    }
}

/// Locates the test bundle, which holds the fixture.
private final class FixtureBundleToken {}
