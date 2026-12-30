package mu.koltar.shared

import mu.koltar.shared.routing.StepRoads
import org.junit.Assert.assertEquals
import org.junit.Test

class StepRoadsTest {
    @Test fun aNameWinsOverTheNumber() {
        assertEquals("Royal Road", StepRoads.display("Royal Road", "A1"))
    }

    @Test fun anEmptyNameShowsTheNumber() {
        assertEquals("M1", StepRoads.display("", "M1"))
        assertEquals("B28", StepRoads.display(null, " B28 "))
    }

    @Test fun severalNumbersAreJoined() {
        assertEquals("M1 / A3", StepRoads.display("  ", "M1;A3"))
    }

    @Test fun neitherGivesEmpty() {
        assertEquals("", StepRoads.display(null, null))
    }

    @Test fun stepsOfEveryLegAreListedPerRoute() {
        val body = """{"code":"Ok","routes":[
            {"legs":[{"steps":[{"name":"","ref":"M2"},{"name":"Rue Labourdonnais"}]},{"steps":[{"name":"","ref":""}]}]},
            {"legs":[{"steps":[{"name":"Royal Road","ref":"A1"}]}]}
        ]}"""
        assertEquals(listOf(listOf("M2", "Rue Labourdonnais", ""), listOf("Royal Road")), StepRoads.fromOsrm(body))
    }

    @Test fun somethingElseGivesNoRoutes() {
        assertEquals(emptyList<List<String>>(), StepRoads.fromOsrm("not json"))
        assertEquals(emptyList<List<String>>(), StepRoads.fromOsrm("""{"error":"no route"}"""))
    }
}
