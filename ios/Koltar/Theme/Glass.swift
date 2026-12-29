import Foundation
import Observation
import SwiftUI
import UIKit

/// The four surface levels over the map, from lightest to heaviest.
enum KoltarGlassLevel: Int, Sendable, Comparable, CaseIterable {
    /// Icon-only map buttons over a calm map. Glyphs only, never text.
    case clear
    /// Search capsule, route top bar, snackbar, map buttons when the map is busy.
    case regular
    /// Open sheets, alerts, anything over a busy map.
    case thick
    /// Driving instruction panel, End, banners, and every fallback.
    case solid

    static func < (lhs: Self, rhs: Self) -> Bool { lhs.rawValue < rhs.rawValue }

    /// One level up for a busy map. Thick is the top of the glass range.
    var steppedUp: KoltarGlassLevel {
        switch self {
        case .clear: .regular
        case .regular, .thick: .thick
        case .solid: .solid
        }
    }
}

/// What the phone and the user ask of every glass surface.
struct GlassEnvironment: Sendable, Equatable {
    /// Reduce Transparency, Low Power Mode, a serious thermal state, or the Solid controls setting.
    var solidFallback = false
    /// Increase Contrast.
    var increaseContrast = false
    /// The car is moving faster than 10 km/h.
    var moving = false
    /// Satellite or terrain imagery is on.
    var imagery = false
}

/// The legibility rule from the materials: which level a surface draws at right now.
enum GlassLevelRule {
    static func level(
        resting: KoltarGlassLevel,
        busyBehind: Bool,
        environment: GlassEnvironment,
        carriesText: Bool
    ) -> KoltarGlassLevel {
        if resting == .solid || environment.solidFallback { return .solid }
        if environment.increaseContrast { return carriesText ? .solid : .thick }
        if busyBehind || environment.moving || environment.imagery { return resting.steppedUp }
        return resting
    }
}

/// Keeps a raised surface raised for two seconds after the busy map behind it calms down,
/// so the level does not flicker as the map pans.
struct GlassLevelHold: Sendable, Equatable {
    static let holdSeconds: TimeInterval = 2

    private(set) var lastBusy: Date?

    /// Records whether the map is busy at `now` and answers whether the surface stays raised.
    mutating func update(busy: Bool, at now: Date) -> Bool {
        if busy {
            lastBusy = now
            return true
        }
        guard let lastBusy else { return false }
        return now.timeIntervalSince(lastBusy) < Self.holdSeconds
    }

    func isRaised(at now: Date) -> Bool {
        guard let lastBusy else { return false }
        return now.timeIntervalSince(lastBusy) < Self.holdSeconds
    }
}

// MARK: Environment

extension EnvironmentValues {
    /// Set once at the root from `GlassConditionsMonitor` and the settings, raised for driving.
    @Entry var koltarGlass: GlassEnvironment = GlassEnvironment()
    /// Map controls whose bounds have the route, a pin or a label under them, by control id.
    @Entry var koltarBusyControls: Set<String> = []
}

/// Watches the phone states that turn glass solid: Low Power Mode and the thermal state.
/// Reduce Transparency and Increase Contrast come from the SwiftUI environment.
@MainActor
@Observable
final class GlassConditionsMonitor {
    private(set) var lowPower: Bool
    private(set) var thermalLimit: Bool

    @ObservationIgnored private var observers: [any NSObjectProtocol] = []

    init(processInfo: ProcessInfo = .processInfo) {
        lowPower = processInfo.isLowPowerModeEnabled
        thermalLimit = Self.isLimiting(processInfo.thermalState)
    }

    /// Starts listening; call once from the root view.
    func start() {
        guard observers.isEmpty else { return }
        let center = NotificationCenter.default
        observers.append(center.addObserver(forName: .NSProcessInfoPowerStateDidChange, object: nil, queue: .main) { [weak self] _ in
            MainActor.assumeIsolated { self?.lowPower = ProcessInfo.processInfo.isLowPowerModeEnabled }
        })
        observers.append(center.addObserver(forName: ProcessInfo.thermalStateDidChangeNotification, object: nil, queue: .main) { [weak self] _ in
            MainActor.assumeIsolated { self?.thermalLimit = Self.isLimiting(ProcessInfo.processInfo.thermalState) }
        })
    }

    nonisolated static func isLimiting(_ state: ProcessInfo.ThermalState) -> Bool {
        state == .serious || state == .critical
    }
}

// MARK: Drawing

extension View {
    /// Draws a Koltar surface at `level`, stepping up when the map behind it is busy and
    /// swapping to its solid twin when the phone or the user asks for it. The shape and the
    /// layout stay the same at every level.
    ///
    /// - Parameters:
    ///   - controlID: id under which the map reports a busy background for this control.
    ///   - carriesText: true when the surface holds text (it goes solid with Increase Contrast).
    ///   - solidFill: fill of the solid level; nil uses the solid twin (white, koltar-700 in dark).
    ///   - interactive: true for controls the user presses.
    func koltarGlass(
        _ level: KoltarGlassLevel,
        in shape: some Shape = Capsule(),
        controlID: String? = nil,
        carriesText: Bool = true,
        solidFill: KoltarColorToken? = nil,
        interactive: Bool = false
    ) -> some View {
        modifier(KoltarGlassModifier(
            resting: level,
            shape: shape,
            controlID: controlID,
            carriesText: carriesText,
            solidFill: solidFill,
            interactive: interactive
        ))
    }
}

private struct KoltarGlassModifier<S: Shape>: ViewModifier {
    let resting: KoltarGlassLevel
    let shape: S
    let controlID: String?
    let carriesText: Bool
    let solidFill: KoltarColorToken?
    let interactive: Bool

    @Environment(\.koltarGlass) private var glassEnvironment
    @Environment(\.koltarBusyControls) private var busyControls
    @Environment(\.accessibilityReduceTransparency) private var reduceTransparency
    @Environment(\.colorSchemeContrast) private var contrast
    @Environment(\.colorScheme) private var colorScheme

    private var level: KoltarGlassLevel {
        var environment = glassEnvironment
        environment.solidFallback = environment.solidFallback || reduceTransparency
        environment.increaseContrast = environment.increaseContrast || contrast == .increased
        return GlassLevelRule.level(
            resting: resting,
            busyBehind: controlID.map(busyControls.contains) ?? false,
            environment: environment,
            carriesText: carriesText
        )
    }

    private var dark: Bool { colorScheme == .dark }

    /// Glass for the level. Koltar's clear and regular both use the system regular glass:
    /// Apple's clear variant is meant for photos and video and needs a dimming layer over a map.
    private var glass: Glass {
        switch level {
        case .clear, .regular:
            return .regular.interactive(interactive)
        case .thick:
            let tint = dark
                ? KoltarPalette.koltar700.color(dark: true).opacity(0.45)
                : KoltarPalette.white.color(dark: false).opacity(0.35)
            return .regular.tint(tint).interactive(interactive)
        case .solid:
            return .identity
        }
    }

    private var solidColor: Color {
        if let solidFill { return solidFill.color }
        return dark ? KoltarPalette.koltar700.color(dark: true) : KoltarPalette.white.color(dark: false)
    }

    func body(content: Content) -> some View {
        let isSolid = level == .solid
        content
            .background {
                ZStack {
                    shape.fill(solidColor)
                    GlassEdge(shape: shape, dark: dark)
                }
                .compositingGroup()
                .modifier(GlassShadow(dark: dark))
                .opacity(isSolid ? 1 : 0)
            }
            .glassEffect(glass, in: shape)
            .animation(KoltarMotion.focusShift, value: level)
    }
}

/// The inner edge highlight, and in light the outer hairline that keeps white on white apart.
private struct GlassEdge<S: Shape>: View {
    let shape: S
    let dark: Bool

    var body: some View {
        let top = dark ? 0.22 : 0.70
        let bottom = dark ? 0.06 : 0.20
        ZStack {
            shape
                .stroke(
                    LinearGradient(
                        colors: [.white.opacity(top), .white.opacity(bottom)],
                        startPoint: .top,
                        endPoint: .bottom
                    ),
                    lineWidth: 1
                )
                .padding(0.5)
            if !dark {
                shape.stroke(KoltarPalette.koltar900.color(dark: false).opacity(0.08), lineWidth: 0.5)
            }
        }
        .allowsHitTesting(false)
    }
}

/// The glass family's two-layer shadow: soft, dark, never coloured.
private struct GlassShadow: ViewModifier {
    let dark: Bool

    func body(content: Content) -> some View {
        let ink = dark ? Color.black : KoltarPalette.koltar900.color(dark: false)
        content
            .shadow(color: ink.opacity(dark ? 0.30 : 0.12), radius: 1, y: 1)
            .shadow(color: ink.opacity(dark ? 0.40 : 0.16), radius: 8, y: 4)
    }
}

/// The same two-layer shadow for solid controls that are not glass, like the Report button.
extension View {
    func koltarShadow(dark: Bool) -> some View {
        modifier(GlassShadow(dark: dark))
    }
}
