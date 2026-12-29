package mu.koltar.ui

import android.text.format.DateFormat
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import mu.koltar.R
import mu.koltar.format.DistanceParts
import mu.koltar.format.DurationParts
import mu.koltar.format.Formats
import mu.koltar.report.RoadForm
import mu.koltar.report.RoadNames

@Composable
@ReadOnlyComposable
fun currentLocale(): Locale = LocalConfiguration.current.locales[0]

@Composable
fun durationText(seconds: Double): String = when (val d = Formats.duration(seconds)) {
    DurationParts.UnderOneMinute -> stringResource(R.string.duration_under_one_minute)
    is DurationParts.Minutes -> stringResource(R.string.duration_minutes, d.minutes.toString())
    is DurationParts.HoursMinutes -> stringResource(R.string.duration_hours_minutes, d.hours.toString(), d.minutes.toString())
}

@Composable
fun distanceText(metres: Double): String = when (val d = Formats.distance(metres, currentLocale())) {
    is DistanceParts.Metres -> stringResource(R.string.unit_metres, d.value)
    is DistanceParts.Kilometres -> stringResource(R.string.unit_kilometres, d.value)
}

@Composable
fun arrivalText(durationSeconds: Double, now: Instant): String {
    val context = LocalContext.current
    val clock = Formats.arrivalClock(
        now = now,
        durationSeconds = durationSeconds,
        zone = ZoneId.systemDefault(),
        use24Hour = DateFormat.is24HourFormat(context),
        locale = currentLocale(),
    )
    return stringResource(R.string.route_arrival, clock)
}

/** The arrival time on the phone's clock (12 or 24 hour), with no words around it. */
@Composable
fun arrivalClock(durationSeconds: Double, now: Instant): String {
    val context = LocalContext.current
    return Formats.arrivalClock(
        now = now,
        durationSeconds = durationSeconds,
        zone = ZoneId.systemDefault(),
        use24Hour = DateFormat.is24HourFormat(context),
        locale = currentLocale(),
    )
}

/**
 * "[duration], [distance], via [road]": French puts "la" before a numbered road (par la M1) and
 * nothing before a named one (par Moka); without a road the line stops at the distance.
 */
@Composable
fun routeSummary(durationSeconds: Double, distanceMetres: Double, road: String?): String {
    val duration = durationText(durationSeconds)
    val distance = distanceText(distanceMetres)
    return when (RoadNames.form(road)) {
        RoadForm.NUMBERED -> stringResource(R.string.ui_route_summary, duration, distance, road!!)
        RoadForm.NAMED -> stringResource(R.string.ui_route_summary_named, duration, distance, road!!)
        RoadForm.NONE -> stringResource(R.string.ui_la_left, duration, distance)
    }
}

/** "via [road], [distance]" with the same article rule as [routeSummary]. */
@Composable
fun viaDistance(road: String?, distanceMetres: Double): String {
    val distance = distanceText(distanceMetres)
    return when (RoadNames.form(road)) {
        RoadForm.NUMBERED -> stringResource(R.string.ui_route_via_distance, road!!, distance)
        RoadForm.NAMED -> stringResource(R.string.ui_route_via_distance_named, road!!, distance)
        RoadForm.NONE -> distance
    }
}

/** [text] with the first match of [query] in semibold, as the search spec asks. */
fun highlightMatch(text: String, query: String): AnnotatedString {
    val start = if (query.isBlank()) -1 else text.indexOf(query.trim(), ignoreCase = true)
    if (start < 0) return AnnotatedString(text)
    val end = start + query.trim().length
    return buildAnnotatedString {
        append(text.substring(0, start))
        withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(text.substring(start, end)) }
        append(text.substring(end))
    }
}

/**
 * The string resource for a shared route error key (`route.blocked_by_closure` is
 * `R.string.route_blocked_by_closure`); any key without its own text reads as `route_failed`.
 */
@StringRes
fun routeErrorText(stringKey: String): Int = when (stringKey) {
    "route.no_road_link" -> R.string.route_no_road_link
    "route.blocked_by_closure" -> R.string.route_blocked_by_closure
    "route.outside_coverage" -> R.string.route_outside_coverage
    else -> R.string.route_failed
}
