package mu.koltar.model

/** A WGS84 position in decimal degrees, kept free of map and navigation library types. */
data class LatLng(val lat: Double, val lng: Double)

/** A place the driver can pick: a search result or a recent place. */
data class PlaceItem(val name: String, val detail: String, val position: LatLng)

/** The two islands with roads. They have no road link between them. */
enum class Island { MAURITIUS, RODRIGUES }

/** What the route preview shows for one route; [index] points back to the routing result. */
data class RouteChoice(
    val index: Int,
    val geometry: List<LatLng>,
    val distanceMetres: Double,
    val durationSeconds: Double,
    val mainRoad: String?,
)

/** A reported closure or flooded stretch, as one closed outer ring, drawn on the map. */
data class ClosureZone(val id: String, val ring: List<LatLng>)
