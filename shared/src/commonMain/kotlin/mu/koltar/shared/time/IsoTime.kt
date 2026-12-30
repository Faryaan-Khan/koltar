package mu.koltar.shared.time

/**
 * ISO 8601 date-times as used by the backend (`2026-12-30T08:01:12+04:00`), written out by hand
 * so the code runs on every platform without a date library.
 */
object IsoTime {
    /** Mauritius Time is UTC+4 all year. */
    const val MAURITIUS_OFFSET_MINUTES = 240

    private const val MS_PER_MINUTE = 60_000L
    private const val MS_PER_DAY = 86_400_000L

    private val PATTERN = Regex(
        """(\d{4})-(\d{2})-(\d{2})[Tt ](\d{2}):(\d{2})(?::(\d{2})(?:[.,](\d{1,9}))?)?(Z|z|[+-]\d{2}(?::?\d{2})?)""",
    )

    /** Epoch milliseconds for [text]. Throws [IllegalArgumentException] when it is not a full date-time with an offset. */
    fun parse(text: String): Long {
        val m = PATTERN.matchEntire(text.trim()) ?: throw IllegalArgumentException("not an ISO 8601 date-time: $text")
        val g = m.groupValues
        val year = g[1].toInt()
        val month = g[2].toInt()
        val day = g[3].toInt()
        val hour = g[4].toInt()
        val minute = g[5].toInt()
        val second = g[6].ifEmpty { "0" }.toInt()
        val millis = g[7].padEnd(3, '0').take(3).ifEmpty { "0" }.toInt()
        require(month in 1..12 && day in 1..daysInMonth(year, month)) { "invalid date: $text" }
        require(hour in 0..23 && minute in 0..59 && second in 0..60) { "invalid time: $text" }
        val offsetMinutes = parseOffset(g[8])
        val days = daysFromCivil(year, month, day)
        val local = days * MS_PER_DAY + ((hour * 60L + minute) * 60L + second) * 1000L + millis
        return local - offsetMinutes * MS_PER_MINUTE
    }

    /** Like [parse], but null for null, blank or unreadable text. */
    fun parseOrNull(text: String?): Long? =
        if (text.isNullOrBlank()) null else runCatching { parse(text) }.getOrNull()

    /**
     * [epochMs] written with the given offset, whole seconds only, the way the backend writes
     * times: `2026-12-30T08:01:10+04:00`. Milliseconds are dropped, not rounded.
     */
    fun format(epochMs: Long, offsetMinutes: Int = MAURITIUS_OFFSET_MINUTES): String {
        val local = epochMs + offsetMinutes * MS_PER_MINUTE
        val days = floorDiv(local, MS_PER_DAY)
        val msOfDay = local - days * MS_PER_DAY
        val (y, mo, d) = civilFromDays(days)
        val secOfDay = msOfDay / 1000
        val h = secOfDay / 3600
        val mi = (secOfDay / 60) % 60
        val s = secOfDay % 60
        val sign = if (offsetMinutes < 0) '-' else '+'
        val off = if (offsetMinutes < 0) -offsetMinutes else offsetMinutes
        return buildString {
            append(pad(y.toLong(), 4)).append('-').append(pad(mo.toLong(), 2)).append('-').append(pad(d.toLong(), 2))
            append('T').append(pad(h, 2)).append(':').append(pad(mi, 2)).append(':').append(pad(s, 2))
            append(sign).append(pad((off / 60).toLong(), 2)).append(':').append(pad((off % 60).toLong(), 2))
        }
    }

    private fun parseOffset(s: String): Int {
        if (s == "Z" || s == "z") return 0
        val sign = if (s[0] == '-') -1 else 1
        val digits = s.substring(1).replace(":", "")
        val hours = digits.substring(0, 2).toInt()
        val minutes = if (digits.length >= 4) digits.substring(2, 4).toInt() else 0
        require(hours <= 18 && minutes <= 59) { "invalid offset: $s" }
        return sign * (hours * 60 + minutes)
    }

    private fun pad(v: Long, width: Int): String = v.toString().padStart(width, '0')

    private fun isLeap(y: Int) = (y % 4 == 0 && y % 100 != 0) || y % 400 == 0

    private fun daysInMonth(y: Int, m: Int): Int = when (m) {
        2 -> if (isLeap(y)) 29 else 28
        4, 6, 9, 11 -> 30
        else -> 31
    }

    private fun floorDiv(a: Long, b: Long): Long {
        val q = a / b
        return if ((a % b != 0L) && ((a < 0) != (b < 0))) q - 1 else q
    }

    // Howard Hinnant's days_from_civil and civil_from_days, proleptic Gregorian calendar.
    private fun daysFromCivil(year: Int, month: Int, day: Int): Long {
        val y = (if (month <= 2) year - 1 else year).toLong()
        val era = floorDiv(y, 400)
        val yoe = y - era * 400
        val mp = (month + 9) % 12
        val doy = (153 * mp + 2) / 5 + day - 1
        val doe = yoe * 365 + yoe / 4 - yoe / 100 + doy
        return era * 146_097 + doe - 719_468
    }

    private fun civilFromDays(days: Long): Triple<Int, Int, Int> {
        val z = days + 719_468
        val era = floorDiv(z, 146_097)
        val doe = z - era * 146_097
        val yoe = (doe - doe / 1460 + doe / 36_524 - doe / 146_096) / 365
        val doy = doe - (365 * yoe + yoe / 4 - yoe / 100)
        val mp = (5 * doy + 2) / 153
        val d = (doy - (153 * mp + 2) / 5 + 1).toInt()
        val m = (if (mp < 10) mp + 3 else mp - 9).toInt()
        val y = (yoe + era * 400 + if (m <= 2) 1 else 0).toInt()
        return Triple(y, m, d)
    }
}
