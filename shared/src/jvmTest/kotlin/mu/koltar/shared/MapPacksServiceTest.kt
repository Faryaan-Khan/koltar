package mu.koltar.shared

import kotlinx.coroutines.test.runTest
import mu.koltar.shared.api.HttpResponse
import mu.koltar.shared.tiles.MapPackManifest
import mu.koltar.shared.tiles.MapPacks
import mu.koltar.shared.tiles.MapPacksService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class MapPacksServiceTest {
    private val http = FakeTransport()
    private val service = MapPacksService(http)

    /** The shape of the first tiles release, tiles-2026-12-29. */
    private val manifest = """{"regions":[
        {"id":"mu","name_en":"Mauritius","name_fr":"Maurice","version":"2026-12-29",
         "url":"https://github.com/Faryaan-Khan/koltar/releases/download/tiles-2026-12-29/mauritius.pmtiles",
         "sha256":"50f8f6a743e2ebb229a191418854c0f7e150cfba5c33e9f39cd7b8edafba2555","bytes":9261838,
         "bbox":[57.2,-20.62,57.9,-19.75]},
        {"id":"rod","name_en":"Rodrigues","name_fr":"Rodrigues","version":"2026-12-29",
         "url":"https://github.com/Faryaan-Khan/koltar/releases/download/tiles-2026-12-29/rodrigues.pmtiles",
         "sha256":"c2940a31c40c42db92105b522bf16aa48b8029f10c2edeb76219d22fa92a86de","bytes":1170428,
         "bbox":[63.2,-19.9,63.6,-19.55]}]}"""

    private fun releases(vararg entries: String) = "[" + entries.joinToString(",") + "]"

    private fun release(tag: String, draft: Boolean = false, prerelease: Boolean = false, assets: List<String> = listOf("manifest.json")) =
        """{"tag_name":"$tag","draft":$draft,"prerelease":$prerelease,"assets":[""" +
            assets.joinToString(",") { """{"name":"$it","browser_download_url":"https://github.com/Faryaan-Khan/koltar/releases/download/$tag/$it"}""" } +
            "]}"

    @Test fun theRollingReleasesManifestIsRead() = runTest {
        http.answer(200, manifest)
        val m = service.manifest()
        assertEquals(MapPacks.DEFAULT_MANIFEST_URL, http.requests.single().url)
        assertEquals(listOf("mu", "rod"), m.packs.map { it.id })
        assertEquals("mauritius.pmtiles", m.fileName(MapPackManifest.MAURITIUS))
        assertTrue(m.packs.all { it.isDownloadable && MapPacks.isReleaseUrl(it.url) })
    }

    @Test fun withNoRollingReleaseTheNewestDatedTilesReleaseIsUsed() = runTest {
        http.respond = { req ->
            when {
                req.url == MapPacks.DEFAULT_MANIFEST_URL -> HttpResponse(404, "Not Found")
                req.url == MapPacks.RELEASES_API_URL -> HttpResponse(
                    200,
                    releases(
                        release("v0.1.0", assets = listOf("koltar.apk")),
                        release("tiles-current"),
                        release("tiles-2027-01-12", draft = true),
                        release("tiles-2027-01-05", prerelease = true),
                        release("tiles-2026-12-29"),
                        release("tiles-2026-12-22"),
                    ),
                )
                req.url.endsWith("/tiles-2026-12-29/manifest.json") -> HttpResponse(200, manifest)
                else -> HttpResponse(404, "Not Found")
            }
        }
        assertEquals(2, service.manifest().packs.size)
        assertEquals("application/vnd.github+json", http.requests[1].headers["Accept"])
        assertTrue(http.requests.last().url.endsWith("/tiles-2026-12-29/manifest.json"))
    }

    @Test fun aReleaseListWithoutATilesReleaseIsABadResponse() = runTest {
        http.respond = { req ->
            if (req.url == MapPacks.RELEASES_API_URL) HttpResponse(200, releases(release("v0.1.0"))) else HttpResponse(404, "")
        }
        assertEquals(KoltarException.BAD_RESPONSE, expectError { service.manifest() }.code)
    }

    @Test fun aServerErrorIsNotRetriedOnTheApi() = runTest {
        http.answer(503, "")
        assertEquals(KoltarException.SERVER, expectError { service.manifest() }.code)
        assertEquals(1, http.requests.size)
    }

    @Test fun noSignalIsANetworkError() = runTest {
        http.fail(java.io.IOException("offline"))
        assertEquals(KoltarException.NETWORK, expectError { service.manifest() }.code)
    }

    @Test fun anAssetAddressOutsideTheReleasesIsIgnored() {
        val body = releases(
            """{"tag_name":"tiles-2026-12-29","draft":false,"prerelease":false,"assets":[""" +
                """{"name":"manifest.json","browser_download_url":"https://example.com/manifest.json"}]}""",
        )
        assertNull(service.newestTilesManifest(body))
    }

    @Test fun onlyThisRepositorysReleaseFilesCount() {
        assertTrue(MapPacks.isReleaseUrl("https://github.com/Faryaan-Khan/koltar/releases/download/tiles-2026-12-29/mauritius.pmtiles"))
        assertTrue(MapPacks.isReleaseUrl("https://github.com/Faryaan-Khan/koltar/releases/download/tiles-current/mauritius.pmtiles"))
        assertTrue(MapPacks.isReleaseUrl(MapPacks.DEFAULT_MANIFEST_URL))
        assertFalse(MapPacks.isReleaseUrl("https://github.com/someone/koltar/releases/download/t/mauritius.pmtiles"))
        assertFalse(MapPacks.isReleaseUrl("https://github.com/Faryaan-Khan/koltar/releases/download/../x/mauritius.pmtiles"))
        assertFalse(MapPacks.isReleaseUrl("https://github.com/Faryaan-Khan/koltar/releases/download/t/a/mauritius.pmtiles"))
        assertFalse(MapPacks.isReleaseUrl("https://github.com/Faryaan-Khan/koltar/releases/download/t/mauritius.pmtiles?x=1"))
        assertFalse(MapPacks.isReleaseUrl("http://github.com/Faryaan-Khan/koltar/releases/download/t/mauritius.pmtiles"))
    }

    @Test fun aManifestKeptOnThePhoneReadsBackTheSame() {
        val m = MapPackManifest.parse(manifest)!!
        val again = MapPackManifest.parse(m.toJson())!!
        assertEquals(m.packs, again.packs)
        assertEquals(0, again.skipped)
    }

    @Test fun aPackIsFetchedWhenThePhonesCopyDiffers() {
        val mu = MapPackManifest.parse(manifest)!!.pack("mu")!!
        assertTrue(MapPacks.needsDownload(mu, null))
        assertTrue(MapPacks.needsDownload(mu, "0".repeat(64)))
        assertFalse(MapPacks.needsDownload(mu, mu.sha256))
        assertFalse(MapPacks.needsDownload(mu.copy(url = "@RELEASE_URL@/mauritius.pmtiles"), null))
    }

    private suspend fun expectError(block: suspend () -> Unit): KoltarException {
        try {
            block()
        } catch (e: KoltarException) {
            return e
        }
        fail("expected KoltarException")
        throw AssertionError()
    }
}
