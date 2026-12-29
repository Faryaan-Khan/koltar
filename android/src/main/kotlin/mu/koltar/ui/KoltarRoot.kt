package mu.koltar.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import mu.koltar.MainViewModel
import mu.koltar.Screen
import mu.koltar.permission.LocationStep
import mu.koltar.ui.home.MapHome
import mu.koltar.ui.nav.NavigationScreen
import mu.koltar.ui.onboarding.LocationPermissionScreen
import mu.koltar.ui.theme.Koltar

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
) {
    val languageTag = currentLocale().toLanguageTag()
    LaunchedEffect(languageTag) { viewModel.setLanguage(languageTag) }

    Box(Modifier.fillMaxSize().background(Koltar.colors.background)) {
        if (screen == Screen.NAVIGATING) {
            val closures by viewModel.closures.collectAsStateWithLifecycle()
            NavigationScreen(
                core = viewModel.ferrostarCore,
                closures = closures,
                languageTag = languageTag,
                onEnd = viewModel::stopNavigation,
            )
        } else {
            MapHome(
                viewModel = viewModel,
                screen = screen,
                languageTag = languageTag,
                hasLocationPermission = locationStep == LocationStep.DONE,
                onAskLocation = onAskLocationAgain,
                onStartNavigation = onStartNavigation,
            )
        }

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
