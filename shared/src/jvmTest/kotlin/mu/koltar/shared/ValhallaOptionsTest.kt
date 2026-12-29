package mu.koltar.shared

import kotlinx.serialization.json.jsonPrimitive
import mu.koltar.shared.i18n.AppLanguage
import mu.koltar.shared.routing.Costing
import mu.koltar.shared.routing.ValhallaOptions
import mu.koltar.shared.routing.valhallaLanguage
import org.junit.Assert.assertEquals
import org.junit.Test

class ValhallaOptionsTest {

    @Test fun defaultsToCarInKilometres() {
        val json = ValhallaOptions.build(AppLanguage.EN)
        assertEquals("auto", json["costing"]!!.jsonPrimitive.content)
        assertEquals("en-US", json["language"]!!.jsonPrimitive.content)
        assertEquals("kilometers", json["units"]!!.jsonPrimitive.content)
        assertEquals(setOf("costing", "language", "units"), json.keys)
    }

    @Test fun frenchGuidanceUsesFrenchNarrative() {
        assertEquals("fr-FR", ValhallaOptions.build(AppLanguage.FR)["language"]!!.jsonPrimitive.content)
        assertEquals("fr-FR", AppLanguage.fromLocaleTag("fr-MU").valhallaLanguage)
        assertEquals("en-US", AppLanguage.fromLocaleTag("en-MU").valhallaLanguage)
    }

    @Test fun motorcycleAndBusCanBeChosen() {
        assertEquals("motorcycle", ValhallaOptions.build(AppLanguage.EN, Costing.MOTORCYCLE)["costing"]!!.jsonPrimitive.content)
        assertEquals("bus", ValhallaOptions.build(AppLanguage.FR, Costing.BUS)["costing"]!!.jsonPrimitive.content)
    }

    @Test fun unknownSavedCostingFallsBackToCar() {
        assertEquals(Costing.MOTORCYCLE, Costing.fromWireId("motorcycle"))
        assertEquals(Costing.AUTO, Costing.fromWireId("pedestrian"))
        assertEquals(Costing.AUTO, Costing.fromWireId(null))
    }

    @Test fun textFormIsPlainJson() {
        val text = ValhallaOptions.build(AppLanguage.EN, Costing.BUS).toString()
        assertEquals("""{"costing":"bus","language":"en-US","units":"kilometers"}""", text)
    }
}
