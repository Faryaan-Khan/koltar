package mu.koltar.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.ExperimentalAnimationApi
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDp
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import mu.koltar.ui.theme.GlassSurface
import mu.koltar.ui.theme.Koltar

/** Sizes from the screen spec. */
object ControlSizes {
    val MapButton = 52.dp
    val Button = 56.dp
    val DrivingButton = 64.dp
    val ButtonCorner = 16.dp
    val SheetCorner = 24.dp
    val EdgeInset = 16.dp
}

@Composable
private fun rememberPulseScale(trigger: Any?): Animatable<Float, *> {
    val scale = remember { Animatable(1f) }
    val started = remember { booleanArrayOf(false) }
    LaunchedEffect(trigger) {
        // The first run is the initial composition, not an action.
        if (!started[0]) {
            started[0] = true
            return@LaunchedEffect
        }
        scale.snapTo(0.94f)
        scale.animateTo(1f, spring(dampingRatio = 0.45f, stiffness = 700f))
    }
    return scale
}

/** Wraps [content] in a box that gives a short pulse each time [trigger] changes, to confirm an action. */
@Composable
fun Pulse(trigger: Any?, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val scale = rememberPulseScale(trigger)
    Box(modifier.graphicsLayer {
        scaleX = scale.value
        scaleY = scale.value
    }) { content() }
}

/** Icon that crossfades, with a light blur on the way in and out, when [icon] changes. */
@OptIn(ExperimentalAnimationApi::class)
@Composable
fun CrossfadeIcon(
    @DrawableRes icon: Int,
    contentDescription: String?,
    tint: Color,
    modifier: Modifier = Modifier,
    size: Dp = 24.dp,
) {
    AnimatedContent(
        targetState = icon,
        transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(180)) },
        label = "icon",
        modifier = modifier,
    ) { res ->
        val blur by transition.animateDp(label = "iconBlur") { state ->
            if (state == EnterExitState.Visible) 0.dp else 4.dp
        }
        Icon(
            painter = painterResource(res),
            contentDescription = contentDescription,
            tint = tint,
            modifier = Modifier.size(size).blur(blur),
        )
    }
}

/** Round glass button on the right edge of the map (52 dp; 64 dp while driving). */
@Composable
fun MapButton(
    @DrawableRes icon: Int,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = ControlSizes.MapButton,
    pulseKey: Any? = null,
) {
    val interaction = remember { MutableInteractionSource() }
    Pulse(trigger = pulseKey, modifier = modifier) {
        GlassSurface(shape = CircleShape, modifier = Modifier.size(size)) {
            Box(
                Modifier
                    .matchParentSize()
                    .clickable(
                        interactionSource = interaction,
                        indication = ripple(bounded = true),
                        role = Role.Button,
                        onClick = onClick,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                CrossfadeIcon(icon = icon, contentDescription = contentDescription, tint = Koltar.colors.onSurface)
            }
        }
    }
}

/** Paint-yellow button for the one main action of a screen (Start, Allow). 56 dp tall. */
@Composable
fun PrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    minHeight: Dp = ControlSizes.Button,
) {
    val colors = Koltar.colors
    val shape = RoundedCornerShape(ControlSizes.ButtonCorner)
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    Box(
        modifier
            .defaultMinSize(minHeight = minHeight)
            .graphicsLayer {
                val s = if (pressed) 0.97f else 1f
                scaleX = s
                scaleY = s
                alpha = if (enabled) 1f else 0.5f
            }
            .clip(shape)
            .background(colors.primaryAction)
            .clickable(
                enabled = enabled,
                interactionSource = interaction,
                indication = ripple(),
                role = Role.Button,
                onClick = onClick,
            )
            .padding(PaddingValues(horizontal = 24.dp, vertical = 12.dp)),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = Koltar.type.button, color = colors.onPrimaryAction, textAlign = TextAlign.Center)
    }
}

/** Outlined button for secondary actions (Not now, Try again). 56 dp tall. */
@Composable
fun SecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    minHeight: Dp = ControlSizes.Button,
) {
    val colors = Koltar.colors
    val shape = RoundedCornerShape(ControlSizes.ButtonCorner)
    Box(
        modifier
            .defaultMinSize(minHeight = minHeight)
            .clip(shape)
            .border(BorderStroke(2.dp, colors.outline), shape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(PaddingValues(horizontal = 24.dp, vertical = 12.dp)),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = Koltar.type.button, color = colors.onSurface, textAlign = TextAlign.Center)
    }
}
