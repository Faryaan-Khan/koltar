package mu.koltar.shared.reports

/**
 * What a driver can report, as listed in the backend API. [wireId] is the `type` value sent to
 * and read from the API and must never change once released.
 *
 * [announceFromMetres] is how far ahead along the route the driver is warned.
 * [directional] reports apply to one side of the road, so they are shown only to drivers going
 * the same way as the reporter.
 *
 * A report may be sent with the type alone (one tap) and get its subtype later. Until then it
 * lives for [lifetimeMinutes] and behaves as [withoutSubtype] when the backend gives the type a
 * stand-in subtype (police, closures, traffic lights, cameras), or as the plain type otherwise.
 */
enum class ReportType(
    val wireId: String,
    val announceFromMetres: Int,
    val directional: Boolean,
    /** Life of a report of this type sent with no subtype, as the backend applies it. */
    val lifetimeMinutes: Int,
) {
    JAM("jam", announceFromMetres = 1_500, directional = true, lifetimeMinutes = 30),
    POLICE("police", announceFromMetres = 800, directional = true, lifetimeMinutes = 60),
    ACCIDENT("accident", announceFromMetres = 1_200, directional = true, lifetimeMinutes = 90),
    HAZARD("hazard", announceFromMetres = 600, directional = true, lifetimeMinutes = 120),
    FLOOD("flood", announceFromMetres = 2_000, directional = false, lifetimeMinutes = 180),
    CLOSURE("closure", announceFromMetres = 2_000, directional = true, lifetimeMinutes = 360),
    TRAFFIC_LIGHT("traffic_light", announceFromMetres = 600, directional = false, lifetimeMinutes = 720),
    CAMERA("camera", announceFromMetres = 800, directional = true, lifetimeMinutes = 120);

    /** The subtypes of this type, in menu order. */
    val subtypes: List<ReportSubtype> get() = ReportSubtype.entries.filter { it.type == this }

    /**
     * The subtype a report of this type with no subtype stands for: police `visible`, closure
     * `closed` (it still closes the road for routing), traffic light `not_working` and camera
     * `mobile` (2 h, shown at once). Null for jams, accidents, hazards and floods, which behave
     * as the plain type; a flood with no subtype only warns and never reroutes anyone.
     */
    val withoutSubtype: ReportSubtype?
        get() = when (this) {
            POLICE -> ReportSubtype.POLICE_VISIBLE
            CLOSURE -> ReportSubtype.CLOSURE_CLOSED
            TRAFFIC_LIGHT -> ReportSubtype.TRAFFIC_LIGHT_NOT_WORKING
            CAMERA -> ReportSubtype.CAMERA_MOBILE
            JAM, ACCIDENT, HAZARD, FLOOD -> null
        }

    /**
     * The sides a driver may pick for this type: police on either carriageway, an accident on
     * the other one (leaving it unset means the driver's own side), a closure on either
     * carriageway or both. Empty for every other type.
     */
    val sides: List<ReportSide>
        get() = when (this) {
            POLICE -> listOf(ReportSide.MY_SIDE, ReportSide.OTHER_SIDE)
            ACCIDENT -> listOf(ReportSide.OTHER_SIDE)
            CLOSURE -> listOf(ReportSide.MY_SIDE, ReportSide.OTHER_SIDE, ReportSide.BOTH)
            else -> emptyList()
        }

    /** True when [side] is null or one this type takes. */
    fun accepts(side: ReportSide?): Boolean = side == null || side in sides

    /** True when [subtype] is null or one of this type's. */
    fun accepts(subtype: ReportSubtype?): Boolean = subtype == null || subtype.type == this

    /** How long a new report of this type with [subtype] (null for none) stays on the map before votes. */
    fun lifetimeMinutes(subtype: ReportSubtype?): Int = subtype?.lifetimeMinutes ?: lifetimeMinutes

    companion object {
        fun fromWireId(id: String): ReportType? = entries.firstOrNull { it.wireId == id }
    }
}

/**
 * Which carriageway a police, accident or closure report is on, as the driver saw it.
 * [OTHER_SIDE] reports apply to traffic going the other way, so their direction is the
 * reporter's heading turned by 180°. [BOTH] is for a closure of the whole road.
 */
enum class ReportSide(val wireId: String) {
    MY_SIDE("my_side"),
    OTHER_SIDE("other_side"),
    BOTH("both");

    companion object {
        fun fromWireId(id: String?): ReportSide? = entries.firstOrNull { it.wireId == id }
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
    HAZARD_FOG(ReportType.HAZARD, "fog", 120),
    HAZARD_SLIPPERY(ReportType.HAZARD, "slippery", 120),
    HAZARD_BLOCKED_LANE(ReportType.HAZARD, "blocked_lane", 120),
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
         * The pair for wire values, or null when this app version does not know it or [subtype]
         * is null (a one-tap report: see [ReportType.withoutSubtype]).
         */
        fun fromWire(type: String, subtype: String?): ReportSubtype? {
            if (subtype == null) return null
            val t = ReportType.fromWireId(type) ?: return null
            return t.subtypes.firstOrNull { it.wireId == subtype }
        }
    }
}
