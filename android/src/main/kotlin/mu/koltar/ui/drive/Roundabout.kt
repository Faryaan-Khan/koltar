package mu.koltar.ui.drive

import kotlin.math.cos
import kotlin.math.sin

/** A point in the 48 x 48 grid of the manoeuvre glyphs (design/icons/README.md). */
data class GlyphPoint(val x: Float, val y: Float)

/**
 * A roundabout glyph drawn from the exit angle the route gives: entry from the bottom, round
 * the ring by [exitDegrees] (180 is straight on), then out along the exit arm to an arrowhead.
 * In left-hand traffic, as in Mauritius, the ring runs clockwise, so the path goes left first.
 *
 * Arc angles are as Compose draws them: 0 at 3 o'clock, positive clockwise on screen.
 */
data class RoundaboutDrawing(
    val exitDegrees: Int,
    val clockwise: Boolean,
    val centre: GlyphPoint,
    val radius: Float,
    val entryStart: GlyphPoint,
    val entryEnd: GlyphPoint,
    val arcStartDegrees: Float,
    val arcSweepDegrees: Float,
    val exitStart: GlyphPoint,
    val exitEnd: GlyphPoint,
    val arrowA: GlyphPoint,
    val arrowB: GlyphPoint,
)

/** The geometry of the static roundabout-exit icons, for any exit angle. */
object RoundaboutGeometry {
    const val GRID = 48f

    /** Stroke of the path taken, and of the ring, in grid units. */
    const val PATH_STROKE = 4f
    const val RING_STROKE = 3f

    /** Opacity of the ring, as for every part not taken. */
    const val RING_ALPHA = 0.45f

    /** Angles closer than this to the entry would draw over the entry arm. */
    const val MIN_DEGREES = 20
    const val MAX_DEGREES = 340

    private const val CENTRE_X = 24f
    private const val CENTRE_Y = 25f
    private const val RADIUS = 8.5f
    private const val ENTRY_FROM_Y = 45f
    private const val EXIT_REACH = 20f
    private const val ARROW_LENGTH = 9f
    private const val ARROW_SPREAD_DEGREES = 42.0

    fun drawing(exitDegrees: Int, leftHandTraffic: Boolean): RoundaboutDrawing {
        val degrees = exitDegrees.coerceIn(MIN_DEGREES, MAX_DEGREES)
        val theta = Math.toRadians(degrees.toDouble())
        // Left-hand traffic goes clockwise from the bottom, towards the left of the glyph.
        val side = if (leftHandTraffic) -1.0 else 1.0
        val outX = side * sin(theta)
        val outY = cos(theta)
        fun along(distance: Float) = GlyphPoint(
            (CENTRE_X + distance * outX).toFloat(),
            (CENTRE_Y + distance * outY).toFloat(),
        )
        val exitEnd = along(EXIT_REACH)
        fun wing(spreadDegrees: Double): GlyphPoint {
            val a = Math.toRadians(spreadDegrees)
            val backX = -outX
            val backY = -outY
            return GlyphPoint(
                (exitEnd.x + ARROW_LENGTH * (backX * cos(a) - backY * sin(a))).toFloat(),
                (exitEnd.y + ARROW_LENGTH * (backX * sin(a) + backY * cos(a))).toFloat(),
            )
        }
        return RoundaboutDrawing(
            exitDegrees = degrees,
            clockwise = leftHandTraffic,
            centre = GlyphPoint(CENTRE_X, CENTRE_Y),
            radius = RADIUS,
            entryStart = GlyphPoint(CENTRE_X, ENTRY_FROM_Y),
            entryEnd = GlyphPoint(CENTRE_X, CENTRE_Y + RADIUS),
            arcStartDegrees = 90f,
            arcSweepDegrees = if (leftHandTraffic) degrees.toFloat() else -degrees.toFloat(),
            exitStart = along(RADIUS),
            exitEnd = exitEnd,
            arrowA = wing(ARROW_SPREAD_DEGREES),
            arrowB = wing(-ARROW_SPREAD_DEGREES),
        )
    }
}
