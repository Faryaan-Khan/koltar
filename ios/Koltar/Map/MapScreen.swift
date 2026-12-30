import MapLibre
import MapLibreSwiftDSL
import MapLibreSwiftUI
import SwiftUI
import UIKit

/// Home map and route preview. The map runs edge to edge; every control floats over it as
/// glass. Map controls stay on the right edge, nearest the hand with the phone mounted to the
/// driver's left.
struct MapScreen: View {
    @Bindable var model: AppModel

    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Namespace private var sheetSource
    @Namespace private var glassSpace
    @Namespace private var reportSpace

    @State private var camera: MapViewCamera = .center(Coordinate.portLouis.clCoordinate, zoom: 11.5)
    @State private var follow: FollowMode = .off
    @State private var styleURL: URL?
    @State private var styleLabelLayers: Set<String> = []
    @State private var routeInsertBefore: String?
    @State private var probe = MapBusyProbe()
    @State private var bottomHeight: CGFloat = 0
    @State private var topHeight: CGFloat = 0
    @State private var reportOpen = false
    @State private var reveal = RouteRevealState()

    enum FollowMode {
        case off
        case centred
        case heading

        var icon: KoltarIcon { self == .heading ? .locateFollow : .locate }
    }

    private var isDark: Bool { colorScheme == .dark }

    private var styleKey: MapStyleProvider.Key {
        MapStyleProvider.Key(
            appearance: isDark ? .dark : .light,
            language: model.language,
            packs: model.mapPacks.packs,
            revision: model.mapPacks.revision
        )
    }

    var body: some View {
        ZStack {
            map
            if model.isMenuOpen {
                menuScrim
            }
            overlays
            reportLayer
        }
        .environment(\.koltarBusyControls, probe.busy)
        .sheet(item: $model.sheet) { sheet in
            switch sheet {
            case .search:
                if let search = model.search {
                    SearchSheet(
                        model: search,
                        saved: model.saved,
                        choosing: model.choosingShortcut,
                        addingFavourite: model.addingFavourite,
                        onChoose: { model.choose($0) },
                        onShortcut: { role in model.openShortcut(role) }
                    )
                    .navigationTransition(.zoom(sourceID: SearchSheet.transitionID, in: sheetSource))
                }
            case .savedPlaces:
                SavedPlacesScreen(model: model)
            case .settings:
                SettingsScreen(model: model)
            case .help:
                HelpScreen(reportsOffered: model.reports != nil)
            case .about:
                NavigationStack { AboutScreen(model: model) }
            case .routeList:
                if let preview = model.preview {
                    RouteListSheet(
                        model: preview,
                        onStart: { model.startNavigation() }
                    )
                }
            }
        }
        .task(id: styleKey) { loadStyle() }
        .task(id: model.saved.places) { await model.refreshShortcutTimes() }
        .onChange(of: model.preview?.phase) { _, phase in
            fitRoute()
            if phase == .loaded { startReveal() }
        }
        .onChange(of: model.preview?.selectedIndex) { _, _ in fitRoute() }
        .onChange(of: bottomHeight) { _, _ in fitRoute() }
        .onChange(of: model.preview == nil) { _, closed in
            if closed { recentre() }
        }
        .onChange(of: busyLayerIDs, initial: true) { _, ids in probe.layerIDs = ids }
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
                        destination: preview.destination.coordinate,
                        reveal: reveal.fraction,
                        alternatesOpacity: reveal.alternatesOpacity,
                        insertBefore: routeInsertBefore
                    )
                }
            }
            .mapControls {
                // Koltar draws its own controls and attribution.
            }
            .mapUserAnnotationStyle(.koltar)
            .onTapMapGesture(on: KoltarRouteLayers.tappableLayerIDs(for: model.preview.map(drawings(for:)) ?? [])) { _, features in
                guard let value = features.first?.attribute(forKey: KoltarRouteLayers.routeAttribute) as? NSNumber else { return }
                withAnimation(KoltarMotion.spring(KoltarSprings.snappy, reduceMotion: reduceMotion)) {
                    model.preview?.select(routeID: value.intValue)
                }
            }
            .onMapViewProxyUpdate(updateMode: .realtime) { proxy in
                probe.mapChanged(proxy)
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
            KoltarColor.mapLand.ignoresSafeArea()
        }
    }

    private var busyLayerIDs: Set<String> {
        var ids = styleLabelLayers
        ids.formUnion(["\(KoltarClosureLayers.idPrefix)-fill", "\(KoltarClosureLayers.idPrefix)-outline"])
        if let preview = model.preview {
            ids.formUnion(KoltarRouteLayers.layerIDs(for: drawings(for: preview)))
        }
        return ids
    }

    private func drawings(for preview: RoutePreviewViewModel) -> [RouteDrawing] {
        preview.routes.map {
            RouteDrawing(id: $0.id, coordinates: $0.coordinates, timeLabel: DurationText.compact(seconds: $0.durationSeconds))
        }
    }

    private func loadStyle() {
        styleURL = try? MapStyleProvider.styleURL(for: styleKey, config: model.config)
        // The ready style lists the Rodrigues label layers too.
        if let styleURL, let data = try? Data(contentsOf: styleURL) {
            styleLabelLayers = Set(MapStyleProvider.labelLayerIDs(style: data))
            routeInsertBefore = MapStyleProvider.routeInsertionLayer(style: data)
        } else {
            routeInsertBefore = nil
        }
    }

    // MARK: Overlays

    private var overlays: some View {
        VStack(spacing: 0) {
            top
                .onGeometryChange(for: CGFloat.self) { $0.size.height } action: { topHeight = $0 }
            Spacer(minLength: 0)
            bottom
                .onGeometryChange(for: CGFloat.self) { $0.size.height } action: { bottomHeight = $0 }
        }
        .animation(KoltarMotion.spring(KoltarSprings.standard, reduceMotion: reduceMotion), value: model.preview == nil)
        .animation(KoltarMotion.spring(KoltarSprings.standard, reduceMotion: reduceMotion), value: model.connectivity.isOffline)
    }

    @ViewBuilder
    private var top: some View {
        VStack(spacing: KoltarShape.edgeInset) {
            if let preview = model.preview {
                RouteTopBar(
                    destination: preview.destination.name,
                    onBack: {
                        withAnimation(KoltarMotion.spring(KoltarSprings.standard, reduceMotion: reduceMotion)) { model.closeRoute() }
                    }
                )
                .transition(.move(edge: .top).combined(with: .opacity))
            }
            if model.connectivity.isOffline {
                MapBanner(icon: .noSignal, title: L10n.string("offline_title"), message: L10n.string("offline_body"))
                    .transition(.move(edge: .top).combined(with: .opacity))
            } else if let banner = locationBanner {
                banner.transition(.move(edge: .top).combined(with: .opacity))
            }
        }
        .padding(.horizontal, KoltarShape.edgeInset)
        .padding(.top, 4)
    }

    /// Without location: why, and the way to the setting. With an old fix: how old it is.
    private var locationBanner: MapBanner<AnyView>? {
        switch model.permission.status {
        case .denied, .restricted:
            return MapBanner(
                icon: .locationOff,
                title: L10n.string("nogps_title"),
                message: L10n.string("permission.location_denied")
            ) {
                AnyView(
                    KoltarButton(title: L10n.string("nogps_settings_ios"), kind: .strong, height: KoltarShape.targetMin, fillsWidth: false) {
                        if let url = URL(string: UIApplication.openSettingsURLString) {
                            UIApplication.shared.open(url)
                        }
                    }
                )
            }
        case .allowed:
            guard let age = model.fixAgeMinutes(), age >= 2 else { return nil }
            return MapBanner(
                icon: .locationOff,
                title: L10n.string("nogps_title"),
                message: L10n.string("nogps_body", String(age))
            ) { AnyView(EmptyView()) }
        case .notDetermined:
            return nil
        }
    }

    private var bottom: some View {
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
                MapAttribution()
                    .padding(.leading, KoltarShape.edgeInset)
                Spacer(minLength: 12)
                controlColumn
            }
            if let preview = model.preview {
                RoutePanel(
                    model: preview,
                    onStart: { model.startNavigation() },
                    onRetry: { model.retryRoute() }
                )
                .koltarGlass(.regular, in: .rect(cornerRadius: KoltarShape.radiusSheetTop), controlID: "route-sheet")
                .mapControlFrame("route-sheet", probe: probe)
                .padding(.horizontal, KoltarShape.edgeInset)
                .transition(.move(edge: .bottom).combined(with: .opacity))
            } else {
                homeBottom
            }
        }
        .padding(.bottom, 4)
        .animation(KoltarMotion.spring(KoltarSprings.standard, reduceMotion: reduceMotion), value: model.reports?.bar)
        .animation(KoltarMotion.spring(KoltarSprings.standard, reduceMotion: reduceMotion), value: model.notice)
    }

    /// Locate (and the route list in preview) above Report, centred 40 from the right edge.
    private var controlColumn: some View {
        GlassEffectContainer(spacing: 8) {
            VStack(spacing: 12) {
                if let preview = model.preview, preview.routes.count > 1 {
                    MapButton(icon: .list, label: L10n.string("cd_route_list"), controlID: "route-list") {
                        model.sheet = .routeList
                    }
                    .mapControlFrame("route-list", probe: probe)
                }
                if model.preview == nil {
                    MapButton(icon: follow.icon, label: L10n.string("cd_locate"), controlID: "locate") {
                        locateTapped()
                    }
                    .mapControlFrame("locate", probe: probe)
                    .glassEffectID("locate", in: glassSpace)
                }
                if model.reports != nil, model.preview == nil {
                    if reportOpen {
                        Color.clear.frame(width: KoltarShape.reportButton, height: KoltarShape.reportButton)
                    } else {
                        ReportButton(pulse: model.reports?.landedCount ?? 0) {
                            openReport()
                        }
                        .matchedGeometryEffect(id: "report-surface", in: reportSpace)
                    }
                }
            }
        }
        .padding(.trailing, 40 - KoltarShape.reportButton / 2)
    }

    private var homeBottom: some View {
        GlassEffectContainer(spacing: 4) {
            VStack(spacing: KoltarShape.edgeInset) {
                ShortcutCapsules(saved: model.saved, minutes: model.shortcutMinutes, probe: probe) { role in
                    model.openShortcut(role)
                }
                if !model.isMenuOpen {
                    SearchCapsule(
                        transitionNamespace: sheetSource,
                        onSearch: { model.openSearch() },
                        onMenu: {
                            withAnimation(KoltarMotion.spring(KoltarSprings.morph, reduceMotion: reduceMotion)) { model.isMenuOpen = true }
                        }
                    )
                    .koltarGlass(.regular, in: Capsule(), controlID: "search-capsule", interactive: true)
                    .glassEffectID("search-capsule", in: glassSpace)
                    .mapControlFrame("search-capsule", probe: probe)
                } else {
                    MenuPanel(
                        onOpen: { model.openFromMenu($0) },
                        onClose: {
                            withAnimation(KoltarMotion.spring(KoltarSprings.morph, reduceMotion: reduceMotion)) { model.isMenuOpen = false }
                        }
                    )
                    .koltarGlass(.thick, in: UnevenRoundedRectangle(
                        topLeadingRadius: KoltarShape.radiusSheetTop,
                        bottomLeadingRadius: 47,
                        bottomTrailingRadius: 47,
                        topTrailingRadius: KoltarShape.radiusSheetTop
                    ))
                    .glassEffectID("search-capsule", in: glassSpace)
                }
            }
        }
        .padding(.horizontal, KoltarShape.edgeInset)
    }

    /// The report sheet grown out of the Report button, over a dim layer.
    @ViewBuilder
    private var reportLayer: some View {
        if reportOpen, model.reports != nil {
            ZStack(alignment: .bottom) {
                KoltarPalette.koltar900.color.opacity(0.24)
                    .ignoresSafeArea()
                    .onTapGesture { closeReport() }
                    .accessibilityHidden(true)
                ReportSheet(
                    onPick: { kind in
                        closeReport()
                        model.report(kind)
                    },
                    onClose: { closeReport() }
                )
                .matchedGeometryEffect(id: "report-surface", in: reportSpace)
                .padding(.horizontal, KoltarShape.edgeInset)
                .padding(.bottom, 4)
            }
            .transition(.opacity)
            .zIndex(2)
        }
    }

    private var menuScrim: some View {
        Color.black.opacity(0.001)
            .ignoresSafeArea()
            .onTapGesture {
                withAnimation(KoltarMotion.spring(KoltarSprings.morph, reduceMotion: reduceMotion)) { model.isMenuOpen = false }
            }
            .accessibilityHidden(true)
    }

    // MARK: Report

    private func openReport() {
        guard model.currentCoordinate != nil else {
            model.notice = "nogps_report_needs_fix"
            return
        }
        withAnimation(KoltarMotion.spring(KoltarSprings.morph, reduceMotion: reduceMotion)) { reportOpen = true }
    }

    private func closeReport() {
        withAnimation(KoltarMotion.spring(KoltarSprings.morph, reduceMotion: reduceMotion)) { reportOpen = false }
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

    /// Frames the chosen route between the top bar and the route sheet.
    private func fitRoute() {
        guard let preview = model.preview else { return }
        let lines = preview.selected.map { [$0.coordinates] }
            ?? [[preview.destination.coordinate] + (preview.origin.map { [$0] } ?? [])]
        guard let bounds = RouteGeometry.bounds(of: lines) else { return }
        withAnimation(KoltarMotion.spring(KoltarSprings.standard, reduceMotion: reduceMotion)) {
            camera = .boundingBox(
                MLNCoordinateBounds(sw: bounds.southWest.clCoordinate, ne: bounds.northEast.clCoordinate),
                edgePadding: UIEdgeInsets(top: topHeight + 72, left: 40, bottom: bottomHeight + 40, right: 88)
            )
        }
        follow = .off
    }

    /// Draws the chosen route along the road in 500 ms, then fades the alternatives in.
    private func startReveal() {
        reveal.run(reduceMotion: reduceMotion)
    }
}

/// Back, and where the route goes: From (my location) and To, with the map's own marks.
struct RouteTopBar: View {
    let destination: String
    let onBack: () -> Void

    var body: some View {
        HStack(spacing: 4) {
            Button(action: onBack) {
                KoltarIconImage(icon: .back, size: 22)
                    .foregroundStyle(KoltarColor.ink)
                    .frame(width: KoltarShape.targetMin, height: KoltarShape.targetMin)
                    .contentShape(.rect)
            }
            .buttonStyle(.koltarPress)
            .accessibilityLabel(L10n.string("common.back"))

            VStack(alignment: .leading, spacing: 6) {
                endpoint(label: L10n.string("route_from"), name: L10n.string("map.my_location"), mark: originMark)
                endpoint(label: L10n.string("route_to"), name: destination, mark: destinationMark)
            }
            Spacer(minLength: 0)
        }
        .padding(.vertical, 8)
        .padding(.trailing, KoltarShape.contentInset)
        .koltarGlass(.regular, in: .rect(cornerRadius: KoltarShape.radiusFloatingPanel), controlID: "route-top")
        .accessibilityElement(children: .contain)
    }

    private func endpoint(label: String, name: String, mark: some View) -> some View {
        HStack(spacing: 10) {
            mark.frame(width: 14, height: 14).accessibilityHidden(true)
            Text(name)
                .koltarText(KoltarTypeScale.headline)
                .foregroundStyle(KoltarColor.ink)
                .fixedSize(horizontal: false, vertical: true)
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(L10n.string("list_and", label, name))
    }

    private var originMark: some View {
        Circle()
            .strokeBorder(KoltarPalette.koltar900.color, lineWidth: 3)
            .background(Circle().fill(KoltarPalette.white.color))
    }

    private var destinationMark: some View {
        Circle()
            .fill(KoltarPalette.koltar900.color)
            .overlay(Circle().fill(KoltarPalette.paintYellow.color).padding(4))
    }
}
