import SwiftUI

@main
struct KoltarApp: App {
    @State private var model: AppModel? = nil
    @State private var configError: String? = nil

    init() {
        do {
            _model = State(initialValue: AppModel(config: try AppConfig.load()))
        } catch {
            _configError = State(initialValue: String(describing: error))
        }
    }

    var body: some Scene {
        WindowGroup {
            if let model {
                RootView(model: model)
            } else {
                ConfigurationErrorView(detail: configError ?? "")
            }
        }
    }
}

/// Only reachable with a broken build configuration (missing endpoint keys in Info.plist).
private struct ConfigurationErrorView: View {
    let detail: String

    var body: some View {
        VStack(spacing: 12) {
            Text(L10n.string("error.unknown"))
                .koltarText(KoltarTypeScale.sheetTitle)
                .foregroundStyle(KoltarColor.ink)
                .multilineTextAlignment(.center)
            #if DEBUG
            Text(detail)
                .font(.footnote.monospaced())
                .foregroundStyle(KoltarColor.inkSecondary)
            #endif
        }
        .padding(24)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(KoltarColor.page)
    }
}
