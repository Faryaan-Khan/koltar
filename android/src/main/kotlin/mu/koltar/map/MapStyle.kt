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
import mu.koltar.BuildConfig
import mu.koltar.config.Endpoints
import mu.koltar.shared.i18n.AppLanguage

/**
 * A tile pack as the tiles manifest lists it: the id the app keys it by (`mu`, `rod`), the file
 * that holds it once downloaded, and [onlineUrl], its address in the tiles release, which the
 * map reads until the file is on the phone. Without one, it is read from the tile server.
 */
data class TilePack(val id: String, val fileName: String, val onlineUrl: String? = null) {
    companion object {
        const val MAURITIUS_ID = "mu"
        const val RODRIGUES_ID = "rod"

        /** The packs and file names to use until the app has read the tiles manifest. */
        val Defaults: List<TilePack> = listOf(
            TilePack(MAURITIUS_ID, "mauritius.pmtiles"),
            TilePack(RODRIGUES_ID, "rodrigues.pmtiles"),
        )
    }
}

/** Where the map's tile packs and glyphs come from. */
data class MapSources(
    /** Absolute path of a downloaded pack, or null when it is not on the phone. */
    val localPack: (pack: TilePack) -> String?,
    /** Address of the folder that holds the packs on the tile server (BuildConfig TILES_URL). */
    val tilesBaseUrl: String,
    /** Routing gateway root (BuildConfig ROUTING_URL); it serves the glyphs under `/fonts`. */
    val routingUrl: String,
    /** The packs from the tiles manifest; [TilePack.Defaults] until it has been read. */
    val packs: List<TilePack> = TilePack.Defaults,
) {
    /** The pack with this manifest id, or its default when the manifest does not list it. */
    fun pack(id: String): TilePack =
        packs.firstOrNull { it.id == id } ?: TilePack.Defaults.first { it.id == id }
}

/** Where the app's own route layers go in the style's layer list. */
sealed interface RoutePlacement {
    /** Under the named style layer. */
    data class Below(val layerId: String) : RoutePlacement

    /** Over the named style layer. */
    data class Above(val layerId: String) : RoutePlacement

    /** Over every style layer. */
    data object Top : RoutePlacement
}

/**
 * Fills in the day and night styles (bundled as assets under `map/`) for this phone: where each
 * tile pack is read from, where glyphs come from, and the label language.
 *
 * The styles have one vector source, `base`, for the Mauritius pack. It is pointed at the
 * downloaded file (`<filesDir>/maps/<file name>`) when there is one, else at the tile server.
 * Rodrigues gets a copy of that source, `base_rod`, on the Rodrigues pack, and every layer that
 * reads `base` gets a copy reading `base_rod`, with `-rod` after its id. Each copy goes straight
 * after its original, so the layer order holds for both islands: fills stay under roads, labels
 * over everything, and the route, which goes under a style layer by id
 * (`mu:insert-route-before`), lies over the roads and under the labels of both packs. Putting all
 * copies after the originals would draw the Rodrigues roads over the route.
 *
 * Label language: the style's metadata lists the label layers in `mu:label-layers` and the
 * `text-field` expression for each language in `mu:text-field`. maplibre-compose gives no access
 * to the layers of the base style at runtime, so the expression is written into the style JSON
 * before it is loaded, into the `-rod` copies too, and the style is loaded again when the app
 * language changes (the camera stays where it is).
 */
object MapStyle {
    /** Design's light style, design/style/light.json. */
    const val DAY_ASSET = "map/light.json"

    /** Design's dark style, design/style/dark.json. */
    const val NIGHT_ASSET = "map/dark.json"

    /** Folder under the app's files directory that holds downloaded packs. */
    const val PACKS_DIR = "maps"

    const val META_LABEL_LAYERS = "mu:label-layers"
    const val META_TEXT_FIELD = "mu:text-field"
    const val META_LABEL_LANGUAGE = "mu:label-language"
    const val META_INSERT_ROUTE_BEFORE = "mu:insert-route-before"

    /** The style's one vector source, read from the Mauritius pack. */
    const val BASE_SOURCE = "base"

    /** The copy of [BASE_SOURCE] read from the Rodrigues pack. */
    const val RODRIGUES_SOURCE = "base_rod"

    /** Added to the id of each layer copied onto [RODRIGUES_SOURCE]. */
    const val RODRIGUES_SUFFIX = "-rod"

    /** Source layers whose line layers count as roads, when the style names no route position. */
    private val ROAD_SOURCE_LAYERS = setOf("roads", "transportation")

    private val json = Json { ignoreUnknownKeys = true }

    fun prepare(styleJson: String, sources: MapSources, language: AppLanguage): String {
        val style = json.parseToJsonElement(styleJson).jsonObject
        val metadata = style["metadata"] as? JsonObject
        val textField = (metadata?.get(META_TEXT_FIELD) as? JsonObject)?.get(language.tag)
        val layers = (style["layers"] as? JsonArray)?.let(::withRodriguesLayers)
        val layerIds = layers?.mapNotNull { (it as? JsonObject)?.let(::layerId) }?.toSet().orEmpty()
        val labelLayers = listedLabels(metadata)?.let { listed ->
            (listed + listed.map { it + RODRIGUES_SUFFIX }.filter { it in layerIds }).distinct()
        }.orEmpty()

        val updated = style.toMutableMap()
        (style["sources"] as? JsonObject)?.let { updated["sources"] = rewriteSources(it, sources) }
        updated["glyphs"] = JsonPrimitive(glyphsUrl(sources.routingUrl))
        if (layers != null) {
            updated["layers"] = if (textField != null && labelLayers.isNotEmpty()) setTextField(layers, labelLayers.toSet(), textField) else layers
        }
        if (metadata != null) {
            val meta = metadata.toMutableMap()
            if (labelLayers.isNotEmpty()) meta[META_LABEL_LAYERS] = JsonArray(labelLayers.map { JsonPrimitive(it) })
            if (textField != null && labelLayers.isNotEmpty()) meta[META_LABEL_LANGUAGE] = JsonPrimitive(language.tag)
            updated["metadata"] = JsonObject(meta)
        }
        return JsonObject(updated).toString()
    }

    /**
     * `pmtiles://file://` for a downloaded pack, else `pmtiles://` and the pack's release address,
     * or the tile server address when the manifest has not been read.
     */
    fun packUrl(pack: TilePack, sources: MapSources): String {
        val local = sources.localPack(pack)
        return when {
            local != null -> "pmtiles://file://$local"
            pack.onlineUrl != null -> Endpoints.pmtilesUrl(pack.onlineUrl)
            else -> Endpoints.pmtilesUrl(sources.tilesBaseUrl.trimEnd('/') + "/" + pack.fileName)
        }
    }

    /** The routing gateway serves glyph ranges for the style's fonts. */
    fun glyphsUrl(routingUrl: String): String = routingUrl.trimEnd('/') + "/fonts/{fontstack}/{range}.pbf"

    /**
     * Where the route goes in a prepared style: under the layer the style names in
     * `mu:insert-route-before`; else under its first label layer, which is over the roads; else
     * over its last road line; else over everything.
     */
    fun routePlacement(styleJson: String): RoutePlacement {
        val style = runCatching { json.parseToJsonElement(styleJson).jsonObject }.getOrNull() ?: return RoutePlacement.Top
        val layers = (style["layers"] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()
        val ids = layers.mapNotNull(::layerId)
        val metadata = style["metadata"] as? JsonObject
        val named = (metadata?.get(META_INSERT_ROUTE_BEFORE) as? JsonPrimitive)?.contentOrNull
        if (named != null && named in ids) return RoutePlacement.Below(named)
        val labels = listedLabels(metadata)?.toSet().orEmpty()
        ids.firstOrNull { it in labels }?.let { return RoutePlacement.Below(it) }
        val lastRoad = layers.lastOrNull { layer ->
            string(layer, "type") == "line" && (string(layer, "source-layer") ?: "") in ROAD_SOURCE_LAYERS
        }
        return lastRoad?.let(::layerId)?.let { RoutePlacement.Above(it) } ?: RoutePlacement.Top
    }

    private fun rewriteSources(all: JsonObject, sources: MapSources): JsonObject {
        val result = linkedMapOf<String, JsonElement>()
        for ((id, element) in all) {
            val source = element as? JsonObject
            result[id] = when {
                source == null -> element
                id == BASE_SOURCE -> withUrl(source, packUrl(sources.pack(TilePack.MAURITIUS_ID), sources))
                id == RODRIGUES_SOURCE -> withUrl(source, packUrl(sources.pack(TilePack.RODRIGUES_ID), sources))
                else -> source
            }
        }
        val base = all[BASE_SOURCE] as? JsonObject
        if (base != null && RODRIGUES_SOURCE !in result) {
            result[RODRIGUES_SOURCE] = withUrl(base, packUrl(sources.pack(TilePack.RODRIGUES_ID), sources))
        }
        return JsonObject(result)
    }

    private fun withUrl(source: JsonObject, url: String) = JsonObject(source + ("url" to JsonPrimitive(url)))

    /**
     * Every layer that reads [BASE_SOURCE], followed by its copy on [RODRIGUES_SOURCE]. A copy the
     * style already has is kept as it is, so preparing a style twice changes nothing.
     */
    private fun withRodriguesLayers(layers: JsonArray): JsonArray {
        val existing = layers.mapNotNull { (it as? JsonObject)?.let(::layerId) }.toSet()
        val result = ArrayList<JsonElement>(layers.size * 2)
        for (element in layers) {
            result += element
            val layer = element as? JsonObject ?: continue
            val id = layerId(layer) ?: continue
            if (string(layer, "source") != BASE_SOURCE) continue
            val copyId = id + RODRIGUES_SUFFIX
            if (copyId in existing) continue
            result += JsonObject(layer + mapOf("id" to JsonPrimitive(copyId), "source" to JsonPrimitive(RODRIGUES_SOURCE)))
        }
        return JsonArray(result)
    }

    private fun listedLabels(metadata: JsonObject?): List<String>? =
        (metadata?.get(META_LABEL_LAYERS) as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }

    private fun layerId(layer: JsonObject): String? = string(layer, "id")

    private fun string(obj: JsonObject, key: String): String? = (obj[key] as? JsonPrimitive)?.contentOrNull

    /**
     * Ids of the style's label layers (its `mu:label-layers` metadata, else every symbol layer),
     * for the busy-map check under glass controls.
     */
    fun labelLayerIds(styleJson: String): Set<String> {
        val style = runCatching { json.parseToJsonElement(styleJson).jsonObject }.getOrNull() ?: return emptySet()
        val listed = listedLabels(style["metadata"] as? JsonObject)
        if (!listed.isNullOrEmpty()) return listed.toSet()
        val layers = style["layers"] as? JsonArray ?: return emptySet()
        return layers.mapNotNull { element ->
            val layer = element as? JsonObject ?: return@mapNotNull null
            if (string(layer, "type") == "symbol") layerId(layer) else null
        }.toSet()
    }

    private fun setTextField(layers: JsonArray, ids: Set<String>, textField: JsonElement): JsonArray = JsonArray(
        layers.map { element ->
            val layer = element as? JsonObject ?: return@map element
            val id = layerId(layer)
            if (id == null || id !in ids) return@map layer
            val layout = (layer["layout"] as? JsonObject).orEmpty()
            JsonObject(layer + ("layout" to JsonObject(layout + ("text-field" to textField))))
        },
    )
}

/** Reads the bundled styles once and prepares them with this build's addresses. */
object MapStyles {
    private val raw = ConcurrentHashMap<String, String>()

    fun load(context: Context, dark: Boolean, languageTag: String, packs: List<TilePack> = TilePack.Defaults): String {
        val asset = if (dark) MapStyle.NIGHT_ASSET else MapStyle.DAY_ASSET
        val text = raw.getOrPut(asset) {
            context.assets.open(asset).bufferedReader().use { it.readText() }
        }
        val packsDir = File(context.filesDir, MapStyle.PACKS_DIR)
        val sources = MapSources(
            localPack = { pack -> File(packsDir, pack.fileName).takeIf { it.isFile }?.absolutePath },
            tilesBaseUrl = BuildConfig.TILES_URL,
            routingUrl = BuildConfig.ROUTING_URL,
            packs = packs,
        )
        return MapStyle.prepare(text, sources, AppLanguage.fromLocaleTag(languageTag))
    }
}
