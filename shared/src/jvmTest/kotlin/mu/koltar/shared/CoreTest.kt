package mu.koltar.shared

import mu.koltar.shared.api.ReportDto
import mu.koltar.shared.geo.Geo
import mu.koltar.shared.geo.GeoPoint
import mu.koltar.shared.geo.Region
import mu.koltar.shared.i18n.AppLanguage
import mu.koltar.shared.i18n.LocalizedText
import mu.koltar.shared.reports.AlertAnnouncer
import mu.koltar.shared.reports.Report
import mu.koltar.shared.reports.ReportFreshness
import mu.koltar.shared.reports.ReportSubtype
import mu.koltar.shared.reports.ReportType
import mu.koltar.shared.reports.RouteAlerts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CoreTest {
    // Roughly the M1 heading south from Port Louis towards Pailles.
    private val route = listOf(
        GeoPoint(-20.1650, 57.5050),
        GeoPoint(-20.1750, 57.5060),
        GeoPoint(-20.1850, 57.5070),
    )
    private val now = 1_800_000_000_000L
    private val hour = 3_600_000L

    private fun report(
        id: String,
        at: GeoPoint,
        subtype: ReportSubtype = ReportSubtype.JAM_HEAVY,
        heading: Double? = null,
    ) = Report(id, subtype.type, subtype, at, createdAtMs = now - 60_000, expiresAtMs = now + hour, headingDeg = heading)

    @Test fun distanceBetweenPortLouisAndCurepipeIsAbout17km() {
        val d = Geo.distance(GeoPoint(-20.1609, 57.5012), GeoPoint(-20.3163, 57.5259))
        assertTrue(d in 17_000.0..18_000.0)
    }

    @Test fun regionsAreFound() {
        assertEquals(Region.MAURITIUS, Region.of(Region.DEFAULT_CENTRE))
        assertEquals(Region.RODRIGUES, Region.of(GeoPoint(-19.68, 63.42)))
        assertNull(Region.of(GeoPoint(3.14, 101.69)))
    }

    @Test fun languageIsFrenchOnlyForFrenchLocales() {
        assertEquals(AppLanguage.FR, AppLanguage.fromLocaleTag("fr-MU"))
        assertEquals(AppLanguage.FR, AppLanguage.fromLocaleTag("FR_fr"))
        assertEquals(AppLanguage.EN, AppLanguage.fromLocaleTag("ms-MY"))
        assertEquals(AppLanguage.EN, AppLanguage.fromLocaleTag(null))
    }

    @Test fun localizedTextFallsBackToTheOtherLanguage() {
        assertEquals("Route fermée", LocalizedText("Road closed", "Route fermée").get(AppLanguage.FR))
        assertEquals("Road closed", LocalizedText("Road closed", " ").get(AppLanguage.FR))
        assertEquals("", LocalizedText().get(AppLanguage.EN))
    }

    @Test fun everyTypeHasSubtypesAndWireIdsAreUnique() {
        for (type in ReportType.entries) assertTrue("$type has no subtype", type.subtypes.isNotEmpty())
        val pairs = ReportSubtype.entries.map { it.type.wireId to it.wireId }
        assertEquals(pairs.size, pairs.toSet().size)
        assertEquals(
            listOf("moderate", "heavy", "standstill"),
            ReportType.JAM.subtypes.map { it.wireId },
        )
        assertEquals(listOf("fixed", "mobile"), ReportType.CAMERA.subtypes.map { it.wireId })
    }

    @Test fun lifetimesFollowTheBackendTable() {
        val minutes = ReportSubtype.entries.associate { it to it.lifetimeMinutes }
        assertEquals(30, minutes[ReportSubtype.JAM_MODERATE])
        assertEquals(60, minutes[ReportSubtype.POLICE_VISIBLE])
        assertEquals(90, minutes[ReportSubtype.ACCIDENT_MAJOR])
        assertEquals(120, minutes[ReportSubtype.HAZARD_ROADWORKS])
        assertEquals(180, minutes[ReportSubtype.FLOOD_IMPASSABLE])
        assertEquals(360, minutes[ReportSubtype.CLOSURE_CLOSED])
        assertEquals(720, minutes[ReportSubtype.TRAFFIC_LIGHT_NOT_WORKING])
        assertEquals(30 * 24 * 60, minutes[ReportSubtype.CAMERA_FIXED])
        assertEquals(120, minutes[ReportSubtype.CAMERA_MOBILE])
    }

    @Test fun onlyClosuresAndImpassableFloodsAffectRouting() {
        assertEquals(
            setOf(ReportSubtype.CLOSURE_CLOSED, ReportSubtype.FLOOD_IMPASSABLE),
            ReportSubtype.entries.filter { it.affectsRouting }.toSet(),
        )
    }

    @Test fun wirePairsAreReadAndANullSubtypeIsNoSubtype() {
        assertEquals(ReportSubtype.HAZARD_STOPPED_VEHICLE, ReportSubtype.fromWire("hazard", "stopped_vehicle"))
        assertEquals(ReportSubtype.HAZARD_BLOCKED_LANE, ReportSubtype.fromWire("hazard", "blocked_lane"))
        assertNull(ReportSubtype.fromWire("traffic_light", null))
        assertNull(ReportSubtype.fromWire("jam", null))
        assertNull(ReportSubtype.fromWire("jam", "gridlock"))
        assertNull(ReportSubtype.fromWire("broken_light", "not_working"))
    }

    @Test fun reportAheadOnRouteIsFound() {
        val ahead = report("a", GeoPoint(-20.1750, 57.5061))
        val behind = report("b", GeoPoint(-20.1660, 57.5051))
        val offRoute = report("c", GeoPoint(-20.1750, 57.5100))
        val alerts = RouteAlerts().upcoming(route, driverAlongMetres = 300.0, listOf(ahead, behind, offRoute), now)
        assertEquals(listOf("a"), alerts.map { it.report.id })
        assertTrue(alerts.single().metresAhead in 700.0..900.0)
    }

    @Test fun reportOnOtherCarriagewayIsSkippedOnlyForOneSidedTypes() {
        val northbound = report("n", GeoPoint(-20.1750, 57.5061), heading = 0.0)
        val southbound = report("s", GeoPoint(-20.1750, 57.5061), heading = 175.0)
        val floodNorthbound = report("f", GeoPoint(-20.1750, 57.5061), ReportSubtype.FLOOD_PASSABLE, heading = 0.0)
        val ids = RouteAlerts().upcoming(route, 0.0, listOf(northbound, southbound, floodNorthbound), now).map { it.report.id }
        assertEquals(setOf("s", "f"), ids.toSet())
    }

    @Test fun reportsFollowTheServerExpiry() {
        val r = report("a", Region.DEFAULT_CENTRE, ReportSubtype.POLICE_VISIBLE)
        assertTrue(ReportFreshness.isVisible(r, now))
        assertFalse(ReportFreshness.isVisible(r, now + hour))
        assertEquals(1.0, ReportFreshness.freshness(r.copy(lastConfirmedAtMs = now), now), 1e-9)
        assertEquals(0.5, ReportFreshness.freshness(r.copy(lastConfirmedAtMs = now), now + hour / 2), 1e-9)
        assertEquals(0.0, ReportFreshness.freshness(r, now + 2 * hour), 1e-9)
    }

    @Test fun fixedCameraShowsOnlyAfterThreeConfirmations() {
        val cam = report("c", Region.DEFAULT_CENTRE, ReportSubtype.CAMERA_FIXED)
        assertFalse(ReportFreshness.isVisible(cam.copy(confirmations = 2), now))
        assertTrue(ReportFreshness.isVisible(cam.copy(confirmations = 3), now))
        assertTrue(ReportFreshness.isVisible(report("m", Region.DEFAULT_CENTRE, ReportSubtype.CAMERA_MOBILE), now))
    }

    @Test fun eachAlertIsSpokenOnceUntilConfirmedAgain() {
        val a = report("a", GeoPoint(-20.1750, 57.5061))
        val announcer = AlertAnnouncer()
        val alerts = RouteAlerts().upcoming(route, 0.0, listOf(a), now)
        assertEquals(1, announcer.toAnnounce(alerts).size)
        assertEquals(0, announcer.toAnnounce(alerts).size)
        val reconfirmed = RouteAlerts().upcoming(route, 0.0, listOf(a.copy(lastConfirmedAtMs = now)), now)
        assertEquals(1, announcer.toAnnounce(reconfirmed).size)
    }

    @Test fun reportDtoIsReadWithIsoTimesAndLng() {
        val dto = ReportDto(
            id = "r1", type = "accident", subtype = "major", lat = -20.2391, lng = 57.4967, heading = 182.0,
            createdAt = "2026-12-30T08:01:12+04:00", expiresAt = "2026-12-30T09:31:12+04:00",
            confirmations = 4, lastConfirmedAt = "2026-12-30T08:12:40+04:00",
        )
        val r = dto.toReport()!!
        assertEquals(ReportSubtype.ACCIDENT_MAJOR, r.subtype)
        assertEquals(57.4967, r.position.lon, 0.0)
        assertEquals(90 * 60_000L, r.expiresAtMs - r.createdAtMs)
        assertEquals(r.createdAtMs + (11 * 60 + 28) * 1000L, r.lastConfirmedAtMs)
        assertNull(dto.copy(type = "speed_trap").toReport())
    }

    @Test fun missingExpiryFallsBackToTheTypeLifetime() {
        val dto = ReportDto(id = "r", type = "police", lat = -20.2, lng = 57.5, createdAt = "2026-12-30T08:00:00+04:00")
        val r = dto.toReport()!!
        assertNull(r.subtype)
        assertEquals(ReportSubtype.POLICE_VISIBLE, r.behavesAs)
        assertEquals(60 * 60_000L, r.expiresAtMs - r.createdAtMs)
        assertEquals(r.createdAtMs, r.lastConfirmedAtMs)
    }

    @Test fun bearingSouthIsAbout180() {
        val b = Geo.bearing(route[0], route[1])
        assertTrue(b in 170.0..180.0)
    }
}
