package mu.koltar.shared.geo

/** Areas the app covers. Rodrigues has no road link to the main island, so it is a separate pack. */
enum class Region(val bounds: BoundingBox) {
    MAURITIUS(BoundingBox(minLon = 57.28, minLat = -20.54, maxLon = 57.82, maxLat = -19.96)),
    RODRIGUES(BoundingBox(minLon = 63.30, minLat = -19.80, maxLon = 63.52, maxLat = -19.63));

    companion object {
        fun of(p: GeoPoint): Region? = entries.firstOrNull { p in it.bounds }

        /** Centre of Port Louis, the default camera position before a location fix. */
        val DEFAULT_CENTRE = GeoPoint(lat = -20.1609, lon = 57.5012)
    }
}
