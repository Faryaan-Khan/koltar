package mu.koltar.config

import java.net.URI

/** Checks on the service addresses that come from the build configuration. */
object Endpoints {
    /** False for an empty address or one on the reserved `.invalid` domain used as a default. */
    fun isConfigured(url: String): Boolean {
        if (url.isBlank()) return false
        val host = runCatching { URI(url.removePrefix("pmtiles://")).host }.getOrNull() ?: return false
        return !host.endsWith(".invalid")
    }

    /** MapLibre reads PMTiles archives through the `pmtiles://` scheme in front of the http(s) address. */
    fun pmtilesUrl(tilesUrl: String): String =
        if (tilesUrl.startsWith("pmtiles://")) tilesUrl else "pmtiles://$tilesUrl"

    /** Valhalla's route endpoint under the routing base address. */
    fun valhallaRouteUrl(routingUrl: String): String = routingUrl.trimEnd('/') + "/route"
}
