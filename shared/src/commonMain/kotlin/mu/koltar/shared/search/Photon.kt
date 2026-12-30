package mu.koltar.shared.search

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import mu.koltar.shared.geo.GeoPoint
import mu.koltar.shared.i18n.AppLanguage

/** A search result ready to show in the list. */
data class Place(val name: String, val detail: String, val position: GeoPoint)

/** Builds Photon queries and reads Photon's GeoJSON answers. */
object Photon {
    const val LIMIT = 8

    /** Mauritius and Rodrigues, `minLon,minLat,maxLon,maxLat`. */
    const val BBOX = "56.5,-20.6,63.6,-19.6"

    /** Path and query for `GET {SEARCH_URL}/api`, biased to [near] when known. */
    fun queryPath(text: String, lang: AppLanguage, near: GeoPoint?, limit: Int = LIMIT): String {
        val q = formEncode(text.trim())
        val bias = near?.let { "&lat=${it.lat}&lon=${it.lon}" } ?: ""
        return "/api?q=$q&lang=${lang.tag}&limit=$limit&bbox=$BBOX$bias"
    }

    /** Path and query for `GET {SEARCH_URL}/reverse`. */
    fun reversePath(position: GeoPoint, lang: AppLanguage): String =
        "/reverse?lat=${position.lat}&lon=${position.lon}&lang=${lang.tag}"

    /** application/x-www-form-urlencoded, written out so the code also runs on iOS. */
    internal fun formEncode(s: String): String = buildString {
        for (b in s.encodeToByteArray()) {
            val c = b.toInt() and 0xFF
            when {
                c in 'a'.code..'z'.code || c in 'A'.code..'Z'.code || c in '0'.code..'9'.code ||
                    c == '-'.code || c == '_'.code || c == '.'.code || c == '*'.code -> append(c.toChar())
                c == ' '.code -> append('+')
                else -> append('%').append(HEX[c shr 4]).append(HEX[c and 0xF])
            }
        }
    }

    private const val HEX = "0123456789ABCDEF"

    /** Features with a usable point and a name (or a street address). Throws [IllegalArgumentException] for a non-object. */
    fun parse(root: JsonElement): List<Place> {
        val obj = root as? JsonObject ?: throw IllegalArgumentException("expected a FeatureCollection")
        val features = obj["features"] as? JsonArray ?: return emptyList()
        return features.mapNotNull { f -> (f as? JsonObject)?.let(::readFeature) }
    }

    private fun readFeature(obj: JsonObject): Place? {
        val coords = (obj["geometry"] as? JsonObject)?.get("coordinates") as? JsonArray ?: return null
        val lon = (coords.getOrNull(0) as? JsonPrimitive)?.doubleOrNull ?: return null
        val lat = (coords.getOrNull(1) as? JsonPrimitive)?.doubleOrNull ?: return null
        val props = obj["properties"] as? JsonObject ?: JsonObject(emptyMap())
        fun p(k: String) = (props[k] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
        val street = listOfNotNull(p("housenumber"), p("street")).joinToString(" ").ifBlank { null }
        val name = p("name") ?: street ?: return null
        val detail = listOfNotNull(
            street.takeIf { it != name },
            p("district") ?: p("locality"),
            p("city"),
        ).distinct().joinToString(", ")
        return runCatching { Place(name, detail, GeoPoint(lat, lon)) }.getOrNull()
    }
}
