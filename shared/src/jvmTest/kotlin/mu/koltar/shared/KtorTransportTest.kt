package mu.koltar.shared

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.plugins.HttpTimeout
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import mu.koltar.shared.api.HttpMethod
import mu.koltar.shared.api.HttpRequest
import mu.koltar.shared.api.KtorTransport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class KtorTransportTest {

    @Test fun sendsMethodHeadersAndBodyAndReturnsAnyStatus() = runTest {
        var seenMethod = ""
        var seenBody = ""
        var seenType = ""
        var seenAuth = ""
        val engine = MockEngine { req ->
            seenMethod = req.method.value
            seenBody = String(req.body.toByteArray())
            seenType = req.body.contentType.toString()
            seenAuth = req.headers[HttpHeaders.Authorization].orEmpty()
            respond(
                content = """{"ok":false,"error":"stale_fix","message":"old"}""",
                status = HttpStatusCode.BadRequest,
                headers = headersOf("Retry-After", "30"),
            )
        }
        val transport = KtorTransport(HttpClient(engine) { expectSuccess = false })
        val response = transport.execute(
            HttpRequest(
                HttpMethod.POST,
                "https://api.test.mu/v1/reports",
                mapOf("Content-Type" to "application/json", "Authorization" to "Bearer t", "Accept" to "application/json"),
                """{"type":"jam"}""",
            ),
        )
        assertEquals("POST", seenMethod)
        assertEquals("""{"type":"jam"}""", seenBody)
        assertTrue(seenType.startsWith("application/json"))
        assertEquals("Bearer t", seenAuth)
        assertEquals(400, response.status)
        assertEquals("30", response.header("retry-after"))
        assertTrue(response.body.contains("stale_fix"))
    }

    @Test fun engineFailureBecomesNetwork() = runTest {
        val engine = MockEngine { throw java.io.IOException("connection refused") }
        val transport = KtorTransport(HttpClient(engine))
        try {
            transport.execute(HttpRequest(HttpMethod.GET, "https://api.test.mu/v1/warnings"))
            fail("expected an error")
        } catch (e: KoltarException) {
            assertEquals(KoltarException.NETWORK, e.code)
        }
    }

    @Test fun slowAnswerBecomesTimeout() = runTest {
        val engine = MockEngine {
            delay(5_000)
            respond("{}")
        }
        val client = HttpClient(engine) { install(HttpTimeout) { requestTimeoutMillis = 100 } }
        try {
            KtorTransport(client).execute(HttpRequest(HttpMethod.GET, "https://api.test.mu/v1/warnings"))
            fail("expected a timeout")
        } catch (e: KoltarException) {
            assertEquals(KoltarException.TIMEOUT, e.code)
        }
    }

    @Test fun koltarWorksOverKtorEndToEnd() = runTest {
        val engine = MockEngine { req ->
            assertEquals("/v1/closures.geojson", req.url.encodedPath)
            respond(
                """{"type":"FeatureCollection","features":[{"type":"Feature","properties":{"id":"c1"},
                   "geometry":{"type":"Polygon","coordinates":[[[57.5,-20.2],[57.51,-20.2],[57.51,-20.21],[57.5,-20.2]]]}}]}""",
                HttpStatusCode.OK,
                headersOf(HttpHeaders.ContentType, "application/geo+json"),
            )
        }
        val koltar = Koltar(testConfig, KtorTransport(HttpClient(engine)), null)
        assertEquals(listOf("c1"), koltar.closures.fetch().map { it.id })
    }
}
