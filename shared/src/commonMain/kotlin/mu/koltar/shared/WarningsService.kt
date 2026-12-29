package mu.koltar.shared

import kotlin.coroutines.cancellation.CancellationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import mu.koltar.shared.api.ApiClient
import mu.koltar.shared.api.WarningDto
import mu.koltar.shared.time.IsoTime
import mu.koltar.shared.warnings.DrivingImpact
import mu.koltar.shared.warnings.Warning
import mu.koltar.shared.warnings.WarningArea
import mu.koltar.shared.warnings.WarningLevel
import mu.koltar.shared.warnings.WarningsSnapshot

class WarningsService internal constructor(private val api: ApiClient) {

    /** `GET /v1/warnings`. Pass the result to `WarningBanner.state` for the banner. */
    @Throws(KoltarException::class, CancellationException::class)
    suspend fun fetch(): WarningsSnapshot = api.decode(api.get("/v1/warnings"), ::readWarnings)
}

internal fun readWarnings(root: JsonElement): WarningsSnapshot {
    val obj = root as? JsonObject ?: throw IllegalArgumentException("expected an object")
    val list = obj["warnings"] as? JsonArray ?: throw IllegalArgumentException("missing warnings")
    val source = (obj["source"] as? JsonPrimitive)?.contentOrNull
    val warnings = list.mapNotNull { el ->
        runCatching { ApiClient.json.decodeFromJsonElement(WarningDto.serializer(), el).toWarning() }.getOrNull()
    }
    return WarningsSnapshot(
        available = source != null,
        source = source,
        generatedAtMs = IsoTime.parseOrNull((obj["generatedAt"] as? JsonPrimitive)?.contentOrNull),
        warnings = warnings,
        skipped = list.size - warnings.size,
    )
}

private fun WarningDto.toWarning(): Warning? {
    val warningLevel = WarningLevel.fromWire(kind, level) ?: return null
    val warningArea = WarningArea.fromWireId(area) ?: return null
    return Warning(
        id = id,
        level = warningLevel,
        area = warningArea,
        headline = headline,
        advice = advice,
        issuedAtMs = IsoTime.parseOrNull(issuedAt),
        expiresAtMs = IsoTime.parseOrNull(expiresAt),
        drivingImpact = DrivingImpact.fromWireId(drivingImpact),
        system = system,
        sourceUrl = sourceUrl,
    )
}
