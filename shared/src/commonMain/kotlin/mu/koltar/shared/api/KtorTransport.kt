package mu.koltar.shared.api

import io.ktor.client.HttpClient
import io.ktor.client.network.sockets.ConnectTimeoutException
import io.ktor.client.network.sockets.SocketTimeoutException
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.header
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.content.TextContent
import kotlin.coroutines.cancellation.CancellationException
import mu.koltar.shared.KoltarException
import io.ktor.http.HttpMethod as KtorMethod

/**
 * [HttpTransport] over a Ktor client. The default client picks the engine of the platform
 * (OkHttp on the JVM and Android, Darwin/URLSession on iOS).
 *
 * Timeouts come back as [KoltarException] with code `timeout`, any other failure to get an
 * answer as `network`.
 */
class KtorTransport(private val client: HttpClient) : HttpTransport {

    override suspend fun execute(request: HttpRequest): HttpResponse {
        try {
            val response = client.request(request.url) {
                method = when (request.method) {
                    HttpMethod.GET -> KtorMethod.Get
                    HttpMethod.POST -> KtorMethod.Post
                    HttpMethod.PATCH -> KtorMethod.Patch
                    HttpMethod.DELETE -> KtorMethod.Delete
                }
                for ((name, value) in request.headers) {
                    // The body's content type is set with the body; engines refuse it as a header.
                    if (!name.equals(HttpHeaders.ContentType, ignoreCase = true) &&
                        !name.equals(HttpHeaders.ContentLength, ignoreCase = true)
                    ) {
                        header(name, value)
                    }
                }
                request.body?.let { setBody(TextContent(it, contentTypeOf(request))) }
            }
            val headers = response.headers.names().associateWith { response.headers.getAll(it).orEmpty().joinToString(", ") }
            return HttpResponse(response.status.value, response.bodyAsText(), headers)
        } catch (e: HttpRequestTimeoutException) {
            throw KoltarException(KoltarException.TIMEOUT, e.message, cause = e)
        } catch (e: ConnectTimeoutException) {
            throw KoltarException(KoltarException.TIMEOUT, e.message, cause = e)
        } catch (e: SocketTimeoutException) {
            throw KoltarException(KoltarException.TIMEOUT, e.message, cause = e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: KoltarException) {
            throw e
        } catch (e: Exception) {
            throw KoltarException(KoltarException.NETWORK, e.message ?: e::class.simpleName, cause = e)
        }
    }

    private fun contentTypeOf(request: HttpRequest): ContentType {
        val value = request.headers.entries.firstOrNull { it.key.equals(HttpHeaders.ContentType, ignoreCase = true) }?.value
        return value?.let { runCatching { ContentType.parse(it) }.getOrNull() } ?: ContentType.Application.Json
    }

    companion object {
        const val CONNECT_TIMEOUT_MS = 10_000L
        const val REQUEST_TIMEOUT_MS = 20_000L

        /** A client with the platform's engine and the app's timeouts. */
        fun createDefault(): KtorTransport = KtorTransport(
            HttpClient {
                expectSuccess = false
                followRedirects = true
                install(HttpTimeout) {
                    connectTimeoutMillis = CONNECT_TIMEOUT_MS
                    requestTimeoutMillis = REQUEST_TIMEOUT_MS
                    socketTimeoutMillis = REQUEST_TIMEOUT_MS
                }
            },
        )
    }
}
