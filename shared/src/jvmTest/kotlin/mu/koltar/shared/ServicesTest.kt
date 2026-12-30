package mu.koltar.shared

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mu.koltar.shared.api.FixDto
import mu.koltar.shared.api.HttpMethod
import mu.koltar.shared.api.HttpResponse
import mu.koltar.shared.api.NewReport
import mu.koltar.shared.api.VoteKind
import mu.koltar.shared.geo.BoundingBox
import mu.koltar.shared.geo.GeoPoint
import mu.koltar.shared.geo.Polyline6
import mu.koltar.shared.reports.GpsFix
import mu.koltar.shared.reports.ReportStatus
import mu.koltar.shared.reports.ReportSubtype
import mu.koltar.shared.reports.SendOutcome
import mu.koltar.shared.time.IsoTime
import mu.koltar.shared.warnings.DrivingImpact
import mu.koltar.shared.warnings.WarningArea
import mu.koltar.shared.warnings.WarningLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ServicesTest {
    private val http = FakeTransport()
    private val refreshed = mutableListOf<String>()
    private val credentials = object : DriverCredentials {
        override suspend fun idToken() = "id-token"
        override suspend fun appCheckToken() = "check-token"
        override suspend fun refresh(errorCode: String) {
            refreshed += errorCode
        }
    }
    private val koltar = Koltar(testConfig, http, credentials)

    private val reportJson = """
        {"id":"r_7Gk2","type":"accident","subtype":"major","lat":-20.2391,"lng":57.4967,"heading":182,
         "createdAt":"2026-12-30T08:01:12+04:00","expiresAt":"2026-12-30T09:31:12+04:00",
         "confidence":0.82,"confirmations":4,"lastConfirmedAt":"2026-12-30T08:12:40+04:00",
         "text":{"en":"Major accident","fr":"Accident grave"}}
    """.trimIndent()

    private val fix = GpsFix(GeoPoint(-20.2390, 57.4969), accuracyM = 8.0, speedKph = 12.0, atMs = IsoTime.parse("2026-12-30T08:01:10+04:00"))

    private suspend fun expectError(block: suspend () -> Unit): KoltarException {
        try {
            block()
        } catch (e: KoltarException) {
            return e
        }
        fail("expected KoltarException")
        throw AssertionError()
    }

    private fun bodyOf(index: Int = 0): JsonObject = Json.parseToJsonElement(http.requests[index].body!!).jsonObject

    // --- reports ---

    @Test fun reportsInAreaUseTheBboxAndReadIsoTimes() = runTest {
        http.answer(200, """{"generatedAt":"2026-12-30T08:15:00+04:00","reports":[$reportJson]}""")
        val snap = koltar.reports.inArea(BoundingBox(57.3, -20.5, 57.8, -20.0))
        val req = http.requests.single()
        assertEquals(HttpMethod.GET, req.method)
        assertEquals("https://api.test.mu/v1/reports?bbox=57.3,-20.5,57.8,-20.0", req.url)
        assertEquals("application/json", req.headers["Accept"])
        assertEquals("signed-in drivers send their token", "Bearer id-token", req.headers["Authorization"])
        assertEquals(IsoTime.parse("2026-12-30T08:15:00+04:00"), snap.generatedAtMs)
        val r = snap.reports.single()
        assertEquals("r_7Gk2", r.id)
        assertEquals(ReportSubtype.ACCIDENT_MAJOR, r.subtype)
        assertEquals(GeoPoint(-20.2391, 57.4967), r.position)
        assertEquals(182.0, r.headingDeg!!, 0.0)
        assertEquals(4, r.confirmations)
        assertEquals("Accident grave", r.text!!.fr)
        assertEquals(0, snap.skipped)
    }

    @Test fun unknownOrBrokenEntriesAreSkippedNotFatal() = runTest {
        val unknown = """{"id":"x","type":"speed_trap","lat":-20.2,"lng":57.5,"createdAt":"2026-12-30T08:01:12+04:00"}"""
        val badTime = """{"id":"y","type":"jam","subtype":"heavy","lat":-20.2,"lng":57.5,"createdAt":"soon"}"""
        val badLat = """{"id":"z","type":"jam","subtype":"heavy","lat":-200,"lng":57.5,"createdAt":"2026-12-30T08:01:12+04:00"}"""
        http.answer(200, """{"reports":[$reportJson,$unknown,$badTime,$badLat]}""")
        val snap = koltar.reports.inArea(BoundingBox(57.3, -20.5, 57.8, -20.0))
        assertEquals(listOf("r_7Gk2"), snap.reports.map { it.id })
        assertEquals(3, snap.skipped)
        assertNull(snap.generatedAtMs)
    }

    @Test fun alongRouteSendsPolyline6AndReadsDistanceAlong() = runTest {
        val withDistance = reportJson.replace("\"confidence\"", "\"distanceAlongM\":1234,\"confidence\"")
        http.answer(200, """{"generatedAt":"2026-12-30T08:15:00+04:00","reports":[$withDistance]}""")
        val route = listOf(GeoPoint(-20.1609, 57.4989), GeoPoint(-20.2632, 57.4791), GeoPoint(-20.4081, 57.7000))
        val snap = koltar.reports.alongRoute(route, ReportsService.DEFAULT_BUFFER_M)
        val req = http.requests.single()
        assertEquals(HttpMethod.POST, req.method)
        assertEquals("https://api.test.mu/v1/reports/along-route", req.url)
        assertEquals("application/json", req.headers["Content-Type"])
        val body = bodyOf()
        assertEquals(route, Polyline6.decode(body["polyline6"]!!.jsonPrimitive.content))
        assertEquals(60, body["bufferM"]!!.jsonPrimitive.content.toInt())
        assertEquals(1234.0, snap.reports.single().distanceAlongM!!, 0.0)
    }

    @Test fun submitSendsFixClientIdAndDriverTokens() = runTest {
        http.answer(201, """{"ok":true,"report":${reportJson.dropLast(1)},"status":"pending"},"merged":false}""")
        val report = NewReport(
            type = "jam", subtype = "heavy", lat = -20.2391, lng = 57.4967, heading = 182.0,
            fix = FixDto.from(fix), clientId = "6f1c0000-aaaa-4bbb-8ccc-000000000001",
        )
        val result = koltar.reports.submit(report)
        val req = http.requests.single()
        assertEquals("https://api.test.mu/v1/reports", req.url)
        assertEquals("Bearer id-token", req.headers["Authorization"])
        assertEquals("check-token", req.headers["X-Firebase-AppCheck"])
        val body = bodyOf()
        assertEquals(
            setOf("type", "subtype", "lat", "lng", "heading", "fix", "clientId"),
            body.keys,
        )
        val fixJson = body["fix"]!!.jsonObject
        assertEquals(setOf("lat", "lng", "accuracyM", "speedKph", "at"), fixJson.keys)
        assertEquals("2026-12-30T08:01:10+04:00", fixJson["at"]!!.jsonPrimitive.content)
        assertEquals("57.4969", fixJson["lng"]!!.jsonPrimitive.content)
        assertFalse(result.merged)
        assertEquals(ReportStatus.PENDING, result.report.status)
    }

    @Test fun mergedReportIsReadAsAConfirmation() = runTest {
        http.answer(200, """{"ok":true,"report":$reportJson,"merged":true}""")
        val result = koltar.reports.submit(newReport())
        assertTrue(result.merged)
        assertEquals("r_7Gk2", result.report.id)
    }

    @Test fun voteSendsTheFixAndReadsBothAnswers() = runTest {
        http.answer(200, reportJson)
        val updated = koltar.reports.vote("r/1", VoteKind.STILL_THERE, fix)
        assertEquals("https://api.test.mu/v1/reports/r%2F1/votes", http.requests[0].url)
        assertEquals("still_there", bodyOf(0)["vote"]!!.jsonPrimitive.content)
        assertEquals("2026-12-30T08:01:10+04:00", bodyOf(0)["fix"]!!.jsonObject["at"]!!.jsonPrimitive.content)
        assertEquals("r_7Gk2", (updated as VoteResult.Updated).report.id)

        http.answer(200, """{"ok":true,"removed":true}""")
        assertEquals(VoteResult.Removed, koltar.reports.vote("r1", VoteKind.GONE, fix))
        assertEquals("gone", bodyOf(1)["vote"]!!.jsonPrimitive.content)
    }

    // --- errors ---

    @Test fun backendErrorBodyBecomesItsCode() = runTest {
        http.answer(400, """{"ok":false,"error":"stale_fix","message":"Fix is older than 2 minutes"}""")
        val e = expectError { koltar.reports.submit(newReport()) }
        assertEquals("stale_fix", e.code)
        assertEquals("error.stale_fix", e.stringKey)
        assertEquals(400, e.httpStatus)
        assertTrue(e.isPermanent)
        assertEquals(SendOutcome.Rejected("stale_fix", 400), e.toSendOutcome())
    }

    @Test fun throttlingKeepsRetryAfter() = runTest {
        http.answer(429, """{"ok":false,"error":"rate_limited","message":"Slow down"}""", mapOf("retry-after" to "90"))
        val e = expectError { koltar.reports.submit(newReport()) }
        assertEquals(90_000L, e.retryAfterMs)
        assertFalse(e.isPermanent)
        assertEquals(SendOutcome.RetryLater(90_000L), e.toSendOutcome())
    }

    @Test fun statusIsUsedWhenTheBodyHasNoCode() = runTest {
        http.answer(503, "<html>Service Unavailable</html>")
        assertEquals(KoltarException.SERVER, expectError { koltar.warnings.fetch() }.code)
        http.answer(429, "")
        assertEquals(KoltarException.RATE_LIMITED, expectError { koltar.warnings.fetch() }.code)
        http.answer(404, """{"ok":false,"error":"Not Found!"}""")
        assertEquals(KoltarException.BAD_RESPONSE, expectError { koltar.warnings.fetch() }.code)
    }

    @Test fun noAnswerIsNetworkAndTimeoutKeepsItsCode() = runTest {
        http.fail(IllegalStateException("socket closed"))
        val e = expectError { koltar.closures.fetch() }
        assertEquals(KoltarException.NETWORK, e.code)
        assertNull(e.httpStatus)
        assertEquals(SendOutcome.RetryLater(null), e.toSendOutcome())

        http.fail(KoltarException(KoltarException.TIMEOUT))
        assertEquals(KoltarException.TIMEOUT, expectError { koltar.closures.fetch() }.code)
    }

    @Test fun unreadableSuccessIsBadResponseButCountsAsStored() = runTest {
        http.answer(201, "created")
        val e = expectError { koltar.reports.submit(newReport()) }
        assertEquals(KoltarException.BAD_RESPONSE, e.code)
        assertEquals(SendOutcome.Accepted(), e.toSendOutcome())

        http.answer(200, """{"reports":"none"}""")
        assertEquals(KoltarException.BAD_RESPONSE, expectError { koltar.reports.inArea(BoundingBox(57.3, -20.5, 57.8, -20.0)) }.code)
    }

    @Test fun senderMapsOutcomesForTheQueue() = runTest {
        val sender = koltar.reports.sender()
        http.answer(201, """{"ok":true,"report":$reportJson,"merged":false}""")
        assertTrue(sender.send(newReport()) is SendOutcome.Accepted)
        http.answer(400, """{"ok":false,"error":"too_far_from_fix","message":"x"}""")
        assertEquals(SendOutcome.Rejected("too_far_from_fix", 400), sender.send(newReport()))
        http.answer(401, """{"ok":false,"error":"unauthorized","message":"x"}""")
        assertEquals(SendOutcome.RetryLater(null), sender.send(newReport()))
    }

    @Test fun withoutCredentialsNoTokenHeadersAreSent() = runTest {
        val anonymous = Koltar(testConfig, http, null)
        http.answer(201, """{"ok":true,"report":$reportJson,"merged":false}""")
        anonymous.reports.submit(newReport())
        val headers = http.requests.single().headers
        assertNull(headers["Authorization"])
        assertNull(headers["X-Firebase-AppCheck"])
    }

    // --- warnings ---

    @Test fun warningsAreReadWithLevelsAreasAndBothLanguages() = runTest {
        http.answer(200, """
            {"generatedAt":"2026-12-30T08:00:00+04:00","source":"mms-cap","fetchedAt":"2026-12-30T07:58:00+04:00",
             "warnings":[
              {"id":"w_cyclone_mauritius_alvin","kind":"cyclone","level":"class_2","area":"mauritius","system":"ALVIN",
               "issuedAt":"2026-12-30T05:00:00+04:00","expiresAt":null,"severity":"Severe","drivingImpact":"caution",
               "headline":{"en":"Cyclone warning Class II in force","fr":"Avis de cyclone de classe II en vigueur"},
               "advice":{"en":"Stay informed.","fr":"Restez informés."},"sourceUrl":"https://example.org/mms"},
              {"id":"w_rain_rodrigues_20261230","kind":"rain","level":"torrential","area":"rodrigues",
               "headline":{"en":"Torrential rain warning","fr":"Avis de pluies torrentielles"}},
              {"id":"w_swell","kind":"swell","level":"high","area":"mauritius","headline":{"en":"x","fr":"x"}}
             ]}
        """.trimIndent())
        val snap = koltar.warnings.fetch()
        assertEquals("https://api.test.mu/v1/warnings", http.requests.single().url)
        assertTrue(snap.available)
        assertEquals("mms-cap", snap.source)
        assertEquals(2, snap.warnings.size)
        assertEquals(1, snap.skipped)
        val cyclone = snap.warnings[0]
        assertEquals(WarningLevel.CYCLONE_CLASS_2, cyclone.level)
        assertEquals(WarningArea.MAURITIUS, cyclone.area)
        assertEquals(DrivingImpact.CAUTION, cyclone.drivingImpact)
        assertNull(cyclone.expiresAtMs)
        assertEquals("ALVIN", cyclone.system)
        assertEquals(WarningLevel.RAIN_TORRENTIAL, snap.warnings[1].level)
        assertEquals(WarningArea.RODRIGUES, snap.warnings[1].area)
    }

    @Test fun nullSourceMeansWarningsUnavailable() = runTest {
        http.answer(200, """{"generatedAt":"2026-12-30T08:00:00+04:00","source":null,"fetchedAt":null,"warnings":[]}""")
        val snap = koltar.warnings.fetch()
        assertFalse(snap.available)
        assertTrue(snap.warnings.isEmpty())
    }

    // --- closures ---

    @Test fun closuresAreReadAsClosedRingsInLngLatOrder() = runTest {
        http.answer(200, """
            {"type":"FeatureCollection","features":[
              {"type":"Feature","properties":{"id":"r_1","type":"closure","until":null},
               "geometry":{"type":"Polygon","coordinates":[[[57.50,-20.20],[57.51,-20.20],[57.51,-20.21],[57.50,-20.21],[57.50,-20.20]]]}},
              {"type":"Feature","properties":{"id":"adm_2","type":"admin"},
               "geometry":{"type":"Polygon","coordinates":[[[57.60,-20.30],[57.61,-20.30],[57.61,-20.31]]]}},
              {"type":"Feature","properties":{"id":"bad"},"geometry":{"type":"Polygon","coordinates":[[[57.6,-20.3],[57.6,-20.3]]]}},
              {"type":"Feature","properties":{"id":"pt"},"geometry":{"type":"Point","coordinates":[57.6,-20.3]}}
            ]}
        """.trimIndent())
        val areas = koltar.closures.fetch()
        assertEquals("https://api.test.mu/v1/closures.geojson", http.requests.single().url)
        assertEquals(listOf("r_1", "adm_2"), areas.map { it.id })
        assertEquals(GeoPoint(-20.20, 57.50), areas[0].ring.first())
        assertEquals(5, areas[0].ring.size)
        assertEquals("an open ring is closed", areas[1].ring.first(), areas[1].ring.last())
        assertEquals(4, areas[1].ring.size)
    }

    @Test fun apiUrlWithoutTrailingSlashWorksToo() = runTest {
        val k = Koltar(KoltarConfig("https://api.test.mu", "r", "s"), http, null)
        http.answer(200, """{"type":"FeatureCollection","features":[]}""")
        assertTrue(k.closures.fetch().isEmpty())
        assertEquals("https://api.test.mu/v1/closures.geojson", http.requests.single().url)
    }

    private fun newReport() = NewReport(
        type = "jam", subtype = "heavy", lat = -20.2391, lng = 57.4967,
        fix = FixDto.from(fix), clientId = "client-id-0001",
    )

    // --- driver headers on the map reports ---

    @Test fun reportsInAreaWithoutSignInSendNoToken() = runTest {
        val open = Koltar(testConfig, http, null)
        http.answer(200, """{"generatedAt":"2026-12-30T08:15:00+04:00","reports":[]}""")
        open.reports.inArea(BoundingBox(57.3, -20.5, 57.8, -20.0))
        assertNull(http.requests.single().headers["Authorization"])
    }

    @Test fun unconfirmedFixedCameraIsReadAndKeptOutOfRouteWarnings() = runTest {
        val camera = """{"id":"r_cam","type":"camera","subtype":"fixed","lat":-20.1750,"lng":57.5061,
            "createdAt":"2026-12-30T08:01:12+04:00","unconfirmed":true,"confirmationsMissing":2}"""
        http.answer(200, """{"generatedAt":"2026-12-30T08:15:00+04:00","reports":[$camera]}""")
        val r = koltar.reports.inArea(BoundingBox(57.3, -20.5, 57.8, -20.0)).reports.single()
        assertTrue(r.unconfirmed)
        assertEquals(2, r.confirmationsMissing)
        val route = listOf(GeoPoint(-20.1650, 57.5050), GeoPoint(-20.1750, 57.5060), GeoPoint(-20.1850, 57.5070))
        val now = r.createdAtMs + 60_000
        assertTrue(mu.koltar.shared.reports.RouteAlerts().upcoming(route, 500.0, listOf(r.copy(confirmations = 3)), now).isEmpty())
        val confirmed = r.copy(unconfirmed = false, confirmationsMissing = null, confirmations = 3)
        assertEquals(1, mu.koltar.shared.reports.RouteAlerts().upcoming(route, 500.0, listOf(confirmed), now).size)
    }

    @Test fun expiredTokenIsRefreshedAndTheCallTriedOnce() = runTest {
        var calls = 0
        http.respond = {
            calls++
            if (calls == 1) {
                HttpResponse(401, """{"ok":false,"error":"unauthenticated","message":"Sign-in token missing or invalid"}""")
            } else {
                HttpResponse(200, """{"generatedAt":"2026-12-30T08:15:00+04:00","reports":[]}""")
            }
        }
        koltar.reports.inArea(BoundingBox(57.3, -20.5, 57.8, -20.0))
        assertEquals(listOf("unauthenticated"), refreshed)
        assertEquals(2, http.requests.size)
    }

    @Test fun secondFailedAppCheckIsReportedNotRetriedAgain() = runTest {
        http.answer(401, """{"ok":false,"error":"app_check_failed","message":"App Check token missing or invalid"}""")
        val e = expectError { koltar.reports.inArea(BoundingBox(57.3, -20.5, 57.8, -20.0)) }
        assertEquals("app_check_failed", e.code)
        assertEquals(listOf("app_check_failed"), refreshed)
        assertEquals(2, http.requests.size)
    }
}
