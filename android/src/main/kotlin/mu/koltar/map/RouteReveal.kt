package mu.koltar.map

import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.sqrt
import mu.koltar.model.LatLng

/**
 * The route drawing itself along the road (motion.md, reveal with masks). MapLibre Native has no
 * animatable line trim that maplibre-compose exposes, so the route's GeoJSON source is fed a
 * growing slice of the line instead: about 30 updates over the 500 ms reveal.
 */
object RouteReveal {
    const val STEPS = 30

    /** [fraction] rounded up to the next of [steps] steps, so the source updates about 30 times. */
    fun stepped(fraction: Float, steps: Int = STEPS): Float =
        if (fraction >= 1f) 1f else (ceil(fraction.coerceAtLeast(0f) * steps) / steps).coerceAtMost(1f)

    /** The first [fraction] of [line] by length, ending on an interpolated point. */
    fun slice(line: List<LatLng>, fraction: Float): List<LatLng> {
        if (line.size < 2 || fraction >= 1f) return line
        if (fraction <= 0f) return listOf(line.first())
        val lengths = DoubleArray(line.size - 1) { metres(line[it], line[it + 1]) }
        val target = lengths.sum() * fraction
        var walked = 0.0
        val out = ArrayList<LatLng>(line.size)
        out += line[0]
        for (i in lengths.indices) {
            val segment = lengths[i]
            if (walked + segment >= target) {
                val t = if (segment == 0.0) 0.0 else (target - walked) / segment
                val a = line[i]
                val b = line[i + 1]
                out += LatLng(a.lat + (b.lat - a.lat) * t, a.lng + (b.lng - a.lng) * t)
                return out
            }
            walked += segment
            out += line[i + 1]
        }
        return out
    }

    private fun metres(a: LatLng, b: LatLng): Double {
        val metresPerDegree = 111_320.0
        val x = (a.lng - b.lng) * cos(Math.toRadians((a.lat + b.lat) / 2.0)) * metresPerDegree
        val y = (a.lat - b.lat) * metresPerDegree
        return sqrt(x * x + y * y)
    }
}
