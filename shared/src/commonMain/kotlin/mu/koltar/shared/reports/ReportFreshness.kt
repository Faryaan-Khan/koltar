package mu.koltar.shared.reports

/**
 * Decides whether a report is still worth showing. The server decides how long a report lives
 * (votes push `expiresAt` out or bring it forward), so the app follows `expiresAt` and only adds
 * the confirmation gate for fixed cameras.
 */
object ReportFreshness {

    fun isVisible(report: Report, nowMs: Long): Boolean =
        nowMs < report.expiresAtMs && report.confirmations >= report.subtype.confirmationsToShow

    /** 1 when just confirmed down to 0 at expiry, used to fade older reports on the map. */
    fun freshness(report: Report, nowMs: Long): Double {
        val start = report.lastConfirmedAtMs
        val end = report.expiresAtMs
        if (!isVisible(report, nowMs) || end <= start) return 0.0
        if (nowMs <= start) return 1.0
        return 1.0 - (nowMs - start).toDouble() / (end - start)
    }
}
