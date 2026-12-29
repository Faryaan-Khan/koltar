import CoreGraphics
import Foundation
import MapLibre
import MapLibreSwiftUI
import Observation
import SwiftUI

/// Decides which map controls have a busy map behind them: the route strip, a pin or a label
/// under their bounds. Checked at most every 500 ms; a control stays raised for two seconds
/// after the cause leaves.
struct BusyTracker: Sendable, Equatable {
    static let interval: TimeInterval = 0.5

    private(set) var raised: Set<String> = []
    private var holds: [String: GlassLevelHold] = [:]
    private var lastCheck: Date?

    /// True when enough time has passed since the last check.
    func isDue(at now: Date) -> Bool {
        guard let lastCheck else { return true }
        return now.timeIntervalSince(lastCheck) >= Self.interval
    }

    /// Records which controls have something under them now and returns the raised set.
    @discardableResult
    mutating func record(busy: Set<String>, among ids: Set<String>, at now: Date) -> Set<String> {
        lastCheck = now
        var result: Set<String> = []
        for id in ids {
            var hold = holds[id] ?? GlassLevelHold()
            if hold.update(busy: busy.contains(id), at: now) { result.insert(id) }
            holds[id] = hold
        }
        holds = holds.filter { ids.contains($0.key) }
        raised = result
        return result
    }

    /// True while some control is held raised with nothing under it, so a later check is needed
    /// to lower it even when the map stops moving.
    func needsFollowUp(at now: Date) -> Bool {
        holds.values.contains { $0.isRaised(at: now) }
    }
}

/// Watches the map for the busy-map rule. Controls report their frames; the map reports its
/// view on every camera change.
@MainActor
@Observable
final class MapBusyProbe {
    private(set) var busy: Set<String> = []

    /// Layers that count as busy: the route, closures, pins and the style's label layers.
    @ObservationIgnored var layerIDs: Set<String> = []
    @ObservationIgnored private var frames: [String: CGRect] = [:]
    @ObservationIgnored private var tracker = BusyTracker()
    @ObservationIgnored private var lastProxy: MapViewProxy?
    @ObservationIgnored private var followUp: Task<Void, Never>?

    func setFrame(_ frame: CGRect?, for id: String) {
        frames[id] = frame
    }

    func mapChanged(_ proxy: MapViewProxy) {
        lastProxy = proxy
        evaluate(force: false)
    }

    private func evaluate(force: Bool) {
        let now = Date()
        guard force || tracker.isDue(at: now), let proxy = lastProxy else { return }
        var hits: Set<String> = []
        if !layerIDs.isEmpty {
            for (id, frame) in frames where !frame.isEmpty {
                if !proxy.visibleFeatures(in: frame, styleLayerIdentifiers: layerIDs).isEmpty { hits.insert(id) }
            }
        }
        let raised = tracker.record(busy: hits, among: Set(frames.keys), at: now)
        if raised != busy { busy = raised }
        followUp?.cancel()
        if tracker.needsFollowUp(at: now) {
            followUp = Task { [weak self] in
                try? await Task.sleep(for: .seconds(GlassLevelHold.holdSeconds))
                guard !Task.isCancelled else { return }
                self?.evaluate(force: true)
            }
        }
    }
}

extension View {
    /// Reports this control's frame to the probe under `id`, so its glass can step up.
    func mapControlFrame(_ id: String, probe: MapBusyProbe) -> some View {
        onGeometryChange(for: CGRect.self) { $0.frame(in: .global) } action: { frame in
            probe.setFrame(frame, for: id)
        }
    }
}
