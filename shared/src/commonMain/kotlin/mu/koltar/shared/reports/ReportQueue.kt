package mu.koltar.shared.reports

import kotlin.coroutines.cancellation.CancellationException
import kotlin.random.Random
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import mu.koltar.shared.KoltarException
import mu.koltar.shared.SubmitResult
import mu.koltar.shared.api.FixDto
import mu.koltar.shared.api.NewReport
import mu.koltar.shared.geo.Geo
import mu.koltar.shared.geo.GeoPoint
import mu.koltar.shared.geo.Region
import mu.koltar.shared.time.IsoTime

/** Current time in epoch milliseconds. Injected so tests control time. */
fun interface EpochClock {
    fun nowMs(): Long
}

/** Makes the `clientId` for each new report. */
fun interface ReportIdSource {
    fun next(): String
}

/** Random version-4 UUIDs in the usual 8-4-4-4-12 form, which the backend's clientId rule accepts. */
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

/** A report waiting to be sent. [fixAtMs] is the time of the GPS fix in [report]. */
@Serializable
data class QueuedReport(
    val report: NewReport,
    val createdAtMs: Long,
    val fixAtMs: Long,
    val attempts: Int = 0,
    val nextAttemptAtMs: Long = createdAtMs,
) {
    val clientId: String get() = report.clientId
}

/** A report the driver made recently, kept only for the local rate limit. */
@Serializable
data class RecentReport(val type: String, val atMs: Long)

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
    /**
     * Stored by the server (or already stored under the same clientId, or merged into a nearby
     * report). [result] is the server's answer when it could be read; its report id is what
     * `ReportsService.refine` takes.
     */
    data class Accepted(val result: SubmitResult? = null) : SendOutcome

    /** The server will never take this report; [code] is the backend error code. */
    data class Rejected(val code: String, val status: Int?) : SendOutcome

    /**
     * No signal, server error or throttled. [afterMs] is the `Retry-After` wait and [atMs] the
     * `retryAt` moment of a 429, when given; the queue prefers [atMs] when the phone clock
     * agrees with it (see [KoltarException.retryMoment]).
     */
    data class RetryLater(val afterMs: Long? = null, val atMs: Long? = null) : SendOutcome
}

/** Sends one report. Implemented over the API by `ReportsService.sender()`. */
fun interface ReportSender {
    suspend fun send(report: NewReport): SendOutcome
}

/**
 * Tunables for the queue. Times are milliseconds, distances metres. The defaults copy the
 * backend's rules, so the app can explain a refusal at once instead of after a failed send.
 */
data class ReportQueuePolicy(
    val maxPending: Int = 50,
    /** Reports of any type per rolling [windowMs]. */
    val maxReportsInWindow: Int = 20,
    val windowMs: Long = 60 * MINUTE_MS,
    /** Wait between two reports of the same type. */
    val cooldownMs: Map<ReportType, Long> = DEFAULT_COOLDOWNS,
    /** The report must lie within this distance of the GPS fix. */
    val maxDistanceFromFixMetres: Double = 500.0,
    /** The fix must be younger than this when the report button is pressed. */
    val maxFixAgeMs: Long = 2 * MINUTE_MS,
    /** The server accepts a queued report up to this long after its fix was taken. */
    val maxUploadDelayMs: Long = 24 * 60 * MINUTE_MS,
    /** Phone clocks drift; a fix further than this in the future is refused by the server. */
    val maxFixAheadMs: Long = 30_000L,
    val maxFixAccuracyMetres: Double = 100.0,
    val firstRetryDelayMs: Long = 5_000L,
    val maxRetryDelayMs: Long = 10 * MINUTE_MS,
) {
    init {
        require(maxPending > 0 && maxReportsInWindow > 0)
        require(firstRetryDelayMs > 0 && maxRetryDelayMs >= firstRetryDelayMs)
    }

    fun cooldownFor(type: ReportType): Long = cooldownMs[type] ?: DEFAULT_COOLDOWN_MS

    /** Wait before the next try after [attempts] failed tries: 5 s, 10 s, 20 s ... capped. */
    fun retryDelayMs(attempts: Int): Long {
        var d = firstRetryDelayMs
        repeat((attempts - 1).coerceAtLeast(0)) {
            if (d >= maxRetryDelayMs) return maxRetryDelayMs
            d *= 2
        }
        return d.coerceAtMost(maxRetryDelayMs)
    }

    companion object {
        const val MINUTE_MS = 60_000L
        const val DEFAULT_COOLDOWN_MS = 2 * MINUTE_MS

        /** The backend's per-type waits: police, closures, traffic lights and cameras wait longer. */
        val DEFAULT_COOLDOWNS: Map<ReportType, Long> = mapOf(
            ReportType.POLICE to 5 * MINUTE_MS,
            ReportType.CLOSURE to 5 * MINUTE_MS,
            ReportType.TRAFFIC_LIGHT to 5 * MINUTE_MS,
            ReportType.CAMERA to 5 * MINUTE_MS,
        )
    }
}

/** Why a new report was not taken. [retryAfterMs] tells the UI when the same report would be taken. */
sealed interface ReportRefusal {
    /** Too many reports in a short time. */
    data class TooMany(val limit: Int, val windowMs: Long, val retryAfterMs: Long) : ReportRefusal

    /** A report of the same type was made a moment ago. */
    data class TooSoon(val type: ReportType, val retryAfterMs: Long) : ReportRefusal

    /** The report or the fix is outside Mauritius and Rodrigues. */
    data object OutsideCoverage : ReportRefusal

    /** The GPS fix is too old (or too far in the future); a fresh one is needed. */
    data object StaleFix : ReportRefusal

    /** The fix is too imprecise to place a report on a road. */
    data class PoorAccuracy(val accuracyMetres: Double) : ReportRefusal

    /** The report is placed too far from where the phone is. */
    data class TooFarFromFix(val distanceMetres: Double) : ReportRefusal

    /** The subtype belongs to another type. */
    data object InvalidSubtype : ReportRefusal

    /** A side on a type that takes none, or `my_side` on an accident. */
    data object InvalidSide : ReportRefusal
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
    /** Dropped unsent: the GPS fix got too old for the server, or the report would have faded already. */
    val expired: List<QueuedReport> = emptyList(),
    /** Still waiting, with their next try time. */
    val retrying: List<QueuedReport> = emptyList(),
    /** The server's answer for each accepted report whose answer could be read, by clientId. */
    val submitted: Map<String, SubmitResult> = emptyMap(),
)

/**
 * Holds reports made with no signal and sends them when possible.
 *
 * - Each report gets a `clientId` when it is made; the server treats a repeat of the same id as
 *   the same report, so a send whose answer was lost can safely be tried again.
 * - Each report carries the GPS fix taken when the button was pressed, which must be younger
 *   than [ReportQueuePolicy.maxFixAgeMs] at that moment. The server dates the report by that fix
 *   and accepts it up to [ReportQueuePolicy.maxUploadDelayMs] later, so a report still waiting
 *   after that, or after its type's lifetime, is dropped as expired.
 * - Failed sends are retried with exponential backoff ([ReportQueuePolicy.retryDelayMs]).
 * - A report is removed once the server accepts it, rejects it for good (4xx), or it expires.
 * - A report is never sent twice at the same time, even when [flush] runs concurrently.
 * - The queue keeps at most [ReportQueuePolicy.maxPending] reports, dropping the oldest.
 * - New reports go through the same checks as on the server (coverage, fix age, accuracy and
 *   distance, per-type wait, hourly cap).
 */
class ReportQueue(
    private val store: ReportQueueStore,
    private val clock: EpochClock,
    private val ids: ReportIdSource,
    private val policy: ReportQueuePolicy,
) {
    constructor(store: ReportQueueStore, clock: EpochClock) :
        this(store, clock, RandomReportIds(), ReportQueuePolicy())

    private val mutex = Mutex()
    private var state: ReportQueueState? = null
    private val inFlight = mutableSetOf<String>()

    /**
     * Checks the local rules and, if they pass, queues a new report. Does not send it.
     *
     * @param type what is reported.
     * @param subtype null for a one-tap report; the subtype can be set within 60 s of the
     *   server receiving it with `ReportsService.refine`.
     * @param position where the report goes, usually the fix position or a point just ahead.
     * @param fix the phone's GPS fix when the report button was pressed.
     * @param untilMs closures only: when the road opens again, if the driver knows.
     * @param side police and accidents only (see [ReportType.sides]); null is the driver's own side.
     */
    suspend fun enqueue(
        type: ReportType,
        subtype: ReportSubtype?,
        position: GeoPoint,
        headingDeg: Double?,
        fix: GpsFix,
        untilMs: Long? = null,
        side: ReportSide? = null,
    ): EnqueueResult = mutex.withLock {
        if (!type.accepts(subtype)) return@withLock EnqueueResult.Refused(ReportRefusal.InvalidSubtype)
        if (!type.accepts(side)) return@withLock EnqueueResult.Refused(ReportRefusal.InvalidSide)
        val now = clock.nowMs()
        val s = current()
        val keepFor = maxOf(policy.windowMs, policy.cooldownMs.values.maxOrNull() ?: 0L, ReportQueuePolicy.DEFAULT_COOLDOWN_MS)
        val recent = s.recent.filter { now - it.atMs < keepFor }
        refusal(type, position, fix, recent, now)?.let {
            if (recent.size != s.recent.size) update(s.copy(recent = recent))
            return@withLock EnqueueResult.Refused(it)
        }
        val report = NewReport(
            type = type.wireId,
            subtype = subtype?.wireId,
            lat = position.lat,
            lng = position.lon,
            heading = headingDeg,
            fix = FixDto.from(fix),
            clientId = ids.next(),
            until = if (type == ReportType.CLOSURE) untilMs?.let { IsoTime.format(it) } else null,
            side = side?.wireId,
        )
        val item = QueuedReport(report = report, createdAtMs = now, fixAtMs = fix.atMs)
        var pending = s.pending + item
        var dropped: QueuedReport? = null
        if (pending.size > policy.maxPending) {
            dropped = pending.minBy { it.createdAtMs }
            pending = pending - dropped
        }
        update(ReportQueueState(pending = pending, recent = recent + RecentReport(type.wireId, now)))
        EnqueueResult.Queued(item, dropped)
    }

    /** [enqueue] for a report whose subtype is already chosen. */
    suspend fun enqueue(
        subtype: ReportSubtype,
        position: GeoPoint,
        headingDeg: Double?,
        fix: GpsFix,
        untilMs: Long? = null,
        side: ReportSide? = null,
    ): EnqueueResult = enqueue(subtype.type, subtype, position, headingDeg, fix, untilMs, side)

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
                .filter { it.nextAttemptAtMs <= now && it.clientId !in inFlight }
                .sortedBy { it.createdAtMs }
            inFlight += ready.map { it.clientId }
            ready to old
        }

        val accepted = mutableListOf<QueuedReport>()
        val rejected = mutableListOf<QueuedReport>()
        val retrying = mutableListOf<QueuedReport>()
        val submitted = mutableMapOf<String, SubmitResult>()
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
                    inFlight -= item.clientId
                    when (outcome) {
                        is SendOutcome.Accepted -> {
                            remove(item)
                            accepted += item
                            outcome.result?.let { submitted[item.clientId] = it }
                        }
                        is SendOutcome.Rejected -> {
                            remove(item)
                            rejected += item
                        }
                        is SendOutcome.RetryLater -> retrying += reschedule(item, outcome, clock.nowMs())
                    }
                }
                index++
                if (outcome is SendOutcome.RetryLater) break
            }
        } finally {
            // Release whatever was claimed but not tried: stopped early or cancelled mid-send.
            val untried = due.drop(index).map { it.clientId }.toSet()
            if (untried.isNotEmpty()) withContext(NonCancellable) { mutex.withLock { inFlight -= untried } }
        }
        return FlushResult(accepted, rejected, expired, retrying, submitted)
    }

    /**
     * Takes a report back before it goes: true when it was still waiting and is now dropped, so
     * the server never sees it. False when it is being sent right now or has already gone; then
     * withdraw it with `ReportsService.withdraw` once its answer is known. It still counts for
     * the local per-type wait and hourly cap, as a withdrawn report does on the server.
     */
    suspend fun cancel(clientId: String): Boolean = mutex.withLock {
        if (clientId in inFlight) return@withLock false
        val s = current()
        if (s.pending.none { it.clientId == clientId }) return@withLock false
        update(s.copy(pending = s.pending.filterNot { it.clientId == clientId }))
        true
    }

    /** Reports still waiting, oldest first. */
    suspend fun pending(): List<QueuedReport> = mutex.withLock { current().pending.sortedBy { it.createdAtMs } }

    /** When the next report becomes due, or null when nothing is waiting. Lets the platform schedule a wake-up. */
    suspend fun nextAttemptAtMs(): Long? = mutex.withLock {
        current().pending.filter { it.clientId !in inFlight }.minOfOrNull { it.nextAttemptAtMs }
    }

    /** Sends everything waiting at the next [flush], for example when the phone gets signal back. */
    suspend fun retryNow() = mutex.withLock {
        val now = clock.nowMs()
        val s = current()
        update(s.copy(pending = s.pending.map { it.copy(nextAttemptAtMs = minOf(it.nextAttemptAtMs, now)) }))
    }

    private fun refusal(type: ReportType, position: GeoPoint, fix: GpsFix, recent: List<RecentReport>, now: Long): ReportRefusal? {
        if (Region.of(position) == null || Region.of(fix.position) == null) return ReportRefusal.OutsideCoverage
        if (now - fix.atMs >= policy.maxFixAgeMs || fix.atMs - now > policy.maxFixAheadMs) return ReportRefusal.StaleFix
        if (fix.accuracyM.isNaN() || fix.accuracyM > policy.maxFixAccuracyMetres) return ReportRefusal.PoorAccuracy(fix.accuracyM)
        val distance = Geo.distance(position, fix.position)
        if (distance > policy.maxDistanceFromFixMetres) return ReportRefusal.TooFarFromFix(distance)

        val wait = policy.cooldownFor(type)
        val lastSameType = recent.filter { it.type == type.wireId }.maxOfOrNull { it.atMs }
        if (lastSameType != null && now - lastSameType < wait) {
            return ReportRefusal.TooSoon(type, lastSameType + wait - now)
        }

        val inWindow = recent.filter { now - it.atMs < policy.windowMs }.sortedBy { it.atMs }
        if (inWindow.size >= policy.maxReportsInWindow) {
            // Allowed again once enough of the oldest ones leave the window.
            val freeing = inWindow[inWindow.size - policy.maxReportsInWindow]
            return ReportRefusal.TooMany(policy.maxReportsInWindow, policy.windowMs, freeing.atMs + policy.windowMs - now)
        }
        return null
    }

    private fun isExpired(item: QueuedReport, now: Long): Boolean {
        if (now - item.fixAtMs >= policy.maxUploadDelayMs) return true
        val type = ReportType.fromWireId(item.report.type) ?: return true
        val subtype = item.report.subtype?.let { ReportSubtype.fromWire(type.wireId, it) ?: return true }
        return now - item.createdAtMs >= type.lifetimeMinutes(subtype) * ReportQueuePolicy.MINUTE_MS
    }

    private fun remove(item: QueuedReport) {
        val s = current()
        update(s.copy(pending = s.pending.filterNot { it.clientId == item.clientId }))
    }

    private fun reschedule(item: QueuedReport, outcome: SendOutcome.RetryLater, now: Long): List<QueuedReport> {
        val s = current()
        // The item may have been dropped by the cap while it was being sent.
        val stored = s.pending.firstOrNull { it.clientId == item.clientId } ?: return emptyList()
        val attempts = stored.attempts + 1
        val serverHintMs = KoltarException.retryMoment(now, outcome.atMs, outcome.afterMs)?.let { it - now } ?: 0L
        val wait = maxOf(policy.retryDelayMs(attempts), serverHintMs)
        val next = stored.copy(attempts = attempts, nextAttemptAtMs = now + wait)
        update(s.copy(pending = s.pending.map { if (it.clientId == item.clientId) next else it }))
        return listOf(next)
    }

    private fun current(): ReportQueueState = state ?: store.load().also { state = it }

    private fun update(new: ReportQueueState) {
        state = new
        store.save(new)
    }
}
