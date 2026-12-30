import SwiftUI

/// The shape of a roundabout manoeuvre in a unit square, drawn from the angle the router gives
/// for the exit. Mauritius drives on the left, so the car enters from the bottom and goes round
/// clockwise: 90 degrees is an exit on the left, 180 straight on, 270 on the right.
struct RoundaboutGlyphGeometry: Equatable, Sendable {
    static let centre = CGPoint(x: 0.5, y: 0.47)
    static let radius: CGFloat = 0.2
    static let armLength: CGFloat = 0.2
    static let arrowLength: CGFloat = 0.14
    /// Exits closer to the entry than this would draw on top of it.
    static let degreeRange: ClosedRange<Double> = 20...340

    /// Degrees travelled round the ring, kept inside `degreeRange`.
    let degrees: Double

    init(degrees: Double) {
        let range = Self.degreeRange
        self.degrees = degrees.isFinite ? min(max(degrees, range.lowerBound), range.upperBound) : 180
    }

    /// Point on the ring `travelled` degrees clockwise from the entry at the bottom. Screen
    /// coordinates grow downwards, so a growing angle turns clockwise on screen.
    static func ringPoint(travelled: Double) -> CGPoint {
        point(atAngle: (90 + travelled) * .pi / 180, distance: Double(radius))
    }

    /// Point `distance` from the centre in the direction `angle` (radians, screen coordinates).
    private static func point(atAngle angle: Double, distance: Double) -> CGPoint {
        CGPoint(x: Double(centre.x) + distance * cos(angle), y: Double(centre.y) + distance * sin(angle))
    }

    /// Direction from the centre through the exit, in radians.
    private var exitAngle: Double { (90 + degrees) * .pi / 180 }

    /// The way the car goes: up the entry arm, clockwise round the ring, out along the exit.
    var path: [CGPoint] {
        var points = [CGPoint(x: Self.centre.x, y: 0.95), Self.ringPoint(travelled: 0)]
        var travelled = 5.0
        while travelled < degrees {
            points.append(Self.ringPoint(travelled: travelled))
            travelled += 5
        }
        points.append(Self.ringPoint(travelled: degrees))
        points.append(exitEnd)
        return points
    }

    /// End of the exit arm, where the arrow points.
    var exitEnd: CGPoint {
        Self.point(atAngle: exitAngle, distance: Double(Self.radius + Self.armLength))
    }

    /// The arrow head at the end of the exit arm: one side, the tip, the other side.
    var arrowHead: [CGPoint] {
        let tip = exitEnd
        let back = exitAngle + .pi
        let spread = 35 * Double.pi / 180
        let length = Double(Self.arrowLength)
        func side(_ angle: Double) -> CGPoint {
            CGPoint(x: Double(tip.x) + length * cos(angle), y: Double(tip.y) + length * sin(angle))
        }
        return [side(back + spread), tip, side(back - spread)]
    }
}

/// Roundabout manoeuvre glyph drawn for the exit's own angle, in the foreground style: the
/// ring faint, the way through it bold, with an arrow on the exit.
struct RoundaboutGlyph: View {
    let degrees: Double
    var size: CGFloat = 56

    var body: some View {
        Canvas { context, canvasSize in
            let geometry = RoundaboutGlyphGeometry(degrees: degrees)
            let scale = min(canvasSize.width, canvasSize.height)
            let origin = CGPoint(x: (canvasSize.width - scale) / 2, y: (canvasSize.height - scale) / 2)
            func place(_ point: CGPoint) -> CGPoint {
                CGPoint(x: origin.x + point.x * scale, y: origin.y + point.y * scale)
            }

            let radius = RoundaboutGlyphGeometry.radius * scale
            let centre = place(RoundaboutGlyphGeometry.centre)
            let ring = Path(ellipseIn: CGRect(x: centre.x - radius, y: centre.y - radius, width: radius * 2, height: radius * 2))
            var faint = context
            faint.opacity = 0.4
            faint.stroke(ring, with: .foreground, style: StrokeStyle(lineWidth: scale * 0.06))

            let stroke = StrokeStyle(lineWidth: scale * 0.1, lineCap: .round, lineJoin: .round)
            var way = Path()
            way.addLines(geometry.path.map(place))
            context.stroke(way, with: .foreground, style: stroke)
            var arrow = Path()
            arrow.addLines(geometry.arrowHead.map(place))
            context.stroke(arrow, with: .foreground, style: stroke)
        }
        .frame(width: size, height: size)
        .accessibilityHidden(true)
    }
}
