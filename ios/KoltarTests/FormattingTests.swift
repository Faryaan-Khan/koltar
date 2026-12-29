import Foundation
import Testing
@testable import KoltarApp

@Suite("Distances, durations and arrival times")
struct FormattingTests {
    private let english = Locale(identifier: "en_MU")
    private let french = Locale(identifier: "fr_MU")

    @Test("Short distances round to 10 m, then 50 m", arguments: [
        (0.0, "0"), (4.0, "0"), (47.0, "50"), (94.0, "90"), (120.0, "100"), (480.0, "500"), (960.0, "950"),
    ])
    func metres(input: Double, expected: String) {
        #expect(DistanceText.parts(metres: input, locale: english) == .init(value: expected, unit: .metres))
    }

    @Test("Just under a kilometre reads as 1 km")
    func roundsUpToKilometre() {
        #expect(DistanceText.parts(metres: 990, locale: english) == .init(value: "1", unit: .kilometres))
    }

    @Test("Kilometres keep one decimal under 10 km, with the French decimal comma")
    func kilometres() {
        #expect(DistanceText.parts(metres: 8130, locale: english) == .init(value: "8.1", unit: .kilometres))
        #expect(DistanceText.parts(metres: 8130, locale: french) == .init(value: "8,1", unit: .kilometres))
        #expect(DistanceText.parts(metres: 3000, locale: english) == .init(value: "3", unit: .kilometres))
        #expect(DistanceText.parts(metres: 12_400, locale: french) == .init(value: "12", unit: .kilometres))
        #expect(DistanceText.parts(metres: 47_800, locale: english) == .init(value: "48", unit: .kilometres))
    }

    @Test("Negative distances never show")
    func negativeDistance() {
        #expect(DistanceText.parts(metres: -20, locale: english) == .init(value: "0", unit: .metres))
    }

    @Test("Durations", arguments: [
        (0.0, DurationText.Parts.underOneMinute),
        (59.0, .underOneMinute),
        (89.0, .minutes(1)),
        (1500.0, .minutes(25)),
        (3570.0, .hoursMinutes(hours: 1, minutes: 0)),
        (3900.0, .hoursMinutes(hours: 1, minutes: 5)),
        (7200.0, .hoursMinutes(hours: 2, minutes: 0)),
    ])
    func durations(seconds: Double, expected: DurationText.Parts) {
        #expect(DurationText.parts(seconds: seconds) == expected)
    }

    @Test("Arrival time follows the locale's clock, with two-digit hours on a 24-hour clock")
    func arrival() throws {
        let start = Date(timeIntervalSince1970: 0)
        let utc = try #require(TimeZone(identifier: "UTC"))
        func arrival(_ seconds: Double, _ locale: Locale) -> String {
            ArrivalText.time(after: seconds, from: start, locale: locale, timeZone: utc)
        }
        #expect(arrival(1500, Locale(identifier: "fr_FR")) == "00:25")
        #expect(arrival(1500, Locale(identifier: "en_GB")) == "00:25")
        #expect(arrival(8 * 3600 + 900, Locale(identifier: "fr_MU")) == "08:15")
        #expect(arrival(1500, Locale(identifier: "en_US")) == "12:25 AM")
        #expect(arrival(13 * 3600 + 300, Locale(identifier: "en_US")) == "1:05 PM")
    }

    @Test("A locale that carries the driver's 24-hour choice gets the 24-hour form")
    func arrivalHourCycle() throws {
        let utc = try #require(TimeZone(identifier: "UTC"))
        var components = Locale.Components(identifier: "en_US")
        components.hourCycle = .zeroToTwentyThree
        let locale = Locale(components: components)
        #expect(ArrivalText.time(after: 1500, from: Date(timeIntervalSince1970: 0), locale: locale, timeZone: utc) == "00:25")
    }
}

@Suite("App language")
struct KoltarLanguageTests {
    @Test("French for any French localisation, English otherwise", arguments: [
        ("fr", KoltarLanguage.fr), ("fr-MU", .fr), ("fr_FR", .fr), ("FR", .fr),
        ("en", .en), ("en-MU", .en), ("de", .en), ("mfe", .en),
    ])
    func fromLocalization(tag: String, expected: KoltarLanguage) {
        #expect(KoltarLanguage(localization: tag) == expected)
    }

    @Test("No localisation means English")
    func missing() {
        #expect(KoltarLanguage(localization: nil) == .en)
    }

    @Test("Voices: British English and French")
    func voices() {
        #expect(KoltarLanguage.en.voiceLanguage == "en-GB")
        #expect(KoltarLanguage.fr.voiceLanguage == "fr-FR")
    }
}
