package mu.koltar.report

import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import mu.koltar.model.LatLng
import mu.koltar.shared.geo.Geo
import mu.koltar.shared.geo.GeoPoint
import mu.koltar.shared.reports.ReportSheet

/** A named place a closure capsule points to ("Towards Curepipe"). */
data class TowardsPlace(val name: String, val position: LatLng)

/**
 * The "Towards {place}" capsules of a closure report: one place ahead of the driver and one
 * behind, each turned into a side with [ReportSheet.closureTowards] (my_side for the place the
 * driver is heading to). With no heading, or no place found, there are none and the bar offers
 * only "Both directions".
 */
object ClosureTowards {
    /** How far ahead and behind the places are looked up. */
    const val PROBE_METRES = 4_000.0

    /** The driver counts as on the route within this distance of it. */
    const val ON_ROUTE_METRES = 150.0

    /** A probe along the route closer than this (near its start or end) is taken along the heading instead. */
    const val MIN_PROBE_METRES = 1_000.0

    /** A place this close gives no useful direction. */
    const val MIN_PLACE_METRES = 300.0

    private const val EARTH_RADIUS_M = 6_371_008.8

    /**
     * The points ahead of and behind [position] to name: along [route] when the driver is on it,
     * else straight along [headingDeg] and its opposite.
     */
    fun probes(position: LatLng, headingDeg: Double, route: List<LatLng>?): Pair<LatLng, LatLng> {
        val straightAhead = offset(position, headingDeg, PROBE_METRES)
        val straightBehind = offset(position, headingDeg + 180.0, PROBE_METRES)
        val line = route?.map { it.toGeoPoint() }.orEmpty()
        val projection = Geo.project(position.toGeoPoint(), line)
        if (projection == null || projection.offsetMetres > ON_ROUTE_METRES) return straightAhead to straightBehind
        val total = Geo.length(line)
        fun usable(p: LatLng?) = p?.takeIf { Geo.distance(position.toGeoPoint(), it.toGeoPoint()) >= MIN_PROBE_METRES }
        val ahead = usable(pointAlong(line, minOf(total, projection.alongMetres + PROBE_METRES))) ?: straightAhead
        val behind = usable(pointAlong(line, maxOf(0.0, projection.alongMetres - PROBE_METRES))) ?: straightBehind
        return ahead to behind
    }

    /** The capsules for the places found ahead and behind, ahead first, one per side and per name. */
    fun choices(position: LatLng, headingDeg: Double?, ahead: TowardsPlace?, behind: TowardsPlace?): List<ReportChoice> {
        val from = position.toGeoPoint()
        val out = mutableListOf<ReportChoice>()
        for (place in listOfNotNull(ahead, behind)) {
            val name = place.name.trim()
            if (name.isEmpty()) continue
            val to = place.position.toGeoPoint()
            if (Geo.distance(from, to) < MIN_PLACE_METRES) continue
            val choice = ReportSheet.closureTowards(Geo.bearing(from, to), headingDeg) ?: continue
            if (out.any { it.choice.side == choice.side || it.place.equals(name, ignoreCase = true) }) continue
            out += ReportChoice(ReportChoice.TOWARDS_KEY, choice, name)
        }
        return out
    }

    /**
     * The name to show for a reverse-geocoded place: its town (the last part of [detail]) when
     * the search service gives one, else its own name.
     */
    fun placeName(name: String, detail: String): String =
        detail.split(',').map { it.trim() }.lastOrNull { it.isNotEmpty() } ?: name.trim()

    /** The point [metres] along [line] from its start. */
    fun pointAlong(line: List<GeoPoint>, metres: Double): LatLng? {
        if (line.isEmpty()) return null
        var left = metres.coerceAtLeast(0.0)
        for ((a, b) in line.zipWithNext()) {
            val seg = Geo.distance(a, b)
            if (left <= seg) {
                val t = if (seg == 0.0) 0.0 else left / seg
                return LatLng(a.lat + (b.lat - a.lat) * t, a.lon + (b.lon - a.lon) * t)
            }
            left -= seg
        }
        return line.last().let { LatLng(it.lat, it.lon) }
    }

    /** The point [metres] from [p] on the initial bearing [bearingDeg]. */
    fun offset(p: LatLng, bearingDeg: Double, metres: Double): LatLng {
        val d = metres / EARTH_RADIUS_M
        val b = rad(bearingDeg)
        val lat1 = rad(p.lat)
        val lon1 = rad(p.lng)
        val lat2 = asin(sin(lat1) * cos(d) + cos(lat1) * sin(d) * cos(b))
        val lon2 = lon1 + atan2(sin(b) * sin(d) * cos(lat1), cos(d) - sin(lat1) * sin(lat2))
        return LatLng(lat2 * 180.0 / PI, lon2 * 180.0 / PI)
    }

    private fun rad(deg: Double) = deg * PI / 180.0

    private fun LatLng.toGeoPoint() = GeoPoint(lat = lat, lon = lng)
}

/**
 * Finds the places for a closure's "Towards" capsules by naming the points ahead of and behind
 * the driver with [nameAt] (reverse geocoding), each lookup given at most [timeoutMs].
 */
class ClosurePlaceFinder(
    private val nameAt: suspend (LatLng) -> TowardsPlace?,
    private val timeoutMs: Long = TIMEOUT_MS,
) {
    suspend fun choices(fix: ReportFix, route: List<LatLng>?): List<ReportChoice> {
        val heading = fix.headingDegrees?.toDouble() ?: return emptyList()
        val (aheadAt, behindAt) = ClosureTowards.probes(fix.position, heading, route)
        return coroutineScope {
            val ahead = async { lookUp(aheadAt) }
            val behind = async { lookUp(behindAt) }
            ClosureTowards.choices(fix.position, heading, ahead.await(), behind.await())
        }
    }

    private suspend fun lookUp(p: LatLng): TowardsPlace? = try {
        withTimeoutOrNull(timeoutMs) { nameAt(p) }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    companion object {
        const val TIMEOUT_MS = 3_000L
    }
}
