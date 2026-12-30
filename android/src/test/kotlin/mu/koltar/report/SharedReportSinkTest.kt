package mu.koltar.report

import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import mu.koltar.model.LatLng
import mu.koltar.shared.DriverCredentials
import mu.koltar.shared.Koltar
import mu.koltar.shared.KoltarConfig
import mu.koltar.shared.KoltarException
import mu.koltar.shared.api.HttpMethod
import mu.koltar.shared.api.HttpRequest
import mu.koltar.shared.api.HttpResponse
import mu.koltar.shared.api.HttpTransport
import mu.koltar.shared.reports.EpochClock
import mu.koltar.shared.reports.InMemoryReportQueueStore
import mu.koltar.shared.reports.ReportQueue
import mu.koltar.shared.reports.ReportSide
import mu.koltar.shared.reports.ReportSubtype
import mu.koltar.shared.time.IsoTime

/** Tokens for tests; the app has none until Firebase is wired. */
private object FakeCredentials : DriverCredentials {
    override suspend fun idToken(): String = "test-id-token"
    override suspend fun appCheckToken(): String = "test-app-check"
    override suspend fun refresh(errorCode: String) = Unit
}

/** Answers the report routes like the backend, or fails like a phone with no signal. */
private class FakeBackend : HttpTransport {
    val requests = mutableListOf<HttpRequest>()
    var offline = false
    var merged = false
    var reject: Pair<Int, String>? = null
    var refineRefusal: String? = null
    private var next = 1

    override suspend fun execute(request: HttpRequest): HttpResponse {
        if (offline) throw IOException("no signal")
        requests += request
        val path = request.url.substringAfter("https://api.test.mu")
        reject?.let { (status, code) -> return HttpResponse(status, """{"ok":false,"error":"$code","message":"no"}""") }
        return when {
            request.method == HttpMethod.POST && path == "/v1/reports" -> {
                val type = Regex(""""type":"([a-z_]+)"""").find(request.body!!)!!.groupValues[1]
                HttpResponse(200, """{"ok":true,"merged":$merged,"report":${report("rep-${next++}", type)}}""")
            }
            request.method == HttpMethod.PATCH -> {
                refineRefusal?.let { return HttpResponse(409, """{"ok":false,"error":"$it","message":"no"}""") }
                HttpResponse(200, """{"ok":true,"changed":true,"report":${report(path.substringAfterLast('/'), "closure")}}""")
            }
            request.method == HttpMethod.POST && path.endsWith("/votes") -> HttpResponse(200, """{"ok":true,"removed":true}""")
            request.method == HttpMethod.DELETE -> HttpResponse(200, """{"ok":true,"withdrawn":true}""")
            else -> HttpResponse(404, """{"ok":false,"error":"not_found","message":"no"}""")
        }
    }

    private fun report(id: String, type: String): String {
        val now = IsoTime.format(System.currentTimeMillis())
        return """{"id":"$id","type":"$type","lat":-20.2,"lng":57.5,"createdAt":"$now","receivedAt":"$now"}"""
    }

    fun paths() = requests.map { "${it.method} ${it.url.substringAfter("https://api.test.mu")}" }
}

class SharedReportSinkTest {
    private val backend = FakeBackend()
    private val koltar = Koltar(KoltarConfig("https://api.test.mu", "https://route.test.mu", "https://search.test.mu"), backend, FakeCredentials)
    private val clock = { System.currentTimeMillis() }
    private val queue = ReportQueue(InMemoryReportQueueStore(), EpochClock { clock() })
    private val sink = SharedReportSink(koltar.reports, queue, clock)
    private val fix = ReportFix(LatLng(-20.2, 57.5), headingDegrees = 90f, accuracyMetres = 8.0, ageMs = 1_000)

    @Test fun theFirstTapSendsTheTypeAlone() = runTest {
        val receipt = sink.send(OutgoingReport(SheetReport.JAM, fix))
        assertFalse(receipt.queued)
        val body = backend.requests.single().body!!
        assertTrue(""""type":"jam"""" in body, body)
        assertFalse("subtype" in body, body)
        assertFalse("side" in body, body)
        assertTrue(queue.pending().isEmpty())
    }

    @Test fun aChoiceRefinesTheReportOnTheServer() = runTest {
        val receipt = sink.send(OutgoingReport(SheetReport.CLOSED, fix))
        sink.refine(receipt, null, ReportSide.BOTH)
        assertEquals(listOf("POST /v1/reports", "PATCH /v1/reports/rep-1"), backend.paths())
        assertEquals("""{"side":"both"}""", backend.requests.last().body)
    }

    @Test fun aQueuedReportIsRefinedOnceItHasAServerId() = runTest {
        backend.offline = true
        val receipt = sink.send(OutgoingReport(SheetReport.JAM, fix))
        assertTrue(receipt.queued)
        sink.refine(receipt, ReportSubtype.JAM_HEAVY, null)
        assertTrue(backend.requests.isEmpty())
        backend.offline = false
        queue.retryNow()
        val result = sink.flush()
        assertEquals(1, result.submitted.size)
        assertEquals(listOf("POST /v1/reports", "PATCH /v1/reports/rep-1"), backend.paths())
        assertEquals("""{"subtype":"heavy"}""", backend.requests.last().body)
    }

    @Test fun theQueueRefusesWhatTheServerWould() = runTest {
        val poor = assertFailsWith<ReportSendException> { sink.send(OutgoingReport(SheetReport.JAM, fix.copy(accuracyMetres = 500.0))) }
        assertEquals("poor_accuracy", poor.code)
        val outside = assertFailsWith<ReportSendException> {
            sink.send(OutgoingReport(SheetReport.JAM, fix.copy(position = LatLng(3.1, 101.7))))
        }
        assertEquals("out_of_area", outside.code)
        sink.send(OutgoingReport(SheetReport.POLICE, fix))
        val again = assertFailsWith<ReportSendException> { sink.send(OutgoingReport(SheetReport.POLICE, fix)) }
        assertEquals("report_cooldown", again.code)
        assertTrue(again.retryAtMs!! > System.currentTimeMillis())
    }

    @Test fun aServerRefusalComesBackWithItsCode() = runTest {
        backend.reject = 400 to "too_far_from_fix"
        val e = assertFailsWith<ReportSendException> { sink.send(OutgoingReport(SheetReport.HAZARD, fix)) }
        assertEquals("too_far_from_fix", e.code)
        assertTrue(queue.pending().isEmpty())
    }

    @Test fun aRefineRefusalComesBackWithItsCode() = runTest {
        val receipt = sink.send(OutgoingReport(SheetReport.ACCIDENT, fix))
        backend.refineRefusal = "edit_window_closed"
        val e = assertFailsWith<KoltarException> { sink.refine(receipt, ReportSubtype.ACCIDENT_MAJOR, null) }
        assertEquals("edit_window_closed", e.code)
    }

    @Test fun undoWithdrawsTheDriversOwnReport() = runTest {
        val own = sink.send(OutgoingReport(SheetReport.JAM, fix))
        assertTrue(own.editableUntilMs != null, "the bar gets the edit deadline")
        sink.undo(own)
        assertEquals(listOf("POST /v1/reports", "DELETE /v1/reports/rep-1"), backend.paths())
        assertEquals(null, backend.requests.last().body)
    }

    @Test fun undoOfAMergedUploadWithdrawsOnlyItsConfirmation() = runTest {
        backend.merged = true
        val merged = sink.send(OutgoingReport(SheetReport.FLOOD, fix))
        sink.refine(merged, ReportSubtype.FLOOD_IMPASSABLE, null)
        sink.undo(merged)
        assertEquals(
            listOf("POST /v1/reports", "DELETE /v1/reports/rep-1"),
            backend.paths(),
            "no refine of another driver's report, and the DELETE names the report it merged into",
        )
    }

    @Test fun anUndoneQueuedReportIsNeverSent() = runTest {
        backend.offline = true
        val receipt = sink.send(OutgoingReport(SheetReport.JAM, fix))
        sink.refine(receipt, ReportSubtype.JAM_HEAVY, null)
        sink.undo(receipt)
        backend.offline = false
        queue.retryNow()
        sink.flush()
        assertTrue(backend.paths().isEmpty(), "dropped from the queue before it went")
    }

    @Test fun theFixIsDatedFromItsAge() {
        val gps = SharedReportSink.gpsFix(fix.copy(accuracyMetres = null), nowMs = 10_000L)
        assertEquals(9_000L, gps.atMs)
        assertTrue(gps.accuracyM.isNaN(), "an unknown accuracy is refused by the queue")
        assertEquals(-20.2, gps.position.lat)
        assertEquals(57.5, gps.position.lon)
    }
}
