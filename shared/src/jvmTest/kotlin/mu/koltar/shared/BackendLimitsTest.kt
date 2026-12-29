package mu.koltar.shared

import mu.koltar.shared.api.TokenBucket
import mu.koltar.shared.reports.SendOutcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BackendLimitsTest {
    private var now = 0L
    private val bucket = TokenBucket(capacity = 10, refillMs = 6_000L, nowMs = { now })

    @Test fun tenCallsAtOnceThenOneEverySixSeconds() {
        repeat(10) { assertEquals(0L, bucket.tryTake()) }
        assertEquals(6_000L, bucket.tryTake())
        now += 3_000
        assertEquals(3_000L, bucket.tryTake())
        now += 3_000
        assertEquals(0L, bucket.tryTake())
        assertTrue(bucket.tryTake() > 0)
    }

    @Test fun bucketNeverHoldsMoreThanItsCapacity() {
        now += 10 * 60_000
        repeat(10) { assertEquals(0L, bucket.tryTake()) }
        assertTrue(bucket.tryTake() > 0)
    }

    @Test fun cooldownAndTooOldAreDroppedRateLimitIsRetried() {
        val cooldown = KoltarException("report_cooldown", "x", httpStatus = 429)
        val tooOld = KoltarException("report_too_old", "x", httpStatus = 422)
        val limited = KoltarException(KoltarException.RATE_LIMITED, "x", httpStatus = 429, retryAfterMs = 12_000)
        val local = KoltarException(KoltarException.RATE_LIMITED, "local limit", retryAfterMs = 4_000)
        assertTrue(cooldown.isPermanent)
        assertTrue(tooOld.isPermanent)
        assertFalse(limited.isPermanent)
        assertTrue(cooldown.toSendOutcome() is SendOutcome.Rejected)
        assertTrue(tooOld.toSendOutcome() is SendOutcome.Rejected)
        assertEquals(SendOutcome.RetryLater(12_000), limited.toSendOutcome())
        assertEquals(SendOutcome.RetryLater(4_000), local.toSendOutcome())
    }

    @Test fun refreshRatesStayOnTheFreePlans() {
        assertEquals(120_000L, RefreshIntervals.REPORTS_MS)
        assertEquals(600_000L, RefreshIntervals.WARNINGS_MS)
        assertEquals(600_000L, RefreshIntervals.CLOSURES_MS)
        assertEquals(120_000L, RefreshIntervals.PROBE_BATCH_MS)
    }
}
