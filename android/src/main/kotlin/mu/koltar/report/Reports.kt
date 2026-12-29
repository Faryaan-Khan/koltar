package mu.koltar.report

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import mu.koltar.model.LatLng
import mu.koltar.shared.reports.ReportType

/**
 * A choice on the Undo bar after a one-tap report: a [subtype], or for police and accidents the
 * [side] of the road. Both are optional on the wire (`PATCH /v1/reports/{id}`).
 */
data class ReportChoice(val subtype: String? = null, val side: String? = null) {
    companion object {
        const val MY_SIDE = "my_side"
        const val OTHER_SIDE = "other_side"
    }
}

private fun subtypeChoices(vararg ids: String) = ids.map { ReportChoice(subtype = it) }

private fun sideChoices(vararg ids: String) = ids.map { ReportChoice(side = it) }

/**
 * The seven types in the report sheet, in its order (Hick's law: no more than seven), with the
 * choices the Undo bar offers. Every type goes out on one tap with no subtype.
 */
enum class SheetReport(val type: ReportType, val choices: List<ReportChoice>) {
    JAM(ReportType.JAM, subtypeChoices("moderate", "heavy", "standstill")),
    POLICE(ReportType.POLICE, sideChoices(ReportChoice.MY_SIDE, ReportChoice.OTHER_SIDE)),
    ACCIDENT(ReportType.ACCIDENT, subtypeChoices("minor", "major") + sideChoices(ReportChoice.OTHER_SIDE)),
    HAZARD(ReportType.HAZARD, subtypeChoices("object", "pothole", "stopped_vehicle", "animal")),
    FLOOD(ReportType.FLOOD, subtypeChoices("passable", "impassable")),
    CLOSED(ReportType.CLOSURE, emptyList()),
    SIGNAL(ReportType.TRAFFIC_LIGHT, emptyList()),
    ;

    /** The subtypes among [choices], as the backend names them. */
    val subtypes: List<String> get() = choices.mapNotNull { it.subtype }

    /** The sides of the road among [choices]. */
    val sides: List<String> get() = choices.mapNotNull { it.side }
}

/** The phone's position when Report was tapped, which goes with the report. */
data class ReportFix(val position: LatLng, val headingDegrees: Float?, val accuracyMetres: Double?, val ageMs: Long)

data class OutgoingReport(val kind: SheetReport, val fix: ReportFix)

/** What the sender gives back, so the report can be refined or taken back. */
data class ReportReceipt(val id: String)

/**
 * Where a report goes. A report is sent on the first tap with no subtype; what is chosen on the
 * Undo bar refines it (subtype and side, either may be null), and Undo takes it back. The
 * backend client (shared ReportsService through ReportQueue, then `PATCH /v1/reports/{id}`)
 * implements this; [LocalReportSink] keeps reports on the phone until then.
 */
interface ReportSink {
    suspend fun send(report: OutgoingReport): ReportReceipt
    suspend fun refine(receipt: ReportReceipt, subtype: String?, side: String?)
    suspend fun undo(receipt: ReportReceipt)
}

/** A report as [LocalReportSink] holds it. */
data class SentReport(val report: OutgoingReport, val subtype: String? = null, val side: String? = null)

/** Accepts every report on the phone and sends nothing over the network. */
class LocalReportSink : ReportSink {
    private var next = 0
    private val _sent = linkedMapOf<String, SentReport>()

    /** What has been sent and not taken back, with what was chosen on the Undo bar. */
    val sent: List<SentReport> get() = _sent.values.toList()

    override suspend fun send(report: OutgoingReport): ReportReceipt {
        val id = "local-${next++}"
        _sent[id] = SentReport(report)
        return ReportReceipt(id)
    }

    override suspend fun refine(receipt: ReportReceipt, subtype: String?, side: String?) {
        val current = _sent[receipt.id] ?: return
        _sent[receipt.id] = current.copy(subtype = subtype, side = side)
    }

    override suspend fun undo(receipt: ReportReceipt) {
        _sent.remove(receipt.id)
    }
}

/** The Undo bar after a report. */
sealed interface ReportBar {
    val kind: SheetReport

    /** Sent; a subtype or side may still be chosen until the 5 s timer runs out. */
    data class Sent(
        override val kind: SheetReport,
        val road: String?,
        val subtype: String?,
        val startedAtMs: Long,
        val side: String? = null,
    ) : ReportBar {
        /** Whether [choice] is the one chosen. */
        fun isChosen(choice: ReportChoice): Boolean =
            (choice.subtype != null && choice.subtype == subtype) || (choice.side != null && choice.side == side)
    }

    /** The sender failed; the bar becomes a retry line. */
    data class Failed(override val kind: SheetReport, val road: String?) : ReportBar
}

/**
 * Sends a report the moment its badge is tapped, with no subtype, and shows the Undo bar at
 * once, before the sender answers (Doherty threshold). The bar holds for [undoMs]; a subtype or
 * side tapped on it refines the report, keeping what was chosen before; Undo takes it back.
 */
class ReportController(
    private val scope: CoroutineScope,
    private val sink: ReportSink,
    private val clock: () -> Long,
    private val undoMs: Long = UNDO_MS,
) {
    private val _bar = MutableStateFlow<ReportBar?>(null)
    val bar: StateFlow<ReportBar?> = _bar.asStateFlow()

    private var receipt: ReportReceipt? = null
    private var sending: Job? = null
    private var timer: Job? = null
    private var last: OutgoingReport? = null

    fun report(kind: SheetReport, fix: ReportFix, road: String?) {
        val outgoing = OutgoingReport(kind, fix)
        last = outgoing
        receipt = null
        _bar.value = ReportBar.Sent(kind, road, subtype = null, startedAtMs = clock())
        send(outgoing, road)
        timer?.cancel()
        timer = scope.launch {
            delay(undoMs)
            if (_bar.value is ReportBar.Sent) _bar.value = null
        }
    }

    fun refine(choice: ReportChoice) {
        val current = _bar.value as? ReportBar.Sent ?: return
        if (choice !in current.kind.choices) return
        val next = current.copy(subtype = choice.subtype ?: current.subtype, side = choice.side ?: current.side)
        _bar.value = next
        scope.launch {
            sending?.join()
            receipt?.let { runCatchingSink { sink.refine(it, next.subtype, next.side) } }
        }
    }

    fun undo() {
        timer?.cancel()
        _bar.value = null
        scope.launch {
            sending?.join()
            receipt?.let { runCatchingSink { sink.undo(it) } }
            receipt = null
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

    private fun send(outgoing: OutgoingReport, road: String?) {
        sending = scope.launch {
            try {
                receipt = sink.send(outgoing)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                timer?.cancel()
                _bar.value = ReportBar.Failed(outgoing.kind, road)
            }
        }
    }

    private suspend fun runCatchingSink(block: suspend () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // A refine or undo that fails leaves the report as sent; the server expires it.
        }
    }

    companion object {
        const val UNDO_MS = 5_000L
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
