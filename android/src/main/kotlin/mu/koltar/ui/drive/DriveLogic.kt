package mu.koltar.ui.drive

import kotlin.math.abs
import mu.koltar.ui.icons.KoltarIcon
import uniffi.ferrostar.DrivingSide
import uniffi.ferrostar.LaneInfo
import uniffi.ferrostar.ManeuverModifier
import uniffi.ferrostar.ManeuverType

/** Rules for the driving screen that do not need the screen itself. */
object DriveRules {
    /** Above this the car counts as moving: controls collapse and springs stop overshooting. */
    const val MOVING_KMH = 10.0

    /** Below this the car counts as stopped. */
    const val STOPPED_KMH = 3.0

    /** Stopped this long, everything returns: Layers, Locate and the full trip bar with End. */
    const val STOPPED_FOR_MS = 5_000L

    /** The Then row shows when the next manoeuvre is this close. */
    const val THEN_WITHIN_M = 500.0

    /** Drive details closes by itself after this while the car moves. */
    const val DETAILS_AUTO_CLOSE_MS = 6_000L

    /** Route overview returns to following the car after this. */
    const val OVERVIEW_RETURN_MS = 10_000L

    /** Speeding starts this far over the limit (to be tested with drivers). */
    const val SPEEDING_MARGIN_KMH = 5

    fun thenRowVisible(distanceToNextManoeuvreM: Double?, hasThen: Boolean): Boolean =
        hasThen && distanceToNextManoeuvreM != null && distanceToNextManoeuvreM <= THEN_WITHIN_M

    fun speeding(speedKmh: Int?, limitKmh: Int?, marginKmh: Int = SPEEDING_MARGIN_KMH): Boolean =
        speedKmh != null && limitKmh != null && speedKmh >= limitKmh + marginKmh

    /** "Keep left toward Port Louis." as the Then row's "keep left toward Port Louis". */
    fun thenText(instruction: String): String {
        val trimmed = instruction.trim().removeSuffix(".")
        return if (trimmed.isEmpty()) trimmed else trimmed.substring(0, 1).lowercase() + trimmed.substring(1)
    }

    /**
     * The glyph for a manoeuvre. Roundabouts pick the exit glyph from the exit angle (Mauritius
     * drives on the left, so the ring runs clockwise: 90 is the first exit on the left, 180
     * straight on, 270 three quarters round to the right).
     */
    fun glyph(type: ManeuverType?, modifier: ManeuverModifier?, roundaboutExitDegrees: Int?): KoltarIcon {
        if (type == ManeuverType.ARRIVE) return KoltarIcon.Arrive
        if (type == ManeuverType.ROUNDABOUT || type == ManeuverType.ROTARY || type == ManeuverType.ROUNDABOUT_TURN) {
            return roundaboutExit(roundaboutExitDegrees)
        }
        if (type == ManeuverType.FORK || type == ManeuverType.OFF_RAMP) {
            return when (modifier) {
                ManeuverModifier.LEFT, ManeuverModifier.SLIGHT_LEFT, ManeuverModifier.SHARP_LEFT -> KoltarIcon.KeepLeft
                ManeuverModifier.RIGHT, ManeuverModifier.SLIGHT_RIGHT, ManeuverModifier.SHARP_RIGHT -> KoltarIcon.KeepRight
                else -> KoltarIcon.Straight
            }
        }
        if (type == ManeuverType.MERGE || type == ManeuverType.ON_RAMP) return KoltarIcon.Merge
        return when (modifier) {
            ManeuverModifier.U_TURN -> KoltarIcon.UTurn
            ManeuverModifier.SHARP_RIGHT -> KoltarIcon.SharpRight
            ManeuverModifier.RIGHT -> KoltarIcon.TurnRight
            ManeuverModifier.SLIGHT_RIGHT -> KoltarIcon.SlightRight
            ManeuverModifier.SLIGHT_LEFT -> KoltarIcon.SlightLeft
            ManeuverModifier.LEFT -> KoltarIcon.TurnLeft
            ManeuverModifier.SHARP_LEFT -> KoltarIcon.SharpLeft
            ManeuverModifier.STRAIGHT, null -> KoltarIcon.Straight
        }
    }

    private val exits = listOf(
        90 to KoltarIcon.RoundaboutExit1,
        135 to KoltarIcon.RoundaboutExit2,
        180 to KoltarIcon.RoundaboutExit3,
        225 to KoltarIcon.RoundaboutExit4,
        270 to KoltarIcon.RoundaboutExit5,
    )

    fun roundaboutExit(degrees: Int?): KoltarIcon {
        if (degrees == null) return KoltarIcon.Roundabout
        return exits.minBy { (angle, _) -> abs(angle - degrees) }.second
    }

    private val ringManoeuvres = setOf(
        ManeuverType.ROUNDABOUT,
        ManeuverType.ROTARY,
        ManeuverType.ROUNDABOUT_TURN,
        ManeuverType.EXIT_ROUNDABOUT,
        ManeuverType.EXIT_ROTARY,
    )

    /**
     * The roundabout drawn from the exit angle of this manoeuvre, when the route gives one;
     * null means the static icon from [glyph]. The ring runs clockwise unless the step says
     * traffic keeps right, since Mauritius drives on the left.
     */
    fun roundaboutDrawing(type: ManeuverType?, exitDegrees: Int?, drivingSide: DrivingSide?): RoundaboutDrawing? {
        if (exitDegrees == null || type == null || type !in ringManoeuvres) return null
        return RoundaboutGeometry.drawing(exitDegrees, leftHandTraffic = drivingSide != DrivingSide.RIGHT)
    }

    /**
     * The lanes to draw under the instruction: the sub-instruction's, else the primary's, and
     * none when neither gives a lane with a direction, so the row shows only with lane data.
     */
    fun lanesToShow(subLanes: List<LaneInfo>?, primaryLanes: List<LaneInfo>?): List<LaneInfo> {
        fun usable(lanes: List<LaneInfo>?) = lanes?.takeIf { list -> list.any { it.directions.isNotEmpty() } }
        return usable(subLanes) ?: usable(primaryLanes) ?: emptyList()
    }

    /** The glyph for one lane's direction, as Valhalla names them. */
    fun laneGlyph(direction: String): KoltarIcon = when (direction.lowercase()) {
        "left" -> KoltarIcon.TurnLeft
        "slight left" -> KoltarIcon.SlightLeft
        "sharp left" -> KoltarIcon.SharpLeft
        "right" -> KoltarIcon.TurnRight
        "slight right" -> KoltarIcon.SlightRight
        "sharp right" -> KoltarIcon.SharpRight
        "uturn", "u-turn" -> KoltarIcon.UTurn
        else -> KoltarIcon.Straight
    }
}

/** Whether the car is moving and whether it has been stopped long enough for everything to return. */
data class DriveMotion(val moving: Boolean, val stoppedLong: Boolean)

/**
 * Turns speed readings into [DriveMotion]. Once moving, the screen stays in its moving form
 * until the car has been stopped for [DriveRules.STOPPED_FOR_MS], so a slow stretch in traffic
 * does not make the controls jump.
 */
class DriveMotionTracker {
    private var moving = false
    private var stoppedSince: Long? = null

    fun update(speedKmh: Double?, nowMs: Long): DriveMotion {
        val speed = speedKmh ?: 0.0
        when {
            speed > DriveRules.MOVING_KMH -> {
                moving = true
                stoppedSince = null
            }
            speed < DriveRules.STOPPED_KMH -> if (stoppedSince == null) stoppedSince = nowMs
            else -> stoppedSince = null
        }
        val stoppedLong = stoppedSince?.let { nowMs - it >= DriveRules.STOPPED_FOR_MS } ?: false
        if (stoppedLong) moving = false
        return DriveMotion(moving = moving, stoppedLong = stoppedLong)
    }
}
