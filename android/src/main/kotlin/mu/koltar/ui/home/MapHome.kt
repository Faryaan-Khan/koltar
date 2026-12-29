package mu.koltar.ui.home

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.launch
import mu.koltar.MainViewModel
import mu.koltar.R
import mu.koltar.Screen
import mu.koltar.map.KoltarMap
import mu.koltar.map.RouteGeoJson
import mu.koltar.map.initialCamera
import mu.koltar.map.routePadding
import mu.koltar.route.RoutePreviewState
import mu.koltar.ui.components.ControlSizes
import mu.koltar.ui.components.MapButton
import mu.koltar.ui.route.RoutePreviewContent
import mu.koltar.ui.route.RouteTimeLabels
import mu.koltar.ui.search.PlaceRow
import mu.koltar.ui.search.SearchFieldRow
import mu.koltar.ui.search.SearchResults
import mu.koltar.ui.theme.GlassSurface
import mu.koltar.ui.theme.Koltar
import org.maplibre.compose.camera.CameraPosition
import org.maplibre.compose.camera.rememberCameraState
import org.maplibre.spatialk.geojson.BoundingBox
import org.maplibre.spatialk.geojson.Position

/**
 * Home, search and route preview share one map and one glass sheet. The sheet grows from the
 * "Where to?" field into the search list and changes into the route preview, so the driver
 * always sees the control they tapped turn into the next step.
 */
@Composable
fun MapHome(
    viewModel: MainViewModel,
    screen: Screen,
    languageTag: String,
    hasLocationPermission: Boolean,
    onAskLocation: () -> Unit,
    onStartNavigation: () -> Unit,
) {
    val colors = Koltar.colors
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val cameraState = rememberCameraState(initialCamera())
    val fix by viewModel.fix.collectAsStateWithLifecycle()
    val preview by viewModel.preview.state.collectAsStateWithLifecycle()
    val closures by viewModel.closures.collectAsStateWithLifecycle()
    val query by viewModel.search.query.collectAsStateWithLifecycle()
    val searchState by viewModel.search.state.collectAsStateWithLifecycle()
    val recents by viewModel.recentPlaces.collectAsStateWithLifecycle()
    var sheetHeightDp by remember { mutableFloatStateOf(0f) }
    var showLanguage by remember { mutableStateOf(false) }
    var locateTaps by remember { mutableIntStateOf(0) }

    BackHandler(enabled = showLanguage) { showLanguage = false }
    BackHandler(enabled = !showLanguage && screen == Screen.SEARCH) { viewModel.closeSearch() }
    BackHandler(enabled = !showLanguage && screen == Screen.PREVIEW) { viewModel.closePreview() }

    // Centre on the driver once, when the first fix arrives.
    val hasFix = fix != null
    LaunchedEffect(hasFix) {
        val f = fix ?: return@LaunchedEffect
        cameraState.animateTo(
            CameraPosition(target = Position(f.position.lng, f.position.lat), zoom = 15.0),
            duration = 600.milliseconds,
        )
    }

    // Fit the routes between the top controls and the sheet when they arrive.
    LaunchedEffect(preview) {
        val ready = preview as? RoutePreviewState.Ready ?: return@LaunchedEffect
        val bounds = RouteGeoJson.bounds(ready.routes.map { it.geometry }) ?: return@LaunchedEffect
        cameraState.animateTo(
            boundingBox = BoundingBox(bounds.west, bounds.south, bounds.east, bounds.north),
            padding = routePadding(sheetHeightDp),
            duration = 600.milliseconds,
        )
    }

    Box(Modifier.fillMaxSize()) {
        KoltarMap(
            cameraState = cameraState,
            fix = fix,
            closures = closures,
            preview = if (screen == Screen.PREVIEW) preview else RoutePreviewState.Idle,
            languageTag = languageTag,
            onSelectRoute = viewModel::selectRoute,
            modifier = Modifier.fillMaxSize(),
        )

        val ready = preview as? RoutePreviewState.Ready
        if (screen == Screen.PREVIEW && ready != null) {
            RouteTimeLabels(cameraState, ready, onSelect = viewModel::selectRoute)
        }

        MapButton(
            icon = R.drawable.ic_language,
            contentDescription = stringResource(R.string.settings_language),
            onClick = { showLanguage = true },
            modifier = Modifier
                .align(Alignment.TopEnd)
                .statusBarsPadding()
                .padding(top = 12.dp, end = ControlSizes.EdgeInset),
        )

        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxSize()
                .statusBarsPadding(),
            verticalArrangement = Arrangement.Bottom,
        ) {
            AnimatedVisibility(visible = screen != Screen.SEARCH, enter = fadeIn(), exit = fadeOut()) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(start = 12.dp, end = ControlSizes.EdgeInset, bottom = 12.dp),
                    verticalAlignment = Alignment.Bottom,
                ) {
                    Attribution(Modifier.weight(1f))
                    MapButton(
                        icon = R.drawable.ic_locate,
                        contentDescription = stringResource(R.string.map_my_location),
                        pulseKey = locateTaps,
                        onClick = {
                            locateTaps++
                            val f = fix
                            if (f == null) {
                                if (!hasLocationPermission) onAskLocation()
                            } else {
                                scope.launch {
                                    cameraState.animateTo(
                                        CameraPosition(target = Position(f.position.lng, f.position.lat), zoom = 16.0),
                                        duration = 400.milliseconds,
                                    )
                                }
                            }
                        },
                    )
                }
            }

            GlassSurface(
                shape = RoundedCornerShape(topStart = ControlSizes.SheetCorner, topEnd = ControlSizes.SheetCorner),
                modifier = Modifier
                    .fillMaxWidth()
                    .animateContentSize(spring(stiffness = 500f))
                    .then(if (screen == Screen.SEARCH) Modifier.fillMaxHeight() else Modifier)
                    .onSizeChanged { sheetHeightDp = with(density) { it.height.toDp().value } },
            ) {
                Column(
                    Modifier
                        .navigationBarsPadding()
                        .imePadding()
                        .padding(horizontal = 16.dp),
                ) {
                    DragHandle()
                    AnimatedContent(
                        targetState = screen == Screen.PREVIEW,
                        transitionSpec = { fadeIn(tween(200)) togetherWith fadeOut(tween(150)) },
                        label = "sheet",
                    ) { inPreview ->
                        if (inPreview) {
                            RoutePreviewContent(
                                state = preview,
                                onClose = viewModel::closePreview,
                                onRetry = viewModel::retryPreview,
                                onStart = onStartNavigation,
                                modifier = Modifier.padding(bottom = 16.dp),
                            )
                        } else {
                            Column {
                                SearchFieldRow(
                                    active = screen == Screen.SEARCH,
                                    query = query,
                                    onQueryChange = viewModel.search::onQueryChange,
                                    onActivate = viewModel::openSearch,
                                    onBack = viewModel::closeSearch,
                                )
                                if (screen == Screen.SEARCH) {
                                    SearchResults(
                                        state = searchState,
                                        near = fix?.position,
                                        onChoose = viewModel::choose,
                                        onRemoveRecent = viewModel::removeRecent,
                                        onRetry = viewModel.search::retry,
                                        modifier = Modifier.weight(1f),
                                    )
                                } else {
                                    // Home: at most two recent places, one tap from a route.
                                    Column(Modifier.padding(top = 8.dp, bottom = 12.dp)) {
                                        recents.take(2).forEach { place ->
                                            PlaceRow(
                                                place = place,
                                                query = "",
                                                near = fix?.position,
                                                icon = R.drawable.ic_recent,
                                                onClick = { viewModel.choose(place) },
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        if (showLanguage) LanguageSheet(onDismiss = { showLanguage = false })
    }
}

@Composable
private fun DragHandle() {
    Box(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 10.dp), contentAlignment = Alignment.Center) {
        Box(
            Modifier
                .size(width = 32.dp, height = 4.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(if (Koltar.colors.isDark) Koltar.colors.onSurfaceSecondary else Koltar.colors.divider),
        )
    }
}

/** "© OpenStreetMap contributors", always visible on the map. */
@Composable
private fun Attribution(modifier: Modifier = Modifier) {
    val colors = Koltar.colors
    Box(modifier, contentAlignment = Alignment.BottomStart) {
        Text(
            stringResource(R.string.map_attribution),
            style = Koltar.type.label.copy(fontSize = 12.sp, lineHeight = 16.sp),
            color = colors.attributionText,
            modifier = Modifier
                .clip(RoundedCornerShape(6.dp))
                .background(colors.attributionBackground)
                .padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}
