package mu.koltar.shared

import mu.koltar.shared.api.ReportDto
import mu.koltar.shared.geo.Geo
import mu.koltar.shared.geo.GeoPoint
import mu.koltar.shared.geo.Region
import mu.koltar.shared.i18n.AppLanguage
import mu.koltar.shared.reports.AlertAnnouncer
import mu.koltar.shared.reports.Report
import mu.koltar.shared.reports.ReportFreshness
import mu.koltar.shared.reports.ReportType
import mu.koltar.shared.reports.RouteAlerts
import mu.koltar.shared.search.Photon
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

    private fun report(id: String, at: GeoPoint, type: ReportType = ReportType.JAM, heading: Double? = null) =
        Report(id, type, at, createdAtMs = now - 60_000, headingDeg = heading)

    @Test fun distanceBetweenPortLouisAndCurepipeIsAbout20km() {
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

    @Test fun reportAheadOnRouteIsFound() {
        val ahead = report("a", GeoPoint(-20.1750, 57.5061))
        val behind = report("b", GeoPoint(-20.1660, 57.5051))
        val offRoute = report("c", GeoPoint(-20.1750, 57.5100))
        val alerts = RouteAlerts().upcoming(route, driverAlongMetres = 300.0, listOf(ahead, behind, offRoute), now)
        assertEquals(listOf("a"), alerts.map { it.report.id })
        assertTrue(alerts.single().metresAhead in 700.0..900.0)
    }

    @Test fun reportOnOtherCarriagewayIsSkipped() {
        val northbound = report("n", GeoPoint(-20.1750, 57.5061), heading = 0.0)
        val southbound = report("s", GeoPoint(-20.1750, 57.5061), heading = 175.0)
        val ids = RouteAlerts().upcoming(route, 0.0, listOf(northbound, southbound), now).map { it.report.id }
        assertEquals(listOf("s"), ids)
    }

    @Test fun reportsFadeAndGoneVotesHideThem() {
        val r = report("a", Region.DEFAULT_CENTRE, ReportType.POLICE)
        assertTrue(ReportFreshness.isVisible(r, now))
        assertFalse(ReportFreshness.isVisible(r, now + 61 * 60_000L))
        assertFalse(ReportFreshness.isVisible(r.copy(gone = 3), now))
        assertTrue(ReportFreshness.expiresAtMs(r.copy(gone = 1)) < ReportFreshness.expiresAtMs(r))
        assertEquals(ReportFreshness.expiresAtMs(r), ReportFreshness.expiresAtMs(r.copy(gone = 1, stillThere = 1)))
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

    @Test fun unknownWireTypeIsDropped() {
        val dto = ReportDto("x", "speed_camera", -20.2, 57.5, now, now)
        assertNull(dto.toReport())
        assertEquals(ReportType.BROKEN_LIGHT, dto.copy(type = "broken_light").toReport()?.type)
    }

    @Test fun photonAnswerIsParsed() {
        val body = """
            {"type":"FeatureCollection","features":[
              {"type":"Feature","geometry":{"type":"Point","coordinates":[57.4980,-20.1597]},
               "properties":{"name":"Caudan Waterfront","street":"Caudan","city":"Port Louis"}},
              {"type":"Feature","geometry":{"type":"Point","coordinates":[57.5,-20.2]},
               "properties":{"housenumber":"12","street":"Royal Road","city":"Beau Bassin"}},
              {"type":"Feature","geometry":{"type":"Point","coordinates":[57.5]},"properties":{"name":"broken"}}
            ]}
        """.trimIndent()
        val places = Photon.parse(body)
        assertEquals(2, places.size)
        assertEquals("Caudan Waterfront", places[0].name)
        assertEquals("Caudan, Port Louis", places[0].detail)
        assertEquals("12 Royal Road", places[1].name)
        assertEquals("Beau Bassin", places[1].detail)
    }

    @Test fun photonQueryIsEncoded() {
        val path = Photon.queryPath(" Pont Fer ", AppLanguage.FR, GeoPoint(-20.2, 57.5))
        assertEquals("/api?q=Pont+Fer&lang=fr&limit=8&lat=-20.2&lon=57.5", path)
    }

    @Test fun frenchAccentsAreEncoded() {
        assertEquals("Mah%C3%A9bourg+%26+co", Photon.formEncode("Mahébourg & co"))
    }

    @Test fun bearingSouthIsAbout180() {
        val b = Geo.bearing(route[0], route[1])
        assertTrue(b in 170.0..180.0)
    }
}
