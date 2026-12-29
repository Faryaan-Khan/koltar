package mu.koltar.report

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import mu.koltar.model.LatLng

@OptIn(ExperimentalCoroutinesApi::class)
class ReportControllerTest {
    private val fix = ReportFix(LatLng(-20.2, 57.5), headingDegrees = 90f, accuracyMetres = 8.0, ageMs = 1_000)

    @Test fun theBarShowsAtOnceAndLeavesAfterFiveSeconds() = runTest {
        val sink = LocalReportSink()
        val controller = ReportController(this, sink, clock = { 42L })
        controller.report(SheetReport.JAM, fix, road = "M1")
        val bar = assertIs<ReportBar.Sent>(controller.bar.value)
        assertEquals("M1", bar.road)
        assertNull(bar.subtype)
        runCurrent()
        assertEquals(1, sink.sent.size)
        advanceTimeBy(ReportController.UNDO_MS - 1)
        assertIs<ReportBar.Sent>(controller.bar.value)
        advanceTimeBy(2)
        assertNull(controller.bar.value)
        assertEquals(1, sink.sent.size, "the report stays sent when the bar times out")
    }

    @Test fun oneTapSendsTheReportWithNoSubtype() = runTest {
        val sink = LocalReportSink()
        val controller = ReportController(this, sink, clock = { 0L })
        controller.report(SheetReport.ACCIDENT, fix, road = "M2")
        runCurrent()
        val sent = sink.sent.single()
        assertEquals(SheetReport.ACCIDENT, sent.report.kind)
        assertNull(sent.subtype)
        assertNull(sent.side)
        advanceTimeBy(ReportController.UNDO_MS + 1)
        assertNull(sink.sent.single().subtype, "no subtype is added when the bar times out")
    }

    @Test fun aSubtypeRefinesTheSentReport() = runTest {
        val sink = LocalReportSink()
        val controller = ReportController(this, sink, clock = { 0L })
        controller.report(SheetReport.HAZARD, fix, road = null)
        controller.refine(ReportChoice(subtype = "pothole"))
        runCurrent()
        assertEquals("pothole", (controller.bar.value as ReportBar.Sent).subtype)
        assertEquals("pothole", sink.sent.single().subtype)
        // A choice from another type is ignored.
        controller.refine(ReportChoice(subtype = "standstill"))
        assertEquals("pothole", (controller.bar.value as ReportBar.Sent).subtype)
        advanceTimeBy(ReportController.UNDO_MS + 1)
    }

    @Test fun theSideOfTheRoadRefinesAlongsideTheSubtype() = runTest {
        val sink = LocalReportSink()
        val controller = ReportController(this, sink, clock = { 0L })
        controller.report(SheetReport.ACCIDENT, fix, road = null)
        controller.refine(ReportChoice(subtype = "major"))
        controller.refine(ReportChoice(side = ReportChoice.OTHER_SIDE))
        runCurrent()
        val bar = assertIs<ReportBar.Sent>(controller.bar.value)
        assertEquals("major", bar.subtype)
        assertEquals("other_side", bar.side)
        assertTrue(bar.isChosen(ReportChoice(subtype = "major")))
        assertTrue(bar.isChosen(ReportChoice(side = "other_side")))
        assertEquals(SentReport(sink.sent.single().report, subtype = "major", side = "other_side"), sink.sent.single())

        // Police reports take a side and no subtype; my_side is not offered for accidents.
        controller.report(SheetReport.POLICE, fix, road = null)
        controller.refine(ReportChoice(side = ReportChoice.OTHER_SIDE))
        runCurrent()
        assertEquals("other_side", sink.sent.last().side)
        assertNull(sink.sent.last().subtype)
        controller.report(SheetReport.ACCIDENT, fix, road = null)
        controller.refine(ReportChoice(side = ReportChoice.MY_SIDE))
        runCurrent()
        assertNull(sink.sent.last().side)
        advanceTimeBy(ReportController.UNDO_MS + 1)
    }

    @Test fun undoTakesTheReportBack() = runTest {
        val sink = LocalReportSink()
        val controller = ReportController(this, sink, clock = { 0L })
        controller.report(SheetReport.POLICE, fix, road = "Royal Road")
        controller.undo()
        runCurrent()
        assertNull(controller.bar.value)
        assertTrue(sink.sent.isEmpty())
    }

    @Test fun aFailedSendBecomesARetryLine() = runTest {
        var fail = true
        val sink = object : ReportSink {
            var sends = 0
            override suspend fun send(report: OutgoingReport): ReportReceipt {
                sends++
                if (fail) error("offline")
                return ReportReceipt("r")
            }
            override suspend fun refine(receipt: ReportReceipt, subtype: String?, side: String?) = Unit
            override suspend fun undo(receipt: ReportReceipt) = Unit
        }
        val controller = ReportController(this, sink, clock = { 0L })
        controller.report(SheetReport.FLOOD, fix, road = "B23")
        runCurrent()
        assertIs<ReportBar.Failed>(controller.bar.value)
        fail = false
        controller.retry()
        runCurrent()
        assertIs<ReportBar.Sent>(controller.bar.value)
        assertEquals(2, sink.sends)
        advanceTimeBy(ReportController.UNDO_MS + 1)
    }

    @Test fun theSheetOffersSevenTypesWithTheirChoices() {
        assertEquals(7, SheetReport.entries.size)
        assertEquals(listOf("moderate", "heavy", "standstill"), SheetReport.JAM.subtypes)
        assertEquals(listOf("my_side", "other_side"), SheetReport.POLICE.sides)
        assertTrue(SheetReport.POLICE.subtypes.isEmpty())
        assertEquals(listOf("minor", "major"), SheetReport.ACCIDENT.subtypes)
        assertEquals(listOf("other_side"), SheetReport.ACCIDENT.sides)
        assertTrue(SheetReport.SIGNAL.choices.isEmpty())
        assertTrue(SheetReport.CLOSED.choices.isEmpty())
    }

    @Test fun numberedRoadsTakeTheArticleInFrench() {
        assertEquals(RoadForm.NUMBERED, RoadNames.form("M1"))
        assertEquals(RoadForm.NUMBERED, RoadNames.form("A10"))
        assertEquals(RoadForm.NUMBERED, RoadNames.form("B23"))
        assertEquals(RoadForm.NAMED, RoadNames.form("Royal Road"))
        assertEquals(RoadForm.NAMED, RoadNames.form("Moka"))
        assertEquals(RoadForm.NONE, RoadNames.form(null))
        assertEquals(RoadForm.NONE, RoadNames.form(" "))
    }
}
