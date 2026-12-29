package mu.koltar.shared.api

import kotlin.time.TimeSource

/**
 * Client-side copy of the backend's per-account limit, so the app waits instead of being
 * refused: [capacity] calls at once, then one more every [refillMs]. Shared by reports, votes
 * and device registration.
 */
internal class TokenBucket(
    private val capacity: Int = 10,
    private val refillMs: Long = 6_000L,
    private val nowMs: () -> Long = monotonicMs(),
) {
    private var tokens = capacity.toDouble()
    private var lastMs = nowMs()

    /** Takes a token and returns 0, or returns how long to wait before one is free. */
    fun tryTake(): Long {
        refill()
        if (tokens >= 1.0) {
            tokens -= 1.0
            return 0L
        }
        return ((1.0 - tokens) * refillMs).toLong().coerceAtLeast(1L)
    }

    private fun refill() {
        val now = nowMs()
        if (now > lastMs) {
            tokens = minOf(capacity.toDouble(), tokens + (now - lastMs).toDouble() / refillMs)
            lastMs = now
        }
    }

    companion object {
        private fun monotonicMs(): () -> Long {
            val start = TimeSource.Monotonic.markNow()
            return { start.elapsedNow().inWholeMilliseconds }
        }
    }
}
