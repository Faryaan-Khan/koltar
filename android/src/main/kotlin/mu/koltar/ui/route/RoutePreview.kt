package mu.koltar.ui.route

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.time.Instant
import kotlinx.coroutines.delay
import mu.koltar.R
import mu.koltar.map.RouteGeoJson
import mu.koltar.model.RouteChoice
import mu.koltar.route.RoutePreviewState
import mu.koltar.ui.arrivalClock
import mu.koltar.ui.components.ButtonKind
import mu.koltar.ui.components.CapsuleButton
import mu.koltar.ui.components.MapButton
import mu.koltar.ui.components.SheetHandle
import mu.koltar.ui.components.sheetDrag
import mu.koltar.ui.components.sheetMask
import mu.koltar.ui.durationText
import mu.koltar.ui.icons.KoltarGlyph
import mu.koltar.ui.icons.KoltarIcon
import mu.koltar.ui.menu.concentricBottomRadius
import mu.koltar.ui.routeErrorText
import mu.koltar.ui.routeSummary
import mu.koltar.ui.theme.DesignColors
import mu.koltar.ui.theme.DesignMotion
import mu.koltar.ui.theme.DesignShape
import mu.koltar.ui.theme.GlassLevel
import mu.koltar.ui.theme.GlassSurface
import mu.koltar.ui.theme.Koltar
import mu.koltar.ui.theme.LocalReduceMotion
import mu.koltar.ui.viaDistance
import org.maplibre.compose.camera.CameraState
import org.maplibre.spatialk.geojson.Position

/** The route preview spends at most this long before it says it is still looking. */
private const val SLOW_ROUTE_MS = 3_000L

/**
 * Route preview over the map (glass-driving and glass-map specs): a regular glass top bar with
 * From and To, Layers and the list button on the right edge, and a resting sheet with the
 * arrival time, the summary and Start. The list button opens the thick route list.
 */
@Composable
fun RoutePreviewChrome(
    state: RoutePreviewState,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onSelect: (Int) -> Unit,
    onLayers: () -> Unit,
    onStart: () -> Unit,
    onSheetHeight: (Int) -> Unit,
) {
    var listOpen by rememberSaveable { mutableStateOf(false) }
    val ready = state as? RoutePreviewState.Ready
    val destinationName = destinationOf(state)?.name.orEmpty()
    Box(Modifier.fillMaxSize()) {
        TopBar(
            destination = destinationName,
            onBack = onBack,
            modifier = Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(DesignShape.EdgeInset),
        )
        Column(
            Modifier
                .align(Alignment.TopEnd)
                .statusBarsPadding()
                .padding(top = 104.dp, end = 40.dp - DesignShape.MapButton / 2),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            MapButton(KoltarIcon.Layers, stringResource(R.string.ui_cd_map_layers), onClick = onLayers, raised = true)
            if (ready != null && ready.routes.size > 1) {
                MapButton(KoltarIcon.ListView, stringResource(R.string.ui_cd_route_list), onClick = { listOpen = true }, raised = true)
            }
        }
        AnimatedContent(
            targetState = listOpen && ready != null,
            transitionSpec = { fadeIn(tween(DesignMotion.FocusShiftMs)) togetherWith fadeOut(tween(DesignMotion.FocusShiftMs)) },
            contentAlignment = Alignment.BottomCenter,
            modifier = Modifier.fillMaxSize(),
            label = "routeSheet",
        ) { showList ->
            if (showList && ready != null) {
                RouteListSheet(ready, onSelect = onSelect, onMap = { listOpen = false }, onStart = onStart, visibility = this)
            } else {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
                    RestingSheet(
                        state = state,
                        onRetry = onRetry,
                        onStart = onStart,
                        modifier = Modifier.onSizeChanged { onSheetHeight(it.height) },
                        visibility = this@AnimatedContent,
                        onDismiss = onBack,
                    )
                }
            }
        }
    }
}

private fun destinationOf(state: RoutePreviewState) = when (state) {
    is RoutePreviewState.Loading -> state.destination
    is RoutePreviewState.Ready -> state.destination
    is RoutePreviewState.NeedsLocation -> state.destination
    is RoutePreviewState.NoRoadLink -> state.destination
    is RoutePreviewState.NotFound -> state.destination
    is RoutePreviewState.Refused -> state.destination
    is RoutePreviewState.Failed -> state.destination
    RoutePreviewState.Idle -> null
}

/** Regular glass bar: Back, then From (your location) and To with the origin and destination dots. */
@Composable
private fun TopBar(destination: String, onBack: () -> Unit, modifier: Modifier = Modifier) {
    val colors = Koltar.colors
    val type = Koltar.type
    GlassSurface(
        level = GlassLevel.Regular,
        shape = RoundedCornerShape(DesignShape.RadiusFloatingPanel),
        raised = true,
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(Modifier.padding(end = 16.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(DesignShape.TargetMin).clip(CircleShape).clickable(role = Role.Button, onClick = onBack),
                contentAlignment = Alignment.Center,
            ) {
                KoltarGlyph(KoltarIcon.Back, stringResource(R.string.common_back), colors.ink)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                FromToLine(label = stringResource(R.string.ui_route_from), value = stringResource(R.string.map_my_location), destination = false)
                FromToLine(label = stringResource(R.string.ui_route_to), value = destination, destination = true)
            }
        }
    }
}

@Composable
private fun FromToLine(label: String, value: String, destination: Boolean) {
    val colors = Koltar.colors
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(
            Modifier
                .size(12.dp)
                .clip(CircleShape)
                .background(if (destination) DesignColors.Koltar900 else Color.White)
                .border(if (destination) 0.dp else 3.dp, DesignColors.Koltar900, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            if (destination) Box(Modifier.size(4.dp).clip(CircleShape).background(DesignColors.PaintYellow))
        }
        Text(label, style = Koltar.type.secondary, color = colors.ink2, modifier = Modifier.width(32.dp))
        Text(value, style = Koltar.type.headline, color = colors.ink)
    }
}

/**
 * The resting sheet: regular glass 8 from the sides and bottom, 28 top corners, bottom corners
 * concentric with the screen. Two actions at most; Start is the only one in this version.
 */
@Composable
private fun RestingSheet(
    state: RoutePreviewState,
    onRetry: () -> Unit,
    onStart: () -> Unit,
    visibility: AnimatedVisibilityScope,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = Koltar.colors
    val type = Koltar.type
    val bottom = concentricBottomRadius()
    val shape = RoundedCornerShape(DesignShape.RadiusSheetTop, DesignShape.RadiusSheetTop, bottom, bottom)
    GlassSurface(
        level = GlassLevel.Regular,
        shape = shape,
        modifier = modifier
            .navigationBarsPadding()
            .padding(DesignShape.EdgeInset)
            .fillMaxWidth()
            .sheetDrag(onDismiss = onDismiss),
    ) {
        Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp)) {
            SheetHandle(Modifier.align(Alignment.CenterHorizontally))
            val status = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
            when (state) {
                RoutePreviewState.Idle -> Unit
                is RoutePreviewState.Loading -> LoadingStrip(status)
                is RoutePreviewState.NeedsLocation ->
                    Text(stringResource(R.string.map_waiting_for_location), style = type.body, color = colors.ink2, modifier = status)
                is RoutePreviewState.NoRoadLink ->
                    Text(stringResource(R.string.route_no_road_link), style = type.headline, color = colors.ink, modifier = status)
                is RoutePreviewState.NotFound ->
                    Text(stringResource(R.string.route_not_found), style = type.headline, color = colors.ink, modifier = status)
                is RoutePreviewState.Refused ->
                    Text(stringResource(routeErrorText(state.messageKey)), style = type.headline, color = colors.ink, modifier = status)
                is RoutePreviewState.Failed -> Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(stringResource(R.string.route_failed), style = type.body, color = colors.ink, modifier = status)
                    CapsuleButton(stringResource(R.string.common_retry), onClick = onRetry, kind = ButtonKind.Tinted, modifier = Modifier.fillMaxWidth())
                }
                is RoutePreviewState.Ready -> Column(
                    Modifier.then(with(visibility) { Modifier.sheetMask() }),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    ReadySummary(state)
                    CapsuleButton(
                        text = stringResource(R.string.route_start),
                        onClick = onStart,
                        kind = ButtonKind.Primary,
                        minHeight = DesignShape.TargetDriving,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}

@Composable
private fun ReadySummary(state: RoutePreviewState.Ready) {
    val colors = Koltar.colors
    val type = Koltar.type
    val route = state.selectedRoute
    // One clock reading per route set, so the arrival time does not tick while the sheet is open.
    val now = remember(state.routes) { Instant.now() }
    Column(Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }) {
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(arrivalClock(route.durationSeconds, now), style = type.etaFigure, color = colors.ink)
            Text(stringResource(R.string.ui_arrival_label), style = type.secondary, color = colors.ink, modifier = Modifier.padding(bottom = 4.dp))
        }
        Text(routeSummary(route.durationSeconds, route.distanceMetres, route.mainRoad), style = type.body, color = colors.ink)
    }
}

/**
 * The loading strip: a short koltar-900 tarmac bar whose dashed paint-yellow centre line slides
 * along while the route is found. After 3 s a line says it is still looking. Under Reduce Motion
 * the strip is still and the line shows from the start.
 */
@Composable
fun LoadingStrip(modifier: Modifier = Modifier) {
    val colors = Koltar.colors
    val reduceMotion = LocalReduceMotion.current
    var slow by remember { mutableStateOf(reduceMotion) }
    LaunchedEffect(Unit) {
        delay(SLOW_ROUTE_MS)
        slow = true
    }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        val shift = if (reduceMotion) {
            0f
        } else {
            val transition = rememberInfiniteTransition(label = "tarmac")
            val value by transition.animateFloat(
                initialValue = 0f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(tween(700, easing = LinearEasing), RepeatMode.Restart),
                label = "dashShift",
            )
            value
        }
        Canvas(Modifier.fillMaxWidth().height(12.dp)) {
            val radius = CornerRadius(size.height / 2, size.height / 2)
            drawRoundRect(color = DesignColors.Koltar900, cornerRadius = radius)
            val dash = 7.dp.toPx()
            val lineHeight = 2.5.dp.toPx()
            val y = (size.height - lineHeight) / 2
            val period = dash * 2
            clipRect(left = size.height / 2, right = size.width - size.height / 2) {
                var x = -period + shift * period
                while (x < size.width) {
                    drawRect(DesignColors.PaintYellow, topLeft = Offset(x, y), size = Size(dash, lineHeight))
                    x += period
                }
            }
        }
        AnimatedVisibility(visible = slow, enter = fadeIn(tween(DesignMotion.FocusShiftMs))) {
            Text(stringResource(R.string.ui_route_loading_slow), style = Koltar.type.secondary, color = colors.ink2)
        }
    }
}

/**
 * The route list: thick glass at the large detent, a title with the Map capsule, one row per
 * route (at least 96 tall, hairline dividers, no cards), and Start pinned at the bottom.
 */
@Composable
private fun RouteListSheet(
    state: RoutePreviewState.Ready,
    onSelect: (Int) -> Unit,
    onMap: () -> Unit,
    onStart: () -> Unit,
    visibility: AnimatedVisibilityScope,
) {
    val colors = Koltar.colors
    val type = Koltar.type
    val now = remember(state.routes) { Instant.now() }
    val shape = RoundedCornerShape(topStart = DesignShape.RadiusSheetTop, topEnd = DesignShape.RadiusSheetTop)
    val fastest = state.routes.minByOrNull { it.durationSeconds }?.index
    GlassSurface(
        level = GlassLevel.Thick,
        shape = shape,
        modifier = Modifier.fillMaxWidth().statusBarsPadding().padding(top = 96.dp).fillMaxSize().sheetDrag(onDismiss = onMap),
    ) {
        Column(Modifier.fillMaxSize().navigationBarsPadding().padding(horizontal = 16.dp)) {
            SheetHandle(Modifier.align(Alignment.CenterHorizontally))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.ui_routes_to, state.destination.name),
                    style = type.sheetTitle,
                    color = colors.ink,
                    modifier = Modifier.weight(1f).semantics { heading() },
                )
                CapsuleButton(stringResource(R.string.ui_route_map), onClick = onMap, kind = ButtonKind.Tinted, minHeight = DesignShape.TargetMin, icon = KoltarIcon.MapView)
            }
            LazyColumn(Modifier.weight(1f).selectableGroup().then(with(visibility) { Modifier.sheetMask() })) {
                items(state.routes, key = { it.index }) { route ->
                    RouteRow(route, selected = route.index == state.selected, fastest = route.index == fastest, now = now, onSelect = { onSelect(route.index) })
                    Box(Modifier.fillMaxWidth().height(1.dp).background(colors.outline.copy(alpha = 0.35f)))
                }
            }
            CapsuleButton(
                text = stringResource(R.string.route_start),
                onClick = onStart,
                kind = ButtonKind.Primary,
                minHeight = DesignShape.TargetDriving,
                modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
            )
        }
    }
}

@Composable
private fun RouteRow(route: RouteChoice, selected: Boolean, fastest: Boolean, now: Instant, onSelect: () -> Unit) {
    val colors = Koltar.colors
    val type = Koltar.type
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 96.dp)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onSelect)
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(28.dp)
                .clip(CircleShape)
                .then(if (selected) Modifier.background(DesignColors.Koltar900) else Modifier.border(2.dp, DesignColors.Koltar300, CircleShape)),
            contentAlignment = Alignment.Center,
        ) {
            if (selected) KoltarGlyph(KoltarIcon.Check, contentDescription = null, tint = Color.White, size = 18.dp)
        }
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(durationText(route.durationSeconds), style = type.sheetTitle.copy(fontFeatureSettings = "tnum"), color = colors.ink)
                if (fastest) Text(stringResource(R.string.ui_route_fastest), style = type.secondary.copy(fontWeight = type.headline.fontWeight), color = colors.ink, modifier = Modifier.padding(bottom = 3.dp))
            }
            Text(
                stringResource(R.string.ui_list_and, stringResource(R.string.ui_route_arrive_at, arrivalClock(route.durationSeconds, now)), viaDistance(route.mainRoad, route.distanceMetres)),
                style = type.secondary,
                color = colors.ink2,
            )
        }
    }
}

/**
 * Time labels pinned on the map, one per route: the chosen one filled koltar-900 with white
 * text, the others white with koltar-900 text and a 1.5 dp koltar-300 outline. Tapping a label
 * chooses that route.
 */
@Composable
fun RouteTimeLabels(
    cameraState: CameraState,
    state: RoutePreviewState.Ready,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    // Reading the camera position makes the labels follow pans and zooms.
    @Suppress("UNUSED_VARIABLE")
    val position = cameraState.position
    val projection = cameraState.projection ?: return
    val selected = state.selectedRoute
    Box(modifier.fillMaxSize()) {
        state.routes.sortedBy { it.index == state.selected }.forEach { route ->
            val anchor = RouteGeoJson.labelAnchor(route, selected) ?: return@forEach
            val offset = projection.screenLocationFromPosition(Position(longitude = anchor.lng, latitude = anchor.lat))
            val isSelected = route.index == state.selected
            val shape = RoundedCornerShape(12.dp)
            Box(
                Modifier
                    .layout { measurable, constraints ->
                        val placeable = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))
                        layout(placeable.width, placeable.height) {
                            placeable.place(
                                x = offset.x.roundToPx() - placeable.width / 2,
                                y = offset.y.roundToPx() - placeable.height - 8.dp.roundToPx(),
                            )
                        }
                    }
                    .heightIn(min = DesignShape.TargetMin)
                    .clip(shape)
                    .clickable(role = Role.Button) { onSelect(route.index) },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier
                        .clip(shape)
                        .background(if (isSelected) DesignColors.Koltar900 else Color.White)
                        .then(if (isSelected) Modifier else Modifier.border(1.5.dp, DesignColors.Koltar300, shape))
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                ) {
                    Text(
                        durationText(route.durationSeconds),
                        style = Koltar.type.secondary.copy(fontWeight = FontWeight.Bold),
                        color = if (isSelected) Color.White else DesignColors.Koltar900,
                    )
                }
            }
        }
    }
}
