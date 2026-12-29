package mu.koltar.shared.reports

/**
 * What a driver can report, as listed in the backend API. [wireId] is the `type` value sent to
 * and read from the API and must never change once released.
 *
 * [announceFromMetres] is how far ahead along the route the driver is warned.
 * [directional] reports apply to one side of the road, so they are shown only to drivers going
 * the same way as the reporter.
 */
enum class ReportType(val wireId: String, val announceFromMetres: Int, val directional: Boolean) {
    JAM("jam", announceFromMetres = 1_500, directional = true),
    POLICE("police", announceFromMetres = 800, directional = true),
    ACCIDENT("accident", announceFromMetres = 1_200, directional = true),
    HAZARD("hazard", announceFromMetres = 600, directional = true),
    FLOOD("flood", announceFromMetres = 2_000, directional = false),
    CLOSURE("closure", announceFromMetres = 2_000, directional = true),
    TRAFFIC_LIGHT("traffic_light", announceFromMetres = 600, directional = false),
    CAMERA("camera", announceFromMetres = 800, directional = true);

    /** The subtypes of this type, in menu order. */
    val subtypes: List<ReportSubtype> get() = ReportSubtype.entries.filter { it.type == this }

    companion object {
        fun fromWireId(id: String): ReportType? = entries.firstOrNull { it.wireId == id }
    }
}

/**
 * One `type` + `subtype` pair from the backend's report table.
 *
 * [lifetimeMinutes] is how long a new report stays on the map before any votes, as the backend
 * applies it; the server's `expiresAt` is what the map uses, this value only ages out reports
 * waiting in the offline queue. [confirmationsToShow] is how many confirmations a report needs
 * before the server lists it (fixed cameras only).
 */
enum class ReportSubtype(
    val type: ReportType,
    val wireId: String,
    val lifetimeMinutes: Int,
    val confirmationsToShow: Int = 0,
) {
    JAM_MODERATE(ReportType.JAM, "moderate", 30),
    JAM_HEAVY(ReportType.JAM, "heavy", 30),
    JAM_STANDSTILL(ReportType.JAM, "standstill", 30),
    POLICE_VISIBLE(ReportType.POLICE, "visible", 60),
    ACCIDENT_MINOR(ReportType.ACCIDENT, "minor", 90),
    ACCIDENT_MAJOR(ReportType.ACCIDENT, "major", 90),
    HAZARD_OBJECT(ReportType.HAZARD, "object", 120),
    HAZARD_POTHOLE(ReportType.HAZARD, "pothole", 120),
    HAZARD_STOPPED_VEHICLE(ReportType.HAZARD, "stopped_vehicle", 120),
    HAZARD_ANIMAL(ReportType.HAZARD, "animal", 120),
    HAZARD_OIL(ReportType.HAZARD, "oil", 120),
    HAZARD_ROADWORKS(ReportType.HAZARD, "roadworks", 120),
    FLOOD_PASSABLE(ReportType.FLOOD, "passable", 180),
    FLOOD_IMPASSABLE(ReportType.FLOOD, "impassable", 180),
    CLOSURE_CLOSED(ReportType.CLOSURE, "closed", 360),
    TRAFFIC_LIGHT_NOT_WORKING(ReportType.TRAFFIC_LIGHT, "not_working", 720),
    CAMERA_FIXED(ReportType.CAMERA, "fixed", 30 * 24 * 60, confirmationsToShow = 3),
    CAMERA_MOBILE(ReportType.CAMERA, "mobile", 120);

    /** Closures and impassable floods close the road for routing; everything else only warns. */
    val affectsRouting: Boolean get() = this == CLOSURE_CLOSED || this == FLOOD_IMPASSABLE

    companion object {
        /**
         * The pair for wire values, or null when this app version does not know it. A missing
         * subtype is accepted for types that have only one, as the backend does.
         */
        fun fromWire(type: String, subtype: String?): ReportSubtype? {
            val t = ReportType.fromWireId(type) ?: return null
            val options = t.subtypes
            if (subtype == null) return options.singleOrNull()
            return options.firstOrNull { it.wireId == subtype }
        }
    }
}
