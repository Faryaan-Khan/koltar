import Foundation
import Observation

/// Which carriageway a report is on, by the backend's wire ids.
enum RoadSide: String, Sendable, Hashable {
    case mySide = "my_side"
    case otherSide = "other_side"
    /// Closures only: the whole road.
    case both
}

/// One chip on the Undo bar: its label and what it changes on the report already sent.
struct ReportChoice: Sendable, Hashable, Identifiable {
    /// String key of the label.
    var labelKey: String
    /// Text for the label's placeholders ("Towards {place}").
    var labelArguments: [String]
    /// Backend subtype id, or nil when the chip only picks a side.
    var subtype: String?
    var side: RoadSide?
    /// The bar's line once this chip is chosen, when the chip has its own ("Road closed in both directions").
    var confirmationKey: String?

    init(labelKey: String, labelArguments: [String] = [], subtype: String? = nil, side: RoadSide? = nil, confirmationKey: String? = nil) {
        self.labelKey = labelKey
        self.labelArguments = labelArguments
        self.subtype = subtype
        self.side = side
        self.confirmationKey = confirmationKey
    }

    var id: String { ([labelKey] + labelArguments).joined(separator: "\u{1F}") }
}

/// The phone's position when Report was tapped. The report goes out with it, so the server
/// can check where and when it was made.
struct ReportFix: Sendable, Equatable {
    var coordinate: Coordinate
    /// Horizontal accuracy in metres.
    var accuracyMeters: Double
    var speedKph: Double?
    /// Direction of travel in degrees, when the phone or the route gives one.
    var headingDegrees: Double?
    var takenAt: Date
}

/// A report as the phone sends it: what, and the fix taken when the badge was tapped.
struct ReportDraft: Sendable, Equatable {
    var kind: ReportKind
    var fix: ReportFix
    var createdAt: Date

    var coordinate: Coordinate { fix.coordinate }
    var headingDegrees: Double? { fix.headingDegrees }
}

/// The handle on a report once it has left the bar, used to refine or withdraw it.
struct ReportReceipt: Sendable, Hashable {
    enum State: Sendable, Hashable {
        /// The server has it and it can still be refined.
        case sent
        /// No signal yet; it goes up, with what was chosen, when the phone is back online.
        case queued
        /// Counted as a confirmation of another driver's report, which only that driver can change.
        case merged
    }

    var id: String
    var state: State = .sent
    /// The end of the server's window for changing the report: its `editableUntil`, else
    /// `receivedAt` + 60 s. Nil while there is no answer, and for a merged report.
    var editableUntil: Date? = nil
}

/// Sends reports and builds the Undo bar's chips. Backed by the shared module's ReportQueue and
/// ReportsService; tests and previews use their own.
@MainActor
protocol ReportSubmitting: AnyObject {
    /// The chips for a report about to be sent, in the bar's order. Empty when it has none.
    func choices(for draft: ReportDraft) -> [ReportChoice]
    /// Sends the report with its type alone.
    func submit(_ draft: ReportDraft) async throws -> ReportReceipt
    /// Sets the subtype and/or the side; nil keeps the current value. A queued report is
    /// refined once it has gone up.
    func refine(_ receipt: ReportReceipt, subtype: String?, side: RoadSide?) async throws
    /// Whether `withdraw` really takes a report back. When it cannot, the bar offers Close
    /// in place of Undo.
    var canWithdraw: Bool { get }
    func withdraw(_ receipt: ReportReceipt) async throws
}

/// Texts on the Undo bar.
enum ReportText {
    /// "Traffic jam reported on M1." with the road when it is known.
    static func sentLine(kind: ReportKind, road: String?) -> (key: String, arguments: [String]) {
        let base: String
        switch kind {
        case .signal: return ("sent_signal", [])
        case .closed: base = "cl_sent"
        default: base = "sent_\(kind.rawValue)"
        }
        guard let road = road?.trimmingCharacters(in: .whitespaces), !road.isEmpty else {
            return (base + "_here", [])
        }
        return (RoadName.key(base, for: road), [road])
    }

    /// The question above the chips.
    static func questionKey(for kind: ReportKind) -> String? {
        switch kind {
        case .jam: "q_jam"
        case .police: "q_police"
        case .accident: "q_accident"
        case .flood: "q_flood"
        case .hazard: "q_hazard"
        case .closed: "ui.cl_q"
        case .signal: nil
        }
    }

    /// The bar's first line while the report is going or has gone.
    static func headline(for bar: ReportFlowModel.Bar) -> (key: String, arguments: [String]) {
        switch bar.phase {
        case .merged: return ("report.merged", [])
        case .queued: return ("report_queued", [])
        case .failed: return (bar.problem?.key ?? "report.failed", [])
        case .sending, .sent:
            if let key = bar.sideChoice?.confirmationKey ?? bar.subtypeChoice?.confirmationKey {
                return (key, [])
            }
            return sentLine(kind: bar.kind, road: bar.road)
        }
    }

    /// What to say about a failed send or refinement: `error.<code>` when the code is known,
    /// otherwise the general line for a report that did not go.
    static func problem(for error: any Error) -> ReportFlowModel.Problem {
        let key = ErrorMessage.key(for: error)
        let retryAt = (error as? CodedError)?.retryAt
        switch key {
        case "error.unknown":
            return .init(key: "report.failed")
        case "error.report_cooldown":
            // The line names the time the next report is taken; without it, say why only.
            guard let retryAt else { return .init(key: "error.rate_limited") }
            return .init(key: key, retryAt: retryAt)
        default:
            return .init(key: key)
        }
    }
}

/// From the first tap on a badge to the end of the Undo window. The report goes at once with
/// its type alone; the bar shows straight away, before the server answers, and each chip
/// chosen there refines it.
@MainActor
@Observable
final class ReportFlowModel {
    enum Phase: Equatable {
        case sending
        case sent
        /// Saved on the phone until there is signal.
        case queued
        /// Counted as a confirmation of another driver's report; nothing to refine.
        case merged
        /// The server did not take it; the bar becomes a retry line.
        case failed
    }

    /// A failed send or refinement, as a string key. `retryAt` fills the time in
    /// error.report_cooldown.
    struct Problem: Equatable, Sendable {
        var key: String
        var retryAt: Date?
    }

    struct Bar: Equatable {
        var kind: ReportKind
        var road: String?
        var phase: Phase
        /// The chips offered, in order.
        var choices: [ReportChoice]
        /// The last chip chosen that sets a subtype, and the last that sets a side.
        var subtypeChoice: ReportChoice?
        var sideChoice: ReportChoice?
        var problem: Problem?
        /// When the Undo window started, for the timer drawn on the bar.
        var shownAt: Date
        /// When the bar closes: the server's edit deadline once it answers, else the window
        /// counted from `shownAt`.
        var endsAt: Date

        func isChosen(_ choice: ReportChoice) -> Bool {
            choice == subtypeChoice || choice == sideChoice
        }

        /// Chips are offered while the report can still change: not after a failure or a merge.
        var offersChoices: Bool {
            !choices.isEmpty && phase != .failed && phase != .merged
        }
    }

    /// How long the bar holds while the server has not answered: its 60 s edit window.
    static let undoWindow: Duration = .seconds(60)

    private(set) var bar: Bar?
    /// Bumped when a report lands, so the Report button and the pin pulse once.
    private(set) var landedCount = 0
    /// Bumped when a chip is chosen, so the chosen capsule pulses once.
    private(set) var refinedCount = 0

    @ObservationIgnored private let sender: ReportSubmitting
    @ObservationIgnored private let window: Duration
    @ObservationIgnored private let now: () -> Date
    @ObservationIgnored private var draft: ReportDraft?
    @ObservationIgnored private var receipt: ReportReceipt?
    @ObservationIgnored private var timer: Task<Void, Never>?
    @ObservationIgnored private var generation = 0
    /// Sends taken back with Undo before their receipt came; withdrawn when it does.
    @ObservationIgnored private var undoneGenerations: Set<Int> = []

    init(sender: ReportSubmitting, window: Duration = ReportFlowModel.undoWindow, now: @escaping () -> Date = Date.init) {
        self.sender = sender
        self.window = window
        self.now = now
    }

    /// Sends a report of `kind` from `fix`. The bar shows at once.
    func send(_ kind: ReportKind, fix: ReportFix, road: String?) {
        generation += 1
        let draft = ReportDraft(kind: kind, fix: fix, createdAt: now())
        self.draft = draft
        receipt = nil
        let shown = now()
        bar = Bar(kind: kind, road: road, phase: .sending, choices: sender.choices(for: draft), shownAt: shown, endsAt: shown + window.timeInterval)
        restartTimer()
        submit(draft, generation: generation)
    }

    /// Refines the report on the bar with a chip. Sent as soon as the report has a receipt;
    /// a subtype chip keeps the side chosen before, and the other way round.
    func choose(_ choice: ReportChoice) {
        guard var bar, bar.offersChoices, bar.choices.contains(choice) else { return }
        if choice.subtype != nil { bar.subtypeChoice = choice }
        if choice.side != nil { bar.sideChoice = choice }
        bar.problem = nil
        self.bar = bar
        refinedCount += 1
        if let receipt { refine(receipt, generation: generation) }
    }

    /// Whether the bar offers Undo; when the sender cannot take a report back, it offers Close.
    var offersUndo: Bool { sender.canWithdraw }

    /// Closes the bar and leaves the report as sent.
    func dismiss() {
        guard bar != nil else { return }
        close()
    }

    /// Takes the report back and closes the bar.
    func undo() {
        guard offersUndo else { return dismiss() }
        let taken = receipt
        if taken == nil, bar?.phase == .sending { undoneGenerations.insert(generation) }
        close()
        if let taken {
            Task { try? await sender.withdraw(taken) }
        }
    }

    /// Tries a failed report again.
    func retry() {
        guard let draft, bar?.phase == .failed else { return }
        generation += 1
        bar?.phase = .sending
        bar?.problem = nil
        let shown = now()
        bar?.shownAt = shown
        bar?.endsAt = shown + window.timeInterval
        restartTimer()
        submit(draft, generation: generation)
    }

    /// Closes the bar when the Undo window ends. A failed report keeps its retry line.
    func expire() {
        guard let bar, bar.phase != .failed else { return }
        close()
    }

    private func close() {
        timer?.cancel()
        timer = nil
        generation += 1
        bar = nil
        draft = nil
        receipt = nil
    }

    private func submit(_ draft: ReportDraft, generation: Int) {
        Task {
            do {
                let receipt = try await sender.submit(draft)
                guard generation == self.generation else {
                    if self.undoneGenerations.remove(generation) != nil {
                        try? await self.sender.withdraw(receipt)
                    }
                    return
                }
                self.receipt = receipt
                switch receipt.state {
                case .sent: bar?.phase = .sent
                case .queued: bar?.phase = .queued
                case .merged: bar?.phase = .merged
                }
                landedCount += 1
                if let until = receipt.editableUntil {
                    // Held to one window from now, so a phone clock behind the server's cannot
                    // keep the bar up longer than that.
                    let start = now()
                    bar?.endsAt = min(max(until, start), start + window.timeInterval)
                    restartTimer()
                }
                if receipt.state != .merged, bar?.subtypeChoice != nil || bar?.sideChoice != nil {
                    refine(receipt, generation: generation)
                }
            } catch {
                self.undoneGenerations.remove(generation)
                guard generation == self.generation else { return }
                bar?.phase = .failed
                bar?.problem = ReportText.problem(for: error)
                timer?.cancel()
            }
        }
    }

    /// Sends everything chosen so far in one refinement.
    private func refine(_ receipt: ReportReceipt, generation: Int) {
        guard receipt.state != .merged, let bar else { return }
        let subtype = bar.subtypeChoice?.subtype
        let side = bar.sideChoice?.side
        Task {
            do {
                try await sender.refine(receipt, subtype: subtype, side: side)
            } catch {
                guard generation == self.generation else { return }
                self.bar?.problem = ReportText.problem(for: error)
            }
        }
    }

    private func restartTimer() {
        timer?.cancel()
        let wait = Duration.seconds(max(0, (bar?.endsAt ?? now()).timeIntervalSince(now())))
        timer = Task { [weak self] in
            try? await Task.sleep(for: wait)
            guard !Task.isCancelled else { return }
            self?.expire()
        }
    }
}

#if DEBUG
/// Takes every report and answers after a short pause, so the report flow can be tried in the
/// simulator with the launch argument "-KoltarPreviewReports YES". Nothing leaves the phone.
@MainActor
final class PreviewReportSender: ReportSubmitting {
    private var count = 0

    func choices(for draft: ReportDraft) -> [ReportChoice] {
        ReportChoice.previewChoices(for: draft.kind)
    }

    func submit(_ draft: ReportDraft) async throws -> ReportReceipt {
        try await Task.sleep(for: .milliseconds(300))
        count += 1
        return ReportReceipt(id: "preview-\(count)")
    }

    func refine(_: ReportReceipt, subtype _: String?, side _: RoadSide?) async throws {}

    let canWithdraw = true

    func withdraw(_: ReportReceipt) async throws {}
}

extension ReportChoice {
    /// The chips the backend's sheet mapping gives, written out for previews.
    static func previewChoices(for kind: ReportKind) -> [ReportChoice] {
        switch kind {
        case .jam:
            [.init(labelKey: "sub_jam_moderate", subtype: "moderate"), .init(labelKey: "sub_jam_heavy", subtype: "heavy"),
             .init(labelKey: "sub_jam_standstill", subtype: "standstill")]
        case .police:
            [.init(labelKey: "sub_police_mine", side: .mySide), .init(labelKey: "sub_police_other", side: .otherSide)]
        case .accident:
            [.init(labelKey: "sub_acc_minor", subtype: "minor"), .init(labelKey: "sub_acc_major", subtype: "major"),
             .init(labelKey: "sub_acc_other", side: .otherSide)]
        case .flood:
            [.init(labelKey: "sub_flood_water", subtype: "passable"), .init(labelKey: "sub_flood_impassable", subtype: "impassable")]
        case .hazard:
            [.init(labelKey: "sub_haz_object", subtype: "object"), .init(labelKey: "sub_haz_pothole", subtype: "pothole"),
             .init(labelKey: "sub_haz_vehicle", subtype: "stopped_vehicle"), .init(labelKey: "sub_haz_animal", subtype: "animal"),
             .init(labelKey: "sub_haz_fog", subtype: "fog"), .init(labelKey: "sub_haz_slippery", subtype: "slippery"),
             .init(labelKey: "sub_haz_lane", subtype: "blocked_lane")]
        case .closed:
            [.init(labelKey: "cl_towards", labelArguments: ["Curepipe"], side: .mySide),
             .init(labelKey: "cl_towards", labelArguments: ["Port Louis"], side: .otherSide),
             .init(labelKey: "cl_both", side: .both, confirmationKey: "cl_both_sent")]
        case .signal:
            []
        }
    }
}
#endif

extension Duration {
    /// The duration in seconds, for date arithmetic.
    var timeInterval: TimeInterval {
        let (seconds, attoseconds) = components
        return Double(seconds) + Double(attoseconds) / 1e18
    }
}
