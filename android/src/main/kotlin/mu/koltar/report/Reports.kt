package mu.koltar.report

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import mu.koltar.model.LatLng
import mu.koltar.shared.KoltarException
import mu.koltar.shared.reports.Report
import mu.koltar.shared.reports.ReportSheet
import mu.koltar.shared.reports.ReportSide
import mu.koltar.shared.reports.ReportSubtype
import mu.koltar.shared.reports.ReportType
import mu.koltar.shared.reports.SheetChoice

/**
 * A capsule on the Undo bar after a one-tap report. [key] is the sheet's string key
 * ([ReportSheet.keysFor], or [TOWARDS_KEY] for a closure chip that names [place]); [choice] is
 * what `PATCH /v1/reports/{id}` sends for it.
 */
data class ReportChoice(val key: String, val choice: SheetChoice, val place: String? = null) {
    companion object {
        /** String key of the closure chips that name a place: "Towards {place}". */
        const val TOWARDS_KEY = "cl_towards"

        /** The fixed capsules for [type], in the sheet's order, from the shared report sheet. */
        fun fixedFor(type: ReportType): List<ReportChoice> =
            ReportSheet.keysFor(type).mapNotNull { key -> ReportSheet.choiceFor(key)?.let { ReportChoice(key, it) } }
    }
}

/**
 * The seven types in the report sheet, in its order (Hick's law: no more than seven). Every type
 * goes out on one tap with no subtype; the Undo bar offers [ReportChoice.fixedFor] its type.
 */
enum class SheetReport(val type: ReportType) {
    JAM(ReportType.JAM),
    POLICE(ReportType.POLICE),
    ACCIDENT(ReportType.ACCIDENT),
    HAZARD(ReportType.HAZARD),
    FLOOD(ReportType.FLOOD),
    CLOSED(ReportType.CLOSURE),
    SIGNAL(ReportType.TRAFFIC_LIGHT),
}

/** The phone's position when Report was tapped, which goes with the report. */
data class ReportFix(val position: LatLng, val headingDegrees: Float?, val accuracyMetres: Double?, val ageMs: Long)

data class OutgoingReport(val kind: SheetReport, val fix: ReportFix)

/**
 * What the sender gives back, so the report can be refined or taken back. [queued] is true when
 * the report is waiting on the phone for signal; it is refined once it reaches the server.
 */
/**
 * The sender's answer for a report. [editableUntilMs] is the end of the server's window for
 * changing it (its `editableUntil`, else `receivedAt` + 60 s); null when the server has not
 * answered yet or the report was counted as a confirmation of another one.
 */
data class ReportReceipt(val id: String, val queued: Boolean = false, val editableUntilMs: Long? = null)

/**
 * A report that cannot go: refused on the phone by the backend's rules or by the server for good.
 * [code] is the backend error code (string `error.<code>`); [retryAtMs] is when the same report
 * would be taken, when known.
 */
class ReportSendException(val code: String, val retryAtMs: Long? = null) : Exception(code)

/** A reason shown on the Undo bar: the backend error [code] and, for waits, when it ends. */
data class ReportError(val code: String, val retryAtMs: Long? = null)

/**
 * Where a report goes. A report is sent on the first tap with no subtype; what is chosen on the
 * Undo bar refines it (subtype and side, either may be null), and Undo takes it back.
 * [SharedReportSink] sends through the shared ReportQueue and ReportsService.
 */
interface ReportSink {
    /** Throws [ReportSendException] when the report cannot go. */
    suspend fun send(report: OutgoingReport): ReportReceipt

    /** Throws [KoltarException] with a refine code (`edit_window_closed` and others). */
    suspend fun refine(receipt: ReportReceipt, subtype: ReportSubtype?, side: ReportSide?)

    suspend fun undo(receipt: ReportReceipt)
}

/** The Undo bar after a report. */
sealed interface ReportBar {
    val kind: SheetReport

    /** Which report the bar is for, so a late answer for an earlier report changes nothing. */
    val serial: Long

    /**
     * Sent (or [queued] on the phone); a capsule from [choices] may still be tapped until
     * [endsAtMs], the server's edit deadline once it answers. [error] is the last refine refusal.
     */
    data class Sent(
        override val kind: SheetReport,
        val road: String?,
        val startedAtMs: Long,
        override val serial: Long = 0,
        val endsAtMs: Long = startedAtMs + ReportController.UNDO_MS,
        val choices: List<ReportChoice> = ReportChoice.fixedFor(kind.type),
        val subtype: ReportSubtype? = null,
        val side: ReportSide? = null,
        val queued: Boolean = false,
        val error: ReportError? = null,
    ) : ReportBar {
        /** Whether [choice] is the one chosen. */
        fun isChosen(choice: ReportChoice): Boolean {
            val c = choice.choice
            return if (c.subtype != null) c.subtype == subtype else c.side != null && c.side == side
        }
    }

    /** The report did not go; the bar becomes a retry line, with the reason when there is one. */
    data class Failed(
        override val kind: SheetReport,
        val road: String?,
        override val serial: Long = 0,
        val error: ReportError? = null,
    ) : ReportBar
}

/**
 * Sends a report the moment its badge is tapped, with no subtype, and shows the Undo bar at
 * once, before the sender answers (Doherty threshold). The bar holds until the server's edit
 * deadline from the answer, or [undoMs] after the send while there is no answer; a capsule
 * tapped on it refines the report, keeping what was chosen before; Undo takes it back.
 *
 * Closures also get "Towards {place}" capsules from [towardsChoices] (the places ahead of and
 * behind the driver); with none, only "Both directions" is offered.
 */
class ReportController(
    private val scope: CoroutineScope,
    private val sink: ReportSink,
    private val clock: () -> Long,
    private val undoMs: Long = UNDO_MS,
    private val towardsChoices: suspend (ReportFix) -> List<ReportChoice> = { emptyList() },
) {
    private val _bar = MutableStateFlow<ReportBar?>(null)
    val bar: StateFlow<ReportBar?> = _bar.asStateFlow()

    private var serial = 0L
    /** The send of the report on the bar; its answer is null when the report did not go. */
    private var sending: Deferred<ReportReceipt?>? = null
    private var refining: Job? = null
    private var timer: Job? = null
    private var last: OutgoingReport? = null

    fun report(kind: SheetReport, fix: ReportFix, road: String?) {
        val outgoing = OutgoingReport(kind, fix)
        val mine = ++serial
        last = outgoing
        val now = clock()
        _bar.value = ReportBar.Sent(kind, road, startedAtMs = now, serial = mine, endsAtMs = now + undoMs)
        send(outgoing, road, mine)
        closeAt(mine, now + undoMs)
        if (kind.type == ReportType.CLOSURE) {
            scope.launch {
                val towards = try {
                    towardsChoices(fix)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    emptyList()
                }
                if (towards.isNotEmpty()) updateSent(mine) { it.copy(choices = towards + it.choices) }
            }
        }
    }

    fun refine(choice: ReportChoice) {
        val current = _bar.value as? ReportBar.Sent ?: return
        if (choice !in current.choices) return
        val next = current.copy(
            subtype = choice.choice.subtype ?: current.subtype,
            side = choice.choice.side ?: current.side,
            error = null,
        )
        _bar.value = next
        val previous = refining
        val pending = sending
        refining = scope.launch {
            previous?.join()
            val r = pending?.await() ?: return@launch
            try {
                sink.refine(r, next.subtype, next.side)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val code = (e as? KoltarException)?.code ?: UNKNOWN_CODE
                updateSent(next.serial) { it.copy(error = ReportError(code)) }
            }
        }
    }

    fun undo() {
        timer?.cancel()
        _bar.value = null
        val pending = sending ?: return
        val choosing = refining
        sending = null
        scope.launch {
            choosing?.join()
            val r = pending.await() ?: return@launch
            quietly { sink.undo(r) }
        }
    }

    fun retry() {
        val failed = _bar.value as? ReportBar.Failed ?: return
        val outgoing = last ?: return
        report(failed.kind, outgoing.fix, failed.road)
    }

    fun dismiss() {
        timer?.cancel()
        _bar.value = null
    }

    private fun send(outgoing: OutgoingReport, road: String?, mine: Long) {
        sending = scope.async {
            try {
                sink.send(outgoing).also { r ->
                    if (r.queued) updateSent(mine) { it.copy(queued = true) }
                    r.editableUntilMs?.let { deadline(mine, it) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: ReportSendException) {
                fail(outgoing, road, mine, ReportError(e.code, e.retryAtMs))
                null
            } catch (e: Exception) {
                fail(outgoing, road, mine, null)
                null
            }
        }
    }

    private fun fail(outgoing: OutgoingReport, road: String?, mine: Long, error: ReportError?) {
        if (serial != mine) return
        timer?.cancel()
        _bar.value = ReportBar.Failed(outgoing.kind, road, mine, error)
    }

    /**
     * Moves the bar's end to the server's edit deadline. A deadline more than [undoMs] away on
     * the phone clock is held to [undoMs], so a phone clock that runs behind cannot keep the bar
     * up longer than the window.
     */
    private fun deadline(mine: Long, untilMs: Long) {
        val now = clock()
        val endsAt = untilMs.coerceIn(now, now + undoMs)
        val current = _bar.value as? ReportBar.Sent ?: return
        if (current.serial != mine) return
        _bar.value = current.copy(endsAtMs = endsAt)
        closeAt(mine, endsAt)
    }

    private fun closeAt(mine: Long, endsAtMs: Long) {
        timer?.cancel()
        timer = scope.launch {
            delay((endsAtMs - clock()).coerceAtLeast(0))
            val current = _bar.value
            if (current is ReportBar.Sent && current.serial == mine) _bar.value = null
        }
    }

    private fun updateSent(mine: Long, change: (ReportBar.Sent) -> ReportBar.Sent) {
        val current = _bar.value as? ReportBar.Sent ?: return
        if (current.serial == mine) _bar.value = change(current)
    }

    private suspend fun quietly(block: suspend () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // An undo that fails leaves the report as sent; the server expires it.
        }
    }

    companion object {
        /** How long the bar holds while the server has not answered: its 60 s edit window. */
        const val UNDO_MS = Report.REFINE_WINDOW_MS
        const val UNKNOWN_CODE = "unknown"
    }
}

/** How a road appears in a sentence: French needs "la" before a numbered road (la M1) and nothing before a named one. */
enum class RoadForm { NUMBERED, NAMED, NONE }

object RoadNames {
    private val numbered = Regex("""^[MABR]\d+[A-Z]?$""")

    fun form(road: String?): RoadForm = when {
        road.isNullOrBlank() -> RoadForm.NONE
        numbered.matches(road.trim()) -> RoadForm.NUMBERED
        else -> RoadForm.NAMED
    }
}
