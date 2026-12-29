package mu.koltar.ui.components

import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDp
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import mu.koltar.ui.icons.KoltarBadge
import mu.koltar.ui.icons.KoltarGlyph
import mu.koltar.ui.icons.KoltarIcon
import mu.koltar.ui.icons.KoltarIcons
import mu.koltar.ui.theme.DesignMotion
import mu.koltar.ui.theme.DesignShape
import mu.koltar.ui.theme.GlassLevel
import mu.koltar.ui.theme.GlassSurface
import mu.koltar.ui.theme.Koltar
import mu.koltar.ui.theme.LocalReduceMotion
import mu.koltar.ui.theme.SolidSurface
import mu.koltar.ui.theme.glassShadow
import mu.koltar.ui.theme.motionSpring
import mu.koltar.ui.theme.spec

/** A pressed control scales to 0.96 within 80 ms and springs back with snappy on release. */
@Composable
fun Modifier.pressScale(interaction: MutableInteractionSource, pressedScale: Float = 0.96f): Modifier {
    val pressed by interaction.collectIsPressedAsState()
    val reduce = LocalReduceMotion.current
    val scale by animateFloatAsState(
        targetValue = if (pressed && !reduce) pressedScale else 1f,
        animationSpec = if (pressed) tween(DesignMotion.PressMs) else motionSpring(DesignMotion.Snappy),
        label = "press",
    )
    return graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}

/**
 * One pulse each time [trigger] changes after the first composition, to confirm an action that
 * landed: 1.0 to [peak] and back with spring confirm. Under Reduce Motion there is no scale;
 * the caller's haptic carries the confirmation.
 */
@Composable
fun Modifier.confirmPulse(trigger: Int, peak: Float = 1.12f): Modifier {
    val scale = remember { Animatable(1f) }
    val reduce = LocalReduceMotion.current
    LaunchedEffect(trigger) {
        if (trigger == 0 || reduce) return@LaunchedEffect
        scale.animateTo(peak, tween(DesignMotion.PressMs))
        scale.animateTo(1f, DesignMotion.Confirm.spec())
    }
    return graphicsLayer {
        scaleX = scale.value
        scaleY = scale.value
    }
}

/** The success haptic that goes with a confirm pulse. */
fun View.confirmHaptic() {
    val constant = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.VIRTUAL_KEY
    performHapticFeedback(constant)
}

/**
 * A glyph that, when [icon] changes meaning, blurs out as the new one blurs in, in place:
 * 180 ms, opacity and scale 0.8, blur 6 to 0 (blur on Android 12 and later). Reduce Motion
 * makes it a plain crossfade.
 */
@Composable
fun CrossfadeGlyph(
    icon: KoltarIcon,
    contentDescription: String?,
    tint: Color,
    modifier: Modifier = Modifier,
    size: Dp = 24.dp,
) {
    val reduce = LocalReduceMotion.current
    AnimatedContent(
        targetState = icon,
        transitionSpec = {
            if (reduce) {
                fadeIn(tween(DesignMotion.ReduceMotionFadeMs)) togetherWith fadeOut(tween(DesignMotion.ReduceMotionFadeMs))
            } else {
                val ms = DesignMotion.CrossfadeBlurMs
                (fadeIn(tween(ms, easing = DesignMotion.EaseInOut)) + scaleIn(tween(ms, easing = DesignMotion.EaseInOut), initialScale = 0.8f)) togetherWith
                    (fadeOut(tween(ms, easing = DesignMotion.EaseInOut)) + scaleOut(tween(ms, easing = DesignMotion.EaseInOut), targetScale = 0.8f))
            }
        },
        label = "glyph",
        modifier = modifier,
    ) { target ->
        val blur by transition.animateDp(label = "glyphBlur") { state ->
            if (state == EnterExitState.Visible || reduce) 0.dp else 6.dp
        }
        KoltarGlyph(target, contentDescription, tint, Modifier.blur(blur), size)
    }
}

/**
 * Round glass button over the map: 52 dp, clear glass, stepping up to regular when [raised] (the
 * route, a pin or a label under it) or while driving.
 */
@Composable
fun MapButton(
    icon: KoltarIcon,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    level: GlassLevel = GlassLevel.Clear,
    raised: Boolean = false,
    size: Dp = DesignShape.MapButton,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    GlassSurface(
        level = level,
        shape = CircleShape,
        raised = raised,
        pressed = pressed,
        modifier = modifier
            .size(size)
            .pressScale(interaction)
            .clickable(interaction, ripple(bounded = true), role = Role.Button, onClick = onClick)
            .semantics { this.contentDescription = contentDescription },
    ) {
        CrossfadeGlyph(icon, contentDescription = null, tint = Koltar.colors.ink, modifier = Modifier.align(Alignment.Center))
    }
}

/** The 64 dp paint-yellow Report circle with the report glyph in koltar-900. Not glass. */
@Composable
fun ReportButton(
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    pulse: Int = 0,
) {
    val colors = Koltar.colors
    val interaction = remember { MutableInteractionSource() }
    val dark = colors.isDark
    Box(
        modifier
            .size(DesignShape.ReportButton)
            .confirmPulse(pulse)
            .pressScale(interaction)
            .glassShadow(CircleShape, dark)
            .clip(CircleShape)
            .background(if (enabled) colors.primary else colors.primary.copy(alpha = 0.5f))
            .clickable(interaction, ripple(bounded = true), enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { this.contentDescription = contentDescription },
        contentAlignment = Alignment.Center,
    ) {
        KoltarGlyph(KoltarIcon.Report, contentDescription = null, tint = colors.onPrimary, size = 28.dp)
    }
}

/** Which fill a capsule button takes. */
enum class ButtonKind {
    /** Paint-yellow: Go and Start only. */
    Primary,

    /** Koltar-900 with white text (white with koltar-900 text in dark): Continue, Save, selected chips. */
    Strong,

    /** Tinted fill inside glass for secondary actions, never a second glass layer. */
    Tinted,

    /** Flamboyant-ink with white text: End and destructive confirms. */
    Destructive,
}

/**
 * A capsule button, 56 dp tall (64 dp for controls used while the car may move). Text wraps
 * rather than truncating.
 */
@Composable
fun CapsuleButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    kind: ButtonKind = ButtonKind.Strong,
    minHeight: Dp = 56.dp,
    icon: KoltarIcon? = null,
    enabled: Boolean = true,
    textStyle: TextStyle = Koltar.type.button,
    pulse: Int = 0,
) {
    val colors = Koltar.colors
    val (fill, ink) = when (kind) {
        ButtonKind.Primary -> colors.primary to colors.onPrimary
        ButtonKind.Strong -> colors.strong to colors.onStrong
        ButtonKind.Tinted -> colors.tintedFill to colors.ink
        ButtonKind.Destructive -> colors.destructiveFill to Color.White
    }
    val interaction = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(percent = 50)
    Box(
        modifier
            .defaultMinSize(minHeight = minHeight, minWidth = DesignShape.TargetMin)
            .confirmPulse(pulse, peak = 1.06f)
            .pressScale(interaction)
            .clip(shape)
            .background(if (enabled) fill else fill.copy(alpha = fill.alpha * 0.5f))
            .clickable(interaction, ripple(), enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(PaddingValues(horizontal = 20.dp, vertical = 10.dp)),
        contentAlignment = Alignment.Center,
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) KoltarGlyph(icon, contentDescription = null, tint = ink)
            Text(text, style = textStyle, color = ink, textAlign = TextAlign.Center)
        }
    }
}

/** A round tinted button inside glass (Close, Share), with a 48 dp target. */
@Composable
fun TintedCircleButton(
    icon: KoltarIcon,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 32.dp,
) {
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier
            .size(maxOf(size, DesignShape.TargetMin))
            .clickable(interaction, indication = null, role = Role.Button, onClick = onClick)
            .semantics { this.contentDescription = contentDescription },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(size)
                .pressScale(interaction)
                .clip(CircleShape)
                .background(Koltar.colors.tintedFill),
            contentAlignment = Alignment.Center,
        ) {
            KoltarGlyph(icon, contentDescription = null, tint = Koltar.colors.ink, size = if (size < 40.dp) 18.dp else 24.dp)
        }
    }
}

/** A report badge: the design drawable when present, else a disc in the badge colour with its glyph. */
@Composable
fun ReportBadge(badge: KoltarBadge, size: Dp, modifier: Modifier = Modifier) {
    val drawable = KoltarIcons.badgeDrawable(badge)
    if (drawable != 0) {
        Image(painterResource(drawable), contentDescription = null, modifier = modifier.size(size))
    } else {
        Box(
            modifier
                .size(size)
                .clip(CircleShape)
                .background(badge.fill)
                .then(if (badge == KoltarBadge.Closed || badge == KoltarBadge.Cyclone) Modifier.border(2.dp, Color.White, CircleShape) else Modifier),
            contentAlignment = Alignment.Center,
        ) {
            KoltarGlyph(badge.glyph, contentDescription = null, tint = badge.glyphColor, size = size * 0.55f)
        }
    }
}

/** The drag handle at the top of a sheet: 36 by 5. */
@Composable
fun SheetHandle(modifier: Modifier = Modifier) {
    Box(modifier.padding(top = 8.dp, bottom = 6.dp), contentAlignment = Alignment.Center) {
        Box(
            Modifier
                .size(width = 36.dp, height = 5.dp)
                .clip(CircleShape)
                .background(Koltar.colors.ink2.copy(alpha = 0.45f)),
        )
    }
}

/** "© OpenStreetMap contributors" on an 85% plate, always visible on the map. Not glass. */
@Composable
fun Attribution(text: String, modifier: Modifier = Modifier) {
    val colors = Koltar.colors
    Text(
        text,
        style = Koltar.type.caption,
        color = colors.attributionText,
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(colors.attributionPlate)
            .padding(horizontal = 6.dp, vertical = 2.dp),
    )
}

/** A solid surface with 28 dp corners, for the driving panel and banners. */
@Composable
fun SolidPanel(color: Color, modifier: Modifier = Modifier, corner: Dp = DesignShape.RadiusFloatingPanel, content: @Composable BoxScope.() -> Unit) {
    SolidSurface(color = color, shape = RoundedCornerShape(corner), modifier = modifier, content = content)
}
