package mu.koltar.shared.api

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import mu.koltar.shared.geo.GeoPoint
import mu.koltar.shared.reports.Report
import mu.koltar.shared.reports.ReportType

/*
 * Wire formats for the reports and warnings API, as proposed by the app team.
 * Paths are relative to the API base URL. All times are epoch milliseconds (UTC).
 *
 *   GET  /v1/reports?bbox=minLon,minLat,maxLon,maxLat  -> ReportsPage
 *   POST /v1/reports                                   NewReport -> ReportDto
 *   POST /v1/reports/{id}/votes                        Vote -> ReportDto
 *   GET  /v1/warnings                                  -> WarningsPage
 */

@Serializable
data class ReportDto(
    val id: String,
    val type: String,
    val lat: Double,
    val lon: Double,
    @SerialName("created_at") val createdAt: Long,
    @SerialName("last_confirmed_at") val lastConfirmedAt: Long,
    @SerialName("still_there") val stillThere: Int = 0,
    val gone: Int = 0,
    val heading: Double? = null,
) {
    /** Null when the server sends a type this version of the app does not know. */
    fun toReport(): Report? {
        val t = ReportType.fromWireId(type) ?: return null
        return Report(id, t, GeoPoint(lat, lon), createdAt, lastConfirmedAt, stillThere, gone, heading)
    }
}

@Serializable
data class ReportsPage(
    val reports: List<ReportDto>,
    @SerialName("server_time") val serverTime: Long,
)

@Serializable
data class NewReport(
    val type: String,
    val lat: Double,
    val lon: Double,
    val heading: Double? = null,
    /** Random id made on the device so a report retried from the offline queue is not counted twice. */
    @SerialName("client_report_id") val clientReportId: String,
)

@Serializable
data class Vote(val vote: VoteKind)

@Serializable
enum class VoteKind {
    @SerialName("still_there") STILL_THERE,
    @SerialName("gone") GONE,
}

/** Mauritius Meteorological Services warnings shown as a banner. */
@Serializable
data class WarningDto(
    val id: String,
    val kind: WarningKind,
    /** Cyclone warning class 1 to 4; null for rain warnings. */
    @SerialName("cyclone_class") val cycloneClass: Int? = null,
    @SerialName("title_en") val titleEn: String,
    @SerialName("title_fr") val titleFr: String,
    @SerialName("issued_at") val issuedAt: Long,
    @SerialName("expires_at") val expiresAt: Long? = null,
)

@Serializable
enum class WarningKind {
    @SerialName("cyclone") CYCLONE,
    @SerialName("heavy_rain") HEAVY_RAIN,
    @SerialName("torrential_rain") TORRENTIAL_RAIN,
}

@Serializable
data class WarningsPage(val warnings: List<WarningDto>)
