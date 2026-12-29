package mu.koltar.map

import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.DpRect
import kotlinx.coroutines.delay
import mu.koltar.ui.theme.RaisedHold
import org.maplibre.compose.camera.CameraState

/**
 * One glass control's view of the map under it. [raised] turns true while the route strip, a
 * pin or a label lies under the control, and stays so for 2 s after (materials.md, legibility
 * rule).
 */
@Stable
class BusyProbe {
    internal var bounds by mutableStateOf<Rect?>(null)
    internal val hold = RaisedHold()

    var raised by mutableStateOf(false)
        internal set
}

@Composable
fun rememberBusyProbe(): BusyProbe = remember { BusyProbe() }

/** Records where the control sits, for [BusyMapWatcher]. The map fills the screen, so root bounds are map bounds. */
fun Modifier.busyProbe(probe: BusyProbe): Modifier = onGloballyPositioned { probe.bounds = it.boundsInRoot() }

/**
 * Asks MapLibre every 500 ms which of [layerIds] are drawn under each probe and raises it while
 * any are. [always] raises every probe, for the conditions that raise glass whatever lies under
 * it (the car moving, imagery on).
 */
@Composable
fun BusyMapWatcher(cameraState: CameraState, layerIds: Set<String>, probes: List<BusyProbe>, always: Boolean = false) {
    val density = LocalDensity.current
    val ids by rememberUpdatedState(layerIds)
    val all by rememberUpdatedState(always)
    LaunchedEffect(cameraState, probes) {
        while (true) {
            val projection = cameraState.projection
            val now = SystemClock.uptimeMillis()
            for (probe in probes) {
                val b = probe.bounds
                val busy = all || (
                    projection != null && b != null && ids.isNotEmpty() &&
                        runCatching {
                            val rect = with(density) { DpRect(b.left.toDp(), b.top.toDp(), b.right.toDp(), b.bottom.toDp()) }
                            projection.queryRenderedFeatures(rect, ids).isNotEmpty()
                        }.getOrDefault(false)
                    )
                probe.raised = probe.hold.update(busy, now)
            }
            delay(BUSY_CHECK_MS)
        }
    }
}

private const val BUSY_CHECK_MS = 500L
