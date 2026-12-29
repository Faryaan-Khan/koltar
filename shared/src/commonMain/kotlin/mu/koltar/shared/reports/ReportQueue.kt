package mu.koltar.shared.reports

import kotlin.coroutines.cancellation.CancellationException
import kotlin.random.Random
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import mu.koltar.shared.api.NewReport
import mu.koltar.shared.geo.Geo
import mu.koltar.shared.geo.GeoPoint
import mu.koltar.shared.geo.Region

/** Current time in epoch milliseconds. Injected so tests control time. */
fun interface EpochClock {
    fun nowMs(): Long
}

/** Makes the `client_report_id` for each new report. */
fun interface ReportIdSource {
    fun next(): String
}

/** Random version-4 UUIDs in the usual 8-4-4-4-12 form. */
class RandomReportIds(private val random: Random = Random.Default) : ReportIdSource {
    override fun next(): String {
        val b = random.nextBytes(16)
        b[6] = ((b[6].toInt() and 0x0F) or 0x40).toByte()
        b[8] = ((b[8].toInt() and 0x3F) or 0x80).toByte()
        val hex = b.joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }
        return "${hex.substring(0, 8)}-${hex.substring(8, 12)}-${hex.substring(12, 16)}-" +
            "${hex.substring(16, 20)}-${hex.substring(20)}"
    }
}

/** A report waiting to be sent. */
@Serializable
data class QueuedReport(
    val report: NewReport,
    val createdAtMs: Long,
    val attempts: Int = 0,
    val nextAttemptAtMs: Long = createdAtMs,
) {
    val clientReportId: String get() = report.clientReportId
}

/** A report the driver made recently, kept only for the local rate limit. */
@Serializable
data class RecentReport(val type: String, val lat: Double, val lon: Double, val atMs: Long)

/** Everything the queue keeps between app launches. */
@Serializable
data class ReportQueueState(
    val pending: List<QueuedReport> = emptyList(),
    val recent: List<RecentReport> = emptyList(),
)

/** Where the queue keeps its state. Platform code stores it on disk; tests use [InMemoryReportQueueStore]. */
interface ReportQueueStore {
    fun load(): ReportQueueState
    fun save(state: ReportQueueState)
}

class InMemoryReportQueueStore(initial: ReportQueueState = ReportQueueState()) : ReportQueueStore {
    var state: ReportQueueState = initial
        private set

    override fun load(): ReportQueueState = state

    override fun save(state: ReportQueueState) {
        this.state = state
    }
}

/** What the server made of one send attempt. */
sealed interface SendOutcome {
    /** Stored by the server (or already stored under the same client_report_id). */
    data object Accepted : SendOutcome

    /** The server will never take this report (bad input, forbidden). */
    data class Rejected(val status: Int) : SendOutcome

    /** No signal, server error or throttled. [afterMs] is the server's own hint, when given. */
    data class RetryLater(val afterMs: Long? = null) : SendOutcome
}

/** Sends one report. Implemented over the API client by `ReportsClient.asReportSender()`. */
fun interface ReportSender {
    suspend fun send(report: NewReport): SendOutcome
}

/** Tunables for the queue. Times are milliseconds. */
data class ReportQueuePolicy(
    val maxPending: Int = 50,
    val maxReportsInWindow: Int = 5,
    val windowMs: Long = 10 * 60_000L,
    val duplicateRadiusMetres: Double = 150.0,
    val duplicateWindowMs: Long = 2 * 60_000L,
    val firstRetryDelayMs: Long = 5_000L,
    val maxRetryDelayMs: Long = 10 * 60_000L,
) {
    init {
        require(maxPending > 0 && maxReportsInWindow > 0)
        require(firstRetryDelayMs > 0 && maxRetryDelayMs >= firstRetryDelayMs)
    }

    /** Wait before the next try after [attempts] failed tries: 5 s, 10 s, 20 s ... capped. */
    fun retryDelayMs(attempts: Int): Long {
        var d = firstRetryDelayMs
        repeat((attempts - 1).coerceAtLeast(0)) {
            if (d >= maxRetryDelayMs) return maxRetryDelayMs
            d *= 2
        }
        return d.coerceAtMost(maxRetryDelayMs)
    }
}

/** Why a new report was not taken. [retryAfterMs] tells the UI when the same report would be taken. */
sealed interface ReportRefusal {
    /** Too many reports in a short time. */
    data class TooMany(val limit: Int, val windowMs: Long, val retryAfterMs: Long) : ReportRefusal

    /** The same kind of report was just made close by. */
    data class AlreadyReportedNearby(
        val type: ReportType,
        val distanceMetres: Double,
        val retryAfterMs: Long,
    ) : ReportRefusal

    /** Outside Mauritius and Rodrigues. */
    data object OutsideCoverage : ReportRefusal
}

sealed interface EnqueueResult {
    /** [dropped] is the oldest waiting report, removed to keep the queue within its cap. */
    data class Queued(val item: QueuedReport, val dropped: QueuedReport? = null) : EnqueueResult
    data class Refused(val reason: ReportRefusal) : EnqueueResult
}

/** What one [ReportQueue.flush] did. */
data class FlushResult(
    val accepted: List<QueuedReport> = emptyList(),
    val rejected: List<QueuedReport> = emptyList(),
    /** Dropped unsent because the report would already have faded from the map. */
    val expired: List<QueuedReport> = emptyList(),
    /** Still waiting, with their next try time. */
    val retrying: List<QueuedReport> = emptyList(),
)

/**
 * Holds reports made with no signal and sends them when possible.
 *
 * - Each report gets a `client_report_id` when it is made; the server treats a repeat of the
 *   same id as the same report, so a send whose answer was lost can safely be tried again.
 * - Failed sends are retried with exponential backoff ([ReportQueuePolicy.retryDelayMs]).
 * - A report is removed once the server accepts it, rejects it for good (4xx), or it is older
 *   than its type's map lifetime.
 * - A report is never sent twice at the same time, even when [flush] runs concurrently.
 * - The queue keeps at most [ReportQueuePolicy.maxPending] reports, dropping the oldest.
 * - New reports go through a local rate limit that matches the server's, so the UI can explain
 *   a refusal straight away instead of after a failed send.
 */
class ReportQueue(
    private val store: ReportQueueStore,
    private val clock: EpochClock,
    private val ids: ReportIdSource = RandomReportIds(),
    private val policy: ReportQueuePolicy = ReportQueuePolicy(),
) {
    private val mutex = Mutex()
    private var state: ReportQueueState? = null
    private val inFlight = mutableSetOf<String>()

    /** Checks the rate limit and, if allowed, queues a new report. Does not send it. */
    suspend fun enqueue(type: ReportType, position: GeoPoint, headingDeg: Double? = null): EnqueueResult =
        mutex.withLock {
            val now = clock.nowMs()
            val s = current()
            val recent = s.recent.filter { now - it.atMs < maxOf(policy.windowMs, policy.duplicateWindowMs) }
            refusal(type, position, recent, now)?.let {
                if (recent.size != s.recent.size) update(s.copy(recent = recent))
                return@withLock EnqueueResult.Refused(it)
            }
            val item = QueuedReport(
                report = NewReport(type.wireId, position.lat, position.lon, headingDeg, ids.next()),
                createdAtMs = now,
            )
            var pending = s.pending + item
            var dropped: QueuedReport? = null
            if (pending.size > policy.maxPending) {
                dropped = pending.minBy { it.createdAtMs }
                pending = pending - dropped
            }
            update(
                ReportQueueState(
                    pending = pending,
                    recent = recent + RecentReport(type.wireId, position.lat, position.lon, now),
                ),
            )
            EnqueueResult.Queued(item, dropped)
        }

    /**
     * Sends every report that is due, oldest first. Stops at the first send that should be
     * retried, since the next ones would most likely fail the same way.
     */
    suspend fun flush(sender: ReportSender): FlushResult {
        val now = clock.nowMs()
        val (due, expired) = mutex.withLock {
            val s = current()
            val (old, live) = s.pending.partition { isExpired(it, now) }
            if (old.isNotEmpty()) update(s.copy(pending = live))
            val ready = live
                .filter { it.nextAttemptAtMs <= now && it.clientReportId !in inFlight }
                .sortedBy { it.createdAtMs }
            inFlight += ready.map { it.clientReportId }
            ready to old
        }

        val accepted = mutableListOf<QueuedReport>()
        val rejected = mutableListOf<QueuedReport>()
        val retrying = mutableListOf<QueuedReport>()
        var index = 0
        try {
            while (index < due.size) {
                val item = due[index]
                val outcome = try {
                    sender.send(item.report)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    SendOutcome.RetryLater()
                }
                mutex.withLock {
                    inFlight -= item.clientReportId
                    when (outcome) {
                        SendOutcome.Accepted -> {
                            remove(item)
                            accepted += item
                        }
                        is SendOutcome.Rejected -> {
                            remove(item)
                            rejected += item
                        }
                        is SendOutcome.RetryLater -> retrying += reschedule(item, outcome.afterMs, clock.nowMs())
                    }
                }
                index++
                if (outcome is SendOutcome.RetryLater) break
            }
        } finally {
            // Release whatever was claimed but not tried: stopped early or cancelled mid-send.
            val untried = due.drop(index).map { it.clientReportId }.toSet()
            if (untried.isNotEmpty()) withContext(NonCancellable) { mutex.withLock { inFlight -= untried } }
        }
        return FlushResult(accepted, rejected, expired, retrying)
    }

    /** Reports still waiting, oldest first. */
    suspend fun pending(): List<QueuedReport> = mutex.withLock { current().pending.sortedBy { it.createdAtMs } }

    /** When the next report becomes due, or null when nothing is waiting. Lets the platform schedule a wake-up. */
    suspend fun nextAttemptAtMs(): Long? = mutex.withLock {
        current().pending.filter { it.clientReportId !in inFlight }.minOfOrNull { it.nextAttemptAtMs }
    }

    /** Sends everything waiting at the next [flush], for example when the phone gets signal back. */
    suspend fun retryNow() = mutex.withLock {
        val now = clock.nowMs()
        val s = current()
        update(s.copy(pending = s.pending.map { it.copy(nextAttemptAtMs = minOf(it.nextAttemptAtMs, now)) }))
    }

    private fun refusal(type: ReportType, position: GeoPoint, recent: List<RecentReport>, now: Long): ReportRefusal? {
        if (Region.of(position) == null) return ReportRefusal.OutsideCoverage

        val nearby = recent
            .filter { it.type == type.wireId && now - it.atMs < policy.duplicateWindowMs }
            .mapNotNull { r ->
                val p = runCatching { GeoPoint(r.lat, r.lon) }.getOrNull() ?: return@mapNotNull null
                val d = Geo.distance(p, position)
                if (d <= policy.duplicateRadiusMetres) r to d else null
            }
            .maxByOrNull { it.first.atMs }
        if (nearby != null) {
            val (r, d) = nearby
            return ReportRefusal.AlreadyReportedNearby(type, d, r.atMs + policy.duplicateWindowMs - now)
        }

        val inWindow = recent.filter { now - it.atMs < policy.windowMs }.sortedBy { it.atMs }
        if (inWindow.size >= policy.maxReportsInWindow) {
            // Allowed again once enough of the oldest ones leave the window.
            val freeing = inWindow[inWindow.size - policy.maxReportsInWindow]
            return ReportRefusal.TooMany(
                policy.maxReportsInWindow,
                policy.windowMs,
                freeing.atMs + policy.windowMs - now,
            )
        }
        return null
    }

    private fun isExpired(item: QueuedReport, now: Long): Boolean {
        val type = ReportType.fromWireId(item.report.type) ?: return true
        return now - item.createdAtMs >= type.lifetimeMinutes * 60_000L
    }

    private fun remove(item: QueuedReport) {
        val s = current()
        update(s.copy(pending = s.pending.filterNot { it.clientReportId == item.clientReportId }))
    }

    private fun reschedule(item: QueuedReport, serverHintMs: Long?, now: Long): List<QueuedReport> {
        val s = current()
        // The item may have been dropped by the cap while it was being sent.
        val stored = s.pending.firstOrNull { it.clientReportId == item.clientReportId } ?: return emptyList()
        val attempts = stored.attempts + 1
        val wait = maxOf(policy.retryDelayMs(attempts), serverHintMs ?: 0L)
        val next = stored.copy(attempts = attempts, nextAttemptAtMs = now + wait)
        update(s.copy(pending = s.pending.map { if (it.clientReportId == item.clientReportId) next else it }))
        return listOf(next)
    }

    private fun current(): ReportQueueState = state ?: store.load().also { state = it }

    private fun update(new: ReportQueueState) {
        state = new
        store.save(new)
    }
}
