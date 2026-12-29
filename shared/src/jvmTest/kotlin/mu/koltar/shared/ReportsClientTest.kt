package mu.koltar.shared

import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mu.koltar.shared.api.ApiResult
import mu.koltar.shared.api.HttpMethod
import mu.koltar.shared.api.HttpRequest
import mu.koltar.shared.api.HttpResponse
import mu.koltar.shared.api.HttpTransport
import mu.koltar.shared.api.NewReport
import mu.koltar.shared.api.ReportsClient
import mu.koltar.shared.api.VoteKind
import mu.koltar.shared.api.WarningKind
import mu.koltar.shared.api.asReportSender
import mu.koltar.shared.api.encodePathSegment
import mu.koltar.shared.api.toSendOutcome
import mu.koltar.shared.geo.BoundingBox
import mu.koltar.shared.geo.GeoPoint
import mu.koltar.shared.reports.ReportType
import mu.koltar.shared.reports.SendOutcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ReportsClientTest {
    private class FakeTransport : HttpTransport {
        val requests = mutableListOf<HttpRequest>()
        var respond: (HttpRequest) -> HttpResponse = { HttpResponse(200, "{}") }

        override suspend fun execute(request: HttpRequest): HttpResponse {
            requests += request
            return respond(request)
        }

        fun answer(status: Int, body: String, headers: Map<String, String> = emptyMap()) {
            respond = { HttpResponse(status, body, headers) }
        }
    }

    private val http = FakeTransport()
    private val client = ReportsClient("https://api.test.mu/", http)

    private val reportJson =
        """{"id":"r1","type":"jam","lat":-20.16,"lon":57.5,"created_at":1000,"last_confirmed_at":2000,""" +
            """"still_there":3,"gone":1,"heading":180.0}"""

    private val newReport = NewReport("flood", -20.25, 57.48, heading = null, clientReportId = "c-1")

    private fun <T> ok(result: ApiResult<T>): T {
        if (result !is ApiResult.Ok) fail("expected Ok, got $result")
        return (result as ApiResult.Ok<T>).value
    }

    // --- fetchReports ---

    @Test fun fetchReportsSendsGetWithBboxAndAcceptHeader() = runTest {
        http.answer(200, """{"reports":[],"server_time":5}""")
        client.fetchReports(BoundingBox(57.3, -20.5, 57.8, -20.0))
        val req = http.requests.single()
        assertEquals(HttpMethod.GET, req.method)
        assertEquals("https://api.test.mu/v1/reports?bbox=57.3,-20.5,57.8,-20.0", req.url)
        assertEquals("application/json", req.headers["Accept"])
        assertNull(req.headers["Content-Type"])
        assertNull(req.body)
    }

    @Test fun fetchReportsReadsReportsAndServerTime() = runTest {
        http.answer(200, """{"reports":[$reportJson],"server_time":99,"extra":"ignored"}""")
        val snap = ok(client.fetchReports(BoundingBox(57.3, -20.5, 57.8, -20.0)))
        assertEquals(99L, snap.serverTimeMs)
        assertEquals(0, snap.skipped)
        val r = snap.reports.single()
        assertEquals("r1", r.id)
        assertEquals(ReportType.JAM, r.type)
        assertEquals(GeoPoint(-20.16, 57.5), r.position)
        assertEquals(1000L, r.createdAtMs)
        assertEquals(2000L, r.lastConfirmedAtMs)
        assertEquals(3, r.stillThere)
        assertEquals(1, r.gone)
        assertEquals(180.0, r.headingDeg!!, 0.0)
    }

    @Test fun fetchReportsSkipsUnknownTypesAndBrokenEntries() = runTest {
        val unknownType = reportJson.replace("\"jam\"", "\"speed_camera\"").replace("r1", "r2")
        val badLat = reportJson.replace("-20.16", "200.0").replace("r1", "r3")
        val missingId = """{"type":"jam","lat":-20.1,"lon":57.5,"created_at":1,"last_confirmed_at":1}"""
        val notObject = "42"
        http.answer(200, """{"reports":[$reportJson,$unknownType,$badLat,$missingId,$notObject],"server_time":1}""")
        val snap = ok(client.fetchReports(BoundingBox(57.3, -20.5, 57.8, -20.0)))
        assertEquals(listOf("r1"), snap.reports.map { it.id })
        assertEquals(4, snap.skipped)
    }

    @Test fun fetchReportsDefaultsOptionalFields() = runTest {
        http.answer(200, """{"reports":[{"id":"x","type":"police","lat":-20.1,"lon":57.5,"created_at":1,"last_confirmed_at":2}],"server_time":3}""")
        val r = ok(client.fetchReports(BoundingBox(57.3, -20.5, 57.8, -20.0))).reports.single()
        assertEquals(0, r.stillThere)
        assertEquals(0, r.gone)
        assertNull(r.headingDeg)
    }

    @Test fun fetchReportsWithMalformedBodiesIsBadBody() = runTest {
        val bodies = listOf(
            "not json",
            "",
            "{\"reports\":[",
            "[]",
            """{"server_time":1}""",
            """{"reports":{},"server_time":1}""",
            """{"reports":[]}""",
            """{"reports":[],"server_time":"soon"}""",
        )
        for (b in bodies) {
            http.answer(200, b)
            val result = client.fetchReports(BoundingBox(57.3, -20.5, 57.8, -20.0))
            assertTrue("body <$b> gave $result", result is ApiResult.BadBody)
        }
    }

    // --- submit ---

    @Test fun submitPostsSnakeCaseJsonWithoutNullHeading() = runTest {
        http.answer(201, reportJson)
        client.submit(newReport)
        val req = http.requests.single()
        assertEquals(HttpMethod.POST, req.method)
        assertEquals("https://api.test.mu/v1/reports", req.url)
        assertEquals("application/json", req.headers["Content-Type"])
        val body = Json.parseToJsonElement(req.body!!).jsonObject
        assertEquals(setOf("type", "lat", "lon", "client_report_id"), body.keys)
        assertEquals("flood", body["type"]!!.jsonPrimitive.content)
        assertEquals("c-1", body["client_report_id"]!!.jsonPrimitive.content)
    }

    @Test fun submitSendsHeadingWhenKnown() = runTest {
        http.answer(201, reportJson)
        client.submit(newReport.copy(heading = 90.5))
        val body = Json.parseToJsonElement(http.requests.single().body!!) as JsonObject
        assertEquals("90.5", body["heading"]!!.jsonPrimitive.content)
    }

    @Test fun submitReturnsTheStoredReport() = runTest {
        http.answer(200, reportJson)
        assertEquals("r1", ok(client.submit(newReport)).id)
    }

    @Test fun submitAnsweredWithUnknownTypeOrBadJsonIsBadBody() = runTest {
        http.answer(200, reportJson.replace("\"jam\"", "\"mystery\""))
        assertTrue(client.submit(newReport) is ApiResult.BadBody)
        http.answer(200, "{\"id\":\"r1\"}")
        assertTrue(client.submit(newReport) is ApiResult.BadBody)
        http.answer(200, reportJson.replace("-20.16", "-95.0"))
        assertTrue(client.submit(newReport) is ApiResult.BadBody)
        http.answer(200, "<html>")
        assertTrue(client.submit(newReport) is ApiResult.BadBody)
    }

    // --- errors ---

    @Test fun nonSuccessStatusIsHttpErrorWithBody() = runTest {
        http.answer(503, "maintenance")
        val result = client.submit(newReport)
        assertEquals(ApiResult.HttpError(503, "maintenance", null), result)
        assertFalse((result as ApiResult.HttpError).isPermanent)
    }

    @Test fun permanentAndTemporaryStatuses() {
        for (s in listOf(400, 403, 404, 409, 410, 413, 422, 499)) {
            assertTrue("$s", ApiResult.HttpError(s).isPermanent)
        }
        for (s in listOf(401, 408, 425, 429, 500, 502, 503, 504, 302, 100)) {
            assertFalse("$s", ApiResult.HttpError(s).isPermanent)
        }
    }

    @Test fun retryAfterSecondsIsRead() = runTest {
        http.answer(429, "", mapOf("retry-after" to " 30 "))
        assertEquals(30_000L, (client.submit(newReport) as ApiResult.HttpError).retryAfterMs)
        http.answer(429, "", mapOf("Retry-After" to "Wed, 21 Oct 2026 07:28:00 GMT"))
        assertNull((client.submit(newReport) as ApiResult.HttpError).retryAfterMs)
        http.answer(429, "", mapOf("Retry-After" to "-5"))
        assertNull((client.submit(newReport) as ApiResult.HttpError).retryAfterMs)
    }

    @Test fun transportFailureIsNetworkError() = runTest {
        http.respond = { throw IllegalStateException("no route to host") }
        assertEquals(ApiResult.NetworkError("no route to host"), client.fetchWarnings())
        http.respond = { throw RuntimeException() }
        assertTrue(client.fetchWarnings() is ApiResult.NetworkError)
    }

    @Test fun cancellationIsNotSwallowed() = runTest {
        http.respond = { throw CancellationException("stopped") }
        try {
            client.fetchWarnings()
            fail("expected cancellation")
        } catch (e: CancellationException) {
            assertEquals("stopped", e.message)
        }
    }

    @Test fun extraHeadersAreSentAndCanChange() = runTest {
        var token = "a"
        val c = ReportsClient("https://api.test.mu", http) { mapOf("Authorization" to "Bearer $token") }
        http.answer(200, """{"warnings":[]}""")
        c.fetchWarnings()
        token = "b"
        c.fetchWarnings()
        assertEquals(listOf("Bearer a", "Bearer b"), http.requests.map { it.headers["Authorization"] })
        assertEquals("https://api.test.mu/v1/warnings", http.requests[0].url)
    }

    // --- vote ---

    @Test fun votePostsToEncodedPath() = runTest {
        http.answer(200, reportJson)
        client.vote("r 1/é", VoteKind.STILL_THERE)
        client.vote("r1", VoteKind.GONE)
        assertEquals("https://api.test.mu/v1/reports/r%201%2F%C3%A9/votes", http.requests[0].url)
        assertEquals("""{"vote":"still_there"}""", http.requests[0].body)
        assertEquals("https://api.test.mu/v1/reports/r1/votes", http.requests[1].url)
        assertEquals("""{"vote":"gone"}""", http.requests[1].body)
        assertEquals(HttpMethod.POST, http.requests[1].method)
    }

    @Test fun voteReturnsUpdatedCounts() = runTest {
        http.answer(200, reportJson)
        assertEquals(3, ok(client.vote("r1", VoteKind.STILL_THERE)).stillThere)
    }

    @Test(expected = IllegalArgumentException::class)
    fun voteWithBlankIdIsRefused() = runTest {
        client.vote(" ", VoteKind.GONE)
    }

    @Test fun pathSegmentEncoding() {
        assertEquals("abc-_.~123", encodePathSegment("abc-_.~123"))
        assertEquals("%2E%2E", encodePathSegment(".."))
        assertEquals("%2E", encodePathSegment("."))
        assertEquals("a%3Fb%23c%25", encodePathSegment("a?b#c%"))
        assertEquals("", encodePathSegment(""))
    }

    // --- warnings ---

    @Test fun fetchWarningsReadsKnownKindsAndSkipsOthers() = runTest {
        http.answer(
            200,
            """{"warnings":[
                {"id":"w1","kind":"cyclone","cyclone_class":2,"title_en":"Class 2","title_fr":"Classe 2","issued_at":10,"expires_at":20},
                {"id":"w2","kind":"heavy_rain","title_en":"Heavy rain","title_fr":"Fortes pluies","issued_at":11},
                {"id":"w3","kind":"tsunami","title_en":"t","title_fr":"t","issued_at":12},
                {"id":"w4","kind":"torrential_rain"}
            ]}""",
        )
        val snap = ok(client.fetchWarnings())
        assertEquals(listOf("w1", "w2"), snap.warnings.map { it.id })
        assertEquals(2, snap.skipped)
        assertEquals(WarningKind.CYCLONE, snap.warnings[0].kind)
        assertEquals(2, snap.warnings[0].cycloneClass)
        assertEquals(20L, snap.warnings[0].expiresAt)
        assertNull(snap.warnings[1].cycloneClass)
        assertNull(snap.warnings[1].expiresAt)
        assertEquals("Fortes pluies", snap.warnings[1].titleFr)
    }

    @Test fun fetchWarningsWithMalformedBodyIsBadBody() = runTest {
        http.answer(200, """{"warnings":null}""")
        assertTrue(client.fetchWarnings() is ApiResult.BadBody)
        http.answer(200, "{")
        assertTrue(client.fetchWarnings() is ApiResult.BadBody)
    }

    // --- queue adapter ---

    @Test fun resultsMapToQueueOutcomes() {
        assertEquals(SendOutcome.Accepted, ApiResult.Ok(1).toSendOutcome())
        assertEquals(SendOutcome.Accepted, ApiResult.BadBody("x").toSendOutcome())
        assertEquals(SendOutcome.RetryLater(), ApiResult.NetworkError("x").toSendOutcome())
        assertEquals(SendOutcome.RetryLater(), ApiResult.HttpError(500).toSendOutcome())
        assertEquals(SendOutcome.RetryLater(7_000), ApiResult.HttpError(429, retryAfterMs = 7_000).toSendOutcome())
        assertEquals(SendOutcome.RetryLater(), ApiResult.HttpError(401).toSendOutcome())
        assertEquals(SendOutcome.Rejected(422), ApiResult.HttpError(422).toSendOutcome())
    }

    @Test fun senderSubmitsThroughClient() = runTest {
        http.answer(201, reportJson)
        assertEquals(SendOutcome.Accepted, client.asReportSender().send(newReport))
        assertEquals("https://api.test.mu/v1/reports", http.requests.single().url)
    }
}
