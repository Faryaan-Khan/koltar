package mu.koltar.map

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mu.koltar.shared.i18n.AppLanguage

class MapStyleTest {
    // A cut-down style in the shape of the bundled day.json and night.json: one vector source, base.
    private val style = """
        {
          "version": 8,
          "name": "Mauritius basemap (day)",
          "sprite": "asset://map/sprite/mu",
          "glyphs": "https://fonts.example.org/{fontstack}/{range}.pbf",
          "metadata": {
            "mu:theme": "day",
            "mu:label-language": "en",
            "mu:label-layers": ["label-roads", "label-places"],
            "mu:text-field": {
              "en": ["coalesce", ["get", "name:en"], ["get", "name"]],
              "fr": ["coalesce", ["get", "name:fr"], ["get", "name"]]
            }
          },
          "sources": {
            "base": {"type": "vector", "url": "pmtiles://asset://map/mauritius.pmtiles", "attribution": "OSM"},
            "terrain": {"type": "raster-dem", "url": "https://dem.example.org/tiles.json"}
          },
          "layers": [
            {"id": "background", "type": "background"},
            {"id": "earth", "type": "fill", "source": "base", "source-layer": "earth"},
            {"id": "roads", "type": "line", "source": "base", "source-layer": "roads"},
            {"id": "hillshade", "type": "hillshade", "source": "terrain"},
            {"id": "label-roads", "type": "symbol", "source": "base", "source-layer": "roads",
             "layout": {"text-field": ["get", "name"], "text-size": 12}},
            {"id": "road-shields", "type": "symbol", "source": "base", "source-layer": "roads",
             "layout": {"text-field": ["get", "ref"]}},
            {"id": "label-places", "type": "symbol", "source": "base", "source-layer": "places"}
          ]
        }
    """.trimIndent()

    private val remoteOnly = MapSources(
        localPack = { null },
        tilesBaseUrl = "https://tiles.example.mu/packs/",
        routingUrl = "https://routing.example.mu/",
    )

    private fun prepare(sources: MapSources = remoteOnly, language: AppLanguage = AppLanguage.EN, json: String = style): JsonObject =
        Json.parseToJsonElement(MapStyle.prepare(json, sources, language)).jsonObject

    private fun JsonObject.sourceUrl(id: String) = this["sources"]!!.jsonObject[id]!!.jsonObject["url"]!!.jsonPrimitive.content

    private fun JsonObject.layers() = this["layers"]!!.jsonArray.map { it.jsonObject }

    private fun JsonObject.layerIds() = layers().map { it["id"]!!.jsonPrimitive.content }

    private fun JsonObject.layer(id: String) = layers().single { it["id"]!!.jsonPrimitive.content == id }

    private fun JsonObject.textField(id: String) = layer(id)["layout"]!!.jsonObject["text-field"].toString()

    @Test
    fun `the packs stream from the tile server under their manifest file names until downloaded`() {
        val remote = prepare()
        assertEquals("pmtiles://https://tiles.example.mu/packs/mauritius.pmtiles", remote.sourceUrl("base"))
        assertEquals("pmtiles://https://tiles.example.mu/packs/rodrigues.pmtiles", remote.sourceUrl("base_rod"))
        assertEquals("https://dem.example.org/tiles.json", remote.sourceUrl("terrain"))
        // The Rodrigues source is a copy of base apart from its address.
        assertEquals("OSM", remote["sources"]!!.jsonObject["base_rod"]!!.jsonObject["attribution"]!!.jsonPrimitive.content)

        val onPhone = MapSources(
            localPack = { pack -> if (pack.id == "mu") "/data/user/0/mu.koltar/files/maps/${pack.fileName}" else null },
            tilesBaseUrl = remoteOnly.tilesBaseUrl,
            routingUrl = remoteOnly.routingUrl,
        )
        val muOnPhone = prepare(onPhone)
        assertEquals("pmtiles://file:///data/user/0/mu.koltar/files/maps/mauritius.pmtiles", muOnPhone.sourceUrl("base"))
        assertEquals("pmtiles://https://tiles.example.mu/packs/rodrigues.pmtiles", muOnPhone.sourceUrl("base_rod"))
    }

    @Test
    fun `file names come from the manifest, never from the source id`() {
        val manifest = remoteOnly.copy(packs = listOf(TilePack("mu", "mauritius-2027-01.pmtiles"), TilePack("rod", "rodrigues-2027-01.pmtiles")))
        val prepared = prepare(manifest)
        assertEquals("pmtiles://https://tiles.example.mu/packs/mauritius-2027-01.pmtiles", prepared.sourceUrl("base"))
        assertEquals("pmtiles://https://tiles.example.mu/packs/rodrigues-2027-01.pmtiles", prepared.sourceUrl("base_rod"))

        // A manifest without Rodrigues keeps the default file name for it.
        val muOnly = prepare(remoteOnly.copy(packs = listOf(TilePack("mu", "mu-new.pmtiles"))))
        assertEquals("pmtiles://https://tiles.example.mu/packs/rodrigues.pmtiles", muOnly.sourceUrl("base_rod"))
    }

    @Test
    fun `every base layer has a Rodrigues copy straight after it`() {
        val prepared = prepare()
        assertEquals(
            listOf(
                "background", "earth", "earth-rod", "roads", "roads-rod", "hillshade",
                "label-roads", "label-roads-rod", "road-shields", "road-shields-rod", "label-places", "label-places-rod",
            ),
            prepared.layerIds(),
        )
        val copy = prepared.layer("roads-rod")
        assertEquals("base_rod", copy["source"]!!.jsonPrimitive.content)
        assertEquals("roads", copy["source-layer"]!!.jsonPrimitive.content)
        assertEquals("line", copy["type"]!!.jsonPrimitive.content)
        assertEquals("terrain", prepared.layer("hillshade")["source"]!!.jsonPrimitive.content)
    }

    @Test
    fun `preparing a prepared style changes nothing`() {
        val once = MapStyle.prepare(style, remoteOnly, AppLanguage.FR)
        val twice = MapStyle.prepare(once, remoteOnly, AppLanguage.FR)
        assertEquals(Json.parseToJsonElement(once), Json.parseToJsonElement(twice))
    }

    @Test
    fun `glyphs come from the routing gateway and the sprite stays bundled`() {
        val prepared = prepare()
        assertEquals("https://routing.example.mu/fonts/{fontstack}/{range}.pbf", prepared["glyphs"]!!.jsonPrimitive.content)
        assertEquals("asset://map/sprite/mu", prepared["sprite"]!!.jsonPrimitive.content)
    }

    @Test
    fun `label layers and their Rodrigues copies take the expression for the app language`() {
        val french = prepare(language = AppLanguage.FR)
        val frenchName = """["coalesce",["get","name:fr"],["get","name"]]"""
        for (id in listOf("label-roads", "label-roads-rod", "label-places", "label-places-rod")) {
            assertEquals(frenchName, french.textField(id), id)
        }
        assertEquals("12", french.layer("label-roads-rod")["layout"]!!.jsonObject["text-size"].toString())
        assertEquals("fr", french["metadata"]!!.jsonObject["mu:label-language"]!!.jsonPrimitive.content)

        // Layers that are not listed, such as road shields, keep their own text on both islands.
        assertEquals("""["get","ref"]""", french.textField("road-shields"))
        assertEquals("""["get","ref"]""", french.textField("road-shields-rod"))

        val english = prepare(language = AppLanguage.EN)
        assertEquals("""["coalesce",["get","name:en"],["get","name"]]""", english.textField("label-places-rod"))

        // The busy-map check sees the copies as labels too.
        assertEquals(
            setOf("label-roads", "label-places", "label-roads-rod", "label-places-rod"),
            MapStyle.labelLayerIds(MapStyle.prepare(style, remoteOnly, AppLanguage.EN)),
        )
    }

    @Test
    fun `the route goes under the layer the style names, else under the first label`() {
        val named = style.replace("\"mu:theme\": \"day\",", "\"mu:theme\": \"day\", \"mu:insert-route-before\": \"label-places\",")
        assertEquals(RoutePlacement.Below("label-places"), MapStyle.routePlacement(MapStyle.prepare(named, remoteOnly, AppLanguage.EN)))

        assertEquals(RoutePlacement.Below("label-roads"), MapStyle.routePlacement(MapStyle.prepare(style, remoteOnly, AppLanguage.EN)))

        // A named layer that the style does not have is ignored.
        val missing = style.replace("\"mu:theme\": \"day\",", "\"mu:theme\": \"day\", \"mu:insert-route-before\": \"no-such-layer\",")
        assertEquals(RoutePlacement.Below("label-roads"), MapStyle.routePlacement(missing))

        // Without labels in the metadata, the route goes over the last road line.
        val unlisted = MapStyle.prepare(style.replace("\"mu:label-layers\": [\"label-roads\", \"label-places\"],", ""), remoteOnly, AppLanguage.EN)
        assertEquals(RoutePlacement.Above("roads-rod"), MapStyle.routePlacement(unlisted))

        assertEquals(RoutePlacement.Top, MapStyle.routePlacement("""{"layers": [{"id": "background", "type": "background"}]}"""))
        assertEquals(RoutePlacement.Top, MapStyle.routePlacement("not json"))
    }

    @Test
    fun `the bundled draft styles prepare for both islands`() {
        for (name in listOf("day.json", "night.json")) {
            val file = File("../routing/tiles/style-draft/$name")
            if (!file.isFile) continue
            val raw = Json.parseToJsonElement(file.readText()).jsonObject
            val prepared = prepare(json = file.readText())
            val baseLayers = raw.layers().filter { it["source"]?.jsonPrimitive?.content == "base" }.map { it["id"]!!.jsonPrimitive.content }
            val ids = prepared.layerIds()
            assertTrue(baseLayers.isNotEmpty(), name)
            for (id in baseLayers) {
                assertEquals(ids.indexOf(id) + 1, ids.indexOf("$id-rod"), "$name: $id-rod follows $id")
            }
            assertEquals(raw.layers().size + baseLayers.size, ids.size, name)
            assertFalse(prepared.sourceUrl("base").contains("asset://"), name)
            assertTrue(prepared.sourceUrl("base_rod").endsWith("/rodrigues.pmtiles"), name)
            val placement = MapStyle.routePlacement(prepared.toString())
            assertTrue(placement is RoutePlacement.Below, "$name: $placement")
        }
    }
}
