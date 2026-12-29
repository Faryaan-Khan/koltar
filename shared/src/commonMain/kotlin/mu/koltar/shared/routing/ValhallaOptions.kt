package mu.koltar.shared.routing

import kotlin.math.round
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import mu.koltar.shared.geo.GeoPoint
import mu.koltar.shared.i18n.AppLanguage

/** Valhalla costing models the app offers. [wireId] is Valhalla's own name for the model. */
enum class Costing(val wireId: String) {
    AUTO("auto"),
    MOTORCYCLE("motorcycle"),
    BUS("bus");

    companion object {
        fun fromWireId(id: String?): Costing = entries.firstOrNull { it.wireId == id } ?: AUTO
    }
}

/** Valhalla narrative language tag for the app language. */
val AppLanguage.valhallaLanguage: String
    get() = when (this) {
        AppLanguage.EN -> "en-US"
        AppLanguage.FR -> "fr-FR"
    }

/**
 * Builds the options object merged into the Valhalla `/route` request body next to the
 * waypoints (`locations`) that the navigation SDK adds itself.
 *
 * Shape, following the Valhalla route API reference:
 * ```
 * {"costing":"auto","language":"fr-FR","units":"kilometers",
 *  "exclude_polygons":[[[lon,lat],[lon,lat],...,[lon,lat]], ...]}
 * ```
 * `exclude_polygons` holds exterior rings only, each point as `[lon, lat]`, and is left out
 * when there is nothing to avoid.
 */
object ValhallaOptions {
    const val UNITS = "kilometers"

    fun build(
        language: AppLanguage,
        costing: Costing = Costing.AUTO,
        avoid: List<AvoidArea> = emptyList(),
    ): JsonObject = buildJsonObject {
        put("costing", costing.wireId)
        put("language", language.valhallaLanguage)
        put("units", UNITS)
        if (avoid.isNotEmpty()) put("exclude_polygons", excludePolygons(avoid))
    }

    fun excludePolygons(avoid: List<AvoidArea>): JsonArray = buildJsonArray {
        for (area in avoid) add(ring(area.ring))
    }

    private fun ring(points: List<GeoPoint>): JsonArray = buildJsonArray {
        for (p in points) {
            add(buildJsonArray {
                add(JsonPrimitive(round6(p.lon)))
                add(JsonPrimitive(round6(p.lat)))
            })
        }
    }

    /** Six decimals is about 0.1 m, plenty for a road and keeps the request small. */
    private fun round6(v: Double): Double = round(v * 1_000_000.0) / 1_000_000.0
}
