package mu.koltar.search

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import mu.koltar.model.LatLng
import mu.koltar.model.PlaceItem

@OptIn(ExperimentalCoroutinesApi::class)
class SearchControllerTest {
    private val phoenix = PlaceItem("Jumbo Phoenix", "Supermarket, Phoenix", LatLng(-20.28, 57.50))
    private val recent = PlaceItem("Mahébourg", "Grand Port", LatLng(-20.408, 57.70))

    @Test
    fun `typing waits for a pause before searching, and shows progress at once`() = runTest {
        val calls = mutableListOf<String>()
        val controller = SearchController(
            scope = backgroundScope,
            search = { q, _ -> calls += q; listOf(phoenix) },
            recents = MutableStateFlow(emptyList()),
            near = { null },
        )
        controller.onQueryChange("Ph")
        controller.onQueryChange("Pho")
        controller.onQueryChange("Phoenix")
        assertIs<SearchState.Searching>(controller.state.value)
        advanceTimeBy(SearchController.DEFAULT_DEBOUNCE_MS - 1)
        runCurrent()
        assertEquals(emptyList(), calls)
        advanceTimeBy(2)
        runCurrent()
        assertEquals(listOf("Phoenix"), calls)
        assertEquals(SearchState.Results("Phoenix", listOf(phoenix)), controller.state.value)
    }

    @Test
    fun `results stay visible while the next query runs`() = runTest {
        val controller = SearchController(backgroundScope, { _, _ -> listOf(phoenix) }, MutableStateFlow(emptyList()), { null })
        controller.onQueryChange("Phoenix")
        advanceTimeBy(300)
        runCurrent()
        controller.onQueryChange("Phoenix m")
        assertEquals(SearchState.Searching("Phoenix m", listOf(phoenix)), controller.state.value)
    }

    @Test
    fun `empty field shows recent places and a single letter narrows them`() = runTest {
        val recents = MutableStateFlow(listOf(recent, phoenix))
        val controller = SearchController(backgroundScope, { _, _ -> error("not called") }, recents, { null })
        runCurrent()
        assertEquals(SearchState.Recents(listOf(recent, phoenix)), controller.state.value)
        controller.onQueryChange("J")
        assertEquals(SearchState.Recents(listOf(phoenix)), controller.state.value)
        controller.onQueryChange("")
        assertEquals(SearchState.Recents(listOf(recent, phoenix)), controller.state.value)
    }

    @Test
    fun `no match and service failure have their own states, and retry runs again`() = runTest {
        var fail = true
        val controller = SearchController(
            backgroundScope,
            { q, _ -> if (fail) throw IllegalStateException("down") else if (q == "zzz") emptyList() else listOf(phoenix) },
            MutableStateFlow(emptyList()),
            { null },
        )
        controller.onQueryChange("Phoenix")
        advanceTimeBy(300)
        runCurrent()
        assertEquals(SearchState.Unavailable("Phoenix"), controller.state.value)
        fail = false
        controller.retry()
        runCurrent()
        assertEquals(SearchState.Results("Phoenix", listOf(phoenix)), controller.state.value)
        controller.onQueryChange("zzz")
        advanceTimeBy(300)
        runCurrent()
        assertEquals(SearchState.NoResults("zzz"), controller.state.value)
    }

    @Test
    fun `search is biased to the current position`() = runTest {
        var seen: LatLng? = null
        val here = LatLng(-20.16, 57.50)
        val controller = SearchController(backgroundScope, { _, near -> seen = near; emptyList() }, MutableStateFlow(emptyList()), { here })
        controller.onQueryChange("Caudan")
        advanceTimeBy(300)
        runCurrent()
        assertEquals(here, seen)
    }
}
