package mu.koltar.shared

import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Clock
import kotlin.time.ExperimentalTime
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import mu.koltar.shared.api.AlongRouteRequest
import mu.koltar.shared.api.ApiClient
import mu.koltar.shared.api.FixDto
import mu.koltar.shared.api.NewReport
import mu.koltar.shared.api.ReportDto
import mu.koltar.shared.api.RefineRequest
import mu.koltar.shared.api.RefineResponseDto
import mu.koltar.shared.api.SubmitResponseDto
import mu.koltar.shared.api.VoteKind
import mu.koltar.shared.api.VoteRequest
import mu.koltar.shared.api.encodePathSegment
import mu.koltar.shared.geo.BoundingBox
import mu.koltar.shared.geo.GeoPoint
import mu.koltar.shared.geo.Polyline6
import mu.koltar.shared.reports.EpochClock
import mu.koltar.shared.reports.GpsFix
import mu.koltar.shared.reports.Report
import mu.koltar.shared.reports.ReportSide
import mu.koltar.shared.reports.ReportSubtype
import mu.koltar.shared.reports.ReportType
import mu.koltar.shared.reports.ReportSender
import mu.koltar.shared.reports.SendOutcome
import mu.koltar.shared.time.IsoTime

/**
 * Reports in an area or along a route. Entries this app version cannot read (a type added on
 * the server later, a malformed entry) are counted in [skipped] instead of failing the answer.
 */
data class ReportsSnapshot(val generatedAtMs: Long?, val reports: List<Report>, val skipped: Int)

/**
 * Answer to a new report. [merged] is true when it counted as a confirmation of [report]; that
 * report belongs to another driver and cannot be refined, so [canRefine] is false.
 * Otherwise [Report.receivedAtMs] is the server's arrival time when the answer gives it, or else
 * the phone's time just before the request went out, which ends the refine window a little early
 * rather than late.
 *
 * [withdrawUntilMs] ends the window for [ReportsService.withdraw]: the upload's own
 * `editableUntil`, else its `receivedAt` + 60 s, else the phone's send time + 60 s. For a merged
 * answer it is the upload's window, not the other report's. [withdrawn] is true when a retried
 * upload had already been taken back; there is nothing left to refine or withdraw.
 */
data class SubmitResult(
    val report: Report,
    val merged: Boolean,
    val withdrawUntilMs: Long? = if (merged) null else report.refinableUntilMs,
    val withdrawn: Boolean = false,
) {
    val canRefine: Boolean get() = !merged && !withdrawn

    /** True while the subtype and side may still be picked with [ReportsService.refine]. */
    fun isRefinable(nowMs: Long): Boolean = canRefine && report.isRefinable(nowMs)

    /** True while the upload may still be taken back with [ReportsService.withdraw]. */
    fun isWithdrawable(nowMs: Long): Boolean = !withdrawn && withdrawUntilMs?.let { nowMs <= it } ?: false
}

/** Answer to a refinement. [changed] is false when the report already had those values. */
data class RefineResult(val report: Report, val changed: Boolean)

/** Answer to a vote. */
sealed interface VoteResult {
    data class Updated(val report: Report) : VoteResult

    /** Enough "gone" votes: the report left the map. */
    data object Removed : VoteResult
}

class ReportsService internal constructor(
    private val api: ApiClient,
    internal var clock: EpochClock = SystemClock,
) {

    /**
     * `GET /v1/reports?bbox=west,south,east,north`. The server allows boxes up to 0.5° on each side.
     * Sends the driver headers when signed in, so established accounts also get unconfirmed fixed
     * cameras ([Report.unconfirmed]); show those on the map only.
     */
    @Throws(KoltarException::class, CancellationException::class)
    suspend fun inArea(bbox: BoundingBox): ReportsSnapshot =
        api.decode(api.get("/v1/reports?bbox=${bbox.toQuery()}", ApiClient.Auth.DRIVER_IF_SIGNED_IN), ::readSnapshot)

    /**
     * `POST /v1/reports/along-route`: reports within [bufferM] metres of [route], nearest along
     * the route first, each with [Report.distanceAlongM]. [DEFAULT_BUFFER_M] suits most roads.
     */
    @Throws(KoltarException::class, CancellationException::class)
    suspend fun alongRoute(route: List<GeoPoint>, bufferM: Int): ReportsSnapshot {
        require(route.size >= 2) { "a route needs at least two points" }
        val body = ApiClient.json.encodeToString(AlongRouteRequest.serializer(), AlongRouteRequest(Polyline6.encode(route), bufferM))
        return api.decode(api.post("/v1/reports/along-route", body), ::readSnapshot)
    }

    /**
     * `POST /v1/reports`. Usually called through the offline queue via [sender]. A report may
     * go without a subtype (one tap) and get it within 60 s from [refine].
     */
    @Throws(KoltarException::class, CancellationException::class)
    suspend fun submit(report: NewReport): SubmitResult {
        val body = ApiClient.json.encodeToString(NewReport.serializer(), report)
        val sentAtMs = clock.nowMs()
        val answer = api.post("/v1/reports", body, ApiClient.Auth.DRIVER)
        return api.decode(answer) { el ->
            val dto = ApiClient.json.decodeFromJsonElement(SubmitResponseDto.serializer(), el)
            val r = dto.report.toReport() ?: throw IllegalArgumentException("unknown report type ${dto.report.type}")
            if (dto.merged) {
                val received = IsoTime.parseOrNull(dto.receivedAt) ?: sentAtMs
                val until = IsoTime.parseOrNull(dto.editableUntil) ?: (received + Report.REFINE_WINDOW_MS)
                SubmitResult(r.copy(receivedAtMs = null, editableUntilMs = null), merged = true, withdrawUntilMs = until, withdrawn = dto.withdrawn)
            } else {
                SubmitResult(r.copy(receivedAtMs = r.receivedAtMs ?: sentAtMs), merged = false, withdrawn = dto.withdrawn)
            }
        }
    }

    /**
     * `PATCH /v1/reports/{id}`: picks the subtype and/or the side of the driver's own report
     * within 60 s of the server receiving it. A null argument keeps the current value; at least
     * one must be given. Server refusals come as [KoltarException] with code
     * `edit_window_closed` (too late, or a change of a camera's kind or of side after another
     * driver confirmed it), `not_report_owner`, `report_not_active`, `invalid_side` or
     * `invalid_subtype`. Sending the values the report already has is safe at any time and
     * answers [RefineResult.changed] false.
     */
    @Throws(KoltarException::class, CancellationException::class)
    suspend fun refine(reportId: String, subtype: ReportSubtype?, side: ReportSide?): RefineResult {
        require(reportId.isNotBlank()) { "report id is blank" }
        checkRefinement(subtype?.type, subtype, side)
        return sendRefinement(reportId, subtype, side)
    }

    /**
     * [refine] for a report from [submit]: also checks the subtype and side against the
     * report's type, and refuses at once with `edit_window_closed` once
     * [Report.refinableUntilMs] has passed on the phone clock.
     */
    @Throws(KoltarException::class, CancellationException::class)
    suspend fun refine(report: Report, subtype: ReportSubtype?, side: ReportSide?): RefineResult {
        checkRefinement(report.type, subtype, side)
        val until = report.refinableUntilMs
        val unchanged = (subtype == null || subtype == report.subtype) && (side == null || side == (report.side ?: ReportSide.MY_SIDE))
        if (!unchanged && until != null && clock.nowMs() > until) {
            throw KoltarException(EDIT_WINDOW_CLOSED, "edit window closed")
        }
        return sendRefinement(report.id, subtype, side)
    }

    private suspend fun sendRefinement(reportId: String, subtype: ReportSubtype?, side: ReportSide?): RefineResult {
        val request = RefineRequest(subtype = subtype?.wireId, side = side?.wireId)
        val body = ApiClient.json.encodeToString(RefineRequest.serializer(), request)
        val answer = api.patch("/v1/reports/${encodePathSegment(reportId)}", body, ApiClient.Auth.DRIVER)
        return api.decode(answer) { el ->
            val dto = ApiClient.json.decodeFromJsonElement(RefineResponseDto.serializer(), el)
            val r = dto.report.toReport() ?: throw IllegalArgumentException("unknown report type ${dto.report.type}")
            RefineResult(r, dto.changed)
        }
    }

    /** The local rules of [refine]: something to change, a subtype of [type], a side [type] takes. */
    private fun checkRefinement(type: ReportType?, subtype: ReportSubtype?, side: ReportSide?) {
        if (subtype == null && side == null) throw KoltarException(INVALID_SUBTYPE, "nothing to change")
        if (type != null && !type.accepts(subtype)) throw KoltarException(INVALID_SUBTYPE, "not a ${type.wireId} subtype")
        if (side != null && type != null && !type.accepts(side)) {
            throw KoltarException(INVALID_SIDE, "${type.wireId} takes no ${side.wireId}")
        }
    }

    /**
     * `DELETE /v1/reports/{id}`: Undo on the report bar. Takes back the driver's own report, or,
     * for an id from a merged answer, only this driver's confirmation of it. Allowed within 60 s
     * of the upload's arrival; a repeat is safe. Server refusals come as [KoltarException] with
     * code `edit_window_closed` (too late, or another driver has confirmed it), `not_report_owner`
     * or `report_not_active`.
     */
    @Throws(KoltarException::class, CancellationException::class)
    suspend fun withdraw(reportId: String) {
        require(reportId.isNotBlank()) { "report id is blank" }
        api.delete("/v1/reports/${encodePathSegment(reportId)}", ApiClient.Auth.DRIVER)
    }

    /**
     * [withdraw] for an answer from [submit]: refuses at once with `edit_window_closed` once
     * [SubmitResult.withdrawUntilMs] has passed on the phone clock, and does nothing for an
     * upload the server already reports as withdrawn.
     */
    @Throws(KoltarException::class, CancellationException::class)
    suspend fun withdraw(result: SubmitResult) {
        if (result.withdrawn) return
        val until = result.withdrawUntilMs
        if (until != null && clock.nowMs() > until) throw KoltarException(EDIT_WINDOW_CLOSED, "edit window closed")
        withdraw(result.report.id)
    }

    /** `POST /v1/reports/{id}/votes`. The voter must be within 1 km of the report. */
    @Throws(KoltarException::class, CancellationException::class)
    suspend fun vote(reportId: String, vote: VoteKind, fix: GpsFix): VoteResult {
        require(reportId.isNotBlank()) { "report id is blank" }
        val body = ApiClient.json.encodeToString(VoteRequest.serializer(), VoteRequest(vote, FixDto.from(fix)))
        val answer = api.post("/v1/reports/${encodePathSegment(reportId)}/votes", body, ApiClient.Auth.DRIVER)
        return api.decode(answer) { el ->
            val obj = el as? JsonObject ?: throw IllegalArgumentException("expected an object")
            if ((obj["removed"] as? JsonPrimitive)?.booleanOrNull == true) return@decode VoteResult.Removed
            val reportEl = obj["report"] ?: obj
            val dto = ApiClient.json.decodeFromJsonElement(ReportDto.serializer(), reportEl)
            VoteResult.Updated(dto.toReport() ?: throw IllegalArgumentException("unknown report type ${dto.type}"))
        }
    }

    /** Lets the offline queue send through this service. */
    fun sender(): ReportSender = ReportSender { report ->
        try {
            SendOutcome.Accepted(submit(report))
        } catch (e: KoltarException) {
            e.toSendOutcome()
        }
    }

    companion object {
        const val DEFAULT_BUFFER_M = 60

        const val EDIT_WINDOW_CLOSED = "edit_window_closed"
        const val NOT_REPORT_OWNER = "not_report_owner"
        const val REPORT_NOT_ACTIVE = "report_not_active"
        const val INVALID_SIDE = "invalid_side"
        const val INVALID_SUBTYPE = "invalid_subtype"
    }
}

/** The phone's wall clock. */
@OptIn(ExperimentalTime::class)
internal val SystemClock: EpochClock = EpochClock { Clock.System.now().toEpochMilliseconds() }

/**
 * How the offline queue treats a failed send. A 2xx with an unreadable body still means the
 * server stored the report, so it is not sent again.
 */
fun KoltarException.toSendOutcome(): SendOutcome = when {
    serverAccepted -> SendOutcome.Accepted()
    isPermanent -> SendOutcome.Rejected(code, httpStatus)
    else -> SendOutcome.RetryLater(retryAfterMs, retryAtMs)
}

internal fun readSnapshot(root: JsonElement): ReportsSnapshot {
    val obj = root as? JsonObject ?: throw IllegalArgumentException("expected an object")
    val list = obj["reports"] as? JsonArray ?: throw IllegalArgumentException("missing reports")
    val generatedAt = IsoTime.parseOrNull((obj["generatedAt"] as? JsonPrimitive)?.contentOrNull)
    val reports = list.mapNotNull { el ->
        runCatching { ApiClient.json.decodeFromJsonElement(ReportDto.serializer(), el).toReport() }.getOrNull()
    }
    return ReportsSnapshot(generatedAt, reports, skipped = list.size - reports.size)
}
