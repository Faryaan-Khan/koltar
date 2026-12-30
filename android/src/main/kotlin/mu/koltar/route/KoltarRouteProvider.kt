package mu.koltar.route

import com.stadiamaps.ferrostar.core.CustomRouteProvider
import com.stadiamaps.ferrostar.core.FerrostarCoreException
import com.stadiamaps.ferrostar.core.NoResponseBodyException
import com.stadiamaps.ferrostar.core.http.HttpClientProvider
import java.util.concurrent.atomic.AtomicReference
import mu.koltar.shared.RouteError
import mu.koltar.shared.routing.StepRoads
import uniffi.ferrostar.Route
import uniffi.ferrostar.RouteAdapter
import uniffi.ferrostar.UserLocation
import uniffi.ferrostar.Waypoint
import uniffi.ferrostar.WellKnownRouteProvider

/**
 * The routing gateway did not give a route. [error] is read from the answer's body, which the
 * gateway passes through from Valhalla with a `reason` when it knows one.
 */
class RouteRefusedException(val statusCode: Int, val error: RouteError) :
    FerrostarCoreException("Route request failed with status code $statusCode")

/**
 * Valhalla routing through Ferrostar's request builder and response parser, with options that
 * can change between requests: each request (the preview and every reroute while driving) uses
 * the latest options, such as the language of the instructions.
 *
 * Ferrostar's own route adapter drops the body of a failed answer, so this provider makes the
 * call itself and keeps the body to tell the driver why there is no route. It also reads each
 * step's road number from the answer, so a road known only by number (M1) is named by it.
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
            if (!response.isSuccessful) {
                val body = runCatching { response.bodyBytes()?.decodeToString() }.getOrNull().orEmpty()
                throw RouteRefusedException(response.code, RouteError.parse(body) ?: RouteError.Other(null))
            }
            val body = response.bodyBytes() ?: throw NoResponseBodyException()
            withRoadNumbers(adapter.parseResponse(body), StepRoads.fromOsrm(body.decodeToString()))
        }
    }

    companion object {
        /**
         * Gives each step with no road name the road from [roads] (StepRoads.fromOsrm of the
         * same answer). A route whose step count differs from the answer's is left as it is.
         */
        fun withRoadNumbers(routes: List<Route>, roads: List<List<String>>): List<Route> =
            routes.mapIndexed { i, route ->
                val names = roads.getOrNull(i)
                if (names == null || names.size != route.steps.size) {
                    route
                } else {
                    route.copy(
                        steps = route.steps.mapIndexed { j, step ->
                            if (step.roadName.isNullOrBlank() && names[j].isNotEmpty()) step.copy(roadName = names[j]) else step
                        },
                    )
                }
            }
    }
}
