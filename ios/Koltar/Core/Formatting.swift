import Foundation

/// Distances as shown on Mauritian road signs: metres under a kilometre, then kilometres.
enum DistanceText {
    enum Unit: Equatable, Sendable {
        case metres
        case kilometres
    }

    struct Parts: Equatable, Sendable {
        var value: String
        var unit: Unit
    }

    /// Rounds like a driver reads a sign: 10 m steps up to 100 m, 50 m steps up to 1 km,
    /// one decimal up to 10 km, whole kilometres beyond.
    static func parts(metres: Double, locale: Locale) -> Parts {
        let metres = max(0, metres)
        let step: Double = metres < 100 ? 10 : 50
        let roundedMetres = (metres / step).rounded() * step
        if roundedMetres < 1000 {
            return Parts(value: String(Int(roundedMetres)), unit: .metres)
        }
        let km = metres / 1000
        let digits = km < 9.95 ? 1 : 0
        let value = km.formatted(
            .number
                .precision(.fractionLength(0...digits))
                .grouping(.never)
                .locale(locale)
        )
        return Parts(value: value, unit: .kilometres)
    }

    static func string(metres: Double, language: KoltarLanguage) -> String {
        let parts = parts(metres: metres, locale: language.locale)
        switch parts.unit {
        case .metres: return L10n.string("unit.metres", parts.value)
        case .kilometres: return L10n.string("unit.kilometres", parts.value)
        }
    }
}

/// Travel times: "Under a minute", "25 min", "1 h 5 min".
enum DurationText {
    enum Parts: Equatable, Sendable {
        case underOneMinute
        case minutes(Int)
        case hoursMinutes(hours: Int, minutes: Int)
    }

    static func parts(seconds: Double) -> Parts {
        let seconds = max(0, seconds)
        if seconds < 60 { return .underOneMinute }
        let totalMinutes = Int((seconds / 60).rounded())
        if totalMinutes < 60 { return .minutes(totalMinutes) }
        return .hoursMinutes(hours: totalMinutes / 60, minutes: totalMinutes % 60)
    }

    static func string(seconds: Double) -> String {
        switch parts(seconds: seconds) {
        case .underOneMinute:
            L10n.string("duration.under_one_minute")
        case let .minutes(minutes):
            L10n.string("duration.minutes", String(minutes))
        case let .hoursMinutes(hours, minutes):
            L10n.string("duration.hours_minutes", String(hours), String(minutes))
        }
    }

    /// Short form for the time label pinned on a route line.
    static func compact(seconds: Double) -> String {
        switch parts(seconds: seconds) {
        case .underOneMinute: L10n.string("duration.minutes", "1")
        case let .minutes(minutes): L10n.string("duration.minutes", String(minutes))
        case let .hoursMinutes(hours, minutes): L10n.string("duration.hours_minutes", String(hours), String(minutes))
        }
    }
}

/// Arrival clock time. A 24-hour locale gets two-digit hours ("00:25", "08:15"); a 12-hour
/// locale gets its own hour and day-period symbols ("12:25 AM"). The pattern is fixed here, so
/// the result depends only on the locale, the calendar and the time zone passed in.
enum ArrivalText {
    static func time(after seconds: Double, from now: Date, locale: Locale, timeZone: TimeZone = .autoupdatingCurrent) -> String {
        let date = now.addingTimeInterval(max(0, seconds))
        var calendar = Calendar(identifier: .gregorian)
        calendar.locale = locale
        calendar.timeZone = timeZone
        let format: Date.FormatString
        switch locale.hourCycle {
        case .zeroToTwentyThree, .oneToTwentyFour:
            format = "\(hour: .twoDigits(clock: .twentyFourHour, hourCycle: .zeroBased)):\(minute: .twoDigits)"
        case .zeroToEleven:
            format = twelveHour(locale: locale, hourCycle: .zeroBased)
        case .oneToTwelve:
            format = twelveHour(locale: locale, hourCycle: .oneBased)
        @unknown default:
            format = "\(hour: .twoDigits(clock: .twentyFourHour, hourCycle: .zeroBased)):\(minute: .twoDigits)"
        }
        let style = Date.VerbatimFormatStyle(format: format, locale: locale, timeZone: timeZone, calendar: calendar)
        return style.format(date)
    }

    /// Hour, minutes and the locale's day-period symbol, in the order the locale writes them.
    private static func twelveHour(
        locale: Locale,
        hourCycle: Date.FormatStyle.Symbol.VerbatimHour.HourCycle
    ) -> Date.FormatString {
        let hour = Date.FormatStyle.Symbol.VerbatimHour.defaultDigits(clock: .twelveHour, hourCycle: hourCycle)
        if dayPeriodFirst(locale: locale) {
            return "\(dayPeriod: .standard(.abbreviated)) \(hour: hour):\(minute: .twoDigits)"
        }
        return "\(hour: hour):\(minute: .twoDigits) \(dayPeriod: .standard(.abbreviated))"
    }

    /// True when the locale writes the day period before the hour ("오전 9:05").
    static func dayPeriodFirst(locale: Locale) -> Bool {
        guard let pattern = DateFormatter.dateFormat(fromTemplate: "hma", options: 0, locale: locale),
              let period = pattern.firstIndex(of: "a"),
              let hour = pattern.firstIndex(where: { $0 == "h" || $0 == "K" })
        else { return false }
        return period < hour
    }

    static func string(after seconds: Double, from now: Date = .now, language: KoltarLanguage) -> String {
        L10n.string("route.arrival", time(after: seconds, from: now, locale: language.locale))
    }
}
