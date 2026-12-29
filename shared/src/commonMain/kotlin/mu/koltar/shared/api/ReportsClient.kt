package mu.koltar.shared.api

import kotlin.coroutines.cancellation.CancellationException
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull
import mu.koltar.shared.geo.BoundingBox
import mu.koltar.shared.reports.Report
import mu.koltar.shared.reports.ReportSender
import mu.koltar.shared.reports.SendOutcome

/** Reports in a map area, as answered by `GET /v1/reports`. */
data class ReportsSnapshot(
    val reports: List<Report>,
    val serverTimeMs: Long,
    /** Entries left out because their type is unknown to this app version or they were malformed. */
    val skipped: Int = 0,
)

/** Warnings currently in force, as answered by `GET /v1/warnings`. */
data class WarningsSnapshot(
    val warnings: List<WarningDto>,
    /** Entries left out because their kind is unknown to this app version or they were malformed. */
    val skipped: Int = 0,
)

/**
 * Client for the reports and warnings API (see ReportsApi.kt for the wire formats).
 *
 * Lists are read one entry at a time, so a single entry the app cannot understand (a new report
 * type or warning kind added on the server, a position out of range) is skipped instead of
 * failing the whole answer.
 *
 * @param baseUrl API root, for example `https://api.example.mu`. A trailing slash is ignored.
 * @param extraHeaders sent with every request, for example an auth token once one is decided.
 */
class ReportsClient(
    baseUrl: String,
    private val transport: HttpTransport,
    private val extraHeaders: () -> Map<String, String> = { emptyMap() },
) {
    private val base = baseUrl.trimEnd('/')

    suspend fun fetchReports(bbox: BoundingBox): ApiResult<ReportsSnapshot> =
        call(HttpMethod.GET, "/v1/reports?bbox=${bbox.toQuery()}", null) { body ->
            val root = body as? JsonObject ?: return@call bad("expected an object")
            val list = root["reports"] as? JsonArray ?: return@call bad("missing reports")
            val serverTime = (root["server_time"] as? JsonPrimitive)?.longOrNull
                ?: return@call bad("missing server_time")
            val reports = list.mapNotNull { el ->
                runCatching { json.decodeFromJsonElement(ReportDto.serializer(), el).toReport() }.getOrNull()
            }
            ApiResult.Ok(ReportsSnapshot(reports, serverTime, skipped = list.size - reports.size))
        }

    suspend fun submit(report: NewReport): ApiResult<Report> =
        call(HttpMethod.POST, "/v1/reports", json.encodeToString(NewReport.serializer(), report)) { body ->
            readReport(body)
        }

    suspend fun vote(reportId: String, kind: VoteKind): ApiResult<Report> {
        require(reportId.isNotBlank()) { "report id is blank" }
        val path = "/v1/reports/${encodePathSegment(reportId)}/votes"
        return call(HttpMethod.POST, path, json.encodeToString(Vote.serializer(), Vote(kind))) { body ->
            readReport(body)
        }
    }

    suspend fun fetchWarnings(): ApiResult<WarningsSnapshot> =
        call(HttpMethod.GET, "/v1/warnings", null) { body ->
            val root = body as? JsonObject ?: return@call bad("expected an object")
            val list = root["warnings"] as? JsonArray ?: return@call bad("missing warnings")
            val warnings = list.mapNotNull { el ->
                runCatching { json.decodeFromJsonElement(WarningDto.serializer(), el) }.getOrNull()
            }
            ApiResult.Ok(WarningsSnapshot(warnings, skipped = list.size - warnings.size))
        }

    private fun readReport(body: JsonElement): ApiResult<Report> {
        val dto = try {
            json.decodeFromJsonElement(ReportDto.serializer(), body)
        } catch (e: SerializationException) {
            return bad(e.message ?: "unreadable report")
        } catch (e: IllegalArgumentException) {
            return bad(e.message ?: "unreadable report")
        }
        val report = runCatching { dto.toReport() }.getOrElse { return bad(it.message ?: "invalid report") }
            ?: return bad("unknown report type: ${dto.type}")
        return ApiResult.Ok(report)
    }

    private suspend fun <T> call(
        method: HttpMethod,
        path: String,
        body: String?,
        read: (JsonElement) -> ApiResult<T>,
    ): ApiResult<T> {
        val headers = buildMap {
            put("Accept", "application/json")
            if (body != null) put("Content-Type", "application/json")
            putAll(extraHeaders())
        }
        val response = try {
            transport.execute(HttpRequest(method, base + path, headers, body))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return ApiResult.NetworkError(e.message ?: e::class.simpleName ?: "network error")
        }
        if (response.status !in 200..299) {
            return ApiResult.HttpError(response.status, response.body, retryAfterMs(response))
        }
        val element = try {
            json.parseToJsonElement(response.body)
        } catch (e: SerializationException) {
            return bad("not JSON: ${e.message}")
        }
        return read(element)
    }

    private fun retryAfterMs(response: HttpResponse): Long? =
        response.header("Retry-After")?.trim()?.toLongOrNull()?.takeIf { it >= 0 }?.let { it * 1_000 }

    private fun bad(message: String) = ApiResult.BadBody(message)

    internal companion object {
        val json = Json {
            ignoreUnknownKeys = true
            explicitNulls = false
        }
    }
}

/**
 * How the offline queue should treat a submit result. A 2xx with an unreadable body still means
 * the server stored the report, so it is not sent again.
 */
fun ApiResult<*>.toSendOutcome(): SendOutcome = when (this) {
    is ApiResult.Ok, is ApiResult.BadBody -> SendOutcome.Accepted
    is ApiResult.NetworkError -> SendOutcome.RetryLater()
    is ApiResult.HttpError -> if (isPermanent) SendOutcome.Rejected(status) else SendOutcome.RetryLater(retryAfterMs)
}

/** Lets the offline queue send through this client. */
fun ReportsClient.asReportSender(): ReportSender = ReportSender { submit(it).toSendOutcome() }
