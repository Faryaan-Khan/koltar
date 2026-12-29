package mu.koltar

import android.location.Location
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.stadiamaps.ferrostar.core.location.toUserLocation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import mu.koltar.model.LatLng
import mu.koltar.model.PlaceItem
import mu.koltar.route.RoutePreviewController
import mu.koltar.route.RoutePreviewState
import mu.koltar.route.RouteSummaries
import mu.koltar.search.SearchController
import uniffi.ferrostar.GeographicCoordinate
import uniffi.ferrostar.UserLocation
import uniffi.ferrostar.Waypoint
import uniffi.ferrostar.WaypointKind

/** The four places the driver can be in the app, in the order they move through them. */
enum class Screen { HOME, SEARCH, PREVIEW, NAVIGATING }

/** Where the driver is, as shown by the puck. */
data class Fix(val position: LatLng, val bearing: Float?)

@OptIn(ExperimentalCoroutinesApi::class)
class MainViewModel(private val graph: AppGraph) : ViewModel() {
    private val _screen = MutableStateFlow(Screen.HOME)
    val screen: StateFlow<Screen> = _screen.asStateFlow()

    private val _fix = MutableStateFlow<Fix?>(null)
    val fix: StateFlow<Fix?> = _fix.asStateFlow()

    private val locationGranted = MutableStateFlow(false)
    private var lastUserLocation: UserLocation? = null

    /** BCP 47 tag of the language the app is shown in; set by the activity. */
    @Volatile
    var languageTag: String = "en"
        private set

    val recentPlaces = graph.recentPlaces.places

    val search = SearchController(
        scope = viewModelScope,
        search = { text, near -> graph.gateway.search(text, languageTag, near) },
        recents = graph.recentPlaces.places,
        near = { _fix.value?.position },
    )

    val preview = RoutePreviewController(
        scope = viewModelScope,
        islandOf = graph.gateway::islandOf,
        fetchClosures = graph.gateway::closures,
        fetchRoutes = { origin, destination, closures ->
            graph.routeProvider.updateOptions(graph.gateway.routeOptionsJson(languageTag, closures.orEmpty()))
            withContext(Dispatchers.IO) {
                graph.ferrostarCore.getRoutes(
                    lastUserLocation ?: syntheticLocation(origin),
                    listOf(Waypoint(coordinate = GeographicCoordinate(destination.lat, destination.lng), kind = WaypointKind.BREAK)),
                )
            }
        },
        summarize = RouteSummaries::summarize,
    )

    init {
        viewModelScope.launch {
            locationGranted
                .flatMapLatest { granted ->
                    if (granted) graph.locationProvider.locationUpdates(LOCATION_INTERVAL_MS) else emptyFlow()
                }
                .collect(::onLocation)
        }
    }

    fun setLanguage(tag: String) {
        languageTag = tag
        graph.voice.setLanguage(tag)
    }

    fun onLocationPermission(granted: Boolean) {
        locationGranted.value = granted
        if (granted) graph.voice.start()
    }

    fun openSearch() {
        _screen.value = Screen.SEARCH
    }

    fun closeSearch() {
        search.clear()
        _screen.value = Screen.HOME
    }

    fun choose(place: PlaceItem) {
        graph.recentPlaces.add(place)
        _screen.value = Screen.PREVIEW
        preview.preview(_fix.value?.position, place)
    }

    fun removeRecent(place: PlaceItem) = graph.recentPlaces.remove(place)

    fun retryPreview() {
        val destination = when (val s = preview.state.value) {
            is RoutePreviewState.Failed -> s.destination
            is RoutePreviewState.NeedsLocation -> s.destination
            else -> return
        }
        preview.preview(_fix.value?.position, destination)
    }

    fun selectRoute(index: Int) = preview.select(index)

    fun closePreview() {
        preview.clear()
        search.clear()
        _screen.value = Screen.HOME
    }

    fun startNavigation() {
        val route = preview.selectedRoute() ?: return
        graph.voice.setLanguage(languageTag)
        graph.ferrostarCore.startNavigation(route)
        _screen.value = Screen.NAVIGATING
    }

    fun stopNavigation() {
        graph.ferrostarCore.stopNavigation()
        preview.clear()
        search.clear()
        _screen.value = Screen.HOME
    }

    val ferrostarCore get() = graph.ferrostarCore

    private fun onLocation(location: Location) {
        lastUserLocation = location.toUserLocation()
        _fix.value = Fix(LatLng(location.latitude, location.longitude), if (location.hasBearing()) location.bearing else null)
        // A preview that was waiting for the first fix can go ahead now.
        val waiting = preview.state.value as? RoutePreviewState.NeedsLocation
        if (waiting != null && _screen.value == Screen.PREVIEW) {
            preview.preview(LatLng(location.latitude, location.longitude), waiting.destination)
        }
    }

    private fun syntheticLocation(origin: LatLng) = UserLocation(
        coordinates = GeographicCoordinate(origin.lat, origin.lng),
        horizontalAccuracy = 0.0,
        courseOverGround = null,
        timestamp = java.time.Instant.now(),
        speed = null,
    )

    class Factory(private val graph: AppGraph) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T = MainViewModel(graph) as T
    }

    private companion object {
        const val LOCATION_INTERVAL_MS = 1000L
    }
}
