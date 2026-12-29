package mu.koltar.shared

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive

/**
 * Why the routing gateway could not give a route. The gateway passes Valhalla's error body
 * through (OSRM-shaped when `format` is `osrm`) and adds `reason` when it knows more.
 */
sealed class RouteError(val stringKey: String) {
    /** Start and end are on different islands (Mauritius and Rodrigues have no road link). */
    data object DifferentIslands : RouteError("route.no_road_link")

    /** Every way there crosses a closed or flooded road. */
    data class BlockedByClosure(val closureIds: List<String>) : RouteError("route.blocked_by_closure")

    /** A point lies outside Mauritius and Rodrigues. */
    data object OutsideCoverage : RouteError("route.outside_coverage")

    /** Any other failure, including a body that could not be read. */
    data class Other(val errorCode: Int?) : RouteError("route.failed")

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        /** Reads a route error body. Returns null when the body is not an error. */
        fun parse(body: String): RouteError? {
            val obj = runCatching { json.parseToJsonElement(body) as? JsonObject }.getOrNull()
                ?: return Other(null)
            val code = obj["error_code"]?.jsonPrimitive?.intOrNull
            val reason = obj["reason"]?.jsonPrimitive?.contentOrNull
            if (code == null && reason == null && obj["code"]?.jsonPrimitive?.contentOrNull in setOf(null, "Ok")) {
                return null
            }
            return when (reason) {
                "different_islands" -> DifferentIslands
                "outside_coverage" -> OutsideCoverage
                "blocked_by_closure" -> BlockedByClosure(
                    runCatching { obj["closure_ids"]!!.jsonArray.map { it.jsonPrimitive.content } }.getOrDefault(emptyList()),
                )
                else -> Other(code)
            }
        }
    }
}
