import Foundation
import SwiftUI
import Testing
@testable import KoltarApp

@MainActor
final class FakeReportSender: ReportSubmitting {
    var fails = false
    var receiptState: ReportReceipt.State = .sent
    var editableUntil: Date?
    var canWithdraw = true
    var refineError: (any Error)?
    private(set) var submitted: [ReportDraft] = []
    private(set) var refined: [(receipt: ReportReceipt, subtype: String?, side: RoadSide?)] = []
    private(set) var withdrawn: [ReportReceipt] = []

    func choices(for draft: ReportDraft) -> [ReportChoice] {
        ReportChoice.previewChoices(for: draft.kind)
    }

    func submit(_ draft: ReportDraft) async throws -> ReportReceipt {
        submitted.append(draft)
        if fails { throw URLError(.notConnectedToInternet) }
        return ReportReceipt(id: "r\(submitted.count)", state: receiptState, editableUntil: editableUntil)
    }

    func refine(_ receipt: ReportReceipt, subtype: String?, side: RoadSide?) async throws {
        refined.append((receipt, subtype, side))
        if let refineError { throw refineError }
    }

    func withdraw(_ receipt: ReportReceipt) async throws {
        withdrawn.append(receipt)
    }
}

/// Lets the tasks the model started run to their end.
@MainActor
private func settle() async {
    for _ in 0..<20 { await Task.yield() }
}

private let here = Coordinate(latitude: -20.2400, longitude: 57.4900)

private func fix(heading: Double? = nil, at coordinate: Coordinate = here) -> ReportFix {
    ReportFix(coordinate: coordinate, accuracyMeters: 8, speedKph: 40, headingDegrees: heading, takenAt: .now)
}

@MainActor
@Suite("Reporting")
struct ReportFlowTests {
    private func choice(_ model: ReportFlowModel, _ key: String) throws -> ReportChoice {
        try #require(model.bar?.choices.first { $0.labelKey == key })
    }

    @Test("The bar shows at the first tap, before the server answers, then the report lands once")
    func sendsAtOnce() async {
        let sender = FakeReportSender()
        let model = ReportFlowModel(sender: sender, window: .seconds(60))
        model.send(.jam, fix: fix(heading: 270), road: "M1")
        #expect(model.bar?.phase == .sending)
        #expect(model.bar?.kind == .jam)
        #expect(model.bar?.choices.map(\.labelKey) == ["sub_jam_moderate", "sub_jam_heavy", "sub_jam_standstill"])
        await settle()
        #expect(model.bar?.phase == .sent)
        #expect(model.landedCount == 1)
        #expect(sender.submitted.map(\.kind) == [.jam])
        #expect(sender.submitted.first?.headingDegrees == 270)
        #expect(sender.submitted.first?.fix.accuracyMeters == 8)
    }

    @Test("A chip chosen before the answer is sent once the report has a receipt")
    func refinesAfterReceipt() async throws {
        let sender = FakeReportSender()
        let model = ReportFlowModel(sender: sender, window: .seconds(60))
        model.send(.hazard, fix: fix(), road: nil)
        let pothole = try choice(model, "sub_haz_pothole")
        model.choose(pothole)
        #expect(model.bar?.subtypeChoice == pothole)
        #expect(model.refinedCount == 1)
        #expect(sender.refined.isEmpty)
        await settle()
        #expect(sender.refined.count == 1)
        #expect(sender.refined.first?.subtype == "pothole")
        #expect(sender.refined.first?.side == nil)
        // A chip of another report is ignored.
        model.choose(ReportChoice(labelKey: "sub_jam_heavy", subtype: "heavy"))
        #expect(model.bar?.subtypeChoice == pothole)
    }

    @Test("A side chip keeps the subtype chosen before, and both go in the refinement")
    func subtypeAndSide() async throws {
        let sender = FakeReportSender()
        let model = ReportFlowModel(sender: sender, window: .seconds(60))
        model.send(.accident, fix: fix(), road: "M2")
        await settle()
        let major = try choice(model, "sub_acc_major")
        let otherSide = try choice(model, "sub_acc_other")
        model.choose(major)
        model.choose(otherSide)
        #expect(model.bar?.isChosen(major) == true)
        #expect(model.bar?.isChosen(otherSide) == true)
        await settle()
        #expect(sender.refined.last?.subtype == "major")
        #expect(sender.refined.last?.side == .otherSide)
    }

    @Test("Both directions sends side both and the bar says the road is closed both ways")
    func closureBoth() async throws {
        let sender = FakeReportSender()
        let model = ReportFlowModel(sender: sender, window: .seconds(60))
        model.send(.closed, fix: fix(heading: 0), road: "A1")
        await settle()
        let both = try choice(model, "cl_both")
        model.choose(both)
        await settle()
        #expect(sender.refined.last?.side == .both)
        let bar = try #require(model.bar)
        #expect(ReportText.headline(for: bar).key == "cl_both_sent")
    }

    @Test("A refusal from the server shows its error line on the bar")
    func refineError() async throws {
        let sender = FakeReportSender()
        sender.refineError = CodedError(code: "edit_window_closed")
        let model = ReportFlowModel(sender: sender, window: .seconds(60))
        model.send(.police, fix: fix(), road: nil)
        await settle()
        let otherSide = try choice(model, "sub_police_other")
        model.choose(otherSide)
        await settle()
        #expect(model.bar?.problem?.key == "error.edit_window_closed")
        #expect(model.bar?.phase == .sent)
    }

    @Test("A queued report keeps its chips; a merged one offers none")
    func queuedAndMerged() async throws {
        let sender = FakeReportSender()
        sender.receiptState = .queued
        let model = ReportFlowModel(sender: sender, window: .seconds(60))
        model.send(.jam, fix: fix(), road: nil)
        await settle()
        #expect(model.bar?.phase == .queued)
        #expect(model.bar?.offersChoices == true)
        let queuedBar = try #require(model.bar)
        #expect(ReportText.headline(for: queuedBar).key == "report_queued")
        let heavy = try choice(model, "sub_jam_heavy")
        model.choose(heavy)
        await settle()
        #expect(sender.refined.last?.subtype == "heavy")

        sender.receiptState = .merged
        model.send(.flood, fix: fix(), road: nil)
        await settle()
        #expect(model.bar?.phase == .merged)
        #expect(model.bar?.offersChoices == false)
        let before = sender.refined.count
        let water = try choice(model, "sub_flood_water")
        model.choose(water)
        await settle()
        #expect(sender.refined.count == before)
    }

    @Test("One tap sends the report with no subtype; nothing follows when none is chosen")
    func oneTapNoSubtype() async {
        let sender = FakeReportSender()
        let model = ReportFlowModel(sender: sender, window: .seconds(60))
        model.send(.police, fix: fix(heading: 90), road: "M2")
        await settle()
        #expect(sender.submitted.count == 1)
        #expect(sender.submitted.first?.kind == .police)
        #expect(model.bar?.phase == .sent)
        #expect(model.bar?.subtypeChoice == nil && model.bar?.sideChoice == nil)
        model.expire()
        await settle()
        #expect(model.bar == nil)
        #expect(sender.refined.isEmpty)
        #expect(sender.withdrawn.isEmpty)
    }

    @Test("Undo takes the report back and closes the bar")
    func undo() async {
        let sender = FakeReportSender()
        let model = ReportFlowModel(sender: sender, window: .seconds(60))
        model.send(.police, fix: fix(), road: "A1")
        await settle()
        model.undo()
        #expect(model.bar == nil)
        await settle()
        #expect(sender.withdrawn == [ReportReceipt(id: "r1")])
    }

    @Test("Undo tapped before the server answers withdraws the report once its receipt comes")
    func undoWhileSending() async {
        let sender = FakeReportSender()
        let model = ReportFlowModel(sender: sender, window: .seconds(60))
        model.send(.jam, fix: fix(), road: nil)
        model.undo()
        #expect(model.bar == nil)
        await settle()
        #expect(sender.withdrawn == [ReportReceipt(id: "r1")])
    }

    @Test("When reports can't be taken back, the bar offers Close, which leaves the report sent")
    func closeInsteadOfUndo() async {
        let sender = FakeReportSender()
        sender.canWithdraw = false
        let model = ReportFlowModel(sender: sender, window: .seconds(60))
        model.send(.police, fix: fix(), road: "A1")
        await settle()
        #expect(!model.offersUndo)
        model.undo()
        #expect(model.bar == nil)
        await settle()
        #expect(sender.withdrawn.isEmpty)
        #expect(sender.submitted.count == 1)
    }

    @Test("A failure turns the bar into a retry line that outlives the timer")
    func failure() async {
        let sender = FakeReportSender()
        sender.fails = true
        let model = ReportFlowModel(sender: sender, window: .seconds(60))
        model.send(.flood, fix: fix(), road: nil)
        await settle()
        #expect(model.bar?.phase == .failed)
        #expect(model.bar?.problem?.key == "error.no_connection")
        #expect(model.bar?.offersChoices == false)
        model.expire()
        #expect(model.bar?.phase == .failed)
        sender.fails = false
        model.retry()
        await settle()
        #expect(model.bar?.phase == .sent)
        #expect(model.bar?.problem == nil)
        #expect(sender.submitted.count == 2)
    }

    @Test("The bar closes by itself when the Undo window ends")
    func expires() async throws {
        let sender = FakeReportSender()
        let model = ReportFlowModel(sender: sender, window: .milliseconds(50))
        model.send(.accident, fix: fix(), road: nil)
        try await Task.sleep(for: .milliseconds(300))
        #expect(model.bar == nil)
    }

    @Test("The bar closes at the server's edit deadline, not one window after the send")
    func closesAtTheServersDeadline() async throws {
        let sender = FakeReportSender()
        sender.editableUntil = Date.now.addingTimeInterval(0.05)
        let model = ReportFlowModel(sender: sender, window: .seconds(60))
        model.send(.jam, fix: fix(), road: nil)
        await settle()
        let endsAt = try #require(model.bar?.endsAt)
        #expect(endsAt.timeIntervalSinceNow < 1)
        try await Task.sleep(for: .milliseconds(300))
        #expect(model.bar == nil)
    }

    @Test("A deadline further away than the window is held to the window")
    func deadlineHeldToTheWindow() async throws {
        let sender = FakeReportSender()
        sender.editableUntil = Date.now.addingTimeInterval(3_600)
        let model = ReportFlowModel(sender: sender, window: .seconds(60))
        model.send(.police, fix: fix(), road: nil)
        await settle()
        let endsAt = try #require(model.bar?.endsAt)
        #expect(endsAt.timeIntervalSinceNow <= 60)
    }

    @Test("The sent line names the road, takes the article for road numbers, or says here")
    func sentLines() {
        #expect(ReportText.sentLine(kind: .jam, road: "M1") == ("sent_jam", ["M1"]))
        #expect(ReportText.sentLine(kind: .jam, road: "Moka").key == "sent_jam_named")
        #expect(ReportText.sentLine(kind: .closed, road: "A1").key == "cl_sent")
        #expect(ReportText.sentLine(kind: .closed, road: nil).key == "cl_sent_here")
        #expect(ReportText.sentLine(kind: .accident, road: "  ").key == "sent_accident_here")
        #expect(ReportText.sentLine(kind: .signal, road: "M1") == ("sent_signal", []))
    }

    @Test("Each report but the broken light asks a question")
    func questions() {
        #expect(ReportText.questionKey(for: .closed) == "ui.cl_q")
        #expect(ReportText.questionKey(for: .signal) == nil)
        #expect(ReportKind.allCases.count == 7)
    }

    @Test("Errors become their error line; a wait names its time, and unknown ones the general line")
    func problems() {
        let at = Date(timeIntervalSince1970: 1_800_000_000)
        #expect(ReportText.problem(for: CodedError(code: "report_cooldown", retryAt: at)) == ReportFlowModel.Problem(key: "error.report_cooldown", retryAt: at))
        #expect(ReportText.problem(for: CodedError(code: "report_cooldown")).key == "error.rate_limited")
        #expect(ReportText.problem(for: CodedError(code: "not_report_owner")).key == "error.not_report_owner")
        #expect(ReportText.problem(for: CodedError(code: "no_such_code")).key == "report.failed")
    }
}

@Suite("Closure directions")
struct TowardsPlacesTests {
    /// On the motorway between Rose-Hill and Moka, near Ébène.
    private let ebene = Coordinate(latitude: -20.2440, longitude: 57.4890)

    @Test("Heading south picks the nearest town ahead and the nearest behind")
    func aheadAndBehind() {
        let picks = TowardsPlaces.pick(from: ebene, heading: 180)
        #expect(picks.map(\.name) == ["Quatre Bornes", "Moka"])
        #expect(TowardsPlaces.angle(between: picks[0].bearingDegrees, and: 180) <= TowardsPlaces.coneDegrees)
        #expect(TowardsPlaces.angle(between: picks[1].bearingDegrees, and: 0) <= TowardsPlaces.coneDegrees)
    }

    @Test("No heading, or a place off both islands, gives no town")
    func unknown() {
        #expect(TowardsPlaces.pick(from: ebene, heading: nil).isEmpty)
        #expect(TowardsPlaces.pick(from: Coordinate(latitude: -4.6, longitude: 55.45), heading: 0).isEmpty)
    }

    @Test("Rodrigues names only its own towns")
    func rodrigues() {
        let picks = TowardsPlaces.pick(from: Coordinate(latitude: -19.7000, longitude: 63.4000), heading: 45)
        #expect(picks.map(\.name) == ["Port Mathurin", "La Ferme"])
    }

    @Test("Bearings run clockwise from north and angles fold to 0...180")
    func bearings() {
        let origin = Coordinate(latitude: -20.2, longitude: 57.5)
        #expect(abs(TowardsPlaces.bearing(from: origin, to: Coordinate(latitude: -20.1, longitude: 57.5))) < 0.01)
        #expect(abs(TowardsPlaces.bearing(from: origin, to: Coordinate(latitude: -20.2, longitude: 57.6)) - 90) < 0.1)
        #expect(abs(TowardsPlaces.bearing(from: origin, to: Coordinate(latitude: -20.3, longitude: 57.5)) - 180) < 0.01)
        #expect(TowardsPlaces.angle(between: 350, and: 10) == 20)
        #expect(TowardsPlaces.angle(between: 90, and: 270) == 180)
    }

    @Test("The route gives the heading at the nearest point when the phone has no course")
    func routeHeading() throws {
        let line = [
            Coordinate(latitude: -20.20, longitude: 57.50),
            Coordinate(latitude: -20.20, longitude: 57.50),
            Coordinate(latitude: -20.30, longitude: 57.50),
            Coordinate(latitude: -20.30, longitude: 57.60),
        ]
        let south = try #require(TowardsPlaces.heading(along: line, near: Coordinate(latitude: -20.21, longitude: 57.50)))
        #expect(abs(south - 180) < 0.01)
        let east = try #require(TowardsPlaces.heading(along: line, near: Coordinate(latitude: -20.30, longitude: 57.59)))
        #expect(abs(east - 90) < 0.1)
        #expect(TowardsPlaces.heading(along: [line[0]], near: line[0]) == nil)
    }
}

@MainActor
@Suite("Settings and saved places")
struct SettingsTests {
    private func freshDefaults() -> UserDefaults {
        let name = "koltar.tests.\(UUID().uuidString)"
        return UserDefaults(suiteName: name)!
    }

    @Test("Choices survive a restart")
    func settings() {
        let defaults = freshDefaults()
        let first = AppSettings(defaults: defaults)
        #expect(first.theme == .auto && first.sound == .voiceOn && !first.solidControls && first.languageOverride == nil)
        first.theme = .dark
        first.sound = .alertsOnly
        first.solidControls = true
        first.languageOverride = .fr
        let second = AppSettings(defaults: defaults)
        #expect(second.theme == .dark)
        #expect(second.sound == .alertsOnly)
        #expect(second.solidControls)
        #expect(second.languageOverride == .fr)
    }

    @Test("Auto leaves the scheme to the phone; Light and Dark force it")
    func themeFollowsPhone() {
        #expect(ThemeChoice.auto.colorScheme == nil)
        #expect(ThemeChoice.light.colorScheme == .light)
        #expect(ThemeChoice.dark.colorScheme == .dark)
    }

    @Test("Favourites keep their order across a restart, never twice the same place")
    func favourites() {
        let defaults = freshDefaults()
        let store = SavedPlacesStore(defaults: defaults)
        let places = ["Caudan", "Trou aux Biches", "Le Morne"].enumerated().map { index, name in
            PlaceItem(name: name, detail: "", coordinate: Coordinate(latitude: -20.1 - Double(index) / 10, longitude: 57.5))
        }
        places.forEach(store.addFavourite)
        store.addFavourite(places[0])
        #expect(store.favourites == places)
        store.moveFavourites(from: IndexSet(integer: 2), to: 0)
        #expect(SavedPlacesStore(defaults: defaults).favourites.map(\.name) == ["Le Morne", "Caudan", "Trou aux Biches"])
        store.moveFavourites(from: IndexSet(integer: 0), to: 3)
        #expect(store.favourites.map(\.name) == ["Caudan", "Trou aux Biches", "Le Morne"])
        store.removeFavourites(at: IndexSet(integer: 1))
        #expect(SavedPlacesStore(defaults: defaults).favourites.map(\.name) == ["Caudan", "Le Morne"])
    }

    @Test("The menu has Saved places, Settings, Help, and About and licences, in that order")
    func menu() {
        #expect(MenuPanel.items.map(\.sheet) == [.savedPlaces, .settings, .help, .about])
        #expect(MenuPanel.items.map(\.titleKey) == ["ui.menu_saved_places", "menu_settings", "ui.menu_help", "menu_about"])
    }

    @Test("Help explains reports only where Report is offered")
    func helpTopics() {
        #expect(HelpScreen.topics(reportsOffered: false).map(\.titleKey) == ["ui.help_getting_started", "ui.help_routes_traffic", "ui.help_no_signal"])
        #expect(HelpScreen.topics(reportsOffered: true).contains { $0.titleKey == "ui.help_reports" })
        #expect(HelpScreen.emergencyNumbers.map(\.number) == ["114", "115"])
    }

    @Test("Home and Work are kept on the phone and can be cleared")
    func savedPlaces() {
        let defaults = freshDefaults()
        let home = PlaceItem(name: "Rose-Hill", detail: "Plaines Wilhems", coordinate: Coordinate(latitude: -20.2400, longitude: 57.4700))
        let store = SavedPlacesStore(defaults: defaults)
        #expect(store.place(for: .home) == nil)
        store.set(home, for: .home)
        #expect(SavedPlacesStore(defaults: defaults).place(for: .home) == home)
        #expect(SavedPlacesStore(defaults: defaults).place(for: .work) == nil)
        store.set(nil, for: .home)
        #expect(SavedPlacesStore(defaults: defaults).place(for: .home) == nil)
    }
}

@Suite("Screen strings")
struct ScreenStringTests {
    @Test("The keys the screens use are in the catalogue, in English and French", arguments: [
        "where_to", "cd_open_menu", "shortcut_home", "cd_set_work", "search_placeholder", "cat_petrol",
        "recent_heading", "route_summary", "route_summary_named", "route_loading_slow", "arrival_label",
        "then_instruction", "time_left", "dd_overview", "end", "ov_recentre", "voice_alerts_only",
        "report_title", "report_safety", "sent_jam_here", "q_hazard", "sub_haz_pothole", "ar_child",
        "theme_footer", "solid_controls", "menu_about", "osm_licence", "loc_title", "nogps_body",
        "ui.cl_q", "cl_towards", "cl_both", "cl_both_sent", "sub_haz_lane", "ui.menu_saved_places", "ui.menu_help",
        "ui.saved_places_title", "ui.cd_add_place", "ui.saved_footer", "ui.action_delete", "ui.help_using",
        "help_start_body", "help_routes_body", "ui.help_emergency_footer", "ui.call_samu", "error.edit_window_closed",
    ])
    func keys(key: String) throws {
        #expect(L10n.hasKey(key))
        let french = try #require(Bundle.main.path(forResource: "fr", ofType: "lproj").flatMap(Bundle.init(path:)))
        #expect(L10n.hasKey(key, bundle: french))
    }

    @Test("French prompts keep the no-break space before the question mark")
    func frenchSpacing() throws {
        let french = try #require(Bundle.main.path(forResource: "fr", ofType: "lproj").flatMap(Bundle.init(path:)))
        #expect(L10n.string("where_to", bundle: french).hasSuffix("\u{00A0}?"))
        #expect(L10n.string("then_instruction", "serrez à gauche", bundle: french) == "Puis serrez à gauche")
    }

    @Test("The style's label layers are read from its metadata")
    func labelLayers() throws {
        let style = #"{"version":8,"metadata":{"mu:label-layers":["place-town","road-label"]},"layers":[]}"#
        #expect(MapStyleProvider.labelLayerIDs(style: Data(style.utf8)) == ["place-town", "road-label"])
        #expect(MapStyleProvider.labelLayerIDs(style: Data("{}".utf8)).isEmpty)
    }
}
