package mu.koltar.route

import com.stadiamaps.ferrostar.core.CustomRouteProvider
import com.stadiamaps.ferrostar.core.InvalidStatusCodeException
import com.stadiamaps.ferrostar.core.NoResponseBodyException
import com.stadiamaps.ferrostar.core.http.HttpClientProvider
import java.util.concurrent.atomic.AtomicReference
import uniffi.ferrostar.Route
import uniffi.ferrostar.RouteAdapter
import uniffi.ferrostar.UserLocation
import uniffi.ferrostar.Waypoint
import uniffi.ferrostar.WellKnownRouteProvider

/**
 * Valhalla routing through Ferrostar's request builder and response parser, with options that
 * can change between requests: each request (the preview and every reroute while driving) uses
 * the latest options, so newly reported closures are avoided without restarting navigation.
 */
class KoltarRouteProvider(
    private val endpointUrl: String,
    private val profile: String,
    private val http: HttpClientProvider,
    initialOptionsJson: String,
) : CustomRouteProvider {
    private val optionsJson = AtomicReference(initialOptionsJson)

    fun updateOptions(json: String) = optionsJson.set(json)

    override suspend fun getRoutes(userLocation: UserLocation, waypoints: List<Waypoint>): List<Route> {
        val provider = WellKnownRouteProvider.Valhalla(endpointUrl, profile, optionsJson.get())
        return RouteAdapter.fromWellKnownRouteProvider(provider).use { adapter ->
            val request = adapter.generateRequest(userLocation, waypoints)
            val response = http.call(request)
            // Valhalla answers 400 when no path exists between the points (codes 442 and 171).
            if (response.code == HTTP_BAD_REQUEST) return@use emptyList()
            if (!response.isSuccessful) throw InvalidStatusCodeException(response.code)
            val body = response.bodyBytes() ?: throw NoResponseBodyException()
            adapter.parseResponse(body)
        }
    }

    private companion object {
        const val HTTP_BAD_REQUEST = 400
    }
}
