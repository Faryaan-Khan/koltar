package mu.koltar.ui.theme

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Glass material values, in one place so Design can tune them. */
object GlassTokens {
    /** Tint opacity where the sheen layer can be blurred (Android 12 and later). */
    const val TINT_ALPHA = 0.74f

    /** Frosted solid fallback for Android 10 and 11, close to opaque so text stays readable. */
    const val FALLBACK_TINT_ALPHA = 0.94f

    const val SHEEN_ALPHA = 0.5f
    const val SHEEN_BLUR_PX = 28f
    val EdgeWidth = 1.dp
    val Shadow = 3.dp
}

private val blurAvailable: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

/**
 * A translucent surface floating over the map, in the iOS 26 glass style: a tinted layer the map
 * shows through, a soft light sheen along the top (softened with a RenderEffect blur on Android 12
 * and later) and a hairline edge that is brighter at the top. On Android 10 and 11 the tint is
 * nearly opaque and the sheen is left out.
 *
 * The map is drawn by OpenGL in its own surface, which Compose cannot sample, so the map behind
 * the glass shows through the tint rather than being blurred.
 */
@Composable
fun GlassSurface(
    shape: Shape,
    modifier: Modifier = Modifier,
    elevation: Dp = GlassTokens.Shadow,
    content: @Composable BoxScope.() -> Unit,
) {
    val colors = Koltar.colors
    val shadowColor = KoltarTokens.Koltar900.copy(alpha = 0.28f)
    Box(
        modifier
            .shadow(elevation, shape, clip = false, ambientColor = shadowColor, spotColor = shadowColor)
            .clip(shape),
    ) {
        val tintAlpha = if (blurAvailable) GlassTokens.TINT_ALPHA else GlassTokens.FALLBACK_TINT_ALPHA
        Box(Modifier.matchParentSize().background(colors.glassTint.copy(alpha = tintAlpha)))
        if (blurAvailable) {
            Box(
                Modifier
                    .matchParentSize()
                    .graphicsLayer {
                        renderEffect = BlurEffect(GlassTokens.SHEEN_BLUR_PX, GlassTokens.SHEEN_BLUR_PX, TileMode.Decal)
                    }
                    .background(
                        Brush.verticalGradient(
                            0f to colors.glassEdge.copy(alpha = GlassTokens.SHEEN_ALPHA),
                            0.4f to Color.Transparent,
                        ),
                    ),
            )
        }
        Box(
            Modifier
                .matchParentSize()
                .border(
                    GlassTokens.EdgeWidth,
                    Brush.verticalGradient(
                        0f to colors.glassEdge.copy(alpha = 0.8f),
                        1f to colors.glassEdge.copy(alpha = 0.15f),
                    ),
                    shape,
                ),
        )
        content()
    }
}
