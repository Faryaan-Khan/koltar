package mu.koltar.shared

import java.io.File
import kotlinx.coroutines.test.runTest
import mu.koltar.shared.api.HttpResponse
import mu.koltar.shared.geo.GeoPoint
import mu.koltar.shared.i18n.AppLanguage
import mu.koltar.shared.search.LocalPlaces
import mu.koltar.shared.search.Photon
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class SearchTest {
    private val http = FakeTransport()
    private val koltar = Koltar(testConfig, http, null)
    private val aliases = File("data/aliases.json").readText()

    private val photonAnswer = """
        {"type":"FeatureCollection","features":[
          {"type":"Feature","geometry":{"type":"Point","coordinates":[57.4980,-20.1597]},
           "properties":{"name":"Caudan Waterfront","street":"Caudan","city":"Port Louis"}},
          {"type":"Feature","geometry":{"type":"Point","coordinates":[57.5,-20.2]},
           "properties":{"housenumber":"12","street":"Royal Road","city":"Beau Bassin"}},
          {"type":"Feature","geometry":{"type":"Point","coordinates":[57.5]},"properties":{"name":"broken"}}
        ]}
    """.trimIndent()

    @Test fun searchAsksPhotonForMauritiusAndRodriguesOnly() = runTest {
        http.answer(200, photonAnswer)
        koltar.search.search(" Pont Fer ", AppLanguage.FR, GeoPoint(-20.2, 57.5))
        assertEquals(
            "https://search.test.mu/api?q=Pont+Fer&lang=fr&limit=8&bbox=56.5,-20.6,63.6,-19.6&lat=-20.2&lon=57.5",
            http.requests.single().url,
        )
    }

    @Test fun photonResultsAreReadWithNameAndDetail() = runTest {
        http.answer(200, photonAnswer)
        val places = koltar.search.search("caudan", AppLanguage.EN, null)
        assertEquals(listOf("Caudan Waterfront", "12 Royal Road"), places.map { it.name })
        assertEquals("Caudan, Port Louis", places[0].detail)
        assertEquals("Beau Bassin", places[1].detail)
    }

    @Test fun localNamesComeFirstAndHideTheSamePlaceFromPhoton() = runTest {
        assertEquals(4, koltar.search.loadAliases(aliases))
        http.answer(200, photonAnswer)
        val places = koltar.search.search("caudan", AppLanguage.FR, null)
        assertEquals(listOf("Le Caudan Waterfront", "Caudan Waterfront", "12 Royal Road"), places.map { it.name })

        http.answer(200, """{"type":"FeatureCollection","features":[
            {"type":"Feature","geometry":{"type":"Point","coordinates":[57.5,-20.16]},"properties":{"name":"Le Caudan Waterfront"}}]}""")
        assertEquals(listOf("Le Caudan Waterfront"), koltar.search.search("caudan", AppLanguage.FR, null).map { it.name })
    }

    @Test fun aliasesMatchWithoutAccentsOrCase() {
        val places = LocalPlaces.parse(aliases)
        assertEquals("sample-airport", LocalPlaces.match(places, "AÉROPORT", null).first().id)
        assertEquals("sample-jumbo-phoenix", LocalPlaces.match(places, "jumbo", null).single().id)
        assertEquals("sample-jumbo-phoenix", LocalPlaces.match(places, "mall", null).single().id)
        assertTrue(LocalPlaces.match(places, "   ", null).isEmpty())
        assertEquals("pont fer", LocalPlaces.normalise("  Pont-Fer  "))
    }

    @Test fun localMatchesSurviveWhenPhotonIsDown() = runTest {
        koltar.search.loadAliases(aliases)
        http.fail(IllegalStateException("offline"))
        assertEquals(listOf("Jumbo Phoenix"), koltar.search.search("jumbo", AppLanguage.EN, null).map { it.name })
        try {
            koltar.search.search("flacq", AppLanguage.EN, null)
            fail("expected a network error")
        } catch (e: KoltarException) {
            assertEquals(KoltarException.NETWORK, e.code)
        }
    }

    @Test fun blankTextAsksNothing() = runTest {
        assertTrue(koltar.search.search("  ", AppLanguage.EN, null).isEmpty())
        assertTrue(http.requests.isEmpty())
    }

    @Test fun resultsAreCappedAtEight() = runTest {
        val features = (1..12).joinToString(",") { i ->
            """{"type":"Feature","geometry":{"type":"Point","coordinates":[57.5,-20.$i]},"properties":{"name":"Place $i"}}"""
        }
        http.answer(200, """{"type":"FeatureCollection","features":[$features]}""")
        assertEquals(8, koltar.search.search("place", AppLanguage.EN, null).size)
    }

    @Test fun reverseReturnsTheFirstFeatureOrNull() = runTest {
        http.answer(200, photonAnswer)
        val place = koltar.search.reverse(GeoPoint(-20.16, 57.5), AppLanguage.EN)
        assertEquals("https://search.test.mu/reverse?lat=-20.16&lon=57.5&lang=en", http.requests.single().url)
        assertEquals("Caudan Waterfront", place!!.name)
        http.respond = { HttpResponse(200, """{"type":"FeatureCollection","features":[]}""") }
        assertNull(koltar.search.reverse(GeoPoint(-20.16, 57.5), AppLanguage.EN))
    }

    @Test fun badAliasFilesAreRefused() {
        assertThrows(IllegalArgumentException::class.java) { koltar.search.loadAliases("{}") }
        assertThrows(IllegalArgumentException::class.java) {
            LocalPlaces.parse("""[{"id":"x","names":{"en":"X","fr":"X"},"lat":-200,"lng":57}]""")
        }
    }

    @Test fun accentsAreEncodedInQueries() {
        assertEquals("Mah%C3%A9bourg+%26+co", Photon.formEncode("Mahébourg & co"))
    }
}
