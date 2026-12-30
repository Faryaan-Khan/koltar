package mu.koltar.ui.menu

import android.os.Build
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import mu.koltar.R
import mu.koltar.ui.Page
import mu.koltar.ui.components.Scrim
import mu.koltar.ui.components.SheetHandle
import mu.koltar.ui.components.TintedCircleButton
import mu.koltar.ui.components.morph
import mu.koltar.ui.components.sheetDrag
import mu.koltar.ui.components.sheetMask
import mu.koltar.ui.icons.KoltarGlyph
import mu.koltar.ui.icons.KoltarIcon
import mu.koltar.ui.theme.DesignColors
import mu.koltar.ui.theme.DesignShape
import mu.koltar.ui.theme.GlassLevel
import mu.koltar.ui.theme.GlassSurface
import mu.koltar.ui.theme.Koltar

/** One row of the main menu, shown once the page it opens exists in this version. */
private data class MenuRow(val icon: KoltarIcon, val label: Int, val page: Page)

/**
 * The four menu rows of v0.1.0, in glass-menu-spec.md order. Planned drives and Your reports
 * join when their pages ship (version-plan.md); a row never leads to an empty page.
 */
private val MenuRows = listOf(
    MenuRow(KoltarIcon.Star, R.string.ui_menu_saved_places, Page.SAVED_PLACES),
    MenuRow(KoltarIcon.Settings, R.string.menu_settings, Page.SETTINGS),
    MenuRow(KoltarIcon.Help, R.string.ui_menu_help, Page.HELP),
    MenuRow(KoltarIcon.Info, R.string.menu_about, Page.ABOUT),
)

/**
 * The main menu: the Menu target grows into a thick panel floating 8 from the sides and bottom,
 * 28 top corners and bottom corners concentric with the screen's. Rows are uncovered by the
 * sheet mask; Close and a downward flick shrink it back into the Menu target.
 */
@Composable
fun SharedTransitionScope.MenuPanel(
    visibility: AnimatedVisibilityScope,
    onClose: () -> Unit,
    onOpen: (Page) -> Unit,
) {
    val colors = Koltar.colors
    val type = Koltar.type
    val bottom = concentricBottomRadius()
    val shape = RoundedCornerShape(
        topStart = DesignShape.RadiusSheetTop,
        topEnd = DesignShape.RadiusSheetTop,
        bottomStart = bottom,
        bottomEnd = bottom,
    )
    Box(Modifier.fillMaxSize()) {
        Scrim(colors.scrim.copy(alpha = 0f), onDismiss = onClose)
        GlassSurface(
            level = GlassLevel.Thick,
            shape = shape,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(DesignShape.EdgeInset)
                .then(morph("menu", visibility, shape))
                .fillMaxWidth()
                .sheetDrag(onDismiss = onClose),
        ) {
            Column(Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
                SheetHandle(Modifier.align(Alignment.CenterHorizontally))
                Row(
                    Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    LogoMark(36.dp)
                    Spacer(Modifier.width(12.dp))
                    Text(
                        stringResource(R.string.app_name),
                        style = type.sheetTitle,
                        color = colors.ink,
                        modifier = Modifier.weight(1f).semantics { heading() },
                    )
                    TintedCircleButton(KoltarIcon.Close, stringResource(R.string.cd_close_menu), onClick = onClose, size = 44.dp)
                }
                Column(with(visibility) { sheetMask() }) {
                    MenuRows.forEachIndexed { index, row ->
                        if (index > 0) {
                            Box(
                                Modifier
                                    .padding(start = 56.dp)
                                    .fillMaxWidth()
                                    .height(1.dp)
                                    .background(colors.outline.copy(alpha = 0.35f)),
                            )
                        }
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .heightIn(min = 56.dp)
                                .clickable(role = Role.Button) { onOpen(row.page) }
                                .padding(horizontal = 16.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            KoltarGlyph(row.icon, contentDescription = null, tint = colors.ink)
                            Spacer(Modifier.width(16.dp))
                            Text(stringResource(row.label), style = type.body, color = colors.ink, modifier = Modifier.weight(1f))
                            KoltarGlyph(KoltarIcon.ChevronRight, contentDescription = null, tint = colors.ink2)
                        }
                    }
                }
            }
        }
    }
}

/**
 * Bottom corners concentric with the screen's: the screen corner (WindowInsets rounded corner
 * on Android 12 and later, else 24 dp) minus the 8 dp inset, never below 12.
 */
@Composable
fun concentricBottomRadius(inset: Dp = DesignShape.EdgeInset): Dp {
    val view = LocalView.current
    val density = LocalDensity.current
    val screenCorner = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        view.rootWindowInsets?.getRoundedCorner(android.view.RoundedCorner.POSITION_BOTTOM_LEFT)?.radius
            ?.let { with(density) { it.toDp() } }
    } else {
        null
    } ?: 24.dp
    return maxOf(screenCorner - inset, 12.dp)
}

/**
 * Stand-in mark until the logo is chosen: a koltar-900 tile with the route strip's dashed
 * paint-yellow centre line, so it reads as Koltar's own and not as a finished logo.
 */
@Composable
fun LogoMark(size: Dp, modifier: Modifier = Modifier) {
    Box(modifier.size(size).clip(RoundedCornerShape(size / 4)).background(DesignColors.Koltar900)) {
        Canvas(Modifier.fillMaxSize()) {
            val y = this.size.height / 2
            drawLine(
                color = DesignColors.PaintYellow,
                start = Offset(this.size.width * 0.18f, y),
                end = Offset(this.size.width * 0.82f, y),
                strokeWidth = this.size.height * 0.09f,
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(this.size.width * 0.14f, this.size.width * 0.1f)),
            )
        }
    }
}
