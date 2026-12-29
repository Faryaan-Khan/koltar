package mu.koltar.shared

import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import mu.koltar.shared.reports.ReportSheet
import mu.koltar.shared.reports.ReportSide
import mu.koltar.shared.reports.ReportSubtype
import mu.koltar.shared.reports.ReportType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReportSheetTest {
    @Test fun choicesFollowTheBackendTable() {
        assertEquals(ReportSubtype.JAM_STANDSTILL, ReportSheet.choiceFor("sub_jam_standstill")!!.subtype)
        val police = ReportSheet.choiceFor("sub_police_other")!!
        assertEquals(ReportType.POLICE, police.type)
        assertNull("police sides are never a subtype", police.subtype)
        assertEquals(ReportSide.OTHER_SIDE, police.side)
        assertEquals(ReportSubtype.HAZARD_BLOCKED_LANE, ReportSheet.choiceFor("sub_haz_lane")!!.subtype)
        assertEquals(ReportSubtype.FLOOD_PASSABLE, ReportSheet.choiceFor("sub_flood_water")!!.subtype)
        assertEquals(ReportSide.BOTH, ReportSheet.choiceFor("cl_both")!!.side)
        assertNull(ReportSheet.choiceFor("cl_to_pl"))
    }

    @Test fun everyChoiceIsAllowedForItsType() {
        for (type in ReportType.entries) {
            for (key in ReportSheet.keysFor(type)) {
                val c = ReportSheet.choiceFor(key)!!
                assertTrue(key, c.type.accepts(c.subtype) && c.type.accepts(c.side))
            }
        }
    }

    @Test fun closureTowardsAPlaceAheadIsMySide() {
        // Driving south, Curepipe ahead, Port Louis behind.
        assertEquals(ReportSide.MY_SIDE, ReportSheet.closureTowards(bearingToPlaceDeg = 175.0, driverHeadingDeg = 180.0)!!.side)
        assertEquals(ReportSide.OTHER_SIDE, ReportSheet.closureTowards(bearingToPlaceDeg = 5.0, driverHeadingDeg = 180.0)!!.side)
        assertEquals(ReportSide.MY_SIDE, ReportSheet.closureTowards(bearingToPlaceDeg = 350.0, driverHeadingDeg = 10.0)!!.side)
        assertNull(ReportSheet.closureTowards(90.0, null))
    }

    @Test fun everySheetKeyHasEnglishAndFrenchText() {
        val en = Json.parseToJsonElement(File("strings/en.json").readText()).jsonObject
        val fr = Json.parseToJsonElement(File("strings/fr.json").readText()).jsonObject
        val keys = ReportType.entries.flatMap { ReportSheet.keysFor(it) } + "cl_both_sent"
        for (k in keys) assertTrue(k, k in en && k in fr)
    }
}
