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
import mu.koltar.shared.RouteError

/** What the route preview sheet shows. */
sealed interface RoutePreviewState {
    data object Idle : RoutePreviewState

    data class Loading(val destination: PlaceItem) : RoutePreviewState

    /** Routes are ready; [selected] is the index in [routes] the driver picked (0 = fastest). */
    data class Ready(
        val destination: PlaceItem,
        val routes: List<RouteChoice>,
        val selected: Int,
    ) : RoutePreviewState {
        val selectedRoute: RouteChoice get() = routes[selected]
    }

    /** No fix yet, so there is no start point. */
    data class NeedsLocation(val destination: PlaceItem) : RoutePreviewState

    /** Start and destination are on different islands (Mauritius and Rodrigues). */
    data class NoRoadLink(val destination: PlaceItem) : RoutePreviewState

    data class NotFound(val destination: PlaceItem) : RoutePreviewState

    /**
     * The routing gateway said why there is no route (every way crosses a closure, or a point is
     * outside Mauritius and Rodrigues). [messageKey] is the shared string key to show.
     */
    data class Refused(val destination: PlaceItem, val messageKey: String) : RoutePreviewState

    /** The request failed (no connection, timeout, server error); the driver can try again. */
    data class Failed(val destination: PlaceItem) : RoutePreviewState
}

/**
 * Loads the main route and up to [maxRoutes] - 1 alternates for the preview. Reported closures
 * are avoided by the routing gateway, so the app does not send them.
 *
 * [R] is the routing library's route, opaque here so the rules can be tested without the map
 * and navigation libraries. [routeErrorOf] reads the gateway's reason out of a failed request,
 * or returns null when the request never got an answer.
 */
class RoutePreviewController<R>(
    private val scope: CoroutineScope,
    private val islandOf: (LatLng) -> Island?,
    private val fetchRoutes: suspend (origin: LatLng, destination: LatLng) -> List<R>,
    private val summarize: (index: Int, route: R) -> RouteChoice,
    private val maxRoutes: Int = 3,
    private val routeErrorOf: (Exception) -> RouteError? = { null },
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
        val found = try {
            fetchRoutes(origin, destination.position)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _state.value = failureState(destination, routeErrorOf(e))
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
        )
    }

    private fun failureState(destination: PlaceItem, error: RouteError?): RoutePreviewState = when (error) {
        null -> RoutePreviewState.Failed(destination)
        RouteError.DifferentIslands -> RoutePreviewState.NoRoadLink(destination)
        is RouteError.BlockedByClosure -> RoutePreviewState.Refused(destination, error.stringKey)
        RouteError.OutsideCoverage -> RoutePreviewState.Refused(destination, RouteError.OutsideCoverage.stringKey)
        // Valhalla's own "no path" answers, when the gateway adds no reason.
        is RouteError.Other -> if (error.errorCode?.let { it in NO_PATH_CODES } == true) {
            RoutePreviewState.NotFound(destination)
        } else {
            RoutePreviewState.Failed(destination)
        }
    }

    private companion object {
        /** 442: no path between the points; 171: no road near a point. */
        val NO_PATH_CODES = setOf(442, 171)
    }
}
