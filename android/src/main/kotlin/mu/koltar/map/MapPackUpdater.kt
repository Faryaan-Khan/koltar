package mu.koltar.map

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import mu.koltar.shared.tiles.MapPack
import mu.koltar.shared.tiles.MapPackManifest
import mu.koltar.shared.tiles.MapPacks
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Keeps the map packs of the current tiles release (tiles-current) on the phone.
 *
 * [update] reads the release's manifest, saves it in the packs folder so the next start knows
 * the packs before it is online, and fetches each pack whose copy on the phone is missing or
 * not the listed one. A pack is written to a `.part` file, checked against the manifest's size
 * and SHA-256, and only then moved into place, with its checksum beside it (`<file>.sha256`).
 * Until a pack is on the phone, the map reads it online from the release address.
 *
 * [packs] is what the map styles use; [MapPackRegistry] shares it with the map screens.
 */
class MapPackUpdater(
    filesDir: File,
    private val fetchManifest: suspend () -> MapPackManifest,
    private val http: OkHttpClient,
    /** False on a metered network: the packs are then read online, tile by tile, instead. */
    private val mayDownload: () -> Boolean,
) {
    private val dir = File(filesDir, MapStyle.PACKS_DIR)
    private val savedManifest = File(dir, MapPacks.MANIFEST_FILE)
    private val _packs = MutableStateFlow(readSaved()?.let(::tilePacks) ?: TilePack.Defaults)
    val packs: StateFlow<List<TilePack>> = _packs.asStateFlow()

    /** Reads the manifest and fetches what is out of date. Throws when the manifest cannot be read. */
    suspend fun update() = withContext(Dispatchers.IO) {
        val manifest = fetchManifest()
        dir.mkdirs()
        _packs.value = tilePacks(manifest)
        if (!mayDownload()) return@withContext
        for (pack in manifest.packs) {
            if (!MapPacks.needsDownload(pack, installedSha256(pack))) continue
            try {
                download(pack)
            } catch (e: IOException) {
                // Read online for now; the next start tries again.
            }
        }
        // Saved last, so a start that finds it also finds the packs it lists, or reads them online.
        savedManifest.writeText(manifest.toJson())
        // A pack that has just arrived is read from the phone from now on.
        _packs.value = tilePacks(manifest)
    }

    private fun download(pack: MapPack) {
        if (pack.bytes > MAX_PACK_BYTES) throw IOException("pack too large")
        val target = File(dir, pack.fileName)
        val part = File(dir, pack.fileName + ".part")
        val digest = MessageDigest.getInstance("SHA-256")
        var size = 0L
        http.newCall(Request.Builder().url(pack.url).build()).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            val body = response.body ?: throw IOException("no body")
            part.outputStream().use { out ->
                body.byteStream().use { input ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        size += n
                        if (size > pack.bytes) throw IOException("pack larger than listed")
                        digest.update(buffer, 0, n)
                        out.write(buffer, 0, n)
                    }
                }
            }
        }
        val sha = digest.digest().joinToString("") { "%02x".format(it) }
        if (size != pack.bytes || sha != pack.sha256) {
            part.delete()
            throw IOException("pack does not match the manifest")
        }
        Files.move(part.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        File(dir, pack.fileName + SHA_SUFFIX).writeText(sha)
    }

    private fun installedSha256(pack: MapPack): String? {
        if (!File(dir, pack.fileName).isFile) return null
        return File(dir, pack.fileName + SHA_SUFFIX).takeIf { it.isFile }?.readText()?.trim()
    }

    private fun readSaved(): MapPackManifest? =
        runCatching { savedManifest.takeIf { it.isFile }?.readText()?.let(MapPackManifest::parse) }.getOrNull()

    private fun tilePacks(manifest: MapPackManifest): List<TilePack> {
        val listed = manifest.packs
            .filter { MapPacks.isReleaseUrl(it.url) }
            .map { TilePack(it.id, it.fileName, onlineUrl = it.url) }
        // Packs the manifest leaves out keep their default file names.
        return listed + TilePack.Defaults.filter { d -> listed.none { it.id == d.id } }
    }

    private companion object {
        const val SHA_SUFFIX = ".sha256"
        const val MAX_PACK_BYTES = 200L * 1024 * 1024
    }
}

/** The packs the map styles use, shared between the updater and the map screens. */
object MapPackRegistry {
    private val fallback = MutableStateFlow(TilePack.Defaults)

    @Volatile
    var source: StateFlow<List<TilePack>> = fallback
}
