package mu.koltar.ui.theme

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.blur.HazeBlurStyle
import dev.chrisbanes.haze.blur.HazeColorEffect
import dev.chrisbanes.haze.blur.hazeBlur

/**
 * The glass levels of design/system/materials.md. The driving panel and other solid surfaces
 * use [SolidSurface] instead.
 */
enum class GlassLevel(val token: GlassToken, val noBlur: NoBlurToken) {
    /** Icon-only map buttons over a calm map. Glyphs only, no text. */
    Clear(DesignGlass.Clear, DesignGlass.ClearNoBlur),

    /** Search capsule, route top bar, snackbar, map buttons when the map is busy. */
    Regular(DesignGlass.Regular, DesignGlass.RegularNoBlur),

    /** Open sheets, alerts, any glass over a busy map. */
    Thick(DesignGlass.Thick, DesignGlass.ThickNoBlur);

    /** One level up, for a busy map under the control; thick is the top. */
    fun up(): GlassLevel = when (this) {
        Clear -> Regular
        Regular, Thick -> Thick
    }
}

/**
 * What the glass on screen can do now: blur the map through [hazeState], draw tinted glass
 * without blur ([GlassMode.NoBlur]), or draw every surface as its solid twin ([GlassMode.Solid]).
 */
@Immutable
data class GlassEnvironment(val hazeState: HazeState?, val mode: GlassMode, val dark: Boolean) {
    val blurs: Boolean get() = mode == GlassMode.Blur && hazeState != null
}

val LocalGlass = staticCompositionLocalOf { GlassEnvironment(hazeState = null, mode = GlassMode.Solid, dark = false) }

/** Points the press adds to a glass tint, so a pressed control reads as pressed (materials.md). */
private const val PRESS_TINT_RISE = 0.08f

/** The solid twin of every glass surface: white, koltar-700 in dark. */
fun solidTwin(dark: Boolean): Color = if (dark) DesignColors.Koltar700 else DesignColors.White

/**
 * The fill of [level] in [mode]: the tint over the blurred map, the denser tint of glass without
 * blur, or the solid twin. Glass tints rise for the length of a press.
 */
fun glassTint(level: GlassLevel, mode: GlassMode, dark: Boolean, pressed: Boolean): Color {
    val tint = when (mode) {
        GlassMode.Blur -> level.token.tint(dark)
        GlassMode.NoBlur -> level.noBlur.tint(dark)
        GlassMode.Solid -> return solidTwin(dark)
    }
    return if (pressed) tint.copy(alpha = (tint.alpha + PRESS_TINT_RISE).coerceAtMost(1f)) else tint
}

/**
 * A control or sheet floating over the map as glass: the map behind it blurred (Haze, Android
 * 12 and later), lifted in colour by the level's saturation, tinted, with the edge highlight
 * and the soft shadow of materials.md. Without blur, the Android default for now, it draws the
 * level's denser tint with a white sheen from the top; when the glass mode is solid it draws the
 * solid twin, all in the same shape, so nothing moves when the mode changes. [raised] steps the
 * level up for a busy map; the tint change crossfades over 200 ms.
 */
@Composable
fun GlassSurface(
    level: GlassLevel,
    shape: Shape,
    modifier: Modifier = Modifier,
    raised: Boolean = false,
    pressed: Boolean = false,
    content: @Composable BoxScope.() -> Unit,
) {
    val env = LocalGlass.current
    val effective = if (raised) level.up() else level
    val drawn = when {
        env.blurs -> GlassMode.Blur
        env.mode == GlassMode.Solid -> GlassMode.Solid
        else -> GlassMode.NoBlur
    }
    val target = glassTint(effective, drawn, env.dark, pressed)
    val tint by animateColorAsState(target, tween(DesignMotion.LevelChangeMs, easing = DesignMotion.EaseInOut), label = "glassTint")
    val base = modifier.glassShadow(shape, env.dark).clip(shape)
    val surface = if (env.blurs) {
        val tintState = rememberUpdatedState(tint)
        val token = effective.token
        val style = remember(token, env.dark) {
            HazeBlurStyle {
                blurRadius(token.blurRadius)
                noiseFactor(0f)
                backgroundColor(solidTwin(env.dark))
                colorEffects(
                    listOf(
                        HazeColorEffect.colorFilter(ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(token.saturation) })),
                        HazeColorEffect.tint(tintState.value),
                    ),
                )
            }
        }
        base.hazeBlur(input = HazeInput.Sources(env.hazeState!!), style = style)
    } else if (drawn == GlassMode.NoBlur) {
        base.background(tint).glassSheen(effective.noBlur, env.dark)
    } else {
        base.background(tint)
    }
    Box(surface.glassEdge(shape, env.dark), content = content)
}

/** Glass without blur: a white sheen from the top edge that fades out part way down. */
fun Modifier.glassSheen(token: NoBlurToken, dark: Boolean): Modifier {
    val sheen = token.sheen(dark)
    return background(Brush.verticalGradient(0f to sheen, token.sheenEndAt to sheen.copy(alpha = 0f)))
}

/**
 * A solid surface in the glass family's shape, edge and shadow: the driving panel, the Then
 * row, End, MMS banners. [color] is the token fill.
 */
@Composable
fun SolidSurface(
    color: Color,
    shape: Shape,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    val dark = LocalGlass.current.dark
    Box(
        modifier
            .glassShadow(shape, dark)
            .clip(shape)
            .background(color)
            .glassEdge(shape, dark = true),
        content = content,
    )
}

/** The two-layer soft shadow of materials.md, never coloured. */
fun Modifier.glassShadow(shape: Shape, dark: Boolean): Modifier {
    val layers = if (dark) DesignGlass.ShadowDark else DesignGlass.ShadowLight
    return layers.fold(this) { m, layer ->
        m.dropShadow(shape, Shadow(radius = layer.blur, color = layer.color, offset = DpOffset(layer.x, layer.y)))
    }
}

/**
 * The 1 dp edge highlight that catches light from above (white 70% to 20% in light, 22% to 6% in
 * dark) and, in light, a 0.5 dp koltar-900 hairline at 8% so white glass still parts from a white
 * road. Drawn on the clipped shape, so each stroke shows its inner half.
 */
fun Modifier.glassEdge(shape: Shape, dark: Boolean): Modifier = drawWithCache {
    val path = Path().apply { addOutline(shape.createOutline(size, layoutDirection, this@drawWithCache)) }
    val highlight = if (dark) {
        Brush.verticalGradient(0f to Color.White.copy(alpha = 0.22f), 1f to Color.White.copy(alpha = 0.06f))
    } else {
        Brush.verticalGradient(0f to Color.White.copy(alpha = 0.70f), 1f to Color.White.copy(alpha = 0.20f))
    }
    val edge = Stroke(width = 2.dp.toPx())
    val hairline = Stroke(width = 1.dp.toPx())
    onDrawWithContent {
        drawContent()
        drawPath(path, highlight, style = edge)
        if (!dark) drawPath(path, DesignColors.Koltar900.copy(alpha = 0.08f), style = hairline)
    }
}
