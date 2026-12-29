@preconcurrency import FerrostarCore
@preconcurrency import FerrostarCoreFFI
import FerrostarMapLibreUI
import MapLibreSwiftDSL
import MapLibreSwiftUI
import SwiftUI
import UIKit

/// Turn-by-turn: the next manoeuvre in a dark panel at the top, the route as a wide tarmac
/// strip, and the two controls a driver needs (voice, End) as 64 pt targets at the bottom.
struct NavigationScreen: View {
    let model: AppModel
    let engine: RouteEngine

    @Environment(\.colorScheme) private var colorScheme
    @State private var camera: MapViewCamera = .automotiveNavigation()
    @State private var styleURL: URL?

    private var state: NavigationState? { engine.navigationState }

    private var styleKey: MapStyleProvider.Key {
        MapStyleProvider.Key(appearance: colorScheme == .dark ? .dark : .light, language: model.language)
    }

    private var hasArrived: Bool {
        if case .complete? = state?.tripState { return true }
        return false
    }

    var body: some View {
        ZStack {
            map
            VStack(spacing: 0) {
                InstructionPanel(state: state, arrived: hasArrived, language: model.language)
                Spacer(minLength: 0)
                HStack {
                    MapAttributionLabel()
                    Spacer()
                }
                .padding(.horizontal, KoltarMetrics.edge - 4)
                .padding(.bottom, 8)
                TripBar(
                    state: state,
                    isMuted: engine.isMuted,
                    language: model.language,
                    onMute: { engine.toggleMute() },
                    onEnd: { model.endNavigation() }
                )
            }
        }
        .task(id: styleKey) {
            styleURL = try? MapStyleProvider.styleURL(for: styleKey, config: model.config)
        }
        .onAppear { UIApplication.shared.isIdleTimerDisabled = true }
        .onDisappear { UIApplication.shared.isIdleTimerDisabled = false }
    }

    @ViewBuilder
    private var map: some View {
        if let styleURL {
            NavigationMapView(
                styleURL: styleURL,
                camera: $camera,
                navigationState: state,
                onStyleLoaded: { _ in camera = .automotiveNavigation() }
            )
            .navigationMapViewRouteOverlay { state in
                KoltarClosureLayers(closures: model.closures, dark: colorScheme == .dark)
                KoltarRouteLayers(
                    routes: state.map {
                        [RouteDrawing(id: 0, coordinates: $0.routeGeometry.map { Coordinate(latitude: $0.lat, longitude: $0.lng) }, timeLabel: "")]
                    } ?? [],
                    selectedID: 0,
                    dark: colorScheme == .dark,
                    scale: .driving,
                    destination: model.preview?.destination.coordinate,
                    showsLabels: false
                )
            }
            .mapUserAnnotationStyle(.koltar)
            .ignoresSafeArea()
        } else {
            Color(hex: colorScheme == .dark ? 0x14171A : 0xEEF1F2).ignoresSafeArea()
        }
    }
}

/// The next manoeuvre: glyph, distance (largest), then the instruction, wrapping as needed.
private struct InstructionPanel: View {
    let state: NavigationState?
    let arrived: Bool
    let language: KoltarLanguage

    @ScaledMetric(relativeTo: .largeTitle) private var distanceSize: CGFloat = 44
    @ScaledMetric(relativeTo: .largeTitle) private var glyphSize: CGFloat = 56

    var body: some View {
        HStack(alignment: .top, spacing: KoltarMetrics.edge) {
            Image(systemName: glyph)
                .font(.system(size: glyphSize * 0.7, weight: .bold))
                .frame(width: glyphSize, height: glyphSize)
                .contentTransition(.symbolEffect(.replace))
                .accessibilityHidden(true)
            VStack(alignment: .leading, spacing: 4) {
                if arrived {
                    Text(L10n.string("nav.arrived"))
                        .font(KoltarFont.streetName)
                } else {
                    if let metres = state?.currentProgress?.distanceToNextManeuver {
                        Text(DistanceText.string(metres: metres, language: language))
                            .font(.system(size: distanceSize, weight: .bold).monospacedDigit())
                            .contentTransition(.numericText())
                    }
                    Text(instruction)
                        .font(KoltarFont.streetName)
                        .fixedSize(horizontal: false, vertical: true)
                    if state?.isCalculatingNewRoute == true {
                        Text(L10n.string("nav.rerouting"))
                            .font(KoltarFont.body)
                            .foregroundStyle(Color(hex: 0xC9D0D7))
                    }
                }
            }
            Spacer(minLength: 0)
        }
        .foregroundStyle(.white)
        .padding(.horizontal, 20)
        .padding(.top, 8)
        .padding(.bottom, 20)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(
            // Runs up behind the status bar; only the bottom corners are rounded.
            UnevenRoundedRectangle(
                bottomLeadingRadius: KoltarMetrics.sheetCorner,
                bottomTrailingRadius: KoltarMetrics.sheetCorner
            )
            .fill(KoltarColor.koltar900)
            .ignoresSafeArea(edges: .top)
        )
        .accessibilityElement(children: .combine)
    }

    private var content: VisualInstructionContent? {
        state?.currentVisualInstruction?.primaryContent
    }

    private var glyph: String {
        if arrived { return ManeuverSymbol.name(type: "arrive", modifier: nil) }
        return ManeuverSymbol.name(
            type: content?.maneuverType.map { String(describing: $0) },
            modifier: content?.maneuverModifier.map { String(describing: $0) }
        )
    }

    private var instruction: String {
        content?.text ?? L10n.string("nav.unnamed_road")
    }
}

/// Arrival time, time and distance left, voice and End. Every control here is 64 pt.
private struct TripBar: View {
    let state: NavigationState?
    let isMuted: Bool
    let language: KoltarLanguage
    let onMute: () -> Void
    let onEnd: () -> Void

    var body: some View {
        GlassEffectContainer(spacing: 4) {
            HStack(spacing: 8) {
                VStack(alignment: .leading, spacing: 2) {
                    if let progress = state?.currentProgress {
                        Text(ArrivalText.string(after: progress.durationRemaining, language: language))
                            .font(KoltarFont.arrival)
                            .contentTransition(.numericText())
                        Text(
                            [
                                DurationText.string(seconds: progress.durationRemaining),
                                DistanceText.string(metres: progress.distanceRemaining, language: language),
                            ].joined(separator: ", ")
                        )
                        .font(KoltarFont.summary)
                        .foregroundStyle(KoltarColor.secondaryText)
                    }
                }
                .foregroundStyle(KoltarColor.primaryText)
                .padding(.horizontal, KoltarMetrics.edge)
                .frame(maxWidth: .infinity, minHeight: KoltarMetrics.drivingButton, alignment: .leading)
                .padding(.vertical, 6)
                .glassEffect(.regular, in: .rect(cornerRadius: KoltarMetrics.sheetCorner))

                MapCircleButton(
                    systemImage: isMuted ? "speaker.slash.fill" : "speaker.wave.2.fill",
                    label: L10n.string(isMuted ? "nav.voice_unmute" : "nav.voice_mute"),
                    size: KoltarMetrics.drivingButton,
                    action: onMute
                )

                Button(action: onEnd) {
                    Text(L10n.string("nav.stop"))
                        .font(.headline)
                        .foregroundStyle(.white)
                        .multilineTextAlignment(.center)
                        .padding(.horizontal, KoltarMetrics.edge)
                        .frame(minWidth: 96, minHeight: KoltarMetrics.drivingButton)
                        .contentShape(.rect(cornerRadius: KoltarMetrics.buttonCorner))
                }
                .buttonStyle(.plain)
                .glassEffect(
                    .regular.tint(KoltarColor.flamboyantInk).interactive(),
                    in: .rect(cornerRadius: KoltarMetrics.buttonCorner)
                )
            }
        }
        .padding(.horizontal, 8)
        .padding(.bottom, 4)
    }
}
