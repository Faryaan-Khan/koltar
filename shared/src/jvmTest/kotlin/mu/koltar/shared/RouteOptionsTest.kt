package mu.koltar.shared

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mu.koltar.shared.geo.GeoPoint
import mu.koltar.shared.i18n.AppLanguage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class RouteOptionsTest {
    private fun box(id: String, lat: Double, lon: Double, closed: Boolean = true): ClosureArea {
        val corners = listOf(
            GeoPoint(lat, lon), GeoPoint(lat, lon + 0.001), GeoPoint(lat - 0.001, lon + 0.001), GeoPoint(lat - 0.001, lon),
        )
        return ClosureArea(id, if (closed) corners + corners.first() else corners)
    }

    @Test fun carInEnglishWithNoClosures() {
        val text = RouteOptions.valhallaOptionsJson(AppLanguage.EN, Costing.AUTO, emptyList())
        assertEquals(
            """{"costing_options":{"auto":{}},"directions_options":{"language":"en-US","units":"kilometers"},"alternates":2}""",
            text,
        )
    }

    @Test fun motorcycleInFrench() {
        val json = Json.parseToJsonElement(RouteOptions.valhallaOptionsJson(AppLanguage.FR, Costing.MOTORCYCLE, emptyList())).jsonObject
        assertEquals(setOf("motorcycle"), json["costing_options"]!!.jsonObject.keys)
        assertEquals("fr-FR", json["directions_options"]!!.jsonObject["language"]!!.jsonPrimitive.content)
        assertEquals("motorcycle", RouteOptions.costingName(Costing.MOTORCYCLE))
        assertEquals("auto", RouteOptions.costingName(Costing.AUTO))
        assertFalse("exclude_polygons" in json)
    }

    @Test fun closuresBecomeClosedLngLatRings() {
        val json = Json.parseToJsonElement(
            RouteOptions.valhallaOptionsJson(AppLanguage.EN, Costing.AUTO, listOf(box("a", -20.2, 57.5), box("b", -20.3, 57.6, closed = false))),
        ).jsonObject
        val polygons = json["exclude_polygons"]!!.jsonArray
        assertEquals(2, polygons.size)
        val first = polygons[0].jsonArray
        assertEquals("[57.5,-20.2]", first[0].toString())
        assertEquals(first.first(), first.last())
        val second = polygons[1].jsonArray
        assertEquals(5, second.size)
        assertEquals(second.first(), second.last())
    }

    @Test fun atMostFiftyPolygonsAreSent() {
        val many = (0 until 60).map { box("c$it", -20.2 - it * 0.002, 57.5) }
        val json = Json.parseToJsonElement(RouteOptions.valhallaOptionsJson(AppLanguage.EN, Costing.AUTO, many)).jsonObject
        assertEquals(RouteOptions.MAX_EXCLUDE_POLYGONS, json["exclude_polygons"]!!.jsonArray.size)
    }

    @Test fun languageAndSavedCosting() {
        assertEquals("fr-FR", AppLanguage.fromLocaleTag("fr-MU").valhallaLanguage)
        assertEquals("en-US", AppLanguage.fromLocaleTag("en-MU").valhallaLanguage)
        assertEquals(Costing.MOTORCYCLE, Costing.fromWireId("motorcycle"))
        assertEquals(Costing.AUTO, Costing.fromWireId("bus"))
        assertEquals(Costing.AUTO, Costing.fromWireId(null))
    }
}
