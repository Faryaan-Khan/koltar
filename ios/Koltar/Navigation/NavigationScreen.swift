@preconcurrency import FerrostarCore
@preconcurrency import FerrostarCoreFFI
import FerrostarMapLibreUI
import MapLibre
import MapLibreSwiftDSL
import MapLibreSwiftUI
import SwiftUI
import UIKit

/// Turn-by-turn. The instruction panel holds the focus; the map buttons collapse to Voice and
/// Report on the right edge while the car moves; the arrival time sits at the bottom and opens
/// Drive details, where End lives until the car has been stopped for 5 s.
struct NavigationScreen: View {
    let model: AppModel
    let engine: RouteEngine

    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.koltarGlass) private var parentGlass
    @Namespace private var glassSpace
    @Namespace private var reportSpace

    @State private var camera: MapViewCamera = .automotiveNavigation()
    @State private var styleURL: URL?
    @State private var routeInsertBefore: String?
    @State private var motion = DriveMotion()
    @State private var now = Date()
    @State private var panel: Panel?
    @State private var overview = false

    enum Panel: Equatable {
        case details
        case sound
        case report
    }

    private var state: NavigationState? { engine.navigationState }
    private var summary: GuidanceSummary { GuidanceSummary(state: state) }
    private var parked: Bool { motion.isParked(at: now) }

    private var styleKey: MapStyleProvider.Key {
        MapStyleProvider.Key(
            appearance: colorScheme == .dark ? .dark : .light,
            language: model.language,
            packs: model.mapPacks.packs,
            revision: model.mapPacks.revision
        )
    }

    private var hasArrived: Bool {
        if case .complete? = state?.tripState { return true }
        return false
    }

    var body: some View {
        ZStack {
            map
            // One container, so Voice grows into the Sound sheet and the arrival time into
            // Drive details. Shapes closer than 4 pt blend; the controls sit further apart.
            GlassEffectContainer(spacing: 4) {
                ZStack {
                    controls
                    if panel != nil {
                        panelLayer
                    }
                }
            }
        }
        .environment(\.koltarGlass, glassEnvironment)
        .task(id: styleKey) {
            styleURL = try? MapStyleProvider.styleURL(for: styleKey, config: model.config)
            routeInsertBefore = styleURL
                .flatMap { try? Data(contentsOf: $0) }
                .flatMap(MapStyleProvider.routeInsertionLayer(style:))
        }
        .task { await tick() }
        .onChange(of: state?.preferredUserLocation?.speed?.value) { _, speed in
            motion.update(speed: speed, at: .now)
        }
        .onChange(of: overview) { _, on in
            if !on { camera = .automotiveNavigation() }
        }
        .task(id: overview) {
            guard overview else { return }
            try? await Task.sleep(for: .seconds(10))
            if !Task.isCancelled { overview = false }
        }
        .onAppear { UIApplication.shared.isIdleTimerDisabled = true }
        .onDisappear { UIApplication.shared.isIdleTimerDisabled = false }
        .animation(springFor(.driving), value: parked)
        .animation(springFor(.driving), value: panel)
        .animation(springFor(.standard), value: overview)
        .animation(springFor(.standard), value: model.reports?.bar)
    }

    private var glassEnvironment: GlassEnvironment {
        var environment = parentGlass
        environment.moving = !parked
        return environment
    }

    private func springFor(_ name: SpringName) -> Animation {
        // Nothing overshoots while the car moves.
        let token = parked ? name.token : KoltarSprings.driving
        return KoltarMotion.spring(token, reduceMotion: reduceMotion)
    }

    enum SpringName {
        case standard
        case driving
        case morph

        var token: KoltarSpringToken {
            switch self {
            case .standard: KoltarSprings.standard
            case .driving: KoltarSprings.driving
            case .morph: KoltarSprings.morph
            }
        }
    }

    private var controls: some View {
        VStack(spacing: KoltarShape.edgeInset) {
            InstructionPanel(
                summary: summary,
                arrived: hasArrived,
                rerouting: state?.isCalculatingNewRoute == true,
                language: model.language,
                compact: overview
            )
            .padding(.horizontal, KoltarShape.edgeInset)
            .padding(.top, 4)
            Spacer(minLength: 0)
            bottom
        }
    }

    // MARK: Map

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
                    showsLabels: false,
                    insertBefore: routeInsertBefore
                )
            }
            .mapUserAnnotationStyle(.koltar)
            .ignoresSafeArea()
        } else {
            KoltarColor.mapLand.ignoresSafeArea()
        }
    }

    // MARK: Bottom

    @ViewBuilder
    private var bottom: some View {
        if hasArrived {
            ArrivalCard(
                destination: model.preview?.destination.name ?? "",
                summary: arrivalSummary,
                onDone: { model.endNavigation() }
            )
            .padding(.horizontal, KoltarShape.edgeInset)
            .padding(.bottom, 4)
            .transition(.move(edge: .bottom).combined(with: .opacity))
        } else {
            VStack(spacing: KoltarShape.edgeInset) {
                if let notice = model.notice {
                    MapSnackbar(text: L10n.string(notice)) { model.notice = nil }
                        .padding(.horizontal, KoltarShape.edgeInset)
                        .transition(.move(edge: .bottom).combined(with: .opacity))
                }
                if let reports = model.reports, let bar = reports.bar {
                    ReportSentBar(model: reports, bar: bar)
                        .padding(.horizontal, KoltarShape.edgeInset)
                        .transition(.move(edge: .bottom).combined(with: .opacity))
                }
                HStack(alignment: .bottom) {
                    VStack(alignment: .leading, spacing: 8) {
                        SpeedCluster(speedKmh: speedKmh, limitKmh: SpeedLimitReading.kmh(annotationJSON: state?.currentAnnotationJSON))
                        MapAttribution()
                    }
                    .padding(.leading, KoltarShape.edgeInset)
                    Spacer(minLength: 12)
                    drivingColumn
                }
                if overview {
                    OverviewBar(arrival: arrival, timeLeft: timeLeft) { overview = false }
                        .padding(.horizontal, KoltarShape.edgeInset)
                } else if panel != .details {
                    TripBar(
                        arrival: arrival,
                        timeLeft: timeLeft,
                        parked: parked,
                        onDetails: { open(.details) },
                        onEnd: { model.endNavigation() }
                    )
                    .glassEffectID("trip", in: glassSpace)
                    .padding(.horizontal, KoltarShape.edgeInset)
                }
            }
            .padding(.bottom, 4)
        }
    }

    /// Voice and Report, 64 each, centred 40 from the right edge.
    private var drivingColumn: some View {
        VStack(spacing: 12) {
            if panel != .sound {
                MapButton(
                    icon: model.settings.sound.icon,
                    label: L10n.string(model.settings.sound.titleKey),
                    size: KoltarShape.targetDriving,
                    level: .regular
                ) {
                    open(.sound)
                }
                .glassEffectID("voice", in: glassSpace)
            } else {
                Color.clear.frame(width: KoltarShape.targetDriving, height: KoltarShape.targetDriving)
            }
            if model.reports != nil {
                if panel == .report {
                    Color.clear.frame(width: KoltarShape.reportButton, height: KoltarShape.reportButton)
                } else {
                    ReportButton(pulse: model.reports?.landedCount ?? 0) {
                        if model.currentCoordinate == nil {
                            model.notice = "nogps_report_needs_fix"
                        } else {
                            open(.report)
                        }
                    }
                    .matchedGeometryEffect(id: "report-surface", in: reportSpace)
                }
            }
        }
        .padding(.trailing, 40 - KoltarShape.targetDriving / 2)
    }

    // MARK: Panels

    private var panelLayer: some View {
        ZStack(alignment: .bottom) {
            KoltarPalette.koltar900.color.opacity(panel == .report ? 0.24 : 0.001)
                .ignoresSafeArea()
                .onTapGesture { close() }
                .accessibilityHidden(true)
            Group {
                switch panel {
                case .details:
                    DriveDetailsSheet(
                        arrival: arrival,
                        timeLeft: timeLeft,
                        destination: model.preview?.destination.name ?? "",
                        road: model.preview?.selected?.mainRoad,
                        sound: model.settings.sound,
                        onOverview: {
                            close()
                            showOverview()
                        },
                        onSound: { open(.sound) },
                        onEnd: { model.endNavigation() },
                        onClose: { close() }
                    )
                    .glassEffectID("trip", in: glassSpace)
                case .sound:
                    SoundSheet(current: model.settings.sound) { mode in
                        model.setSoundMode(mode)
                        close()
                    }
                    .glassEffectID("voice", in: glassSpace)
                case .report:
                    ReportSheet(
                        onPick: { kind in
                            close()
                            model.report(kind)
                        },
                        onClose: { close() }
                    )
                    .matchedGeometryEffect(id: "report-surface", in: reportSpace)
                case nil:
                    EmptyView()
                }
            }
            .padding(.horizontal, KoltarShape.edgeInset)
            .padding(.bottom, 4)
        }
        .transition(.opacity)
        .task(id: panel) {
            // While the car moves, Drive details and Sound close by themselves after 6 s.
            guard panel == .details || panel == .sound else { return }
            try? await Task.sleep(for: .seconds(6))
            if !Task.isCancelled, !parked { close() }
        }
    }

    private func open(_ next: Panel) {
        withAnimation(springFor(.morph)) { panel = next }
    }

    private func close() {
        withAnimation(springFor(.morph)) { panel = nil }
    }

    /// The whole route in view, for ten seconds or until Re-centre.
    private func showOverview() {
        guard let route = model.preview?.selected,
              let bounds = RouteGeometry.bounds(of: [route.coordinates])
        else { return }
        overview = true
        camera = .boundingBox(
            MLNCoordinateBounds(sw: bounds.southWest.clCoordinate, ne: bounds.northEast.clCoordinate),
            edgePadding: UIEdgeInsets(top: 180, left: 40, bottom: 220, right: 100)
        )
    }

    /// Re-reads the clock every second so "stopped for 5 s" is noticed without a new fix.
    private func tick() async {
        while !Task.isCancelled {
            now = .now
            try? await Task.sleep(for: .seconds(1))
        }
    }

    // MARK: Text

    private var speedKmh: Int? {
        state?.preferredUserLocation?.speed.map { SpeedText.kmh(metresPerSecond: $0.value) }
    }

    private var arrival: String? {
        state?.currentProgress.map {
            ArrivalText.time(after: $0.durationRemaining, from: now, locale: model.language.locale)
        }
    }

    private var timeLeft: String? {
        state?.currentProgress.map {
            L10n.string(
                "time_left",
                DurationText.string(seconds: $0.durationRemaining),
                DistanceText.string(metres: $0.distanceRemaining, language: model.language)
            )
        }
    }

    private var arrivalSummary: String? {
        guard let summary = state?.currentSummary else { return nil }
        let started = summary.startedAt
        let ended = summary.endedAt ?? now
        return L10n.string(
            "ar_summary",
            ended.formatted(Date.FormatStyle(date: .omitted, time: .shortened).locale(model.language.locale)),
            DurationText.string(seconds: ended.timeIntervalSince(started)),
            DistanceText.string(metres: summary.distanceTraveled, language: model.language)
        )
    }
}
