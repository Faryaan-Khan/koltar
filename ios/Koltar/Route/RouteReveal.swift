import Foundation
import Observation

/// The route reveal as frames: the chosen route draws from origin to destination in 500 ms,
/// ease-out, in about 30 updates of its line; 120 ms after it lands the alternatives fade in
/// over 150 ms. MapLibre Native has no animatable line trim, so the line itself grows.
enum RouteReveal {
    struct Frame: Equatable, Sendable {
        var at: Duration
        var fraction: Double
        var alternatesOpacity: Double
    }

    static let drawSteps = 30
    static let fadeSteps = 5
    static let alternatesDelay: Duration = .milliseconds(120)
    static let alternatesFade: Duration = .milliseconds(150)

    static func frames(
        duration: Duration = .milliseconds(KoltarDurations.routeReveal),
        easing: KoltarBezier = KoltarEasing.out
    ) -> [Frame] {
        var frames: [Frame] = []
        for step in 1...drawSteps {
            let t = Double(step) / Double(drawSteps)
            frames.append(Frame(at: duration * t, fraction: easing.value(at: t), alternatesOpacity: 0))
        }
        frames[frames.count - 1].fraction = 1
        let fadeStart = duration + alternatesDelay
        for step in 1...fadeSteps {
            let t = Double(step) / Double(fadeSteps)
            frames.append(Frame(at: fadeStart + alternatesFade * t, fraction: 1, alternatesOpacity: t))
        }
        return frames
    }
}

/// Plays the reveal frames for the map. With Reduce Motion the whole route appears at once.
@MainActor
@Observable
final class RouteRevealState {
    private(set) var fraction: Double = 1
    private(set) var alternatesOpacity: Double = 1

    @ObservationIgnored private var task: Task<Void, Never>?

    func run(reduceMotion: Bool) {
        task?.cancel()
        guard !reduceMotion else {
            fraction = 1
            alternatesOpacity = 1
            return
        }
        fraction = 0
        alternatesOpacity = 0
        let frames = RouteReveal.frames()
        task = Task { [weak self] in
            let clock = ContinuousClock()
            let start = clock.now
            for frame in frames {
                try? await clock.sleep(until: start + frame.at)
                guard !Task.isCancelled, let self else { return }
                self.fraction = frame.fraction
                self.alternatesOpacity = frame.alternatesOpacity
            }
        }
    }
}
