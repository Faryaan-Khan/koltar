package mu.koltar.shared.tiles

import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import mu.koltar.shared.geo.BoundingBox
import mu.koltar.shared.geo.Region
import mu.koltar.shared.i18n.AppLanguage

/**
 * One downloadable map pack from `tiles/manifest.json`, the list the routing build writes next
 * to the PMTiles files.
 *
 * Packs are keyed by [id] (`mu`, `rod`). The file on disk and on the server is [fileName], the
 * last part of [url] (`mauritius.pmtiles`, `rodrigues.pmtiles`); never build a file name from a
 * map style source id.
 */
data class MapPack(
    val id: String,
    val nameEn: String,
    val nameFr: String,
    /** Date of the OpenStreetMap data, `YYYY-MM-DD`. */
    val version: String,
    /** Download address. Before release it is `@RELEASE_URL@/<file>`; see [isDownloadable]. */
    val url: String,
    /** SHA-256 of the file, 64 lower-case hex digits. */
    val sha256: String,
    /** Size of the file in bytes. */
    val bytes: Long,
    val bbox: BoundingBox,
) {
    /** The pack's file name, taken from [url]. */
    val fileName: String get() = url.substringAfterLast('/')

    /** True once the release step has filled in a real `https://` address. */
    val isDownloadable: Boolean get() = url.startsWith("https://") && !url.startsWith(MapPackManifest.URL_PLACEHOLDER)

    /** The island the pack covers, when this app version knows the id. */
    val region: Region?
        get() = when (id) {
            MapPackManifest.MAURITIUS -> Region.MAURITIUS
            MapPackManifest.RODRIGUES -> Region.RODRIGUES
            else -> null
        }

    fun name(language: AppLanguage): String = when (language) {
        AppLanguage.EN -> nameEn
        AppLanguage.FR -> nameFr
    }
}

/**
 * The packs listed in `tiles/manifest.json`:
 * ```
 * {"regions":[{"id":"mu","name_en":"Mauritius","name_fr":"Maurice","version":"2026-12-30",
 *   "url":"https://.../mauritius.pmtiles","sha256":"...","bytes":123,"bbox":[w,s,e,n]}, ...]}
 * ```
 * Entries that cannot be used (missing fields, a file name that is not a plain `.pmtiles` name,
 * a bad checksum, size or box, or an id listed twice) are left out and counted in [skipped].
 */
class MapPackManifest(val packs: List<MapPack>, val skipped: Int = 0) {

    fun pack(id: String): MapPack? = packs.firstOrNull { it.id == id }

    /** File name of the pack with [id], or null when the manifest has no such pack. */
    fun fileName(id: String): String? = pack(id)?.fileName

    /**
     * The pack a map style source draws: `base` is Mauritius and `base_rod` Rodrigues, as the
     * apps build the style. Null for any other source or a pack the manifest lacks.
     */
    fun packForSource(sourceId: String): MapPack? = STYLE_SOURCES[sourceId]?.let(::pack)

    /** The manifest as JSON again, in the shape [parse] reads, to keep it on the phone. */
    fun toJson(): String = json.encodeToString(
        ManifestDto.serializer(),
        ManifestDto(
            packs.map {
                RegionDto(
                    id = it.id, name_en = it.nameEn, name_fr = it.nameFr, version = it.version, url = it.url,
                    sha256 = it.sha256, bytes = it.bytes, bbox = listOf(it.bbox.minLon, it.bbox.minLat, it.bbox.maxLon, it.bbox.maxLat),
                )
            },
        ),
    )

    companion object {
        const val MAURITIUS = "mu"
        const val RODRIGUES = "rod"

        /** What the build writes in place of the address until the release step fills it in. */
        const val URL_PLACEHOLDER = "@RELEASE_URL@"

        /** Map style source id to pack id. */
        val STYLE_SOURCES: Map<String, String> = mapOf("base" to MAURITIUS, "base_rod" to RODRIGUES)

        private val FILE_NAME = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,99}\\.pmtiles")
        private val SHA256 = Regex("[0-9a-f]{64}")
        private val VERSION = Regex("\\d{4}-\\d{2}-\\d{2}")
        private val json = Json { ignoreUnknownKeys = true }

        /** Reads the manifest's JSON text, or null when it is not JSON or has no `regions` list. */
        fun parse(jsonText: String): MapPackManifest? {
            val dto = try {
                json.decodeFromString(ManifestDto.serializer(), jsonText)
            } catch (e: SerializationException) {
                return null
            } catch (e: IllegalArgumentException) {
                return null
            }
            val packs = mutableListOf<MapPack>()
            for (r in dto.regions) {
                val pack = r.toPack() ?: continue
                if (packs.none { it.id == pack.id }) packs += pack
            }
            return MapPackManifest(packs, skipped = dto.regions.size - packs.size)
        }

        private fun RegionDto.toPack(): MapPack? {
            val id = id?.takeIf { it.isNotBlank() } ?: return null
            val url = url ?: return null
            if (!FILE_NAME.matches(url.substringAfterLast('/'))) return null
            if (sha256 == null || !SHA256.matches(sha256)) return null
            if (bytes == null || bytes <= 0) return null
            if (version == null || !VERSION.matches(version)) return null
            val b = bbox ?: return null
            if (b.size != 4 || b.any { it.isNaN() }) return null
            val (west, south, east, north) = b
            if (!(west >= -180 && west < east && east <= 180 && south >= -90 && south < north && north <= 90)) return null
            return MapPack(
                id = id,
                nameEn = name_en ?: id,
                nameFr = name_fr ?: name_en ?: id,
                version = version,
                url = url,
                sha256 = sha256,
                bytes = bytes,
                bbox = BoundingBox(minLon = west, minLat = south, maxLon = east, maxLat = north),
            )
        }
    }
}

@Serializable
private class ManifestDto(val regions: List<RegionDto>)

@Suppress("PropertyName")
@Serializable
private class RegionDto(
    val id: String? = null,
    val name_en: String? = null,
    val name_fr: String? = null,
    val version: String? = null,
    val url: String? = null,
    val sha256: String? = null,
    val bytes: Long? = null,
    val bbox: List<Double>? = null,
)
