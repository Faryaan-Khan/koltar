package mu.koltar.shared.routing

import mu.koltar.shared.ClosureArea
import mu.koltar.shared.geo.Geo
import mu.koltar.shared.geo.GeoPoint

/** A closed or flooded area the route runs into, [alongMetres] from the start of the route line. */
data class RouteHit(val closure: ClosureArea, val alongMetres: Double)

/**
 * Checks a route against the closure areas from `GET /v1/closures.geojson`, so the app can offer
 * a new route when one appears on the road ahead (for example a flash flood reported after the
 * route was planned). A route Valhalla planned with the same areas excluded never hits them.
 */
class RouteCheck {

    /**
     * Areas that the part of [route] from [fromAlongMetres] onwards enters, nearest first. An
     * area the driver is already inside counts, at [fromAlongMetres].
     */
    fun hits(route: List<GeoPoint>, closures: List<ClosureArea>, fromAlongMetres: Double): List<RouteHit> {
        if (route.isEmpty()) return emptyList()
        return closures.asSequence()
            .filter { it.ring.size >= 4 }
            .mapNotNull { c -> firstEntry(route, c.ring, fromAlongMetres)?.let { RouteHit(c, it) } }
            .sortedWith(compareBy<RouteHit>({ it.alongMetres }, { it.closure.id }))
            .toList()
    }

    fun shouldOfferReroute(route: List<GeoPoint>, closures: List<ClosureArea>, fromAlongMetres: Double): Boolean =
        hits(route, closures, fromAlongMetres).isNotEmpty()

    /** Distance along [route] where it first touches the polygon, from [fromAlong] on, or null. */
    private fun firstEntry(route: List<GeoPoint>, ring: List<GeoPoint>, fromAlong: Double): Double? {
        if (route.size == 1) return if (inside(route[0], ring)) maxOf(0.0, fromAlong) else null
        var walked = 0.0
        for (i in 0 until route.size - 1) {
            val a = route[i]
            val b = route[i + 1]
            val len = Geo.distance(a, b)
            val segEnd = walked + len
            if (segEnd >= fromAlong) {
                val t0 = if (len > 0.0 && fromAlong > walked) (fromAlong - walked) / len else 0.0
                val start = lerp(a, b, t0)
                if (inside(start, ring)) return walked + len * t0
                val t = firstCrossing(a, b, ring, t0)
                if (t != null) return walked + len * t
            }
            walked = segEnd
        }
        return null
    }

    /** Smallest t in [from, 1] where segment a-b crosses an edge of the ring, in plain degrees. */
    private fun firstCrossing(a: GeoPoint, b: GeoPoint, ring: List<GeoPoint>, from: Double): Double? {
        var best: Double? = null
        val dx = b.lon - a.lon
        val dy = b.lat - a.lat
        for (j in 0 until ring.size - 1) {
            val c = ring[j]
            val d = ring[j + 1]
            val ex = d.lon - c.lon
            val ey = d.lat - c.lat
            val denom = dx * ey - dy * ex
            if (denom == 0.0) continue
            val t = ((c.lon - a.lon) * ey - (c.lat - a.lat) * ex) / denom
            val u = ((c.lon - a.lon) * dy - (c.lat - a.lat) * dx) / denom
            if (t in from..1.0 && u in 0.0..1.0 && (best == null || t < best)) best = t
        }
        return best
    }

    /** Ray casting; the ring is closed. Points exactly on an edge may fall either way. */
    private fun inside(p: GeoPoint, ring: List<GeoPoint>): Boolean {
        var odd = false
        for (j in 0 until ring.size - 1) {
            val c = ring[j]
            val d = ring[j + 1]
            if ((c.lat > p.lat) != (d.lat > p.lat)) {
                val x = c.lon + (p.lat - c.lat) / (d.lat - c.lat) * (d.lon - c.lon)
                if (p.lon < x) odd = !odd
            }
        }
        return odd
    }

    private fun lerp(a: GeoPoint, b: GeoPoint, t: Double): GeoPoint =
        GeoPoint(a.lat + (b.lat - a.lat) * t, a.lon + (b.lon - a.lon) * t)
}
