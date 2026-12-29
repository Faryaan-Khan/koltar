package mu.koltar.shared.geo

import kotlin.math.floor

/**
 * Encoded polylines with six decimal places, the format Valhalla returns route shapes in and
 * `POST /v1/reports/along-route` accepts. Latitude comes first in each pair.
 */
object Polyline6 {
    private const val FACTOR = 1_000_000.0

    fun encode(points: List<GeoPoint>): String = buildString {
        var prevLat = 0L
        var prevLon = 0L
        for (p in points) {
            val lat = scaled(p.lat)
            val lon = scaled(p.lon)
            put(lat - prevLat)
            put(lon - prevLon)
            prevLat = lat
            prevLon = lon
        }
    }

    /** Throws [IllegalArgumentException] for a truncated string or a character outside the format. */
    fun decode(encoded: String): List<GeoPoint> {
        val points = mutableListOf<GeoPoint>()
        var i = 0
        var lat = 0L
        var lon = 0L
        fun next(): Long {
            var result = 0L
            var shift = 0
            var b: Int
            do {
                require(i < encoded.length) { "truncated polyline" }
                b = encoded[i++].code - 63
                require(b in 0..63) { "invalid polyline character at ${i - 1}" }
                result = result or ((b and 0x1F).toLong() shl shift)
                shift += 5
                require(shift < 64) { "polyline value too long" }
            } while (b >= 0x20)
            return if (result and 1L == 1L) (result shr 1).inv() else result shr 1
        }
        while (i < encoded.length) {
            lat += next()
            lon += next()
            points += GeoPoint(lat / FACTOR, lon / FACTOR)
        }
        return points
    }

    /** Rounds half away from zero, like the common reference encoders. */
    private fun scaled(v: Double): Long {
        val x = v * FACTOR
        return if (x >= 0) floor(x + 0.5).toLong() else -floor(-x + 0.5).toLong()
    }

    private fun StringBuilder.put(delta: Long) {
        var v = if (delta < 0) (delta shl 1).inv() else delta shl 1
        while (v >= 0x20) {
            append(((0x20L or (v and 0x1F)) + 63).toInt().toChar())
            v = v shr 5
        }
        append((v + 63).toInt().toChar())
    }
}
