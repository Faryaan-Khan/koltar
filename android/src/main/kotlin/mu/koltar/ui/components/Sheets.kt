package mu.koltar.ui.components

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.BoundsTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import kotlinx.coroutines.launch
import mu.koltar.ui.theme.DesignMotion
import mu.koltar.ui.theme.LocalDrivingMotion
import mu.koltar.ui.theme.LocalReduceMotion
import mu.koltar.ui.theme.RubberBand
import mu.koltar.ui.theme.spec

/**
 * Expand the same element: the control and the sheet it opens carry the same [key], so the
 * control grows into the sheet with spring morph (driving while the car moves) and shrinks back
 * when it closes. Under Reduce Motion the two simply crossfade.
 */
@Composable
fun SharedTransitionScope.morph(key: String, scope: AnimatedVisibilityScope, shape: Shape): Modifier {
    if (LocalReduceMotion.current) return Modifier
    val spring = if (LocalDrivingMotion.current) DesignMotion.Driving else DesignMotion.Morph
    return Modifier.sharedBounds(
        sharedContentState = rememberSharedContentState(key),
        animatedVisibilityScope = scope,
        boundsTransform = BoundsTransform { _: Rect, _: Rect -> spring.spec<Rect>() },
        clipInOverlayDuringTransition = OverlayClip(shape),
    )
}

/** A sheet's content uncovered by an edge moving down from its top, 250 ms ease-out. */
@Composable
fun AnimatedVisibilityScope.sheetMask(): Modifier {
    val enter: EnterTransition = if (LocalReduceMotion.current) {
        fadeIn(tween(DesignMotion.ReduceMotionFadeMs))
    } else {
        expandVertically(tween(DesignMotion.SheetMaskMs, easing = DesignMotion.EaseOut), expandFrom = Alignment.Top)
    }
    val exit: ExitTransition = fadeOut(tween(DesignMotion.ReduceMotionFadeMs))
    return Modifier.animateEnterExit(enter = enter, exit = exit)
}

/**
 * A sheet that follows the finger: past its top it rubber-bands, downward it follows the finger
 * and closes when let go more than a quarter of its height down; otherwise it springs back.
 */
@Composable
fun Modifier.sheetDrag(onDismiss: () -> Unit): Modifier {
    var height by remember { mutableFloatStateOf(0f) }
    var drag by remember { mutableFloatStateOf(0f) }
    var shown by remember { mutableFloatStateOf(0f) }
    val scope = rememberCoroutineScope()
    val dismiss by rememberUpdatedState(onDismiss)
    val release = if (LocalDrivingMotion.current || LocalReduceMotion.current) DesignMotion.Driving else DesignMotion.Standard
    return this
        .onSizeChanged { height = it.height.toFloat() }
        .pointerInput(Unit) {
            detectVerticalDragGestures(
                onDragStart = { drag = 0f },
                onVerticalDrag = { change, amount ->
                    change.consume()
                    drag += amount
                    shown = if (drag < 0f) RubberBand.offset(drag, height) else drag
                },
                onDragEnd = {
                    if (drag > height / 4f) {
                        dismiss()
                    }
                    val from = shown
                    scope.launch {
                        animate(from, 0f, animationSpec = release.spec()) { value, _ -> shown = value }
                    }
                    drag = 0f
                },
                onDragCancel = {
                    val from = shown
                    scope.launch { animate(from, 0f, animationSpec = release.spec()) { value, _ -> shown = value } }
                    drag = 0f
                },
            )
        }
        .graphicsLayer { translationY = shown }
}

/** A dim layer behind a sheet; tapping it closes the sheet. */
@Composable
fun Scrim(color: Color, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier
            .fillMaxSize()
            .background(color)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onDismiss),
    )
}
