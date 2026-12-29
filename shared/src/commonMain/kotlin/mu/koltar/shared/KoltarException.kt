package mu.koltar.shared

import kotlin.math.abs

/**
 * Every failure of a network call, with a stable [code] that the apps turn into the string key
 * `error.<code>` (see [stringKey]).
 *
 * [code] is the backend's own error code when the server sent one (`stale_fix`,
 * `too_far_from_fix`...), or one of the codes below when it did not.
 */
class KoltarException(
    val code: String,
    message: String? = null,
    /** HTTP status of the answer, or null when no answer arrived. */
    val httpStatus: Int? = null,
    /** From a `Retry-After` header given in seconds, when there is one. */
    val retryAfterMs: Long? = null,
    cause: Throwable? = null,
    /**
     * From the `retryAt` field of a 429 body: when the block lifts, as epoch milliseconds read
     * from the server's clock time. Prefer it over [retryAfterMs] when the phone clock agrees
     * with the server's (see [retryAtOrNull]).
     */
    val retryAtMs: Long? = null,
) : Exception(message ?: code, cause) {

    /**
     * Epoch milliseconds when the request may be sent again, or null when the answer gave no
     * hint. Uses [retryAtMs] when it lies between [nowMs] and [nowMs] + [MAX_RETRY_AT_AHEAD_MS]
     * and agrees with [retryAfterMs] to within [MAX_CLOCK_SKEW_MS] (a phone clock that is off
     * gives a moment that is long past or far ahead); otherwise counts [retryAfterMs] from
     * [nowMs].
     */
    fun retryAtOrNull(nowMs: Long): Long? = retryMoment(nowMs, retryAtMs, retryAfterMs)

    /** Milliseconds to wait from [nowMs] before sending again, from [retryAtOrNull]. */
    fun retryDelayMs(nowMs: Long): Long? = retryAtOrNull(nowMs)?.let { (it - nowMs).coerceAtLeast(0L) }

    /** String key for the message shown to the driver. */
    val stringKey: String get() = "error.$code"

    /**
     * True when sending the same request again will fail the same way: a 4xx other than
     * 401, 408, 425 and 429, or a code the backend uses for a report or change it will never
     * take (`report_cooldown`, `report_too_old`, and the refine refusals `edit_window_closed`,
     * `not_report_owner`, `report_not_active`, `invalid_side`, `invalid_subtype`, which the app
     * may also raise itself before sending). Network failures, timeouts, server errors and
     * `rate_limited` are worth retrying.
     */
    val isPermanent: Boolean
        get() = code in PERMANENT_CODES ||
            (httpStatus != null && httpStatus in 400..499 && httpStatus !in TEMPORARY_4XX)

    /** True when the server answered 2xx but its body could not be read. */
    val serverAccepted: Boolean get() = httpStatus != null && httpStatus in 200..299

    override fun toString(): String = "KoltarException($code, status=$httpStatus): $message"

    companion object {
        /** No answer: no signal, DNS or TLS failure, connection refused. */
        const val NETWORK = "network"

        /** The server took too long to answer. */
        const val TIMEOUT = "timeout"

        /** The answer could not be read (not JSON, or missing fields). */
        const val BAD_RESPONSE = "bad_response"

        /** A 5xx answer with no error code in its body. */
        const val SERVER = "server"

        /** A 429 answer with no error code in its body. */
        const val RATE_LIMITED = "rate_limited"

        /** Codes made by the app itself, as opposed to the backend's. */
        val APP_CODES: List<String> = listOf(NETWORK, TIMEOUT, BAD_RESPONSE, SERVER, RATE_LIMITED)

        /** A `retryAt` further ahead than this is taken as a wrong phone clock. */
        const val MAX_RETRY_AT_AHEAD_MS: Long = 2 * 60 * 60_000L

        /** How far `retryAt` and `Retry-After` may disagree before `retryAt` is ignored. */
        const val MAX_CLOCK_SKEW_MS: Long = 2 * 60_000L

        private val TEMPORARY_4XX = setOf(401, 408, 425, 429)

        /**
         * The moment to send again from a 429's two hints: [retryAtMs] (the body's `retryAt`) when
         * the phone clock looks right, that is when it lies between [nowMs] and
         * [nowMs] + [MAX_RETRY_AT_AHEAD_MS] and within [MAX_CLOCK_SKEW_MS] of
         * [nowMs] + [retryAfterMs]; otherwise [nowMs] + [retryAfterMs]; null with neither.
         */
        fun retryMoment(nowMs: Long, retryAtMs: Long?, retryAfterMs: Long?): Long? {
            val fromHeader = retryAfterMs?.let { nowMs + it }
            val at = retryAtMs
            if (at != null && at >= nowMs && at - nowMs <= MAX_RETRY_AT_AHEAD_MS &&
                (fromHeader == null || abs(at - fromHeader) <= MAX_CLOCK_SKEW_MS)
            ) {
                return at
            }
            return fromHeader
        }
        private val PERMANENT_CODES = setOf(
            "report_cooldown", "report_too_old",
            "edit_window_closed", "not_report_owner", "report_not_active", "invalid_side", "invalid_subtype",
        )
    }
}
