package mu.koltar.perf

import java.util.Locale
import kotlin.math.ceil

/** Frame time figures over a window of frames, in milliseconds. */
data class FrameSummary(
    val frames: Int,
    val p50Ms: Double,
    val p90Ms: Double,
    val p99Ms: Double,
    val worstMs: Double,
    /** Frames longer than [budgetMs], the frame budget at 60 Hz. */
    val overBudget: Int,
    val budgetMs: Double,
) {
    val overBudgetShare: Double get() = if (frames == 0) 0.0 else overBudget.toDouble() / frames

    fun line(label: String): String = String.format(
        Locale.ROOT,
        "%s frames=%d p50=%.1fms p90=%.1fms p99=%.1fms worst=%.1fms over%.1fms=%d (%.1f%%)",
        label, frames, p50Ms, p90Ms, p99Ms, worstMs, budgetMs, overBudget, overBudgetShare * 100,
    )
}

/** Keeps the last [capacity] frame durations and summarises them. */
class FrameStats(private val capacity: Int = 600, private val budgetMs: Double = 1000.0 / 60) {
    private val values = DoubleArray(capacity)
    private var count = 0
    private var next = 0

    fun add(durationMs: Double) {
        values[next] = durationMs
        next = (next + 1) % capacity
        if (count < capacity) count++
    }

    fun clear() {
        count = 0
        next = 0
    }

    fun summary(): FrameSummary {
        if (count == 0) return FrameSummary(0, 0.0, 0.0, 0.0, 0.0, 0, budgetMs)
        val sorted = values.copyOf(count).also { it.sort() }
        fun percentile(p: Double): Double = sorted[(ceil(p * count).toInt() - 1).coerceIn(0, count - 1)]
        return FrameSummary(
            frames = count,
            p50Ms = percentile(0.50),
            p90Ms = percentile(0.90),
            p99Ms = percentile(0.99),
            worstMs = sorted[count - 1],
            overBudget = sorted.count { it > budgetMs },
            budgetMs = budgetMs,
        )
    }
}
