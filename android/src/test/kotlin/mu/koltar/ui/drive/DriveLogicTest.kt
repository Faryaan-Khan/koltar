package mu.koltar.ui.drive

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import mu.koltar.ui.icons.KoltarIcon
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
}
