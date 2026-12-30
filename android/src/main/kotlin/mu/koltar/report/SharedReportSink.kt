package mu.koltar.report

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import mu.koltar.shared.ReportsService
import mu.koltar.shared.SubmitResult
import mu.koltar.shared.geo.GeoPoint
import mu.koltar.shared.reports.EnqueueResult
import mu.koltar.shared.reports.FlushResult
import mu.koltar.shared.reports.GpsFix
import mu.koltar.shared.reports.ReportQueue
import mu.koltar.shared.reports.ReportRefusal
import mu.koltar.shared.reports.ReportSender
import mu.koltar.shared.reports.ReportSide
import mu.koltar.shared.reports.ReportSubtype
import mu.koltar.shared.reports.SendOutcome

/**
 * Sends reports through the shared [ReportQueue] and [ReportsService].
 *
 * - [send] queues the report with its type alone (the queue checks the backend's rules first)
 *   and tries to send it at once; with no signal it stays queued and [start] keeps trying.
 * - [refine] sends `PATCH /v1/reports/{id}` for a report the server has taken. A report still
 *   queued keeps the latest choice and is refined as soon as a flush gives its server id
 *   ([FlushResult.submitted]).
 * - [undo] drops a report still waiting in the queue, so it never goes. One that has gone is
 *   taken back with `DELETE /v1/reports/{id}`: the driver's own report, or only their
 *   confirmation when it merged into another driver's.
 */
class SharedReportSink(
    private val reports: ReportsService,
    private val queue: ReportQueue,
    private val clock: () -> Long,
) : ReportSink {
    private val mutex = Mutex()
    private val submitted = mutableMapOf<String, SubmitResult>()
    private val rejected = mutableMapOf<String, String>()
    private val waitingChoice = mutableMapOf<String, Pair<ReportSubtype?, ReportSide?>>()
    private val undone = mutableSetOf<String>()
    private val wake = Channel<Unit>(Channel.CONFLATED)

    /** The service's sender, keeping the backend code of each report it refuses for good. */
    private val sender = ReportSender { report ->
        val outcome = reports.sender().send(report)
        if (outcome is SendOutcome.Rejected) mutex.withLock { rejected[report.clientId] = outcome.code }
        outcome
    }

    override suspend fun send(report: OutgoingReport): ReportReceipt {
        val now = clock()
        val fix = gpsFix(report.fix, now)
        val heading = report.fix.headingDegrees?.toDouble()
        val queued = when (val result = queue.enqueue(report.kind.type, null, fix.position, heading, fix, null, null)) {
            is EnqueueResult.Refused -> throw result.reason.toSendException(now)
            is EnqueueResult.Queued -> result.item
        }
        val id = queued.clientId
        flush()
        mutex.withLock {
            submitted[id]?.let { done ->
                return ReportReceipt(id, editableUntilMs = done.withdrawUntilMs.takeIf { !done.withdrawn })
            }
            rejected[id]?.let { throw ReportSendException(it) }
        }
        wake.trySend(Unit)
        return ReportReceipt(id, queued = true)
    }

    override suspend fun refine(receipt: ReportReceipt, subtype: ReportSubtype?, side: ReportSide?) {
        val id = receipt.id
        val known = mutex.withLock {
            submitted[id] ?: run {
                if (id !in rejected) waitingChoice[id] = subtype to side
                null
            }
        }
        if (known != null) {
            refineNow(known, subtype, side)
        } else {
            flush()
        }
    }

    override suspend fun undo(receipt: ReportReceipt) {
        val id = receipt.id
        val known = mutex.withLock {
            waitingChoice.remove(id)
            submitted[id]
        }
        if (known != null) return takeBack(known)
        if (queue.cancel(id)) return
        // Being sent right now: taken back once the flush gives its server id.
        val late = mutex.withLock { submitted[id] ?: run { undone += id; null } }
        if (late != null) takeBack(late)
    }

    /**
     * Sends whatever is due, then applies the choices and undos made while those reports were
     * queued. Refusals of those late changes are dropped: the Undo bar is gone by then.
     */
    suspend fun flush(): FlushResult {
        val result = queue.flush(sender)
        val toRefine = mutableListOf<Triple<SubmitResult, ReportSubtype?, ReportSide?>>()
        val toTakeBack = mutableListOf<SubmitResult>()
        mutex.withLock {
            submitted.putAll(result.submitted)
            for ((id, r) in result.submitted) {
                val choice = waitingChoice.remove(id)
                if (undone.remove(id)) {
                    toTakeBack += r
                } else if (choice != null) {
                    toRefine += Triple(r, choice.first, choice.second)
                }
            }
            val ended = (result.accepted + result.rejected + result.expired).map { it.clientId }.filter { it !in result.submitted }
            for (id in ended) {
                waitingChoice.remove(id)
                undone.remove(id)
            }
        }
        for ((r, subtype, side) in toRefine) quietly { refineNow(r, subtype, side) }
        for (r in toTakeBack) takeBack(r)
        return result
    }

    /** Flushes whenever a queued report is due, and at least every [IDLE_MS], until [scope] ends. */
    fun start(scope: CoroutineScope): Job = scope.launch {
        while (isActive) {
            val next = queue.nextAttemptAtMs()
            val wait = if (next == null) IDLE_MS else (next - clock()).coerceIn(MIN_WAIT_MS, IDLE_MS)
            withTimeoutOrNull(wait) { wake.receive() }
            if (queue.pending().isNotEmpty()) quietly { flush() }
        }
    }

    private suspend fun refineNow(r: SubmitResult, subtype: ReportSubtype?, side: ReportSide?) {
        // A report merged into another driver's is theirs; there is nothing of ours to change.
        if (!r.canRefine) return
        reports.refine(r.report, subtype, side)
    }

    /** Refusals (too late, or another driver confirmed it) leave the report as it is. */
    private suspend fun takeBack(r: SubmitResult) {
        quietly { reports.withdraw(r) }
    }

    private suspend fun quietly(block: suspend () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Kept queued or left as it is; the next flush or the server's expiry sorts it out.
        }
    }

    companion object {
        const val IDLE_MS = 30_000L
        const val MIN_WAIT_MS = 1_000L

        /** The fix as the shared module takes it, dated [ReportFix.ageMs] before [nowMs]. */
        fun gpsFix(fix: ReportFix, nowMs: Long): GpsFix = GpsFix(
            position = GeoPoint(lat = fix.position.lat, lon = fix.position.lng),
            accuracyM = fix.accuracyMetres ?: Double.NaN,
            speedKph = null,
            atMs = nowMs - fix.ageMs,
        )
    }
}

/** The backend error code for a report the queue refused, with when it would be taken. */
fun ReportRefusal.toSendException(nowMs: Long): ReportSendException = when (this) {
    is ReportRefusal.TooMany -> ReportSendException("rate_limited", nowMs + retryAfterMs)
    is ReportRefusal.TooSoon -> ReportSendException("report_cooldown", nowMs + retryAfterMs)
    is ReportRefusal.OutsideCoverage -> ReportSendException("out_of_area")
    is ReportRefusal.StaleFix -> ReportSendException("stale_fix")
    is ReportRefusal.PoorAccuracy -> ReportSendException("poor_accuracy")
    is ReportRefusal.TooFarFromFix -> ReportSendException("too_far_from_fix")
    is ReportRefusal.InvalidSubtype -> ReportSendException("invalid_subtype")
    is ReportRefusal.InvalidSide -> ReportSendException("invalid_side")
}
