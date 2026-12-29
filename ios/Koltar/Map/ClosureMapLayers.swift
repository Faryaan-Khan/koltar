import MapLibre
import MapLibreSwiftDSL
import UIKit

/// Reported closures and flooded areas: a light flamboyant fill with a solid edge, drawn
/// under the route so the route stays readable where it passes close by.
struct KoltarClosureLayers: StyleLayerCollection {
    static let idPrefix = "koltar-closures"

    var closures: [ClosureDrawing]
    var dark: Bool

    var layers: [StyleLayerDefinition] {
        let shapes: [MLNShape] = closures.compactMap(Self.polygon)
        guard !shapes.isEmpty else { return [] }
        let source = ShapeSource(identifier: "\(Self.idPrefix)-source") { shapes }
        return [
            FillStyleLayer(identifier: "\(Self.idPrefix)-fill", source: source)
                .fillColor(KoltarColor.closureFill)
                .fillOpacity(dark ? 0.28 : 0.18)
                .renderBelow(.symbols),
            LineStyleLayer(identifier: "\(Self.idPrefix)-outline", source: source)
                .lineColor(KoltarColor.closureEdge(dark: dark))
                .lineJoin(.round)
                .lineWidth(interpolatedBy: .zoomLevel, curveType: .linear, parameters: nil,
                           stops: NSExpression(forConstantValue: [10: 1.5, 16: 2.5]))
                .renderBelow(.symbols),
        ]
    }

    private static func polygon(_ closure: ClosureDrawing) -> MLNShape? {
        // A ring needs three corners plus the closing point.
        guard closure.ring.count >= 4 else { return nil }
        let coordinates = closure.ring.map(\.clCoordinate)
        let feature = MLNPolygonFeature(coordinates: coordinates, count: UInt(coordinates.count))
        feature.identifier = closure.id
        return feature
    }
}
