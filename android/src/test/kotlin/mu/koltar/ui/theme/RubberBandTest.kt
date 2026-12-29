package mu.koltar.ui.theme

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RubberBandTest {
    @Test fun followsTheMotionFormula() {
        // (1 - 1 / (x * 0.55 / d + 1)) * d with x = d is about 0.355 d.
        assertEquals(354.84f, RubberBand.offset(overshoot = 1000f, dimension = 1000f), 0.01f)
        assertEquals(0f, RubberBand.offset(0f, 800f))
        assertEquals(0f, RubberBand.offset(120f, 0f))
    }

    @Test fun growsMoreSlowlyThanTheFingerAndNeverReachesTheEdge() {
        var last = 0f
        for (x in listOf(10f, 100f, 400f, 2_000f, 100_000f)) {
            val y = RubberBand.offset(x, 800f)
            assertTrue(y > last, "offset grows with the pull")
            assertTrue(y < x, "offset stays behind the finger")
            assertTrue(y < 800f, "offset never reaches the view's length")
            last = y
        }
    }

    @Test fun keepsTheSignOfThePull() {
        assertEquals(-RubberBand.offset(250f, 600f), RubberBand.offset(-250f, 600f))
    }

    @Test fun relaxesAPullBeforeTheContentScrolls() {
        assertEquals(6f to -4f, RubberBand.relax(pull = 10f, delta = -4f))
        assertEquals(0f to -10f, RubberBand.relax(pull = 10f, delta = -15f))
        // Pulling further, or with no pull, gives the delta back to the scroll.
        assertEquals(10f to 0f, RubberBand.relax(pull = 10f, delta = 3f))
        assertEquals(0f to 0f, RubberBand.relax(pull = 0f, delta = -3f))
    }
}
