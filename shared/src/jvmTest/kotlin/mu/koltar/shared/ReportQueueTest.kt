package mu.koltar.shared

import kotlin.random.Random
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import mu.koltar.shared.api.FixDto
import mu.koltar.shared.api.NewReport
import mu.koltar.shared.geo.GeoPoint
import mu.koltar.shared.reports.EnqueueResult
import mu.koltar.shared.reports.EpochClock
import mu.koltar.shared.reports.GpsFix
import mu.koltar.shared.reports.InMemoryReportQueueStore
import mu.koltar.shared.reports.QueuedReport
import mu.koltar.shared.reports.RandomReportIds
import mu.koltar.shared.reports.RecentReport
import mu.koltar.shared.reports.ReportQueue
import mu.koltar.shared.reports.ReportQueuePolicy
import mu.koltar.shared.reports.ReportQueueState
import mu.koltar.shared.reports.ReportRefusal
import mu.koltar.shared.reports.ReportSender
import mu.koltar.shared.reports.ReportSubtype
import mu.koltar.shared.reports.ReportType
import mu.koltar.shared.reports.SendOutcome
import mu.koltar.shared.time.IsoTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReportQueueTest {
    private var now = IsoTime.parse("2026-12-30T08:00:00+04:00")
    private val clock = EpochClock { now }
    private var idCounter = 0
    private val store = InMemoryReportQueueStore()
    private val minute = 60_000L

    // Port Louis; 0.001 degrees of latitude is about 111 m.
    private val portLouis = GeoPoint(-20.1609, 57.5012)
    private fun north(metres: Double) = GeoPoint(portLouis.lat + metres / 111_195.0, portLouis.lon)

    /** A fix taken just now at [at]. */
    private fun fix(at: GeoPoint = portLouis, accuracy: Double = 8.0, ageMs: Long = 0) =
        GpsFix(at, accuracyM = accuracy, speedKph = 30.0, atMs = now - ageMs)

    private fun queue(policy: ReportQueuePolicy = ReportQueuePolicy()) =
        ReportQueue(store, clock, { "id-${++idCounter}" }, policy)

    private suspend fun ReportQueue.add(subtype: ReportSubtype, at: GeoPoint = portLouis, heading: Double? = null) =
        enqueue(subtype, at, heading, fix(at))

    /** Records what was sent and answers from a script (default: accept). */
    private class ScriptedSender(var answer: (NewReport) -> SendOutcome = { SendOutcome.Accepted() }) : ReportSender {
        val sent = mutableListOf<String>()
        override suspend fun send(report: NewReport): SendOutcome {
            sent += report.clientId
            return answer(report)
        }
    }

    private fun queued(r: EnqueueResult): QueuedReport =
        (r as? EnqueueResult.Queued)?.item ?: throw AssertionError("expected Queued, got $r")

    private fun refusal(r: EnqueueResult): ReportRefusal =
        (r as? EnqueueResult.Refused)?.reason ?: throw AssertionError("expected Refused, got $r")

    // --- enqueue ---

    @Test fun enqueueBuildsTheWireReportWithItsFix() = runTest {
        val q = queue()
        val f = fix(accuracy = 6.0, ageMs = 2_000)
        val item = queued(q.enqueue(ReportSubtype.HAZARD_POTHOLE, north(100.0), 45.0, f))
        val expected = NewReport(
            type = "hazard", subtype = "pothole", lat = north(100.0).lat, lng = north(100.0).lon, heading = 45.0,
            fix = FixDto(portLouis.lat, portLouis.lon, 6.0, 30.0, "2026-12-30T07:59:58+04:00"),
            clientId = "id-1",
        )
        assertEquals(expected, item.report)
        assertEquals(now, item.createdAtMs)
        assertEquals(now - 2_000, item.fixAtMs)
        assertEquals(0, item.attempts)
        assertEquals(listOf(item), store.state.pending)
        assertEquals(listOf(RecentReport("hazard", now)), store.state.recent)
    }

    @Test fun cancelDropsAWaitingReportSoItIsNeverSent() = runTest {
        val q = queue()
        val item = queued(q.add(ReportSubtype.JAM_HEAVY))
        assertTrue(q.cancel(item.clientId))
        assertTrue(q.pending().isEmpty())
        val sender = ScriptedSender()
        q.flush(sender)
        assertTrue(sender.sent.isEmpty())
        assertEquals("a cancelled report still counts for the local wait", 1, store.state.recent.size)
        assertEquals("a second cancel finds nothing", false, q.cancel(item.clientId))
    }

    @Test fun cancelLeavesAReportThatHasGone() = runTest {
        val q = queue()
        val item = queued(q.add(ReportSubtype.JAM_HEAVY))
        q.flush(ScriptedSender())
        assertEquals(false, q.cancel(item.clientId))
    }

    @Test fun closureCarriesItsEndTimeOtherTypesDoNot() = runTest {
        val q = queue()
        val until = now + 3 * 60 * minute
        val closure = queued(q.enqueue(ReportSubtype.CLOSURE_CLOSED, portLouis, null, fix(), until))
        assertEquals("2026-12-30T11:00:00+04:00", closure.report.until)
        val jam = queued(q.enqueue(ReportSubtype.JAM_HEAVY, portLouis, null, fix(), until))
        assertNull(jam.report.until)
    }

    @Test fun reportOrFixOutsideMauritiusAndRodriguesIsRefused() = runTest {
        val q = queue()
        val kl = GeoPoint(3.14, 101.69)
        assertEquals(ReportRefusal.OutsideCoverage, refusal(q.enqueue(ReportSubtype.JAM_HEAVY, kl, null, fix(kl))))
        assertEquals(ReportRefusal.OutsideCoverage, refusal(q.enqueue(ReportSubtype.JAM_HEAVY, portLouis, null, fix(kl))))
        val rodrigues = GeoPoint(-19.68, 63.42)
        assertTrue(q.enqueue(ReportSubtype.JAM_HEAVY, rodrigues, null, fix(rodrigues)) is EnqueueResult.Queued)
    }

    @Test fun fixMustBeFreshPreciseAndClose() = runTest {
        val q = queue()
        assertEquals(ReportRefusal.StaleFix, refusal(q.enqueue(ReportSubtype.JAM_HEAVY, portLouis, null, fix(ageMs = 2 * minute))))
        assertEquals(ReportRefusal.StaleFix, refusal(q.enqueue(ReportSubtype.JAM_HEAVY, portLouis, null, fix(ageMs = -31_000))))
        assertEquals(ReportRefusal.PoorAccuracy(150.0), refusal(q.enqueue(ReportSubtype.JAM_HEAVY, portLouis, null, fix(accuracy = 150.0))))
        val far = refusal(q.enqueue(ReportSubtype.JAM_HEAVY, north(600.0), null, fix()))
        assertTrue(far is ReportRefusal.TooFarFromFix && far.distanceMetres in 590.0..610.0)
        assertTrue(q.enqueue(ReportSubtype.JAM_HEAVY, north(490.0), null, fix(ageMs = 2 * minute - 1)) is EnqueueResult.Queued)
        assertEquals(1, q.pending().size)
    }

    // --- sending ---

    @Test fun acceptedReportLeavesTheQueue() = runTest {
        val q = queue()
        val item = queued(q.add(ReportSubtype.JAM_HEAVY))
        val sender = ScriptedSender()
        val result = q.flush(sender)
        assertEquals(listOf(item), result.accepted)
        assertEquals(listOf("id-1"), sender.sent)
        assertTrue(q.pending().isEmpty())
        assertTrue(store.state.pending.isEmpty())
    }

    @Test fun failedSendIsRetriedWithTheSameIdAfterBackoff() = runTest {
        val q = queue()
        q.add(ReportSubtype.JAM_HEAVY)
        val sender = ScriptedSender { SendOutcome.RetryLater() }
        val first = q.flush(sender)
        assertEquals(now + 5_000, first.retrying.single().nextAttemptAtMs)
        assertEquals(now + 5_000, q.nextAttemptAtMs())

        q.flush(sender)
        assertEquals(listOf("id-1"), sender.sent)

        now += 5_000
        sender.answer = { SendOutcome.Accepted() }
        q.flush(sender)
        assertEquals(listOf("id-1", "id-1"), sender.sent)
        assertTrue(q.pending().isEmpty())
    }

    @Test fun backoffDoublesUpToTheCap() {
        val p = ReportQueuePolicy(firstRetryDelayMs = 5_000, maxRetryDelayMs = 60_000)
        assertEquals(listOf(5_000L, 10_000L, 20_000L, 40_000L, 60_000L, 60_000L), (1..6).map(p::retryDelayMs))
        assertEquals(60_000L, p.retryDelayMs(500))
    }

    @Test fun serverRetryHintIsRespectedWhenLongerThanBackoff() = runTest {
        val q = queue()
        q.add(ReportSubtype.JAM_HEAVY)
        q.flush(ScriptedSender { SendOutcome.RetryLater(30_000) })
        assertEquals(now + 30_000, q.nextAttemptAtMs())
    }

    @Test fun permanentRejectionDropsTheReport() = runTest {
        val q = queue()
        q.add(ReportSubtype.JAM_HEAVY)
        val result = q.flush(ScriptedSender { SendOutcome.Rejected("invalid_subtype", 400) })
        assertEquals(1, result.rejected.size)
        assertTrue(q.pending().isEmpty())
    }

    @Test fun senderThatThrowsCountsAsTemporaryFailure() = runTest {
        val q = queue()
        q.add(ReportSubtype.JAM_HEAVY)
        val result = q.flush { error("boom") }
        assertEquals(1, result.retrying.size)
        assertEquals(1, q.pending().single().attempts)
    }

    @Test fun roundStopsAtFirstTemporaryFailureAndSendsOldestFirst() = runTest {
        val q = queue()
        q.add(ReportSubtype.JAM_HEAVY)
        now += 1_000
        q.add(ReportSubtype.POLICE_VISIBLE)
        now += 1_000
        q.add(ReportSubtype.HAZARD_OBJECT)
        val sender = ScriptedSender { if (it.clientId == "id-2") SendOutcome.RetryLater() else SendOutcome.Accepted() }
        val result = q.flush(sender)
        assertEquals(listOf("id-1", "id-2"), sender.sent)
        assertEquals(1, result.accepted.size)
        assertEquals(1, result.retrying.size)
        assertEquals(listOf("id-2", "id-3"), q.pending().map { it.clientId })
    }

    @Test fun overlappingFlushesNeverSendTheSameReportTwice() = runTest {
        val q = queue()
        q.add(ReportSubtype.JAM_HEAVY)
        q.add(ReportSubtype.POLICE_VISIBLE)
        val gate = CompletableDeferred<Unit>()
        val sent = mutableListOf<String>()
        val slow = ReportSender {
            sent += it.clientId
            gate.await()
            SendOutcome.Accepted()
        }
        val a = async { q.flush(slow) }
        val b = async { q.flush(slow) }
        testScheduler.advanceUntilIdle()
        // The first flush holds both reports; the second finds nothing free to send.
        assertEquals(listOf("id-1"), sent)
        assertNull(q.nextAttemptAtMs())

        gate.complete(Unit)
        val ra = a.await()
        val rb = b.await()
        assertEquals(listOf("id-1", "id-2"), sent)
        assertEquals(2, ra.accepted.size + rb.accepted.size)
        assertTrue(q.pending().isEmpty())
    }

    @Test fun cancelledFlushReleasesItsReports() = runTest {
        val q = queue()
        q.add(ReportSubtype.JAM_HEAVY)
        q.add(ReportSubtype.POLICE_VISIBLE)
        val never = CompletableDeferred<SendOutcome>()
        val job = launch { q.flush { never.await() } }
        testScheduler.advanceUntilIdle()
        job.cancel()
        job.join()

        val sender = ScriptedSender()
        q.flush(sender)
        assertEquals(listOf("id-1", "id-2"), sender.sent)
        assertTrue(q.pending().isEmpty())
    }

    @Test fun queuedReportOlderThanTheUploadWindowIsDroppedUnsent() = runTest {
        val policy = ReportQueuePolicy(cooldownMs = ReportType.entries.associateWith { 0L })
        val q = queue(policy.copy(maxUploadDelayMs = 3 * minute))
        q.add(ReportSubtype.CLOSURE_CLOSED)
        now += 2 * minute
        q.add(ReportSubtype.JAM_HEAVY)
        now += minute // the first fix is now 3 min old, the second 1 min
        val sender = ScriptedSender()
        val result = q.flush(sender)
        assertEquals(listOf("id-1"), result.expired.map { it.clientId })
        assertEquals(listOf("id-2"), sender.sent)
    }

    @Test fun offlineReportIsStillSentHoursLater() = runTest {
        val q = queue()
        q.add(ReportSubtype.CLOSURE_CLOSED) // 6 h lifetime
        now += 3 * 60 * minute
        val sender = ScriptedSender()
        q.flush(sender)
        assertEquals(listOf("id-1"), sender.sent)
    }

    @Test fun lifetimeStillAppliesWhenTheServerAllowsOlderFixes() = runTest {
        val q = queue()
        q.add(ReportSubtype.JAM_HEAVY) // 30 min lifetime
        q.add(ReportSubtype.CLOSURE_CLOSED) // 6 h lifetime
        now += 30 * minute
        val sender = ScriptedSender()
        val result = q.flush(sender)
        assertEquals(listOf("id-1"), result.expired.map { it.clientId })
        assertEquals(listOf("id-2"), sender.sent)
    }

    @Test fun retryNowMakesBackedOffReportsDue() = runTest {
        val q = queue()
        q.add(ReportSubtype.JAM_HEAVY)
        q.flush(ScriptedSender { SendOutcome.RetryLater(60_000) })
        now += 1_000
        q.retryNow()
        val sender = ScriptedSender()
        q.flush(sender)
        assertEquals(listOf("id-1"), sender.sent)
    }

    @Test fun fullQueueDropsTheOldest() = runTest {
        val q = queue(ReportQueuePolicy(maxPending = 2, cooldownMs = emptyMap()))
        q.add(ReportSubtype.JAM_HEAVY)
        now += 1
        q.add(ReportSubtype.POLICE_VISIBLE)
        now += 1
        val result = q.add(ReportSubtype.HAZARD_OBJECT) as EnqueueResult.Queued
        assertEquals("id-1", result.dropped!!.clientId)
        assertEquals(listOf("id-2", "id-3"), q.pending().map { it.clientId })
    }

    @Test fun reportDroppedWhileBeingSentIsHandledCleanly() = runTest {
        val q = queue(ReportQueuePolicy(maxPending = 1))
        q.add(ReportSubtype.JAM_HEAVY)
        val gate = CompletableDeferred<Unit>()
        val job = async { q.flush { gate.await(); SendOutcome.RetryLater() } }
        testScheduler.advanceUntilIdle()
        q.add(ReportSubtype.POLICE_VISIBLE) // pushes id-1 out of the queue
        gate.complete(Unit)
        val result = job.await()
        assertTrue(result.retrying.isEmpty())
        assertEquals(listOf("id-2"), q.pending().map { it.clientId })
    }

    // --- rate limits ---

    @Test fun sameTypeWaitsForItsCooldown() = runTest {
        val q = queue()
        q.add(ReportSubtype.JAM_HEAVY)
        now += 30_000
        // Anywhere: the wait is per type, not per place.
        val r = refusal(q.enqueue(ReportSubtype.JAM_MODERATE, north(300.0), null, fix(north(300.0))))
        assertEquals(ReportRefusal.TooSoon(ReportType.JAM, 90_000), r)
        now += 90_000
        assertTrue(q.add(ReportSubtype.JAM_MODERATE) is EnqueueResult.Queued)
    }

    @Test fun policeAndClosuresWaitFiveMinutes() = runTest {
        val q = queue()
        q.add(ReportSubtype.POLICE_VISIBLE)
        now += 4 * minute
        assertEquals(ReportRefusal.TooSoon(ReportType.POLICE, minute), refusal(q.add(ReportSubtype.POLICE_VISIBLE)))
        assertTrue("another type is fine", q.add(ReportSubtype.ACCIDENT_MINOR) is EnqueueResult.Queued)
        now += minute
        assertTrue(q.add(ReportSubtype.POLICE_VISIBLE) is EnqueueResult.Queued)
    }

    @Test fun twentyReportsAnHourThenRefused() = runTest {
        val q = queue(ReportQueuePolicy(cooldownMs = ReportType.entries.associateWith { 0L }))
        repeat(20) {
            assertTrue(q.add(ReportSubtype.HAZARD_OBJECT) is EnqueueResult.Queued)
            now += minute
        }
        val r = refusal(q.add(ReportSubtype.HAZARD_OBJECT))
        // The first report was made 20 minutes ago and leaves the window in 40.
        assertEquals(ReportRefusal.TooMany(20, 60 * minute, 40 * minute), r)
        now += 40 * minute
        assertTrue(q.add(ReportSubtype.HAZARD_OBJECT) is EnqueueResult.Queued)
    }

    @Test fun refusedReportsDoNotCountTowardsTheLimit() = runTest {
        val q = queue()
        q.add(ReportSubtype.JAM_HEAVY)
        repeat(3) { q.add(ReportSubtype.JAM_HEAVY) }
        assertEquals(1, store.state.recent.size)
    }

    @Test fun oldHistoryIsPruned() = runTest {
        val q = queue()
        q.add(ReportSubtype.JAM_HEAVY)
        now += 61 * minute
        q.add(ReportSubtype.POLICE_VISIBLE)
        assertEquals(listOf("police"), store.state.recent.map { it.type })
    }

    // --- persistence ---

    @Test fun stateSurvivesARestart() = runTest {
        val first = queue()
        first.add(ReportSubtype.JAM_HEAVY)
        first.flush(ScriptedSender { SendOutcome.RetryLater() })

        val restarted = queue()
        val pending = restarted.pending().single()
        assertEquals("id-1", pending.clientId)
        assertEquals(1, pending.attempts)
        // Rate-limit history came back too.
        assertTrue(refusal(restarted.add(ReportSubtype.JAM_HEAVY)) is ReportRefusal.TooSoon)
    }

    @Test fun queueStartsFromStoredState() = runTest {
        val report = NewReport("hazard", "oil", -20.2, 57.5, null, FixDto(-20.2, 57.5, 5.0, null, IsoTime.format(now)), "old-1")
        val saved = ReportQueueState(
            pending = listOf(QueuedReport(report, createdAtMs = now - 1_000, fixAtMs = now - 1_000)),
            recent = listOf(RecentReport("hazard", now - 1_000)),
        )
        val q = ReportQueue(InMemoryReportQueueStore(saved), clock, { "new" }, ReportQueuePolicy())
        val sender = ScriptedSender()
        q.flush(sender)
        assertEquals(listOf("old-1"), sender.sent)
    }

    @Test fun stateRoundTripsThroughJson() = runTest {
        val q = queue()
        q.add(ReportSubtype.FLOOD_IMPASSABLE, heading = 270.0)
        q.flush(ScriptedSender { SendOutcome.RetryLater() })
        val text = Json.encodeToString(ReportQueueState.serializer(), store.state)
        assertEquals(store.state, Json.decodeFromString(ReportQueueState.serializer(), text))
        assertTrue("\"clientId\"" in text && "\"fix\"" in text)
    }

    @Test fun storedReportOfAnUnknownTypeIsDropped() = runTest {
        val report = NewReport("broken_light", "x", -20.2, 57.5, null, FixDto(-20.2, 57.5, 5.0, null, IsoTime.format(now)), "old")
        val saved = ReportQueueState(pending = listOf(QueuedReport(report, now, now)))
        val q = ReportQueue(InMemoryReportQueueStore(saved), clock, { "x" }, ReportQueuePolicy())
        val result = q.flush(ScriptedSender())
        assertEquals(listOf("old"), result.expired.map { it.clientId })
    }

    // --- ids ---

    @Test fun randomIdsAreVersion4UuidsAndDistinct() {
        val gen = RandomReportIds(Random(42))
        val all = List(1_000) { gen.next() }
        val pattern = Regex("^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$")
        all.forEach { assertTrue(it, pattern.matches(it)) }
        assertEquals(all.size, all.toSet().size)
        // The backend takes 8 to 64 of A-Z a-z 0-9 _ -.
        assertTrue(all.all { Regex("^[A-Za-z0-9_-]{8,64}$").matches(it) })
    }

    @Test fun defaultIdSourceIsUsedWhenNoneGiven() = runTest {
        val q = ReportQueue(InMemoryReportQueueStore(), clock)
        val item = queued(q.add(ReportSubtype.JAM_HEAVY))
        assertEquals(36, item.clientId.length)
    }
}
