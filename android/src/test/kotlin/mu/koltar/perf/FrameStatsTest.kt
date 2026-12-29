package mu.koltar.perf

import kotlin.test.Test
import kotlin.test.assertEquals

class FrameStatsTest {
    @Test fun summarisesPercentilesAndFramesOverBudget() {
        val stats = FrameStats(capacity = 100, budgetMs = 16.7)
        (1..100).forEach { stats.add(it.toDouble()) }
        val s = stats.summary()
        assertEquals(100, s.frames)
        assertEquals(50.0, s.p50Ms)
        assertEquals(90.0, s.p90Ms)
        assertEquals(99.0, s.p99Ms)
        assertEquals(100.0, s.worstMs)
        assertEquals(84, s.overBudget)
    }

    @Test fun keepsOnlyTheLastFrames() {
        val stats = FrameStats(capacity = 3)
        listOf(100.0, 1.0, 2.0, 3.0).forEach(stats::add)
        assertEquals(3.0, stats.summary().worstMs)
        stats.clear()
        assertEquals(0, stats.summary().frames)
    }

    @Test fun writesOneLineForLogcat() {
        val stats = FrameStats(capacity = 10, budgetMs = 16.7)
        listOf(8.0, 12.0, 20.0).forEach(stats::add)
        assertEquals(
            "home/blur total frames=3 p50=12.0ms p90=20.0ms p99=20.0ms worst=20.0ms over16.7ms=1 (33.3%)",
            stats.summary().line("home/blur total"),
        )
    }
}
