import FerrostarCoreFFI
import Foundation
import Testing
@testable import KoltarApp

@Suite("Driving text and state")
struct DrivingTests {
    @Test("Road numbers take the article in French, named roads do not")
    func roadNames() {
        for road in ["M1", "A1", "B12", "M2A"] {
            #expect(RoadName.isNumber(road))
            #expect(RoadName.key("route_summary", for: road) == "route_summary")
        }
        for road in ["Moka", "Royal Road", "m1", "Motorway"] {
            #expect(!RoadName.isNumber(road))
            #expect(RoadName.key("dd_via", for: road) == "dd_via_named")
        }
    }

    @Test("The Then row lowercases the first word unless it is a road number or capitals")
    func thenText() {
        #expect(ThenText.lowercasingFirstWord("Keep left toward Port Louis") == "keep left toward Port Louis")
        #expect(ThenText.lowercasingFirstWord("Serrez à gauche vers Port-Louis") == "serrez à gauche vers Port-Louis")
        #expect(ThenText.lowercasingFirstWord("M1 north") == "M1 north")
        #expect(ThenText.lowercasingFirstWord("SSR Street") == "SSR Street")
        #expect(ThenText.lowercasingFirstWord("") == "")
    }

    @Test("Roundabout exits follow the angle round the ring, clockwise")
    func roundaboutExits() {
        #expect(RoundaboutExit.exit(forDegrees: 85) == 1)
        #expect(RoundaboutExit.exit(forDegrees: 140) == 2)
        #expect(RoundaboutExit.exit(forDegrees: 180) == 3)
        #expect(RoundaboutExit.exit(forDegrees: 230) == 4)
        #expect(RoundaboutExit.exit(forDegrees: 300) == 5)
        #expect(RoundaboutExit.icon(forDegrees: nil) == .roundaboutExit3)
    }

    @Test("The lane row shows only for real lane data with a lane to use")
    func laneHint() {
        let left = LaneInfo(active: true, directions: ["left"], activeDirection: "left")
        let straight = LaneInfo(active: false, directions: ["straight"], activeDirection: nil)
        #expect(LaneHint.lanes([left, straight]) == [left, straight])
        #expect(LaneHint.lanes(nil).isEmpty)
        #expect(LaneHint.lanes([]).isEmpty)
        #expect(LaneHint.lanes([left]).isEmpty)
        #expect(LaneHint.lanes([straight, straight]).isEmpty)
        let unknown = LaneInfo(active: true, directions: [], activeDirection: nil)
        #expect(LaneHint.lanes([unknown, straight]).isEmpty)
    }

    @Test("Moving above 10 km/h, parked again after 5 s stopped")
    func motion() {
        var motion = DriveMotion()
        let start = Date(timeIntervalSinceReferenceDate: 0)
        #expect(motion.isParked(at: start))
        motion.update(speed: 15, at: start)
        #expect(motion.isMoving && !motion.isParked(at: start))
        motion.update(speed: 2, at: start.addingTimeInterval(1))
        #expect(motion.isMoving)
        motion.update(speed: 0.5, at: start.addingTimeInterval(2))
        #expect(!motion.isParked(at: start.addingTimeInterval(4)))
        #expect(motion.isParked(at: start.addingTimeInterval(7.1)))
        motion.update(speed: 0.4, at: start.addingTimeInterval(7.2))
        #expect(!motion.isMoving)
        motion.update(speed: nil, at: start.addingTimeInterval(8))
        #expect(!motion.isMoving)
    }

    @Test("Speeds in whole km/h; over the limit only above it")
    func speeds() {
        #expect(SpeedText.kmh(metresPerSecond: 20) == 72)
        #expect(SpeedText.kmh(metresPerSecond: -3) == 0)
        #expect(!SpeedText.isOver(speedKmh: 80, limitKmh: 80))
        #expect(SpeedText.isOver(speedKmh: 92, limitKmh: 80))
        #expect(!SpeedText.isOver(speedKmh: 84, limitKmh: 80, tolerance: 5))
        #expect(!SpeedText.isOver(speedKmh: 92, limitKmh: nil))
    }

    @Test("Speed limits are read from Valhalla's annotation")
    func speedLimits() {
        #expect(SpeedLimitReading.kmh(annotationJSON: #"{"maxspeed":{"speed":80,"unit":"km/h"},"speed":20.1}"#) == 80)
        #expect(SpeedLimitReading.kmh(annotationJSON: #"{"maxspeed":{"speed":30,"unit":"mph"}}"#) == 48)
        #expect(SpeedLimitReading.kmh(annotationJSON: #"{"maxspeed":{"unknown":true}}"#) == nil)
        #expect(SpeedLimitReading.kmh(annotationJSON: #"{"maxspeed":{"none":true}}"#) == nil)
        #expect(SpeedLimitReading.kmh(annotationJSON: #"{"speed":12}"#) == nil)
        #expect(SpeedLimitReading.kmh(annotationJSON: nil) == nil)
    }

    @Test("Lane glyphs follow the lane's direction")
    func lanes() {
        #expect(LaneGlyph.icon(for: "left") == .turnLeft)
        #expect(LaneGlyph.icon(for: "slight right") == .slightRight)
        #expect(LaneGlyph.icon(for: "sharp_left") == .sharpLeft)
        #expect(LaneGlyph.icon(for: "straight") == .straight)
        #expect(LaneGlyph.icon(for: "uturn") == .uturn)
    }

    @Test("Sound modes speak turns only with Voice on")
    func soundModes() {
        #expect(SoundMode.voiceOn.speaksTurns)
        #expect(!SoundMode.alertsOnly.speaksTurns)
        #expect(!SoundMode.mute.speaksTurns)
        #expect(SoundMode.allCases.map(\.titleKey) == ["voice_on", "voice_alerts_only", "voice_mute"])
    }
}

@Suite("Route reveal")
struct RouteRevealTests {
    private let line = [
        Coordinate(latitude: -20.16, longitude: 57.50),
        Coordinate(latitude: -20.20, longitude: 57.50),
        Coordinate(latitude: -20.24, longitude: 57.50),
    ]

    @Test("A prefix of the line ends at the right point")
    func prefix() {
        #expect(RouteGeometry.prefix(of: line, fraction: 1) == line)
        let start = RouteGeometry.prefix(of: line, fraction: 0)
        #expect(start.count == 2 && start[0] == line[0] && start[1] == line[0])
        let half = RouteGeometry.prefix(of: line, fraction: 0.5)
        #expect((2...3).contains(half.count))
        #expect(abs((half.last?.latitude ?? 0) - -20.20) < 1e-6)
        let quarter = RouteGeometry.prefix(of: line, fraction: 0.25)
        #expect(quarter.count == 2 && abs(quarter[1].latitude - -20.18) < 1e-6)
    }

    @Test("30 updates over 500 ms, then the alternatives fade in from 620 ms")
    func frames() {
        let frames = RouteReveal.frames()
        #expect(frames.count == RouteReveal.drawSteps + RouteReveal.fadeSteps)
        #expect(frames[RouteReveal.drawSteps - 1].at == .milliseconds(500))
        #expect(frames[RouteReveal.drawSteps - 1].fraction == 1)
        #expect(frames[RouteReveal.drawSteps].at > .milliseconds(620))
        #expect(frames.last?.at == .milliseconds(770))
        #expect(frames.last?.alternatesOpacity == 1)
        for (earlier, later) in zip(frames, frames.dropFirst()) {
            #expect(later.at > earlier.at)
            #expect(later.fraction >= earlier.fraction)
        }
        #expect(frames.prefix(RouteReveal.drawSteps).allSatisfy { $0.alternatesOpacity == 0 })
    }
}

@Suite("Sunset and French text")
struct SolarAndTextTests {
    private let mauritius = TimeZone(identifier: "Indian/Mauritius")!

    private func date(_ text: String) -> Date {
        let formatter = ISO8601DateFormatter()
        return formatter.date(from: text)!
    }

    @Test("Port Louis in late December: sunrise about 05:30, sunset about 18:55")
    func portLouisSummer() throws {
        let day = try #require(SolarTimes.day(containing: date("2026-12-29T08:00:00Z"), at: .portLouis, timeZone: mauritius))
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = mauritius
        let rise = calendar.dateComponents([.hour, .minute], from: day.sunrise)
        let set = calendar.dateComponents([.hour, .minute], from: day.sunset)
        let riseMinutes = rise.hour! * 60 + rise.minute!
        let setMinutes = set.hour! * 60 + set.minute!
        #expect(abs(riseMinutes - (5 * 60 + 30)) <= 15)
        #expect(abs(setMinutes - (18 * 60 + 55)) <= 15)
    }

    @Test("Days are longer in December than in June south of the equator")
    func seasons() throws {
        let december = try #require(SolarTimes.day(containing: date("2026-12-21T08:00:00Z"), at: .portLouis, timeZone: mauritius))
        let june = try #require(SolarTimes.day(containing: date("2026-06-21T08:00:00Z"), at: .portLouis, timeZone: mauritius))
        #expect(december.sunset.timeIntervalSince(december.sunrise) > june.sunset.timeIntervalSince(june.sunrise) + 3600)
    }

    @Test("Auto is dark at night and light at noon")
    func autoTheme() {
        #expect(SolarTimes.isDark(at: date("2026-12-29T19:00:00Z"), at: .portLouis, timeZone: mauritius))
        #expect(!SolarTimes.isDark(at: date("2026-12-29T08:00:00Z"), at: .portLouis, timeZone: mauritius))
    }

    @Test("Soft hyphens break long French words and come off for comparisons")
    func hyphenation() {
        let french = Locale(identifier: "fr_FR")
        let word = "Embouteillage"
        let hyphenated = SoftHyphenation.hyphenated(word, locale: french)
        #expect(SoftHyphenation.removing(from: hyphenated) == word)
        if CFStringIsHyphenationAvailableForLocale(french as CFLocale) {
            #expect(hyphenated.contains(SoftHyphenation.softHyphen))
            #expect(!hyphenated.hasPrefix("E\u{00AD}") && !hyphenated.hasSuffix("\u{00AD}e"))
        }
        #expect(SoftHyphenation.hyphenated("Police", locale: french) == "Police")
    }
}
