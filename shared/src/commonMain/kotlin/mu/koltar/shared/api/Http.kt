package mu.koltar.shared.api

/**
 * The few HTTP pieces the API client needs. Each phone platform supplies an [HttpTransport]
 * (OkHttp on Android, URLSession on iOS), so this module stays free of platform code.
 */
enum class HttpMethod { GET, POST }

data class HttpRequest(
    val method: HttpMethod,
    val url: String,
    val headers: Map<String, String> = emptyMap(),
    val body: String? = null,
)

/** Header names are matched case-insensitively by [header]. */
data class HttpResponse(
    val status: Int,
    val body: String,
    val headers: Map<String, String> = emptyMap(),
) {
    fun header(name: String): String? =
        headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value
}

/**
 * Sends one request and returns whatever status the server answered with.
 *
 * Throws when no answer arrived at all (no signal, DNS failure, timeout, TLS error); the
 * client turns that into [ApiResult.NetworkError]. Non-2xx statuses must be returned, not thrown.
 */
fun interface HttpTransport {
    suspend fun execute(request: HttpRequest): HttpResponse
}

/** Result of one API call. */
sealed interface ApiResult<out T> {
    data class Ok<T>(val value: T) : ApiResult<T>

    /** No answer from the server. Always worth retrying later. */
    data class NetworkError(val message: String) : ApiResult<Nothing>

    /**
     * The server answered with a non-2xx status. [retryAfterMs] comes from a `Retry-After`
     * header given in seconds, when there is one.
     */
    data class HttpError(val status: Int, val body: String = "", val retryAfterMs: Long? = null) :
        ApiResult<Nothing> {
        /** 4xx statuses that will fail the same way however often they are retried. */
        val isPermanent: Boolean get() = status in 400..499 && status !in TEMPORARY_4XX

        private companion object {
            /** 401: the token may be refreshed. 408/425/429: timing problems on the server side. */
            val TEMPORARY_4XX = setOf(401, 408, 425, 429)
        }
    }

    /** A 2xx answer whose body could not be read. */
    data class BadBody(val message: String) : ApiResult<Nothing>
}

/**
 * Percent-encoding for one URL path segment (RFC 3986 unreserved characters kept). A segment
 * made only of dots is encoded too, so it can never be read as "this folder" or "parent folder".
 */
internal fun encodePathSegment(s: String): String = buildString {
    val allDots = s.isNotEmpty() && s.all { it == '.' }
    for (b in s.encodeToByteArray()) {
        val c = b.toInt() and 0xFF
        if (c in 'a'.code..'z'.code || c in 'A'.code..'Z'.code || c in '0'.code..'9'.code ||
            c == '-'.code || c == '_'.code || c == '~'.code || (c == '.'.code && !allDots)
        ) {
            append(c.toChar())
        } else {
            append('%').append(HEX[c shr 4]).append(HEX[c and 0xF])
        }
    }
}

private const val HEX = "0123456789ABCDEF"
