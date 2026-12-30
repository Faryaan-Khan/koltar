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
import mu.koltar.shared.KoltarException
import mu.koltar.shared.reports.ReportSide
import mu.koltar.shared.reports.ReportSubtype
import mu.koltar.shared.reports.ReportType
import mu.koltar.shared.reports.SheetChoice

/** Keeps reports in memory, as the server would hold them. */
private class FakeSink : ReportSink {
    data class Held(val report: OutgoingReport, val subtype: ReportSubtype? = null, val side: ReportSide? = null)

    private var next = 0
    val held = linkedMapOf<String, Held>()
    val refines = mutableListOf<Pair<ReportSubtype?, ReportSide?>>()
    var sendError: Exception? = null
    var refineError: Exception? = null
    var queued = false
    var editableUntilMs: Long? = null

    override suspend fun send(report: OutgoingReport): ReportReceipt {
        sendError?.let { throw it }
        val id = "r${next++}"
        held[id] = Held(report)
        return ReportReceipt(id, queued, editableUntilMs)
    }

    override suspend fun refine(receipt: ReportReceipt, subtype: ReportSubtype?, side: ReportSide?) {
        refines += subtype to side
        refineError?.let { throw it }
        held[receipt.id] = held.getValue(receipt.id).copy(subtype = subtype, side = side)
    }

    override suspend fun undo(receipt: ReportReceipt) {
        held.remove(receipt.id)
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class ReportControllerTest {
    private val fix = ReportFix(LatLng(-20.2, 57.5), headingDegrees = 90f, accuracyMetres = 8.0, ageMs = 1_000)

    private fun ReportController.sent() = assertIs<ReportBar.Sent>(bar.value)

    private fun ReportBar.Sent.choice(key: String) = choices.first { it.key == key }

    @Test fun theBarShowsAtOnceAndLeavesWhenTheEditWindowEndsWithNoAnswerDeadline() = runTest {
        val sink = FakeSink()
        val controller = ReportController(this, sink, clock = { 42L })
        controller.report(SheetReport.JAM, fix, road = "M1")
        val bar = controller.sent()
        assertEquals("M1", bar.road)
        assertNull(bar.subtype)
        runCurrent()
        assertEquals(1, sink.held.size)
        advanceTimeBy(ReportController.UNDO_MS - 1)
        assertIs<ReportBar.Sent>(controller.bar.value)
        advanceTimeBy(2)
        assertNull(controller.bar.value)
        assertEquals(1, sink.held.size, "the report stays sent when the bar times out")
    }

    @Test fun theBarLeavesAtTheServersEditDeadline() = runTest {
        val sink = FakeSink().apply { editableUntilMs = 20_000L }
        val controller = ReportController(this, sink, clock = { testScheduler.currentTime })
        controller.report(SheetReport.JAM, fix, road = "M1")
        runCurrent()
        assertEquals(20_000L, controller.sent().endsAtMs)
        advanceTimeBy(20_000L - 1)
        assertIs<ReportBar.Sent>(controller.bar.value)
        advanceTimeBy(2)
        assertNull(controller.bar.value)
    }

    @Test fun aDeadlineFurtherThanTheWindowIsHeldToTheWindow() = runTest {
        val sink = FakeSink().apply { editableUntilMs = 10 * ReportController.UNDO_MS }
        val controller = ReportController(this, sink, clock = { testScheduler.currentTime })
        controller.report(SheetReport.POLICE, fix, road = null)
        runCurrent()
        assertEquals(ReportController.UNDO_MS, controller.sent().endsAtMs)
        advanceTimeBy(ReportController.UNDO_MS + 1)
        assertNull(controller.bar.value)
    }

    @Test fun oneTapSendsTheTypeAlone() = runTest {
        val sink = FakeSink()
        val controller = ReportController(this, sink, clock = { 0L })
        controller.report(SheetReport.ACCIDENT, fix, road = "M2")
        runCurrent()
        val held = sink.held.values.single()
        assertEquals(SheetReport.ACCIDENT, held.report.kind)
        assertNull(held.subtype)
        assertNull(held.side)
        advanceTimeBy(ReportController.UNDO_MS + 1)
        assertTrue(sink.refines.isEmpty(), "nothing more is sent when the bar times out")
    }

    @Test fun theCapsulesComeFromTheSharedReportSheet() = runTest {
        val controller = ReportController(this, FakeSink(), clock = { 0L })
        controller.report(SheetReport.HAZARD, fix, road = null)
        assertEquals(
            listOf("sub_haz_object", "sub_haz_pothole", "sub_haz_vehicle", "sub_haz_animal", "sub_haz_fog", "sub_haz_slippery", "sub_haz_lane"),
            controller.sent().choices.map { it.key },
        )
        controller.report(SheetReport.POLICE, fix, road = null)
        assertEquals(listOf("sub_police_mine", "sub_police_other"), controller.sent().choices.map { it.key })
        controller.report(SheetReport.CLOSED, fix, road = null)
        assertEquals(listOf("cl_both"), controller.sent().choices.map { it.key })
        controller.report(SheetReport.SIGNAL, fix, road = null)
        assertTrue(controller.sent().choices.isEmpty())
        advanceTimeBy(ReportController.UNDO_MS + 1)
    }

    @Test fun aCapsuleRefinesTheSentReport() = runTest {
        val sink = FakeSink()
        val controller = ReportController(this, sink, clock = { 0L })
        controller.report(SheetReport.HAZARD, fix, road = null)
        controller.refine(controller.sent().choice("sub_haz_pothole"))
        runCurrent()
        assertEquals(ReportSubtype.HAZARD_POTHOLE, controller.sent().subtype)
        assertEquals(ReportSubtype.HAZARD_POTHOLE, sink.held.values.single().subtype)
        // A capsule from another type is ignored.
        controller.refine(ReportChoice("sub_jam_standstill", SheetChoice(ReportType.JAM, ReportSubtype.JAM_STANDSTILL, null)))
        runCurrent()
        assertEquals(ReportSubtype.HAZARD_POTHOLE, controller.sent().subtype)
        assertEquals(1, sink.refines.size)
        advanceTimeBy(ReportController.UNDO_MS + 1)
    }

    @Test fun theSideRefinesAlongsideTheSubtype() = runTest {
        val sink = FakeSink()
        val controller = ReportController(this, sink, clock = { 0L })
        controller.report(SheetReport.ACCIDENT, fix, road = null)
        controller.refine(controller.sent().choice("sub_acc_major"))
        controller.refine(controller.sent().choice("sub_acc_other"))
        runCurrent()
        val bar = controller.sent()
        assertEquals(ReportSubtype.ACCIDENT_MAJOR, bar.subtype)
        assertEquals(ReportSide.OTHER_SIDE, bar.side)
        assertTrue(bar.isChosen(bar.choice("sub_acc_major")))
        assertTrue(bar.isChosen(bar.choice("sub_acc_other")))
        assertEquals(listOf<Pair<ReportSubtype?, ReportSide?>>(ReportSubtype.ACCIDENT_MAJOR to null, ReportSubtype.ACCIDENT_MAJOR to ReportSide.OTHER_SIDE), sink.refines)

        // Police takes a side and no subtype.
        controller.report(SheetReport.POLICE, fix, road = null)
        controller.refine(controller.sent().choice("sub_police_other"))
        runCurrent()
        assertEquals(ReportSide.OTHER_SIDE, sink.held.values.last().side)
        assertNull(sink.held.values.last().subtype)
        advanceTimeBy(ReportController.UNDO_MS + 1)
    }

    @Test fun bothDirectionsSendsSideBoth() = runTest {
        val sink = FakeSink()
        val controller = ReportController(this, sink, clock = { 0L })
        controller.report(SheetReport.CLOSED, fix, road = null)
        controller.refine(controller.sent().choice("cl_both"))
        runCurrent()
        assertEquals(ReportSide.BOTH, controller.sent().side)
        assertEquals(listOf<Pair<ReportSubtype?, ReportSide?>>(null to ReportSide.BOTH), sink.refines)
        advanceTimeBy(ReportController.UNDO_MS + 1)
    }

    @Test fun closuresAddTheTowardsCapsulesWhenFound() = runTest {
        val towards = listOf(
            ReportChoice(ReportChoice.TOWARDS_KEY, SheetChoice(ReportType.CLOSURE, null, ReportSide.MY_SIDE), "Curepipe"),
            ReportChoice(ReportChoice.TOWARDS_KEY, SheetChoice(ReportType.CLOSURE, null, ReportSide.OTHER_SIDE), "Port Louis"),
        )
        val sink = FakeSink()
        val controller = ReportController(this, sink, clock = { 0L }, towardsChoices = { towards })
        controller.report(SheetReport.CLOSED, fix, road = null)
        runCurrent()
        assertEquals(listOf("Curepipe", "Port Louis", null), controller.sent().choices.map { it.place })
        controller.refine(controller.sent().choices[1])
        runCurrent()
        assertEquals(ReportSide.OTHER_SIDE, sink.held.values.single().side)
        assertTrue(controller.sent().isChosen(towards[1]))
        assertTrue(!controller.sent().isChosen(towards[0]))
        advanceTimeBy(ReportController.UNDO_MS + 1)
    }

    @Test fun aFailedLookupLeavesOnlyBothDirections() = runTest {
        val controller = ReportController(this, FakeSink(), clock = { 0L }, towardsChoices = { error("offline") })
        controller.report(SheetReport.CLOSED, fix, road = null)
        runCurrent()
        assertEquals(listOf("cl_both"), controller.sent().choices.map { it.key })
        advanceTimeBy(ReportController.UNDO_MS + 1)
    }

    @Test fun aRefineRefusalShowsItsCode() = runTest {
        val sink = FakeSink().apply { refineError = KoltarException("edit_window_closed") }
        val controller = ReportController(this, sink, clock = { 0L })
        controller.report(SheetReport.JAM, fix, road = null)
        controller.refine(controller.sent().choice("sub_jam_heavy"))
        runCurrent()
        assertEquals(ReportError("edit_window_closed"), controller.sent().error)
        sink.refineError = IllegalStateException("broken")
        controller.refine(controller.sent().choice("sub_jam_standstill"))
        runCurrent()
        assertEquals(ReportError(ReportController.UNKNOWN_CODE), controller.sent().error)
        advanceTimeBy(ReportController.UNDO_MS + 1)
    }

    @Test fun aQueuedReportSaysSo() = runTest {
        val sink = FakeSink().apply { queued = true }
        val controller = ReportController(this, sink, clock = { 0L })
        controller.report(SheetReport.FLOOD, fix, road = null)
        runCurrent()
        assertTrue(controller.sent().queued)
        advanceTimeBy(ReportController.UNDO_MS + 1)
    }

    @Test fun undoTakesTheReportBack() = runTest {
        val sink = FakeSink()
        val controller = ReportController(this, sink, clock = { 0L })
        controller.report(SheetReport.POLICE, fix, road = "Royal Road")
        controller.undo()
        runCurrent()
        assertNull(controller.bar.value)
        assertTrue(sink.held.isEmpty())
    }

    @Test fun undoStillReachesAReportReplacedByANewOne() = runTest {
        val sink = FakeSink()
        val controller = ReportController(this, sink, clock = { 0L })
        controller.report(SheetReport.POLICE, fix, road = null)
        controller.undo()
        controller.report(SheetReport.JAM, fix, road = null)
        runCurrent()
        assertEquals(listOf(SheetReport.JAM), sink.held.values.map { it.report.kind })
        advanceTimeBy(ReportController.UNDO_MS + 1)
    }

    @Test fun aRefusalBecomesARetryLineWithItsReason() = runTest {
        val sink = FakeSink().apply { sendError = ReportSendException("report_cooldown", retryAtMs = 90_000L) }
        val controller = ReportController(this, sink, clock = { 0L })
        controller.report(SheetReport.FLOOD, fix, road = "B23")
        runCurrent()
        val failed = assertIs<ReportBar.Failed>(controller.bar.value)
        assertEquals(ReportError("report_cooldown", 90_000L), failed.error)
        sink.sendError = null
        controller.retry()
        runCurrent()
        assertIs<ReportBar.Sent>(controller.bar.value)
        assertEquals(1, sink.held.size)
        advanceTimeBy(ReportController.UNDO_MS + 1)
    }

    @Test fun anyOtherFailureIsARetryLineWithNoReason() = runTest {
        val sink = FakeSink().apply { sendError = IllegalStateException("offline") }
        val controller = ReportController(this, sink, clock = { 0L })
        controller.report(SheetReport.JAM, fix, road = null)
        runCurrent()
        assertNull(assertIs<ReportBar.Failed>(controller.bar.value).error)
    }

    @Test fun theSheetOffersSevenTypes() {
        assertEquals(7, SheetReport.entries.size)
        assertEquals(
            listOf(ReportType.JAM, ReportType.POLICE, ReportType.ACCIDENT, ReportType.HAZARD, ReportType.FLOOD, ReportType.CLOSURE, ReportType.TRAFFIC_LIGHT),
            SheetReport.entries.map { it.type },
        )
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
