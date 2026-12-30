// The fixture is a real answer from the routing gateway (POST /route, en-GB, auto costing, with
// banner and voice instructions), captured by the Routing team in
// routing/test/fixtures/route-port-louis-mahebourg.osrm.json, which the androidTest source set
// reads as an assets folder (android/build.gradle.kts).
package mu.koltar.route

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import mu.koltar.shared.routing.StepRoads
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import uniffi.ferrostar.ManeuverModifier
import uniffi.ferrostar.ManeuverType
import uniffi.ferrostar.createOsrmResponseParser

/** Ferrostar's own OSRM parser reads the routing gateway's answer, with guidance for every step. */
@RunWith(AndroidJUnit4::class)
class OsrmRouteParsingTest {
    private fun fixture(): ByteArray =
        InstrumentationRegistry.getInstrumentation().context.assets
            .open("route-port-louis-mahebourg.osrm.json")
            .use { it.readBytes() }

    @Test
    fun gatewayAnswerParsesWithBannersAndVoice() {
        // Valhalla encodes geometry as polyline6.
        val parser = createOsrmResponseParser(6u)
        val routes = try {
            parser.parseResponse(fixture())
        } finally {
            (parser as? AutoCloseable)?.close()
        }

        assertEquals(1, routes.size)
        val route = routes.first()
        assertEquals(5, route.steps.size)
        assertTrue("route has a line to draw", route.geometry.size >= 2)
        // About 12.1 km from Port Louis to Mahébourg on the test network.
        assertEquals(12_074.0, route.distance, 1.0)
        assertEquals(2, route.waypoints.size)

        // Every step but the arrival carries a banner, and the drive is spoken in British English.
        assertTrue("every step before the arrival has a banner", route.steps.dropLast(1).all { it.visualInstructions.isNotEmpty() })
        assertTrue("the drive is spoken", route.steps.all { step -> step.distance == 0.0 || step.spokenInstructions.isNotEmpty() })
        assertTrue("distances are in metres", route.steps.flatMap { it.spokenInstructions }.any { "metres" in it.text })

        val turn = route.steps[0].visualInstructions.first().primaryContent
        assertEquals("M1", turn.text)
        assertEquals(ManeuverType.TURN, turn.maneuverType)
        assertEquals(ManeuverModifier.RIGHT, turn.maneuverModifier)
        assertEquals("Turn right onto M1.", route.steps[0].spokenInstructions.last().text)

        // The roundabout banner gives the exit angle the instruction panel draws.
        val roundabout = route.steps[1].visualInstructions.first().primaryContent
        assertEquals(ManeuverType.ROTARY, roundabout.maneuverType)
        assertEquals("La Chaussée Street", roundabout.text)
        assertEquals(180, roundabout.roundaboutExitDegrees?.toInt())
        assertEquals(
            "Enter Place d'Armes Roundabout and take the 2nd exit onto La Chaussée Street.",
            route.steps[1].spokenInstructions.last().text,
        )

        // The arrival step itself has no banner or voice; the step before it announces it.
        assertTrue("the arrival step has no banner", route.steps.last().visualInstructions.isEmpty())
        assertEquals(ManeuverType.ARRIVE, route.steps[3].visualInstructions.first().primaryContent.maneuverType)

        // The M1 is known only by its number, which Ferrostar's road name leaves out.
        assertTrue("the step onto the M1 has no name", route.steps[1].roadName.isNullOrEmpty())
        val named = KoltarRouteProvider.withRoadNumbers(routes, StepRoads.fromOsrm(fixture().decodeToString()))
        assertEquals("M1", named.first().steps[1].roadName)
        assertEquals("Church Street", named.first().steps[0].roadName)
    }
}
