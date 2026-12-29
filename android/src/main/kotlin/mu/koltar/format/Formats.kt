package mu.koltar.format

import java.text.NumberFormat
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** A travel time split the way the strings need it: under a minute, minutes, or hours and minutes. */
sealed interface DurationParts {
    data object UnderOneMinute : DurationParts
    data class Minutes(val minutes: Int) : DurationParts
    data class HoursMinutes(val hours: Int, val minutes: Int) : DurationParts
}

/** A distance with its number already written for the locale, and the unit to show it with. */
sealed interface DistanceParts {
    val value: String

    data class Metres(override val value: String) : DistanceParts
    data class Kilometres(override val value: String) : DistanceParts
}

/** Formatting rules for times, distances and arrival clocks. Units are metric only. */
object Formats {
    fun duration(seconds: Double): DurationParts {
        if (seconds < 60.0) return DurationParts.UnderOneMinute
        val totalMinutes = (seconds / 60.0).roundToInt()
        return if (totalMinutes < 60) {
            DurationParts.Minutes(totalMinutes)
        } else {
            DurationParts.HoursMinutes(totalMinutes / 60, totalMinutes % 60)
        }
    }

    /**
     * Under 950 m: metres, to the metre below 100 m and rounded to 10 m above.
     * Under 10 km: one decimal, with the locale's decimal mark ("8.1" in English, "8,1" in French).
     * From 10 km: whole kilometres.
     */
    fun distance(metres: Double, locale: Locale): DistanceParts {
        val safe = metres.coerceAtLeast(0.0)
        if (safe < 950.0) {
            val rounded = if (safe < 100.0) safe.roundToLong() else (safe / 10.0).roundToLong() * 10
            return DistanceParts.Metres(NumberFormat.getIntegerInstance(locale).format(rounded))
        }
        val km = safe / 1000.0
        val format = NumberFormat.getNumberInstance(locale).apply {
            val decimals = if (km < 9.95) 1 else 0
            minimumFractionDigits = decimals
            maximumFractionDigits = decimals
        }
        return DistanceParts.Kilometres(format.format(km))
    }

    /** Clock time at arrival, in the phone's 12 or 24 hour setting. */
    fun arrivalClock(
        now: Instant,
        durationSeconds: Double,
        zone: ZoneId,
        use24Hour: Boolean,
        locale: Locale,
    ): String {
        val arrival = now.plusSeconds(durationSeconds.roundToLong()).atZone(zone)
        val pattern = if (use24Hour) "HH:mm" else "h:mm a"
        return DateTimeFormatter.ofPattern(pattern, locale).format(arrival)
    }
}
