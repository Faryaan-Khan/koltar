package mu.koltar.ui.home

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import kotlin.math.abs
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.launch
import mu.koltar.MainViewModel
import mu.koltar.R
import mu.koltar.Screen
import mu.koltar.data.PlaceRole
import mu.koltar.map.BusyProbe
import mu.koltar.model.PlaceItem
import mu.koltar.map.BusyMapWatcher
import mu.koltar.map.KoltarMap
import mu.koltar.map.MapStyle
import mu.koltar.map.RouteGeoJson
import mu.koltar.map.RouteLayerIds
import mu.koltar.map.busyProbe
import mu.koltar.map.initialCamera
import mu.koltar.map.rememberBusyProbe
import mu.koltar.map.rememberMapStyleJson
import mu.koltar.map.routePadding
import mu.koltar.route.RoutePreviewState
import mu.koltar.ui.Page
import mu.koltar.ui.components.Attribution
import mu.koltar.ui.components.MapButton
import mu.koltar.ui.components.ReportButton
import mu.koltar.ui.components.confirmHaptic
import mu.koltar.ui.components.morph
import mu.koltar.ui.components.pressScale
import mu.koltar.ui.icons.KoltarGlyph
import mu.koltar.ui.icons.KoltarIcon
import mu.koltar.ui.menu.MenuPanel
import mu.koltar.ui.report.NeedsFixNotice
import mu.koltar.ui.report.ReportSentBar
import mu.koltar.ui.report.ReportSheet
import mu.koltar.ui.route.RoutePreviewChrome
import mu.koltar.ui.route.RouteTimeLabels
import mu.koltar.ui.search.SearchSheet
import mu.koltar.ui.theme.DesignMotion
import mu.koltar.ui.theme.DesignShape
import mu.koltar.ui.theme.GlassLevel
import mu.koltar.ui.theme.GlassSurface
import mu.koltar.ui.theme.Koltar
import mu.koltar.ui.theme.LocalReduceMotion
import org.maplibre.compose.camera.CameraMoveReason
import org.maplibre.compose.camera.CameraPosition
import org.maplibre.compose.camera.rememberCameraState
import org.maplibre.spatialk.geojson.BoundingBox
import org.maplibre.spatialk.geojson.Position

/** What floats over the home map: one layer at a time, so the tapped control grows into the next. */
private enum class HomeLayer { HOME, SEARCH, MENU, REPORT, PREVIEW }

/** The map button column is centred 40 dp in from the right edge. */
private val MapButtonEnd = 40.dp - DesignShape.MapButton / 2
private val ReportEnd = 40.dp - DesignShape.ReportButton / 2

/**
 * Home, search and route preview share one map. Over it the home map shows only the floating
 * "Where are you going?" capsule with the Menu target inside it, the Home and Work shortcuts,
 * and the map buttons on the right edge (glass-map-spec.md). The capsule grows into the search
 * sheet, the Menu target into the menu panel and Report into the report sheet.
 */
@Composable
fun HomeScreen(
    viewModel: MainViewModel,
    screen: Screen,
    languageTag: String,
    hazeState: HazeState,
    textureView: Boolean,
    hasLocationPermission: Boolean,
    onAskLocation: () -> Unit,
    onStartNavigation: () -> Unit,
    onOpenPage: (Page) -> Unit,
) {
    val colors = Koltar.colors
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val view = LocalView.current
    val cameraState = rememberCameraState(initialCamera())
    val fix by viewModel.fix.collectAsStateWithLifecycle()
    val preview by viewModel.preview.state.collectAsStateWithLifecycle()
    val closures by viewModel.closures.collectAsStateWithLifecycle()
    val saved by viewModel.savedPlaces.collectAsStateWithLifecycle()
    val minutes by viewModel.shortcutMinutes.collectAsStateWithLifecycle()
    val reportBar by viewModel.reports.bar.collectAsStateWithLifecycle()
    var menuOpen by rememberSaveable { mutableStateOf(false) }
    var reportOpen by rememberSaveable { mutableStateOf(false) }
    var following by rememberSaveable { mutableStateOf(false) }
    var sheetHeightDp by remember { mutableFloatStateOf(0f) }
    var reportPulse by remember { mutableIntStateOf(0) }
    var needsFix by remember { mutableIntStateOf(0) }

    val layer = when {
        screen == Screen.SEARCH -> HomeLayer.SEARCH
        screen == Screen.PREVIEW -> HomeLayer.PREVIEW
        reportOpen -> HomeLayer.REPORT
        menuOpen -> HomeLayer.MENU
        else -> HomeLayer.HOME
    }

    BackHandler(enabled = layer == HomeLayer.MENU) { menuOpen = false }
    BackHandler(enabled = layer == HomeLayer.REPORT) { reportOpen = false }
    BackHandler(enabled = layer == HomeLayer.SEARCH) { viewModel.closeSearch() }
    BackHandler(enabled = layer == HomeLayer.PREVIEW) { viewModel.closePreview() }

    // Centre on the driver once, when the first fix arrives.
    val hasFix = fix != null
    LaunchedEffect(hasFix) {
        val f = fix ?: return@LaunchedEffect
        cameraState.animateTo(CameraPosition(target = Position(f.position.lng, f.position.lat), zoom = 15.0), duration = 600.milliseconds)
    }
    // Follow mode keeps the driver in view until the map is moved by hand.
    LaunchedEffect(following, fix) {
        val f = fix
        if (following && f != null) {
            cameraState.animateTo(cameraState.position.copy(target = Position(f.position.lng, f.position.lat)), duration = 400.milliseconds)
        }
    }
    LaunchedEffect(cameraState) {
        snapshotFlow { cameraState.moveReason }.collect { if (it == CameraMoveReason.GESTURE) following = false }
    }
    // Fit the routes between the top bar and the sheet when they arrive.
    LaunchedEffect(preview) {
        val ready = preview as? RoutePreviewState.Ready ?: return@LaunchedEffect
        val bounds = RouteGeoJson.bounds(ready.routes.map { it.geometry }) ?: return@LaunchedEffect
        cameraState.animateTo(
            boundingBox = BoundingBox(bounds.west, bounds.south, bounds.east, bounds.north),
            padding = routePadding(sheetHeightDp),
            duration = 600.milliseconds,
        )
    }

    val styleJson = rememberMapStyleJson(colors.isDark, languageTag)
    val busyLayers = remember(styleJson) { MapStyle.labelLayerIds(styleJson) + RouteLayerIds }
    val layersProbe = rememberBusyProbe()
    val locateProbe = rememberBusyProbe()
    val capsuleProbe = rememberBusyProbe()
    val shortcutsProbe = rememberBusyProbe()
    val probes = remember { listOf(layersProbe, locateProbe, capsuleProbe, shortcutsProbe) }
    BusyMapWatcher(cameraState, busyLayers, probes)

    Box(Modifier.fillMaxSize()) {
        KoltarMap(
            cameraState = cameraState,
            fix = fix,
            closures = closures,
            preview = if (screen == Screen.PREVIEW) preview else RoutePreviewState.Idle,
            languageTag = languageTag,
            textureView = textureView,
            onSelectRoute = viewModel::selectRoute,
            modifier = Modifier.fillMaxSize().hazeSource(hazeState),
        )

        val ready = preview as? RoutePreviewState.Ready
        if (screen == Screen.PREVIEW && ready != null) {
            RouteTimeLabels(cameraState, ready, onSelect = viewModel::selectRoute)
        }

        val reduceMotion = LocalReduceMotion.current
        SharedTransitionLayout(Modifier.fillMaxSize()) {
            AnimatedContent(
                targetState = layer,
                transitionSpec = {
                    val ms = if (reduceMotion) DesignMotion.ReduceMotionFadeMs else DesignMotion.FocusShiftMs
                    fadeIn(tween(ms)) togetherWith fadeOut(tween(ms))
                },
                contentAlignment = Alignment.BottomCenter,
                label = "homeLayer",
                modifier = Modifier.fillMaxSize(),
            ) { current ->
                val visibility: AnimatedVisibilityScope = this
                when (current) {
                    HomeLayer.HOME -> HomeControls(
                        visibility = visibility,
                        saved = saved,
                        minutes = minutes,
                        following = following,
                        layersProbe = layersProbe,
                        locateProbe = locateProbe,
                        capsuleProbe = capsuleProbe,
                        shortcutsProbe = shortcutsProbe,
                        reportPulse = reportPulse,
                        onLayers = { onOpenPage(Page.MAP_DISPLAY) },
                        onLocate = {
                            val f = fix
                            when {
                                f == null -> if (!hasLocationPermission) onAskLocation()
                                // A second tap on a centred map follows the driver.
                                !following && cameraState.moveReason != CameraMoveReason.GESTURE && isCentredOn(cameraState.position, f.position.lat, f.position.lng) -> following = true
                                else -> scope.launch {
                                    following = false
                                    cameraState.animateTo(CameraPosition(target = Position(f.position.lng, f.position.lat), zoom = 16.0), duration = 400.milliseconds)
                                }
                            }
                        },
                        onReport = { reportOpen = true },
                        onSearch = viewModel::openSearch,
                        onMenu = { menuOpen = true },
                        onShortcut = { role ->
                            val place = saved[role]
                            if (place == null) viewModel.pickPlaceFor(role) else viewModel.choose(place)
                        },
                    )

                    HomeLayer.SEARCH -> SearchSheet(
                        viewModel = viewModel,
                        visibility = visibility,
                        near = fix?.position,
                        modifier = Modifier.fillMaxSize(),
                    )

                    HomeLayer.MENU -> MenuPanel(
                        visibility = visibility,
                        onClose = { menuOpen = false },
                        onOpen = { page ->
                            menuOpen = false
                            onOpenPage(page)
                        },
                    )

                    HomeLayer.REPORT -> ReportSheet(
                        visibility = visibility,
                        onClose = { reportOpen = false },
                        onReport = { kind ->
                            reportOpen = false
                            val sent = viewModel.report(kind, road = null)
                            if (sent) {
                                reportPulse++
                                view.confirmHaptic()
                            } else {
                                needsFix++
                            }
                        },
                    )

                    HomeLayer.PREVIEW -> RoutePreviewChrome(
                        state = preview,
                        onBack = viewModel::closePreview,
                        onRetry = viewModel::retryPreview,
                        onSelect = viewModel::selectRoute,
                        onLayers = { onOpenPage(Page.MAP_DISPLAY) },
                        onStart = onStartNavigation,
                        onSheetHeight = { sheetHeightDp = with(density) { it.toDp().value } },
                    )
                }
            }
        }

        NeedsFixNotice(needsFix, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 8.dp))
        ReportSentBar(
            bar = reportBar,
            onUndo = viewModel.reports::undo,
            onRefine = viewModel.reports::refine,
            onRetry = viewModel.reports::retry,
            modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 8.dp),
        )
    }
}

private fun isCentredOn(camera: CameraPosition, lat: Double, lng: Double): Boolean {
    val dLat = abs(camera.target.latitude - lat)
    val dLng = abs(camera.target.longitude - lng)
    return dLat < 0.0003 && dLng < 0.0003
}

@Composable
private fun SharedTransitionScope.HomeControls(
    visibility: AnimatedVisibilityScope,
    saved: Map<PlaceRole, PlaceItem?>,
    minutes: Map<PlaceRole, Int>,
    following: Boolean,
    layersProbe: BusyProbe,
    locateProbe: BusyProbe,
    capsuleProbe: BusyProbe,
    shortcutsProbe: BusyProbe,
    reportPulse: Int,
    onLayers: () -> Unit,
    onLocate: () -> Unit,
    onReport: () -> Unit,
    onSearch: () -> Unit,
    onMenu: () -> Unit,
    onShortcut: (PlaceRole) -> Unit,
) {
    Box(Modifier.fillMaxSize()) {
        MapButton(
            icon = KoltarIcon.Layers,
            contentDescription = stringResource(R.string.ui_cd_map_layers),
            onClick = onLayers,
            raised = layersProbe.raised,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .statusBarsPadding()
                .padding(top = 12.dp, end = MapButtonEnd)
                .busyProbe(layersProbe),
        )

        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(bottom = DesignShape.EdgeInset),
        ) {
            Row(Modifier.fillMaxWidth().padding(start = 12.dp), verticalAlignment = Alignment.Bottom) {
                Attribution(stringResource(R.string.map_attribution), Modifier.weight(1f).padding(bottom = 4.dp))
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    MapButton(
                        icon = if (following) KoltarIcon.DriveHere else KoltarIcon.Locate,
                        contentDescription = stringResource(R.string.ui_cd_locate),
                        onClick = onLocate,
                        raised = locateProbe.raised,
                        modifier = Modifier.busyProbe(locateProbe),
                    )
                    ReportButton(
                        contentDescription = stringResource(R.string.report_button),
                        onClick = onReport,
                        pulse = reportPulse,
                        modifier = morph("report", visibility, CircleShape),
                    )
                }
                Spacer(Modifier.width(ReportEnd))
            }
            Spacer(Modifier.height(12.dp))
            Row(
                Modifier.fillMaxWidth().padding(horizontal = DesignShape.EdgeInset).busyProbe(shortcutsProbe),
                horizontalArrangement = Arrangement.spacedBy(DesignShape.EdgeInset),
            ) {
                for (role in PlaceRole.entries) {
                    ShortcutCapsule(
                        role = role,
                        isSet = saved[role] != null,
                        minutes = minutes[role],
                        raised = shortcutsProbe.raised,
                        onClick = { onShortcut(role) },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            Spacer(Modifier.height(DesignShape.EdgeInset))
            SearchCapsule(
                visibility = visibility,
                raised = capsuleProbe.raised,
                onSearch = onSearch,
                onMenu = onMenu,
                modifier = Modifier.padding(horizontal = DesignShape.EdgeInset).busyProbe(capsuleProbe),
            )
        }
    }
}

/**
 * The floating "Where are you going?" capsule: 56 tall, regular glass, with the 48 dp Menu
 * target inside its right end behind a hairline divider. The capsule grows into the search
 * sheet and the Menu target into the menu panel.
 */
@Composable
private fun SharedTransitionScope.SearchCapsule(
    visibility: AnimatedVisibilityScope,
    raised: Boolean,
    onSearch: () -> Unit,
    onMenu: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = Koltar.colors
    val shape = RoundedCornerShape(percent = 50)
    val searchInteraction = remember { MutableInteractionSource() }
    val pressed by searchInteraction.collectIsPressedAsState()
    GlassSurface(
        level = GlassLevel.Regular,
        shape = shape,
        raised = raised,
        pressed = pressed,
        modifier = modifier
            .then(morph("search", visibility, shape))
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .pressScale(searchInteraction, pressedScale = 0.98f),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier
                    .weight(1f)
                    .heightIn(min = 56.dp)
                    .clickable(searchInteraction, ripple(), role = Role.Button, onClick = onSearch)
                    .padding(start = 16.dp, end = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                KoltarGlyph(KoltarIcon.Search, contentDescription = null, tint = colors.ink)
                Text(stringResource(R.string.ui_where_to), style = Koltar.type.headline, color = colors.ink, modifier = Modifier.padding(vertical = 14.dp))
            }
            Box(
                Modifier
                    .width(1.dp)
                    .height(28.dp)
                    .clip(RoundedCornerShape(1.dp))
                    .background(colors.outline.copy(alpha = 0.35f)),
            )
            val menuLabel = stringResource(R.string.ui_cd_open_menu)
            Box(
                Modifier
                    .then(morph("menu", visibility, RoundedCornerShape(24.dp)))
                    .size(56.dp)
                    .clickable(role = Role.Button, onClick = onMenu)
                    .semantics { contentDescription = menuLabel },
                contentAlignment = Alignment.Center,
            ) {
                KoltarGlyph(KoltarIcon.Menu, contentDescription = null, tint = colors.ink)
            }
        }
    }
}

/**
 * A Home or Work shortcut: 48 tall, regular glass, name in headline and the drive time in
 * secondary; a plus glyph in place of the time when the place is not set. When the text is
 * large, the glyph goes first, then the time, which stays in the spoken label.
 */
@Composable
private fun ShortcutCapsule(
    role: PlaceRole,
    isSet: Boolean,
    minutes: Int?,
    raised: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = Koltar.colors
    val type = Koltar.type
    val name = stringResource(if (role == PlaceRole.HOME) R.string.search_home else R.string.search_work)
    val time = minutes?.let { stringResource(R.string.ui_shortcut_minutes, it.toString()) }
    val label = when {
        !isSet -> stringResource(if (role == PlaceRole.HOME) R.string.ui_cd_set_home else R.string.ui_cd_set_work)
        time != null -> "$name, $time"
        else -> name
    }
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    GlassSurface(
        level = GlassLevel.Regular,
        shape = RoundedCornerShape(percent = 50),
        raised = raised,
        pressed = pressed,
        modifier = modifier
            .heightIn(min = DesignShape.TargetMin)
            .pressScale(interaction)
            .clickable(interaction, ripple(), role = Role.Button, onClick = onClick)
            .semantics(mergeDescendants = true) { contentDescription = label },
    ) {
        DropToFit(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            glyph = { KoltarGlyph(if (role == PlaceRole.HOME) KoltarIcon.Home else KoltarIcon.Work, null, colors.ink, size = 20.dp) },
            name = { Text(name, style = type.headline, color = colors.ink) },
            trailing = {
                if (!isSet) {
                    KoltarGlyph(KoltarIcon.Plus, null, colors.ink2, size = 20.dp)
                } else if (time != null) {
                    Text(time, style = type.secondary, color = colors.ink2)
                }
            },
        )
    }
}

/**
 * Glyph, name and trailing item in a row. When they do not fit on one line, the glyph is
 * dropped first and then the trailing item; the name always shows and wraps if it must.
 */
@Composable
private fun DropToFit(
    glyph: @Composable () -> Unit,
    name: @Composable () -> Unit,
    trailing: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    Layout(contents = listOf(glyph, name, trailing), modifier = modifier) { (glyphs, names, trailings), constraints ->
        val gap = 8.dp.roundToPx()
        val loose = Constraints(maxWidth = Constraints.Infinity, maxHeight = constraints.maxHeight)
        val g = glyphs.firstOrNull()
        val t = trailings.firstOrNull()
        val gw = g?.maxIntrinsicWidth(constraints.maxHeight) ?: 0
        val nw = names.first().maxIntrinsicWidth(constraints.maxHeight)
        val tw = t?.maxIntrinsicWidth(constraints.maxHeight) ?: 0
        val max = constraints.maxWidth
        val showGlyph = g != null && gw + gap + nw + (if (t != null) gap + tw else 0) <= max
        val showTrailing = t != null && nw + gap + tw + (if (showGlyph) gw + gap else 0) <= max
        val gp = if (showGlyph) g!!.measure(loose) else null
        val tp = if (showTrailing) t!!.measure(loose) else null
        val used = (gp?.let { it.width + gap } ?: 0) + (tp?.let { it.width + gap } ?: 0)
        val np = names.first().measure(Constraints(maxWidth = (max - used).coerceAtLeast(0)))
        val height = maxOf(gp?.height ?: 0, np.height, tp?.height ?: 0).coerceAtLeast(constraints.minHeight)
        val width = if (constraints.hasBoundedWidth) max else used + np.width
        layout(width, height) {
            var x = 0
            gp?.let { it.place(x, (height - it.height) / 2); x += it.width + gap }
            np.place(x, (height - np.height) / 2)
            tp?.let { it.place(width - it.width, (height - it.height) / 2) }
        }
    }
}
