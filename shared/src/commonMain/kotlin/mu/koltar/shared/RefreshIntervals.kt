package mu.koltar.shared

/**
 * How often the apps ask the backend for each kind of data. These keep a full day of drivers
 * inside the free plans the backend runs on; ask for data sooner only on a user action, such as
 * opening the map or starting a route.
 */
object RefreshIntervals {
    const val REPORTS_MS: Long = 2 * 60_000L
    const val WARNINGS_MS: Long = 10 * 60_000L
    const val CLOSURES_MS: Long = 10 * 60_000L
    const val PROBE_BATCH_MS: Long = 2 * 60_000L
}
