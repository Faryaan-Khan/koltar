package mu.koltar.shared

import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mu.koltar.shared.i18n.AppLanguage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Checks the route options against the Routing team's reference requests in
 * routing/docs/reference-requests, so a change to the request profile on either side fails here.
 */
class ReferenceRequestsTest {
    private val dir = File(System.getProperty("koltar.referenceRequests") ?: "../routing/docs/reference-requests")

    @Test fun optionsMatchEveryReferenceRequest() {
        val files = dir.listFiles { f -> f.name.startsWith("route-") && f.name.endsWith(".json") }.orEmpty()
        assumeTrue("reference requests not in this checkout", files.isNotEmpty())
        for (file in files) {
            val reference = Json.parseToJsonElement(file.readText()).jsonObject
            val costing = Costing.fromWireId(reference["costing"]!!.jsonPrimitive.content)
            assertEquals(file.name, reference["costing"]!!.jsonPrimitive.content, RouteOptions.costingName(costing))
            val tag = reference["directions_options"]!!.jsonObject["language"]!!.jsonPrimitive.content
            val language = AppLanguage.fromLocaleTag(tag)
            val ours = Json.parseToJsonElement(RouteOptions.valhallaOptionsJson(language, costing)).jsonObject
            for ((key, value) in ours) {
                assertEquals("${file.name}: $key", reference[key], value)
            }
            assertFalse(file.name, "exclude_polygons" in reference)
            assertEquals(file.name, "osrm", reference["format"]?.jsonPrimitive?.content)
            assertTrue(file.name, reference["banner_instructions"]?.jsonPrimitive?.content == "true")
            assertTrue(file.name, reference["voice_instructions"]?.jsonPrimitive?.content == "true")
        }
    }
}
