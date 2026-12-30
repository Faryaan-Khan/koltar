package mu.koltar.shared.tiles

import kotlin.coroutines.cancellation.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import mu.koltar.shared.KoltarException
import mu.koltar.shared.api.HttpMethod
import mu.koltar.shared.api.HttpRequest
import mu.koltar.shared.api.HttpResponse
import mu.koltar.shared.api.HttpTransport

/**
 * Reads the tiles manifest of the current map release. Each weekly tiles release is tagged
 * `tiles-YYYY-MM-DD`, and the rolling release `tiles-current` is replaced with the newest one on
 * every publish. Each carries `manifest.json`, `mauritius.pmtiles` and `rodrigues.pmtiles`.
 *
 * [manifest] asks for [MapPacks.DEFAULT_MANIFEST_URL], the `tiles-current` manifest. When that
 * answers 404 (no rolling release yet), it looks through the recent releases on the GitHub API
 * for the newest dated `tiles-` release instead.
 */
class MapPacksService(private val transport: HttpTransport) {
    private val json = Json { ignoreUnknownKeys = true }

    /**
     * The newest manifest. Throws [KoltarException]: `network` or `timeout` with no answer,
     * `bad_response` when no tiles release or manifest can be read, `server` for a 5xx.
     */
    @Throws(KoltarException::class, CancellationException::class)
    suspend fun manifest(url: String = MapPacks.DEFAULT_MANIFEST_URL): MapPackManifest {
        val first = get(url)
        if (first.status in 200..299) return parse(first)
        if (first.status != 404 || url != MapPacks.DEFAULT_MANIFEST_URL) throw failure(first)
        val listing = get(MapPacks.RELEASES_API_URL, accept = "application/vnd.github+json")
        if (listing.status !in 200..299) throw failure(listing)
        val manifestUrl = newestTilesManifest(listing.body)
            ?: throw KoltarException(KoltarException.BAD_RESPONSE, "no tiles release", listing.status)
        val second = get(manifestUrl)
        if (second.status !in 200..299) throw failure(second)
        return parse(second)
    }

    /** The manifest address of the newest published dated `tiles-` release in a GitHub releases list. */
    internal fun newestTilesManifest(body: String): String? {
        val releases = try {
            json.parseToJsonElement(body) as? JsonArray
        } catch (e: IllegalArgumentException) {
            null
        } ?: return null
        return releases
            .mapNotNull { it as? JsonObject }
            .filter { r ->
                r.text("tag_name")?.startsWith(MapPacks.TILES_TAG_PREFIX) == true &&
                    r.text("tag_name") != MapPacks.CURRENT_TAG &&
                    r.flag("draft") != true && r.flag("prerelease") != true
            }
            .sortedByDescending { it.text("tag_name") }
            .firstNotNullOfOrNull { r ->
                (r["assets"] as? JsonArray)
                    ?.mapNotNull { it as? JsonObject }
                    ?.firstOrNull { it.text("name") == MapPacks.MANIFEST_FILE }
                    ?.text("browser_download_url")
                    ?.takeIf { MapPacks.isReleaseUrl(it) }
            }
    }

    private fun parse(response: HttpResponse): MapPackManifest =
        MapPackManifest.parse(response.body)
            ?: throw KoltarException(KoltarException.BAD_RESPONSE, "not a tiles manifest", response.status)

    private fun failure(response: HttpResponse): KoltarException = KoltarException(
        if (response.status >= 500) KoltarException.SERVER else KoltarException.BAD_RESPONSE,
        "HTTP ${response.status}",
        response.status,
    )

    private suspend fun get(url: String, accept: String = "application/json"): HttpResponse = try {
        transport.execute(HttpRequest(HttpMethod.GET, url, mapOf("Accept" to accept)))
    } catch (e: KoltarException) {
        throw e
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        throw KoltarException(KoltarException.NETWORK, e.message ?: e::class.simpleName, cause = e)
    }

    private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

    private fun JsonObject.flag(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull
}

/** Where map releases live, and which packs the phone should fetch. */
object MapPacks {
    /** The repository's release downloads; only packs from here are fetched. */
    const val RELEASES_DOWNLOAD_PREFIX = "https://github.com/Faryaan-Khan/koltar/releases/download/"

    /** The rolling `tiles-current` release's manifest. GitHub sends it after a redirect. */
    const val DEFAULT_MANIFEST_URL = "https://github.com/Faryaan-Khan/koltar/releases/download/tiles-current/manifest.json"

    /** Tag of the rolling release that always holds the newest packs. */
    const val CURRENT_TAG = "tiles-current"

    /** Recent releases, read only when the rolling release has no manifest. */
    const val RELEASES_API_URL = "https://api.github.com/repos/Faryaan-Khan/koltar/releases?per_page=30"

    const val TILES_TAG_PREFIX = "tiles-"
    const val MANIFEST_FILE = "manifest.json"

    /**
     * True for a file of one of this repository's releases, by its exact address prefix: a dated
     * `tiles-` release, `tiles-current` or any other tag.
     */
    fun isReleaseUrl(url: String): Boolean {
        if (!url.startsWith(RELEASES_DOWNLOAD_PREFIX)) return false
        val rest = url.removePrefix(RELEASES_DOWNLOAD_PREFIX)
        val parts = rest.split('/')
        return parts.size == 2 && parts.all { it.isNotEmpty() && it != "." && it != ".." } &&
            rest.none { it == '?' || it == '#' || it == '%' || it == '\\' }
    }

    /**
     * True when the phone should fetch [pack]: it has a real release address and the copy on
     * the phone, known by [installedSha256] (null when there is none), is not this one.
     */
    fun needsDownload(pack: MapPack, installedSha256: String?): Boolean =
        pack.isDownloadable && isReleaseUrl(pack.url) && installedSha256 != pack.sha256
}
