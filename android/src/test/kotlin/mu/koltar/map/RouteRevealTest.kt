package mu.koltar.map

import kotlin.test.Test
import kotlin.test.assertEquals
import mu.koltar.model.LatLng

class RouteRevealTest {
    // Two equal stretches along the equator, so lengths are easy to reason about.
    private val line = listOf(LatLng(0.0, 57.0), LatLng(0.0, 57.01), LatLng(0.0, 57.02))

    @Test fun startsAtTheOriginAndEndsWithTheWholeLine() {
        assertEquals(listOf(line.first()), RouteReveal.slice(line, 0f))
        assertEquals(line, RouteReveal.slice(line, 1f))
    }

    @Test fun cutsTheLineByLengthOnAnInterpolatedPoint() {
        val half = RouteReveal.slice(line, 0.5f)
        assertEquals(57.01, half.last().lng, 1e-9)
        assertEquals(line.take(half.size - 1), half.dropLast(1))
        val quarter = RouteReveal.slice(line, 0.25f)
        assertEquals(listOf(line[0]), quarter.dropLast(1))
        assertEquals(57.005, quarter.last().lng, 1e-9)
    }

    @Test fun updatesTheSourceAboutThirtyTimes() {
        val steps = (0..500).map { RouteReveal.stepped(it / 500f) }.toSet()
        assertEquals(RouteReveal.STEPS + 1, steps.size)
        assertEquals(1f, RouteReveal.stepped(0.999f))
        assertEquals(0f, RouteReveal.stepped(0f))
    }
}
