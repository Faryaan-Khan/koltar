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

/** The seven types in the report sheet, in its order (Hick's law: no more than seven). */
enum class SheetReport(val type: ReportType, val subtypes: List<String>) {
    JAM(ReportType.JAM, listOf("moderate", "heavy", "standstill")),
    POLICE(ReportType.POLICE, listOf("my_side", "other_side")),
    ACCIDENT(ReportType.ACCIDENT, listOf("minor", "major", "other_side")),
    HAZARD(ReportType.HAZARD, listOf("object", "pothole", "stopped_vehicle", "animal")),
    FLOOD(ReportType.FLOOD, listOf("passable", "impassable")),
    CLOSED(ReportType.CLOSURE, listOf("both_directions")),
    SIGNAL(ReportType.TRAFFIC_LIGHT, emptyList()),
}

/** The phone's position when Report was tapped, which goes with the report. */
data class ReportFix(val position: LatLng, val headingDegrees: Float?, val accuracyMetres: Double?, val ageMs: Long)

data class OutgoingReport(val kind: SheetReport, val fix: ReportFix)

/** What the sender gives back, so the report can be refined or taken back. */
data class ReportReceipt(val id: String)

/**
 * Where a report goes. A report is sent on the first tap; the subtype chosen on the Undo bar
 * refines it, and Undo takes it back. The backend client (shared ReportsService through
 * ReportQueue) implements this; [LocalReportSink] keeps reports on the phone until then.
 */
interface ReportSink {
    suspend fun send(report: OutgoingReport): ReportReceipt
    suspend fun refine(receipt: ReportReceipt, subtype: String)
    suspend fun undo(receipt: ReportReceipt)
}

/** Accepts every report on the phone and sends nothing over the network. */
class LocalReportSink : ReportSink {
    private var next = 0
    private val _sent = linkedMapOf<String, Pair<OutgoingReport, String?>>()

    /** What has been sent and not taken back, with the chosen subtype. */
    val sent: List<Pair<OutgoingReport, String?>> get() = _sent.values.toList()

    override suspend fun send(report: OutgoingReport): ReportReceipt {
        val id = "local-${next++}"
        _sent[id] = report to null
        return ReportReceipt(id)
    }

    override suspend fun refine(receipt: ReportReceipt, subtype: String) {
        val current = _sent[receipt.id] ?: return
        _sent[receipt.id] = current.first to subtype
    }

    override suspend fun undo(receipt: ReportReceipt) {
        _sent.remove(receipt.id)
    }
}

/** The Undo bar after a report. */
sealed interface ReportBar {
    val kind: SheetReport

    /** Sent; the subtype may still be chosen until the 5 s timer runs out. */
    data class Sent(override val kind: SheetReport, val road: String?, val subtype: String?, val startedAtMs: Long) : ReportBar

    /** The sender failed; the bar becomes a retry line. */
    data class Failed(override val kind: SheetReport, val road: String?) : ReportBar
}

/**
 * Sends a report the moment its badge is tapped and shows the Undo bar at once, before the
 * sender answers (Doherty threshold). The bar holds for [undoMs]; a subtype tapped on it refines
 * the report; Undo takes it back.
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

    fun refine(subtype: String) {
        val current = _bar.value as? ReportBar.Sent ?: return
        if (subtype !in current.kind.subtypes) return
        _bar.value = current.copy(subtype = subtype)
        scope.launch {
            sending?.join()
            receipt?.let { runCatchingSink { sink.refine(it, subtype) } }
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
