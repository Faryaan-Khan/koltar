package mu.koltar.shared.reports

import kotlinx.serialization.Serializable
import mu.koltar.shared.geo.GeoPoint

/**
 * A crowd report as the app holds it. Times are epoch milliseconds (UTC).
 * [stillThere] and [gone] count other drivers' votes.
 */
@Serializable
data class Report(
    val id: String,
    val type: ReportType,
    val position: GeoPoint,
    val createdAtMs: Long,
    val lastConfirmedAtMs: Long = createdAtMs,
    val stillThere: Int = 0,
    val gone: Int = 0,
    /** Direction of travel of the reporter in degrees, when known. Used to skip the other carriageway. */
    val headingDeg: Double? = null,
)
