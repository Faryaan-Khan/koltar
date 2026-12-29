package mu.koltar.ui.drive

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import mu.koltar.ui.icons.KoltarIcon
import uniffi.ferrostar.DrivingSide
import uniffi.ferrostar.LaneInfo
import uniffi.ferrostar.ManeuverModifier
import uniffi.ferrostar.ManeuverType

class DriveLogicTest {
    @Test fun roundaboutsRunClockwiseSoNinetyDegreesIsTheFirstExit() {
        assertEquals(KoltarIcon.RoundaboutExit1, DriveRules.roundaboutExit(90))
        assertEquals(KoltarIcon.RoundaboutExit2, DriveRules.roundaboutExit(140))
        assertEquals(KoltarIcon.RoundaboutExit3, DriveRules.roundaboutExit(180))
        assertEquals(KoltarIcon.RoundaboutExit4, DriveRules.roundaboutExit(220))
        assertEquals(KoltarIcon.RoundaboutExit5, DriveRules.roundaboutExit(275))
        assertEquals(KoltarIcon.Roundabout, DriveRules.roundaboutExit(null))
        assertEquals(KoltarIcon.RoundaboutExit2, DriveRules.glyph(ManeuverType.ROUNDABOUT, ManeuverModifier.LEFT, 135))
    }

    @Test fun turnsForksAndArrivalHaveTheirGlyphs() {
        assertEquals(KoltarIcon.TurnLeft, DriveRules.glyph(ManeuverType.TURN, ManeuverModifier.LEFT, null))
        assertEquals(KoltarIcon.SlightRight, DriveRules.glyph(ManeuverType.TURN, ManeuverModifier.SLIGHT_RIGHT, null))
        assertEquals(KoltarIcon.UTurn, DriveRules.glyph(ManeuverType.CONTINUE, ManeuverModifier.U_TURN, null))
        assertEquals(KoltarIcon.KeepLeft, DriveRules.glyph(ManeuverType.FORK, ManeuverModifier.SLIGHT_LEFT, null))
        assertEquals(KoltarIcon.Merge, DriveRules.glyph(ManeuverType.MERGE, ManeuverModifier.SLIGHT_LEFT, null))
        assertEquals(KoltarIcon.Arrive, DriveRules.glyph(ManeuverType.ARRIVE, null, null))
        assertEquals(KoltarIcon.Straight, DriveRules.glyph(null, null, null))
    }

    @Test fun theThenRowShowsWithin500Metres() {
        assertTrue(DriveRules.thenRowVisible(500.0, hasThen = true))
        assertFalse(DriveRules.thenRowVisible(501.0, hasThen = true))
        assertFalse(DriveRules.thenRowVisible(100.0, hasThen = false))
        assertFalse(DriveRules.thenRowVisible(null, hasThen = true))
        assertEquals("keep left toward Port Louis", DriveRules.thenText("Keep left toward Port Louis."))
        assertEquals("serrez à gauche vers Port-Louis", DriveRules.thenText("Serrez à gauche vers Port-Louis"))
    }

    @Test fun speedingStartsFiveOverTheLimit() {
        assertFalse(DriveRules.speeding(84, 80))
        assertTrue(DriveRules.speeding(85, 80))
        assertFalse(DriveRules.speeding(null, 80))
        assertFalse(DriveRules.speeding(120, null))
    }

    @Test fun controlsReturnOnlyAfterFiveSecondsStopped() {
        val tracker = DriveMotionTracker()
        assertEquals(DriveMotion(moving = false, stoppedLong = false), tracker.update(0.0, 0))
        assertEquals(DriveMotion(moving = true, stoppedLong = false), tracker.update(40.0, 1_000))
        // Slow traffic keeps the moving form.
        assertEquals(DriveMotion(moving = true, stoppedLong = false), tracker.update(6.0, 2_000))
        assertEquals(DriveMotion(moving = true, stoppedLong = false), tracker.update(0.0, 3_000))
        assertEquals(DriveMotion(moving = true, stoppedLong = false), tracker.update(0.0, 7_999))
        assertEquals(DriveMotion(moving = false, stoppedLong = true), tracker.update(0.0, 8_000))
        assertEquals(DriveMotion(moving = true, stoppedLong = false), tracker.update(30.0, 9_000))
    }

    @Test fun lanesMapToTheirArrows() {
        assertEquals(KoltarIcon.TurnLeft, DriveRules.laneGlyph("left"))
        assertEquals(KoltarIcon.SlightRight, DriveRules.laneGlyph("Slight Right"))
        assertEquals(KoltarIcon.Straight, DriveRules.laneGlyph("straight"))
    }

    private fun assertPoint(x: Float, y: Float, point: GlyphPoint) {
        assertEquals(x, point.x, 0.01f, "x of $point")
        assertEquals(y, point.y, 0.01f, "y of $point")
    }

    @Test fun theSecondExitIsDrawnLikeTheDesignIcon() {
        // design/icons/roundabout-exit-2.svg: ring at 24,25 r 8.5, out at half past 10.
        val ring = RoundaboutGeometry.drawing(135, leftHandTraffic = true)
        assertPoint(24f, 45f, ring.entryStart)
        assertPoint(24f, 33.5f, ring.entryEnd)
        assertEquals(90f, ring.arcStartDegrees)
        assertEquals(135f, ring.arcSweepDegrees)
        assertPoint(17.99f, 18.99f, ring.exitStart)
        assertPoint(9.86f, 10.86f, ring.exitEnd)
        assertPoint(10.33f, 19.85f, ring.arrowA)
        assertPoint(18.85f, 11.33f, ring.arrowB)
    }

    @Test fun exitsAreCountedClockwiseFromTheEntry() {
        // A quarter round leaves on the left, half round straight on, three quarters on the right.
        assertPoint(4f, 25f, RoundaboutGeometry.drawing(90, leftHandTraffic = true).exitEnd)
        assertPoint(24f, 5f, RoundaboutGeometry.drawing(180, leftHandTraffic = true).exitEnd)
        assertPoint(44f, 25f, RoundaboutGeometry.drawing(270, leftHandTraffic = true).exitEnd)
        // Where traffic keeps right the ring runs the other way.
        val right = RoundaboutGeometry.drawing(90, leftHandTraffic = false)
        assertPoint(44f, 25f, right.exitEnd)
        assertEquals(-90f, right.arcSweepDegrees)
        // Angles on top of the entry arm are kept clear of it.
        assertEquals(RoundaboutGeometry.MIN_DEGREES, RoundaboutGeometry.drawing(0, leftHandTraffic = true).exitDegrees)
        assertEquals(RoundaboutGeometry.MAX_DEGREES, RoundaboutGeometry.drawing(360, leftHandTraffic = true).exitDegrees)
    }

    @Test fun roundaboutsAreDrawnOnlyWithAnExitAngle() {
        val drawn = assertNotNull(DriveRules.roundaboutDrawing(ManeuverType.ROTARY, 180, DrivingSide.LEFT))
        assertTrue(drawn.clockwise)
        assertTrue(assertNotNull(DriveRules.roundaboutDrawing(ManeuverType.ROUNDABOUT, 90, null)).clockwise, "Mauritius drives on the left")
        assertFalse(assertNotNull(DriveRules.roundaboutDrawing(ManeuverType.ROUNDABOUT, 90, DrivingSide.RIGHT)).clockwise)
        assertNotNull(DriveRules.roundaboutDrawing(ManeuverType.EXIT_ROTARY, 180, DrivingSide.LEFT))
        // Without an angle the static icons stay.
        assertNull(DriveRules.roundaboutDrawing(ManeuverType.ROUNDABOUT, null, DrivingSide.LEFT))
        assertEquals(KoltarIcon.Roundabout, DriveRules.glyph(ManeuverType.ROUNDABOUT, null, null))
        assertNull(DriveRules.roundaboutDrawing(ManeuverType.TURN, 90, DrivingSide.LEFT))
        assertNull(DriveRules.roundaboutDrawing(null, 90, DrivingSide.LEFT))
    }

    @Test fun theLaneRowShowsOnlyWithLaneData() {
        val lanes = listOf(
            LaneInfo(active = true, directions = listOf("left"), activeDirection = "left"),
            LaneInfo(active = false, directions = listOf("straight"), activeDirection = null),
        )
        val noDirections = listOf(LaneInfo(active = false, directions = emptyList(), activeDirection = null))
        assertEquals(lanes, DriveRules.lanesToShow(lanes, null))
        assertEquals(lanes, DriveRules.lanesToShow(emptyList(), lanes))
        assertEquals(lanes, DriveRules.lanesToShow(noDirections, lanes))
        assertTrue(DriveRules.lanesToShow(null, null).isEmpty())
        assertTrue(DriveRules.lanesToShow(emptyList(), noDirections).isEmpty())
    }
}
