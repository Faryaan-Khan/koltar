package mu.koltar.shared.api

/**
 * The few HTTP pieces the services need. The default [HttpTransport] is [KtorTransport]
 * (OkHttp on Android, URLSession on iOS); tests pass a fake.
 */
enum class HttpMethod { GET, POST, PATCH, DELETE }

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
 * Throws when no answer arrived at all (no signal, DNS failure, timeout, TLS error), preferably
 * a [mu.koltar.shared.KoltarException] with code `network` or `timeout`; anything else thrown
 * is treated as `network`. Non-2xx statuses must be returned, not thrown.
 */
fun interface HttpTransport {
    suspend fun execute(request: HttpRequest): HttpResponse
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
