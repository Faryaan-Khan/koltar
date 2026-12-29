package mu.koltar.shared.reports

import kotlin.math.abs
import mu.koltar.shared.geo.Geo
import mu.koltar.shared.geo.GeoPoint

/** A report that lies ahead on the current route. */
data class UpcomingAlert(val report: Report, val metresAhead: Double)

/**
 * Finds reports on the road ahead.
 *
 * A report counts as on the route when it lies within [corridorMetres] of the route line and,
 * for reports that apply to one side of the road, the traffic it applies to goes roughly the
 * same way as the route at that point when the heading is known (so a jam on the other
 * carriageway of the M1 is skipped). That is the reporter's heading, or the opposite one for a
 * police or accident report placed on the other side ([Report.appliesToHeadingDeg]).
 */
class RouteAlerts(
    private val corridorMetres: Double = 35.0,
    private val headingToleranceDeg: Double = 60.0,
) {
    fun upcoming(
        route: List<GeoPoint>,
        driverAlongMetres: Double,
        reports: List<Report>,
        nowMs: Long,
    ): List<UpcomingAlert> {
        if (route.size < 2) return emptyList()
        return reports.asSequence()
            .filter { !it.unconfirmed && ReportFreshness.isVisible(it, nowMs) }
            .mapNotNull { r ->
                val proj = Geo.project(r.position, route) ?: return@mapNotNull null
                if (proj.offsetMetres > corridorMetres) return@mapNotNull null
                val ahead = proj.alongMetres - driverAlongMetres
                if (ahead < 0 || ahead > r.type.announceFromMetres) return@mapNotNull null
                if (!sameDirection(r, route, proj.segmentIndex)) return@mapNotNull null
                UpcomingAlert(r, ahead)
            }
            .sortedBy { it.metresAhead }
            .toList()
    }

    private fun sameDirection(r: Report, route: List<GeoPoint>, segment: Int): Boolean {
        if (!r.type.directional) return true
        val heading = r.appliesToHeadingDeg ?: return true
        val routeBearing = Geo.bearing(route[segment], route[segment + 1])
        val diff = abs(((heading - routeBearing + 540.0) % 360.0) - 180.0)
        return diff <= headingToleranceDeg
    }
}

/**
 * Remembers which reports were already spoken so each one is announced once, unless it is
 * confirmed again by another driver after the first announcement.
 */
class AlertAnnouncer {
    private val announced = mutableMapOf<String, Long>()

    /** Returns the alerts to speak now and records them. */
    fun toAnnounce(alerts: List<UpcomingAlert>): List<UpcomingAlert> =
        alerts.filter { a ->
            val seen = announced[a.report.id]
            val fresh = seen == null || a.report.lastConfirmedAtMs > seen
            if (fresh) announced[a.report.id] = a.report.lastConfirmedAtMs
            fresh
        }

    fun reset() = announced.clear()
}
