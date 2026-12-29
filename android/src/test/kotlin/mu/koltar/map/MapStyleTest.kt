package mu.koltar.map

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mu.koltar.shared.i18n.AppLanguage

class MapStyleTest {
    // A cut-down style in the shape of the Routing team's day.json and night.json.
    private val style = """
        {
          "version": 8,
          "name": "Mauritius basemap (day)",
          "sprite": "asset://map/sprite/mu",
          "glyphs": "https://fonts.example.org/{fontstack}/{range}.pbf",
          "metadata": {
            "mu:theme": "day",
            "mu:label-language": "en",
            "mu:label-layers": ["label-roads-mu", "label-places-rod"],
            "mu:text-field": {
              "en": ["coalesce", ["get", "name:en"], ["get", "name"]],
              "fr": ["coalesce", ["get", "name:fr"], ["get", "name"]]
            }
          },
          "sources": {
            "mu": {"type": "vector", "url": "pmtiles://asset://map/mu.pmtiles", "attribution": "OSM"},
            "rod": {"type": "vector", "url": "pmtiles://asset://map/rod.pmtiles", "attribution": "OSM"},
            "terrain": {"type": "raster-dem", "url": "https://dem.example.org/tiles.json"}
          },
          "layers": [
            {"id": "background", "type": "background"},
            {"id": "label-roads-mu", "type": "symbol", "source": "mu", "source-layer": "roads",
             "layout": {"text-field": ["get", "name"], "text-size": 12}},
            {"id": "label-places-rod", "type": "symbol", "source": "rod", "source-layer": "places"},
            {"id": "shields-mu", "type": "symbol", "source": "mu", "source-layer": "roads",
             "layout": {"text-field": ["get", "ref"]}}
          ]
        }
    """.trimIndent()

    private val remoteOnly = MapSources(
        localPack = { null },
        tilesBaseUrl = "https://tiles.example.mu/packs/",
        routingUrl = "https://routing.example.mu/",
    )

    private fun prepare(sources: MapSources = remoteOnly, language: AppLanguage = AppLanguage.EN): JsonObject =
        Json.parseToJsonElement(MapStyle.prepare(style, sources, language)).jsonObject

    private fun JsonObject.sourceUrl(id: String) = this["sources"]!!.jsonObject[id]!!.jsonObject["url"]!!.jsonPrimitive.content

    private fun JsonObject.layer(id: String) = this["layers"]!!.jsonArray.map { it.jsonObject }.single { it["id"]!!.jsonPrimitive.content == id }

    @Test
    fun `packs stream from the tile server until they are downloaded`() {
        val remote = prepare()
        assertEquals("pmtiles://https://tiles.example.mu/packs/mu.pmtiles", remote.sourceUrl("mu"))
        assertEquals("pmtiles://https://tiles.example.mu/packs/rod.pmtiles", remote.sourceUrl("rod"))
        assertEquals("https://dem.example.org/tiles.json", remote.sourceUrl("terrain"))

        val muOnPhone = prepare(remoteOnly.copy(localPack = { id -> if (id == "mu") "/data/user/0/mu.koltar/files/maps/mu.pmtiles" else null }))
        assertEquals("pmtiles://file:///data/user/0/mu.koltar/files/maps/mu.pmtiles", muOnPhone.sourceUrl("mu"))
        assertEquals("pmtiles://https://tiles.example.mu/packs/rod.pmtiles", muOnPhone.sourceUrl("rod"))
    }

    @Test
    fun `glyphs come from the routing gateway and the sprite stays bundled`() {
        val prepared = prepare()
        assertEquals("https://routing.example.mu/fonts/{fontstack}/{range}.pbf", prepared["glyphs"]!!.jsonPrimitive.content)
        assertEquals("asset://map/sprite/mu", prepared["sprite"]!!.jsonPrimitive.content)
    }

    @Test
    fun `label layers take the expression for the app language`() {
        val french = prepare(language = AppLanguage.FR)
        val roads = french.layer("label-roads-mu")["layout"]!!.jsonObject
        assertEquals("""["coalesce",["get","name:fr"],["get","name"]]""", roads["text-field"].toString())
        assertEquals("12", roads["text-size"].toString())
        val places = french.layer("label-places-rod")["layout"]!!.jsonObject
        assertEquals("""["coalesce",["get","name:fr"],["get","name"]]""", places["text-field"].toString())
        assertEquals("fr", french["metadata"]!!.jsonObject["mu:label-language"]!!.jsonPrimitive.content)

        // Layers that are not listed, such as road shields, keep their own text.
        assertEquals("""["get","ref"]""", french.layer("shields-mu")["layout"]!!.jsonObject["text-field"].toString())

        val english = prepare(language = AppLanguage.EN)
        assertEquals(
            """["coalesce",["get","name:en"],["get","name"]]""",
            english.layer("label-roads-mu")["layout"]!!.jsonObject["text-field"].toString(),
        )
    }
}
