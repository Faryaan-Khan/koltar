package mu.koltar.ui.theme

import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.OverscrollEffect
import androidx.compose.foundation.OverscrollFactory
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.LayoutModifierNode
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.Velocity

/** True when the phone's "Remove animations" is on; every motion then becomes a short crossfade. */
val LocalReduceMotion = staticCompositionLocalOf { false }

/** True while the car moves faster than 10 km/h: springs stop overshooting. */
val LocalDrivingMotion = staticCompositionLocalOf { false }

fun <T> SpringToken.spec(visibilityThreshold: T? = null): SpringSpec<T> =
    spring(dampingRatio = dampingRatio, stiffness = stiffness, visibilityThreshold = visibilityThreshold)

/** The 150 ms linear crossfade that replaces every motion under Reduce Motion. */
fun <T> reduceMotionFade(): FiniteAnimationSpec<T> = tween(DesignMotion.ReduceMotionFadeMs, easing = LinearEasing)

/**
 * The spring for [token], or the driving spring while the car moves, or the Reduce Motion
 * crossfade.
 */
@Composable
@ReadOnlyComposable
fun <T> motionSpring(token: SpringToken, visibilityThreshold: T? = null): FiniteAnimationSpec<T> = when {
    LocalReduceMotion.current -> reduceMotionFade()
    LocalDrivingMotion.current -> DesignMotion.Driving.spec(visibilityThreshold)
    else -> token.spec(visibilityThreshold)
}

/** A timed curve from motion.md, or the Reduce Motion crossfade. */
@Composable
@ReadOnlyComposable
fun <T> motionTween(durationMs: Int, easeOut: Boolean = true): FiniteAnimationSpec<T> =
    if (LocalReduceMotion.current) {
        reduceMotionFade()
    } else {
        tween(durationMs, easing = if (easeOut) DesignMotion.EaseOut else DesignMotion.EaseInOut)
    }

/**
 * Overscroll that rubber-bands, in place of Android's stretch, so lists feel the same on both
 * phones. The finger's travel past the edge is eased with [RubberBand.offset]; on release the
 * content springs back with [release].
 */
class RubberBandOverscroll(private val release: AnimationSpec<Float>) : OverscrollEffect {
    private var pull by mutableStateOf(Offset.Zero)
    private var size = IntSize.Zero

    override val isInProgress: Boolean get() = pull != Offset.Zero

    override fun applyToScroll(
        delta: Offset,
        source: NestedScrollSource,
        performScroll: (Offset) -> Offset,
    ): Offset {
        val (pullX, usedX) = RubberBand.relax(pull.x, delta.x)
        val (pullY, usedY) = RubberBand.relax(pull.y, delta.y)
        val used = Offset(usedX, usedY)
        pull = Offset(pullX, pullY)
        val scrolled = performScroll(delta - used)
        val left = delta - used - scrolled
        if (source == NestedScrollSource.UserInput && left != Offset.Zero) {
            pull += left
            return delta
        }
        return used + scrolled
    }

    override suspend fun applyToFling(velocity: Velocity, performFling: suspend (Velocity) -> Velocity) {
        if (pull == Offset.Zero) performFling(velocity)
        val start = pull
        if (start == Offset.Zero) return
        animate(initialValue = 1f, targetValue = 0f, animationSpec = release) { value, _ ->
            pull = start * value
        }
        pull = Offset.Zero
    }

    override val node: DelegatableNode = object : Modifier.Node(), LayoutModifierNode {
        override fun MeasureScope.measure(measurable: Measurable, constraints: Constraints): MeasureResult {
            val placeable = measurable.measure(constraints)
            size = IntSize(placeable.width, placeable.height)
            return layout(placeable.width, placeable.height) {
                placeable.placeWithLayer(0, 0) {
                    translationX = RubberBand.offset(pull.x, size.width.toFloat())
                    translationY = RubberBand.offset(pull.y, size.height.toFloat())
                }
            }
        }
    }
}

/** Gives every scrollable in the app the rubber band; released with spring standard, or critically damped under Reduce Motion. */
class RubberBandOverscrollFactory(private val reduceMotion: Boolean) : OverscrollFactory {
    override fun createOverscrollEffect(): OverscrollEffect = RubberBandOverscroll(
        if (reduceMotion) spring(dampingRatio = 1f, stiffness = DesignMotion.Standard.stiffness) else DesignMotion.Standard.spec(),
    )

    override fun equals(other: Any?): Boolean = other is RubberBandOverscrollFactory && other.reduceMotion == reduceMotion

    override fun hashCode(): Int = reduceMotion.hashCode()
}
