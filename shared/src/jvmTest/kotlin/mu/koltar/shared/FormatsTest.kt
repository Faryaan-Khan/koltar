package mu.koltar.shared

import mu.koltar.shared.geo.GeoPoint
import mu.koltar.shared.geo.Polyline6
import mu.koltar.shared.time.IsoTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class FormatsTest {

    @Test fun mauritiusOffsetIsReadAsUtcPlusFour() {
        // 2026-12-30T04:01:12Z
        val utc = java.time.Instant.parse("2026-12-30T04:01:12Z").toEpochMilli()
        assertEquals(utc, IsoTime.parse("2026-12-30T08:01:12+04:00"))
        assertEquals(utc, IsoTime.parse("2026-12-30T04:01:12Z"))
        assertEquals(utc, IsoTime.parse("2026-12-30T01:01:12-0300"))
        assertEquals(utc + 250, IsoTime.parse("2026-12-30T08:01:12.25+04:00"))
    }

    @Test fun parseMatchesJavaTimeAcrossYearsAndLeapDays() {
        val samples = listOf(
            "1970-01-01T00:00:00Z", "1969-12-31T23:59:59Z", "2000-02-29T12:00:00+04:00",
            "2024-02-29T23:59:59-05:30", "2026-03-01T00:00:00+04:00", "2100-12-31T23:59:59Z",
        )
        for (s in samples) {
            val expected = java.time.OffsetDateTime.parse(s.replace("-0530", "-05:30")).toInstant().toEpochMilli()
            assertEquals(s, expected, IsoTime.parse(s))
        }
    }

    @Test fun formatWritesMauritiusTimeLikeTheServer() {
        val ms = IsoTime.parse("2026-12-30T08:01:10+04:00")
        assertEquals("2026-12-30T08:01:10+04:00", IsoTime.format(ms))
        assertEquals("2026-12-30T04:01:10+00:00", IsoTime.format(ms, 0))
        assertEquals("2026-12-31T00:30:00+04:00", IsoTime.format(IsoTime.parse("2026-12-30T20:30:00Z")))
        assertEquals("1969-12-31T23:59:59+00:00", IsoTime.format(-1, 0))
    }

    @Test fun roundTripOverManyDays() {
        var ms = IsoTime.parse("1999-12-25T10:11:12+04:00")
        repeat(2_000) {
            assertEquals(ms, IsoTime.parse(IsoTime.format(ms)))
            assertEquals(
                java.time.Instant.ofEpochMilli(ms).atOffset(java.time.ZoneOffset.ofHours(4))
                    .format(java.time.format.DateTimeFormatter.ISO_OFFSET_DATE_TIME),
                IsoTime.format(ms),
            )
            ms += 86_400_000L + 3_601_000L
        }
    }

    @Test fun badTimesAreRefused() {
        for (s in listOf("2026-12-30", "2026-12-30T08:01:12", "2026-02-30T00:00:00Z", "yesterday", "2026-12-30T25:00:00Z")) {
            assertThrows(s, IllegalArgumentException::class.java) { IsoTime.parse(s) }
        }
        assertEquals(null, IsoTime.parseOrNull(null))
        assertEquals(null, IsoTime.parseOrNull("not a time"))
    }

    @Test fun polylineMatchesTheReferenceExample() {
        // The usual polyline example, at precision 5 multiplied out to precision 6.
        val points = listOf(GeoPoint(38.5, -120.2), GeoPoint(40.7, -120.95), GeoPoint(43.252, -126.453))
        assertEquals("_izlhA~rlgdF_{geC~ywl@_kwzCn`{nI", Polyline6.encode(points))
        assertEquals(points, Polyline6.decode("_izlhA~rlgdF_{geC~ywl@_kwzCn`{nI"))
    }

    @Test fun polylineRoundTripsAMauritianRoute() {
        val route = listOf(
            GeoPoint(-20.160912, 57.498912), GeoPoint(-20.237401, 57.494118),
            GeoPoint(-20.317733, 57.525904), GeoPoint(-20.408001, 57.700135),
        )
        val encoded = Polyline6.encode(route)
        // Same string as the backend's encodePolyline6 gives for these points.
        assertEquals("~wome@_qmtlBpktCrjHv{{Csa}@vhoDmhsI", encoded)
        assertTrue(encoded.all { it.code in 63..126 })
        assertEquals(route, Polyline6.decode(encoded))
        assertEquals("", Polyline6.encode(emptyList()))
    }

    @Test fun brokenPolylinesAreRefused() {
        assertThrows(IllegalArgumentException::class.java) { Polyline6.decode("_izlhA~rlgd") }
        assertThrows(IllegalArgumentException::class.java) { Polyline6.decode("_izl hA") }
    }
}
