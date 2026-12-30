import Foundation
import Testing
@testable import KoltarApp

@Suite("Design tokens")
struct TokenTests {
    @Test("Every recorded text and graphics pair has the contrast the design system lists")
    func contrastPairs() {
        for pair in KoltarContrastPairs.text + KoltarContrastPairs.graphics {
            let ratio = KoltarContrast.ratio(pair.foreground, pair.background)
            #expect(abs(ratio - pair.ratio) < 0.02, "\(String(pair.foreground, radix: 16)) on \(String(pair.background, radix: 16)): \(ratio)")
        }
    }

    @Test("Text pairs reach 4.5:1 and graphics 3:1")
    func contrastFloors() {
        for pair in KoltarContrastPairs.text {
            #expect(KoltarContrast.ratio(pair.foreground, pair.background) >= 4.5)
        }
        for pair in KoltarContrastPairs.graphics {
            #expect(KoltarContrast.ratio(pair.foreground, pair.background) >= 3)
        }
    }

    @Test("Driving text on the instruction panel reaches 7:1")
    func drivingText() {
        #expect(KoltarContrast.ratio(KoltarPalette.white.light, KoltarPalette.koltar900.light) >= 7)
        #expect(KoltarContrast.ratio(KoltarPalette.koltar200.light, KoltarPalette.koltar900.light) >= 7)
        #expect(KoltarContrast.ratio(KoltarPalette.white.light, KoltarPalette.koltar700.light) >= 7)
    }

    @Test("Colour names are the design names, each once")
    func colourNames() {
        let names = KoltarPalette.all.map(\.name)
        #expect(Set(names).count == names.count)
        #expect(names.contains("paint-yellow"))
        #expect(KoltarPalette.paintYellow.light == 0xF2B728)
        #expect(KoltarPalette.mapLand.light == 0xEEF1F2 && KoltarPalette.mapLand.dark == 0x14171A)
    }

    @Test("Glass over the darkest route strip keeps regular text above 4.5:1")
    func glassWorstCase() {
        let light = KoltarContrast.composite(KoltarGlassTokens.regular.lightTint, alpha: KoltarGlassTokens.regular.lightAlpha, over: KoltarPalette.koltar900.light)
        #expect(KoltarContrast.ratio(KoltarPalette.koltar500.light, light) >= 4.5)
        let dark = KoltarContrast.composite(KoltarGlassTokens.regular.darkTint, alpha: KoltarGlassTokens.regular.darkAlpha, over: KoltarPalette.white.light)
        #expect(KoltarContrast.ratio(KoltarPalette.koltar200.light, dark) >= 4.5)
    }

    @Test("Capped styles stop growing at their largest factor; others scale freely")
    func dynamicTypeCaps() {
        let distance = KoltarTypeScale.manoeuvreDistance
        #expect(distance.cappedSize(scaled: 44) == 44)
        #expect(distance.cappedSize(scaled: 100) == 44 * 1.35)
        #expect(KoltarTypeScale.body.cappedSize(scaled: 40) == 40)
        #expect(abs(distance.lineHeight(forSize: 44 * 1.35) - 48 * 1.35) < 0.001)
        #expect(KoltarTypeScale.instruction.fontWeight == .semibold)
        #expect(KoltarTypeScale.manoeuvreDistance.fontWeight == .bold)
    }

    @Test("Spring stiffness matches the Compose values within 2%")
    func springs() {
        let pairs: [(KoltarSpringToken, Double)] = [
            (KoltarSprings.snappy, 440), (KoltarSprings.standard, 250), (KoltarSprings.morph, 195),
            (KoltarSprings.confirm, 385), (KoltarSprings.driving, 320),
        ]
        for (spring, compose) in pairs {
            #expect(abs(spring.stiffness - compose) / compose < 0.02)
        }
        #expect(KoltarSprings.driving.dampingFraction == 1)
    }

    @Test("Ease-out runs from 0 to 1, moves early and never goes back")
    func easing() {
        let curve = KoltarEasing.out
        #expect(abs(curve.value(at: 0)) < 1e-6)
        #expect(abs(curve.value(at: 1) - 1) < 1e-6)
        #expect(curve.value(at: 0.5) > 0.5)
        var last = 0.0
        for step in 1...50 {
            let value = curve.value(at: Double(step) / 50)
            #expect(value >= last - 1e-9)
            last = value
        }
    }

    @Test("Rubber band follows less the further the drag goes, and keeps its direction")
    func rubberBand() {
        let d: CGFloat = 800
        #expect(RubberBand.offset(overshoot: 0, dimension: d) == 0)
        let near = RubberBand.offset(overshoot: 50, dimension: d)
        let far = RubberBand.offset(overshoot: 400, dimension: d)
        #expect(near > 0 && near < 50)
        #expect(far > near && far < 400 && far < d)
        #expect(RubberBand.offset(overshoot: -50, dimension: d) == -near)
        #expect(RubberBand.clamp(30, to: 0...100, dimension: d) == 30)
        #expect(RubberBand.clamp(150, to: 0...100, dimension: d) < 150)
        #expect(RubberBand.clamp(-20, to: 0...100, dimension: d) > -20)
    }
}

@Suite("Glass levels")
struct GlassTests {
    private let calm = GlassEnvironment()

    @Test("A busy map or a moving car raises a control one level, up to thick")
    func stepUp() {
        #expect(GlassLevelRule.level(resting: .clear, busyBehind: false, environment: calm, carriesText: false) == .clear)
        #expect(GlassLevelRule.level(resting: .clear, busyBehind: true, environment: calm, carriesText: false) == .regular)
        #expect(GlassLevelRule.level(resting: .regular, busyBehind: true, environment: calm, carriesText: true) == .thick)
        #expect(GlassLevelRule.level(resting: .thick, busyBehind: true, environment: calm, carriesText: true) == .thick)
        var moving = calm
        moving.moving = true
        #expect(GlassLevelRule.level(resting: .regular, busyBehind: false, environment: moving, carriesText: true) == .thick)
        var imagery = calm
        imagery.imagery = true
        #expect(GlassLevelRule.level(resting: .clear, busyBehind: false, environment: imagery, carriesText: false) == .regular)
    }

    @Test("Fallbacks swap to the solid twin; Increase Contrast makes text surfaces solid")
    func fallbacks() {
        var solid = calm
        solid.solidFallback = true
        for level in KoltarGlassLevel.allCases {
            #expect(GlassLevelRule.level(resting: level, busyBehind: false, environment: solid, carriesText: false) == .solid)
        }
        var contrast = calm
        contrast.increaseContrast = true
        #expect(GlassLevelRule.level(resting: .clear, busyBehind: false, environment: contrast, carriesText: false) == .thick)
        #expect(GlassLevelRule.level(resting: .regular, busyBehind: false, environment: contrast, carriesText: true) == .solid)
    }

    @Test("A raised control stays raised for two seconds after the cause leaves")
    func hold() {
        var hold = GlassLevelHold()
        let start = Date(timeIntervalSinceReferenceDate: 0)
        // update(...) is mutating, which #expect can't call inside its expression, so read it first.
        let idle = hold.update(busy: false, at: start)
        #expect(!idle)
        let raised = hold.update(busy: true, at: start)
        #expect(raised)
        let stillRaised = hold.update(busy: false, at: start.addingTimeInterval(1.9))
        #expect(stillRaised)
        let lowered = hold.update(busy: false, at: start.addingTimeInterval(2.1))
        #expect(!lowered)
    }

    @Test("The busy check runs at most every 500 ms and drops controls that left")
    func busyTracker() {
        var tracker = BusyTracker()
        let start = Date(timeIntervalSinceReferenceDate: 0)
        #expect(tracker.isDue(at: start))
        tracker.record(busy: ["locate"], among: ["locate", "search-capsule"], at: start)
        #expect(tracker.raised == ["locate"])
        #expect(!tracker.isDue(at: start.addingTimeInterval(0.3)))
        #expect(tracker.isDue(at: start.addingTimeInterval(0.5)))
        tracker.record(busy: [], among: ["locate", "search-capsule"], at: start.addingTimeInterval(1))
        #expect(tracker.raised == ["locate"])
        #expect(tracker.needsFollowUp(at: start.addingTimeInterval(1)))
        tracker.record(busy: [], among: ["search-capsule"], at: start.addingTimeInterval(3))
        #expect(tracker.raised.isEmpty)
        #expect(!tracker.needsFollowUp(at: start.addingTimeInterval(3)))
    }
}
