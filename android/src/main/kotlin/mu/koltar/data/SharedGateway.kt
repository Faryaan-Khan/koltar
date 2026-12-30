package mu.koltar.data

import mu.koltar.model.ClosureZone
import mu.koltar.model.Island
import mu.koltar.model.LatLng
import mu.koltar.model.PlaceItem
import mu.koltar.shared.DriverCredentials
import mu.koltar.shared.Koltar
import mu.koltar.shared.KoltarConfig
import mu.koltar.shared.ReportsService
import mu.koltar.shared.RouteOptions
import mu.koltar.shared.geo.GeoPoint
import mu.koltar.shared.geo.Region
import mu.koltar.shared.i18n.AppLanguage
import mu.koltar.shared.Costing
import mu.koltar.shared.tiles.MapPackManifest

/**
 * The one place the app touches the shared Kotlin module. Everything else in the app works with
 * its own small types (LatLng, PlaceItem), so a change in the shared API is fixed here only.
 */
class SharedGateway(apiUrl: String, routingUrl: String, searchUrl: String, credentials: DriverCredentials) {
    private val koltar = Koltar(KoltarConfig(apiUrl = apiUrl, routingUrl = routingUrl, searchUrl = searchUrl), credentials)

    /** Reports: sent through the offline queue, refined from the Undo bar. */
    val reports: ReportsService get() = koltar.reports

    /** The tiles manifest at [url], the current map release's by default (BuildConfig TILES_MANIFEST_URL). */
    suspend fun tilesManifest(url: String): MapPackManifest = koltar.mapPacks.manifest(url)

    /** Photon search limited to Mauritius and Rodrigues, merged with the bundled place names. */
    suspend fun search(text: String, languageTag: String, near: LatLng?): List<PlaceItem> =
        koltar.search.search(text, AppLanguage.fromLocaleTag(languageTag), near?.toGeoPoint())
            .map { PlaceItem(it.name, it.detail, LatLng(it.position.lat, it.position.lon)) }

    /** The place at [position], from Photon's reverse lookup, or null when there is none. */
    suspend fun reverse(position: LatLng, languageTag: String): PlaceItem? =
        koltar.search.reverse(position.toGeoPoint(), AppLanguage.fromLocaleTag(languageTag))
            ?.let { PlaceItem(it.name, it.detail, LatLng(it.position.lat, it.position.lon)) }

    /**
     * Reported closures and floods, for drawing on the map. Routes avoid them without the app's
     * help: the routing gateway adds every closure to each route request.
     */
    suspend fun closures(): List<ClosureZone> = koltar.closures.fetch().map { area ->
        ClosureZone(area.id, area.ring.map { LatLng(it.lat, it.lon) })
    }

    /** Extra Valhalla options (language, kilometres, alternates) as a JSON object. */
    fun routeOptionsJson(languageTag: String): String =
        RouteOptions.valhallaOptionsJson(AppLanguage.fromLocaleTag(languageTag), Costing.AUTO)

    /** Valhalla costing model for cars. */
    val carProfile: String get() = RouteOptions.costingName(Costing.AUTO)

    fun islandOf(p: LatLng): Island? = when (Region.of(p.toGeoPoint())) {
        Region.MAURITIUS -> Island.MAURITIUS
        Region.RODRIGUES -> Island.RODRIGUES
        null -> null
    }

    private fun LatLng.toGeoPoint() = GeoPoint(lat = lat, lon = lng)
}
