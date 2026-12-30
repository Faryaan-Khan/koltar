import Foundation
import SwiftUI
import Testing
@testable import KoltarApp

@MainActor
final class FakeReportSender: ReportSubmitting {
    var fails = false
    private(set) var submitted: [ReportDraft] = []
    private(set) var refined: [(ReportReceipt, ReportSubtype)] = []
    private(set) var withdrawn: [ReportReceipt] = []

    func submit(_ draft: ReportDraft) async throws -> ReportReceipt {
        submitted.append(draft)
        if fails { throw URLError(.notConnectedToInternet) }
        return ReportReceipt(id: "r\(submitted.count)")
    }

    func refine(_ receipt: ReportReceipt, subtype: ReportSubtype) async throws {
        refined.append((receipt, subtype))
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

@MainActor
@Suite("Reporting")
struct ReportFlowTests {
    private let here = Coordinate(latitude: -20.2400, longitude: 57.4900)

    @Test("The bar shows at the first tap, before the server answers, then the report lands once")
    func sendsAtOnce() async {
        let sender = FakeReportSender()
        let model = ReportFlowModel(sender: sender, window: .seconds(60))
        model.send(.jam, at: here, heading: 270, road: "M1")
        #expect(model.bar?.phase == .sending)
        #expect(model.bar?.kind == .jam)
        await settle()
        #expect(model.bar?.phase == .sent)
        #expect(model.landedCount == 1)
        #expect(sender.submitted.map(\.kind) == [.jam])
        #expect(sender.submitted.first?.headingDegrees == 270)
    }

    @Test("A subtype chosen before the answer is sent once the report has a receipt")
    func refinesAfterReceipt() async {
        let sender = FakeReportSender()
        let model = ReportFlowModel(sender: sender, window: .seconds(60))
        model.send(.hazard, at: here, heading: nil, road: nil)
        model.choose(.hazardPothole)
        #expect(model.bar?.subtype == .hazardPothole)
        #expect(model.refinedCount == 1)
        await settle()
        #expect(sender.refined.map { $0.1 } == [.hazardPothole])
        model.choose(.jamHeavy)
        #expect(model.bar?.subtype == .hazardPothole)
    }

    @Test("One tap sends the report with no subtype; nothing follows when none is chosen")
    func oneTapNoSubtype() async {
        let sender = FakeReportSender()
        let model = ReportFlowModel(sender: sender, window: .seconds(60))
        model.send(.police, at: here, heading: 90, road: "M2")
        await settle()
        #expect(sender.submitted.count == 1)
        #expect(sender.submitted.first?.kind == .police)
        #expect(model.bar?.phase == .sent)
        #expect(model.bar?.subtype == nil)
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
        model.send(.police, at: here, heading: nil, road: "A1")
        await settle()
        model.undo()
        #expect(model.bar == nil)
        await settle()
        #expect(sender.withdrawn == [ReportReceipt(id: "r1")])
    }

    @Test("A failure turns the bar into a retry line that outlives the timer")
    func failure() async {
        let sender = FakeReportSender()
        sender.fails = true
        let model = ReportFlowModel(sender: sender, window: .seconds(60))
        model.send(.flood, at: here, heading: nil, road: nil)
        await settle()
        #expect(model.bar?.phase == .failed)
        model.expire()
        #expect(model.bar?.phase == .failed)
        sender.fails = false
        model.retry()
        await settle()
        #expect(model.bar?.phase == .sent)
        #expect(sender.submitted.count == 2)
    }

    @Test("The bar closes by itself when the Undo window ends")
    func expires() async throws {
        let sender = FakeReportSender()
        let model = ReportFlowModel(sender: sender, window: .milliseconds(50))
        model.send(.accident, at: here, heading: nil, road: nil)
        try await Task.sleep(for: .milliseconds(300))
        #expect(model.bar == nil)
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

    @Test("Subtypes per report, two to four choices, none for closures and lights")
    func subtypes() {
        #expect(ReportSubtype.options(for: .jam).count == 3)
        #expect(ReportSubtype.options(for: .police).count == 2)
        #expect(ReportSubtype.options(for: .hazard).count == 4)
        #expect(ReportSubtype.options(for: .closed).isEmpty)
        #expect(ReportSubtype.questionKey(for: .signal) == nil)
        #expect(ReportKind.allCases.count == 7)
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
