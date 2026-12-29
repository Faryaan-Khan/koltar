package mu.koltar.data

import kotlin.math.abs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import mu.koltar.model.LatLng
import mu.koltar.model.PlaceItem

/** Where recent places are kept between app starts. The Android version uses SharedPreferences. */
interface RecentPlacesStore {
    fun read(): String?
    fun write(value: String)
}

/** Rules for the recent places list: newest first, no repeats, at most [limit] entries. */
object RecentPlacesRules {
    const val DEFAULT_LIMIT = 8

    /** About 50 m at Mauritian latitudes: two results this close with the same name are one place. */
    private const val SAME_PLACE_DEGREES = 0.0005

    fun samePlace(a: PlaceItem, b: PlaceItem): Boolean =
        a.name.equals(b.name, ignoreCase = true) &&
            abs(a.position.lat - b.position.lat) < SAME_PLACE_DEGREES &&
            abs(a.position.lng - b.position.lng) < SAME_PLACE_DEGREES

    fun add(list: List<PlaceItem>, place: PlaceItem, limit: Int = DEFAULT_LIMIT): List<PlaceItem> =
        (listOf(place) + list.filterNot { samePlace(it, place) }).take(limit)

    fun remove(list: List<PlaceItem>, place: PlaceItem): List<PlaceItem> =
        list.filterNot { samePlace(it, place) }
}

/** JSON form of the list: `[{"name":..,"detail":..,"lat":..,"lng":..}]`. Bad entries are skipped. */
object RecentPlacesCodec {
    private val json = Json { ignoreUnknownKeys = true }

    fun encode(places: List<PlaceItem>): String =
        buildJsonArray {
            for (p in places) {
                add(buildJsonObject {
                    put("name", p.name)
                    put("detail", p.detail)
                    put("lat", p.position.lat)
                    put("lng", p.position.lng)
                })
            }
        }.toString()

    fun decode(text: String?): List<PlaceItem> {
        if (text.isNullOrBlank()) return emptyList()
        val array = runCatching { json.parseToJsonElement(text) as? JsonArray }.getOrNull() ?: return emptyList()
        return array.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val name = obj["name"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val detail = obj["detail"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val lat = obj["lat"]?.jsonPrimitive?.doubleOrNull ?: return@mapNotNull null
            val lng = obj["lng"]?.jsonPrimitive?.doubleOrNull ?: return@mapNotNull null
            if (lat !in -90.0..90.0 || lng !in -180.0..180.0) return@mapNotNull null
            PlaceItem(name, detail, LatLng(lat, lng))
        }
    }
}

/** Recent places kept on this phone only. */
class RecentPlaces(private val store: RecentPlacesStore, private val limit: Int = RecentPlacesRules.DEFAULT_LIMIT) {
    private val _places = MutableStateFlow(RecentPlacesCodec.decode(store.read()))
    val places: StateFlow<List<PlaceItem>> = _places.asStateFlow()

    fun add(place: PlaceItem) = update(RecentPlacesRules.add(_places.value, place, limit))

    fun remove(place: PlaceItem) = update(RecentPlacesRules.remove(_places.value, place))

    fun clear() = update(emptyList())

    private fun update(list: List<PlaceItem>) {
        _places.value = list
        store.write(RecentPlacesCodec.encode(list))
    }
}
