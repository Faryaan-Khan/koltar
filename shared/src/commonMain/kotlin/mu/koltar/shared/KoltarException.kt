package mu.koltar.shared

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
) : Exception(message ?: code, cause) {

    /** String key for the message shown to the driver. */
    val stringKey: String get() = "error.$code"

    /**
     * True when sending the same request again will fail the same way: a 4xx other than
     * 401, 408, 425 and 429, or a code the backend uses for a report it will never take
     * (`report_cooldown`, `report_too_old`). Network failures, timeouts, server errors and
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

        private val TEMPORARY_4XX = setOf(401, 408, 425, 429)
        private val PERMANENT_CODES = setOf("report_cooldown", "report_too_old")
    }
}
