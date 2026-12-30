package mu.koltar.shared.reports

import kotlin.math.abs

/** What one choice on the Undo bar sends with `PATCH /v1/reports/{id}`. */
data class SheetChoice(val type: ReportType, val subtype: ReportSubtype?, val side: ReportSide?)

/**
 * The report sheet's choices as the backend's "Report sheet mapping" table defines them. The
 * first tap sends only the type; each choice then refines the report. Keys are the string keys
 * the sheet shows, so the label and the value sent always come from the same entry.
 */
object ReportSheet {
    private val fixed: Map<String, SheetChoice> = mapOf(
        "sub_jam_moderate" to SheetChoice(ReportType.JAM, ReportSubtype.JAM_MODERATE, null),
        "sub_jam_heavy" to SheetChoice(ReportType.JAM, ReportSubtype.JAM_HEAVY, null),
        "sub_jam_standstill" to SheetChoice(ReportType.JAM, ReportSubtype.JAM_STANDSTILL, null),
        "sub_police_mine" to SheetChoice(ReportType.POLICE, null, ReportSide.MY_SIDE),
        "sub_police_other" to SheetChoice(ReportType.POLICE, null, ReportSide.OTHER_SIDE),
        "sub_acc_minor" to SheetChoice(ReportType.ACCIDENT, ReportSubtype.ACCIDENT_MINOR, null),
        "sub_acc_major" to SheetChoice(ReportType.ACCIDENT, ReportSubtype.ACCIDENT_MAJOR, null),
        "sub_acc_other" to SheetChoice(ReportType.ACCIDENT, null, ReportSide.OTHER_SIDE),
        "sub_flood_water" to SheetChoice(ReportType.FLOOD, ReportSubtype.FLOOD_PASSABLE, null),
        "sub_flood_impassable" to SheetChoice(ReportType.FLOOD, ReportSubtype.FLOOD_IMPASSABLE, null),
        "sub_haz_object" to SheetChoice(ReportType.HAZARD, ReportSubtype.HAZARD_OBJECT, null),
        "sub_haz_pothole" to SheetChoice(ReportType.HAZARD, ReportSubtype.HAZARD_POTHOLE, null),
        "sub_haz_vehicle" to SheetChoice(ReportType.HAZARD, ReportSubtype.HAZARD_STOPPED_VEHICLE, null),
        "sub_haz_animal" to SheetChoice(ReportType.HAZARD, ReportSubtype.HAZARD_ANIMAL, null),
        "sub_haz_fog" to SheetChoice(ReportType.HAZARD, ReportSubtype.HAZARD_FOG, null),
        "sub_haz_slippery" to SheetChoice(ReportType.HAZARD, ReportSubtype.HAZARD_SLIPPERY, null),
        "sub_haz_lane" to SheetChoice(ReportType.HAZARD, ReportSubtype.HAZARD_BLOCKED_LANE, null),
        "cl_both" to SheetChoice(ReportType.CLOSURE, null, ReportSide.BOTH),
    )

    /** The keys in the order the sheet lists them, for one report type. */
    fun keysFor(type: ReportType): List<String> = fixed.filterValues { it.type == type }.keys.toList()

    /** The choice for a fixed key, or null for an unknown key or a "towards" closure chip. */
    fun choiceFor(key: String): SheetChoice? = fixed[key]

    /**
     * A closure chip that names a place ("Towards Port Louis"): `my_side` when that place lies
     * ahead of the driver, `other_side` when it lies behind. Null when the driver's heading is
     * unknown, so the sheet can leave the side unset.
     */
    fun closureTowards(bearingToPlaceDeg: Double, driverHeadingDeg: Double?): SheetChoice? {
        val heading = driverHeadingDeg ?: return null
        val diff = abs(((bearingToPlaceDeg - heading + 540.0) % 360.0) - 180.0)
        val side = if (diff <= 90.0) ReportSide.MY_SIDE else ReportSide.OTHER_SIDE
        return SheetChoice(ReportType.CLOSURE, null, side)
    }
}
