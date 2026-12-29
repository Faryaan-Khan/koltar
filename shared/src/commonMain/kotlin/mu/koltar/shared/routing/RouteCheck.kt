package mu.koltar.shared.routing

import mu.koltar.shared.geo.Geo
import mu.koltar.shared.geo.GeoPoint
import mu.koltar.shared.reports.Report
import mu.koltar.shared.reports.ReportFreshness
import mu.koltar.shared.reports.ReportType

/**
 * A flood or closure the route runs through or next to.
 * [alongMetres] is measured from the start of the route line, [offsetMetres] from the line.
 */
data class RouteHit(val report: Report, val alongMetres: Double, val offsetMetres: Double)

/**
 * Checks a route against visible flood and closure reports, so the app can offer a new route
 * when one appears on the road ahead (for example a flash flood reported after the route was
 * planned).
 *
 * By default a report counts when the route passes within its avoid radius, the same distance
 * used for exclude polygons, so a route that Valhalla planned around the report is not flagged.
 */
class RouteCheck(private val withinMetres: (ReportType) -> Double? = { AvoidRadius.metresFor(it) }) {

    /** Uses one fixed distance for every flood and closure report. */
    constructor(withinMetres: Double) : this({ type -> if (type.avoidInRouting) withinMetres else null })

    /**
     * Reports hit by [route], nearest along the route first.
     *
     * @param fromAlongMetres where the driver is on the route; hits that are fully behind the
     *   driver are skipped, but one the driver is still inside is kept.
     */
    fun hits(
        route: List<GeoPoint>,
        reports: List<Report>,
        nowMs: Long,
        fromAlongMetres: Double = 0.0,
    ): List<RouteHit> {
        if (route.isEmpty()) return emptyList()
        return reports.asSequence()
            .distinctBy { it.id }
            .filter { it.type.avoidInRouting && ReportFreshness.isVisible(it, nowMs) }
            .mapNotNull { r ->
                val limit = withinMetres(r.type) ?: return@mapNotNull null
                val (along, offset) = locate(r.position, route)
                if (offset > limit) return@mapNotNull null
                if (along + limit < fromAlongMetres) return@mapNotNull null
                RouteHit(r, along, offset)
            }
            .sortedWith(compareBy<RouteHit>({ it.alongMetres }, { it.report.id }))
            .toList()
    }

    fun shouldOfferReroute(route: List<GeoPoint>, reports: List<Report>, nowMs: Long, fromAlongMetres: Double = 0.0): Boolean =
        hits(route, reports, nowMs, fromAlongMetres).isNotEmpty()

    private fun locate(p: GeoPoint, route: List<GeoPoint>): Pair<Double, Double> {
        if (route.size == 1) return 0.0 to Geo.distance(p, route[0])
        val proj = Geo.project(p, route)!!
        return proj.alongMetres to proj.offsetMetres
    }
}
