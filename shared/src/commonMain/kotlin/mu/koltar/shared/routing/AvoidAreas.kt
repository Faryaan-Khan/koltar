package mu.koltar.shared.routing

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import mu.koltar.shared.geo.Geo
import mu.koltar.shared.geo.GeoPoint
import mu.koltar.shared.geo.Region
import mu.koltar.shared.reports.Report
import mu.koltar.shared.reports.ReportFreshness
import mu.koltar.shared.reports.ReportType

/** How far around a report the road is treated as blocked, in metres. */
object AvoidRadius {
    const val FLOOD_METRES = 120.0
    const val CLOSURE_METRES = 60.0

    /** Null for report types that only warn and are never avoided in routing. */
    fun metresFor(type: ReportType): Double? = when (type) {
        ReportType.FLOOD -> FLOOD_METRES
        ReportType.CLOSURE -> CLOSURE_METRES
        else -> null
    }
}

/**
 * One area sent to Valhalla as an exclude polygon.
 *
 * [ring] is closed (first point repeated at the end) and runs counter-clockwise. It is a
 * regular polygon drawn around a circle of [radiusMetres], so the whole circle lies inside it.
 * [reportIds] lists the reports merged into this area.
 */
data class AvoidArea(
    val centre: GeoPoint,
    val radiusMetres: Double,
    val reportIds: List<String>,
    val ring: List<GeoPoint>,
) {
    /** Ring length in metres, which is what Valhalla counts against its perimeter limit. */
    val perimeterMetres: Double get() = Geo.length(ring)
}

/**
 * Turns visible flood and closure reports into exclude polygons for a Valhalla route request.
 *
 * Valhalla rejects requests whose exclude polygons together exceed the server's
 * `service_limits.max_exclude_polygons_length` (total perimeter, default 10 000 m) or
 * `max_exclude_polygons_vertices` (total vertices, default 100), so the areas are budgeted:
 * reports closest to the route (or to the driver when there is no route yet) go first, nearby
 * reports are merged into one area, and areas stop being added once a budget would be passed.
 *
 * An area that would cover the driver, the destination or any other waypoint is never sent,
 * because Valhalla cannot route from or to a point inside an excluded area.
 */
class AvoidAreaBuilder(
    private val maxAreas: Int = 10,
    private val maxTotalPerimeterMetres: Double = 10_000.0,
    private val maxTotalVertices: Int = 100,
    /** Sides of each polygon; the ring holds one more point because it is closed. */
    private val ringSides: Int = 8,
    /** Reports closer than this gap (edge to edge) may share one area. */
    private val mergeGapMetres: Double = 40.0,
    /** A merged area never grows beyond this radius; the report then starts its own area. */
    private val maxMergedRadiusMetres: Double = 300.0,
    /** Extra room kept between a polygon and the driver or a waypoint, for GPS error. */
    private val protectMarginMetres: Double = 30.0,
    /** Reports within this distance of the route rank equally and are then taken nearest the driver first. */
    private val corridorMetres: Double = 50.0,
    private val radiusFor: (ReportType) -> Double? = AvoidRadius::metresFor,
) {
    init {
        require(ringSides >= 4) { "ringSides must be at least 4" }
        require(maxAreas >= 0 && maxTotalVertices >= 0 && maxTotalPerimeterMetres >= 0.0)
    }

    /**
     * @param driver the driver's current position, if known.
     * @param destination where the trip ends, if known.
     * @param route the current route line, used to rank reports by distance from the route.
     * @param otherWaypoints via points, protected the same way as the destination.
     */
    fun build(
        reports: List<Report>,
        nowMs: Long,
        driver: GeoPoint?,
        destination: GeoPoint?,
        route: List<GeoPoint>? = null,
        otherWaypoints: List<GeoPoint> = emptyList(),
    ): List<AvoidArea> {
        val protectedPoints = listOfNotNull(driver, destination) + otherWaypoints
        val homeRegion = (driver ?: destination)?.let { Region.of(it) }

        val candidates = reports.asSequence()
            .distinctBy { it.id }
            .filter { it.type.avoidInRouting && ReportFreshness.isVisible(it, nowMs) }
            .filter { homeRegion == null || Region.of(it.position) == homeRegion }
            .mapNotNull { r -> radiusFor(r.type)?.takeIf { it > 0.0 }?.let { Circle(r.position, it, listOf(r)) } }
            .filter { c -> !c.covers(protectedPoints) }
            .sortedWith(
                compareBy<Circle>(
                    { rank(it.centre, route, driver) },
                    { c -> driver?.let { Geo.distance(c.centre, it) } ?: 0.0 },
                    { it.members.first().id },
                ),
            )
            .toList()

        val clusters = mutableListOf<Circle>()
        for (c in candidates) {
            val index = clusters.indexOfFirst { canMerge(it, c, protectedPoints) }
            if (index >= 0) clusters[index] = merge(clusters[index], c) else clusters += c
        }

        val areas = mutableListOf<AvoidArea>()
        var perimeter = 0.0
        var vertices = 0
        for (cluster in clusters) {
            if (areas.size >= maxAreas) break
            val area = cluster.toArea()
            val nextPerimeter = perimeter + area.perimeterMetres
            val nextVertices = vertices + area.ring.size
            if (nextPerimeter > maxTotalPerimeterMetres || nextVertices > maxTotalVertices) continue
            areas += area
            perimeter = nextPerimeter
            vertices = nextVertices
        }
        return areas
    }

    private fun rank(p: GeoPoint, route: List<GeoPoint>?, driver: GeoPoint?): Double {
        if (route != null && route.size >= 2) {
            val proj = Geo.project(p, route)
            if (proj != null) return corridorBand(proj.offsetMetres)
        }
        if (route != null && route.size == 1) return corridorBand(Geo.distance(p, route[0]))
        return if (driver != null) Geo.distance(p, driver) else 0.0
    }

    /** Whole corridor widths away from the route, so small offsets do not outrank distance. */
    private fun corridorBand(offsetMetres: Double): Double =
        if (corridorMetres > 0.0) floor(offsetMetres / corridorMetres) else offsetMetres

    private fun canMerge(cluster: Circle, c: Circle, protectedPoints: List<GeoPoint>): Boolean {
        val gap = Geo.distance(cluster.centre, c.centre) - cluster.radius - c.radius
        if (gap > mergeGapMetres) return false
        val merged = merge(cluster, c)
        return merged.radius <= maxMergedRadiusMetres && !merged.covers(protectedPoints)
    }

    private fun merge(a: Circle, b: Circle): Circle {
        val members = a.members + b.members
        val radii = a.memberRadii + b.memberRadii
        val centre = GeoPoint(members.sumOf { it.position.lat } / members.size, members.sumOf { it.position.lon } / members.size)
        val radius = members.indices.maxOf { i -> Geo.distance(centre, members[i].position) + radii[i] }
        return Circle(centre, radius, members, radii)
    }

    /** Distance from the centre to each polygon corner; the polygon lies inside this circle. */
    private fun cornerRadius(radius: Double): Double = radius / cos(PI / ringSides)

    private inner class Circle(
        val centre: GeoPoint,
        val radius: Double,
        val members: List<Report>,
        val memberRadii: List<Double> = listOf(radius),
    ) {
        fun covers(points: List<GeoPoint>): Boolean =
            points.any { Geo.distance(centre, it) <= cornerRadius(radius) + protectMarginMetres }

        fun toArea(): AvoidArea = AvoidArea(centre, radius, members.map { it.id }, ring(centre, cornerRadius(radius)))
    }

    private fun ring(centre: GeoPoint, cornerMetres: Double): List<GeoPoint> {
        val dLat = cornerMetres / Geo.EARTH_RADIUS_M * 180.0 / PI
        val dLon = dLat / cos(centre.lat * PI / 180.0)
        val points = (0 until ringSides).map { i ->
            val angle = 2.0 * PI * i / ringSides
            GeoPoint(centre.lat + dLat * sin(angle), centre.lon + dLon * cos(angle))
        }
        return points + points.first()
    }
}
