package mu.koltar.map

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mu.koltar.model.ClosureZone
import mu.koltar.model.LatLng
import mu.koltar.model.RouteChoice

class RouteGeoJsonTest {
    private val main = RouteChoice(0, List(11) { LatLng(-20.16 - it * 0.025, 57.50 + it * 0.02) }, 47_000.0, 2900.0, "M1")
    private val alternate = RouteChoice(1, List(11) { LatLng(-20.16 - it * 0.025, 57.50 + it * 0.02 + if (it in 3..7) 0.03 else 0.0) }, 51_000.0, 3200.0, "A10")

    @Test
    fun `selected route is drawn last and carries its index`() {
        val features = Json.parseToJsonElement(RouteGeoJson.routes(listOf(main, alternate), selected = 0))
            .jsonObject["features"]!!.jsonArray.map { it.jsonObject }
        assertEquals(listOf(1, 0), features.map { it["properties"]!!.jsonObject["idx"]!!.jsonPrimitive.int })
        assertEquals(listOf(false, true), features.map { it["properties"]!!.jsonObject["selected"]!!.jsonPrimitive.boolean })
        val first = features[1]["geometry"]!!.jsonObject["coordinates"]!!.jsonArray[0].jsonArray
        assertEquals(57.50, first[0].jsonPrimitive.content.toDouble(), 1e-9)
        assertEquals(-20.16, first[1].jsonPrimitive.content.toDouble(), 1e-9)
    }

    @Test
    fun `closures become closed polygons and slivers are dropped`() {
        val open = ClosureZone("c_1", listOf(LatLng(-20.17, 57.50), LatLng(-20.17, 57.51), LatLng(-20.16, 57.51)))
        val sliver = ClosureZone("c_2", listOf(LatLng(-20.17, 57.50), LatLng(-20.16, 57.51), LatLng(-20.17, 57.50)))
        val features = Json.parseToJsonElement(RouteGeoJson.closures(listOf(open, sliver)))
            .jsonObject["features"]!!.jsonArray.map { it.jsonObject }
        assertEquals(1, features.size)
        assertEquals("c_1", features[0]["properties"]!!.jsonObject["id"]!!.jsonPrimitive.content)
        val geometry = features[0]["geometry"]!!.jsonObject
        assertEquals("Polygon", geometry["type"]!!.jsonPrimitive.content)
        val ring = geometry["coordinates"]!!.jsonArray[0].jsonArray
        assertEquals(4, ring.size)
        assertEquals(ring.first(), ring.last())
        assertEquals(57.50, ring[0].jsonArray[0].jsonPrimitive.content.toDouble(), 1e-9)
    }

    @Test
    fun `bounds cover every route`() {
        val b = RouteGeoJson.bounds(listOf(main.geometry, alternate.geometry))!!
        assertEquals(57.50, b.west, 1e-9)
        assertEquals(-20.41, b.south, 1e-9)
        assertEquals(-20.16, b.north, 1e-9)
        assertNull(RouteGeoJson.bounds(emptyList()))
    }

    @Test
    fun `alternate label sits where it leaves the main route`() {
        val label = RouteGeoJson.labelAnchor(alternate, main)!!
        assertTrue(label in alternate.geometry.subList(3, 8))
        assertEquals(main.geometry[5], RouteGeoJson.labelAnchor(main, main))
    }

    @Test
    fun `puck carries its bearing`() {
        val props = Json.parseToJsonElement(RouteGeoJson.puck(LatLng(-20.1, 57.5), 90f))
            .jsonObject["features"]!!.jsonArray[0].jsonObject["properties"]!!.jsonObject
        assertEquals(90.0, props["bearing"]!!.jsonPrimitive.content.toDouble(), 1e-9)
    }
}
