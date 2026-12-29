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

    /// Layers a tap can land on to pick a route.
    static func tappableLayerIDs(for routes: [RouteDrawing]) -> Set<String> {
        Set(routes.flatMap { ["\(idPrefix)-\($0.id)-hit", "\(idPrefix)-\($0.id)-label"] })
    }

    var layers: [StyleLayerDefinition] {
        var result: [StyleLayerDefinition] = []
        let alternates = routes.filter { $0.id != selectedID }
        let chosen = routes.first { $0.id == selectedID }

        for route in alternates {
            result += alternateLayers(route)
        }
        if let chosen {
            result += chosenLayers(chosen)
        }
        if showsLabels {
            // Chosen label last so it sits on top where labels meet.
            for (index, route) in (alternates + [chosen].compactMap { $0 }).enumerated() {
                result += labelLayer(route, selected: route.id == selectedID, fractionIndex: index)
            }
        }
        result += markerLayers()
        return result
    }

    // MARK: Lines

    private func source(for route: RouteDrawing) -> ShapeSource {
        let line = MLNPolylineFeature(coordinates: route.coordinates.map(\.clCoordinate))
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
                .lineWidth(interpolatedBy: .zoomLevel, curveType: .linear, parameters: nil,
                           stops: NSExpression(forConstantValue: [10: 6, 18: 18]))
                .renderBelow(.symbols),
            LineStyleLayer(identifier: "\(base)-hit", source: source)
                .lineCap(.round)
                .lineJoin(.round)
                .lineColor(KoltarColor.alternativeRoute)
                .lineWidth(interpolatedBy: .zoomLevel, curveType: .linear, parameters: nil,
                           stops: NSExpression(forConstantValue: [10: 4, 18: 14]))
                .renderBelow(.symbols),
        ]
    }

    private func chosenLayers(_ route: RouteDrawing) -> [StyleLayerDefinition] {
        let source = source(for: route)
        let base = "\(Self.idPrefix)-\(route.id)"
        let strip: [Int: Double] = scale == .overview ? [10: 5, 14: 8, 18: 20] : [10: 8, 14: 16, 18: 34]
        let centre: [Int: Double] = scale == .overview ? [10: 1.5, 14: 2.5, 18: 4] : [10: 2, 14: 2.5, 18: 5]
        var layers: [StyleLayerDefinition] = []
        if let casing = KoltarColor.routeCasing(dark: dark) {
            layers.append(
                LineStyleLayer(identifier: "\(base)-casing", source: source)
                    .lineCap(.round)
                    .lineJoin(.round)
                    .lineColor(casing)
                    .lineWidth(interpolatedBy: .zoomLevel, curveType: .linear, parameters: nil,
                               stops: NSExpression(forConstantValue: strip.mapValues { $0 + 4 }))
                    .renderBelow(.symbols)
            )
        }
        layers.append(
            LineStyleLayer(identifier: "\(base)-hit", source: source)
                .lineCap(.round)
                .lineJoin(.round)
                .lineColor(KoltarColor.routeStrip(dark: dark))
                .lineWidth(interpolatedBy: .zoomLevel, curveType: .linear, parameters: nil,
                           stops: NSExpression(forConstantValue: strip))
                .renderBelow(.symbols)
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
                .renderBelow(.symbols)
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

/// Renders a route's time label: dark with white text when chosen, white with grey text otherwise.
enum RouteLabelImage {
    static func make(text: String, selected: Bool) -> UIImage {
        let font = UIFont.monospacedDigitSystemFont(ofSize: 14, weight: .bold)
        let textColor = selected ? UIColor.white : UIColor(hex: 0x4B535C)
        let attributes: [NSAttributedString.Key: Any] = [.font: font, .foregroundColor: textColor]
        let textSize = (text as NSString).size(withAttributes: attributes)
        let size = CGSize(width: ceil(textSize.width) + 20, height: ceil(textSize.height) + 12)
        return UIGraphicsImageRenderer(size: size).image { _ in
            let rect = CGRect(origin: .zero, size: size).insetBy(dx: 1, dy: 1)
            let shape = UIBezierPath(roundedRect: rect, cornerRadius: 8)
            (selected ? UIColor(hex: 0x1B1E22) : UIColor.white).setFill()
            shape.fill()
            if !selected {
                UIColor(hex: 0x8C959E).setStroke()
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
            approximateHaloBorderColor: .white,
            approximateHaloBorderWidth: 2,
            approximateHaloFillColor: KoltarColor.koltar900,
            approximateHaloOpacity: 0.08,
            haloFillColor: .white,
            puckArrowFillColor: KoltarColor.paintYellow,
            puckFillColor: KoltarColor.koltar900,
            puckShadowColor: .black,
            puckShadowOpacity: 0.25
        )
    }
}
