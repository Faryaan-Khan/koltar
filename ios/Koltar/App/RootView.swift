import SwiftUI

/// Location explanation first (once), then the map. Guidance covers the map while it runs.
/// Sets the theme, the glass rules and the language for everything below it.
struct RootView: View {
    @Bindable var model: AppModel

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var autoDark = false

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
        .id(model.language)
        .environment(\.locale, model.language.locale)
        .environment(\.koltarGlass, glassEnvironment)
        .preferredColorScheme(colorScheme)
        .animation(KoltarMotion.spring(KoltarSprings.standard, reduceMotion: reduceMotion), value: model.permission.needsExplanation)
        .animation(KoltarMotion.spring(KoltarSprings.morph, reduceMotion: reduceMotion), value: model.isNavigating)
        .animation(KoltarMotion.focusShift, value: model.language)
        .onChange(of: model.permission.status, initial: true) { _, _ in
            model.prepareEngineIfAllowed()
        }
        .task {
            model.glassConditions.start()
            model.connectivity.start()
            await model.refreshClosures()
        }
        .task(id: model.settings.theme) { await followSunset() }
    }

    private var glassEnvironment: GlassEnvironment {
        GlassEnvironment(
            solidFallback: model.settings.solidControls || model.glassConditions.lowPower || model.glassConditions.thermalLimit,
            increaseContrast: false,
            moving: false,
            imagery: false
        )
    }

    private var colorScheme: ColorScheme? {
        switch model.settings.theme {
        case .light: .light
        case .dark: .dark
        case .auto: autoDark ? .dark : .light
        }
    }

    /// Auto: dark from sunset to sunrise where the phone is (Port Louis until a fix is known),
    /// checked every minute.
    private func followSunset() async {
        guard model.settings.theme == .auto else { return }
        while !Task.isCancelled {
            let here = model.currentCoordinate ?? Coordinate.portLouis
            autoDark = SolarTimes.isDark(at: .now, at: here, timeZone: .autoupdatingCurrent)
            try? await Task.sleep(for: .seconds(60))
        }
    }
}
