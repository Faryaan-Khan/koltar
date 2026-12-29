package mu.koltar.shared.search

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mu.koltar.shared.geo.GeoPoint
import mu.koltar.shared.i18n.AppLanguage

/** A search result ready to show in the list. */
data class Place(val name: String, val detail: String, val position: GeoPoint)

/** Builds Photon queries and reads Photon's GeoJSON answers. */
object Photon {
    private val json = Json { ignoreUnknownKeys = true }

    /** Path and query for `GET {base}/api`, biased to [near] when known. */
    fun queryPath(text: String, lang: AppLanguage, near: GeoPoint?, limit: Int = 8): String {
        val q = formEncode(text.trim())
        val bias = near?.let { "&lat=${it.lat}&lon=${it.lon}" } ?: ""
        return "/api?q=$q&lang=${lang.tag}&limit=$limit$bias"
    }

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

    fun parse(body: String): List<Place> {
        val root = json.parseToJsonElement(body).jsonObject
        val features = root["features"] as? JsonArray ?: return emptyList()
        return features.mapNotNull { f ->
            val obj = f.jsonObject
            val coords = obj["geometry"]?.jsonObject?.get("coordinates")?.jsonArray ?: return@mapNotNull null
            val lon = coords.getOrNull(0)?.jsonPrimitive?.doubleOrNull ?: return@mapNotNull null
            val lat = coords.getOrNull(1)?.jsonPrimitive?.doubleOrNull ?: return@mapNotNull null
            val props = obj["properties"] as? JsonObject ?: JsonObject(emptyMap())
            fun p(k: String) = props[k]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            val street = listOfNotNull(p("housenumber"), p("street")).joinToString(" ").ifBlank { null }
            val name = p("name") ?: street ?: return@mapNotNull null
            val detail = listOfNotNull(
                street.takeIf { it != name },
                p("district") ?: p("locality"),
                p("city"),
            ).distinct().joinToString(", ")
            runCatching { Place(name, detail, GeoPoint(lat, lon)) }.getOrNull()
        }
    }
}
