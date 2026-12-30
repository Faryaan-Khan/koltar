import Foundation
@preconcurrency import KoltarShared

/// Sends reports through the shared module: ReportQueue checks the backend's rules on the
/// phone and keeps reports made with no signal, ReportsService sends them and refines them
/// with what was chosen on the Undo bar, and ReportSheet gives the chips.
@MainActor
final class SharedReportSender: ReportSubmitting {
    private let service: ReportsService
    private let queue: ReportQueue
    private let clock: PhoneClock
    /// The server's answer for each report that has gone up, by client id.
    private var answers: [String: SubmitResult] = [:]
    /// Reports still waiting on the phone, by client id, with what was chosen for them since.
    private var waiting: [String: Refinement] = [:]
    /// Reports taken back while they were being sent, withdrawn once their answer comes.
    private var undone: Set<String> = []
    private var flushing: Task<Void, Never>?

    private struct Refinement {
        var subtype: String?
        var side: RoadSide?
    }

    init(reports: ReportsService) {
        service = reports
        let clock = PhoneClock()
        self.clock = clock
        // Kept in memory for now: a queued report's fix is only good for a day anyway.
        let store = InMemoryReportQueueStore(initial: ReportQueueState(pending: [], recent: []))
        queue = ReportQueue(store: store, clock: clock)
    }

    // MARK: ReportSubmitting

    func choices(for draft: ReportDraft) -> [ReportChoice] {
        let sheet = KoltarShared.ReportSheet.shared
        var result: [ReportChoice] = []
        if draft.kind == .closed, let heading = draft.headingDegrees {
            for town in TowardsPlaces.pick(from: draft.coordinate, heading: heading) {
                let choice = sheet.closureTowards(bearingToPlaceDeg: town.bearingDegrees, driverHeadingDeg: KotlinDouble(value: heading))
                guard let side = choice?.side.flatMap({ RoadSide(rawValue: $0.wireId) }) else { continue }
                result.append(ReportChoice(labelKey: "cl_towards", labelArguments: [town.name], side: side))
            }
        }
        for key in sheet.keysFor(type: draft.kind.sharedType) {
            guard let choice = sheet.choiceFor(key: key) else { continue }
            result.append(ReportChoice(
                labelKey: key,
                subtype: choice.subtype?.wireId,
                side: choice.side.flatMap { RoadSide(rawValue: $0.wireId) },
                confirmationKey: Self.confirmationKeys[key]
            ))
        }
        return result
    }

    func submit(_ draft: ReportDraft) async throws -> ReportReceipt {
        let fix = GpsFix(
            position: GeoPoint(lat: draft.coordinate.latitude, lon: draft.coordinate.longitude),
            accuracyM: draft.fix.accuracyMeters,
            speedKph: draft.fix.speedKph.map { KotlinDouble(value: $0) },
            atMs: Self.epochMs(draft.fix.takenAt)
        )
        let clientID: String
        do {
            let result = try await queue.enqueue(
                type: draft.kind.sharedType,
                subtype: nil,
                position: fix.position,
                headingDeg: draft.headingDegrees.map { KotlinDouble(value: $0) },
                fix: fix,
                untilMs: nil,
                side: nil
            )
            if let refused = result as? EnqueueResultRefused {
                throw Self.refusalError(refused.reason, nowMs: clock.nowMs())
            }
            guard let queued = result as? EnqueueResultQueued else { throw CodedError(code: "unknown") }
            clientID = queued.item.clientId
        } catch let error as CodedError {
            throw error
        } catch {
            throw SharedServices.translate(error)
        }
        waiting[clientID] = Refinement()

        let flushed: FlushResult
        do {
            flushed = try await queue.flush(sender: service.sender())
        } catch {
            keepFlushing()
            return ReportReceipt(id: clientID, state: .queued)
        }
        absorb(flushed)
        if let answer = answers[clientID] {
            let until = answer.withdrawn
                ? nil
                : answer.withdrawUntilMs.map { Date(timeIntervalSince1970: Double($0.int64Value) / 1000) }
            return ReportReceipt(id: clientID, state: answer.canRefine ? .sent : .merged, editableUntil: until)
        }
        if flushed.rejected.contains(where: { $0.clientId == clientID }) || flushed.expired.contains(where: { $0.clientId == clientID }) {
            throw CodedError(code: "unknown")
        }
        if flushed.accepted.contains(where: { $0.clientId == clientID }) {
            // Stored, but the answer could not be read, so there is no report id to refine.
            return ReportReceipt(id: clientID, state: .sent)
        }
        keepFlushing()
        return ReportReceipt(id: clientID, state: .queued)
    }

    func refine(_ receipt: ReportReceipt, subtype: String?, side: RoadSide?) async throws {
        guard subtype != nil || side != nil else { return }
        if let answer = answers[receipt.id] {
            try await send(Refinement(subtype: subtype, side: side), to: answer)
        } else if waiting[receipt.id] != nil {
            waiting[receipt.id] = Refinement(subtype: subtype, side: side)
        }
    }

    let canWithdraw = true

    /// Undo: a report still waiting on the phone is dropped from the queue and never goes. One
    /// that has gone is withdrawn with DELETE /v1/reports/{id}: the driver's own report, or only
    /// their confirmation when it merged into another driver's. One being sent right now is
    /// withdrawn as soon as its answer comes.
    func withdraw(_ receipt: ReportReceipt) async throws {
        waiting[receipt.id] = nil
        if let answer = answers[receipt.id] {
            try await takeBack(answer)
            return
        }
        if (try? await queue.cancel(clientId: receipt.id))?.boolValue == true { return }
        if let answer = answers[receipt.id] {
            try await takeBack(answer)
        } else {
            undone.insert(receipt.id)
        }
    }

    // MARK: Queue

    /// Records the answers of a flush and refines the reports that went up with what was
    /// chosen for them while they waited.
    private func absorb(_ flushed: FlushResult) {
        for (clientID, answer) in flushed.submitted {
            answers[clientID] = answer
            if undone.remove(clientID) != nil {
                waiting[clientID] = nil
                Task { try? await self.takeBack(answer) }
                continue
            }
            guard let chosen = waiting.removeValue(forKey: clientID) else { continue }
            if answer.canRefine, chosen.subtype != nil || chosen.side != nil {
                Task { try? await self.send(chosen, to: answer) }
            }
        }
        for item in flushed.accepted + flushed.rejected + flushed.expired {
            waiting[item.clientId] = nil
            undone.remove(item.clientId)
        }
    }

    /// Sends what is still waiting whenever the queue says it is due, until nothing is left.
    private func keepFlushing() {
        guard flushing == nil else { return }
        flushing = Task {
            defer { self.flushing = nil }
            while !Task.isCancelled {
                guard let next = try? await self.queue.nextAttemptAtMs() else { return }
                let waitMs = max(1_000, next.int64Value - self.clock.nowMs())
                try? await Task.sleep(for: .milliseconds(waitMs))
                guard !Task.isCancelled, let flushed = try? await self.queue.flush(sender: self.service.sender()) else { return }
                self.absorb(flushed)
            }
        }
    }

    /// Withdraws an upload the server has. Too late, or confirmed by another driver, leaves it.
    private func takeBack(_ answer: SubmitResult) async throws {
        do {
            try await service.withdraw(result: answer)
        } catch {
            throw SharedServices.translate(error)
        }
    }

    private func send(_ refinement: Refinement, to answer: SubmitResult) async throws {
        guard answer.canRefine else { return }
        let report = answer.report
        var subtype: KoltarShared.ReportSubtype?
        if let wire = refinement.subtype {
            subtype = KoltarShared.ReportSubtype.Companion.shared.fromWire(type: report.type.wireId, subtype: wire)
            if subtype == nil { throw CodedError(code: "invalid_subtype") }
        }
        do {
            _ = try await service.refine(report: report, subtype: subtype, side: refinement.side?.shared)
        } catch {
            throw SharedServices.translate(error)
        }
    }

    // MARK: Mapping

    /// Chips whose choice has its own line on the bar.
    private static let confirmationKeys = ["cl_both": "cl_both_sent"]

    private static func epochMs(_ date: Date) -> Int64 {
        Int64((date.timeIntervalSince1970 * 1_000).rounded())
    }

    /// The queue's refusal as the backend error code it stands for.
    private static func refusalError(_ reason: any ReportRefusal, nowMs: Int64) -> CodedError {
        switch reason {
        case let soon as ReportRefusalTooSoon:
            let at = Date(timeIntervalSince1970: Double(nowMs + soon.retryAfterMs) / 1_000)
            return CodedError(code: "report_cooldown", retryAt: at)
        case is ReportRefusalTooMany: return CodedError(code: "rate_limited")
        case is ReportRefusalOutsideCoverage: return CodedError(code: "out_of_area")
        case is ReportRefusalStaleFix: return CodedError(code: "stale_fix")
        case is ReportRefusalPoorAccuracy: return CodedError(code: "poor_accuracy")
        case is ReportRefusalTooFarFromFix: return CodedError(code: "too_far_from_fix")
        case is ReportRefusalInvalidSubtype: return CodedError(code: "invalid_subtype")
        case is ReportRefusalInvalidSide: return CodedError(code: "invalid_side")
        default: return CodedError(code: "unknown")
        }
    }
}

/// Tokens for reporting and voting. Until Firebase sign-in and App Attest are wired there are
/// none, so the backend answers driver calls with error.unauthenticated.
final class SignedOutDriverCredentials: NSObject, DriverCredentials {
    func idToken() async throws -> String? { nil }

    func appCheckToken() async throws -> String? { nil }

    func refresh(errorCode _: String) async throws {}
}

/// The phone's wall clock in epoch milliseconds, for the report queue.
private final class PhoneClock: NSObject, EpochClock {
    func nowMs() -> Int64 {
        Int64((Date().timeIntervalSince1970 * 1_000).rounded())
    }
}

extension ReportKind {
    /// The shared module's report type for a badge.
    var sharedType: ReportType {
        switch self {
        case .jam: ReportType.jam
        case .police: ReportType.police
        case .accident: ReportType.accident
        case .hazard: ReportType.hazard
        case .flood: ReportType.flood
        case .closed: ReportType.closure
        case .signal: ReportType.trafficLight
        }
    }
}

extension RoadSide {
    /// The shared module's side.
    var shared: ReportSide {
        switch self {
        case .mySide: ReportSide.mySide
        case .otherSide: ReportSide.otherSide
        case .both: ReportSide.both
        }
    }
}
