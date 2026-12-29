package mu.koltar.shared.geo

import kotlinx.serialization.Serializable

/** A WGS84 position in decimal degrees. */
@Serializable
data class GeoPoint(val lat: Double, val lon: Double) {
    init {
        require(lat in -90.0..90.0) { "lat out of range: $lat" }
        require(lon in -180.0..180.0) { "lon out of range: $lon" }
    }
}

/** An axis-aligned box in degrees, used for map viewports and API queries. */
@Serializable
data class BoundingBox(val minLon: Double, val minLat: Double, val maxLon: Double, val maxLat: Double) {
    init {
        require(minLat <= maxLat && minLon <= maxLon) { "empty box" }
    }

    operator fun contains(p: GeoPoint): Boolean =
        p.lat in minLat..maxLat && p.lon in minLon..maxLon

    /** Query string form used by the reports API: `minLon,minLat,maxLon,maxLat`. */
    fun toQuery(): String = "$minLon,$minLat,$maxLon,$maxLat"
}
