import SwiftUI

/// Sizes from the design brief, in points. Driving controls are the largest targets.
enum KoltarMetrics {
    static let mapButton: CGFloat = 52
    static let field: CGFloat = 56
    static let primaryButton: CGFloat = 56
    static let drivingButton: CGFloat = 64
    static let row: CGFloat = 64
    static let disc: CGFloat = 40
    static let sheetCorner: CGFloat = 24
    static let buttonCorner: CGFloat = 16
    static let edge: CGFloat = 16
    static let gap: CGFloat = 12
}

/// Motion tokens. Every change lands inside the 400 ms budget.
enum KoltarMotion {
    static let quick = Animation.snappy(duration: 0.22)
    static let expand = Animation.spring(duration: 0.35, bounce: 0.12)
    static let pulse = Animation.spring(duration: 0.3, bounce: 0.45)
    /// Delay between staged elements, so one thing takes focus at a time.
    static let stageDelay: Double = 0.12
}

/// Type roles. System font (SF Pro) with tabular figures for numbers; all styles follow Dynamic Type.
enum KoltarFont {
    static let sheetTitle = Font.title2.weight(.bold)
    static let arrival = Font.title.weight(.bold).monospacedDigit()
    static let summary = Font.body.weight(.semibold).monospacedDigit()
    static let body = Font.body
    static let rowTitle = Font.body.weight(.semibold)
    static let label = Font.footnote.weight(.semibold)
    static let detail = Font.footnote
    static let streetName = Font.title2.weight(.semibold)
}
