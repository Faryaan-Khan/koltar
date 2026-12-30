package mu.koltar.ui

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.IntOffset
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.chrisbanes.haze.rememberHazeState
import mu.koltar.BuildConfig
import mu.koltar.MainViewModel
import mu.koltar.Screen
import mu.koltar.permission.LocationStep
import mu.koltar.ui.drive.DrivingScreen
import mu.koltar.ui.home.HomeScreen
import mu.koltar.ui.onboarding.LocationPermissionScreen
import mu.koltar.ui.settings.SettingsPage
import mu.koltar.ui.theme.DesignMotion
import mu.koltar.ui.theme.GlassEnvironment
import mu.koltar.ui.theme.GlassPolicy
import mu.koltar.ui.theme.Koltar
import mu.koltar.ui.theme.LocalGlass
import mu.koltar.ui.theme.LocalReduceMotion
import mu.koltar.ui.theme.rememberGlassSignals

/** Shared-axis push for full pages, 300 ms. */
private const val PAGE_PUSH_MS = 300

@Composable
fun KoltarRoot(
    viewModel: MainViewModel,
    screen: Screen,
    locationStep: LocationStep,
    locationDeferred: Boolean,
    onAllowLocation: () -> Unit,
    onDeferLocation: () -> Unit,
    onAskLocationAgain: () -> Unit,
    onOpenSettings: () -> Unit,
    onStartNavigation: () -> Unit,
    onFrameLabel: (String) -> Unit,
) {
    val languageTag = currentLocale().toLanguageTag()
    LaunchedEffect(languageTag) { viewModel.setLanguage(languageTag) }
    val preferences by viewModel.preferences.collectAsStateWithLifecycle()
    val reportBar by viewModel.reports.bar.collectAsStateWithLifecycle()
    val destination by viewModel.destinationName.collectAsStateWithLifecycle()
    val savedPlaces by viewModel.savedPlaces.collectAsStateWithLifecycle()
    val colors = Koltar.colors
    val hazeState = rememberHazeState()
    // Blur only behind the in-app setting or the debug flag until Haze over the map is measured;
    // the frame label below says which mode each frame was drawn in.
    val blurRequested = BuildConfig.GLASS_BLUR || preferences.blurGlass
    val signals = rememberGlassSignals(preferences.solidControls, blurRequested)
    val mode = GlassPolicy.mode(signals)
    // Switching the map between TextureView and SurfaceView recreates it, so it only follows the settings.
    val textureView = GlassPolicy.mapInTextureView(Build.VERSION.SDK_INT, preferences.solidControls, blurRequested)
    val pages = remember { mutableStateListOf<Page>() }
    LaunchedEffect(screen, mode, pages.size) {
        onFrameLabel("${screen.name.lowercase()}/${mode.name.lowercase()}${if (pages.isEmpty()) "" else "/page"}")
    }

    CompositionLocalProvider(LocalGlass provides GlassEnvironment(hazeState, mode, colors.isDark)) {
        Box(Modifier.fillMaxSize().background(colors.mapLand)) {
            key(textureView) {
                if (screen == Screen.NAVIGATING) {
                    val closures by viewModel.closures.collectAsStateWithLifecycle()
                    DrivingScreen(
                        core = viewModel.ferrostarCore,
                        closures = closures,
                        languageTag = languageTag,
                        hazeState = hazeState,
                        textureView = textureView,
                        preferences = preferences,
                        destinationName = destination,
                        reportBar = reportBar,
                        onReport = viewModel::report,
                        onUndoReport = viewModel.reports::undo,
                        onRefineReport = viewModel.reports::refine,
                        onRetryReport = viewModel.reports::retry,
                        onVoiceMode = { voice -> viewModel.updatePreferences { it.copy(voice = voice) } },
                        onOpenPage = { pages.add(it) },
                        onEnd = viewModel::stopNavigation,
                    )
                } else {
                    HomeScreen(
                        viewModel = viewModel,
                        screen = screen,
                        languageTag = languageTag,
                        hazeState = hazeState,
                        textureView = textureView,
                        hasLocationPermission = locationStep == LocationStep.DONE,
                        onAskLocation = onAskLocationAgain,
                        onStartNavigation = onStartNavigation,
                        onOpenPage = { pages.add(it) },
                    )
                }
            }

            val reduceMotion = LocalReduceMotion.current
            AnimatedContent(
                targetState = pages.toList(),
                transitionSpec = {
                    if (reduceMotion) {
                        fadeIn(tween(DesignMotion.ReduceMotionFadeMs)) togetherWith fadeOut(tween(DesignMotion.ReduceMotionFadeMs))
                    } else {
                        val forward = targetState.size >= initialState.size
                        val push = tween<IntOffset>(PAGE_PUSH_MS, easing = DesignMotion.EaseInOut)
                        (slideInHorizontally(push) { w -> if (forward) w / 5 else -w / 5 } + fadeIn(tween(PAGE_PUSH_MS))) togetherWith
                            (slideOutHorizontally(push) { w -> if (forward) -w / 5 else w / 5 } + fadeOut(tween(PAGE_PUSH_MS)))
                    }
                },
                label = "pages",
            ) { stack ->
                val page = stack.lastOrNull()
                if (page != null) {
                    SettingsPage(
                        page = page,
                        preferences = preferences,
                        savedPlaces = savedPlaces,
                        onChange = viewModel::updatePreferences,
                        onOpen = { pages.add(it) },
                        onPickPlace = { role ->
                            // Search opens over the map to choose the place; it is saved there.
                            if (screen != Screen.NAVIGATING) {
                                pages.clear()
                                viewModel.pickPlaceFor(role)
                            }
                        },
                        onBack = { if (pages.isNotEmpty()) pages.removeAt(pages.lastIndex) },
                    )
                }
            }
            BackHandler(enabled = pages.isNotEmpty()) { pages.removeAt(pages.lastIndex) }

            AnimatedVisibility(
                visible = locationStep != LocationStep.DONE && !locationDeferred,
                enter = fadeIn(),
                exit = fadeOut(),
            ) {
                LocationPermissionScreen(
                    step = locationStep,
                    onAllow = onAllowLocation,
                    onNotNow = onDeferLocation,
                    onOpenSettings = onOpenSettings,
                )
            }
        }
    }
}
