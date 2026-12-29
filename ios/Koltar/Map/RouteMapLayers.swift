import CoreLocation
import MapLibre
import MapLibreSwiftDSL
import MapLibreSwiftUI
import SwiftUI
import UIKit

/// A route ready to draw: its line and the time shown on its label.
struct RouteDrawing: Equatable {
    let id: Int
    let coordinates: [Coordinate]
    let timeLabel: String
}

/// Koltar's route on the map: the chosen route as a strip of tarmac with a dashed yellow
/// centre line, alternates in grey with a white edge, each with its time pinned on the line.
struct KoltarRouteLayers: StyleLayerCollection {
    enum Scale {
        /// Route preview: 8 pt strip.
        case overview
        /// Turn-by-turn: 16 pt strip.
        case driving
    }

    static let idPrefix = "koltar-route"
    static let routeAttribute = "routeID"

    var routes: [RouteDrawing]
    var selectedID: Int?
    var dark: Bool
    var scale: Scale = .overview
    var origin: Coordinate?
    var destination: Coordinate?
    var showsLabels = true
    /// How much of the chosen route is drawn (0...1), while it is revealed along the road.
    var reveal: Double = 1
    /// Opacity of the alternatives, which fade in after the chosen route.
    var alternatesOpacity: Double = 1
    /// The style layer the route lines go under (the style's `mu:insert-route-before`), so
    /// road and place names stay on top. Without one they go under the first symbol layer.
    var insertBefore: String?

    /// Where the route lines go in the style's layer order.
    static func lineReference(insertBefore: String?) -> LayerReferenceBelow {
        insertBefore.map { LayerReferenceBelow.layer(layerId: $0) } ?? .symbols
    }

    /// Strip widths by zoom: 8 pt at zoom 14 in the route preview, 16 pt while driving.
    static func stripWidths(scale: Scale) -> [Int: Double] {
        scale == .overview ? [10: 5, 14: 8, 18: 20] : [10: 8, 14: 16, 18: 34]
    }

    /// The dark map's casing: 2 pt of koltar-200 each side of the strip. The light map has none.
    static func casingWidths(scale: Scale, dark: Bool) -> [Int: Double]? {
        guard dark else { return nil }
        return stripWidths(scale: scale).mapValues { $0 + 2 * 2 }
    }

    /// Every layer id this collection can add, for the busy-map check.
    static func layerIDs(for routes: [RouteDrawing]) -> Set<String> {
        var ids: Set<String> = ["\(idPrefix)-origin", "\(idPrefix)-destination", "\(idPrefix)-destination-centre"]
        for route in routes {
            for part in ["edge", "hit", "casing", "centre", "label"] {
                ids.insert("\(idPrefix)-\(route.id)-\(part)")
            }
        }
        return ids
    }

    /// Layers a tap can land on to pick a route.
    static func tappableLayerIDs(for routes: [RouteDrawing]) -> Set<String> {
        Set(routes.flatMap { ["\(idPrefix)-\($0.id)-hit", "\(idPrefix)-\($0.id)-label"] })
    }

    var layers: [StyleLayerDefinition] {
        var result: [StyleLayerDefinition] = []
        let alternates = routes.filter { $0.id != selectedID }
        let chosen = routes.first { $0.id == selectedID }

        if alternatesOpacity > 0 {
            for route in alternates {
                result += alternateLayers(route)
            }
        }
        if let chosen {
            result += chosenLayers(chosen)
        }
        if showsLabels {
            // Chosen label last so it sits on top where labels meet; alternative labels show
            // once their lines have faded in, the chosen one once its line is drawn.
            for (index, route) in (alternates + [chosen].compactMap { $0 }).enumerated() {
                let selected = route.id == selectedID
                guard selected ? reveal >= 1 : alternatesOpacity >= 0.5 else { continue }
                result += labelLayer(route, selected: selected, fractionIndex: index)
            }
        }
        result += markerLayers()
        return result
    }

    // MARK: Lines

    private var below: LayerReferenceBelow { Self.lineReference(insertBefore: insertBefore) }

    private func source(for route: RouteDrawing, fraction: Double = 1) -> ShapeSource {
        let coordinates = fraction >= 1 ? route.coordinates : RouteGeometry.prefix(of: route.coordinates, fraction: fraction)
        let line = MLNPolylineFeature(coordinates: coordinates.map(\.clCoordinate))
        line.attributes = [Self.routeAttribute: route.id]
        return ShapeSource(identifier: "\(Self.idPrefix)-\(route.id)-source") { line }
    }

    private func alternateLayers(_ route: RouteDrawing) -> [StyleLayerDefinition] {
        let source = source(for: route)
        let base = "\(Self.idPrefix)-\(route.id)"
        return [
            LineStyleLayer(identifier: "\(base)-edge", source: source)
                .lineCap(.round)
                .lineJoin(.round)
                .lineColor(KoltarColor.alternativeEdge)
                .lineOpacity(Float(alternatesOpacity))
                .lineWidth(interpolatedBy: .zoomLevel, curveType: .linear, parameters: nil,
                           stops: NSExpression(forConstantValue: [10: 6, 14: 10, 18: 20]))
                .renderBelow(below),
            LineStyleLayer(identifier: "\(base)-hit", source: source)
                .lineCap(.round)
                .lineJoin(.round)
                .lineColor(KoltarColor.alternativeRoute)
                .lineOpacity(Float(alternatesOpacity))
                .lineWidth(interpolatedBy: .zoomLevel, curveType: .linear, parameters: nil,
                           stops: NSExpression(forConstantValue: [10: 4, 14: 7, 18: 16]))
                .renderBelow(below),
        ]
    }

    private func chosenLayers(_ route: RouteDrawing) -> [StyleLayerDefinition] {
        let source = source(for: route, fraction: reveal)
        let base = "\(Self.idPrefix)-\(route.id)"
        let strip = Self.stripWidths(scale: scale)
        let centre: [Int: Double] = scale == .overview ? [10: 1.5, 14: 2.5, 18: 4] : [10: 2, 14: 2.5, 18: 5]
        var layers: [StyleLayerDefinition] = []
        if let casing = KoltarColor.routeCasing(dark: dark), let casingWidths = Self.casingWidths(scale: scale, dark: dark) {
            // Drawn first, so it sits under the strip.
            layers.append(
                LineStyleLayer(identifier: "\(base)-casing", source: source)
                    .lineCap(.round)
                    .lineJoin(.round)
                    .lineColor(casing)
                    .lineWidth(interpolatedBy: .zoomLevel, curveType: .linear, parameters: nil,
                               stops: NSExpression(forConstantValue: casingWidths))
                    .renderBelow(below)
            )
        }
        layers.append(
            LineStyleLayer(identifier: "\(base)-hit", source: source)
                .lineCap(.round)
                .lineJoin(.round)
                .lineColor(KoltarColor.routeStrip(dark: dark))
                .lineWidth(interpolatedBy: .zoomLevel, curveType: .linear, parameters: nil,
                           stops: NSExpression(forConstantValue: strip))
                .renderBelow(below)
        )
        // Dash 7 on, 7 off at the 2.5 pt centre line (9 and 9 while driving); the pattern is in line widths.
        let dash: Float = scale == .overview ? 2.8 : 3.6
        layers.append(
            LineStyleLayer(identifier: "\(base)-centre", source: source)
                .lineCap(.butt)
                .lineJoin(.round)
                .lineColor(KoltarColor.routeCentreLine)
                .lineDashPattern([dash, dash])
                .lineWidth(interpolatedBy: .zoomLevel, curveType: .linear, parameters: nil,
                           stops: NSExpression(forConstantValue: centre))
                .renderBelow(below)
        )
        return layers
    }

    // MARK: Labels and markers

    private func labelLayer(_ route: RouteDrawing, selected: Bool, fractionIndex: Int) -> [StyleLayerDefinition] {
        let fraction = RouteGeometry.labelFraction(forRouteAt: selected ? 0 : fractionIndex + 1)
        guard let point = RouteGeometry.point(along: route.coordinates, fraction: fraction) else { return [] }
        let feature = MLNPointFeature()
        feature.coordinate = point.clCoordinate
        feature.attributes = [Self.routeAttribute: route.id]
        let source = ShapeSource(identifier: "\(Self.idPrefix)-\(route.id)-label-source") { feature }
        return [
            SymbolStyleLayer(identifier: "\(Self.idPrefix)-\(route.id)-label", source: source)
                .iconImage(RouteLabelImage.make(text: route.timeLabel, selected: selected))
                .iconAllowsOverlap(true)
                .iconAnchor("bottom"),
        ]
    }

    private func markerLayers() -> [StyleLayerDefinition] {
        var layers: [StyleLayerDefinition] = []
        if let origin {
            let feature = MLNPointFeature()
            feature.coordinate = origin.clCoordinate
            let source = ShapeSource(identifier: "\(Self.idPrefix)-origin-source") { feature }
            layers.append(
                CircleStyleLayer(identifier: "\(Self.idPrefix)-origin", source: source)
                    .radius(7)
                    .color(.white)
                    .strokeWidth(4)
                    .strokeColor(KoltarColor.routeStrip(dark: false))
            )
        }
        if let destination {
            let feature = MLNPointFeature()
            feature.coordinate = destination.clCoordinate
            let source = ShapeSource(identifier: "\(Self.idPrefix)-destination-source") { feature }
            layers.append(
                CircleStyleLayer(identifier: "\(Self.idPrefix)-destination", source: source)
                    .radius(10)
                    .color(KoltarColor.routeStrip(dark: false))
                    .strokeWidth(2)
                    .strokeColor(.white)
            )
            layers.append(
                CircleStyleLayer(identifier: "\(Self.idPrefix)-destination-centre", source: source)
                    .radius(4)
                    .color(KoltarColor.routeCentreLine)
            )
        }
        return layers
    }
}

/// Renders a route's time label: koltar-900 with white text when chosen, white with
/// koltar-900 text and a koltar-300 outline otherwise. 15 pt bold, tabular figures.
enum RouteLabelImage {
    static func make(text: String, selected: Bool) -> UIImage {
        let font = UIFont.monospacedDigitSystemFont(ofSize: 15, weight: .bold)
        let ink = KoltarPalette.koltar900.uiColor(dark: false)
        let textColor = selected ? KoltarPalette.white.uiColor(dark: false) : ink
        let attributes: [NSAttributedString.Key: Any] = [.font: font, .foregroundColor: textColor]
        let textSize = (text as NSString).size(withAttributes: attributes)
        let size = CGSize(width: ceil(textSize.width) + 20, height: ceil(textSize.height) + 12)
        return UIGraphicsImageRenderer(size: size).image { _ in
            let rect = CGRect(origin: .zero, size: size).insetBy(dx: 1, dy: 1)
            let shape = UIBezierPath(roundedRect: rect, cornerRadius: rect.height / 2)
            (selected ? ink : KoltarPalette.white.uiColor(dark: false)).setFill()
            shape.fill()
            if !selected {
                KoltarPalette.koltar300.uiColor(dark: false).setStroke()
                shape.lineWidth = 1.5
                shape.stroke()
            }
            (text as NSString).draw(
                at: CGPoint(x: (size.width - textSize.width) / 2, y: (size.height - textSize.height) / 2),
                withAttributes: attributes
            )
        }
    }
}

extension MapUserAnnotationStyle {
    /// Koltar's puck: dark body, white edge, yellow heading arrow, no coloured halo.
    static var koltar: MapUserAnnotationStyle {
        MapUserAnnotationStyle(
            approximateHaloBorderColor: KoltarPalette.white.uiColor(dark: false),
            approximateHaloBorderWidth: 2,
            approximateHaloFillColor: KoltarPalette.koltar900.uiColor(dark: false),
            approximateHaloOpacity: 0.08,
            haloFillColor: KoltarPalette.white.uiColor(dark: false),
            puckArrowFillColor: KoltarPalette.paintYellow.uiColor(dark: false),
            puckFillColor: KoltarPalette.koltar900.uiColor(dark: false),
            puckShadowColor: .black,
            puckShadowOpacity: 0.25
        )
    }
}
