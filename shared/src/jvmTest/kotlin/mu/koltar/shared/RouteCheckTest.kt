package mu.koltar.shared

import mu.koltar.shared.geo.Geo
import mu.koltar.shared.geo.GeoPoint
import mu.koltar.shared.routing.RouteCheck
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteCheckTest {
    // A straight road heading south along longitude 57.5, about 3.3 km long.
    private val route = listOf(GeoPoint(-20.20, 57.50), GeoPoint(-20.23, 57.50))
    private val check = RouteCheck()

    /** Box of about 90 m around a point, as the backend draws around a report. */
    private fun boxAround(id: String, lat: Double, lon: Double, half: Double = 0.0004): ClosureArea {
        val ring = listOf(
            GeoPoint(lat - half, lon - half), GeoPoint(lat - half, lon + half),
            GeoPoint(lat + half, lon + half), GeoPoint(lat + half, lon - half),
        )
        return ClosureArea(id, ring + ring.first())
    }

    @Test fun closureOnTheRouteIsHitAtItsEdge() {
        val hits = check.hits(route, listOf(boxAround("a", -20.21, 57.50)), 0.0)
        val hit = hits.single()
        assertEquals("a", hit.closure.id)
        val toCentre = Geo.distance(route[0], GeoPoint(-20.21, 57.50))
        assertTrue(hit.alongMetres in (toCentre - 50)..(toCentre - 40))
    }

    @Test fun closureBesideTheRouteIsIgnored() {
        assertTrue(check.hits(route, listOf(boxAround("side", -20.21, 57.503)), 0.0).isEmpty())
    }

    @Test fun closureBehindTheDriverIsIgnoredButOneTheyAreInsideCounts() {
        val behind = boxAround("behind", -20.205, 57.50)
        val here = boxAround("here", -20.215, 57.50)
        val driverAlong = Geo.distance(route[0], GeoPoint(-20.215, 57.50))
        val hits = check.hits(route, listOf(behind, here), driverAlong)
        assertEquals(listOf("here"), hits.map { it.closure.id })
        assertEquals(driverAlong, hits.single().alongMetres, 0.5)
    }

    @Test fun hitsAreSortedAlongTheRoute() {
        val far = boxAround("far", -20.225, 57.50)
        val near = boxAround("near", -20.205, 57.50)
        assertEquals(listOf("near", "far"), check.hits(route, listOf(far, near), 0.0).map { it.closure.id })
        assertTrue(check.shouldOfferReroute(route, listOf(far), 0.0))
        assertFalse(check.shouldOfferReroute(route, emptyList(), 0.0))
    }

    @Test fun routeThatCutsACornerIsHit() {
        // A short diagonal that enters the box through its north-west corner.
        val diagonal = listOf(GeoPoint(-20.2090, 57.4990), GeoPoint(-20.2100, 57.5000))
        val box = boxAround("corner", -20.2100, 57.5000, half = 0.0003)
        assertEquals(1, check.hits(diagonal, listOf(box), 0.0).size)
    }

    @Test fun degenerateInputsAreSafe() {
        assertTrue(check.hits(emptyList(), listOf(boxAround("a", -20.21, 57.5)), 0.0).isEmpty())
        assertEquals(1, check.hits(listOf(GeoPoint(-20.21, 57.5)), listOf(boxAround("a", -20.21, 57.5)), 0.0).size)
        assertTrue(check.hits(route, listOf(ClosureArea("tiny", listOf(GeoPoint(-20.21, 57.5)))), 0.0).isEmpty())
    }
}
