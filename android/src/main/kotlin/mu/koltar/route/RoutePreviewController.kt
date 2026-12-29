package mu.koltar.route

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import mu.koltar.model.Island
import mu.koltar.model.LatLng
import mu.koltar.model.PlaceItem
import mu.koltar.model.RouteChoice

/** What the route preview sheet shows. */
sealed interface RoutePreviewState {
    data object Idle : RoutePreviewState

    data class Loading(val destination: PlaceItem) : RoutePreviewState

    /**
     * Routes are ready; [selected] is the index in [routes] the driver picked (0 = fastest).
     * [closuresMissing] is true when the closure list could not be loaded, so the route was
     * computed without avoiding reported closures.
     */
    data class Ready(
        val destination: PlaceItem,
        val routes: List<RouteChoice>,
        val selected: Int,
        val closuresMissing: Boolean,
    ) : RoutePreviewState {
        val selectedRoute: RouteChoice get() = routes[selected]
    }

    /** No fix yet, so there is no start point. */
    data class NeedsLocation(val destination: PlaceItem) : RoutePreviewState

    /** Start and destination are on different islands (Mauritius and Rodrigues). */
    data class NoRoadLink(val destination: PlaceItem) : RoutePreviewState

    data class NotFound(val destination: PlaceItem) : RoutePreviewState

    data class Failed(val destination: PlaceItem) : RoutePreviewState
}

/**
 * Loads routes for the preview: closures first (a failure there only adds a note), then the
 * main route and up to [maxRoutes] - 1 alternates.
 *
 * [C] is the closure list and [R] the routing library's route, both opaque here so the rules
 * can be tested without the map and navigation libraries.
 */
class RoutePreviewController<C, R>(
    private val scope: CoroutineScope,
    private val islandOf: (LatLng) -> Island?,
    private val fetchClosures: suspend () -> C,
    private val fetchRoutes: suspend (origin: LatLng, destination: LatLng, closures: C?) -> List<R>,
    private val summarize: (index: Int, route: R) -> RouteChoice,
    private val maxRoutes: Int = 3,
) {
    private val _state = MutableStateFlow<RoutePreviewState>(RoutePreviewState.Idle)
    val state: StateFlow<RoutePreviewState> = _state.asStateFlow()

    private var routes: List<R> = emptyList()
    private var job: Job? = null

    fun preview(origin: LatLng?, destination: PlaceItem) {
        job?.cancel()
        routes = emptyList()
        if (origin == null) {
            _state.value = RoutePreviewState.NeedsLocation(destination)
            return
        }
        val from = islandOf(origin)
        val to = islandOf(destination.position)
        if (from != null && to != null && from != to) {
            _state.value = RoutePreviewState.NoRoadLink(destination)
            return
        }
        _state.value = RoutePreviewState.Loading(destination)
        job = scope.launch { load(origin, destination) }
    }

    fun select(index: Int) {
        val current = _state.value as? RoutePreviewState.Ready ?: return
        if (index !in current.routes.indices) return
        _state.value = current.copy(selected = index)
    }

    fun clear() {
        job?.cancel()
        routes = emptyList()
        _state.value = RoutePreviewState.Idle
    }

    /** The routing library's route behind the selected choice, for starting navigation. */
    fun selectedRoute(): R? {
        val current = _state.value as? RoutePreviewState.Ready ?: return null
        return routes.getOrNull(current.selectedRoute.index)
    }

    private suspend fun load(origin: LatLng, destination: PlaceItem) {
        val closures: C? = try {
            fetchClosures()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
        val found = try {
            fetchRoutes(origin, destination.position, closures)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _state.value = RoutePreviewState.Failed(destination)
            return
        }.take(maxRoutes)
        if (found.isEmpty()) {
            _state.value = RoutePreviewState.NotFound(destination)
            return
        }
        routes = found
        _state.value = RoutePreviewState.Ready(
            destination = destination,
            routes = found.mapIndexed { i, r -> summarize(i, r) },
            selected = 0,
            closuresMissing = closures == null,
        )
    }
}
