package mu.koltar.map

import android.content.Context
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mu.koltar.BuildConfig
import mu.koltar.config.Endpoints
import mu.koltar.shared.i18n.AppLanguage

/** Where the map's tile packs and glyphs come from. */
data class MapSources(
    /** Absolute path of a downloaded pack (`mu`, `rod`), or null when it is not on the phone. */
    val localPack: (id: String) -> String?,
    /** Address of the folder that holds `<id>.pmtiles` on the tile server (BuildConfig TILES_URL). */
    val tilesBaseUrl: String,
    /** Routing gateway root (BuildConfig ROUTING_URL); it serves the glyphs under `/fonts`. */
    val routingUrl: String,
)

/**
 * Fills in the day and night styles from the Routing team (bundled as assets under `map/`) for
 * this phone: where each tile pack is read from, where glyphs come from, and the label language.
 *
 * The styles name their vector sources `mu` (Mauritius) and `rod` (Rodrigues) with the URL
 * `pmtiles://asset://map/<id>.pmtiles`. A downloaded pack is read from
 * `<filesDir>/maps/<id>.pmtiles`; otherwise the pack streams from the tile server.
 *
 * Label language: the style's metadata lists the label layers in `mu:label-layers` and the
 * `text-field` expression for each language in `mu:text-field`. maplibre-compose gives no access
 * to the layers of the base style at runtime, so the expression is written into the style JSON
 * before it is loaded, and the style is loaded again when the app language changes (the camera
 * stays where it is).
 */
object MapStyle {
    const val DAY_ASSET = "map/day.json"
    const val NIGHT_ASSET = "map/night.json"

    /** Folder under the app's files directory that holds downloaded packs. */
    const val PACKS_DIR = "maps"

    const val META_LABEL_LAYERS = "mu:label-layers"
    const val META_TEXT_FIELD = "mu:text-field"
    const val META_LABEL_LANGUAGE = "mu:label-language"

    private const val BUNDLED_PACK_PREFIX = "pmtiles://asset://"

    private val json = Json { ignoreUnknownKeys = true }

    fun prepare(styleJson: String, sources: MapSources, language: AppLanguage): String {
        val style = json.parseToJsonElement(styleJson).jsonObject
        val metadata = style["metadata"] as? JsonObject
        val labelLayers = (metadata?.get(META_LABEL_LAYERS) as? JsonArray)
            ?.mapNotNull { it.jsonPrimitive.contentOrNull }
            ?.toSet()
            .orEmpty()
        val textField = (metadata?.get(META_TEXT_FIELD) as? JsonObject)?.get(language.tag)

        val updated = style.toMutableMap()
        (style["sources"] as? JsonObject)?.let { updated["sources"] = rewriteSources(it, sources) }
        updated["glyphs"] = JsonPrimitive(glyphsUrl(sources.routingUrl))
        if (metadata != null && textField != null && labelLayers.isNotEmpty()) {
            (style["layers"] as? JsonArray)?.let { updated["layers"] = setTextField(it, labelLayers, textField) }
            updated["metadata"] = JsonObject(metadata + (META_LABEL_LANGUAGE to JsonPrimitive(language.tag)))
        }
        return JsonObject(updated).toString()
    }

    /** `pmtiles://file://` for a downloaded pack, else `pmtiles://` and the tile server address. */
    fun packUrl(id: String, sources: MapSources): String {
        val local = sources.localPack(id)
        return if (local != null) {
            "pmtiles://file://$local"
        } else {
            Endpoints.pmtilesUrl(sources.tilesBaseUrl.trimEnd('/') + "/$id.pmtiles")
        }
    }

    /** The routing gateway serves glyph ranges for the style's fonts. */
    fun glyphsUrl(routingUrl: String): String = routingUrl.trimEnd('/') + "/fonts/{fontstack}/{range}.pbf"

    private fun rewriteSources(all: JsonObject, sources: MapSources): JsonObject = JsonObject(
        all.mapValues { (id, element) ->
            val source = element as? JsonObject ?: return@mapValues element
            val url = (source["url"] as? JsonPrimitive)?.contentOrNull
            if (url != null && url.startsWith(BUNDLED_PACK_PREFIX)) {
                JsonObject(source + ("url" to JsonPrimitive(packUrl(id, sources))))
            } else {
                source
            }
        },
    )

    /**
     * Ids of the style's label layers (its `mu:label-layers` metadata, else every symbol layer),
     * for the busy-map check under glass controls.
     */
    fun labelLayerIds(styleJson: String): Set<String> {
        val style = runCatching { json.parseToJsonElement(styleJson).jsonObject }.getOrNull() ?: return emptySet()
        val listed = ((style["metadata"] as? JsonObject)?.get(META_LABEL_LAYERS) as? JsonArray)
            ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
        if (!listed.isNullOrEmpty()) return listed.toSet()
        val layers = style["layers"] as? JsonArray ?: return emptySet()
        return layers.mapNotNull { element ->
            val layer = element as? JsonObject ?: return@mapNotNull null
            val type = (layer["type"] as? JsonPrimitive)?.contentOrNull
            if (type == "symbol") (layer["id"] as? JsonPrimitive)?.contentOrNull else null
        }.toSet()
    }

    private fun setTextField(layers: JsonArray, ids: Set<String>, textField: JsonElement): JsonArray = JsonArray(
        layers.map { element ->
            val layer = element as? JsonObject ?: return@map element
            val id = (layer["id"] as? JsonPrimitive)?.contentOrNull
            if (id == null || id !in ids) return@map layer
            val layout = (layer["layout"] as? JsonObject).orEmpty()
            JsonObject(layer + ("layout" to JsonObject(layout + ("text-field" to textField))))
        },
    )
}

/** Reads the bundled styles once and prepares them with this build's addresses. */
object MapStyles {
    private val raw = ConcurrentHashMap<String, String>()

    fun load(context: Context, dark: Boolean, languageTag: String): String {
        val asset = if (dark) MapStyle.NIGHT_ASSET else MapStyle.DAY_ASSET
        val text = raw.getOrPut(asset) {
            context.assets.open(asset).bufferedReader().use { it.readText() }
        }
        val packs = File(context.filesDir, MapStyle.PACKS_DIR)
        val sources = MapSources(
            localPack = { id -> File(packs, "$id.pmtiles").takeIf { it.isFile }?.absolutePath },
            tilesBaseUrl = BuildConfig.TILES_URL,
            routingUrl = BuildConfig.ROUTING_URL,
        )
        return MapStyle.prepare(text, sources, AppLanguage.fromLocaleTag(languageTag))
    }
}
