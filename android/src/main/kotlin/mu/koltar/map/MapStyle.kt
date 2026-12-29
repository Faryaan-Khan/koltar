package mu.koltar.map

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import mu.koltar.config.Endpoints

/** Map colours from the design brief, per appearance. */
data class MapPalette(
    val land: String,
    val water: String,
    val green: String,
    val minorRoad: String,
    val majorRoad: String,
    val roadCasing: String,
    val building: String,
    val label: String,
    val labelHalo: String,
) {
    companion object {
        val Light = MapPalette(
            land = "#EEF1F2",
            water = "#BFDDE4",
            green = "#D6E9D2",
            minorRoad = "#FFFFFF",
            majorRoad = "#FFFFFF",
            roadCasing = "#E6E9EC",
            building = "#E6E9EC",
            label = "#1B1E22",
            labelHalo = "#FFFFFF",
        )
        val Dark = MapPalette(
            land = "#14171A",
            water = "#0F2A33",
            green = "#17261A",
            minorRoad = "#23282D",
            majorRoad = "#30363C",
            roadCasing = "#14171A",
            building = "#1E2226",
            label = "#E6E9EC",
            labelHalo = "#14171A",
        )
    }
}

/**
 * Starter MapLibre style over the Protomaps v4 layer schema (earth, water, landuse, roads,
 * buildings, places). The vector source is named `base` as the tiles contract requires, and its
 * URL is the PMTiles archive. Labels are added only when a glyph server is configured.
 */
object MapStyle {
    const val SOURCE_ID = "base"
    const val ATTRIBUTION = "© OpenStreetMap contributors"

    /** [nameField] is `name:fr` or `name:en`; the label falls back to plain `name`. */
    fun build(tilesUrl: String, palette: MapPalette, nameField: String, glyphsUrl: String = ""): String =
        buildJsonObject {
            put("version", 8)
            put("name", "Koltar")
            if (glyphsUrl.isNotBlank()) put("glyphs", glyphsUrl)
            putJsonObject("sources") {
                putJsonObject(SOURCE_ID) {
                    put("type", "vector")
                    put("url", Endpoints.pmtilesUrl(tilesUrl))
                    put("attribution", ATTRIBUTION)
                }
            }
            put("layers", layers(palette, nameField, withLabels = glyphsUrl.isNotBlank()))
        }.toString()

    private fun layers(p: MapPalette, nameField: String, withLabels: Boolean): JsonArray = buildJsonArray {
        add(buildJsonObject {
            put("id", "background")
            put("type", "background")
            putJsonObject("paint") { put("background-color", p.water) }
        })
        add(fill("earth", "earth", p.land))
        add(fill("landuse-green", "landuse", p.green, kindIn("park", "forest", "wood", "nature_reserve", "golf_course", "grass")))
        add(fill("water", "water", p.water))
        add(fill("buildings", "buildings", p.building, minZoom = 15))
        add(line("roads-minor-casing", p.roadCasing, kindIn("minor_road", "other"), width = 6.0, minZoom = 13))
        add(line("roads-minor", p.minorRoad, kindIn("minor_road", "other"), width = 4.0, minZoom = 13))
        add(line("roads-major-casing", p.roadCasing, kindIn("major_road", "highway"), width = 9.0))
        add(line("roads-major", p.majorRoad, kindIn("major_road", "highway"), width = 6.0))
        if (withLabels) {
            add(buildJsonObject {
                put("id", "places")
                put("type", "symbol")
                put("source", SOURCE_ID)
                put("source-layer", "places")
                putJsonObject("layout") {
                    put("text-field", coalesceName(nameField))
                    putJsonArray("text-font") { add(JsonPrimitive("Noto Sans Regular")) }
                    put("text-size", 13)
                }
                putJsonObject("paint") {
                    put("text-color", p.label)
                    put("text-halo-color", p.labelHalo)
                    put("text-halo-width", 1.5)
                }
            })
        }
    }

    private fun coalesceName(nameField: String): JsonElement = buildJsonArray {
        add(JsonPrimitive("coalesce"))
        add(get(nameField))
        add(get("name"))
    }

    private fun get(key: String): JsonElement = buildJsonArray {
        add(JsonPrimitive("get"))
        add(JsonPrimitive(key))
    }

    private fun kindIn(vararg kinds: String): JsonElement = buildJsonArray {
        add(JsonPrimitive("in"))
        add(get("kind"))
        add(buildJsonArray {
            add(JsonPrimitive("literal"))
            add(buildJsonArray { kinds.forEach { add(JsonPrimitive(it)) } })
        })
    }

    private fun fill(id: String, layer: String, color: String, filter: JsonElement? = null, minZoom: Int? = null): JsonObject =
        buildJsonObject {
            put("id", id)
            put("type", "fill")
            put("source", SOURCE_ID)
            put("source-layer", layer)
            if (minZoom != null) put("minzoom", minZoom)
            if (filter != null) put("filter", filter)
            putJsonObject("paint") { put("fill-color", color) }
        }

    private fun line(id: String, color: String, filter: JsonElement, width: Double, minZoom: Int? = null): JsonObject =
        buildJsonObject {
            put("id", id)
            put("type", "line")
            put("source", SOURCE_ID)
            put("source-layer", "roads")
            if (minZoom != null) put("minzoom", minZoom)
            put("filter", filter)
            putJsonObject("layout") {
                put("line-cap", "round")
                put("line-join", "round")
            }
            putJsonObject("paint") {
                put("line-color", color)
                put("line-width", width)
            }
        }
}
