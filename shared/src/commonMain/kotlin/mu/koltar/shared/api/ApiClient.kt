package mu.koltar.shared.api

import kotlin.coroutines.cancellation.CancellationException
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import mu.koltar.shared.DriverCredentials
import mu.koltar.shared.KoltarException
import mu.koltar.shared.time.IsoTime

/**
 * JSON over [HttpTransport], with the backend's error format turned into [KoltarException].
 *
 * @param baseUrl root that paths are appended to, for example `https://api.example.mu`.
 */
internal class ApiClient(
    baseUrl: String,
    private val transport: HttpTransport,
    private val credentials: DriverCredentials? = null,
    private val driverBucket: TokenBucket = TokenBucket(),
) {
    private val base = baseUrl.trimEnd('/')

    /**
     * Who may call an endpoint, as in the backend's auth groups. [DRIVER_IF_SIGNED_IN] sends the
     * driver headers when the app has them (GET /v1/reports then also returns unconfirmed fixed
     * cameras to established accounts) and does not count against the account limit.
     */
    enum class Auth { NONE, DRIVER, DRIVER_IF_SIGNED_IN, APP_CHECK }

    suspend fun get(path: String, auth: Auth = Auth.NONE): JsonElement = call(HttpMethod.GET, path, null, auth)

    suspend fun post(path: String, body: String, auth: Auth = Auth.NONE): JsonElement =
        call(HttpMethod.POST, path, body, auth)

    suspend fun patch(path: String, body: String, auth: Auth = Auth.NONE): JsonElement =
        call(HttpMethod.PATCH, path, body, auth)

    suspend fun delete(path: String, auth: Auth = Auth.NONE): JsonElement = call(HttpMethod.DELETE, path, null, auth)

    /**
     * Reads a 2xx answer with [read]. Anything [read] throws becomes `bad_response`, so callers
     * (Swift included) only ever see [KoltarException].
     */
    fun <T> decode(element: JsonElement, read: (JsonElement) -> T): T = try {
        read(element)
    } catch (e: KoltarException) {
        throw e
    } catch (e: RuntimeException) {
        throw KoltarException(KoltarException.BAD_RESPONSE, e.message, httpStatus = 200, cause = e)
    }

    private suspend fun call(method: HttpMethod, path: String, body: String?, auth: Auth): JsonElement {
        if (auth == Auth.DRIVER) {
            val waitMs = driverBucket.tryTake()
            if (waitMs > 0) {
                throw KoltarException(KoltarException.RATE_LIMITED, "local limit", retryAfterMs = waitMs)
            }
        }
        var response = send(request(method, path, body, auth))
        if (response.status == 401 && auth != Auth.NONE && credentials != null) {
            val error = errorFor(response)
            if (error.code == UNAUTHENTICATED || error.code == APP_CHECK_FAILED) {
                credentials.refresh(error.code)
                response = send(request(method, path, body, auth))
            }
        }
        if (response.status !in 200..299) throw errorFor(response)
        return try {
            json.parseToJsonElement(response.body)
        } catch (e: SerializationException) {
            throw KoltarException(KoltarException.BAD_RESPONSE, "not JSON", response.status, cause = e)
        }
    }

    private suspend fun request(method: HttpMethod, path: String, body: String?, auth: Auth): HttpRequest {
        val headers = buildMap {
            put("Accept", "application/json")
            if (body != null) put("Content-Type", "application/json")
            putAll(authHeaders(auth))
        }
        return HttpRequest(method, base + path, headers, body)
    }

    private suspend fun authHeaders(auth: Auth): Map<String, String> {
        val c = credentials ?: return emptyMap()
        if (auth == Auth.NONE) return emptyMap()
        return buildMap {
            if (auth == Auth.DRIVER || auth == Auth.DRIVER_IF_SIGNED_IN) {
                c.idToken()?.let { put("Authorization", "Bearer $it") }
            }
            c.appCheckToken()?.let { put("X-Firebase-AppCheck", it) }
        }
    }

    private suspend fun send(request: HttpRequest): HttpResponse = try {
        transport.execute(request)
    } catch (e: KoltarException) {
        throw e
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        throw KoltarException(KoltarException.NETWORK, e.message ?: e::class.simpleName, cause = e)
    }

    companion object {
        val json = Json {
            ignoreUnknownKeys = true
            explicitNulls = false
            coerceInputValues = true
        }

        const val UNAUTHENTICATED = "unauthenticated"
        const val APP_CHECK_FAILED = "app_check_failed"

        private val CODE = Regex("[a-z][a-z0-9_]{0,63}")

        /** Reads `{"ok":false,"error":"<code>","message":"..."}`, falling back on the status. */
        fun errorFor(response: HttpResponse): KoltarException {
            val retryAfter = response.header("Retry-After")?.trim()?.toLongOrNull()?.takeIf { it >= 0 }?.let { it * 1_000 }
            val dto = runCatching { json.decodeFromString(ErrorDto.serializer(), response.body) }.getOrNull()
            val code = dto?.error?.takeIf { CODE.matches(it) } ?: when {
                response.status == 429 -> KoltarException.RATE_LIMITED
                response.status >= 500 -> KoltarException.SERVER
                else -> KoltarException.BAD_RESPONSE
            }
            val message = dto?.message ?: "HTTP ${response.status}"
            val retryAt = if (response.status == 429) IsoTime.parseOrNull(dto?.retryAt) else null
            return KoltarException(code, message, response.status, retryAfter, retryAtMs = retryAt)
        }
    }
}
