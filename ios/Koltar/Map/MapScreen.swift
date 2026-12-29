import MapLibre
import MapLibreSwiftDSL
import MapLibreSwiftUI
import SwiftUI
import UIKit

/// Home map and route preview. Controls sit on the right edge and in the bottom panel,
/// where a thumb reaches them with the phone in a mount.
struct MapScreen: View {
    @Bindable var model: AppModel

    @Environment(\.colorScheme) private var colorScheme
    @Namespace private var sheetSource
    @Namespace private var glassSpace

    @State private var camera: MapViewCamera = .center(Coordinate.portLouis.clCoordinate, zoom: 11.5)
    @State private var follow: FollowMode = .off
    @State private var styleURL: URL?
    @State private var bottomPanelHeight: CGFloat = 0
    @State private var topCardHeight: CGFloat = 0

    enum FollowMode {
        case off
        case centred
        case heading

        var symbol: String {
            switch self {
            case .off: "location"
            case .centred: "location.fill"
            case .heading: "location.north.line.fill"
            }
        }
    }

    private var isDark: Bool { colorScheme == .dark }

    private var styleKey: MapStyleProvider.Key {
        MapStyleProvider.Key(appearance: isDark ? .dark : .light, language: model.language)
    }

    var body: some View {
        ZStack {
            map
            VStack(spacing: 0) {
                topOverlay
                Spacer(minLength: 0)
                bottomOverlay
            }
        }
        .sheet(item: $model.sheet) { sheet in
            switch sheet {
            case .search:
                if let search = model.search {
                    SearchSheet(model: search) { place in
                        model.showRoute(to: place)
                    }
                    .navigationTransition(.zoom(sourceID: SearchSheet.transitionID, in: sheetSource))
                }
            }
        }
        // The app language is fixed while the app runs (iOS restarts it after a change in
        // Settings), but the key keeps the style and its labels in step with it either way.
        .task(id: styleKey) { loadStyle() }
        .onChange(of: model.preview?.phase) { _, _ in fitRoute() }
        .onChange(of: model.preview?.selectedIndex) { _, _ in fitRoute() }
        .onChange(of: bottomPanelHeight) { _, _ in fitRoute() }
        .onChange(of: model.preview == nil) { _, closed in
            if closed { recentre() }
        }
    }

    // MARK: Map

    @ViewBuilder
    private var map: some View {
        if let styleURL {
            MapView(styleURL: styleURL, camera: $camera) {
                // Closures first so the route draws over them.
                KoltarClosureLayers(closures: model.closures, dark: isDark)
                if let preview = model.preview {
                    KoltarRouteLayers(
                        routes: drawings(for: preview),
                        selectedID: preview.selected?.id,
                        dark: isDark,
                        origin: preview.origin,
                        destination: preview.destination.coordinate
                    )
                }
            }
            .mapControls {
                // Koltar draws its own controls and attribution.
            }
            .mapUserAnnotationStyle(.koltar)
            .onTapMapGesture(on: KoltarRouteLayers.tappableLayerIDs(for: model.preview.map(drawings(for:)) ?? [])) { _, features in
                guard let value = features.first?.attribute(forKey: KoltarRouteLayers.routeAttribute) as? NSNumber else { return }
                withAnimation(KoltarMotion.quick) {
                    model.preview?.select(routeID: value.intValue)
                }
            }
            .onChange(of: camera.state) { _, state in
                switch state {
                case .trackingUserLocation, .trackingUserLocationWithHeading, .trackingUserLocationWithCourse:
                    break
                default:
                    follow = .off
                }
            }
            .ignoresSafeArea()
        } else {
            (isDark ? Color(hex: 0x14171A) : Color(hex: 0xEEF1F2))
                .ignoresSafeArea()
        }
    }

    private func drawings(for preview: RoutePreviewViewModel) -> [RouteDrawing] {
        preview.routes.map {
            RouteDrawing(id: $0.id, coordinates: $0.coordinates, timeLabel: DurationText.compact(seconds: $0.durationSeconds))
        }
    }

    private func loadStyle() {
        styleURL = try? MapStyleProvider.styleURL(for: styleKey, config: model.config)
    }

    // MARK: Overlays

    @ViewBuilder
    private var topOverlay: some View {
        VStack(spacing: KoltarMetrics.gap) {
            if let preview = model.preview {
                RouteTopCard(destination: preview.destination.name) {
                    withAnimation(KoltarMotion.expand) { model.closeRoute() }
                }
                .onGeometryChange(for: CGFloat.self) { $0.size.height } action: { topCardHeight = $0 }
            } else if model.permission.status == .denied || model.permission.status == .restricted {
                LocationDeniedBanner()
            }
            if let notice = model.notice {
                Text(L10n.string(notice))
                    .font(KoltarFont.detail)
                    .foregroundStyle(KoltarColor.primaryText)
                    .padding(KoltarMetrics.gap)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .glassEffect(.regular, in: .rect(cornerRadius: KoltarMetrics.buttonCorner))
                    .onTapGesture { model.notice = nil }
            }
        }
        .padding(.horizontal, KoltarMetrics.gap)
        .padding(.top, 4)
    }

    private var bottomOverlay: some View {
        // Small spacing: the attribution, Locate and the panel stay separate shapes
        // and only morph into each other through their glass IDs.
        GlassEffectContainer(spacing: 4) {
            VStack(alignment: .trailing, spacing: KoltarMetrics.gap) {
                HStack(alignment: .bottom) {
                    MapAttributionLabel()
                    Spacer(minLength: KoltarMetrics.gap)
                    if model.preview == nil {
                        MapCircleButton(systemImage: follow.symbol, label: L10n.string("map.recenter")) {
                            locateTapped()
                        }
                        .glassEffectID("locate", in: glassSpace)
                    }
                }
                .padding(.horizontal, KoltarMetrics.edge - 4)

                Group {
                    if let preview = model.preview {
                        RoutePanel(
                            model: preview,
                            onStart: { model.startNavigation() },
                            onRetry: { model.retryRoute() }
                        )
                    } else {
                        HomePanel(
                            recents: Array(model.recents.places.prefix(2)),
                            here: model.currentCoordinate,
                            language: model.language,
                            transitionNamespace: sheetSource,
                            onSearch: { model.openSearch() },
                            onPick: { place in withAnimation(KoltarMotion.expand) { model.showRoute(to: place) } }
                        )
                    }
                }
                .glassEffect(.regular, in: .rect(cornerRadius: KoltarMetrics.sheetCorner))
                .glassEffectID("bottom-panel", in: glassSpace)
                .onGeometryChange(for: CGFloat.self) { $0.size.height } action: { bottomPanelHeight = $0 }
            }
        }
        .padding(.horizontal, 8)
        .padding(.bottom, 4)
        .animation(KoltarMotion.expand, value: model.preview == nil)
    }

    // MARK: Camera

    private func locateTapped() {
        guard model.canUseLocation else {
            if model.permission.status == .notDetermined { model.permission.requestWhenInUse() }
            return
        }
        switch follow {
        case .off, .heading:
            camera = .trackUserLocation(zoom: 15)
            follow = .centred
        case .centred:
            camera = .trackUserLocationWithHeading(zoom: 16)
            follow = .heading
        }
    }

    private func recentre() {
        if model.canUseLocation {
            camera = .trackUserLocation(zoom: 14)
            follow = .centred
        }
    }

    /// Frames the chosen route between the top card and the bottom panel.
    private func fitRoute() {
        guard let preview = model.preview else { return }
        let lines = preview.selected.map { [$0.coordinates] } ?? [[preview.destination.coordinate] + (preview.origin.map { [$0] } ?? [])]
        guard let bounds = RouteGeometry.bounds(of: lines) else { return }
        withAnimation(KoltarMotion.expand) {
            camera = .boundingBox(
                MLNCoordinateBounds(sw: bounds.southWest.clCoordinate, ne: bounds.northEast.clCoordinate),
                edgePadding: UIEdgeInsets(
                    top: topCardHeight + 72,
                    left: 40,
                    bottom: bottomPanelHeight + 96,
                    right: 40
                )
            )
        }
        follow = .off
    }
}

/// Back, and where the route goes. Origin and destination use the same marks as the map.
struct RouteTopCard: View {
    let destination: String
    let onBack: () -> Void

    var body: some View {
        HStack(spacing: KoltarMetrics.gap) {
            Button(action: onBack) {
                Image(systemName: "chevron.backward")
                    .font(.title3.weight(.semibold))
                    .foregroundStyle(KoltarColor.primaryText)
                    .frame(width: 48, height: 48)
                    .contentShape(.circle)
            }
            .buttonStyle(.plain)
            .accessibilityLabel(L10n.string("common.back"))

            VStack(alignment: .leading, spacing: 6) {
                endpoint(L10n.string("map.my_location"), mark: originMark)
                endpoint(destination, mark: destinationMark)
            }
            Spacer(minLength: 0)
        }
        .padding(.vertical, 8)
        .padding(.trailing, KoltarMetrics.edge)
        .glassEffect(.regular, in: .rect(cornerRadius: KoltarMetrics.buttonCorner))
        .accessibilityElement(children: .contain)
    }

    private func endpoint(_ name: String, mark: some View) -> some View {
        HStack(spacing: 10) {
            mark.frame(width: 14, height: 14).accessibilityHidden(true)
            Text(name)
                .font(KoltarFont.rowTitle)
                .foregroundStyle(KoltarColor.primaryText)
                .lineLimit(2)
        }
    }

    private var originMark: some View {
        Circle().strokeBorder(KoltarColor.koltar900, lineWidth: 3).background(Circle().fill(.white))
    }

    private var destinationMark: some View {
        Circle().fill(KoltarColor.koltar900).overlay(Circle().fill(KoltarColor.paintYellow).padding(4))
    }
}
