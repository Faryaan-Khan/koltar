package mu.koltar.data

import mu.koltar.model.Island
import mu.koltar.model.LatLng
import mu.koltar.model.PlaceItem
import mu.koltar.shared.ClosureArea
import mu.koltar.shared.Koltar
import mu.koltar.shared.KoltarConfig
import mu.koltar.shared.RouteOptions
import mu.koltar.shared.geo.GeoPoint
import mu.koltar.shared.geo.Region
import mu.koltar.shared.i18n.AppLanguage
import mu.koltar.shared.routing.Costing

/**
 * The one place the app touches the shared Kotlin module. Everything else in the app works with
 * its own small types (LatLng, PlaceItem), so a change in the shared API is fixed here only.
 */
class SharedGateway(apiUrl: String, routingUrl: String, searchUrl: String) {
    private val koltar = Koltar(KoltarConfig(apiUrl = apiUrl, routingUrl = routingUrl, searchUrl = searchUrl))

    /** Photon search limited to Mauritius and Rodrigues, merged with the bundled place names. */
    suspend fun search(text: String, languageTag: String, near: LatLng?): List<PlaceItem> =
        koltar.search.search(text, AppLanguage.fromLocaleTag(languageTag), near?.toGeoPoint())
            .map { PlaceItem(it.name, it.detail, LatLng(it.position.lat, it.position.lon)) }

    /** Reported closures and floods, as polygons for Valhalla to avoid. */
    suspend fun closures(): List<ClosureArea> = koltar.closures.fetch()

    /** Extra Valhalla options (language, kilometres, alternates, closures) as a JSON object. */
    fun routeOptionsJson(languageTag: String, closures: List<ClosureArea>): String =
        RouteOptions.valhallaOptionsJson(AppLanguage.fromLocaleTag(languageTag), Costing.AUTO, closures)

    /** Valhalla costing model for cars. */
    val carProfile: String get() = RouteOptions.costingName(Costing.AUTO)

    fun islandOf(p: LatLng): Island? = when (Region.of(p.toGeoPoint())) {
        Region.MAURITIUS -> Island.MAURITIUS
        Region.RODRIGUES -> Island.RODRIGUES
        null -> null
    }

    private fun LatLng.toGeoPoint() = GeoPoint(lat = lat, lon = lng)
}
