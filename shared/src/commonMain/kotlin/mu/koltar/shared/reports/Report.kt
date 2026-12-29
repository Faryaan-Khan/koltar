package mu.koltar.shared.reports

import mu.koltar.shared.geo.GeoPoint
import mu.koltar.shared.i18n.LocalizedText

/** Whether the server shows a report to other drivers yet. Only sent back to the reporter. */
enum class ReportStatus(val wireId: String) {
    PUBLISHED("published"),
    PENDING("pending");

    companion object {
        fun fromWireId(id: String?): ReportStatus? = entries.firstOrNull { it.wireId == id }
    }
}

/**
 * A crowd report as the app holds it. Times are epoch milliseconds (UTC).
 *
 * [confirmations] counts drivers who confirmed the report. [text] is the server's own label in
 * both languages; the apps normally use their own string `report.<type>.<subtype>` instead.
 * [distanceAlongM] is set only on answers to the along-route query.
 */
data class Report(
    val id: String,
    val subtype: ReportSubtype,
    val position: GeoPoint,
    val createdAtMs: Long,
    val expiresAtMs: Long,
    val lastConfirmedAtMs: Long = createdAtMs,
    val confirmations: Int = 0,
    /** Direction of travel of the reporter in degrees, when known. Used to skip the other carriageway. */
    val headingDeg: Double? = null,
    val confidence: Double? = null,
    val text: LocalizedText? = null,
    val distanceAlongM: Double? = null,
    val status: ReportStatus? = null,
    /** End time a closure reporter gave, if any. */
    val untilMs: Long? = null,
    /**
     * A fixed camera that fewer than three established accounts have confirmed. Shown on the
     * map marked as unconfirmed, never spoken or listed as a warning on the route.
     */
    val unconfirmed: Boolean = false,
    val confirmationsMissing: Int? = null,
) {
    val type: ReportType get() = subtype.type
}

/** A GPS fix from the phone. [atMs] is the time the fix was taken, epoch milliseconds. */
data class GpsFix(
    val position: GeoPoint,
    val accuracyM: Double,
    val speedKph: Double?,
    val atMs: Long,
)
