package mu.koltar.ui.drive

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp

/**
 * The roundabout manoeuvre glyph for the exit the route takes, in the style of the static
 * roundabout-exit icons: the ring at 45% and 3 wide, the path taken at full [tint] and 4 wide.
 */
@Composable
fun RoundaboutGlyph(drawing: RoundaboutDrawing, tint: Color, size: Dp, modifier: Modifier = Modifier) {
    Canvas(modifier.size(size)) {
        val k = this.size.minDimension / RoundaboutGeometry.GRID
        fun GlyphPoint.offset() = Offset(x * k, y * k)
        val centre = drawing.centre.offset()
        drawCircle(
            color = tint.copy(alpha = tint.alpha * RoundaboutGeometry.RING_ALPHA),
            radius = drawing.radius * k,
            center = centre,
            style = Stroke(width = RoundaboutGeometry.RING_STROKE * k),
        )
        val path = Path().apply {
            val start = drawing.entryStart.offset()
            moveTo(start.x, start.y)
            val entry = drawing.entryEnd.offset()
            lineTo(entry.x, entry.y)
            arcTo(Rect(centre, drawing.radius * k), drawing.arcStartDegrees, drawing.arcSweepDegrees, forceMoveTo = false)
            val end = drawing.exitEnd.offset()
            lineTo(end.x, end.y)
            val a = drawing.arrowA.offset()
            val b = drawing.arrowB.offset()
            moveTo(a.x, a.y)
            lineTo(end.x, end.y)
            lineTo(b.x, b.y)
        }
        drawPath(
            path = path,
            color = tint,
            style = Stroke(width = RoundaboutGeometry.PATH_STROKE * k, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }
}
