package mu.koltar.shared

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mu.koltar.shared.i18n.AppLanguage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class RouteOptionsTest {
    @Test fun carInBritishEnglish() {
        val text = RouteOptions.valhallaOptionsJson(AppLanguage.EN, Costing.AUTO)
        assertEquals(
            """{"costing_options":{"auto":{}},"directions_options":{"language":"en-GB","units":"kilometers"},"alternates":2}""",
            text,
        )
    }

    @Test fun motorcycleInFrenchWithoutClosures() {
        val json = Json.parseToJsonElement(RouteOptions.valhallaOptionsJson(AppLanguage.FR, Costing.MOTORCYCLE)).jsonObject
        assertEquals(setOf("motorcycle"), json["costing_options"]!!.jsonObject.keys)
        assertEquals("fr-FR", json["directions_options"]!!.jsonObject["language"]!!.jsonPrimitive.content)
        assertEquals("motorcycle", RouteOptions.costingName(Costing.MOTORCYCLE))
        assertEquals("auto", RouteOptions.costingName(Costing.AUTO))
        // The routing gateway adds closures to every request.
        assertFalse("exclude_polygons" in json)
    }

    @Test fun languageAndSavedCosting() {
        assertEquals("fr-FR", AppLanguage.fromLocaleTag("fr-MU").valhallaLanguage)
        assertEquals("en-GB", AppLanguage.fromLocaleTag("en-MU").valhallaLanguage)
        assertEquals(Costing.MOTORCYCLE, Costing.fromWireId("motorcycle"))
        assertEquals(Costing.BUS, Costing.fromWireId("bus"))
        assertEquals(Costing.AUTO, Costing.fromWireId("truck"))
        assertEquals(Costing.AUTO, Costing.fromWireId(null))
    }

    @Test fun plainHelpersNameTheCostings() {
        assertEquals(Costing.AUTO, RouteOptions.car)
        assertEquals(Costing.MOTORCYCLE, RouteOptions.motorcycle)
        assertEquals(Costing.BUS, RouteOptions.bus)
        assertEquals("auto", RouteOptions.costingName(RouteOptions.car))
    }
}
