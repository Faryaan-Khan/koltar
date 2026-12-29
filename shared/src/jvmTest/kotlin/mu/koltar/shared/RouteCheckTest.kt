package mu.koltar.shared

import mu.koltar.shared.geo.GeoPoint
import mu.koltar.shared.reports.Report
import mu.koltar.shared.reports.ReportType
import mu.koltar.shared.routing.RouteCheck
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteCheckTest {
    private val now = 1_800_000_000_000L

    // The M1 heading south from Port Louis towards Pailles, about 2.2 km.
    private val route = listOf(
        GeoPoint(-20.1650, 57.5050),
        GeoPoint(-20.1750, 57.5060),
        GeoPoint(-20.1850, 57.5070),
    )

    private fun report(id: String, at: GeoPoint, type: ReportType = ReportType.FLOOD, ageMinutes: Long = 5) =
        Report(id, type, at, createdAtMs = now - ageMinutes * 60_000)

    @Test fun floodNextToTheRouteIsHit() {
        // About 50 m east of the line, roughly 1.1 km from the start.
        val hits = RouteCheck().hits(route, listOf(report("f", GeoPoint(-20.1750, 57.5065))), now)
        val hit = hits.single()
        assertEquals("f", hit.report.id)
        assertTrue("along ${hit.alongMetres}", hit.alongMetres in 1_050.0..1_200.0)
        assertTrue("offset ${hit.offsetMetres}", hit.offsetMetres in 40.0..60.0)
    }

    @Test fun closureOutsideItsRadiusIsNotHit() {
        // About 100 m off the line; closures are only 60 m wide.
        val closure = report("c", GeoPoint(-20.1750, 57.5070), ReportType.CLOSURE)
        assertTrue(RouteCheck().hits(route, listOf(closure), now).isEmpty())
        assertEquals(1, RouteCheck(withinMetres = 150.0).hits(route, listOf(closure), now).size)
    }

    @Test fun onlyFloodsAndClosuresCount() {
        val onLine = GeoPoint(-20.1750, 57.5060)
        val reports = listOf(
            report("jam", onLine, ReportType.JAM),
            report("police", onLine, ReportType.POLICE),
            report("light", onLine, ReportType.BROKEN_LIGHT),
        )
        assertTrue(RouteCheck().hits(route, reports, now).isEmpty())
        assertTrue(RouteCheck(withinMetres = 500.0).hits(route, reports, now).isEmpty())
    }

    @Test fun expiredFloodIsIgnored() {
        val old = report("old", GeoPoint(-20.1750, 57.5060), ageMinutes = 400)
        assertFalse(RouteCheck().shouldOfferReroute(route, listOf(old), now))
    }

    @Test fun hitsAreOrderedAlongTheRoute() {
        val far = report("far", GeoPoint(-20.1830, 57.5068), ReportType.CLOSURE)
        val near = report("near", GeoPoint(-20.1700, 57.5055))
        val ids = RouteCheck().hits(route, listOf(far, near), now).map { it.report.id }
        assertEquals(listOf("near", "far"), ids)
    }

    @Test fun floodsBehindTheDriverAreSkipped() {
        val behind = report("behind", GeoPoint(-20.1660, 57.5051))
        val ahead = report("ahead", GeoPoint(-20.1800, 57.5065))
        val ids = RouteCheck().hits(route, listOf(behind, ahead), now, fromAlongMetres = 800.0).map { it.report.id }
        assertEquals(listOf("ahead"), ids)
    }

    @Test fun floodTheDriverIsInsideIsKept() {
        // Report 80 m behind the driver, but its 120 m radius still covers the driver.
        val flood = report("here", GeoPoint(-20.1743, 57.5059))
        val hits = RouteCheck().hits(route, listOf(flood), now, fromAlongMetres = 1_100.0)
        assertEquals(listOf("here"), hits.map { it.report.id })
        assertTrue(hits.single().alongMetres < 1_100.0)
    }

    @Test fun emptyInputs() {
        assertTrue(RouteCheck().hits(emptyList(), listOf(report("f", GeoPoint(-20.1750, 57.5060))), now).isEmpty())
        assertTrue(RouteCheck().hits(route, emptyList(), now).isEmpty())
    }

    @Test fun singlePointRouteUsesStraightDistance() {
        val point = listOf(GeoPoint(-20.1609, 57.5012))
        val close = report("close", GeoPoint(-20.1612, 57.5012))
        val hit = RouteCheck().hits(point, listOf(close), now).single()
        assertEquals(0.0, hit.alongMetres, 0.0)
        assertTrue(hit.offsetMetres in 25.0..45.0)
    }

    @Test fun duplicateReportsAreHitOnce() {
        val f = report("f", GeoPoint(-20.1750, 57.5060))
        assertEquals(1, RouteCheck().hits(route, listOf(f, f), now).size)
    }
}
