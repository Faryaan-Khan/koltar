package mu.koltar.shared.geo

import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** Small-area geometry helpers. Distances are in metres. */
object Geo {
    const val EARTH_RADIUS_M = 6_371_008.8

    fun distance(a: GeoPoint, b: GeoPoint): Double {
        val dLat = rad(b.lat - a.lat)
        val dLon = rad(b.lon - a.lon)
        val h = sin(dLat / 2) * sin(dLat / 2) +
            cos(rad(a.lat)) * cos(rad(b.lat)) * sin(dLon / 2) * sin(dLon / 2)
        return 2 * EARTH_RADIUS_M * atan2(sqrt(h), sqrt(1 - h))
    }

    /** Initial bearing from [a] to [b], degrees clockwise from north in 0..360. */
    fun bearing(a: GeoPoint, b: GeoPoint): Double {
        val la1 = rad(a.lat)
        val la2 = rad(b.lat)
        val dLon = rad(b.lon - a.lon)
        val y = sin(dLon) * cos(la2)
        val x = cos(la1) * sin(la2) - sin(la1) * cos(la2) * cos(dLon)
        return (atan2(y, x) * 180.0 / PI + 360.0) % 360.0
    }

    /**
     * Where [p] falls on [line]: the distance from the start of the line to the closest point,
     * and how far [p] is from the line. Uses a local flat projection, which is accurate to well
     * under a metre over the few kilometres the app looks ahead.
     */
    fun project(p: GeoPoint, line: List<GeoPoint>): LineProjection? {
        if (line.size < 2) return null
        var best: LineProjection? = null
        var walked = 0.0
        for (i in 0 until line.size - 1) {
            val a = line[i]
            val b = line[i + 1]
            val segLen = distance(a, b)
            val t = if (segLen == 0.0) 0.0 else segmentFraction(p, a, b)
            val closest = GeoPoint(a.lat + (b.lat - a.lat) * t, a.lon + (b.lon - a.lon) * t)
            val off = distance(p, closest)
            if (best == null || off < best.offsetMetres) {
                best = LineProjection(alongMetres = walked + segLen * t, offsetMetres = off, segmentIndex = i)
            }
            walked += segLen
        }
        return best
    }

    fun length(line: List<GeoPoint>): Double =
        line.zipWithNext().sumOf { (a, b) -> distance(a, b) }

    private fun rad(deg: Double): Double = deg * PI / 180.0

    private fun segmentFraction(p: GeoPoint, a: GeoPoint, b: GeoPoint): Double {
        val k = cos(rad((a.lat + b.lat) / 2))
        val ax = a.lon * k
        val bx = b.lon * k
        val px = p.lon * k
        val dx = bx - ax
        val dy = b.lat - a.lat
        val len2 = dx * dx + dy * dy
        if (len2 == 0.0) return 0.0
        return (((px - ax) * dx + (p.lat - a.lat) * dy) / len2).coerceIn(0.0, 1.0)
    }
}

data class LineProjection(val alongMetres: Double, val offsetMetres: Double, val segmentIndex: Int)
