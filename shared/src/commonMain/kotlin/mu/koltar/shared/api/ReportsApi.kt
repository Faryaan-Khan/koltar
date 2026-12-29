package mu.koltar.shared.api

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import mu.koltar.shared.geo.GeoPoint
import mu.koltar.shared.i18n.LocalizedText
import mu.koltar.shared.reports.GpsFix
import mu.koltar.shared.reports.Report
import mu.koltar.shared.reports.ReportStatus
import mu.koltar.shared.reports.ReportSubtype
import mu.koltar.shared.time.IsoTime

/*
 * Wire formats of the backend API (backend/docs/api.md). Paths are relative to `API_URL`.
 * Positions are `lat` / `lng`; times are ISO 8601 with an offset (the server writes +04:00)
 * and are turned into epoch milliseconds when read.
 *
 *   GET  /v1/reports?bbox=west,south,east,north        -> ReportsPageDto
 *   POST /v1/reports/along-route  AlongRouteRequest    -> ReportsPageDto (with distanceAlongM)
 *   POST /v1/reports              NewReport            -> SubmitResponseDto
 *   POST /v1/reports/{id}/votes   VoteRequest          -> ReportDto | {"ok":true,"removed":true}
 *   GET  /v1/warnings                                  -> WarningsPageDto
 *   GET  /v1/closures.geojson                          -> GeoJSON FeatureCollection of Polygons
 *   errors: {"ok":false,"error":"<code>","message":"<English>"}
 */

@Serializable
internal data class ReportDto(
    val id: String,
    val type: String,
    val subtype: String? = null,
    val lat: Double,
    val lng: Double,
    val heading: Double? = null,
    val createdAt: String,
    val expiresAt: String? = null,
    val confidence: Double? = null,
    val confirmations: Int = 0,
    val lastConfirmedAt: String? = null,
    val text: LocalizedText? = null,
    val status: String? = null,
    val distanceAlongM: Double? = null,
    val until: String? = null,
    /** Set on fixed cameras still waiting for confirmations, sent only to established accounts. */
    val unconfirmed: Boolean = false,
    val confirmationsMissing: Int? = null,
) {
    /**
     * Null when the type or subtype is unknown to this app version. Throws
     * [IllegalArgumentException] for an unreadable time or a position out of range.
     */
    fun toReport(): Report? {
        val subtype = ReportSubtype.fromWire(type, subtype) ?: return null
        val created = IsoTime.parse(createdAt)
        val expires = expiresAt?.let(IsoTime::parse) ?: (created + subtype.lifetimeMinutes * 60_000L)
        return Report(
            id = id,
            subtype = subtype,
            position = GeoPoint(lat, lng),
            createdAtMs = created,
            expiresAtMs = expires,
            lastConfirmedAtMs = lastConfirmedAt?.let(IsoTime::parse) ?: created,
            confirmations = confirmations,
            headingDeg = heading,
            confidence = confidence,
            text = text,
            distanceAlongM = distanceAlongM,
            status = ReportStatus.fromWireId(status),
            untilMs = IsoTime.parseOrNull(until),
            unconfirmed = unconfirmed,
            confirmationsMissing = confirmationsMissing,
        )
    }
}

/** The phone's GPS fix when the report or vote button was pressed. */
@Serializable
data class FixDto(
    val lat: Double,
    val lng: Double,
    val accuracyM: Double,
    val speedKph: Double? = null,
    val at: String,
) {
    companion object {
        fun from(fix: GpsFix): FixDto =
            FixDto(fix.position.lat, fix.position.lng, fix.accuracyM, fix.speedKph, IsoTime.format(fix.atMs))
    }
}

/** Body of `POST /v1/reports`. [clientId] is made on the device so a retried upload is not counted twice. */
@Serializable
data class NewReport(
    val type: String,
    val subtype: String,
    val lat: Double,
    val lng: Double,
    val heading: Double? = null,
    val fix: FixDto,
    val clientId: String,
    /** Closures only: when the road opens again, ISO 8601. */
    val until: String? = null,
)

@Serializable
internal data class SubmitResponseDto(val ok: Boolean = true, val report: ReportDto, val merged: Boolean = false)

@Serializable
internal data class AlongRouteRequest(val polyline6: String, val bufferM: Int)

@Serializable
enum class VoteKind {
    @SerialName("still_there") STILL_THERE,
    @SerialName("gone") GONE,
}

@Serializable
internal data class VoteRequest(val vote: VoteKind, val fix: FixDto)

@Serializable
internal data class WarningDto(
    val id: String,
    val kind: String,
    val level: String,
    val area: String,
    val system: String? = null,
    val issuedAt: String? = null,
    val expiresAt: String? = null,
    val severity: String? = null,
    val drivingImpact: String? = null,
    val headline: LocalizedText = LocalizedText(),
    val advice: LocalizedText? = null,
    val sourceUrl: String? = null,
)

@Serializable
internal data class ErrorDto(val ok: Boolean = false, val error: String? = null, val message: String? = null)

/** `GeoPoint` is `lat`/`lon` inside the app; the API spells the second one `lng`. */
private val GeoPoint.lng: Double get() = lon
