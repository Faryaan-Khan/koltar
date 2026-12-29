// The fixture is a hand-written Valhalla `format: osrm` answer for a short drive in Port Louis.
// Replace Fixtures/route-sample-osrm.json with an answer captured from the routing gateway
// (en-GB, banner and voice instructions on) once one is recorded.
import FerrostarCoreFFI
import Foundation
import Testing
@testable import KoltarApp

@Suite("Route answers")
struct RouteResponseTests {
    private func sampleAnswer() throws -> Data {
        let url = try #require(
            Bundle(for: FixtureBundleToken.self).url(forResource: "route-sample-osrm", withExtension: "json")
        )
        return try Data(contentsOf: url)
    }

    private func parse() throws -> [Route] {
        // Valhalla encodes geometry as polyline6.
        try createOsrmResponseParser(polylinePrecision: 6).parseResponse(response: sampleAnswer())
    }

    @Test("Ferrostar reads the OSRM answer with steps, banners and voice instructions")
    func parsesSteps() throws {
        let route = try #require(try parse().first)
        #expect(route.steps.count == 3)
        #expect(route.steps.contains { !$0.visualInstructions.isEmpty })
        #expect(route.steps.contains { !$0.spokenInstructions.isEmpty })
        #expect(abs(route.distance - 297.6) < 0.5)
    }

    @Test("The first banner and announcements describe the left turn")
    func firstStep() throws {
        let route = try #require(try parse().first)
        let first = try #require(route.steps.first)
        #expect(first.roadName == "Rue Sir William Newton")

        let banner = try #require(first.visualInstructions.first)
        #expect(banner.primaryContent.text == "Rue La Chaussée")
        #expect(banner.primaryContent.maneuverType == .turn)
        #expect(banner.primaryContent.maneuverModifier == .left)

        #expect(first.spokenInstructions.map(\.text) == [
            "Drive north-east on Rue Sir William Newton. Then, in 160 metres, turn left onto Rue La Chaussée.",
            "Turn left onto Rue La Chaussée.",
        ])
        #expect(first.spokenInstructions.first?.ssml?.hasPrefix("<speak>") == true)
    }

    @Test("The geometry is decoded at polyline6 precision and stays on Mauritius")
    func geometry() throws {
        let route = try #require(try parse().first)
        #expect(route.geometry.count == 5)
        let start = try #require(route.geometry.first)
        #expect(abs(start.lat - -20.163120) < 1e-6)
        #expect(abs(start.lng - 57.499840) < 1e-6)
        #expect(route.geometry.allSatisfy {
            Island.of(Coordinate(latitude: $0.lat, longitude: $0.lng)) == .mauritius
        })
    }
}

/// Locates the test bundle, which holds the fixtures.
private final class FixtureBundleToken {}
