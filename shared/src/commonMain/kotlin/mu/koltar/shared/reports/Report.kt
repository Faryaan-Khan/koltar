package mu.koltar.shared.reports

import mu.koltar.shared.geo.GeoPoint
import mu.koltar.shared.i18n.LocalizedText

/** Whether the server shows a report to other drivers yet. Only sent back to the reporter. */
enum class ReportStatus(val wireId: String) {
    PUBLISHED("published"),
    PENDING("pending"),

    /** Taken back by its reporter: the answer to a retried upload after `DELETE`. */
    REMOVED("removed");

    companion object {
        fun fromWireId(id: String?): ReportStatus? = entries.firstOrNull { it.wireId == id }
    }
}

/**
 * A crowd report as the app holds it. Times are epoch milliseconds (UTC).
 *
 * [subtype] is null for a report sent on the first tap whose subtype was not picked (yet); it
 * then behaves as [ReportType.withoutSubtype] or as the plain type (see [behavesAs]).
 * [confirmations] counts drivers who confirmed the report. [text] is the server's own label in
 * both languages; the apps normally use their own string `report.<type>.<subtype>`, or
 * `report.<type>` with no subtype, instead (see [nameKey]).
 * [distanceAlongM] is set only on answers to the along-route query.
 */
data class Report(
    val id: String,
    val type: ReportType,
    val subtype: ReportSubtype?,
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
    /** Police and accidents only: the carriageway it is on. The server sends `my_side` when none was picked. */
    val side: ReportSide? = null,
    /**
     * When the server took the report, for the reporter's own reports only. The subtype and side
     * can be changed with `ReportsService.refine` until [refinableUntilMs].
     */
    val receivedAtMs: Long? = null,
    /** The server's end of the refine window, when it sent one; preferred over [receivedAtMs] + 60 s. */
    val editableUntilMs: Long? = null,
) {
    init {
        require(type.accepts(subtype)) { "subtype ${subtype?.wireId} is not a ${type.wireId} subtype" }
    }

    /** The subtype whose rules apply: the chosen one, else the type's stand-in, else null (the plain type). */
    val behavesAs: ReportSubtype? get() = subtype ?: type.withoutSubtype

    /** Closures (with or without a subtype) and impassable floods close the road for routing. */
    val affectsRouting: Boolean get() = behavesAs?.affectsRouting ?: false

    /** Confirmations needed before the server lists it: 3 for fixed cameras, else 0. */
    val confirmationsToShow: Int get() = behavesAs?.confirmationsToShow ?: 0

    /**
     * Direction of the traffic the report applies to, in degrees: the reporter's heading, turned
     * by 180° for an [ReportSide.OTHER_SIDE] report. Null when the heading is unknown or the
     * report covers both directions ([ReportSide.BOTH]).
     */
    val appliesToHeadingDeg: Double?
        get() {
            val h = headingDeg ?: return null
            return when (side) {
                ReportSide.BOTH -> null
                ReportSide.OTHER_SIDE -> (h + 180.0) % 360.0
                else -> h
            }
        }

    /** Last moment a refinement is accepted, or null when it is not known (not the reporter's own answer). */
    val refinableUntilMs: Long? get() = editableUntilMs ?: receivedAtMs?.let { it + REFINE_WINDOW_MS }

    /** True while the subtype and side may still be changed, judged with the phone clock. */
    fun isRefinable(nowMs: Long): Boolean = refinableUntilMs?.let { nowMs <= it } ?: false

    companion object {
        /** How long after the server receives a report its subtype and side may be changed. */
        const val REFINE_WINDOW_MS: Long = 60_000L
    }
}

/** A GPS fix from the phone. [atMs] is the time the fix was taken, epoch milliseconds. */
data class GpsFix(
    val position: GeoPoint,
    val accuracyM: Double,
    val speedKph: Double?,
    val atMs: Long,
)
