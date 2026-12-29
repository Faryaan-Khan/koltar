// The fixture assets/route-sample-osrm.json is a hand-made Valhalla `format: osrm` answer for a
// short drive in Port Louis. Replace it with a response captured from the routing gateway
// (POST /route with banner_instructions and voice_instructions, language en-GB) once the
// gateway is reachable from a test device.
package mu.koltar.route

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import uniffi.ferrostar.ManeuverType
import uniffi.ferrostar.createOsrmResponseParser

/** Ferrostar's own OSRM parser reads the routing gateway's answer, with guidance for every step. */
@RunWith(AndroidJUnit4::class)
class OsrmRouteParsingTest {
    private fun fixture(): ByteArray =
        InstrumentationRegistry.getInstrumentation().context.assets
            .open("route-sample-osrm.json")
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

        assertTrue("at least one route", routes.isNotEmpty())
        val route = routes.first()
        assertTrue("route has steps", route.steps.isNotEmpty())
        assertTrue("route has a line to draw", route.geometry.size >= 2)
        assertEquals(507.5, route.distance, 0.01)
        assertEquals(2, route.waypoints.size)

        assertTrue("every step has a banner", route.steps.all { it.visualInstructions.isNotEmpty() })
        assertTrue("the drive is spoken", route.steps.any { it.spokenInstructions.isNotEmpty() })

        val turn = route.steps[0].visualInstructions.first().primaryContent
        assertEquals("Sir William Newton Street", turn.text)
        assertEquals(ManeuverType.TURN, turn.maneuverType)
        assertEquals(
            "Turn right onto Sir William Newton Street.",
            route.steps[0].spokenInstructions.last().text,
        )
        assertEquals(ManeuverType.ARRIVE, route.steps.last().visualInstructions.first().primaryContent.maneuverType)
    }
}
