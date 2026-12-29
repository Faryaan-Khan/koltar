package mu.koltar.ui.route

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.layout.layout
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.Instant
import mu.koltar.R
import mu.koltar.map.RouteGeoJson
import mu.koltar.route.RoutePreviewState
import mu.koltar.ui.arrivalText
import mu.koltar.ui.components.ControlSizes
import mu.koltar.ui.components.PrimaryButton
import mu.koltar.ui.components.SecondaryButton
import mu.koltar.ui.distanceText
import mu.koltar.ui.durationText
import mu.koltar.ui.routeErrorText
import mu.koltar.ui.theme.Koltar
import mu.koltar.ui.theme.KoltarTokens
import org.maplibre.compose.camera.CameraState
import org.maplibre.spatialk.geojson.Position

/** The route preview sheet: destination, arrival, time and distance, and Start. */
@Composable
fun RoutePreviewContent(
    state: RoutePreviewState,
    onClose: () -> Unit,
    onRetry: () -> Unit,
    onStart: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = Koltar.colors
    val type = Koltar.type
    val destination = when (state) {
        is RoutePreviewState.Loading -> state.destination
        is RoutePreviewState.Ready -> state.destination
        is RoutePreviewState.NeedsLocation -> state.destination
        is RoutePreviewState.NoRoadLink -> state.destination
        is RoutePreviewState.NotFound -> state.destination
        is RoutePreviewState.Refused -> state.destination
        is RoutePreviewState.Failed -> state.destination
        RoutePreviewState.Idle -> null
    }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f).padding(top = 10.dp)) {
                if (destination != null) {
                    Text(destination.name, style = type.sheetTitle, color = colors.onSurface)
                    if (destination.detail.isNotBlank()) {
                        Text(destination.detail, style = type.body, color = colors.onSurfaceSecondary)
                    }
                }
            }
            Box(
                Modifier.size(48.dp).clip(RoundedCornerShape(24.dp)).clickable(role = Role.Button, onClick = onClose),
                contentAlignment = Alignment.Center,
            ) {
                Icon(painterResource(R.drawable.ic_close), stringResource(R.string.common_close), tint = colors.onSurface, modifier = Modifier.size(24.dp))
            }
        }

        val status = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
        when (state) {
            RoutePreviewState.Idle -> Unit
            is RoutePreviewState.Loading -> {
                Text(stringResource(R.string.route_calculating), style = type.body, color = colors.onSurfaceSecondary, modifier = status)
                TarmacProgress(Modifier.fillMaxWidth().height(8.dp))
            }
            is RoutePreviewState.NeedsLocation ->
                Text(stringResource(R.string.map_waiting_for_location), style = type.body, color = colors.onSurfaceSecondary, modifier = status)
            is RoutePreviewState.NoRoadLink ->
                Text(stringResource(R.string.route_no_road_link), style = type.bodyStrong, color = colors.onSurface, modifier = status)
            is RoutePreviewState.NotFound ->
                Text(stringResource(R.string.route_not_found), style = type.bodyStrong, color = colors.onSurface, modifier = status)
            is RoutePreviewState.Refused ->
                Text(stringResource(routeErrorText(state.messageKey)), style = type.bodyStrong, color = colors.onSurface, modifier = status)
            is RoutePreviewState.Failed -> {
                Text(stringResource(R.string.route_failed), style = type.body, color = colors.onSurface, modifier = status)
                SecondaryButton(stringResource(R.string.common_retry), onClick = onRetry, modifier = Modifier.fillMaxWidth())
            }
            is RoutePreviewState.Ready -> ReadyDetails(state, onStart)
        }
    }
}

@Composable
private fun ReadyDetails(state: RoutePreviewState.Ready, onStart: () -> Unit) {
    val colors = Koltar.colors
    val type = Koltar.type
    val route = state.selectedRoute
    // One clock reading per route set, so the arrival time does not tick while the sheet is open.
    val now = remember(state.routes) { Instant.now() }

    Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
        Text(arrivalText(route.durationSeconds, now), style = type.arrivalTime, color = colors.onSurface)
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(durationText(route.durationSeconds), style = type.bodyStrong, color = colors.onSurface)
            Text(distanceText(route.distanceMetres), style = type.bodyStrong, color = colors.onSurface)
        }
        val label = if (route.index == 0) R.string.route_fastest else R.string.route_alternative
        Text(stringResource(label), style = type.body, color = colors.onSurfaceSecondary)
        route.mainRoad?.let { road ->
            Text(stringResource(R.string.route_via, road), style = type.body, color = colors.onSurfaceSecondary)
        }
    }
    // Staged focus: the facts land first, then the one action.
    val shown = remember { MutableTransitionState(false) }.apply { targetState = true }
    AnimatedVisibility(
        visibleState = shown,
        enter = fadeIn(tween(220, delayMillis = 120)) + slideInVertically(tween(220, delayMillis = 120)) { it / 3 },
    ) {
        PrimaryButton(
            text = stringResource(R.string.route_start),
            onClick = onStart,
            minHeight = ControlSizes.DrivingButton,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/** Loading bar drawn as a short stretch of tarmac whose yellow centre dashes run forward. */
@Composable
fun TarmacProgress(modifier: Modifier = Modifier) {
    val colors = Koltar.colors
    val transition = rememberInfiniteTransition(label = "tarmac")
    val shift by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(700, easing = LinearEasing), RepeatMode.Restart),
        label = "dashShift",
    )
    Canvas(modifier) {
        val radius = CornerRadius(size.height / 2, size.height / 2)
        drawRoundRect(color = colors.routeStrip, cornerRadius = radius)
        val dash = 7.dp.toPx()
        val lineHeight = 2.5.dp.toPx()
        val y = (size.height - lineHeight) / 2
        val period = dash * 2
        clipRect(left = size.height / 2, right = size.width - size.height / 2) {
            var x = -period + shift * period
            while (x < size.width) {
                drawRect(colors.routeCentreLine, topLeft = Offset(x, y), size = Size(dash, lineHeight))
                x += period
            }
        }
    }
}

/**
 * Time labels pinned on the map, one per route: the chosen one filled koltar-900 with white
 * text, the others white with a grey outline. Tapping a label chooses that route.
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
                    .heightIn(min = 48.dp)
                    .clip(shape)
                    .clickable(role = Role.Button) { onSelect(route.index) },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier
                        .clip(shape)
                        .background(if (isSelected) KoltarTokens.Koltar900 else Color.White)
                        .then(if (isSelected) Modifier else Modifier.border(1.5.dp, KoltarTokens.Koltar300, shape))
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                ) {
                    Text(
                        durationText(route.durationSeconds),
                        style = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.Bold, fontFeatureSettings = "tnum"),
                        color = if (isSelected) Color.White else KoltarTokens.Koltar500,
                    )
                }
            }
        }
    }
}
