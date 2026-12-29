package mu.koltar.shared

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mu.koltar.shared.geo.Geo
import mu.koltar.shared.geo.GeoPoint
import mu.koltar.shared.i18n.AppLanguage
import mu.koltar.shared.reports.Report
import mu.koltar.shared.reports.ReportType
import mu.koltar.shared.routing.AvoidArea
import mu.koltar.shared.routing.AvoidAreaBuilder
import mu.koltar.shared.routing.AvoidRadius
import mu.koltar.shared.routing.ValhallaOptions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AvoidAreasTest {
    private val now = 1_800_000_000_000L

    // Port Louis centre, the Canal Dayot area on the west side of town, and the M1 at Pailles.
    private val portLouis = GeoPoint(-20.1609, 57.5012)
    private val canalDayot = GeoPoint(-20.1655, 57.4790)
    private val pailles = GeoPoint(-20.1900, 57.4980)

    private fun report(
        id: String,
        at: GeoPoint,
        type: ReportType = ReportType.FLOOD,
        ageMinutes: Long = 5,
        gone: Int = 0,
    ) = Report(id, type, at, createdAtMs = now - ageMinutes * 60_000, gone = gone)

    /** Moves [p] by metres north and east, accurate enough over a few hundred metres. */
    private fun offset(p: GeoPoint, northMetres: Double, eastMetres: Double): GeoPoint {
        val dLat = northMetres / 111_195.0
        val dLon = eastMetres / (111_195.0 * kotlin.math.cos(p.lat * kotlin.math.PI / 180.0))
        return GeoPoint(p.lat + dLat, p.lon + dLon)
    }

    /** Even-odd test in the lon/lat plane, as Valhalla treats the ring. */
    private fun inside(p: GeoPoint, ring: List<GeoPoint>): Boolean {
        var hit = false
        var j = ring.size - 1
        for (i in ring.indices) {
            val a = ring[i]
            val b = ring[j]
            if ((a.lat > p.lat) != (b.lat > p.lat) &&
                p.lon < (b.lon - a.lon) * (p.lat - a.lat) / (b.lat - a.lat) + a.lon
            ) hit = !hit
            j = i
        }
        return hit
    }

    private fun signedArea(ring: List<GeoPoint>): Double =
        ring.zipWithNext().sumOf { (a, b) -> a.lon * b.lat - b.lon * a.lat } / 2.0

    @Test fun floodBecomesOneClosedCounterClockwiseRing() {
        val areas = AvoidAreaBuilder().build(listOf(report("f1", canalDayot)), now, driver = portLouis, destination = pailles)
        val area = areas.single()
        assertEquals(listOf("f1"), area.reportIds)
        assertEquals(9, area.ring.size)
        assertEquals(area.ring.first(), area.ring.last())
        assertTrue("ring runs counter-clockwise", signedArea(area.ring) > 0)
        assertTrue(inside(canalDayot, area.ring))
        // Every corner sits just outside the 120 m circle, so the whole circle is covered.
        for (corner in area.ring) {
            val d = Geo.distance(canalDayot, corner)
            assertTrue("corner at $d m", d in 125.0..135.0)
        }
        assertTrue(inside(offset(canalDayot, 115.0, 0.0), area.ring))
        assertFalse(inside(offset(canalDayot, 140.0, 0.0), area.ring))
    }

    @Test fun closureUsesTheSmallerRadius() {
        val area = AvoidAreaBuilder().build(listOf(report("c1", pailles, ReportType.CLOSURE)), now, portLouis, canalDayot).single()
        assertEquals(AvoidRadius.CLOSURE_METRES, area.radiusMetres, 1e-9)
        assertTrue(inside(offset(pailles, 0.0, 55.0), area.ring))
        assertFalse(inside(offset(pailles, 0.0, 80.0), area.ring))
    }

    @Test fun optionsWriteRingsAsLonLatPairs() {
        val areas = AvoidAreaBuilder().build(listOf(report("f1", canalDayot)), now, portLouis, pailles)
        val json = ValhallaOptions.build(AppLanguage.EN, avoid = areas)
        val ring = json["exclude_polygons"]!!.jsonArray.single().jsonArray
        assertEquals(9, ring.size)
        for (pair in ring) {
            val (lon, lat) = pair.jsonArray.map { it.jsonPrimitive.double }
            assertTrue("lon first: $lon", lon in 57.0..58.0)
            assertTrue("lat second: $lat", lat in -21.0..-20.0)
        }
        assertEquals(ring.first(), ring.last())
        // Survives a round trip through the text form sent to the server.
        val parsed = Json.parseToJsonElement(json.toString()).jsonObject
        assertEquals(json, parsed)
    }

    @Test fun floodAroundTheDriverIsNeverExcluded() {
        val driverInFlood = report("under-driver", offset(portLouis, 40.0, 0.0))
        val areas = AvoidAreaBuilder().build(listOf(driverInFlood, report("f2", canalDayot)), now, portLouis, pailles)
        assertEquals(listOf("f2"), areas.flatMap { it.reportIds })
        assertTrue(areas.none { inside(portLouis, it.ring) })
    }

    @Test fun closureAtTheDestinationIsNeverExcluded() {
        val atDestination = report("dest", offset(pailles, 0.0, -20.0), ReportType.CLOSURE)
        val areas = AvoidAreaBuilder().build(listOf(atDestination), now, portLouis, pailles)
        assertTrue(areas.isEmpty())
    }

    @Test fun viaPointsAreProtectedToo() {
        val via = GeoPoint(-20.2440, 57.4900) // Bagatelle area
        val areas = AvoidAreaBuilder().build(
            listOf(report("via", via)), now, portLouis, pailles, otherWaypoints = listOf(via),
        )
        assertTrue(areas.isEmpty())
    }

    @Test fun safetyMarginKeepsPolygonsClearOfGpsError() {
        // 140 m from the driver: outside the 120 m circle, but within corner distance plus margin.
        val close = report("close", offset(portLouis, 140.0, 0.0))
        val clear = report("clear", offset(portLouis, 400.0, 0.0))
        val ids = AvoidAreaBuilder().build(listOf(close, clear), now, portLouis, pailles).flatMap { it.reportIds }
        assertEquals(listOf("clear"), ids)
    }

    @Test fun onlyVisibleFloodsAndClosuresAreUsed() {
        val reports = listOf(
            report("jam", canalDayot, ReportType.JAM),
            report("police", canalDayot, ReportType.POLICE),
            report("accident", canalDayot, ReportType.ACCIDENT),
            report("old-flood", canalDayot, ageMinutes = 361),
            report("voted-gone", pailles, ReportType.CLOSURE, gone = 3),
            report("live", offset(canalDayot, 0.0, 1_000.0)),
        )
        val ids = AvoidAreaBuilder().build(reports, now, portLouis, GeoPoint(-20.3163, 57.5259)).flatMap { it.reportIds }
        assertEquals(listOf("live"), ids)
    }

    @Test fun emptyInputGivesNoAreasAndNoPolygonKey() {
        val areas = AvoidAreaBuilder().build(emptyList(), now, driver = null, destination = null)
        assertTrue(areas.isEmpty())
        val json = ValhallaOptions.build(AppLanguage.FR, avoid = areas)
        assertFalse(json.containsKey("exclude_polygons"))
    }

    @Test fun duplicateReportsCountOnce() {
        val r = report("f1", canalDayot)
        val areas = AvoidAreaBuilder().build(listOf(r, r), now, portLouis, pailles)
        assertEquals(listOf("f1"), areas.single().reportIds)
    }

    @Test fun nearbyFloodsMergeIntoOneArea() {
        val a = report("a", canalDayot)
        val b = report("b", offset(canalDayot, 0.0, 200.0))
        val area = AvoidAreaBuilder().build(listOf(a, b), now, portLouis, pailles).single()
        assertEquals(setOf("a", "b"), area.reportIds.toSet())
        assertTrue(inside(a.position, area.ring))
        assertTrue(inside(b.position, area.ring))
        assertTrue(inside(offset(b.position, 0.0, 110.0), area.ring))
    }

    @Test fun distantFloodsStaySeparate() {
        val a = report("a", canalDayot)
        val b = report("b", offset(canalDayot, 0.0, 800.0))
        val areas = AvoidAreaBuilder().build(listOf(a, b), now, portLouis, pailles)
        assertEquals(2, areas.size)
    }

    @Test fun mergeIsRefusedWhenTheBiggerAreaWouldCoverTheDestination() {
        val a = report("a", canalDayot)
        val b = report("b", offset(canalDayot, 0.0, 200.0))
        // Beside the gap between the two floods: clear of each one, inside their merged circle.
        val destination = offset(canalDayot, 170.0, 100.0)
        val areas = AvoidAreaBuilder().build(listOf(a, b), now, portLouis, destination)
        assertEquals(2, areas.size)
        assertTrue(areas.none { inside(destination, it.ring) })
    }

    @Test fun manyFloodsAreCappedWithinValhallaDefaultLimits() {
        // Twenty floods spread south from Port Louis, 500 m apart so none merge.
        val reports = (1..20).map { i -> report("f$i", offset(portLouis, -500.0 * i, 0.0)) }
        val areas = AvoidAreaBuilder().build(reports.shuffled(kotlin.random.Random(7)), now, portLouis, destination = null)
        assertTrue(areas.size <= 10)
        assertTrue(areas.sumOf { it.ring.size } <= 100)
        assertTrue(areas.sumOf { it.perimeterMetres } <= 10_000.0)
        // Nearest to the driver first.
        assertEquals((1..areas.size).map { "f$it" }, areas.flatMap { it.reportIds })
    }

    @Test fun withARouteTheClosestToTheRouteComeFirst() {
        // Route along the M1 from Port Louis south to Pailles.
        val route = listOf(portLouis, GeoPoint(-20.1750, 57.5000), pailles)
        val onRoute = report("on-route", GeoPoint(-20.1820, 57.4992))
        val nearDriverOffRoute = report("off-route", offset(portLouis, 0.0, 1_500.0))
        val areas = AvoidAreaBuilder(maxAreas = 1).build(listOf(nearDriverOffRoute, onRoute), now, portLouis, null, route)
        assertEquals(listOf("on-route"), areas.single().reportIds)
    }

    @Test fun perimeterBudgetIsRespected() {
        val reports = (1..5).map { i -> report("f$i", offset(portLouis, -600.0 * i, 0.0)) }
        val areas = AvoidAreaBuilder(maxTotalPerimeterMetres = 2_000.0).build(reports, now, portLouis, null)
        assertEquals(2, areas.size)
        assertTrue(areas.sumOf(AvoidArea::perimeterMetres) <= 2_000.0)
    }

    @Test fun onTheRouteTheOnesNearestTheDriverComeFirst() {
        val route = listOf(portLouis, GeoPoint(-20.1750, 57.5000), pailles)
        // Exactly on a route point, but further from the driver than a report a few metres off the line.
        val far = report("a-far", GeoPoint(-20.1750, 57.5000))
        val near = report("z-near", GeoPoint(-20.1700, 57.5004))
        val areas = AvoidAreaBuilder(maxAreas = 1).build(listOf(far, near), now, portLouis, null, route)
        assertEquals(listOf("z-near"), areas.single().reportIds)
    }

    @Test fun reportsOnTheOtherIslandAreIgnored() {
        val rodrigues = report("rod", GeoPoint(-19.6830, 63.4200))
        val areas = AvoidAreaBuilder().build(listOf(rodrigues, report("mu", canalDayot)), now, portLouis, pailles)
        assertEquals(listOf("mu"), areas.flatMap { it.reportIds })
    }
}
