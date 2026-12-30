package mu.koltar.shared

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mu.koltar.shared.api.ApiClient
import mu.koltar.shared.api.FixDto
import mu.koltar.shared.api.HttpMethod
import mu.koltar.shared.api.NewReport
import mu.koltar.shared.api.ReportDto
import mu.koltar.shared.geo.GeoPoint
import mu.koltar.shared.i18n.nameKey
import mu.koltar.shared.reports.EnqueueResult
import mu.koltar.shared.reports.EpochClock
import mu.koltar.shared.reports.GpsFix
import mu.koltar.shared.reports.InMemoryReportQueueStore
import mu.koltar.shared.reports.Report
import mu.koltar.shared.reports.ReportFreshness
import mu.koltar.shared.reports.ReportQueue
import mu.koltar.shared.reports.ReportQueuePolicy
import mu.koltar.shared.reports.ReportRefusal
import mu.koltar.shared.reports.ReportSender
import mu.koltar.shared.reports.ReportSide
import mu.koltar.shared.reports.ReportSubtype
import mu.koltar.shared.reports.ReportType
import mu.koltar.shared.reports.RouteAlerts
import mu.koltar.shared.reports.SendOutcome
import mu.koltar.shared.time.IsoTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class OneTapReportsTest {
    private val minute = 60_000L
    private var now = IsoTime.parse("2026-12-30T08:01:12+04:00")
    private val clock = EpochClock { now }

    private val http = FakeTransport()
    private val credentials = object : DriverCredentials {
        override suspend fun idToken() = "id-token"
        override suspend fun appCheckToken() = "check-token"
        override suspend fun refresh(errorCode: String) = Unit
    }
    private val koltar = Koltar(testConfig, http, credentials).also { it.reports.clock = clock }

    private val portLouis = GeoPoint(-20.1609, 57.5012)
    private fun fix() = GpsFix(portLouis, accuracyM = 8.0, speedKph = 30.0, atMs = now)

    private fun reportJson(type: String, subtype: String?, extra: String = ""): String {
        val sub = if (subtype == null) "" else ",\"subtype\":\"$subtype\""
        return "{\"id\":\"r_1\",\"type\":\"$type\"$sub,\"lat\":-20.1609,\"lng\":57.5012,\"heading\":90," +
            "\"createdAt\":\"2026-12-30T08:01:10+04:00\",\"expiresAt\":\"2026-12-30T08:31:10+04:00\"$extra}"
    }

    private fun bodyOf(index: Int = 0): JsonObject = Json.parseToJsonElement(http.requests[index].body!!).jsonObject

    private suspend fun expectError(block: suspend () -> Unit): KoltarException {
        try {
            block()
        } catch (e: KoltarException) {
            return e
        }
        fail("expected KoltarException")
        throw AssertionError()
    }

    // --- types without a subtype ---

    @Test fun eachTypeHasALifeWithoutASubtype() {
        val expected = mapOf(
            ReportType.JAM to 30, ReportType.POLICE to 60, ReportType.ACCIDENT to 90, ReportType.HAZARD to 120,
            ReportType.FLOOD to 180, ReportType.CLOSURE to 360, ReportType.TRAFFIC_LIGHT to 720, ReportType.CAMERA to 120,
        )
        for (t in ReportType.entries) assertEquals(t.name, expected.getValue(t), t.lifetimeMinutes(null))
        assertEquals(30 * 24 * 60, ReportType.CAMERA.lifetimeMinutes(ReportSubtype.CAMERA_FIXED))
    }

    @Test fun aReportWithoutSubtypeBehavesAsTheBackendSays() {
        fun bare(type: ReportType, confirmations: Int = 0) =
            Report("r", type, null, portLouis, createdAtMs = now, expiresAtMs = now + 60 * minute, confirmations = confirmations)

        assertEquals(ReportSubtype.POLICE_VISIBLE, bare(ReportType.POLICE).behavesAs)
        assertEquals(ReportSubtype.TRAFFIC_LIGHT_NOT_WORKING, bare(ReportType.TRAFFIC_LIGHT).behavesAs)
        assertNull(bare(ReportType.JAM).behavesAs)
        assertTrue("a closure still closes the road", bare(ReportType.CLOSURE).affectsRouting)
        assertFalse("a flood with no subtype only warns", bare(ReportType.FLOOD).affectsRouting)
        // A camera with no subtype is a mobile check: shown at once, unlike a fixed camera.
        assertEquals(0, bare(ReportType.CAMERA).confirmationsToShow)
        assertTrue(ReportFreshness.isVisible(bare(ReportType.CAMERA), now))
        val fixed = bare(ReportType.CAMERA).copy(subtype = ReportSubtype.CAMERA_FIXED)
        assertFalse(ReportFreshness.isVisible(fixed, now))
        assertEquals("report.jam", bare(ReportType.JAM).nameKey)
        assertEquals("report.camera.fixed", fixed.nameKey)
    }

    @Test fun hazardsHaveTheNewSubtypes() {
        assertEquals(
            listOf("object", "pothole", "stopped_vehicle", "animal", "oil", "roadworks", "fog", "slippery", "blocked_lane"),
            ReportType.HAZARD.subtypes.map { it.wireId },
        )
        assertEquals(120, ReportSubtype.HAZARD_FOG.lifetimeMinutes)
    }

    @Test fun sidesArePoliceEitherWayAccidentsOtherSideAndClosuresAnyWay() {
        assertEquals(listOf(ReportSide.MY_SIDE, ReportSide.OTHER_SIDE), ReportType.POLICE.sides)
        assertEquals(listOf(ReportSide.OTHER_SIDE), ReportType.ACCIDENT.sides)
        assertEquals(listOf(ReportSide.MY_SIDE, ReportSide.OTHER_SIDE, ReportSide.BOTH), ReportType.CLOSURE.sides)
        assertFalse(ReportType.ACCIDENT.accepts(ReportSide.MY_SIDE))
        assertFalse(ReportType.POLICE.accepts(ReportSide.BOTH))
        assertTrue(ReportType.ACCIDENT.accepts(null as ReportSide?))
        for (t in ReportType.entries - ReportType.POLICE - ReportType.ACCIDENT - ReportType.CLOSURE) {
            assertFalse(t.name, t.accepts(ReportSide.OTHER_SIDE))
        }
        assertEquals(ReportSide.OTHER_SIDE, ReportSide.fromWireId("other_side"))
        assertNull(ReportSide.fromWireId("left"))
    }

    @Test fun anOtherSideReportAppliesToTheOppositeDirection() {
        // A straight route north; the police reporter was driving south and saw it on the other side.
        val route = listOf(GeoPoint(-20.20, 57.50), GeoPoint(-20.19, 57.50), GeoPoint(-20.18, 57.50))
        val at = GeoPoint(-20.1955, 57.50)
        val base = Report("p", ReportType.POLICE, null, at, createdAtMs = now, expiresAtMs = now + 60 * minute, headingDeg = 180.0)
        val otherSide = base.copy(side = ReportSide.OTHER_SIDE)
        assertEquals(0.0, otherSide.appliesToHeadingDeg!!, 1e-9)
        val alerts = RouteAlerts()
        assertTrue("a south-bound report on my side is skipped", alerts.upcoming(route, 0.0, listOf(base), now).isEmpty())
        assertEquals(listOf("p"), alerts.upcoming(route, 0.0, listOf(otherSide), now).map { it.report.id })
    }

    // --- reading answers ---

    @Test fun answersWithoutSubtypeAreReadWithTheTypeLife() {
        val missing = ApiClient.json.decodeFromString(ReportDto.serializer(), reportJson("jam", null).replace(""","expiresAt":"2026-12-30T08:31:10+04:00"""", ""))
        val r = missing.toReport()!!
        assertEquals(ReportType.JAM, r.type)
        assertNull(r.subtype)
        assertEquals(30 * minute, r.expiresAtMs - r.createdAtMs)

        val explicitNull = ApiClient.json.decodeFromString(ReportDto.serializer(), reportJson("jam", null, ""","subtype":null"""))
        assertNull(explicitNull.toReport()!!.subtype)

        val unknown = ApiClient.json.decodeFromString(ReportDto.serializer(), reportJson("hazard", "lava"))
        assertNull("an unknown subtype is skipped, not read as none", unknown.toReport())
    }

    @Test fun sideAndReceivedAtAreRead() {
        val police = ApiClient.json.decodeFromString(
            ReportDto.serializer(),
            reportJson("police", null, ""","side":"other_side","receivedAt":"2026-12-30T08:01:12+04:00""""),
        ).toReport()!!
        assertEquals(ReportSide.OTHER_SIDE, police.side)
        assertEquals(now, police.receivedAtMs)
        assertEquals(now + 60_000, police.refinableUntilMs)
        assertTrue(police.isRefinable(now + 60_000))
        assertFalse(police.isRefinable(now + 60_001))

        val jam = ApiClient.json.decodeFromString(ReportDto.serializer(), reportJson("jam", "heavy", ""","side":"other_side"""")).toReport()!!
        assertNull("only police and accidents have a side", jam.side)
        assertFalse(jam.isRefinable(now))
    }

    @Test fun serverEditDeadlineWinsOverReceivedAtPlusSixtySeconds() {
        val r = ApiClient.json.decodeFromString(
            ReportDto.serializer(),
            reportJson("police", null, ""","receivedAt":"2026-12-30T08:01:12+04:00","editableUntil":"2026-12-30T08:02:05+04:00""""),
        ).toReport()!!
        assertEquals(now + 53_000, r.refinableUntilMs)
        assertTrue(r.isRefinable(now + 53_000))
        assertFalse(r.isRefinable(now + 53_001))
    }

    // --- queue ---

    @Test fun theQueueSendsATypeAloneAndLeavesSubtypeOutOfTheBody() = runTest {
        val queue = ReportQueue(InMemoryReportQueueStore(), clock, { "client-0001" }, ReportQueuePolicy())
        val queued = queue.enqueue(ReportType.JAM, null, portLouis, 90.0, fix()) as EnqueueResult.Queued
        assertNull(queued.item.report.subtype)
        val json = ApiClient.json.encodeToString(NewReport.serializer(), queued.item.report)
        val obj = Json.parseToJsonElement(json).jsonObject
        assertEquals("jam", obj["type"]!!.jsonPrimitive.content)
        assertFalse(obj.containsKey("subtype"))
        assertFalse(obj.containsKey("side"))
    }

    @Test fun theQueueCarriesTheSideAndRefusesOneTheTypeDoesNotTake() = runTest {
        val queue = ReportQueue(InMemoryReportQueueStore(), clock, { "client-${now}" }, ReportQueuePolicy())
        val police = queue.enqueue(ReportType.POLICE, null, portLouis, 90.0, fix(), side = ReportSide.OTHER_SIDE) as EnqueueResult.Queued
        assertEquals("other_side", police.item.report.side)
        assertEquals(
            EnqueueResult.Refused(ReportRefusal.InvalidSide),
            queue.enqueue(ReportType.ACCIDENT, null, portLouis, 90.0, fix(), side = ReportSide.MY_SIDE),
        )
        assertEquals(
            EnqueueResult.Refused(ReportRefusal.InvalidSide),
            queue.enqueue(ReportType.JAM, ReportSubtype.JAM_HEAVY, portLouis, 90.0, fix(), side = ReportSide.OTHER_SIDE),
        )
        assertEquals(
            EnqueueResult.Refused(ReportRefusal.InvalidSubtype),
            queue.enqueue(ReportType.JAM, ReportSubtype.HAZARD_FOG, portLouis, 90.0, fix()),
        )
    }

    @Test fun aWaitingReportWithoutSubtypeExpiresWithItsTypeLife() = runTest {
        var n = 0
        val store = InMemoryReportQueueStore()
        val queue = ReportQueue(store, clock, { "client-${++n}" }, ReportQueuePolicy())
        queue.enqueue(ReportType.JAM, null, portLouis, null, fix())
        queue.enqueue(ReportType.HAZARD, null, portLouis, null, fix())
        now += 30 * minute
        val result = queue.flush(ReportSender { SendOutcome.RetryLater() })
        assertEquals(listOf("client-1"), result.expired.map { it.clientId })
        assertEquals(listOf("client-2"), queue.pending().map { it.clientId })
    }

    @Test fun camerasWaitFiveMinutesBetweenReports() = runTest {
        var n = 0
        val queue = ReportQueue(InMemoryReportQueueStore(), clock, { "client-${++n}" }, ReportQueuePolicy())
        assertTrue(queue.enqueue(ReportType.CAMERA, null, portLouis, null, fix()) is EnqueueResult.Queued)
        now += 4 * minute
        val refused = queue.enqueue(ReportType.CAMERA, ReportSubtype.CAMERA_MOBILE, portLouis, null, fix()) as EnqueueResult.Refused
        assertEquals(ReportRefusal.TooSoon(ReportType.CAMERA, minute), refused.reason)
    }

    @Test fun theQueueRetriesAtRetryAtWhenThePhoneClockAgrees() = runTest {
        var n = 0
        val queue = ReportQueue(InMemoryReportQueueStore(), clock, { "client-${++n}" }, ReportQueuePolicy())
        queue.enqueue(ReportType.JAM, null, portLouis, null, fix())
        // retryAt 3 s before now + Retry-After: the server's moment is used.
        val result = queue.flush(ReportSender { SendOutcome.RetryLater(afterMs = 118_000, atMs = now + 115_000) })
        assertEquals(now + 115_000, result.retrying.single().nextAttemptAtMs)
    }

    @Test fun theQueueFallsBackToRetryAfterWhenThePhoneClockIsOff() = runTest {
        var n = 0
        val queue = ReportQueue(InMemoryReportQueueStore(), clock, { "client-${++n}" }, ReportQueuePolicy())
        queue.enqueue(ReportType.JAM, null, portLouis, null, fix())
        // The phone is 10 minutes slow: retryAt reads 10 minutes too late.
        val result = queue.flush(ReportSender { SendOutcome.RetryLater(afterMs = 118_000, atMs = now + 718_000) })
        assertEquals(now + 118_000, result.retrying.single().nextAttemptAtMs)
    }

    @Test fun retryMomentPrefersASaneRetryAt() {
        val t = 1_000_000L
        assertEquals(t + 60_000, KoltarException.retryMoment(t, retryAtMs = t + 60_000, retryAfterMs = 61_000))
        assertEquals("long past", t + 61_000, KoltarException.retryMoment(t, retryAtMs = t - 3_600_000, retryAfterMs = 61_000))
        assertEquals("disagrees", t + 61_000, KoltarException.retryMoment(t, retryAtMs = t + 30 * 60_000, retryAfterMs = 61_000))
        assertEquals("no header", t + 60_000, KoltarException.retryMoment(t, retryAtMs = t + 60_000, retryAfterMs = null))
        assertNull("far ahead, no header", KoltarException.retryMoment(t, retryAtMs = t + 5 * 3_600_000L, retryAfterMs = null))
        assertNull(KoltarException.retryMoment(t, null, null))
    }

    @Test fun bothTooManyRequestsAnswersCarryRetryAt() = runTest {
        for (code in listOf("report_cooldown", "rate_limited")) {
            http.answer(
                429,
                """{"ok":false,"error":"$code","message":"x","retryAt":"2026-12-30T08:03:10+04:00"}""",
                mapOf("Retry-After" to "118"),
            )
            val e = expectError { koltar.reports.submit(newReport()) }
            assertEquals(code, e.code)
            assertEquals(118_000L, e.retryAfterMs)
            assertEquals(now + 118_000, e.retryAtMs)
            assertEquals(now + 118_000, e.retryAtOrNull(now))
            assertEquals(118_000L, e.retryDelayMs(now))
        }
        val outcome = koltar.reports.sender().send(newReport())
        assertEquals(SendOutcome.RetryLater(afterMs = 118_000, atMs = now + 118_000), outcome)
    }

    // --- submit and refine ---

    private fun newReport(subtype: String? = null, type: String = "jam") = NewReport(
        type = type, subtype = subtype, lat = -20.1609, lng = 57.5012, fix = FixDto.from(fix()), clientId = "client-id-0001",
    )

    @Test fun aSubmittedReportCanBeRefinedForSixtySecondsFromItsSending() = runTest {
        http.answer(201, """{"ok":true,"report":${reportJson("jam", null, ""","status":"published"""")},"merged":false}""")
        val result = koltar.reports.submit(newReport())
        assertFalse(bodyOf().containsKey("subtype"))
        assertTrue(result.canRefine)
        assertEquals("the phone's time before sending", now, result.report.receivedAtMs)
        assertTrue(result.isRefinable(now + 60_000))
        assertFalse(result.isRefinable(now + 60_001))
    }

    @Test fun theServersReceivedAtWinsAndAMergedReportCannotBeRefined() = runTest {
        http.answer(201, """{"ok":true,"report":${reportJson("jam", null, ""","receivedAt":"2026-12-30T08:01:20+04:00"""")},"merged":false}""")
        assertEquals(now + 8_000, koltar.reports.submit(newReport()).report.receivedAtMs)

        http.answer(200, """{"ok":true,"report":${reportJson("jam", "heavy")},"merged":true}""")
        val merged = koltar.reports.submit(newReport())
        assertFalse(merged.canRefine)
        assertNull(merged.report.receivedAtMs)
        assertFalse(merged.isRefinable(now))
    }

    @Test fun withdrawSendsADeleteForTheReportId() = runTest {
        http.answer(200, """{"ok":true,"withdrawn":true}""")
        koltar.reports.withdraw("r_1")
        val req = http.requests.single()
        assertEquals(HttpMethod.DELETE, req.method)
        assertEquals("https://api.test.mu/v1/reports/r_1", req.url)
        assertNull(req.body)
        assertEquals("Bearer id-token", req.headers["Authorization"])
        assertEquals("check-token", req.headers["X-Firebase-AppCheck"])
    }

    @Test fun withdrawPassesOnTheServersRefusal() = runTest {
        http.answer(409, """{"ok":false,"error":"edit_window_closed","message":"Too late"}""")
        assertEquals("edit_window_closed", expectError { koltar.reports.withdraw("r_1") }.code)
    }

    @Test fun anOwnReportCanBeWithdrawnUntilItsEditDeadline() = runTest {
        http.answer(201, """{"ok":true,"report":${reportJson("jam", null, ""","receivedAt":"2026-12-30T08:01:13+04:00","editableUntil":"2026-12-30T08:02:13+04:00"""")},"merged":false}""")
        val result = koltar.reports.submit(newReport())
        val until = IsoTime.parse("2026-12-30T08:02:13+04:00")
        assertEquals(until, result.withdrawUntilMs)
        assertTrue(result.isWithdrawable(until))
        assertFalse(result.isWithdrawable(until + 1))
        now = until + 1
        http.requests.clear()
        assertEquals("edit_window_closed", expectError { koltar.reports.withdraw(result) }.code)
        assertTrue("refused on the phone, nothing sent", http.requests.isEmpty())
    }

    @Test fun aMergedUploadTakesItsWindowFromTheTopLevelTimes() = runTest {
        http.answer(
            200,
            """{"ok":true,"report":${reportJson("jam", "heavy", ""","receivedAt":"2026-12-30T07:40:00+04:00","editableUntil":"2026-12-30T07:41:00+04:00"""")},"merged":true,""" +
                """"receivedAt":"2026-12-30T08:01:13+04:00","editableUntil":"2026-12-30T08:02:13+04:00"}""",
        )
        val merged = koltar.reports.submit(newReport())
        assertFalse(merged.canRefine)
        assertNull("the other report's times are not ours", merged.report.editableUntilMs)
        assertEquals(IsoTime.parse("2026-12-30T08:02:13+04:00"), merged.withdrawUntilMs)
        http.answer(200, """{"ok":true,"withdrawn":true}""")
        http.requests.clear()
        koltar.reports.withdraw(merged)
        assertEquals("https://api.test.mu/v1/reports/r_1", http.requests.single().url)
    }

    @Test fun aMergedAnswerWithoutTimesGetsSixtySecondsFromTheSend() = runTest {
        http.answer(200, """{"ok":true,"report":${reportJson("jam", "heavy")},"merged":true}""")
        assertEquals(now + 60_000, koltar.reports.submit(newReport()).withdrawUntilMs)
    }

    @Test fun aRetryOfAWithdrawnUploadIsNeitherRefinedNorWithdrawnAgain() = runTest {
        http.answer(201, """{"ok":true,"report":${reportJson("jam", null, ""","status":"removed"""")},"merged":false,"withdrawn":true}""")
        val result = koltar.reports.submit(newReport())
        assertTrue(result.withdrawn)
        assertFalse(result.canRefine)
        assertFalse(result.isWithdrawable(now))
        http.requests.clear()
        koltar.reports.withdraw(result)
        assertTrue(http.requests.isEmpty())
    }

    @Test fun refineSendsAPatchWithOnlyTheChosenFields() = runTest {
        http.answer(200, """{"ok":true,"report":${reportJson("jam", "standstill")},"changed":true}""")
        val result = koltar.reports.refine("r_1", ReportSubtype.JAM_STANDSTILL, null)
        val req = http.requests.single()
        assertEquals(HttpMethod.PATCH, req.method)
        assertEquals("https://api.test.mu/v1/reports/r_1", req.url)
        assertEquals("Bearer id-token", req.headers["Authorization"])
        assertEquals("check-token", req.headers["X-Firebase-AppCheck"])
        assertEquals(setOf("subtype"), bodyOf().keys)
        assertEquals("standstill", bodyOf()["subtype"]!!.jsonPrimitive.content)
        assertTrue(result.changed)
        assertEquals(ReportSubtype.JAM_STANDSTILL, result.report.subtype)
    }

    @Test fun refineCanSetTheSideAlone() = runTest {
        http.answer(200, """{"ok":true,"report":${reportJson("police", null, ""","side":"other_side"""")},"changed":false}""")
        val result = koltar.reports.refine("r_1", null, ReportSide.OTHER_SIDE)
        assertEquals(mapOf("side" to "other_side"), bodyOf().mapValues { it.value.jsonPrimitive.content })
        assertFalse(result.changed)
        assertEquals(ReportSide.OTHER_SIDE, result.report.side)
    }

    @Test fun refineChecksTheChoiceBeforeSending() = runTest {
        assertEquals("invalid_subtype", expectError { koltar.reports.refine("r_1", null, null) }.code)
        val jam = Report("r_1", ReportType.JAM, null, portLouis, createdAtMs = now, expiresAtMs = now + 30 * minute, receivedAtMs = now)
        assertEquals("invalid_side", expectError { koltar.reports.refine(jam, null, ReportSide.OTHER_SIDE) }.code)
        assertEquals("invalid_subtype", expectError { koltar.reports.refine(jam, ReportSubtype.HAZARD_OIL, null) }.code)
        val accident = jam.copy(type = ReportType.ACCIDENT)
        assertEquals("invalid_side", expectError { koltar.reports.refine(accident, null, ReportSide.MY_SIDE) }.code)
        assertTrue("nothing was sent", http.requests.isEmpty())
    }

    @Test fun refiningAfterTheWindowIsRefusedOnThePhoneUnlessNothingChanges() = runTest {
        val jam = Report("r_1", ReportType.JAM, ReportSubtype.JAM_HEAVY, portLouis, createdAtMs = now, expiresAtMs = now + 30 * minute, receivedAtMs = now)
        now += 61_000
        val e = expectError { koltar.reports.refine(jam, ReportSubtype.JAM_STANDSTILL, null) }
        assertEquals(ReportsService.EDIT_WINDOW_CLOSED, e.code)
        assertTrue(e.isPermanent)
        assertTrue(http.requests.isEmpty())

        // The same values again are always safe to send (a retried request).
        http.answer(200, """{"ok":true,"report":${reportJson("jam", "heavy")},"changed":false}""")
        assertFalse(koltar.reports.refine(jam, ReportSubtype.JAM_HEAVY, null).changed)
    }

    @Test fun refineRefusalsFromTheServerKeepTheirCodes() = runTest {
        val cases = listOf(
            409 to "edit_window_closed", 404 to "not_report_owner", 409 to "report_not_active",
            400 to "invalid_side", 400 to "invalid_subtype",
        )
        for ((status, code) in cases) {
            http.answer(status, """{"ok":false,"error":"$code","message":"x"}""")
            val e = expectError { koltar.reports.refine("r_1", ReportSubtype.JAM_HEAVY, null) }
            assertEquals(code, e.code)
            assertEquals(status, e.httpStatus)
            assertTrue(code, e.isPermanent)
            assertEquals("error.$code", e.stringKey)
        }
    }

    @Test fun theQueueKeepsTheAnswerSoAQueuedReportCanBeRefined() = runTest {
        http.answer(201, """{"ok":true,"report":${reportJson("hazard", null)},"merged":false}""")
        val queue = ReportQueue(InMemoryReportQueueStore(), clock, { "client-0001" }, ReportQueuePolicy())
        queue.enqueue(ReportType.HAZARD, null, portLouis, null, fix())
        val result = queue.flush(koltar.reports.sender())
        val answer = result.submitted.getValue("client-0001")
        assertEquals("r_1", answer.report.id)
        assertTrue(answer.isRefinable(now))
    }
}
