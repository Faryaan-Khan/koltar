package mu.koltar.map

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class MapStyleTest {
    private fun parse(s: String) = Json.parseToJsonElement(s).jsonObject

    @Test
    fun `base source points at the PMTiles archive with OSM attribution`() {
        val style = parse(MapStyle.build("https://tiles.example.mu/mauritius.pmtiles", MapPalette.Light, "name:en"))
        val base = style["sources"]!!.jsonObject["base"]!!.jsonObject
        assertEquals("vector", base["type"]!!.jsonPrimitive.content)
        assertEquals("pmtiles://https://tiles.example.mu/mauritius.pmtiles", base["url"]!!.jsonPrimitive.content)
        assertEquals("© OpenStreetMap contributors", base["attribution"]!!.jsonPrimitive.content)
    }

    @Test
    fun `labels only with a glyph server, in the app language`() {
        val noGlyphs = parse(MapStyle.build("https://t/x.pmtiles", MapPalette.Light, "name:fr"))
        assertFalse(noGlyphs.containsKey("glyphs"))
        assertFalse(noGlyphs["layers"]!!.jsonArray.any { it.jsonObject["type"]!!.jsonPrimitive.content == "symbol" })

        val withGlyphs = parse(MapStyle.build("https://t/x.pmtiles", MapPalette.Dark, "name:fr", "https://g/{fontstack}/{range}.pbf"))
        val places = withGlyphs["layers"]!!.jsonArray.map { it.jsonObject }.single { it["id"]!!.jsonPrimitive.content == "places" }
        val field = places["layout"]!!.jsonObject["text-field"] as JsonArray
        assertEquals("name:fr", field[1].jsonArray[1].jsonPrimitive.content)
    }

    @Test
    fun `dark palette paints land and water from the brief`() {
        val layers = parse(MapStyle.build("https://t/x.pmtiles", MapPalette.Dark, "name:en"))["layers"]!!.jsonArray.map { it.jsonObject }
        val earth = layers.single { it["id"]!!.jsonPrimitive.content == "earth" }
        assertEquals("#14171A", earth["paint"]!!.jsonObject["fill-color"]!!.jsonPrimitive.content)
        assertTrue(layers.all { it["id"]!!.jsonPrimitive.content == "background" || it["source"]!!.jsonPrimitive.content == "base" })
    }
}
