import Foundation
import Observation

/// The detail a driver can add on the Undo bar after a report has gone.
enum ReportSubtype: String, Sendable, CaseIterable, Identifiable {
    case jamModerate, jamHeavy, jamStandstill
    case policeMySide, policeOtherSide
    case accidentMinor, accidentMajor, accidentOtherSide
    case floodWater, floodImpassable
    case hazardObject, hazardPothole, hazardVehicle, hazardAnimal

    var id: String { rawValue }

    var labelKey: String {
        switch self {
        case .jamModerate: "sub_jam_moderate"
        case .jamHeavy: "sub_jam_heavy"
        case .jamStandstill: "sub_jam_standstill"
        case .policeMySide: "sub_police_mine"
        case .policeOtherSide: "sub_police_other"
        case .accidentMinor: "sub_acc_minor"
        case .accidentMajor: "sub_acc_major"
        case .accidentOtherSide: "sub_acc_other"
        case .floodWater: "sub_flood_water"
        case .floodImpassable: "sub_flood_impassable"
        case .hazardObject: "sub_haz_object"
        case .hazardPothole: "sub_haz_pothole"
        case .hazardVehicle: "sub_haz_vehicle"
        case .hazardAnimal: "sub_haz_animal"
        }
    }

    /// The choices offered for a report, in the bar's order. Closures and broken lights have none.
    static func options(for kind: ReportKind) -> [ReportSubtype] {
        switch kind {
        case .jam: [.jamModerate, .jamHeavy, .jamStandstill]
        case .police: [.policeMySide, .policeOtherSide]
        case .accident: [.accidentMinor, .accidentMajor, .accidentOtherSide]
        case .flood: [.floodWater, .floodImpassable]
        case .hazard: [.hazardObject, .hazardPothole, .hazardVehicle, .hazardAnimal]
        case .closed, .signal: []
        }
    }

    /// The question above the choices.
    static func questionKey(for kind: ReportKind) -> String? {
        switch kind {
        case .jam: "q_jam"
        case .police: "q_police"
        case .accident: "q_accident"
        case .flood: "q_flood"
        case .hazard: "q_hazard"
        case .closed, .signal: nil
        }
    }
}

/// A report as the phone sends it: what, where, and which way the car was heading.
struct ReportDraft: Sendable, Equatable {
    var kind: ReportKind
    var coordinate: Coordinate
    var headingDegrees: Double?
    var createdAt: Date
}

/// The server's handle on a sent report, used to refine or withdraw it.
struct ReportReceipt: Sendable, Hashable {
    var id: String
}

/// Sends reports. The app wires this to the shared module's ReportsService once driver
/// credentials are in place; until then no sender is configured and Report is not offered.
@MainActor
protocol ReportSubmitting: AnyObject {
    func submit(_ draft: ReportDraft) async throws -> ReportReceipt
    func refine(_ receipt: ReportReceipt, subtype: ReportSubtype) async throws
    func withdraw(_ receipt: ReportReceipt) async throws
}

/// The sentence on the Undo bar: "Traffic jam reported on M1." with the road when it is known.
enum ReportText {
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
}

/// From the first tap on a badge to the end of the Undo window. The report goes at once; the
/// bar shows straight away, before the server answers, and a subtype chosen there refines it.
@MainActor
@Observable
final class ReportFlowModel {
    enum Phase: Equatable {
        case sending
        case sent
        /// The server did not take it; the bar becomes a retry line.
        case failed
    }

    struct Bar: Equatable {
        var kind: ReportKind
        var road: String?
        var phase: Phase
        var subtype: ReportSubtype?
        /// When the Undo window started, for the timer drawn on the bar.
        var shownAt: Date
    }

    static let undoWindow: Duration = .seconds(5)

    private(set) var bar: Bar?
    /// Bumped when a report lands, so the Report button and the pin pulse once.
    private(set) var landedCount = 0
    /// Bumped when a subtype is chosen, so the chosen capsule pulses once.
    private(set) var refinedCount = 0

    @ObservationIgnored private let sender: ReportSubmitting
    @ObservationIgnored private let window: Duration
    @ObservationIgnored private let now: () -> Date
    @ObservationIgnored private var draft: ReportDraft?
    @ObservationIgnored private var receipt: ReportReceipt?
    @ObservationIgnored private var timer: Task<Void, Never>?
    @ObservationIgnored private var generation = 0

    init(sender: ReportSubmitting, window: Duration = ReportFlowModel.undoWindow, now: @escaping () -> Date = Date.init) {
        self.sender = sender
        self.window = window
        self.now = now
    }

    /// Sends a report of `kind` at the car's position. The bar shows at once.
    func send(_ kind: ReportKind, at coordinate: Coordinate, heading: Double?, road: String?) {
        generation += 1
        let draft = ReportDraft(kind: kind, coordinate: coordinate, headingDegrees: heading, createdAt: now())
        self.draft = draft
        receipt = nil
        bar = Bar(kind: kind, road: road, phase: .sending, subtype: nil, shownAt: now())
        restartTimer()
        submit(draft, generation: generation)
    }

    /// Refines the report on the bar. Sent as soon as the report has a receipt.
    func choose(_ subtype: ReportSubtype) {
        guard var bar, ReportSubtype.options(for: bar.kind).contains(subtype) else { return }
        bar.subtype = subtype
        self.bar = bar
        refinedCount += 1
        if let receipt { refine(receipt, subtype) }
    }

    /// Takes the report back and closes the bar.
    func undo() {
        let taken = receipt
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
        bar?.shownAt = now()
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
                guard generation == self.generation else { return }
                self.receipt = receipt
                bar?.phase = .sent
                landedCount += 1
                if let subtype = bar?.subtype { refine(receipt, subtype) }
            } catch {
                guard generation == self.generation else { return }
                bar?.phase = .failed
                timer?.cancel()
            }
        }
    }

    private func refine(_ receipt: ReportReceipt, _ subtype: ReportSubtype) {
        Task { try? await sender.refine(receipt, subtype: subtype) }
    }

    private func restartTimer() {
        timer?.cancel()
        let window = window
        timer = Task { [weak self] in
            try? await Task.sleep(for: window)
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

    func submit(_ draft: ReportDraft) async throws -> ReportReceipt {
        try await Task.sleep(for: .milliseconds(300))
        count += 1
        return ReportReceipt(id: "preview-\(count)")
    }

    func refine(_: ReportReceipt, subtype _: ReportSubtype) async throws {}

    func withdraw(_: ReportReceipt) async throws {}
}
#endif
