package mu.koltar.config

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class EndpointsTest {
    @Test
    fun `placeholder addresses are not configured`() {
        assertFalse(Endpoints.isConfigured(""))
        assertFalse(Endpoints.isConfigured("https://routing.koltar.invalid"))
        assertTrue(Endpoints.isConfigured("https://routing.example.mu"))
    }

    @Test
    fun `addresses are completed for MapLibre and Valhalla`() {
        assertEquals("pmtiles://https://t.example.mu/mu.pmtiles", Endpoints.pmtilesUrl("https://t.example.mu/mu.pmtiles"))
        assertEquals("pmtiles://https://t.example.mu/mu.pmtiles", Endpoints.pmtilesUrl("pmtiles://https://t.example.mu/mu.pmtiles"))
        assertEquals("https://routing.example.mu/route", Endpoints.valhallaRouteUrl("https://routing.example.mu/"))
    }
}
