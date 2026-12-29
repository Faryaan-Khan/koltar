package mu.koltar.shared

import java.io.File
import mu.koltar.shared.geo.GeoPoint
import mu.koltar.shared.geo.Region
import mu.koltar.shared.i18n.AppLanguage
import mu.koltar.shared.tiles.MapPackManifest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MapPacksTest {
    private val sha = "a".repeat(64)

    private fun region(
        id: String,
        stem: String,
        url: String = "https://github.com/o/r/releases/download/tiles-2026-12-30/$stem.pmtiles",
        bbox: String = "[57.3,-20.6,57.9,-19.9]",
        sha256: String = sha,
        bytes: Long = 52_000_000,
    ) = """{"id":"$id","name_en":"N","name_fr":"N fr","version":"2026-12-30","url":"$url","sha256":"$sha256","bytes":$bytes,"bbox":$bbox}"""

    /** The shape make_manifest.py writes, with both packs. */
    private val manifest = """
        {"regions":[
          {"id":"mu","name_en":"Mauritius","name_fr":"Maurice","version":"2026-12-30",
           "url":"https://github.com/o/r/releases/download/tiles-2026-12-30/mauritius.pmtiles",
           "sha256":"$sha","bytes":52428800,"bbox":[57.3046,-20.5258,57.8079,-19.9706]},
          {"id":"rod","name_en":"Rodrigues","name_fr":"Rodrigues","version":"2026-12-30",
           "url":"https://github.com/o/r/releases/download/tiles-2026-12-30/rodrigues.pmtiles",
           "sha256":"${"b".repeat(64)}","bytes":3145728,"bbox":[63.3271,-19.7608,63.5065,-19.6714]}
        ]}
    """.trimIndent()

    @Test fun fileNamesComeFromTheManifestNotTheSourceIds() {
        val m = MapPackManifest.parse(manifest)!!
        assertEquals(0, m.skipped)
        assertEquals(listOf("mu", "rod"), m.packs.map { it.id })
        assertEquals("mauritius.pmtiles", m.fileName(MapPackManifest.MAURITIUS))
        assertEquals("rodrigues.pmtiles", m.fileName(MapPackManifest.RODRIGUES))
        assertNull(m.fileName("base"))
        assertEquals("mauritius.pmtiles", m.packForSource("base")!!.fileName)
        assertEquals("rodrigues.pmtiles", m.packForSource("base_rod")!!.fileName)
        assertNull(m.packForSource("mu"))
    }

    @Test fun packsCarryWhatTheDownloadNeeds() {
        val mu = MapPackManifest.parse(manifest)!!.pack("mu")!!
        assertEquals("Maurice", mu.name(AppLanguage.FR))
        assertEquals("Mauritius", mu.name(AppLanguage.EN))
        assertEquals("2026-12-30", mu.version)
        assertEquals(52_428_800L, mu.bytes)
        assertEquals(sha, mu.sha256)
        assertTrue(mu.isDownloadable)
        assertEquals(Region.MAURITIUS, mu.region)
        assertTrue(Region.DEFAULT_CENTRE in mu.bbox)
        assertFalse(GeoPoint(-19.68, 63.42) in mu.bbox)
        assertEquals(57.3046, mu.bbox.minLon, 0.0)
        assertEquals(-20.5258, mu.bbox.minLat, 0.0)
    }

    @Test fun aPlaceholderAddressKeepsTheFileNameButIsNotDownloadable() {
        val m = MapPackManifest.parse("""{"regions":[${region("mu", "mauritius", url = "@RELEASE_URL@/mauritius.pmtiles")}]}""")!!
        val mu = m.pack("mu")!!
        assertEquals("mauritius.pmtiles", mu.fileName)
        assertFalse(mu.isDownloadable)
        assertFalse(MapPackManifest.parse("""{"regions":[${region("mu", "mauritius", url = "http://x.mu/mauritius.pmtiles")}]}""")!!.pack("mu")!!.isDownloadable)
    }

    @Test fun unusableEntriesAreSkipped() {
        val entries = listOf(
            region("ok", "mauritius"),
            region("traversal", "x", url = "https://x.mu/..%2F..%2Fetc"),
            region("dots", "x", url = "https://x.mu/../.pmtiles"),
            region("zip", "x", url = "https://x.mu/mauritius.zip"),
            region("sha", "x", sha256 = "XYZ"),
            region("empty", "x", bytes = 0),
            region("box", "x", bbox = "[57.9,-20.6,57.3,-19.9]"),
            region("short", "x", bbox = "[57.3,-20.6]"),
            region("ok", "mauritius"),
            """{"id":"","url":"https://x.mu/a.pmtiles"}""",
            """{"name_en":"No id"}""",
        )
        val m = MapPackManifest.parse("""{"regions":[${entries.joinToString(",")}],"generator":"x"}""")!!
        assertEquals(listOf("ok"), m.packs.map { it.id })
        assertEquals(entries.size - 1, m.skipped)
    }

    @Test fun unreadableManifestsGiveNull() {
        assertNull(MapPackManifest.parse("not json"))
        assertNull(MapPackManifest.parse("""{"packs":[]}"""))
        assertNull(MapPackManifest.parse("""{"regions":{}}"""))
        assertEquals(0, MapPackManifest.parse("""{"regions":[]}""")!!.packs.size)
    }

    @Test fun regionsMatchTheBuildScript() {
        // The ids and file names the routing build writes (tiles/scripts/make_manifest.py).
        val script = File("../routing/tiles/scripts/make_manifest.py")
        org.junit.Assume.assumeTrue("routing scripts not in this checkout", script.isFile)
        val text = script.readText()
        assertTrue(text.contains("""("mu", "mauritius", "Mauritius", "Maurice")"""))
        assertTrue(text.contains("""("rod", "rodrigues", "Rodrigues", "Rodrigues")"""))
        assertEquals(setOf("mu", "rod"), MapPackManifest.STYLE_SOURCES.values.toSet())
    }
}
