package mu.koltar.report

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import mu.koltar.model.GeoMath
import mu.koltar.model.LatLng
import mu.koltar.shared.reports.ReportSide

class ClosureTowardsTest {
    // On the M1 between Port Louis (north) and Curepipe (south), driving south.
    private val here = LatLng(-20.24, 57.49)
    private val curepipe = TowardsPlace("Curepipe", LatLng(-20.32, 57.52))
    private val portLouis = TowardsPlace("Port Louis", LatLng(-20.16, 57.50))

    @Test fun thePlaceAheadIsMySideAndThePlaceBehindTheOtherSide() {
        val chips = ClosureTowards.choices(here, headingDeg = 180.0, ahead = curepipe, behind = portLouis)
        assertEquals(listOf("Curepipe", "Port Louis"), chips.map { it.place })
        assertEquals(listOf(ReportSide.MY_SIDE, ReportSide.OTHER_SIDE), chips.map { it.choice.side })
        assertTrue(chips.all { it.key == ReportChoice.TOWARDS_KEY && it.choice.subtype == null })
    }

    @Test fun noHeadingMeansNoTowardsCapsules() {
        assertTrue(ClosureTowards.choices(here, headingDeg = null, ahead = curepipe, behind = portLouis).isEmpty())
    }

    @Test fun oneCapsulePerSideAndPerName() {
        val sameName = ClosureTowards.choices(here, 180.0, curepipe, curepipe.copy(position = portLouis.position))
        assertEquals(listOf("Curepipe"), sameName.map { it.place })
        // Both places ahead: only the first is kept, so the two capsules never mean the same side.
        val bothAhead = ClosureTowards.choices(here, 180.0, curepipe, TowardsPlace("Phoenix", LatLng(-20.29, 57.50)))
        assertEquals(listOf("Curepipe"), bothAhead.map { it.place })
        // A place on top of the driver gives no direction.
        assertTrue(ClosureTowards.choices(here, 180.0, TowardsPlace("Here", here), null).isEmpty())
        assertTrue(ClosureTowards.choices(here, 180.0, TowardsPlace(" ", LatLng(-20.32, 57.52)), null).isEmpty())
    }

    @Test fun probesFollowTheHeadingOffTheRoute() {
        val (ahead, behind) = ClosureTowards.probes(here, headingDeg = 180.0, route = null)
        assertEquals(ClosureTowards.PROBE_METRES, GeoMath.metresBetween(here, ahead), 1.0)
        assertTrue(ahead.lat < here.lat)
        assertTrue(behind.lat > here.lat)
    }

    @Test fun probesFollowTheRouteWhenTheDriverIsOnIt() {
        // A route going east, then turning north; the driver is near its start, heading east.
        val route = listOf(LatLng(-20.30, 57.40), LatLng(-20.30, 57.43), LatLng(-20.25, 57.43))
        val driver = LatLng(-20.30, 57.405)
        val (ahead, behind) = ClosureTowards.probes(driver, headingDeg = 90.0, route = route)
        // 4 km along the route from the driver is past the corner, on the northbound leg.
        assertEquals(57.43, ahead.lng, 1e-6)
        assertTrue(ahead.lat > -20.30)
        // The route starts 520 m behind, too close: behind is taken along the heading instead.
        assertEquals(ClosureTowards.PROBE_METRES, GeoMath.metresBetween(driver, behind), 1.0)
        assertTrue(behind.lng < driver.lng)
    }

    @Test fun pointsAlongALineStopAtItsEnds() {
        val line = listOf(LatLng(-20.30, 57.40), LatLng(-20.30, 57.43)).map { mu.koltar.shared.geo.GeoPoint(it.lat, it.lng) }
        assertEquals(LatLng(-20.30, 57.40), ClosureTowards.pointAlong(line, -5.0))
        assertEquals(LatLng(-20.30, 57.43), ClosureTowards.pointAlong(line, 1e7))
        assertEquals(57.415, ClosureTowards.pointAlong(line, GeoMath.metresBetween(LatLng(-20.30, 57.40), LatLng(-20.30, 57.43)) / 2)!!.lng, 1e-6)
    }

    @Test fun theTownNameComesFromTheDetailLine() {
        assertEquals("Moka", ClosureTowards.placeName("Royal Road", "Saint Pierre, Moka"))
        assertEquals("Curepipe", ClosureTowards.placeName("Curepipe", ""))
    }

    @Test fun theFinderNamesBothProbesAndSkipsWhatItCannotName() = runTest {
        val asked = mutableListOf<LatLng>()
        val finder = ClosurePlaceFinder(nameAt = { p ->
            asked += p
            if (p.lat < here.lat) curepipe else null
        })
        val fix = ReportFix(here, headingDegrees = 180f, accuracyMetres = 5.0, ageMs = 0)
        val chips = finder.choices(fix, route = null)
        assertEquals(2, asked.size)
        assertEquals(listOf("Curepipe"), chips.map { it.place })
        assertTrue(finder.choices(fix.copy(headingDegrees = null), route = null).isEmpty())
        assertEquals(2, asked.size, "no lookups without a heading")
    }

    @Test fun aFailingLookupGivesNoCapsule() = runTest {
        val finder = ClosurePlaceFinder(nameAt = { error("offline") })
        assertTrue(finder.choices(ReportFix(here, 180f, 5.0, 0), route = null).isEmpty())
    }
}
