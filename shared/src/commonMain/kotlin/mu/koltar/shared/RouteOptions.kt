package mu.koltar.shared

import kotlin.math.round
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import mu.koltar.shared.geo.GeoPoint
import mu.koltar.shared.i18n.AppLanguage

/** Valhalla costing models the app offers. [wireId] is Valhalla's own name for the model. */
enum class Costing(val wireId: String) {
    AUTO("auto"),
    MOTORCYCLE("motorcycle");

    companion object {
        /** For a saved setting; anything unknown falls back to [AUTO]. */
        fun fromWireId(id: String?): Costing = entries.firstOrNull { it.wireId == id } ?: AUTO
    }
}

/** Valhalla narrative language for the app language. */
val AppLanguage.valhallaLanguage: String
    get() = when (this) {
        AppLanguage.EN -> "en-US"
        AppLanguage.FR -> "fr-FR"
    }

/**
 * Extra fields for the Valhalla `/route` request that Ferrostar's Valhalla adapter sends. The
 * adapter adds `locations`, `costing`, `format: "osrm"` and the banner and voice instruction
 * flags itself; these options are merged next to them:
 * ```
 * {"costing_options":{"auto":{}},
 *  "directions_options":{"language":"fr-FR","units":"kilometers"},
 *  "alternates":2,
 *  "exclude_polygons":[[[lng,lat],[lng,lat],...,[lng,lat]], ...]}
 * ```
 * `exclude_polygons` holds closed exterior rings, at most [MAX_EXCLUDE_POLYGONS], and is left
 * out when nothing is closed.
 */
object RouteOptions {
    const val UNITS = "kilometers"
    const val ALTERNATES = 2
    const val MAX_EXCLUDE_POLYGONS = 50

    fun valhallaOptionsJson(language: AppLanguage, costing: Costing, closures: List<ClosureArea>): String =
        valhallaOptions(language, costing, closures).toString()

    /** The profile name Ferrostar's Valhalla adapter takes: `auto` or `motorcycle`. */
    fun costingName(costing: Costing): String = costing.wireId

    internal fun valhallaOptions(language: AppLanguage, costing: Costing, closures: List<ClosureArea>): JsonObject =
        buildJsonObject {
            putJsonObject("costing_options") { putJsonObject(costing.wireId) {} }
            putJsonObject("directions_options") {
                put("language", language.valhallaLanguage)
                put("units", UNITS)
            }
            put("alternates", ALTERNATES)
            val polygons = excludePolygons(closures)
            if (polygons.isNotEmpty()) put("exclude_polygons", polygons)
        }

    internal fun excludePolygons(closures: List<ClosureArea>): JsonArray = buildJsonArray {
        closures.asSequence()
            .filter { it.ring.size >= 3 }
            .take(MAX_EXCLUDE_POLYGONS)
            .forEach { add(ring(it.ring)) }
    }

    private fun ring(points: List<GeoPoint>): JsonArray {
        val closed = if (points.first() != points.last()) points + points.first() else points
        return buildJsonArray {
            for (p in closed) {
                add(buildJsonArray {
                    add(JsonPrimitive(round6(p.lon)))
                    add(JsonPrimitive(round6(p.lat)))
                })
            }
        }
    }

    /** Six decimals is about 0.1 m, plenty for a road and keeps the request small. */
    private fun round6(v: Double): Double = round(v * 1_000_000.0) / 1_000_000.0
}
