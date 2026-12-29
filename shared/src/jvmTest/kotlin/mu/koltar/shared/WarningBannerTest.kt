package mu.koltar.shared

import mu.koltar.shared.geo.GeoPoint
import mu.koltar.shared.i18n.AppLanguage
import mu.koltar.shared.i18n.LocalizedText
import mu.koltar.shared.warnings.BannerState
import mu.koltar.shared.warnings.Warning
import mu.koltar.shared.warnings.WarningArea
import mu.koltar.shared.warnings.WarningBanner
import mu.koltar.shared.warnings.WarningLevel
import mu.koltar.shared.warnings.WarningsSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WarningBannerTest {
    private val now = 1_800_000_000_000L

    private fun w(
        id: String,
        level: WarningLevel,
        area: WarningArea = WarningArea.MAURITIUS,
        issued: Long = now - 1_000,
        expires: Long? = null,
        headline: LocalizedText = LocalizedText("Headline $id", "Titre $id"),
    ) = Warning(id, level, area, headline, null, issued, expires, null, null, null)

    private fun pick(vararg ws: Warning, area: WarningArea? = WarningArea.MAURITIUS) =
        WarningBanner.pick(ws.toList(), area, AppLanguage.EN, now)

    @Test fun cycloneClassesOutrankRainAndTerminationComesLast() {
        val all = listOf(
            w("t", WarningLevel.CYCLONE_TERMINATION), w("h", WarningLevel.RAIN_HEAVY),
            w("r", WarningLevel.RAIN_TORRENTIAL), w("c1", WarningLevel.CYCLONE_CLASS_1),
            w("c2", WarningLevel.CYCLONE_CLASS_2), w("c3", WarningLevel.CYCLONE_CLASS_3),
            w("c4", WarningLevel.CYCLONE_CLASS_4),
        )
        val order = mutableListOf<String>()
        val left = all.toMutableList()
        while (left.isNotEmpty()) {
            val best = WarningBanner.pick(left, null, AppLanguage.EN, now)!!
            order += best.id
            left.removeAll { it.id == best.id }
        }
        assertEquals(listOf("c4", "c3", "c2", "c1", "r", "h", "t"), order)
    }

    @Test fun onlyTheDriversIslandCounts() {
        val rodrigues = w("rod", WarningLevel.CYCLONE_CLASS_3, WarningArea.RODRIGUES)
        val mauritius = w("mu", WarningLevel.RAIN_HEAVY)
        assertEquals("mu", pick(rodrigues, mauritius)!!.id)
        assertEquals("rod", pick(rodrigues, mauritius, area = WarningArea.RODRIGUES)!!.id)
        assertEquals("rod", pick(rodrigues, mauritius, area = null)!!.id)
        assertEquals(WarningArea.RODRIGUES, WarningArea.of(GeoPoint(-19.68, 63.42)))
        assertNull(WarningArea.of(GeoPoint(3.14, 101.69)))
    }

    @Test fun expiredWarningsAreDropped() {
        assertNull(pick(w("old", WarningLevel.CYCLONE_CLASS_2, expires = now - 1)))
        assertEquals("ok", pick(w("ok", WarningLevel.CYCLONE_CLASS_2, expires = now + 1))!!.id)
    }

    @Test fun newestWinsBetweenEqualLevels() {
        val older = w("older", WarningLevel.RAIN_HEAVY, issued = now - 10_000)
        val newer = w("newer", WarningLevel.RAIN_HEAVY, issued = now - 5_000)
        assertEquals("newer", pick(older, newer)!!.id)
    }

    @Test fun titleUsesTheAppLanguageWithFallback() {
        val warning = w("x", WarningLevel.RAIN_TORRENTIAL, headline = LocalizedText("Torrential rain", ""))
        assertEquals("Torrential rain", WarningBanner.pick(listOf(warning), null, AppLanguage.FR, now)!!.title)
        assertEquals("Titre y", WarningBanner.pick(listOf(w("y", WarningLevel.RAIN_HEAVY)), null, AppLanguage.FR, now)!!.title)
    }

    @Test fun stateSaysUnavailableClearOrShow() {
        val unavailable = WarningsSnapshot(false, null, null, emptyList(), 0)
        assertEquals(BannerState.Unavailable, WarningBanner.state(unavailable, WarningArea.MAURITIUS, AppLanguage.EN, now))
        val clear = WarningsSnapshot(true, "mms-cap", null, listOf(w("rod", WarningLevel.RAIN_HEAVY, WarningArea.RODRIGUES)), 0)
        assertEquals(BannerState.Clear, WarningBanner.state(clear, WarningArea.MAURITIUS, AppLanguage.EN, now))
        val show = WarningBanner.state(clear, WarningArea.RODRIGUES, AppLanguage.EN, now)
        assertEquals("rod", (show as BannerState.Show).warning.id)
    }

    @Test fun levelsAreReadFromTheWire() {
        assertEquals(WarningLevel.CYCLONE_CLASS_4, WarningLevel.fromWire("cyclone", "class_4"))
        assertEquals(WarningLevel.CYCLONE_TERMINATION, WarningLevel.fromWire("cyclone", "termination"))
        assertEquals(WarningLevel.RAIN_HEAVY, WarningLevel.fromWire("rain", "heavy"))
        assertNull(WarningLevel.fromWire("rain", "class_1"))
        assertNull(WarningLevel.fromWire("swell", "high"))
    }
}
