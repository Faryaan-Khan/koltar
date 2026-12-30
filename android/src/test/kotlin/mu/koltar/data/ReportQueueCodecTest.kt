package mu.koltar.data

import kotlin.test.Test
import kotlin.test.assertEquals
import mu.koltar.shared.api.FixDto
import mu.koltar.shared.api.NewReport
import mu.koltar.shared.reports.QueuedReport
import mu.koltar.shared.reports.RecentReport
import mu.koltar.shared.reports.ReportQueueState

class ReportQueueCodecTest {
    @Test fun aQueueSurvivesARestart() {
        val report = NewReport(
            type = "closure",
            lat = -20.24,
            lng = 57.49,
            heading = 180.0,
            fix = FixDto(-20.24, 57.49, 8.0, null, "2026-12-30T10:00:00+04:00"),
            clientId = "8f1c2a4e-1b2c-4d3e-8f00-123456789abc",
        )
        val state = ReportQueueState(
            pending = listOf(QueuedReport(report, createdAtMs = 1_000L, fixAtMs = 900L, attempts = 2, nextAttemptAtMs = 6_000L)),
            recent = listOf(RecentReport("closure", 1_000L)),
        )
        assertEquals(state, ReportQueueCodec.decode(ReportQueueCodec.encode(state)))
    }

    @Test fun nothingStoredOrUnreadableIsAnEmptyQueue() {
        assertEquals(ReportQueueState(), ReportQueueCodec.decode(null))
        assertEquals(ReportQueueState(), ReportQueueCodec.decode(""))
        assertEquals(ReportQueueState(), ReportQueueCodec.decode("{not json"))
        assertEquals(ReportQueueState(), ReportQueueCodec.decode("""{"pending":[{"oops":1}]}"""))
    }
}
