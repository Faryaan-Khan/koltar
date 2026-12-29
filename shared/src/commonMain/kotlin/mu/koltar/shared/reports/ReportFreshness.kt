package mu.koltar.shared.reports

/**
 * Decides whether a report is still worth showing.
 *
 * A report lives for its type's lifetime counted from its last "still there" vote. Each net
 * "gone" vote cuts the remaining life by a third, and once "gone" votes outnumber the reporter
 * plus "still there" votes by two the report is hidden at once.
 */
object ReportFreshness {
    private const val MINUTE_MS = 60_000L

    fun expiresAtMs(report: Report): Long {
        val base = report.lastConfirmedAtMs + report.type.lifetimeMinutes * MINUTE_MS
        val net = report.gone - report.stillThere
        if (net <= 0) return base
        val remaining = base - report.lastConfirmedAtMs
        var shrunk = remaining.toDouble()
        repeat(net) { shrunk *= 2.0 / 3.0 }
        return report.lastConfirmedAtMs + shrunk.toLong()
    }

    fun isVisible(report: Report, nowMs: Long): Boolean {
        if (report.gone >= report.stillThere + 1 + 2) return false
        return nowMs < expiresAtMs(report)
    }

    /** 0..1, used to fade older reports on the map. */
    fun freshness(report: Report, nowMs: Long): Double {
        val start = report.lastConfirmedAtMs
        val end = expiresAtMs(report)
        if (nowMs >= end || !isVisible(report, nowMs)) return 0.0
        if (nowMs <= start) return 1.0
        return 1.0 - (nowMs - start).toDouble() / (end - start)
    }
}
