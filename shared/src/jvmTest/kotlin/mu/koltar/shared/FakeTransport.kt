package mu.koltar.shared

import mu.koltar.shared.api.HttpRequest
import mu.koltar.shared.api.HttpResponse
import mu.koltar.shared.api.HttpTransport

/** Records requests and answers them from [respond]. */
class FakeTransport : HttpTransport {
    val requests = mutableListOf<HttpRequest>()
    var respond: (HttpRequest) -> HttpResponse = { HttpResponse(200, "{}") }

    override suspend fun execute(request: HttpRequest): HttpResponse {
        requests += request
        return respond(request)
    }

    fun answer(status: Int, body: String, headers: Map<String, String> = emptyMap()) {
        respond = { HttpResponse(status, body, headers) }
    }

    fun fail(e: Exception) {
        respond = { throw e }
    }
}

val testConfig = KoltarConfig(
    apiUrl = "https://api.test.mu/",
    routingUrl = "https://route.test.mu",
    searchUrl = "https://search.test.mu",
)
