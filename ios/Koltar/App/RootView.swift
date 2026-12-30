import SwiftUI

/// Location explanation first (once), then the map. Guidance covers the map while it runs.
/// Sets the theme, the glass rules and the language for everything below it.
struct RootView: View {
    @Bindable var model: AppModel

    @Environment(\.accessibilityReduceMotion) private var reduceMotion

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
            Task { await model.refreshMapPacks() }
            await model.refreshClosures()
        }
    }

    private var glassEnvironment: GlassEnvironment {
        GlassEnvironment(
            solidFallback: model.settings.solidControls || model.glassConditions.lowPower || model.glassConditions.thermalLimit,
            increaseContrast: false,
            moving: false,
            imagery: false
        )
    }

    /// Light and Dark force the scheme; Auto leaves it to the phone's own light or dark setting.
    private var colorScheme: ColorScheme? {
        model.settings.theme.colorScheme
    }
}

extension ThemeChoice {
    /// The scheme the app forces, or nil for Auto so the phone's setting applies.
    var colorScheme: ColorScheme? {
        switch self {
        case .auto: nil
        case .light: .light
        case .dark: .dark
        }
    }
}
