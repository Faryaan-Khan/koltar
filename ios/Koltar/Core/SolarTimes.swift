import Foundation

/// Sunrise and sunset from the sunrise equation (solar elevation -0.833 degrees), accurate to a
/// minute or two, which is all the Auto theme needs.
enum SolarTimes {
    struct Day: Equatable, Sendable {
        var sunrise: Date
        var sunset: Date
    }

    /// Sunrise and sunset on the calendar day of `date` in `timeZone`, at `coordinate`.
    /// Nil during polar day or night, which never happens in Mauritius.
    static func day(containing date: Date, at coordinate: Coordinate, timeZone: TimeZone) -> Day? {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = timeZone
        guard let noon = calendar.date(bySettingHour: 12, minute: 0, second: 0, of: date) else { return nil }

        let julianNoon = noon.timeIntervalSince1970 / 86_400 + 2_440_587.5
        let n = (julianNoon - 2_451_545.0 + 0.0008).rounded()
        let jStar = n - coordinate.longitude / 360
        let meanAnomaly = (357.5291 + 0.985_600_28 * jStar).truncatingRemainder(dividingBy: 360)
        let m = meanAnomaly * .pi / 180
        let centre = 1.9148 * sin(m) + 0.0200 * sin(2 * m) + 0.0003 * sin(3 * m)
        let lambda = ((meanAnomaly + centre + 180 + 102.9372).truncatingRemainder(dividingBy: 360)) * .pi / 180
        let transit = 2_451_545.0 + jStar + 0.0053 * sin(m) - 0.0069 * sin(2 * lambda)
        let declination = asin(sin(lambda) * sin(23.4397 * .pi / 180))
        let latitude = coordinate.latitude * .pi / 180
        let cosHourAngle = (sin(-0.833 * .pi / 180) - sin(latitude) * sin(declination)) / (cos(latitude) * cos(declination))
        guard (-1...1).contains(cosHourAngle) else { return nil }
        let hourAngleDays = acos(cosHourAngle) * 180 / .pi / 360

        func instant(_ julian: Double) -> Date {
            Date(timeIntervalSince1970: (julian - 2_440_587.5) * 86_400)
        }
        return Day(sunrise: instant(transit - hourAngleDays), sunset: instant(transit + hourAngleDays))
    }

    /// True between sunset and the next sunrise.
    static func isDark(at date: Date, at coordinate: Coordinate, timeZone: TimeZone) -> Bool {
        guard let day = day(containing: date, at: coordinate, timeZone: timeZone) else { return false }
        return date < day.sunrise || date >= day.sunset
    }
}
