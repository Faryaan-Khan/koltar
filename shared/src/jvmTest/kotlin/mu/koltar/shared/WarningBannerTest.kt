package mu.koltar.shared

import mu.koltar.shared.api.WarningDto
import mu.koltar.shared.api.WarningKind
import mu.koltar.shared.api.WarningsPage
import mu.koltar.shared.i18n.AppLanguage
import mu.koltar.shared.warnings.WarningBanner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WarningBannerTest {
    private val now = 1_800_000_000_000L
    private val hour = 3_600_000L

    private fun cyclone(cls: Int?, id: String = "cyc$cls", issued: Long = now - hour, expires: Long? = null) =
        WarningDto(id, WarningKind.CYCLONE, cls, "Cyclone warning class $cls", "Avis de cyclone de classe $cls", issued, expires)

    private val heavyRain = WarningDto("hr", WarningKind.HEAVY_RAIN, null, "Heavy rain warning", "Avis de fortes pluies", now - hour)
    private val torrential = WarningDto("tr", WarningKind.TORRENTIAL_RAIN, null, "Torrential rain warning", "Avis de pluies torrentielles", now - hour)

    private fun pickId(vararg w: WarningDto, lang: AppLanguage = AppLanguage.EN) =
        WarningBanner.pick(WarningsPage(w.toList()), lang, now)?.id

    @Test fun higherCycloneClassWins() {
        assertEquals("cyc4", pickId(cyclone(2), cyclone(4), cyclone(3), cyclone(1)))
        assertEquals("cyc3", pickId(cyclone(1), cyclone(3), cyclone(2)))
    }

    @Test fun anyCycloneOutranksRain() {
        assertEquals("cyc1", pickId(torrential, heavyRain, cyclone(1)))
    }

    @Test fun torrentialRainOutranksHeavyRain() {
        assertEquals("tr", pickId(heavyRain, torrential))
        assertEquals("hr", pickId(heavyRain))
    }

    @Test fun expiredWarningsAreIgnored() {
        val ended = cyclone(3, expires = now - 1)
        assertEquals("tr", pickId(ended, torrential))
        // Expiry is exclusive: at the expiry instant the warning is over.
        assertNull(pickId(cyclone(2, expires = now)))
        assertEquals("cyc2", pickId(cyclone(2, expires = now + 1)))
    }

    @Test fun nothingToShow() {
        assertNull(pickId())
        assertNull(WarningBanner.pick(emptyList(), AppLanguage.FR, now))
    }

    @Test fun titleFollowsAppLanguage() {
        val page = WarningsPage(listOf(cyclone(2)))
        assertEquals("Cyclone warning class 2", WarningBanner.pick(page, AppLanguage.EN, now)!!.title)
        assertEquals("Avis de cyclone de classe 2", WarningBanner.pick(page, AppLanguage.FR, now)!!.title)
    }

    @Test fun blankTitleFallsBackToOtherLanguage() {
        val onlyEnglish = heavyRain.copy(titleFr = "  ")
        assertEquals("Heavy rain warning", WarningBanner.pick(listOf(onlyEnglish), AppLanguage.FR, now)!!.title)
    }

    @Test fun cycloneWithoutClassStillBeatsRain() {
        val banner = WarningBanner.pick(listOf(torrential, cyclone(null, id = "cyc?")), AppLanguage.EN, now)!!
        assertEquals("cyc?", banner.id)
        assertNull(banner.cycloneClass)
        assertEquals(3, banner.severity)
        assertEquals("cyc2", pickId(cyclone(null, id = "cyc?"), cyclone(2)))
    }

    @Test fun outOfRangeClassIsClamped() {
        assertEquals(6, WarningBanner.severity(cyclone(9)))
        assertEquals(3, WarningBanner.severity(cyclone(0)))
    }

    @Test fun latestIssueWinsBetweenEqualWarnings() {
        val older = cyclone(2, id = "old", issued = now - 5 * hour)
        val newer = cyclone(2, id = "new", issued = now - hour)
        assertEquals("new", pickId(older, newer))
    }

    @Test fun bannerKeepsTimesAndKind() {
        val w = cyclone(3, expires = now + 6 * hour)
        val banner = WarningBanner.pick(listOf(w), AppLanguage.EN, now)!!
        assertEquals(WarningKind.CYCLONE, banner.kind)
        assertEquals(3, banner.cycloneClass)
        assertEquals(w.issuedAt, banner.issuedAtMs)
        assertEquals(w.expiresAt, banner.expiresAtMs)
    }
}
