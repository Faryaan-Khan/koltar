package mu.koltar.shared.reports

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * What a driver can report. [wireId] is the value sent to and read from the reports API and
 * must never change once released.
 *
 * [lifetimeMinutes] is how long a report stays on the map with no confirmations.
 * [announceFromMetres] is how far ahead along the route the driver is warned.
 */
@Serializable
enum class ReportType(val wireId: String, val lifetimeMinutes: Int, val announceFromMetres: Int) {
    @SerialName("jam") JAM("jam", lifetimeMinutes = 45, announceFromMetres = 1_500),
    @SerialName("police") POLICE("police", lifetimeMinutes = 60, announceFromMetres = 800),
    @SerialName("accident") ACCIDENT("accident", lifetimeMinutes = 120, announceFromMetres = 1_200),
    @SerialName("hazard") HAZARD("hazard", lifetimeMinutes = 180, announceFromMetres = 600),
    @SerialName("flood") FLOOD("flood", lifetimeMinutes = 360, announceFromMetres = 2_000),
    @SerialName("closure") CLOSURE("closure", lifetimeMinutes = 1_440, announceFromMetres = 2_000),
    @SerialName("broken_light") BROKEN_LIGHT("broken_light", lifetimeMinutes = 720, announceFromMetres = 600);

    /** Closures and floods are sent to routing as areas to avoid; the rest only warn. */
    val avoidInRouting: Boolean get() = this == CLOSURE || this == FLOOD

    companion object {
        fun fromWireId(id: String): ReportType? = entries.firstOrNull { it.wireId == id }
    }
}
