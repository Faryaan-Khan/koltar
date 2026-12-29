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

    @Test("Arrival time follows the locale's clock")
    func arrival() {
        let start = Date(timeIntervalSince1970: 0)
        let utc = TimeZone(identifier: "UTC")!
        #expect(ArrivalText.time(after: 1500, from: start, locale: Locale(identifier: "fr_FR"), timeZone: utc) == "00:25")
        #expect(ArrivalText.time(after: 1500, from: start, locale: Locale(identifier: "en_GB"), timeZone: utc) == "00:25")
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
