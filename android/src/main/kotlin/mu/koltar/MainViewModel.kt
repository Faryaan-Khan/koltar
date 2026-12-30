package mu.koltar

import android.location.Location
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.stadiamaps.ferrostar.core.location.toUserLocation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import mu.koltar.data.AppPreferences
import mu.koltar.data.PlaceRole
import mu.koltar.model.ClosureZone
import mu.koltar.model.LatLng
import mu.koltar.model.PlaceItem
import mu.koltar.report.ClosurePlaceFinder
import mu.koltar.report.ClosureTowards
import mu.koltar.report.ReportController
import mu.koltar.report.ReportFix
import mu.koltar.report.TowardsPlace
import mu.koltar.report.SheetReport
import mu.koltar.route.RoutePreviewController
import mu.koltar.route.RoutePreviewState
import mu.koltar.route.RouteRefusedException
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

    /** Settings the driver changes in the app. */
    val preferences: StateFlow<AppPreferences> = graph.appSettings.settings

    /** Home and Work. */
    val savedPlaces: StateFlow<Map<PlaceRole, PlaceItem?>> = graph.savedPlaces.places

    private val _picking = MutableStateFlow<PlaceRole?>(null)

    /** Set while search is open to choose Home or Work rather than to drive somewhere. */
    val picking: StateFlow<PlaceRole?> = _picking.asStateFlow()

    private val _shortcutMinutes = MutableStateFlow<Map<PlaceRole, Int>>(emptyMap())

    /** Drive time in minutes to Home and Work, when a route could be found. */
    val shortcutMinutes: StateFlow<Map<PlaceRole, Int>> = _shortcutMinutes.asStateFlow()
    private var shortcutsJob: Job? = null
    private var shortcutsCheckedAt: Long = 0L

    /** Names the places ahead of and behind the driver for a closure's "Towards" capsules. */
    private val closurePlaces = ClosurePlaceFinder(nameAt = { point ->
        graph.gateway.reverse(point, languageTag)?.let { TowardsPlace(ClosureTowards.placeName(it.name, it.detail), it.position) }
    })

    /** Reports: sent on the first tap, refined or taken back on the Undo bar. */
    val reports = ReportController(
        scope = viewModelScope,
        sink = graph.reportSink,
        clock = System::currentTimeMillis,
        towardsChoices = { fix -> closurePlaces.choices(fix, currentRouteLine()) },
    )

    private val _destinationName = MutableStateFlow<String?>(null)

    /** Where the current drive goes, for Drive details. */
    val destinationName: StateFlow<String?> = _destinationName.asStateFlow()

    val search = SearchController(
        scope = viewModelScope,
        search = { text, near -> graph.gateway.search(text, languageTag, near) },
        recents = graph.recentPlaces.places,
        near = { _fix.value?.position },
    )

    val preview = RoutePreviewController(
        scope = viewModelScope,
        islandOf = graph.gateway::islandOf,
        fetchRoutes = { origin, destination ->
            graph.routeProvider.updateOptions(graph.gateway.routeOptionsJson(languageTag))
            withContext(Dispatchers.IO) {
                graph.ferrostarCore.getRoutes(
                    lastUserLocation ?: syntheticLocation(origin),
                    listOf(Waypoint(coordinate = GeographicCoordinate(destination.lat, destination.lng), kind = WaypointKind.BREAK)),
                )
            }
        },
        summarize = RouteSummaries::summarize,
        routeErrorOf = { (it as? RouteRefusedException)?.error },
    )

    private val _closures = MutableStateFlow<List<ClosureZone>>(emptyList())

    /** Reported closures and floods, drawn on the map. Empty when they could not be loaded. */
    val closures: StateFlow<List<ClosureZone>> = _closures.asStateFlow()
    private var closuresJob: Job? = null

    init {
        refreshClosures()
        // Reports made with no signal go out as soon as they can.
        graph.reportSink.start(viewModelScope)
        // The newest map release; on Wi-Fi its packs are kept on the phone for offline use.
        viewModelScope.launch {
            try {
                graph.mapPacks.update()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // No manifest now: the map keeps the packs it knows and tries again next start.
            }
        }
        viewModelScope.launch {
            locationGranted
                .flatMapLatest { granted ->
                    if (granted) graph.locationProvider.locationUpdates(LOCATION_INTERVAL_MS) else emptyFlow()
                }
                .collect(::onLocation)
        }
    }

    /** Reloads the closures drawn on the map; routes avoid them at the routing gateway either way. */
    fun refreshClosures() {
        closuresJob?.cancel()
        closuresJob = viewModelScope.launch {
            _closures.value = try {
                graph.gateway.closures()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                emptyList()
            }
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
        _picking.value = null
        _screen.value = Screen.HOME
    }

    /** Opens search to choose the place for Home or Work. */
    fun pickPlaceFor(role: PlaceRole) {
        _picking.value = role
        _screen.value = Screen.SEARCH
    }

    fun choose(place: PlaceItem) {
        val role = _picking.value
        if (role != null) {
            graph.savedPlaces.set(role, place)
            _picking.value = null
            search.clear()
            _screen.value = Screen.HOME
            refreshShortcutTimes(force = true)
            return
        }
        graph.recentPlaces.add(place)
        _screen.value = Screen.PREVIEW
        preview.preview(_fix.value?.position, place)
        refreshClosures()
    }

    fun updatePreferences(change: (AppPreferences) -> AppPreferences) {
        graph.appSettings.update(change)
        applyVoice()
    }

    /**
     * Sends a report from where the phone is now, on the first tap. Returns false when there is
     * no recent fix, because a report needs the driver's position.
     */
    fun report(kind: SheetReport, road: String?): Boolean {
        val location = lastUserLocation ?: return false
        val ageMs = java.time.Duration.between(location.timestamp, java.time.Instant.now()).toMillis()
        val fix = ReportFix(
            position = LatLng(location.coordinates.lat, location.coordinates.lng),
            headingDegrees = location.courseOverGround?.degrees?.toInt()?.toFloat(),
            accuracyMetres = location.horizontalAccuracy,
            ageMs = ageMs,
        )
        reports.report(kind, fix, road)
        return true
    }

    /** The line of the route being previewed or driven, for naming the places along it. */
    private fun currentRouteLine(): List<LatLng>? =
        (preview.state.value as? RoutePreviewState.Ready)?.selectedRoute?.geometry

    /** Drive times to Home and Work, at most every 5 minutes unless a place just changed. */
    fun refreshShortcutTimes(force: Boolean = false) {
        val origin = lastUserLocation ?: return
        val now = System.currentTimeMillis()
        if (!force && now - shortcutsCheckedAt < SHORTCUT_REFRESH_MS) return
        if (_screen.value == Screen.NAVIGATING) return
        shortcutsCheckedAt = now
        shortcutsJob?.cancel()
        shortcutsJob = viewModelScope.launch {
            val times = mutableMapOf<PlaceRole, Int>()
            for ((role, place) in graph.savedPlaces.places.value) {
                if (place == null) continue
                try {
                    graph.routeProvider.updateOptions(graph.gateway.routeOptionsJson(languageTag))
                    val routes = withContext(Dispatchers.IO) {
                        graph.ferrostarCore.getRoutes(
                            origin,
                            listOf(Waypoint(coordinate = GeographicCoordinate(place.position.lat, place.position.lng), kind = WaypointKind.BREAK)),
                        )
                    }
                    routes.firstOrNull()?.let { route ->
                        times[role] = ((route.steps.sumOf { it.duration } + 30) / 60).toInt().coerceAtLeast(1)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // No time is shown when the route cannot be found; the shortcut still works.
                }
            }
            _shortcutMinutes.value = times
        }
    }

    private fun applyVoice() {
        val mute = !graph.appSettings.settings.value.voice.speaksTurns
        graph.ferrostarCore.spokenInstructionObserver?.setMuted(mute)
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
        _destinationName.value = (preview.state.value as? RoutePreviewState.Ready)?.destination?.name
        graph.voice.setLanguage(languageTag)
        graph.ferrostarCore.startNavigation(route)
        applyVoice()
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
        val first = lastUserLocation == null
        lastUserLocation = location.toUserLocation()
        if (first) refreshShortcutTimes(force = true) else refreshShortcutTimes()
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
        const val SHORTCUT_REFRESH_MS = 5 * 60_000L
    }
}
