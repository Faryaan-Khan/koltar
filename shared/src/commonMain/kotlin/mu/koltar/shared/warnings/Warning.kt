package mu.koltar.shared.warnings

import mu.koltar.shared.geo.GeoPoint
import mu.koltar.shared.geo.Region
import mu.koltar.shared.i18n.LocalizedText

/** Official warnings from the Mauritius Meteorological Services. */
enum class WarningKind(val wireId: String) {
    CYCLONE("cyclone"),
    RAIN("rain"),
}

/**
 * The level of a warning. [rank] orders the banner: cyclone class 4 down to class 1, then
 * torrential rain, heavy rain, and last the cyclone termination notice. [cycloneClass] is 1 to 4 for the
 * cyclone classes, null otherwise.
 */
enum class WarningLevel(val kind: WarningKind, val wireId: String, val rank: Int, val cycloneClass: Int?) {
    CYCLONE_CLASS_1(WarningKind.CYCLONE, "class_1", rank = 4, cycloneClass = 1),
    CYCLONE_CLASS_2(WarningKind.CYCLONE, "class_2", rank = 5, cycloneClass = 2),
    CYCLONE_CLASS_3(WarningKind.CYCLONE, "class_3", rank = 6, cycloneClass = 3),
    CYCLONE_CLASS_4(WarningKind.CYCLONE, "class_4", rank = 7, cycloneClass = 4),
    CYCLONE_TERMINATION(WarningKind.CYCLONE, "termination", rank = 1, cycloneClass = null),
    RAIN_HEAVY(WarningKind.RAIN, "heavy", rank = 2, cycloneClass = null),
    RAIN_TORRENTIAL(WarningKind.RAIN, "torrential", rank = 3, cycloneClass = null);

    companion object {
        fun fromWire(kind: String, level: String): WarningLevel? =
            entries.firstOrNull { it.kind.wireId == kind && it.wireId == level }
    }
}

/** Where a warning applies. Rodrigues gets its own warnings. */
enum class WarningArea(val wireId: String) {
    MAURITIUS("mauritius"),
    RODRIGUES("rodrigues");

    companion object {
        fun fromWireId(id: String): WarningArea? = entries.firstOrNull { it.wireId == id }

        fun of(region: Region): WarningArea = when (region) {
            Region.MAURITIUS -> MAURITIUS
            Region.RODRIGUES -> RODRIGUES
        }

        /** The area of a position, or null outside both islands. */
        fun of(position: GeoPoint): WarningArea? = Region.of(position)?.let { of(it) }
    }
}

/** What the warning means for driving, as the backend rates it. */
enum class DrivingImpact(val wireId: String) {
    NONE("none"),
    CAUTION("caution"),
    AVOID("avoid"),
    STAY_HOME("stay_home");

    companion object {
        fun fromWireId(id: String?): DrivingImpact? = entries.firstOrNull { it.wireId == id }
    }
}

/** One warning in force. Times are epoch milliseconds; [expiresAtMs] is null when MMS gave no end time. */
data class Warning(
    val id: String,
    val level: WarningLevel,
    val area: WarningArea,
    val headline: LocalizedText,
    val advice: LocalizedText?,
    val issuedAtMs: Long?,
    val expiresAtMs: Long?,
    val drivingImpact: DrivingImpact?,
    /** The storm name when MMS gives one. */
    val system: String?,
    val sourceUrl: String?,
) {
    val kind: WarningKind get() = level.kind
}

/**
 * Answer of `GET /v1/warnings`. [available] is false when the server could read neither MMS
 * source; the app then shows "warnings unavailable", never "no warnings".
 */
data class WarningsSnapshot(
    val available: Boolean,
    /** `mms-cap`, `mms-html` or null. */
    val source: String?,
    val generatedAtMs: Long?,
    val warnings: List<Warning>,
    /** Entries left out because this app version does not know their kind, level or area. */
    val skipped: Int,
)
