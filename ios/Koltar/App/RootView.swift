import SwiftUI

/// Location explanation first (once), then the map. Guidance covers the map while it runs.
struct RootView: View {
    @Bindable var model: AppModel

    var body: some View {
        ZStack {
            if model.isNavigating, let engine = model.engine {
                NavigationScreen(model: model, engine: engine)
                    .transition(.opacity)
            } else {
                MapScreen(model: model)
                    .transition(.opacity)
            }

            if model.permission.needsExplanation {
                LocationPermissionView(
                    onAllow: { model.permission.requestWhenInUse() },
                    onNotNow: { model.permission.declineForNow() }
                )
                .transition(.move(edge: .bottom).combined(with: .opacity))
                .zIndex(1)
            }
        }
        .animation(KoltarMotion.expand, value: model.permission.needsExplanation)
        .animation(KoltarMotion.expand, value: model.isNavigating)
        .onChange(of: model.permission.status, initial: true) { _, _ in
            model.prepareEngineIfAllowed()
        }
        .task { await model.refreshClosures() }
    }
}
