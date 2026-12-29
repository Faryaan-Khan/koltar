package mu.koltar.shared

import kotlin.random.Random
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import mu.koltar.shared.api.NewReport
import mu.koltar.shared.geo.GeoPoint
import mu.koltar.shared.reports.EnqueueResult
import mu.koltar.shared.reports.EpochClock
import mu.koltar.shared.reports.InMemoryReportQueueStore
import mu.koltar.shared.reports.QueuedReport
import mu.koltar.shared.reports.RandomReportIds
import mu.koltar.shared.reports.RecentReport
import mu.koltar.shared.reports.ReportQueue
import mu.koltar.shared.reports.ReportQueuePolicy
import mu.koltar.shared.reports.ReportQueueState
import mu.koltar.shared.reports.ReportRefusal
import mu.koltar.shared.reports.ReportSender
import mu.koltar.shared.reports.ReportType
import mu.koltar.shared.reports.SendOutcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReportQueueTest {
    private var now = 1_800_000_000_000L
    private val clock = EpochClock { now }
    private var idCounter = 0
    private val ids = { "id-${++idCounter}" }
    private val store = InMemoryReportQueueStore()

    // Port Louis; 0.001 degrees of latitude is about 111 m.
    private val portLouis = GeoPoint(-20.1609, 57.5012)
    private fun north(metres: Double) = GeoPoint(portLouis.lat + metres / 111_195.0, portLouis.lon)

    private fun queue(policy: ReportQueuePolicy = ReportQueuePolicy()) =
        ReportQueue(store, clock, { ids() }, policy)

    /** Records what was sent and answers from a script (default: accept). */
    private class ScriptedSender(var answer: (NewReport) -> SendOutcome = { SendOutcome.Accepted }) : ReportSender {
        val sent = mutableListOf<String>()
        override suspend fun send(report: NewReport): SendOutcome {
            sent += report.clientReportId
            return answer(report)
        }
    }

    private fun queued(r: EnqueueResult): QueuedReport =
        (r as? EnqueueResult.Queued)?.item ?: throw AssertionError("expected Queued, got $r")

    private fun refusal(r: EnqueueResult): ReportRefusal =
        (r as? EnqueueResult.Refused)?.reason ?: throw AssertionError("expected Refused, got $r")

    private val minute = 60_000L

    // --- enqueue ---

    @Test fun enqueueBuildsTheWireReportAndStoresIt() = runTest {
        val q = queue()
        val item = queued(q.enqueue(ReportType.BROKEN_LIGHT, portLouis, headingDeg = 45.0))
        assertEquals(NewReport("broken_light", portLouis.lat, portLouis.lon, 45.0, "id-1"), item.report)
        assertEquals(now, item.createdAtMs)
        assertEquals(0, item.attempts)
        assertEquals(now, item.nextAttemptAtMs)
        assertEquals(listOf(item), store.state.pending)
        assertEquals(1, store.state.recent.size)
    }

    @Test fun reportOutsideMauritiusAndRodriguesIsRefused() = runTest {
        val q = queue()
        assertEquals(ReportRefusal.OutsideCoverage, refusal(q.enqueue(ReportType.JAM, GeoPoint(3.14, 101.69))))
        assertTrue(q.enqueue(ReportType.JAM, GeoPoint(-19.68, 63.42)) is EnqueueResult.Queued)
        assertEquals(1, q.pending().size)
    }

    // --- sending ---

    @Test fun acceptedReportLeavesTheQueue() = runTest {
        val q = queue()
        val item = queued(q.enqueue(ReportType.JAM, portLouis))
        val sender = ScriptedSender()
        val result = q.flush(sender)
        assertEquals(listOf(item), result.accepted)
        assertEquals(listOf("id-1"), sender.sent)
        assertTrue(q.pending().isEmpty())
        assertTrue(store.state.pending.isEmpty())
        assertNull(q.nextAttemptAtMs())
        // Nothing left to send.
        q.flush(sender)
        assertEquals(1, sender.sent.size)
    }

    @Test fun failedSendIsRetriedWithTheSameIdAfterBackoff() = runTest {
        val q = queue()
        q.enqueue(ReportType.JAM, portLouis)
        val sender = ScriptedSender { SendOutcome.RetryLater() }

        val first = q.flush(sender)
        assertEquals(1, first.retrying.single().attempts)
        assertEquals(now + 5_000, q.nextAttemptAtMs())

        now += 4_999
        q.flush(sender)
        assertEquals(1, sender.sent.size)

        now += 1
        q.flush(sender)
        assertEquals(2, sender.sent.size)
        assertEquals(now + 10_000, q.nextAttemptAtMs())

        now += 10_000
        sender.answer = { SendOutcome.Accepted }
        q.flush(sender)
        assertEquals(listOf("id-1", "id-1", "id-1"), sender.sent)
        assertTrue(q.pending().isEmpty())
    }

    @Test fun backoffDoublesUpToTheCap() {
        val p = ReportQueuePolicy()
        assertEquals(5_000L, p.retryDelayMs(0))
        assertEquals(5_000L, p.retryDelayMs(1))
        assertEquals(10_000L, p.retryDelayMs(2))
        assertEquals(20_000L, p.retryDelayMs(3))
        assertEquals(320_000L, p.retryDelayMs(7))
        assertEquals(600_000L, p.retryDelayMs(8))
        assertEquals(600_000L, p.retryDelayMs(1_000_000))
    }

    @Test fun serverRetryHintIsRespectedWhenLongerThanBackoff() = runTest {
        val q = queue()
        q.enqueue(ReportType.JAM, portLouis)
        q.flush(ScriptedSender { SendOutcome.RetryLater(afterMs = 60_000) })
        assertEquals(now + 60_000, q.nextAttemptAtMs())

        q.retryNow()
        q.flush(ScriptedSender { SendOutcome.RetryLater(afterMs = 1_000) })
        assertEquals(now + 10_000, q.nextAttemptAtMs())
    }

    @Test fun permanentRejectionDropsTheReport() = runTest {
        val q = queue()
        val item = queued(q.enqueue(ReportType.POLICE, portLouis))
        val result = q.flush(ScriptedSender { SendOutcome.Rejected(422) })
        assertEquals(listOf(item), result.rejected)
        assertTrue(q.pending().isEmpty())
    }

    @Test fun senderThatThrowsCountsAsTemporaryFailure() = runTest {
        val q = queue()
        q.enqueue(ReportType.JAM, portLouis)
        val result = q.flush(ScriptedSender { throw IllegalStateException("socket closed") })
        assertEquals(1, result.retrying.size)
        assertEquals(1, q.pending().single().attempts)
    }

    @Test fun roundStopsAtFirstTemporaryFailureAndSendsOldestFirst() = runTest {
        val q = queue()
        q.enqueue(ReportType.JAM, portLouis)
        now += 1
        q.enqueue(ReportType.POLICE, portLouis)
        now += 1
        q.enqueue(ReportType.HAZARD, portLouis)
        val sender = ScriptedSender { if (it.clientReportId == "id-2") SendOutcome.RetryLater() else SendOutcome.Accepted }

        val result = q.flush(sender)
        assertEquals(listOf("id-1", "id-2"), sender.sent)
        assertEquals(listOf("id-1"), result.accepted.map { it.clientReportId })
        assertEquals(listOf("id-2"), result.retrying.map { it.clientReportId })
        // The untried one is still due straight away and is sent next time.
        assertEquals(now, q.nextAttemptAtMs())
        q.flush(sender)
        assertEquals(listOf("id-1", "id-2", "id-3"), sender.sent)
        assertEquals(listOf("id-2"), q.pending().map { it.clientReportId })
    }

    @Test fun overlappingFlushesNeverSendTheSameReportTwice() = runTest {
        val q = queue()
        q.enqueue(ReportType.JAM, portLouis)
        q.enqueue(ReportType.POLICE, portLouis)
        val gate = CompletableDeferred<Unit>()
        val sent = mutableListOf<String>()
        val slow = ReportSender {
            sent += it.clientReportId
            gate.await()
            SendOutcome.Accepted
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
        q.enqueue(ReportType.JAM, portLouis)
        q.enqueue(ReportType.POLICE, portLouis)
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

    @Test fun reportsOlderThanTheirLifetimeAreDroppedUnsent() = runTest {
        val q = queue()
        q.enqueue(ReportType.JAM, portLouis) // 45 min lifetime
        q.enqueue(ReportType.CLOSURE, portLouis) // 24 h lifetime
        now += 45 * minute
        val sender = ScriptedSender()
        val result = q.flush(sender)
        assertEquals(listOf("id-1"), result.expired.map { it.clientReportId })
        assertEquals(listOf("id-2"), sender.sent)
    }

    @Test fun reportJustInsideItsLifetimeIsStillSent() = runTest {
        val q = queue()
        q.enqueue(ReportType.JAM, portLouis)
        now += 45 * minute - 1
        val sender = ScriptedSender()
        assertTrue(q.flush(sender).expired.isEmpty())
        assertEquals(listOf("id-1"), sender.sent)
    }

    @Test fun retryNowMakesBackedOffReportsDue() = runTest {
        val q = queue()
        q.enqueue(ReportType.JAM, portLouis)
        q.flush(ScriptedSender { SendOutcome.RetryLater() })
        q.retryNow()
        assertEquals(now, q.nextAttemptAtMs())
        val sender = ScriptedSender()
        q.flush(sender)
        assertEquals(listOf("id-1"), sender.sent)
    }

    // --- cap ---

    @Test fun fullQueueDropsTheOldest() = runTest {
        val policy = ReportQueuePolicy(maxPending = 50, maxReportsInWindow = 1_000, duplicateRadiusMetres = 0.0)
        val q = queue(policy)
        repeat(50) {
            assertNull((q.enqueue(ReportType.JAM, north(it * 10.0)) as EnqueueResult.Queued).dropped)
            now += 1
        }
        val last = q.enqueue(ReportType.JAM, north(600.0)) as EnqueueResult.Queued
        assertEquals("id-1", last.dropped!!.clientReportId)
        val pending = q.pending()
        assertEquals(50, pending.size)
        assertEquals("id-2", pending.first().clientReportId)
        assertEquals("id-51", pending.last().clientReportId)
    }

    @Test fun reportDroppedWhileBeingSentIsHandledQuietly() = runTest {
        val policy = ReportQueuePolicy(maxPending = 1, maxReportsInWindow = 100, duplicateRadiusMetres = 0.0)
        val q = queue(policy)
        q.enqueue(ReportType.JAM, portLouis)
        val gate = CompletableDeferred<SendOutcome>()
        val flushing = async { q.flush { gate.await() } }
        testScheduler.advanceUntilIdle()
        now += 1
        q.enqueue(ReportType.POLICE, portLouis) // pushes id-1 out
        gate.complete(SendOutcome.RetryLater())
        val result = flushing.await()
        assertTrue(result.retrying.isEmpty())
        assertEquals(listOf("id-2"), q.pending().map { it.clientReportId })
    }

    // --- rate limit ---

    @Test fun fiveReportsInTenMinutesThenRefused() = runTest {
        val q = queue()
        val types = listOf(ReportType.JAM, ReportType.POLICE, ReportType.ACCIDENT, ReportType.HAZARD, ReportType.FLOOD)
        for (t in types) {
            assertTrue(q.enqueue(t, portLouis) is EnqueueResult.Queued)
            now += minute
        }
        // now = first + 5 min
        val r = refusal(q.enqueue(ReportType.CLOSURE, portLouis))
        assertEquals(ReportRefusal.TooMany(5, 10 * minute, 5 * minute), r)
    }

    @Test fun rateLimitWindowBoundary() = runTest {
        val q = queue()
        val start = now
        val types = listOf(ReportType.JAM, ReportType.POLICE, ReportType.ACCIDENT, ReportType.HAZARD, ReportType.FLOOD)
        for (t in types) q.enqueue(t, portLouis)

        now = start + 10 * minute - 1
        val r = refusal(q.enqueue(ReportType.CLOSURE, portLouis)) as ReportRefusal.TooMany
        assertEquals(1L, r.retryAfterMs)

        now = start + 10 * minute
        assertTrue(q.enqueue(ReportType.CLOSURE, portLouis) is EnqueueResult.Queued)
        // The five old ones left the window together; the new one counts alone.
        assertTrue(q.enqueue(ReportType.BROKEN_LIGHT, portLouis) is EnqueueResult.Queued)
    }

    @Test fun tooManyRetryAfterWaitsForEnoughOldReportsToLeave() = runTest {
        val q = queue()
        val start = now
        val types = listOf(ReportType.JAM, ReportType.POLICE, ReportType.ACCIDENT, ReportType.HAZARD, ReportType.FLOOD)
        types.forEachIndexed { i, t ->
            now = start + i * minute
            q.enqueue(t, portLouis)
        }
        now = start + 6 * minute
        val r = refusal(q.enqueue(ReportType.CLOSURE, portLouis)) as ReportRefusal.TooMany
        // The first report (at start) leaves the window at start + 10 min.
        assertEquals(4 * minute, r.retryAfterMs)
    }

    @Test fun refusedReportsDoNotCountTowardsTheLimit() = runTest {
        val q = queue()
        q.enqueue(ReportType.JAM, portLouis)
        repeat(10) { refusal(q.enqueue(ReportType.JAM, portLouis)) }
        for (t in listOf(ReportType.POLICE, ReportType.ACCIDENT, ReportType.HAZARD, ReportType.FLOOD)) {
            assertTrue(q.enqueue(t, portLouis) is EnqueueResult.Queued)
        }
    }

    @Test fun sameTypeCloseByWithinTwoMinutesIsRefused() = runTest {
        val q = queue()
        q.enqueue(ReportType.JAM, portLouis)
        now += 30_000
        val r = refusal(q.enqueue(ReportType.JAM, north(140.0))) as ReportRefusal.AlreadyReportedNearby
        assertEquals(ReportType.JAM, r.type)
        assertTrue(r.distanceMetres in 135.0..145.0)
        assertEquals(90_000L, r.retryAfterMs)
    }

    @Test fun sameTypeFurtherThanRadiusIsAllowed() = runTest {
        val q = queue()
        q.enqueue(ReportType.JAM, portLouis)
        assertTrue(q.enqueue(ReportType.JAM, north(160.0)) is EnqueueResult.Queued)
    }

    @Test fun otherTypeAtSameSpotIsAllowed() = runTest {
        val q = queue()
        q.enqueue(ReportType.JAM, portLouis)
        assertTrue(q.enqueue(ReportType.ACCIDENT, portLouis) is EnqueueResult.Queued)
    }

    @Test fun duplicateWindowBoundary() = runTest {
        val q = queue()
        q.enqueue(ReportType.JAM, portLouis)
        now += 2 * minute - 1
        assertTrue(q.enqueue(ReportType.JAM, portLouis) is EnqueueResult.Refused)
        now += 1
        assertTrue(q.enqueue(ReportType.JAM, portLouis) is EnqueueResult.Queued)
    }

    @Test fun duplicateRetryAfterCountsFromTheLatestNearbyReport() = runTest {
        val q = queue(ReportQueuePolicy(duplicateWindowMs = 5 * minute))
        q.enqueue(ReportType.JAM, portLouis)
        now += 5 * minute // first one has just left the window
        q.enqueue(ReportType.JAM, north(50.0))
        now += minute
        val r = refusal(q.enqueue(ReportType.JAM, portLouis)) as ReportRefusal.AlreadyReportedNearby
        assertEquals(4 * minute, r.retryAfterMs)
    }

    @Test fun duplicateCheckIsExplainedBeforeTheCountLimit() = runTest {
        val q = queue()
        for (t in listOf(ReportType.JAM, ReportType.POLICE, ReportType.ACCIDENT, ReportType.HAZARD, ReportType.FLOOD)) {
            q.enqueue(t, portLouis)
        }
        assertTrue(refusal(q.enqueue(ReportType.JAM, portLouis)) is ReportRefusal.AlreadyReportedNearby)
    }

    @Test fun rateLimitCountsReportsAlreadySent() = runTest {
        val q = queue()
        val sender = ScriptedSender()
        for (t in listOf(ReportType.JAM, ReportType.POLICE, ReportType.ACCIDENT, ReportType.HAZARD, ReportType.FLOOD)) {
            q.enqueue(t, portLouis)
            q.flush(sender)
        }
        assertTrue(q.pending().isEmpty())
        assertTrue(refusal(q.enqueue(ReportType.CLOSURE, portLouis)) is ReportRefusal.TooMany)
    }

    @Test fun oldHistoryIsPruned() = runTest {
        val q = queue()
        q.enqueue(ReportType.JAM, portLouis)
        now += 11 * minute
        q.enqueue(ReportType.POLICE, portLouis)
        assertEquals(listOf("police"), store.state.recent.map { it.type })
    }

    // --- persistence ---

    @Test fun stateSurvivesARestart() = runTest {
        val first = queue()
        first.enqueue(ReportType.JAM, portLouis)
        first.flush(ScriptedSender { SendOutcome.RetryLater() })

        val restarted = queue()
        val pending = restarted.pending().single()
        assertEquals("id-1", pending.clientReportId)
        assertEquals(1, pending.attempts)
        // Rate-limit history came back too.
        assertTrue(refusal(restarted.enqueue(ReportType.JAM, portLouis)) is ReportRefusal.AlreadyReportedNearby)
    }

    @Test fun queueStartsFromStoredState() = runTest {
        val saved = ReportQueueState(
            pending = listOf(QueuedReport(NewReport("hazard", -20.2, 57.5, null, "old-1"), createdAtMs = now - minute)),
            recent = listOf(RecentReport("hazard", -20.2, 57.5, now - minute)),
        )
        val q = ReportQueue(InMemoryReportQueueStore(saved), clock, { "new" })
        val sender = ScriptedSender()
        q.flush(sender)
        assertEquals(listOf("old-1"), sender.sent)
    }

    @Test fun stateRoundTripsThroughJson() = runTest {
        val q = queue()
        q.enqueue(ReportType.FLOOD, portLouis, headingDeg = 270.0)
        q.flush(ScriptedSender { SendOutcome.RetryLater() })
        val text = Json.encodeToString(ReportQueueState.serializer(), store.state)
        assertEquals(store.state, Json.decodeFromString(ReportQueueState.serializer(), text))
        assertTrue("client_report_id" in text)
    }

    @Test fun storedHistoryWithBadCoordinatesIsIgnored() = runTest {
        val saved = ReportQueueState(recent = listOf(RecentReport("jam", 999.0, 57.5, now)))
        val q = ReportQueue(InMemoryReportQueueStore(saved), clock, { "x" })
        assertTrue(q.enqueue(ReportType.JAM, portLouis) is EnqueueResult.Queued)
    }

    // --- ids ---

    @Test fun randomIdsAreVersion4UuidsAndDistinct() {
        val gen = RandomReportIds(Random(42))
        val all = List(1_000) { gen.next() }
        val pattern = Regex("^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$")
        all.forEach { assertTrue(it, pattern.matches(it)) }
        assertEquals(all.size, all.toSet().size)
    }

    @Test fun defaultIdSourceIsUsedWhenNoneGiven() = runTest {
        val q = ReportQueue(InMemoryReportQueueStore(), clock)
        val item = queued(q.enqueue(ReportType.JAM, portLouis))
        assertEquals(36, item.clientReportId.length)
    }
}
