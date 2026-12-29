package mu.koltar.shared

import kotlin.coroutines.cancellation.CancellationException
import mu.koltar.shared.api.ApiClient
import mu.koltar.shared.api.HttpTransport
import mu.koltar.shared.geo.Geo
import mu.koltar.shared.geo.GeoPoint
import mu.koltar.shared.i18n.AppLanguage
import mu.koltar.shared.search.LocalPlace
import mu.koltar.shared.search.LocalPlaces
import mu.koltar.shared.search.Photon
import mu.koltar.shared.search.Place

/**
 * Place search over Photon, limited to Mauritius and Rodrigues, merged with the bundled local
 * names. Call [loadAliases] once at start-up with the text of the app's bundled `aliases.json`.
 */
class SearchService internal constructor(searchUrl: String, transport: HttpTransport) {
    private val photon = ApiClient(searchUrl, transport)
    private var localPlaces: List<LocalPlace> = emptyList()

    /** Reads the bundled alias list; returns how many places it holds. */
    @Throws(IllegalArgumentException::class)
    fun loadAliases(jsonText: String): Int {
        localPlaces = LocalPlaces.parse(jsonText)
        return localPlaces.size
    }

    /**
     * Local names first, then Photon's results, at most [Photon.LIMIT] in all. A Photon result
     * with the same name as a local one close by is left out. When Photon cannot be reached the
     * local matches are still returned; with none, the error is thrown.
     */
    @Throws(KoltarException::class, CancellationException::class)
    suspend fun search(text: String, language: AppLanguage, near: GeoPoint?): List<Place> {
        if (text.isBlank()) return emptyList()
        val local = LocalPlaces.match(localPlaces, text, near).map { LocalPlaces.toPlace(it, language) }
        val remote = try {
            photon.decode(photon.get(Photon.queryPath(text, language, near)), Photon::parse)
        } catch (e: KoltarException) {
            if (local.isEmpty()) throw e
            emptyList()
        }
        val merged = local + remote.filterNot { r -> local.any { l -> samePlace(l, r) } }
        return merged.take(Photon.LIMIT)
    }

    /** The nearest named road or place, or null when Photon finds nothing. */
    @Throws(KoltarException::class, CancellationException::class)
    suspend fun reverse(position: GeoPoint, language: AppLanguage): Place? =
        photon.decode(photon.get(Photon.reversePath(position, language)), Photon::parse).firstOrNull()

    private fun samePlace(a: Place, b: Place): Boolean =
        LocalPlaces.normalise(a.name) == LocalPlaces.normalise(b.name) &&
            Geo.distance(a.position, b.position) <= SAME_PLACE_METRES

    private companion object {
        const val SAME_PLACE_METRES = 300.0
    }
}
