package mu.koltar.format

import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals

class FormatsTest {
    @Test
    fun `durations under a minute, in minutes, and in hours and minutes`() {
        assertEquals(DurationParts.UnderOneMinute, Formats.duration(45.0))
        assertEquals(DurationParts.Minutes(1), Formats.duration(60.0))
        assertEquals(DurationParts.Minutes(42), Formats.duration(42 * 60.0 + 20))
        assertEquals(DurationParts.HoursMinutes(1, 0), Formats.duration(59 * 60.0 + 40))
        assertEquals(DurationParts.HoursMinutes(1, 5), Formats.duration(65 * 60.0))
    }

    @Test
    fun `short distances are in metres rounded to ten`() {
        assertEquals(DistanceParts.Metres("80"), Formats.distance(80.4, Locale.ENGLISH))
        assertEquals(DistanceParts.Metres("350"), Formats.distance(347.0, Locale.ENGLISH))
        assertEquals(DistanceParts.Metres("0"), Formats.distance(-5.0, Locale.ENGLISH))
    }

    @Test
    fun `kilometres use the locale decimal mark`() {
        assertEquals(DistanceParts.Kilometres("8.1"), Formats.distance(8_120.0, Locale.ENGLISH))
        assertEquals(DistanceParts.Kilometres("8,1"), Formats.distance(8_120.0, Locale.FRENCH))
        assertEquals(DistanceParts.Kilometres("1.0"), Formats.distance(960.0, Locale.ENGLISH))
        assertEquals(DistanceParts.Kilometres("47"), Formats.distance(46_800.0, Locale.FRENCH))
    }

    @Test
    fun `arrival clock follows the 12 or 24 hour setting in Mauritius time`() {
        val now = Instant.parse("2026-12-30T08:10:00Z") // 12:10 in Port Louis (UTC+4)
        val zone = ZoneId.of("Indian/Mauritius")
        assertEquals("12:52", Formats.arrivalClock(now, 42 * 60.0, zone, use24Hour = true, locale = Locale.FRENCH))
        assertEquals("12:52 PM", Formats.arrivalClock(now, 42 * 60.0, zone, use24Hour = false, locale = Locale.US).uppercase())
    }
}
