package mu.koltar.data

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import mu.koltar.model.LatLng
import mu.koltar.model.PlaceItem

class RecentPlacesTest {
    private val caudan = PlaceItem("Caudan Waterfront", "Port Louis", LatLng(-20.1612, 57.4977))
    private val mahebourg = PlaceItem("Mahébourg", "Grand Port", LatLng(-20.4081, 57.7000))
    private val jumbo = PlaceItem("Jumbo Phoenix", "Phoenix", LatLng(-20.2800, 57.5000))

    @Test
    fun `newest place goes first and a repeat moves to the top`() {
        var list = emptyList<PlaceItem>()
        list = RecentPlacesRules.add(list, caudan)
        list = RecentPlacesRules.add(list, mahebourg)
        list = RecentPlacesRules.add(list, caudan.copy(name = "caudan waterfront", position = LatLng(-20.1614, 57.4979)))
        assertEquals(listOf("caudan waterfront", "Mahébourg"), list.map { it.name })
    }

    @Test
    fun `list keeps at most the limit`() {
        var list = emptyList<PlaceItem>()
        repeat(12) { i -> list = RecentPlacesRules.add(list, PlaceItem("Place $i", "", LatLng(-20.0 - i * 0.01, 57.5))) }
        assertEquals(RecentPlacesRules.DEFAULT_LIMIT, list.size)
        assertEquals("Place 11", list.first().name)
    }

    @Test
    fun `codec round trip keeps names, details and positions`() {
        val list = listOf(mahebourg, jumbo)
        assertEquals(list, RecentPlacesCodec.decode(RecentPlacesCodec.encode(list)))
    }

    @Test
    fun `codec skips broken entries and survives bad text`() {
        assertTrue(RecentPlacesCodec.decode(null).isEmpty())
        assertTrue(RecentPlacesCodec.decode("not json").isEmpty())
        val text = """[{"name":"Flic en Flac","lat":-20.27,"lng":57.37},{"name":"","lat":1,"lng":1},{"name":"x","lat":200,"lng":0}]"""
        assertEquals(listOf(PlaceItem("Flic en Flac", "", LatLng(-20.27, 57.37))), RecentPlacesCodec.decode(text))
    }

    @Test
    fun `store is written on every change`() {
        val store = object : RecentPlacesStore {
            var value: String? = null
            override fun read() = value
            override fun write(value: String) { this.value = value }
        }
        val recents = RecentPlaces(store)
        recents.add(caudan)
        recents.add(jumbo)
        recents.remove(caudan)
        assertEquals(listOf(jumbo), RecentPlacesCodec.decode(store.value))
        recents.clear()
        assertEquals(emptyList(), RecentPlaces(store).places.value)
    }
}
