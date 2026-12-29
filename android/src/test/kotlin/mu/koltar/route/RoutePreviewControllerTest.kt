package mu.koltar.route

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import mu.koltar.model.Island
import mu.koltar.model.LatLng
import mu.koltar.model.PlaceItem
import mu.koltar.model.RouteChoice

@OptIn(ExperimentalCoroutinesApi::class)
class RoutePreviewControllerTest {
    private val portLouis = LatLng(-20.1609, 57.5012)
    private val mahebourg = PlaceItem("Mahébourg", "Grand Port", LatLng(-20.4081, 57.7000))
    private val portMathurin = PlaceItem("Port Mathurin", "Rodrigues", LatLng(-19.6833, 63.4167))

    private fun island(p: LatLng): Island? = when {
        p.lng in 57.28..57.82 -> Island.MAURITIUS
        p.lng in 63.30..63.52 -> Island.RODRIGUES
        else -> null
    }

    private fun summary(i: Int, minutes: Int) = RouteChoice(i, listOf(portLouis, mahebourg.position), 47_000.0, minutes * 60.0, "M1")

    @Test
    fun `Port Louis to Mahebourg gives the fastest route first with alternates`() = runTest {
        var optionsHadClosures = false
        val controller = RoutePreviewController<List<String>, Int>(
            scope = backgroundScope,
            islandOf = ::island,
            fetchClosures = { listOf("flood-1") },
            fetchRoutes = { _, _, closures -> optionsHadClosures = closures == listOf("flood-1"); listOf(48, 52, 55, 61) },
            summarize = ::summary,
        )
        controller.preview(portLouis, mahebourg)
        assertIs<RoutePreviewState.Loading>(controller.state.value)
        runCurrent()
        val ready = assertIs<RoutePreviewState.Ready>(controller.state.value)
        assertEquals(3, ready.routes.size)
        assertEquals(0, ready.selected)
        assertEquals(false, ready.closuresMissing)
        assertTrue(optionsHadClosures)
        assertEquals(48, controller.selectedRoute())

        controller.select(2)
        assertEquals(55, controller.selectedRoute())
        controller.select(7)
        assertEquals(2, (controller.state.value as RoutePreviewState.Ready).selected)
    }

    @Test
    fun `failed closure list still routes and flags the note`() = runTest {
        val controller = RoutePreviewController<List<String>, Int>(
            backgroundScope, ::island, { error("offline") }, { _, _, c -> assertNull(c); listOf(50) }, ::summary,
        )
        controller.preview(portLouis, mahebourg)
        runCurrent()
        assertEquals(true, assertIs<RoutePreviewState.Ready>(controller.state.value).closuresMissing)
    }

    @Test
    fun `Mauritius to Rodrigues has no road link and never calls the router`() = runTest {
        val controller = RoutePreviewController<List<String>, Int>(
            backgroundScope, ::island, { emptyList() }, { _, _, _ -> error("must not route") }, ::summary,
        )
        controller.preview(portLouis, portMathurin)
        assertEquals(RoutePreviewState.NoRoadLink(portMathurin), controller.state.value)
    }

    @Test
    fun `no fix, no route and router errors each have a state`() = runTest {
        var answer: () -> List<Int> = { emptyList() }
        val controller = RoutePreviewController<List<String>, Int>(
            backgroundScope, ::island, { emptyList() }, { _, _, _ -> answer() }, ::summary,
        )
        controller.preview(null, mahebourg)
        assertEquals(RoutePreviewState.NeedsLocation(mahebourg), controller.state.value)

        controller.preview(portLouis, mahebourg)
        runCurrent()
        assertEquals(RoutePreviewState.NotFound(mahebourg), controller.state.value)

        answer = { throw java.io.IOException("timeout") }
        controller.preview(portLouis, mahebourg)
        runCurrent()
        assertEquals(RoutePreviewState.Failed(mahebourg), controller.state.value)
        assertNull(controller.selectedRoute())

        controller.clear()
        assertEquals(RoutePreviewState.Idle, controller.state.value)
    }
}
