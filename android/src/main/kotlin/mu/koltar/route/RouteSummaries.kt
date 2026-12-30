package mu.koltar.route

import mu.koltar.model.LatLng
import mu.koltar.model.RouteChoice
import uniffi.ferrostar.Route

/** Turns a Ferrostar route into what the preview shows. */
object RouteSummaries {
    fun summarize(index: Int, route: Route): RouteChoice = RouteChoice(
        index = index,
        geometry = route.geometry.map { LatLng(it.lat, it.lng) },
        distanceMetres = route.distance,
        durationSeconds = route.steps.sumOf { it.duration },
        mainRoad = mainRoad(route),
    )

    /** The named road the route spends the longest distance on. */
    private fun mainRoad(route: Route): String? =
        route.steps
            .filter { !it.roadName.isNullOrBlank() }
            .groupBy { it.roadName!! }
            .maxByOrNull { (_, steps) -> steps.sumOf { it.distance } }
            ?.key
}
