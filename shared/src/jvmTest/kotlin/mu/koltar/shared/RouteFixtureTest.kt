package mu.koltar.shared

import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mu.koltar.shared.geo.Geo
import mu.koltar.shared.geo.Polyline6
import mu.koltar.shared.geo.Region
import mu.koltar.shared.routing.StepRoads
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

/**
 * Reads the captured routing gateway answer in routing/test/fixtures (the shape Ferrostar's
 * Valhalla adapter parses on both apps) and checks the parts the apps rely on. Skipped when the
 * fixture is not in this checkout; point `-Pkoltar.routeFixtures=<dir>` at another copy.
 */
class RouteFixtureTest {
    private val file = File(
        System.getProperty("koltar.routeFixtures") ?: "../routing/test/fixtures",
        "route-port-louis-mahebourg.osrm.json",
    )
    private lateinit var root: JsonObject
    private val route get() = root["routes"]!!.jsonArray[0].jsonObject
    private val steps get() = route["legs"]!!.jsonArray[0].jsonObject["steps"]!!.jsonArray.map { it.jsonObject }

    @Before fun read() {
        assumeTrue("route fixture not in this checkout", file.isFile)
        root = Json.parseToJsonElement(file.readText()).jsonObject
    }

    @Test fun answerIsOk() {
        assertEquals("Ok", root["code"]!!.jsonPrimitive.content)
        assertTrue(root["routes"]!!.jsonArray.isNotEmpty())
        assertEquals("auto", route["weight_name"]!!.jsonPrimitive.content)
    }

    @Test fun routeGeometryDecodesToPointsInMauritius() {
        val points = Polyline6.decode(route["geometry"]!!.jsonPrimitive.content)
        assertTrue(points.size >= 2)
        for (p in points) assertEquals("$p", Region.MAURITIUS, Region.of(p))
        // The shape starts and ends at the waypoints ([lng, lat] in the answer).
        val waypoints = root["waypoints"]!!.jsonArray.map { it.jsonObject["location"]!!.jsonArray }
        assertTrue(Geo.distance(points.first(), waypoints.first().toPoint()) < 5.0)
        assertTrue(Geo.distance(points.last(), waypoints.last().toPoint()) < 5.0)
        // Its length agrees with the distance Valhalla reports.
        val length = points.zipWithNext { a, b -> Geo.distance(a, b) }.sum()
        val distance = route["distance"]!!.jsonPrimitive.double
        assertEquals(distance, length, distance * 0.02)
    }

    @Test fun everyStepHasAManoeuvreAndInstructions() {
        assertTrue(steps.isNotEmpty())
        for ((i, step) in steps.withIndex()) {
            val maneuver = step["maneuver"]!!.jsonObject
            assertTrue("step $i type", maneuver["type"]!!.jsonPrimitive.content.isNotBlank())
            assertEquals("step $i location", 2, maneuver["location"]!!.jsonArray.size)
            assertTrue("step $i banner", step["bannerInstructions"] is JsonArray)
            assertTrue("step $i voice", step["voiceInstructions"] is JsonArray)
            for (p in Polyline6.decode(step["geometry"]!!.jsonPrimitive.content)) assertEquals(Region.MAURITIUS, Region.of(p))
        }
        // Every step before the arrival speaks and shows something; the arrival step itself may not.
        val last = steps.last()
        assertEquals("arrive", last["maneuver"]!!.jsonObject["type"]!!.jsonPrimitive.content)
        for ((i, step) in steps.dropLast(1).withIndex()) {
            assertTrue("step $i banner", step["bannerInstructions"]!!.jsonArray.isNotEmpty())
            assertTrue("step $i voice", step["voiceInstructions"]!!.jsonArray.isNotEmpty())
            for (b in step["bannerInstructions"]!!.jsonArray) {
                assertTrue("step $i banner text", b.jsonObject["primary"]!!.jsonObject["text"]!!.jsonPrimitive.content.isNotBlank())
            }
        }
    }

    @Test fun stepRoadsShowTheNumberOfARoadWithNoName() {
        assertEquals(
            listOf(listOf("Church Street", "M1", "La Chaussée Street", "La Chaussée Street", "La Chaussée Street")),
            StepRoads.fromOsrm(file.readText()),
        )
    }

    @Test fun stepDistancesAddUpToTheRoute() {
        val sum = steps.sumOf { it["distance"]!!.jsonPrimitive.double }
        val legDistance = route["legs"]!!.jsonArray[0].jsonObject["distance"]!!.jsonPrimitive.double
        val distance = route["distance"]!!.jsonPrimitive.double
        assertEquals(distance, sum, 1.0)
        assertEquals(distance, legDistance, 1.0)
        assertTrue("distances are metres", distance in 1_000.0..60_000.0)
    }

    @Test fun voiceInstructionsAreInEnglish() {
        assertEquals("en-GB", route["voiceLocale"]!!.jsonPrimitive.content)
        val first = steps.first()["voiceInstructions"]!!.jsonArray.first().jsonObject["announcement"]!!.jsonPrimitive.content
        val words = first.lowercase().split(Regex("[^a-z]+")).filter { it.isNotEmpty() }
        assertTrue(first, words.any { it in ENGLISH_WORDS })
        assertFalse(first, words.any { it in FRENCH_WORDS })
    }

    private fun JsonArray.toPoint() = mu.koltar.shared.geo.GeoPoint(lat = this[1].jsonPrimitive.double, lon = this[0].jsonPrimitive.double)

    private companion object {
        val ENGLISH_WORDS = setOf("drive", "head", "turn", "continue", "on", "onto", "the", "north", "south", "east", "west")
        val FRENCH_WORDS = setOf("roulez", "conduisez", "tournez", "continuez", "sur", "vers", "la", "le", "nord", "sud")
    }
}
