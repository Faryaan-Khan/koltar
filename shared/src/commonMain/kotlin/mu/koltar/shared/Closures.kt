package mu.koltar.shared

import kotlin.coroutines.cancellation.CancellationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import mu.koltar.shared.api.ApiClient
import mu.koltar.shared.geo.GeoPoint

/**
 * An area routing must avoid: a published closure, an impassable flood or an admin closure.
 * [ring] is the polygon's exterior ring, closed (the first point is repeated at the end).
 */
data class ClosureArea(val id: String, val ring: List<GeoPoint>)

class ClosuresService internal constructor(private val api: ApiClient) {

    /**
     * `GET /v1/closures.geojson`, worst first as the server orders them. Features that are not
     * usable polygons are skipped.
     */
    @Throws(KoltarException::class, CancellationException::class)
    suspend fun fetch(): List<ClosureArea> {
        val body = api.get("/v1/closures.geojson")
        return api.decode(body, ::parseClosures)
    }
}

/** Reads a GeoJSON FeatureCollection of Polygons (and MultiPolygons, one area per part). */
internal fun parseClosures(root: JsonElement): List<ClosureArea> {
    val features = (root as? JsonObject)?.get("features") as? JsonArray
        ?: throw IllegalArgumentException("missing features")
    val areas = mutableListOf<ClosureArea>()
    features.forEachIndexed { index, f ->
        val obj = f as? JsonObject ?: return@forEachIndexed
        val props = obj["properties"] as? JsonObject
        val id = (props?.get("id") as? JsonPrimitive)?.contentOrNull
            ?: (obj["id"] as? JsonPrimitive)?.contentOrNull
            ?: "closure-$index"
        val geometry = obj["geometry"] as? JsonObject ?: return@forEachIndexed
        val coords = geometry["coordinates"] as? JsonArray ?: return@forEachIndexed
        val polygons = when ((geometry["type"] as? JsonPrimitive)?.contentOrNull) {
            "Polygon" -> listOf(coords)
            "MultiPolygon" -> coords.mapNotNull { it as? JsonArray }
            else -> emptyList()
        }
        polygons.forEachIndexed { part, polygon ->
            val ring = (polygon.firstOrNull() as? JsonArray)?.let(::readRing) ?: return@forEachIndexed
            areas += ClosureArea(if (polygons.size > 1) "$id#$part" else id, ring)
        }
    }
    return areas
}

/** A closed ring of at least three distinct corners, or null. */
private fun readRing(raw: JsonArray): List<GeoPoint>? {
    val points = raw.map { p ->
        val pair = p as? JsonArray ?: return null
        val lng = (pair.getOrNull(0) as? JsonPrimitive)?.doubleOrNull ?: return null
        val lat = (pair.getOrNull(1) as? JsonPrimitive)?.doubleOrNull ?: return null
        runCatching { GeoPoint(lat, lng) }.getOrNull() ?: return null
    }
    val closed = if (points.isNotEmpty() && points.first() != points.last()) points + points.first() else points
    return closed.takeIf { it.dropLast(1).distinct().size >= 3 }
}
